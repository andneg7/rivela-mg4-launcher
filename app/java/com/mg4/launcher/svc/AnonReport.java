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
 * 14/12/2026 (l'utente «esattamente come Rivela 360 pubblica»): stesse regole di Rivela 360 ({@code LogShare} e
 * {@code AutoReport} di rivela360-src), stesso postino.
 * <p>Il build pubblico non ha token: il rapporto va con un POST HTTPS al «postino» (Cloudflare Worker di Rivela 360,
 * {@link AnonConfig#URL}, campo {@code app=launcher}), che lo scrive nella cartella {@code launcher/<codice>/} della
 * repository dei log. Nel build dell'utente {@code AnonConfig.URL} è vuoto: questa classe non fa niente e restano
 * {@link LogUploader} e {@link LogChannel} come prima.
 * <p><b>Consenso, come Rivela 360.</b> Due interruttori, spenti di serie: «Invia rapporti di diagnosi (anonimi)» (vale per
 * il tasto «Manda il rapporto») e «Invio automatico in caso di anomalia» (serve anche il primo). Al primo avvio il
 * launcher chiede una volta: «Sì» li accende tutti e due, «No» li lascia spenti (MainActivity). Si cambiano in
 * Impostazioni › Sistema › Diagnostica e log.
 * <p><b>Cosa contiene</b> (lo stesso rapporto leggero a mano e in automatico). Versione del launcher, di Android e del
 * firmware della radio, lingua, i valori del registro di {@link Diag}, gli ultimi 300 eventi e gli errori recenti, con il
 * codice casuale di 12 caratteri dell'installazione. <b>Cosa non contiene.</b> Niente logcat, niente crash delle altre
 * app, niente nome; le voci del registro su posizione, navigazione, telefono, messaggi, contatti, Bluetooth, Wi-Fi, rete,
 * targa, ricariche e canali/chiavi sono tolte intere ({@link #DROP_KEY}); nel resto {@link #clean} toglie e-mail,
 * indirizzi web (resta solo il nome del sito), telaio, targhe, coordinate, MAC, IP, numeri di telefono, testi tra
 * virgolette, codici lunghi, la targa scritta in Impostazioni e il codice dei log dell'utente.
 * <p><b>Invio automatico, come {@code AutoReport} di Rivela 360.</b> Solo quando c'è un problema (errore nuovo nel
 * registro o crash del processo, quest'ultimo mandato all'avvio dopo): 30 secondi dopo, così nel rapporto finisce anche
 * quello che succede subito dopo. Al massimo 3 al giorno (giorno del telefono), uno ogni 2 ore, lo stesso motivo una volta
 * ogni 12 ore; in più il limite di 6 al giorno del postino, in comune con l'invio a mano. Senza rete il problema resta in
 * attesa (uno solo, il primo) e si riprova al giro dopo e all'avvio. All'accensione non parte niente da solo. Su
 * emulatore, telefono o firmware sconosciuto non parte.
 */
public final class AnonReport {
    private static final String PREFS = "mg4launcher";
    private static final String KEY_ON = "anon_invio", KEY_AUTO = "anon_auto", KEY_ASKED = "anon_chiesto", KEY_ID = "anon_id";
    private static final String KEY_DAY = "anon_giorno", KEY_COUNT = "anon_conta", KEY_LAST = "anon_ultimo", KEY_LAST_R = "anon_ultimo_";
    private static final String KEY_PENDING = "anon_attesa", KEY_PENDING_AT = "anon_attesa_dal";
    private static final String KEY_TRIES = "anon_attesa_prove", KEY_NEXT = "anon_attesa_dopo";
    private static final long TICK_MS = 30_000, FIRST_MS = 20_000, DELAY_MS = 30_000;
    private static final long MIN_GAP_MS = 2 * 3600_000L, SAME_GAP_MS = 12 * 3600_000L;
    private static final int MAX_DAY = 3, MAX_EVENTS = 300, MAX_CHARS = 250_000, TIMEOUT_MS = 20_000, ATTEMPTS = 3;
    private static final long ATTEMPT_PAUSE_MS = 10_000;
    /** errori che non sono di rete (postino 5xx, eccezioni): al massimo 4 prove, con pausa 5, 10, 20 minuti, poi il problema si lascia */
    private static final int MAX_TRIES = 4;
    private static final long RETRY_BASE_MS = 5 * 60_000L;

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

    private final Context app;
    private final SharedPreferences prefs;
    private HandlerThread thread;
    private Handler worker;
    private long errorsSeen;
    private Thread.UncaughtExceptionHandler previousHandler;

    public AnonReport(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** true solo nel build pubblico (indirizzo del postino scritto da build.sh) */
    public static boolean available() {
        return AnonConfig.URL.startsWith("https://");
    }

    /** primo interruttore: «Invia rapporti di diagnosi (anonimi)» (serve al tasto «Manda il rapporto» e all'invio automatico) */
    public static boolean enabled(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false);
    }

    /** secondo interruttore: «Invio automatico in caso di anomalia»; vale solo con il primo acceso */
    public static boolean autoEnabled(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return p.getBoolean(KEY_ON, false) && p.getBoolean(KEY_AUTO, false);
    }

    /** Il primo interruttore; spento, si spegne anche quello automatico (come in Rivela 360 non si può mandare da soli senza l'altro). */
    public static void setEnabled(Context c, boolean on) {
        SharedPreferences.Editor e = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).putBoolean(KEY_ASKED, true);
        if (!on) e.putBoolean(KEY_AUTO, false).remove(KEY_PENDING).remove(KEY_TRIES).remove(KEY_NEXT);
        e.apply();
        Diag.put("anon.invio", on ? "acceso" : "spento");
    }

    public static void setAuto(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO, on).putBoolean(KEY_ASKED, true).apply();
        Diag.put("anon.auto", on ? "acceso" : "spento");
    }

    /** risposta «Sì» alla domanda del primo avvio: tutti e due gli interruttori (come Rivela 360) */
    public static void setBoth(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).putBoolean(KEY_AUTO, on).putBoolean(KEY_ASKED, true).apply();
        Diag.put("anon.invio", on ? "acceso (con l'invio automatico)" : "spento");
    }

    /** true se al primo avvio bisogna ancora chiedere il consenso (solo build pubblico, una volta sola) */
    public static boolean mustAsk(Context c) {
        return available() && !c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ASKED, false);
    }

    /** la domanda è stata fatta (anche se chiusa senza rispondere: resta spento) */
    public static void markAsked(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ASKED, true).apply();
    }

    /** codice dell'installazione, da dire a chi legge (es. in un issue su GitHub) */
    public static String code(Context c) {
        return installId(c.getApplicationContext());
    }

    /** codice casuale dell'installazione: 12 caratteri esadecimali, generato al primo uso (non è il telaio) */
    static String installId(Context c) {
        SharedPreferences prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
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
        // crash del processo: come in Rivela 360 resta «in attesa» e parte al prossimo avvio (commit: il processo sta per finire)
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new CrashMark(app, previousHandler));
        worker.postDelayed(tick, FIRST_MS);
        Diag.put("anon.invio", autoEnabled(app) ? "acceso (automatico)" : enabled(app) ? "acceso (solo a mano)" : "spento");
    }

    public void stop() {
        if (worker != null) worker.removeCallbacksAndMessages(null);
        if (thread != null) thread.quitSafely();
        worker = null;
        thread = null;
        // il gestore dei crash resta quello di prima solo se nessun altro ci si è messo sopra
        if (Thread.getDefaultUncaughtExceptionHandler() instanceof CrashMark) Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        previousHandler = null;
    }

    /** Scrive «crash» come problema in attesa (solo se l'invio automatico è acceso) e passa il crash al gestore di prima. */
    private static final class CrashMark implements Thread.UncaughtExceptionHandler {
        private final Context app;
        private final Thread.UncaughtExceptionHandler previous;

        CrashMark(Context app, Thread.UncaughtExceptionHandler previous) {
            this.app = app;
            this.previous = previous;
        }

        @Override
        public void uncaughtException(Thread thread, Throwable error) {
            try {
                if (autoEnabled(app)) {
                    app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_PENDING, "crash")
                            .putLong(KEY_PENDING_AT, System.currentTimeMillis()).remove(KEY_TRIES).remove(KEY_NEXT).commit();
                }
            } catch (Throwable ignored) {
                // durante il crash non si deve fare un secondo danno: il crash originale prosegue comunque
            }
            if (previous != null) previous.uncaughtException(thread, error);
        }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Handler w = worker;
            if (w == null) return;
            decide();
            w.postDelayed(this, TICK_MS);
        }
    };

    /** Ogni 30 secondi: c'è un problema da mandare? Solo sul thread del worker. */
    private void decide() {
        if (!autoEnabled(app)) return;
        long errors = Diag.errorCount();
        if (errors > errorsSeen) {
            errorsSeen = errors;
            String fresh = lastErrorReason();
            String waiting = prefs.getString(KEY_PENDING, "");
            if (waiting.isEmpty()) {
                setPending(fresh);
            } else if (!waiting.equals("crash") && !waiting.equals(fresh) && !allowed(waiting)) {
                // quello in attesa è bloccato dai limiti: un errore nuovo non si perde, prende il suo posto (il rapporto
                // contiene comunque gli errori recenti); il crash invece resta, è il motivo più importante
                prefs.edit().putString(KEY_PENDING, fresh).remove(KEY_TRIES).remove(KEY_NEXT).apply();
                Diag.put("anon.problema", fresh + " (al posto di " + waiting + ", bloccato dai limiti)");
            }
        }
        String reason = prefs.getString(KEY_PENDING, "");
        if (reason.isEmpty()) return;
        long now = System.currentTimeMillis();
        long since = prefs.getLong(KEY_PENDING_AT, now);
        if (since > now) since = now;   // orologio dell'auto tornato indietro
        if (now - since < DELAY_MS) return;
        long next = prefs.getLong(KEY_NEXT, 0);
        if (next > now + RETRY_BASE_MS * 8) next = 0;   // orologio dell'auto tornato indietro
        if (now < next) return;         // pausa dopo una prova fallita (non di rete)
        if (!allowed(reason)) return;   // resta in attesa: si riprova più tardi
        if (!Offline.canTry()) return;  // pausa comune di rete aperta
        try {
            int code = postWithRetry(app, name(app, reason), build(app));
            if (code == 200 || code == 201) {
                Offline.ok();
                clearPending();
                count(reason);
                Diag.put("anon.invio", reason + ": mandato alle " + stamp("HH:mm"));
            } else if (code == 429) {   // il postino dice che oggi basta: non si insiste
                clearPending();
                count(reason);
                Diag.put("anon.invio", reason + ": limite del giorno raggiunto (postino)");
            } else if (code >= 500 || code == 408) {   // guasto del postino: si riprova più tardi, senza contare
                retryLater(reason, "postino HTTP " + code);
            } else {   // 400 e simili: il rapporto non verrebbe accettato mai, inutile riprovare; non conta nei 3 al giorno
                clearPending();
                Diag.put("anon.invio", reason + ": postino HTTP " + code + " (rapporto lasciato)");   // put, non error: un errore qui farebbe un nuovo problema
            }
        } catch (Exception e) {
            // senza rete il problema resta in attesa, come in Rivela 360 (la pausa la gestisce Offline)
            if (!Offline.failed("rapporti anonimi", e)) retryLater(reason, Diag.netError(e));
        }
    }

    /** nuovo problema in attesa (uno solo alla volta) */
    private void setPending(String reason) {
        prefs.edit().putString(KEY_PENDING, reason).putLong(KEY_PENDING_AT, System.currentTimeMillis())
                .remove(KEY_TRIES).remove(KEY_NEXT).apply();
        Diag.put("anon.problema", reason);
    }

    private void clearPending() {
        prefs.edit().remove(KEY_PENDING).remove(KEY_TRIES).remove(KEY_NEXT).apply();
    }

    /** errore non di rete: pausa che raddoppia (5, 10, 20 minuti) e dopo {@link #MAX_TRIES} prove si lascia il problema */
    private void retryLater(String reason, String why) {
        int tries = prefs.getInt(KEY_TRIES, 0) + 1;
        if (tries >= MAX_TRIES) {
            clearPending();
            Diag.put("anon.invio", reason + ": non mandato dopo " + tries + " prove (" + why + ")");
            return;
        }
        prefs.edit().putInt(KEY_TRIES, tries).putLong(KEY_NEXT, System.currentTimeMillis() + (RETRY_BASE_MS << (tries - 1))).apply();
        Diag.put("anon.invio", reason + ": non mandato (" + why + "), prova " + tries + " di " + MAX_TRIES);
    }

    /** limiti del telefono: al giorno, distanza tra due invii, stesso problema (come {@code AutoReport.allowed} di Rivela 360) */
    private boolean allowed(String reason) {
        long now = System.currentTimeMillis();
        String day = stamp("yyyyMMdd");
        int n = day.equals(prefs.getString(KEY_DAY, "")) ? prefs.getInt(KEY_COUNT, 0) : 0;
        if (n >= MAX_DAY) return false;
        long last = prefs.getLong(KEY_LAST, 0), lastR = prefs.getLong(KEY_LAST_R + reason, 0);
        if (last > now) last = 0;     // orologio dell'auto tornato indietro
        if (lastR > now) lastR = 0;
        return now - last >= MIN_GAP_MS && now - lastR >= SAME_GAP_MS;
    }

    private void count(String reason) {
        long now = System.currentTimeMillis();
        String day = stamp("yyyyMMdd");
        int n = day.equals(prefs.getString(KEY_DAY, "")) ? prefs.getInt(KEY_COUNT, 0) : 0;
        prefs.edit().putString(KEY_DAY, day).putInt(KEY_COUNT, n + 1).putLong(KEY_LAST, now).putLong(KEY_LAST_R + reason, now).apply();
    }

    /** Il «dove» dell'ultimo errore (riga «hh:mm:ss  dove: messaggio» sotto «ERRORI RECENTI»), come parola corta per il nome del file. */
    private static String lastErrorReason() {
        String last = "";
        boolean inErrors = false;
        for (String row : Diag.dump().split("\n")) {
            if (row.equals("ERRORI RECENTI")) inErrors = true;
            else if (inErrors && row.matches("\\d\\d:\\d\\d:\\d\\d  .*")) last = row.substring(10);
        }
        int colon = last.indexOf(':');
        return cleanReason(colon > 0 ? last.substring(0, colon) : last);
    }

    /** parola corta in minuscolo per il nome del file (come {@code AutoReport.clean} di Rivela 360) */
    static String cleanReason(String r) {
        String s = r == null ? "" : r.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9-]", "-");
        if (s.isEmpty()) s = "problem";
        return s.length() > 24 ? s.substring(0, 24) : s;
    }

    /** nome del file come Rivela 360: «aaaa-mm-gg_hh-mm-ss_versione.txt», con «_auto-motivo» per quelli automatici */
    private static String name(Context app, String autoReason) {
        return stamp("yyyy-MM-dd_HH-mm-ss") + "_" + versionName(app).replace(' ', '-')
                + (autoReason != null ? "_auto-" + autoReason : "") + ".txt";
    }

    /**
     * Invio a mano («Manda il rapporto»): il rapporto leggero subito, senza anteprima e senza coda. Torna il codice HTTP del
     * postino. Da chiamare fuori dal thread principale. Non conta nei limiti del telefono (restano quelli del postino).
     */
    public static int sendManual(Context c) throws Exception {
        Context app = c.getApplicationContext();
        if (!enabled(app)) throw new IllegalStateException("off");
        int code = postWithRetry(app, name(app, null), build(app));
        Diag.put("anon.manuale", "HTTP " + code + " alle " + stamp("HH:mm"));
        return code;
    }

    /** fino a 3 tentativi a 10 secondi di distanza se la rete fa un intoppo (come {@code LogShare.send} di Rivela 360) */
    private static int postWithRetry(Context app, String fileName, String report) throws Exception {
        Exception last = null;
        for (int i = 0; i < ATTEMPTS; i++) {
            if (i > 0) Thread.sleep(ATTEMPT_PAUSE_MS);
            try {
                return post(app, fileName, report);
            } catch (java.net.UnknownHostException | java.net.SocketTimeoutException | java.net.ConnectException e) {
                last = e;   // errore di rete passeggero: si riprova
            }
        }
        throw last;
    }

    /** POST al postino. Torna il codice HTTP. */
    static int post(Context app, String fileName, String report) throws Exception {
        JSONObject body = new JSONObject()
                .put("app", "launcher")
                .put("id", installId(app))
                .put("name", fileName)
                .put("version", versionName(app))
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
    static String build(Context app) {
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<String> extra = new ArrayList<>();
        extra.add(new com.mg4.launcher.ui.Prefs(app).plate());
        extra.add(new com.mg4.launcher.ui.Prefs(app).testerName());
        extra.add(prefs.getString("log_id", ""));   // codice dei log del build dell'utente, se l'auto lo aveva
        String[] ex = extra.toArray(new String[0]);
        StringBuilder sb = new StringBuilder();
        sb.append("=== Rivela MG4 Launcher ").append(versionName(app)).append(" · rapporto anonimo ===\n");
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
            if (eq > 0 && !row.substring(0, eq).matches(".*\\s.*")) {
                // nuova voce (qualsiasi carattere nel nome, anche «/»): si tiene solo se il nome è semplice e non è tra quelle tolte
                String key = row.substring(0, eq);
                keep = key.matches("[A-Za-z0-9_.\\-]+") && !DROP_KEY.matcher(key).find();
            }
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
    static boolean keepEvent(String row) {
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

    static String versionName(Context app) {
        try {
            return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";   // il pacchetto del launcher c'è sempre: non succede
        }
    }

    static String stamp(String pattern) {
        return new SimpleDateFormat(pattern, Locale.ROOT).format(new Date());
    }
}
