package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 03/12/2026 (Chat N, coordinatore e l'utente): rapporti di diagnosi ANONIMI, solo nel build pubblico.
 * <p>Il build pubblico non ha token: il rapporto va con un POST HTTPS al «postino» (Cloudflare Worker di Rivela 360,
 * {@link AnonConfig#URL}, campo {@code app=launcher}), che lo scrive nella cartella {@code launcher/<codice>/} della
 * repository dei log. Nel build dell'utente {@code AnonConfig.URL} è vuoto: questa classe non fa niente e restano
 * {@link LogUploader} e {@link LogChannel} come prima.
 * <p><b>Consenso.</b> Spento di serie. Al primo avvio il launcher chiede una volta se mandarli (MainActivity); poi si
 * cambia in Impostazioni › Sistema › Diagnostica e log.
 * <p><b>Cosa contiene.</b> Versione del launcher, versione di Android e del firmware della radio, lingua, i valori del
 * registro di {@link Diag}, gli ultimi 150 eventi e gli errori recenti, con il codice casuale di 12 caratteri
 * dell'installazione. <b>Cosa non contiene.</b> Niente logcat, niente crash delle altre app, niente nome del tester;
 * le voci del registro su posizione, navigazione, telefono, messaggi, contatti, Bluetooth, Wi-Fi, rete, targa,
 * ricariche e canali/chiavi sono tolte intere ({@link #DROP_KEY}); nel resto {@link #clean} toglie e-mail, indirizzi
 * web (resta solo il nome del sito), telaio, targhe, coordinate, MAC, IP, numeri di telefono, testi tra virgolette,
 * codici lunghi, la targa scritta in Impostazioni e il codice dei log dell'utente.
 * <p><b>Quando.</b> Un controllo ogni 2 minuti: il primo all'accensione (appena l'auto risponde, al più tardi dopo
 * 3 minuti), poi solo dopo un errore nuovo, al massimo uno ogni 30 minuti e 6 al giorno in UTC (il limite del postino). Senza
 * rete si riprova al giro dopo; niente coda su disco. Su emulatore, telefono o firmware sconosciuto non parte.
 */
public final class AnonReport {
    private static final String PREFS = "mg4launcher";
    private static final String KEY_ON = "anon_invio", KEY_ASKED = "anon_chiesto", KEY_ID = "anon_id";
    private static final String KEY_DAY = "anon_giorno", KEY_COUNT = "anon_conta";
    private static final long TICK_MS = 2 * 60_000, FIRST_MIN_MS = 20_000, FIRST_MAX_MS = 3 * 60_000;
    private static final long ERROR_GAP_MS = 30 * 60_000;
    private static final int PER_DAY = 6, MAX_EVENTS = 150, MAX_CHARS = 120_000, TIMEOUT_MS = 20_000;
    private static final String CAR_READY_KEY = "veicolo.soc";

    /** Voci del registro tolte intere: il valore potrebbe dire chi è, dove è o con chi parla. */
    static final Pattern DROP_KEY = Pattern.compile("(?i)(targa|plate|tester|nome|name|telefon|phone|rubrica|contatt"
            + "|contact|chiamat|call|sms|messag|notific|bluetooth|(^|\\.)bt|dongle|wifi|wi-fi|ssid|mac|rete|net|dati\\."
            + "|interfac|gps|posiz|position|location|luogo|lat|lon|indirizz|address|casa|nav|percors|meteo|colonnin"
            + "|ricaric|charge|v2c|abrp|obd|canale|token|chiave|key|account|utente|user|email|telaio|(^|\\.)vin\\b|imei|iccid"
            + "|(^|\\.)sim|tbox|log\\.|schermo|foto|voce|registra|radio\\.(titolo|brano)|media\\.(titolo|brano|artista))");

    private static final Pattern[] SCRUB = {
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"),                       // e-mail
            Pattern.compile("(?i)(github_pat_|ghp_|gho_|ghs_)[A-Za-z0-9_]+"),                           // token
            Pattern.compile("\\b[A-HJ-NPR-Z0-9]{17}\\b"),                                                // telaio
            Pattern.compile("\\b[A-Z]{2}[ -]?\\d{3}[ -]?[A-Z]{2}\\b"),                                   // targa italiana
            Pattern.compile("-?\\d{1,3}[.,]\\d{3,}\\s*[,;/ ]\\s*-?\\d{1,3}[.,]\\d{3,}"),                // coordinate
            Pattern.compile("(?i)\\b(lat(itude)?|lon(g|gitude)?|lng)\\s*[=:]\\s*-?\\d{1,3}([.,]\\d+)?"),
            Pattern.compile("\\b([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\\b"),                             // MAC
            Pattern.compile("\\b([2-9]|[1-9]\\d|1\\d\\d|2[0-4]\\d|25[0-5])(\\.\\d{1,3}){3}\\b"),             // IPv4 (non 0.x/1.x: le versioni restano)
            Pattern.compile("(?i)\\b([0-9a-f]{1,4}:){3,7}[0-9a-f]{1,4}\\b"),                            // IPv6
            Pattern.compile("(?i)\\b[0-9a-f]{1,4}(:[0-9a-f]{1,4})*::([0-9a-f]{1,4}(:[0-9a-f]{1,4})*)?"), // IPv6 corto (fe80::1)
            Pattern.compile("\\+?\\d[\\d ]{7,}\\d"),                                                     // telefono
            Pattern.compile("\"[^\"\\n]{1,80}\""),                                                       // "testo" (SSID…)
            Pattern.compile("[«“][^»”\\n]{1,80}[»”]"),
            Pattern.compile("\\b[A-Za-z0-9_-]{32,}\\b"),                                                 // codici lunghi
            Pattern.compile("(?i)\\b(?=[0-9a-f]*[a-f])(?=[0-9a-f]*\\d)[0-9a-f]{8,}\\b"),                // id esadecimali
    };
    /** indirizzi web: resta solo il sito (niente percorso, parametri, codici) */
    private static final Pattern URL_RX = Pattern.compile("(?i)\\b(https?)://([A-Za-z0-9.-]+)[^\\s,;)»]*");
    private static final String REMOVED = "[tolto]";

    private static volatile AnonReport current;

    private final Context app;
    private final SharedPreferences prefs;
    private HandlerThread thread;
    private Handler worker;
    private long startedAt, lastErrorSendAt = -ERROR_GAP_MS, errorsAtLastSend;
    private boolean firstDone;

    public AnonReport(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        current = this;
    }

    /** true solo nel build pubblico (indirizzo del postino scritto da build.sh) */
    public static boolean available() {
        return AnonConfig.URL.startsWith("https://");
    }

    public static boolean enabled(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false);
    }

    public static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).putBoolean(KEY_ASKED, true).apply();
        Diag.put("anon.invio", on ? "acceso" : "spento");
        AnonReport r = current;
        Handler w = r != null ? r.worker : null;
        if (on && w != null) w.post(() -> r.firstDone = false);   // il primo rapporto parte al giro dopo
    }

    /** true se al primo avvio bisogna ancora chiedere il consenso (solo build pubblico, una volta sola) */
    public static boolean mustAsk(Context c) {
        return available() && !c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ASKED, false);
    }

    /** la domanda è stata fatta (anche se chiusa senza rispondere: resta spento) */
    public static void markAsked(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ASKED, true).apply();
    }

    /** codice casuale dell'installazione: 12 caratteri esadecimali, generato al primo uso (non è il telaio) */
    String installId() {
        String id = prefs.getString(KEY_ID, "");
        if (id.matches("[0-9a-f]{12}")) return id;
        byte[] b = new byte[6];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x & 0xff));
        id = sb.toString();
        prefs.edit().putString(KEY_ID, id).apply();
        return id;
    }

    public void start() {
        if (!available() || worker != null) return;
        String why = Firmware.notACar(app);
        if (why != null) {
            Diag.put("anon.invio", "non attivo: " + why);
            return;
        }
        thread = new HandlerThread("mg4-anon-report");
        thread.start();
        worker = new Handler(thread.getLooper());
        startedAt = SystemClock.elapsedRealtime();
        worker.postDelayed(tick, FIRST_MIN_MS);
        Diag.put("anon.invio", enabled(app) ? "acceso" : "spento");
    }

    public void stop() {
        if (worker != null) worker.removeCallbacksAndMessages(null);
        if (thread != null) thread.quitSafely();
        worker = null;
        thread = null;
        if (current == this) current = null;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Handler w = worker;
            if (w == null) return;
            decide();
            w.postDelayed(this, TICK_MS);
        }
    };

    /** Ogni 2 minuti: c'è un motivo per mandare adesso? Solo sul thread del worker. */
    private void decide() {
        if (!enabled(app)) return;
        long now = SystemClock.elapsedRealtime();
        if (!firstDone) {
            if (Diag.has(CAR_READY_KEY) || now - startedAt >= FIRST_MAX_MS) {
                if (send("accensione")) firstDone = true;
            }
            return;
        }
        if (Diag.errorCount() > errorsAtLastSend && now - lastErrorSendAt >= ERROR_GAP_MS) {
            if (send("errore nuovo")) lastErrorSendAt = now;
        }
    }

    /** true se il rapporto è partito o non va ripetuto (limite del giorno, rifiuto del postino). */
    private boolean send(String why) {
        // giorno in UTC, come il conto del postino (così il limite di 6 non scatta prima del previsto dopo mezzanotte)
        SimpleDateFormat utc = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        utc.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        String day = utc.format(new Date());
        if (!day.equals(prefs.getString(KEY_DAY, ""))) prefs.edit().putString(KEY_DAY, day).putInt(KEY_COUNT, 0).apply();
        int count = prefs.getInt(KEY_COUNT, 0);
        if (count >= PER_DAY) {
            Diag.putQuiet("anon.limite", "6 rapporti oggi: i prossimi domani");
            errorsAtLastSend = Diag.errorCount();
            return true;
        }
        if (!Offline.canTry()) return false;   // pausa comune di rete aperta: si riprova al giro dopo
        long errors = Diag.errorCount();
        try {
            int code = post(build());
            if (code == 200 || code == 201) {
                prefs.edit().putInt(KEY_COUNT, count + 1).apply();
                errorsAtLastSend = errors;
                Offline.ok();
                Diag.put("anon.invio", why + ": mandato alle " + stamp("HH:mm"));
                return true;
            }
            if (code == 429) {   // il postino dice che oggi basta
                prefs.edit().putInt(KEY_COUNT, PER_DAY).apply();
                errorsAtLastSend = errors;
                Diag.put("anon.invio", why + ": limite del giorno raggiunto (postino)");
                return true;
            }
            Diag.error("anon.invio", why + ": postino HTTP " + code);
            errorsAtLastSend = Diag.errorCount();   // questo errore non fa ripartire un altro invio
            return true;
        } catch (Exception e) {
            if (!Offline.failed("rapporti anonimi", e)) Diag.put("anon.invio", why + ": non mandato (" + Diag.netError(e) + ")");
            return false;
        }
    }

    private int post(String report) throws Exception {
        JSONObject body = new JSONObject()
                .put("app", "launcher")
                .put("id", installId())
                .put("name", stamp("yyyy-MM-dd_HH-mm-ss") + ".txt")
                .put("version", versionName())
                .put("report", report);
        byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection c = (HttpURLConnection) new URL(AnonConfig.URL).openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(data.length);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream o = c.getOutputStream()) {
                o.write(data);
            }
            int code = c.getResponseCode();
            InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
            if (in != null) in.close();
            return code;
        } finally {
            c.disconnect();
        }
    }

    // ------------------------------------------------------------------ il rapporto

    /** Il rapporto anonimo (inizia con «=== », come vuole il postino). */
    String build() {
        List<String> extra = new ArrayList<>();
        extra.add(new com.mg4.launcher.ui.Prefs(app).plate());
        extra.add(new com.mg4.launcher.ui.Prefs(app).testerName());
        extra.add(prefs.getString("log_id", ""));   // codice dei log del build dell'utente, se l'auto lo aveva
        String[] ex = extra.toArray(new String[0]);
        StringBuilder sb = new StringBuilder();
        sb.append("=== Rivela MG4 Launcher ").append(versionName()).append(" · rapporto anonimo ===\n");
        sb.append(stamp("dd/MM/yyyy HH:mm")).append(" · lingua ").append(Locale.getDefault().getLanguage()).append('\n');
        sb.append(clean("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") · " + Build.MODEL
                + " · " + Build.DISPLAY, ex)).append("\n\n");
        sb.append("===== VALORI =====\n").append(filterValues(Diag.dump(), ex)).append('\n');
        sb.append("===== EVENTI RECENTI =====\n").append(filterLines(Diag.recentEvents(MAX_EVENTS), ex));
        String s = sb.toString();
        return s.length() > MAX_CHARS ? s.substring(0, MAX_CHARS) + "\n(rapporto accorciato)\n" : s;
    }

    /** {@link Diag#dump}: righe «chiave = valore», poi «ERRORI RECENTI» con righe «hh:mm:ss  dove: messaggio». */
    static String filterValues(String dump, String[] extra) {
        StringBuilder sb = new StringBuilder();
        boolean inErrors = false, keep = false;
        for (String row : dump.split("\n", -1)) {
            if (row.isEmpty()) continue;
            if (row.equals("ERRORI RECENTI")) {
                inErrors = true;
                sb.append("\n===== ERRORI RECENTI =====\n");
                continue;
            }
            if (inErrors) {
                if (row.matches("\\d\\d:\\d\\d:\\d\\d  .*")) keep = keepEvent(row);   // altrimenti: riga dello stack
                if (keep) sb.append(clean(row, extra)).append('\n');
                continue;
            }
            int eq = row.indexOf(" = ");
            if (eq > 0 && row.substring(0, eq).matches("[A-Za-z0-9_.\\-]+")) keep = !DROP_KEY.matcher(row.substring(0, eq)).find();
            // riga senza «chiave = »: continua il valore di prima (stack degli errori), resta solo se resta quella
            if (keep) sb.append(clean(row, extra)).append('\n');
        }
        return sb.toString();
    }

    /** Eventi «hh:mm:ss  chiave = valore» o «hh:mm:ss  dove: messaggio». */
    static String filterLines(List<String> lines, String[] extra) {
        StringBuilder sb = new StringBuilder();
        boolean keep = false;
        for (String line : lines) {
            for (String row : line.split("\n")) {
                if (row.matches("\\d\\d:\\d\\d:\\d\\d  .*")) keep = keepEvent(row);
                if (keep) sb.append(clean(row, extra)).append('\n');
            }
        }
        return sb.toString();
    }

    /** la chiave (o il «dove» di un errore) dopo l'ora: si tiene se non è nell'elenco delle voci tolte */
    private static boolean keepEvent(String row) {
        if (!row.matches("\\d\\d:\\d\\d:\\d\\d  .*")) return false;
        String rest = row.substring(10);
        int cut = rest.indexOf(" = ");
        int colon = rest.indexOf(": ");
        if (cut < 0 || (colon >= 0 && colon < cut)) cut = colon;
        String key = cut > 0 ? rest.substring(0, cut) : rest;
        return key.matches("[A-Za-z0-9_.\\-]+") && !DROP_KEY.matcher(key).find();
    }

    /** Toglie dal testo quello che potrebbe identificare la persona, l'auto o il luogo. */
    static String clean(String s, String[] extra) {
        if (extra != null) {
            for (String x : extra) {
                if (x != null && x.trim().length() >= 3) s = s.replaceAll("(?i)" + Pattern.quote(x.trim()), REMOVED);
            }
        }
        s = URL_RX.matcher(s).replaceAll("$1://$2/...");
        for (Pattern p : SCRUB) s = p.matcher(s).replaceAll(REMOVED);
        return s;
    }

    private String versionName() {
        try {
            return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";   // il pacchetto del launcher c'è sempre: non succede
        }
    }

    private static String stamp(String pattern) {
        return new SimpleDateFormat(pattern, Locale.ROOT).format(new Date());
    }
}
