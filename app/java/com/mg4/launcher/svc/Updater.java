package com.mg4.launcher.svc;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import com.mg4.launcher.L;
import com.mg4.launcher.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Aggiornamenti del launcher da GitHub (riscritto da capo il 20/11/2026).
 * <p><b>Dove guarda.</b> Prima il file {@code releases/latest.json} del repository (versione, percorso dell'APK,
 * dimensione, note: lo scrive {@code tools/pubblica.sh}), poi le Release di GitHub; vince la versione più alta.
 * <p><b>Come scarica.</b> L'APK dal repository con l'API di GitHub (e, se non riesce, da raw.githubusercontent.com),
 * quello di una Release seguendo a mano i rimandi verso lo storage di GitHub, senza token fuori da api.github.com.
 * Tutto in memoria: nessun file temporaneo (sull'auto era il punto che non riusciva). Un file più corto della
 * dimensione dichiarata (rete caduta, portale del Wi-Fi) non si installa.
 * <p><b>Come installa.</b> Controlla che sia un APK di questo stesso pacchetto e lo passa a PackageInstaller sulla
 * memoria interna, come {@code adb install -r -f}: con la firma platform non serve conferma; se Android la chiede si
 * apre la sua schermata. Il launcher si riavvia da solo a installazione finita.
 * <p>Gli scaricamenti partono solo in Wi-Fi (il 4G dell'auto ha un piano dati limitato) e mai in modalità officina.
 * La parte di rete ({@link GitHub}) non usa classi Android, così si prova anche fuori dall'auto.
 */
public final class Updater {
    /** permesso di firma con cui arrivano gli esiti di PackageInstaller (anche per {@link AppUninstall}) */
    static final String PERM_RESULT = "com.mg4.launcher.permission.INSTALL_RESULT";
    /** azione dell'esito dell'installazione (solo per noi, col permesso qui sopra) */
    private static final String ACTION_RESULT = "com.mg4.launcher.INSTALL_RESULT";

    /** una versione trovata su GitHub */
    public static final class Release {
        /** numero di versione, nome da mostrare e novità */
        public String tag = "", name = "", notes = "";
        /** più nuova di quella installata */
        public boolean newer;
        /** indirizzo da cui scaricare l'APK (API di GitHub); null se la versione non ha l'APK */
        public String apkUrl;
        /** nome del file e grandezza in byte */
        public String apkName = "";
        public long apkSize;
        /** APK nel repository (non allegato a una Release): c'è il ripiego su raw.githubusercontent.com */
        boolean inRepo;
        String repo = "", path = "";
    }

    public interface Listener {
        /** stato da mostrare nelle impostazioni (sul thread principale) */
        void onUpdateStatus(String text, Release r, boolean busy);
    }

    public interface Found {
        void found(Release r);
    }

    private final Context app;
    private final Handler worker;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile Listener listener;
    private volatile boolean busy;
    private volatile int session = -1;
    /** percentuale dello scaricamento in corso, -1 se non si sta scaricando (barra nelle impostazioni, 29/11/2026) */
    private volatile int percent = -1;
    /** ora (System.currentTimeMillis) dell'ultimo controllo andato a buon fine, 0 se non c'è stato */
    private static volatile long checkedAt;

    public Updater(Context c) {
        app = c.getApplicationContext();
        HandlerThread t = new HandlerThread("mg4-update");
        t.start();
        worker = new Handler(t.getLooper());
    }

    /** chi mostra lo stato (le impostazioni); null per smettere */
    public void setListener(Listener l) { listener = l; }

    /** controllo, scaricamento o installazione in corso */
    public boolean isBusy() { return busy; }

    /** percentuale dello scaricamento in corso (0-100), -1 se non si sta scaricando */
    public int percent() { return percent; }

    /** ora dell'ultimo controllo riuscito (System.currentTimeMillis), 0 se non c'è stato */
    public static long checkedAt() { return checkedAt; }

    /** versione installata (versionName), «?» se Android non la dà */
    public String currentVersion() {
        String version = "?";
        try {
            version = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
        } catch (Exception e) {
            Diag.error("aggiornamenti.versione", e.toString());
        }
        return version;
    }

    private void show(String text, Release r, boolean working) {
        showAt(-1, text, r, working);
    }

    /** come {@link #show}, con la percentuale dello scaricamento (-1: nessuna barra) */
    private void showAt(int pct, String text, Release r, boolean working) {
        percent = pct;
        busy = working;
        Diag.put("aggiornamenti", text);
        ui.post(() -> {
            Listener l = listener;
            if (l != null) l.onUpdateStatus(text, r, working);
        });
    }

    // ------------------------------------------------------------------ controlli

    /** «Controlla» delle impostazioni: il risultato va nello stato mostrato */
    public void check(String repo, String token) {
        if (busy) return;
        show(L.s(R.string.upd_checking), null, true);
        worker.post(() -> {
            try {
                Release r = find(repo, token);
                checkedAt = System.currentTimeMillis();
                String text = r.apkUrl == null ? L.f(R.string.upd_no_apk, r.tag)
                        : r.newer ? L.f(R.string.upd_available, r.tag)
                        : L.f(R.string.upd_latest, currentVersion(), r.tag);
                show(text, r, false);
            } catch (GitHubApi.Refused e) {
                show(refusal(e.code, repo), null, false);
            } catch (Exception e) {
                show(L.f(R.string.upd_no_connection, e.getClass().getSimpleName()), null, false);
                if (!Offline.failed("aggiornamenti", e)) Diag.error("aggiornamenti", e.toString());
            }
        });
    }

    /** controllo in sottofondo per il popup: {@code cb} solo se c'è una versione più nuova con l'APK */
    public void checkQuiet(String repo, String token, Found cb) {
        background(repo, token, "aggiornamenti.auto", r -> {
            if (r.newer && r.apkUrl != null) cb.found(r);
        });
    }

    /** controllo in sottofondo per le impostazioni: {@code cb} con l'ultima versione trovata, nuova o no */
    public void checkSilent(String repo, String token, Found cb) {
        background(repo, token, "aggiornamenti.controllo", cb);
    }

    private void background(String repo, String token, String logKey, Found then) {
        if (busy) return;
        if (!Offline.canTry()) {
            Diag.put(logKey, "offline: rimandato");
            return;
        }
        if (!netAllowed()) {
            Diag.put(logKey, "solo Wi-Fi: rimandato (nessun Wi-Fi con Internet)");
            return;
        }
        worker.post(() -> {
            try {
                Release r = find(repo, token);
                checkedAt = System.currentTimeMillis();
                Offline.ok();
                Diag.put(logKey, "ultima " + r.tag + (r.newer ? " (nuova)" : ""));
                ui.post(() -> then.found(r));
            } catch (Exception e) {
                Diag.put(logKey, Offline.failed("aggiornamenti", e) ? "offline: rimandato"
                        : "non riuscito: " + e.getClass().getSimpleName() + " (" + Diag.netError(e) + ")");
            }
        });
    }

    /**
     * La versione più nuova tra il file del repository e le Release. Un rifiuto (404, 401…) di una delle due non
     * conta se l'altra risponde; un errore di rete invece ferma subito il controllo.
     */
    private Release find(String repo, String token) throws Exception {
        Release inRepo = null, released = null;
        GitHubApi.Refused refused = null;
        try {
            inRepo = fromRepoFile(repo, token);
        } catch (GitHubApi.Refused e) {
            refused = e;
        }
        try {
            released = fromReleases(repo, token);
        } catch (GitHubApi.Refused e) {
            if (refused == null || inRepo != null) refused = e;
        }
        boolean releaseUsable = released != null && released.apkUrl != null;
        if (inRepo != null && (!releaseUsable || compare(inRepo.tag, released.tag) >= 0)) return inRepo;
        if (released != null) return released;
        throw refused != null ? refused : new GitHubApi.Refused(404);
    }

    private Release fromRepoFile(String repo, String token) throws Exception {
        JSONObject o = new JSONObject(GitHubApi.text(GitHubApi.contents(repo, "releases/latest.json"), token, GitHubApi.RAW));
        Release r = new Release();
        r.tag = o.optString("version", "");
        r.name = "Rivela MG4 Launcher " + r.tag;
        r.notes = o.optString("notes", "");
        String apk = o.optString("apk", "");
        if (!apk.isEmpty()) {
            r.inRepo = true;
            r.repo = repo;
            r.path = apk;
            r.apkName = apk.substring(apk.lastIndexOf('/') + 1);
            r.apkSize = o.optLong("size");
            r.apkUrl = GitHubApi.contents(repo, apk);
        }
        return markNewer(r);
    }

    /** confronta con la versione installata */
    private Release markNewer(Release r) {
        r.newer = compare(r.tag, currentVersion()) > 0;
        return r;
    }

    private Release fromReleases(String repo, String token) throws Exception {
        JSONObject o = new JSONObject(GitHubApi.text("https://api.github.com/repos/" + repo + "/releases/latest", token, GitHubApi.JSON));
        Release r = new Release();
        r.notes = o.optString("body", "");
        r.tag = o.optString("tag_name", "");
        r.name = o.optString("name", r.tag);
        JSONArray files = o.optJSONArray("assets");
        for (int i = 0; files != null && i < files.length(); i++) {
            JSONObject f = files.getJSONObject(i);
            if (!f.optString("name").toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) continue;
            r.apkUrl = f.optString("url");
            r.apkName = f.optString("name");
            r.apkSize = f.optLong("size");
            break;
        }
        return markNewer(r);
    }

    private static String refusal(int code, String repo) {
        switch (code) {
            case 404: return L.f(R.string.upd_not_found, repo);
            case 401: return L.s(R.string.upd_token_invalid);
            case 403: return L.s(R.string.upd_refused);
            default: return L.f(R.string.upd_unexpected, code);
        }
    }

    /** preferenza «Aggiornamenti anche con i dati dell'auto» (preferenze «mg4launcher», spenta di serie) */
    public static final String K_MOBILE = "aggiornamentiDatiAuto";

    /** rete buona per gli aggiornamenti: Wi-Fi con Internet, oppure qualsiasi rete se l'utente lo permette (21/11/2026) */
    private boolean netAllowed() {
        if (NetPriority.wifiOk()) return true;
        boolean mobile = app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getBoolean(K_MOBILE, false);
        return mobile && NetPriority.internetOk();
    }

    // ------------------------------------------------------------------ scaricamento e installazione

    /** scarica l'APK della versione e lo installa */
    public void install(Release r, String token) {
        if (busy || r == null || r.apkUrl == null) return;
        if (HomeMode.officina(app)) return;   // modalità officina: niente aggiornamenti
        if (!netAllowed()) {                  // l'APK (oltre 10 MB) solo in Wi-Fi, salvo l'interruttore
            show(L.it() ? "Collegati a un Wi-Fi con Internet per scaricare l'aggiornamento"
                    : "Connect to a Wi-Fi with Internet to download the update", r, false);
            Diag.put("aggiornamenti.download", "rimandato: solo Wi-Fi");
            return;
        }
        showAt(0, L.f(R.string.upd_downloading, r.tag), r, true);
        worker.post(() -> {
            byte[] apk;
            try {
                apk = fetch(r, token);
            } catch (GitHubApi.Refused e) {
                String why = e.got >= 0 ? e.got + "/" + r.apkSize + " byte" : L.f(R.string.upd_unexpected, e.code);
                show(L.f(R.string.upd_download_failed, why), r, false);
                Diag.error("aggiornamenti.download", why);
                return;
            } catch (Exception e) {
                show(L.f(R.string.upd_download_failed, explain(e)), r, false);
                Diag.error("aggiornamenti.download", Diag.trace(e));
                return;
            }
            Diag.put("aggiornamenti.scaricati", apk.length + " byte");
            if (!GitHubApi.looksLikeApk(apk)) {
                show(L.f(R.string.upd_invalid_apk, apk.length), r, false);
                Diag.error("aggiornamenti.download", "file non valido, " + apk.length + " byte");
                return;
            }
            String version = versionInside(apk);
            if (version == null) {
                show(L.s(R.string.upd_wrong_package), r, false);
                return;
            }
            // 25/11/2026 (utente, chat B): l'installazione riavvia il launcher; i consumi si salvano subito
            try {
                EnergyMonitor.saveNow();
            } catch (Exception e) {
                Diag.put("aggiornamenti.consumi", "non salvati: " + e);
            }
            show(L.f(R.string.upd_installing, version), r, true);
            try {
                startSession(apk);
            } catch (Exception e) {
                show(L.f(R.string.upd_install_failed, explain(e)), r, false);
                Diag.error("aggiornamenti.installazione", Diag.trace(e));
            }
        });
    }

    /** API di GitHub; per un APK del repository, se non arriva un APK valido, raw.githubusercontent.com */
    private byte[] fetch(Release r, String token) throws Exception {
        GitHubApi.Progress progress = pct -> showAt(pct, L.f(R.string.upd_download_pct, r.tag, pct), r, true);
        Exception firstTry;
        try {
            byte[] b = GitHubApi.download(r.apkUrl, token, r.inRepo ? GitHubApi.RAW : GitHubApi.BINARY, r.apkSize, progress);
            if (!r.inRepo || GitHubApi.looksLikeApk(b)) return b;
            firstTry = new IOException("non è un APK (" + b.length + " byte)");
        } catch (Exception e) {
            firstTry = e;
        }
        if (!r.inRepo || r.repo.isEmpty()) throw firstTry;
        Diag.error("aggiornamenti.download", "API GitHub: " + explain(firstTry) + " → provo raw.githubusercontent.com");
        return GitHubApi.download("https://raw.githubusercontent.com/" + r.repo + "/main/" + r.path, "", GitHubApi.BINARY,
                r.apkSize, progress);
    }

    /**
     * Versione contenuta nell'APK, se è proprio un aggiornamento di questo launcher (null se è un altro pacchetto).
     * Android lo legge solo da un file: se non si riesce a scriverlo in nessuna cartella il controllo si salta
     * (la sessione di installazione accetta comunque solo questo pacchetto).
     */
    private String versionInside(byte[] apk) {
        for (File dir : new File[]{app.getCacheDir(), app.getFilesDir(), app.getExternalCacheDir()}) {
            if (dir == null) continue;
            File f = new File(dir, "update-check.apk");
            try {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                try (OutputStream out = new FileOutputStream(f)) {
                    out.write(apk);
                }
                PackageInfo info = app.getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
                return info != null && app.getPackageName().equals(info.packageName) ? info.versionName : null;
            } catch (Exception e) {
                Diag.error("aggiornamenti.controllo", dir + ": " + explain(e));
            } finally {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
        return L.s(R.string.upd_new_version);
    }

    private void startSession(byte[] apk) throws Exception {
        PackageInstaller installer = app.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(app.getPackageName());
        params.setSize(apk.length);
        // memoria interna esplicita: il firmware MG blocca le app non di sistema sull'archivio «automatico»
        params.setInstallLocation(PackageInfo.INSTALL_LOCATION_INTERNAL_ONLY);
        try {   // come adb install -r -f: sostituisci (0x2) e memoria interna (0x10); campo nascosto
            java.lang.reflect.Field flags = PackageInstaller.SessionParams.class.getField("installFlags");
            flags.setInt(params, flags.getInt(params) | 0x2 | 0x10);
        } catch (Throwable t) {
            Diag.error("aggiornamenti.flag", t.toString());
        }
        int id = installer.createSession(params);
        try (PackageInstaller.Session s = installer.openSession(id)) {
            try (OutputStream out = s.openWrite("base.apk", 0, apk.length)) {
                out.write(apk);
                s.fsync(out);
            }
            stopListening();   // un esito di prima rimasto in attesa
            app.registerReceiver(outcome, new IntentFilter(ACTION_RESULT), PERM_RESULT, null);
            session = id;
            Intent back = new Intent(ACTION_RESULT).setPackage(app.getPackageName());
            s.commit(PendingIntent.getBroadcast(app, id, back, PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
        } catch (Exception e) {
            stopListening();
            try {
                installer.abandonSession(id);
            } catch (Exception ignored) {
                // sessione già chiusa
            }
            throw e;
        }
    }

    private void stopListening() {
        try {
            app.unregisterReceiver(outcome);
        } catch (Exception ignored) {
            // non era registrato
        }
    }

    /** esito della sessione di installazione */
    private final BroadcastReceiver outcome = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            int id = i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
            if (session >= 0 && id >= 0 && id != session) return;   // di un'altra sessione
            int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {   // Android vuole la conferma: la sua schermata
                Object confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm instanceof Intent) {
                    try {
                        app.startActivity(((Intent) confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception e) {
                        Diag.error("aggiornamenti.conferma", e.toString());
                    }
                }
                show(L.s(R.string.upd_confirm), null, true);
                return;
            }
            stopListening();
            if (status == PackageInstaller.STATUS_SUCCESS) {
                show(L.s(R.string.upd_installed), null, false);
                return;
            }
            String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            Diag.error("aggiornamenti.installazione", "stato " + status + ": " + msg);
            show(L.f(R.string.upd_install_failed, msg != null ? msg : L.f(R.string.upd_error_code, status)), null, false);
        }
    };

    private static String explain(Exception e) {
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : " – " + m);
    }

    // ------------------------------------------------------------------ versioni

    /**
     * Confronto di versioni numero per numero: i pezzi sono separati da «.» o «-» e di ogni pezzo contano solo le
     * cifre (così «1.0.2-beta1» è 1, 0, 2, 1 e «v0.3.0» è 0, 3, 0). Un pezzo senza cifre vale 0, i pezzi mancanti 0.
     */
    static int compare(String a, String b) {
        int[] x = numbers(a), y = numbers(b);
        for (int i = 0, n = Math.max(x.length, y.length); i < n; i++) {
            int p = i < x.length ? x[i] : 0, q = i < y.length ? y[i] : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    private static int[] numbers(String v) {
        String[] pieces = (v == null ? "" : v).split("[.\\-]");
        int[] out = new int[pieces.length];
        for (int i = 0; i < pieces.length; i++) {
            long n = 0;
            boolean any = false;
            for (int k = 0; k < pieces[i].length(); k++) {
                char ch = pieces[i].charAt(k);
                if (ch < '0' || ch > '9') continue;
                any = true;
                n = n * 10 + (ch - '0');
                if (n > Integer.MAX_VALUE) break;
            }
            out[i] = any && n <= Integer.MAX_VALUE ? (int) n : 0;
        }
        return out;
    }

}
