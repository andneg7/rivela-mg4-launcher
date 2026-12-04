package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/**
 * Log automatici verso il repository privato dei log su GitHub (logica nuova, 29/11/2026, l'utente).
 * <p><b>Dove.</b> Un file per invio: {@code SWI68/<codice dell'installazione>/<aaaa-mm-gg>/<hh-mm-ss>.txt}, al massimo
 * gli ultimi 400 kB del rapporto. La cartella non cambia: è quella da cui si leggono i log.
 * <p><b>Quando.</b> Non a orario fisso ma quando serve, controllando una volta al minuto:
 * <ul>
 *   <li>all'accensione, appena l'auto risponde (c'è la batteria nel registro), al più tardi dopo 3 minuti;</li>
 *   <li>dopo un errore nuovo, al massimo un invio ogni 10 minuti;</li>
 *   <li>ogni ora, ma solo se dall'ultimo invio nel registro è cambiato qualcosa (niente doppioni uguali);</li>
 *   <li>appena torna la rete, se c'è qualcosa in attesa; a mano con «Manda ora» (anche col log automatico spento).</li>
 * </ul>
 * <p><b>Senza rete.</b> I rapporti non mandati si accodano uno dietro l'altro in un file per giorno (cartella
 * {@code log-attesa}); quando la rete torna parte un file solo per giorno (le foto dello schermo aspettano a parte). Al massimo 3 MB in tutto: oltre si tolgono
 * i giorni più vecchi. Repository e token vengono da {@link LogChannel}; su emulatore, telefono o firmware sconosciuto
 * non si manda niente.
 */
public final class LogUploader {
    private static final String ROOT = "SWI68";
    private static final String PREFS = "mg4launcher", KEY_ON = "log_invio", KEY_ID = "log_id";
    private static final long TICK_MS = 60_000, FIRST_MIN_MS = 20_000, FIRST_MAX_MS = 3 * 60_000;
    private static final long ERROR_GAP_MS = 10 * 60_000, HOURLY_MS = 60 * 60_000, NET_SETTLE_MS = 5_000;
    private static final int REPORT_MAX = 400_000, WAITING_MAX = 3_000_000;
    /** chiave del registro che dice che i servizi dell'auto hanno risposto */
    private static final String CAR_READY_KEY = "veicolo.soc";

    /** esito di un invio, per il tasto «Manda ora» */
    public enum Outcome { SENT, WAITING, FAILED, UNAVAILABLE }

    public interface Done {
        /** sul thread principale; {@code detail}: ora dell'invio, oppure il motivo del problema */
        void done(Outcome o, String detail);
    }

    private static volatile LogUploader current;
    /** ora (hh:mm) dell'ultimo invio riuscito; vuota se non ce n'è ancora stato uno */
    private static volatile String sentAt = "";
    /** motivo dell'ultimo invio non riuscito (non la rete assente); vuoto se l'ultimo è andato bene */
    private static volatile String problem = "";
    /** true se ci sono rapporti in attesa della rete */
    private static volatile boolean waiting;

    private final Context app;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler worker;
    private ConnectivityManager.NetworkCallback netWatch;
    /** null finché non si sa; poi true su emulatore, telefono o firmware sconosciuto */
    private Boolean blocked;

    // stato della pianificazione (solo sul thread del worker)
    private long startedAt, lastSendAt = -HOURLY_MS, lastErrorSendAt = -ERROR_GAP_MS;
    private boolean firstDone;
    private long errorsAtLastSend, versionAtLastSend = -1;

    public LogUploader(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        current = this;
        LogChannel.init(app);
    }

    /** true se c'è un repository di destinazione e un token per scriverci */
    public static boolean configured() {
        return !LogChannel.repo().isEmpty() && LogChannel.token().length() > 10;
    }

    /** log automatici accesi (di serie sì) */
    public boolean enabled() { return prefs.getBoolean(KEY_ON, true); }

    public void setEnabled(boolean on) {
        prefs.edit().putBoolean(KEY_ON, on).apply();
        if (on && worker != null) worker.post(() -> send(false, "acceso"));
    }

    /** ora dell'ultimo invio riuscito («03:40»), vuota se non ce n'è stato ancora uno */
    public static String sentAt() { return sentAt; }

    /** motivo dell'ultimo invio non riuscito, vuoto se è andato bene */
    public static String problem() { return problem; }

    /** rapporti in attesa della rete */
    public static boolean waiting() { return waiting; }

    /** codice anonimo di questa installazione: 8 caratteri a caso, non il telaio */
    public String installId() {
        String id = prefs.getString(KEY_ID, "");
        if (!id.isEmpty()) return id;
        id = UUID.randomUUID().toString().substring(0, 8);
        prefs.edit().putString(KEY_ID, id).apply();
        return id;
    }

    public void start() {
        if (worker != null) return;
        thread = new HandlerThread("mg4-log-upload");
        thread.start();
        worker = new Handler(thread.getLooper());
        if (!configured()) {
            Diag.put("log.invio", "non configurato in questa versione");
            return;
        }
        startedAt = SystemClock.elapsedRealtime();
        worker.post(() -> {
            if (blocked()) return;
            moveOldQueue();
            waiting = hasWaiting();
            worker.postDelayed(tick, FIRST_MIN_MS);
        });
        watchNetwork();
    }

    public void stop() {
        if (netWatch != null) {
            try {
                ((ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE)).unregisterNetworkCallback(netWatch);
            } catch (Exception e) {
                Diag.put("log.rete", "callback non tolta: " + e);
            }
            netWatch = null;
        }
        if (worker != null) worker.removeCallbacksAndMessages(null);
        if (thread != null) thread.quitSafely();
        worker = null;
        thread = null;
    }

    /** «Salva log»: un invio subito, se i log automatici sono accesi */
    public static void requestNow() {
        LogUploader u = current;
        Handler w = u != null ? u.worker : null;
        if (w != null) w.post(() -> u.send(false, "salva log"));
    }

    /** «Manda ora»: parte anche con i log automatici spenti; l'esito vero arriva a {@code done}. */
    public static void sendNow(Done done) {
        LogUploader u = current;
        Handler w = u != null ? u.worker : null;
        if (w == null || !configured()) {
            done.done(Outcome.UNAVAILABLE, "");
            return;
        }
        w.post(() -> {
            Outcome o = u.send(true, "a mano");
            String detail = o == Outcome.SENT ? sentAt : problem;
            u.ui.post(() -> done.done(o, detail));
        });
    }

    /**
     * 29/11/2026 (l'utente, Chat N · cattura schermo): foto dello schermo dal pulsante della home. Va nella cartella del
     * giorno accanto ai log ({@code <hh-mm-ss>-schermo.jpg}); senza rete aspetta in {@code log-attesa} come file a sé.
     * L'immagine viene liberata qui.
     */
    public static void sendImage(android.graphics.Bitmap bmp) {
        LogUploader u = current;
        Handler w = u != null ? u.worker : null;
        if (w == null) {
            Diag.put("schermo.invio", "invio dei log non avviato");
            bmp.recycle();
            return;
        }
        w.post(() -> u.sendShot(bmp));
    }

    private void sendShot(android.graphics.Bitmap bmp) {
        byte[] jpg;
        try {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(400_000);
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, o);
            jpg = o.toByteArray();
        } catch (Exception e) {
            Diag.error("schermo.jpg", e.toString());
            return;
        } finally {
            bmp.recycle();
        }
        if (!configured() || blocked()) {
            Diag.put("schermo.invio", "non inviata: invio dei log disattivato");
            return;
        }
        Date now = new Date();
        String day = stamp("yyyy-MM-dd", now), name = stamp("HH-mm-ss", now) + "-schermo";
        if (Offline.canTry()) {
            try {
                upload(ROOT + "/" + installId() + "/" + day + "/" + name + ".jpg", jpg);
                Offline.ok();
                Diag.put("schermo.invio", "inviata alle " + stamp("HH:mm", new Date()) + " (" + jpg.length / 1024 + " kB)");
                flushWaiting(false);
                return;
            } catch (Exception e) {
                Diag.put("schermo.invio", Offline.failed("log", e) ? "niente rete: in attesa" : "non riuscita (" + Diag.netError(e) + "), in attesa");
            }
        } else Diag.put("schermo.invio", "niente rete: in attesa (" + jpg.length / 1024 + " kB)");
        try (OutputStream o = new FileOutputStream(new File(waitingDir(), day + "_" + name + ".jpg"))) {
            o.write(jpg);
        } catch (Exception e) {
            Diag.put("schermo.attesa", "non scritta: " + e);
            return;
        }
        trimWaiting();
        waiting = true;
    }

    // ------------------------------------------------------------------ quando mandare

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Handler w = worker;
            if (w == null) return;
            decide();
            w.postDelayed(this, TICK_MS);
        }
    };

    /** Una volta al minuto: c'è un motivo per mandare il log adesso? */
    private void decide() {
        long now = SystemClock.elapsedRealtime();
        if (!firstDone) {
            if (Diag.has(CAR_READY_KEY) || now - startedAt >= FIRST_MAX_MS) {
                firstDone = true;
                send(false, "accensione");
            }
            return;
        }
        if (Diag.errorCount() > errorsAtLastSend && now - lastErrorSendAt >= ERROR_GAP_MS) {
            lastErrorSendAt = now;
            send(false, "errore nuovo");
            return;
        }
        if (now - lastSendAt >= HOURLY_MS && Diag.version() != versionAtLastSend) send(false, "ogni ora");
    }

    /** Quando torna una rete con Internet si manda quello che aspettava (dopo qualche secondo per il DNS). */
    private void watchNetwork() {
        ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return;
        netWatch = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) {
                Handler w = worker;
                if (w != null && waiting) w.postDelayed(() -> flushWaiting(true), NET_SETTLE_MS);
            }
        };
        try {
            cm.registerNetworkCallback(new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), netWatch);
        } catch (Exception e) {
            netWatch = null;
            Diag.put("log.rete", "rete non osservata: " + e);
        }
    }

    // ------------------------------------------------------------------ invio

    private boolean blocked() {
        if (blocked != null) return blocked;
        String why = Firmware.notACar(app);
        blocked = why != null;
        if (blocked) {
            Diag.put("log.invio", "disattivato: " + why);
            File[] files = waitingDir().listFiles();
            if (files != null) for (File f : files) //noinspection ResultOfMethodCallIgnored
                f.delete();
            waiting = false;
        }
        return blocked;
    }

    /** Prepara il rapporto e prova a mandarlo; se non va resta in attesa. Solo sul thread del worker. */
    private Outcome send(boolean byHand, String why) {
        if (!configured()) return Outcome.UNAVAILABLE;
        if (blocked()) {
            problem = "auto non riconosciuta";
            return Outcome.FAILED;
        }
        if (!byHand && !enabled()) return Outcome.UNAVAILABLE;
        Date now = new Date();
        String day = stamp("yyyy-MM-dd", now), time = stamp("HH-mm-ss", now);
        byte[] report = report();
        long sentVersion = Diag.version(), sentErrors = Diag.errorCount();
        lastSendAt = SystemClock.elapsedRealtime();
        versionAtLastSend = sentVersion;
        errorsAtLastSend = sentErrors;

        if (!byHand && !Offline.canTry()) {   // pausa comune di rete aperta: si aspetta senza provare
            problem = "";   // niente rete non è un errore: il rapporto aspetta
            keep(day, time, report);
            Diag.put("log.invio", why + ": niente rete, in attesa");
            return Outcome.WAITING;
        }
        try {
            upload(ROOT + "/" + installId() + "/" + day + "/" + time + ".txt", report);
            Offline.ok();
            sentAt = stamp("HH:mm", new Date());
            problem = "";
            Diag.put("log.invio", why + ": mandato alle " + sentAt);
            flushWaiting(false);
            return Outcome.SENT;
        } catch (Exception e) {
            boolean net = Offline.failed("log", e);
            problem = net ? "" : Diag.netError(e);
            keep(day, time, report);
            Diag.put("log.invio", why + ": " + (net ? "niente rete" : "non mandato (" + problem + ")") + ", in attesa");
            return net ? Outcome.WAITING : Outcome.FAILED;
        }
    }

    /** Il rapporto di adesso: al massimo gli ultimi 400 kB (la fine è la più recente), col nome del tester in cima. */
    private byte[] report() {
        byte[] report = Diag.buildLog(app).getBytes(StandardCharsets.UTF_8);
        if (report.length <= REPORT_MAX) return report;
        byte[] tail = Arrays.copyOfRange(report, report.length - REPORT_MAX, report.length);
        String tester = new com.mg4.launcher.ui.Prefs(app).testerName();
        if (tester.isEmpty()) return tail;
        byte[] head = ("Tester: " + tester + " (log accorciato)\n\n").getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[head.length + tail.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(tail, 0, all, head.length, tail.length);
        return all;
    }

    // ------------------------------------------------------------------ attesa (un file per giorno)

    private File waitingDir() {
        File d = new File(app.getFilesDir(), "log-attesa");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** File del giorno: «aaaa-mm-gg_hh-mm-ss.txt», con l'ora del primo rapporto che ha aspettato. */
    private File dayFile(String day, String time) {
        File[] files = waitingDir().listFiles((d, name) -> name.startsWith(day + "_") && name.endsWith(".txt"));
        if (files != null && files.length > 0) return files[0];
        return new File(waitingDir(), day + "_" + time + ".txt");
    }

    /** Accoda il rapporto al file del suo giorno, poi tiene tutta l'attesa sotto i 3 MB. */
    private void keep(String day, String time, byte[] report) {
        File f = dayFile(day, time);
        String sep = (f.exists() ? "\n\n" : "") + "########## rapporto delle " + time.replace('-', ':')
                + " (mandato in ritardo, senza rete) ##########\n";
        try (OutputStream o = new FileOutputStream(f, true)) {
            o.write(sep.getBytes(StandardCharsets.UTF_8));
            o.write(report);
        } catch (Exception e) {
            Diag.put("log.attesa", "non scritto: " + e);
            return;
        }
        trimWaiting();
        waiting = true;
    }

    private void trimWaiting() {
        File[] files = oldestFirst(waitingDir().listFiles());
        long total = 0;
        for (File f : files) total += f.length();
        int i = 0;
        while (total > WAITING_MAX && i < files.length - 1) {   // i giorni più vecchi se ne vanno per primi
            total -= files[i].length();
            //noinspection ResultOfMethodCallIgnored
            files[i++].delete();
        }
        if (total > WAITING_MAX && files.length > 0) cutHead(files[files.length - 1]);
    }

    /** Un giorno solo oltre i 3 MB: si tiene la parte più recente. */
    private static void cutHead(File f) {
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            byte[] tail = new byte[WAITING_MAX];
            raf.seek(raf.length() - WAITING_MAX);
            raf.readFully(tail);
            raf.close();
            try (OutputStream o = new FileOutputStream(f, false)) {
                o.write(tail);
            }
        } catch (Exception e) {
            Diag.put("log.attesa", "non accorciato: " + e);
        }
    }

    private boolean hasWaiting() {
        File[] files = waitingDir().listFiles();
        return files != null && files.length > 0;
    }

    /** Manda i giorni in attesa, un file per giorno, dal più vecchio; al primo errore si ferma. */
    private void flushWaiting(boolean netBack) {
        if (!configured() || blocked()) return;
        File[] files = oldestFirst(waitingDir().listFiles());
        if (files.length == 0) {
            waiting = false;
            return;
        }
        for (File f : files) {
            String file = f.getName();
            int dot = file.lastIndexOf('.');
            String name = dot > 0 ? file.substring(0, dot) : file, ext = dot > 0 ? file.substring(dot) : ".txt";
            int cut = name.indexOf('_');
            if (cut <= 0) {   // nome che non viene da qui: via
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                continue;
            }
            try {
                upload(ROOT + "/" + installId() + "/" + name.substring(0, cut) + "/" + name.substring(cut + 1) + ext,
                        Files.readAllBytes(f.toPath()));
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                if (netBack) {
                    Offline.ok();
                    sentAt = stamp("HH:mm", new Date());
                    problem = "";
                }
                Diag.put("log.attesa", "mandato il giorno " + name.substring(0, cut));
            } catch (Exception e) {
                if (!Offline.failed("log", e)) Diag.put("log.attesa", "non mandato (" + Diag.netError(e) + ")");
                return;   // il resto al prossimo invio riuscito
            }
        }
        waiting = hasWaiting();
    }

    /** La coda delle versioni prima della 29/11 (un file per rapporto) passa nei file per giorno. */
    private void moveOldQueue() {
        File old = new File(app.getFilesDir(), "log-coda");
        File[] files = old.listFiles();
        if (files == null) return;
        for (File f : oldestFirst(files)) {
            String[] parts = f.getName().replace(".txt", "").split("~");   // SWI68~codice~giorno~ora
            try {
                if (parts.length == 4) keep(parts[2], parts[3], Files.readAllBytes(f.toPath()));
            } catch (Exception e) {
                Diag.put("log.attesa", "coda vecchia non letta: " + e);
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        //noinspection ResultOfMethodCallIgnored
        old.delete();
    }

    private static File[] oldestFirst(File[] files) {
        if (files == null) return new File[0];
        Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
        return files;
    }

    // ------------------------------------------------------------------ GitHub

    /** Crea il file nel repository (API «contents»). 422 = c'è già (un reinvio): va bene così. */
    private static void upload(String path, byte[] data) throws Exception {
        JSONObject body = new JSONObject()
                .put("message", "log " + path)
                .put("content", Base64.encodeToString(data, Base64.NO_WRAP));
        int code = GitHubApi.createFile(GitHubApi.contents(LogChannel.repo(), path), LogChannel.token(),
                body.toString().getBytes(StandardCharsets.UTF_8), "application/json; charset=utf-8", true);
        switch (code) {
            case 200:
            case 201:
                break;
            case 422:
                Diag.put("log.giàPresente", path);
                break;
            default:
                throw new Exception("HTTP " + code);
        }
    }

    private static String stamp(String pattern, Date d) {
        return new SimpleDateFormat(pattern, Locale.ROOT).format(d);
    }
}
