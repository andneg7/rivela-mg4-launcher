package com.mg4.launcher.svc;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Environment;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Diagnostica del launcher (riscritta da capo il 18/11/2026). Tre raccolte in memoria:
 * <ul>
 *   <li><b>valori</b>: l'ultimo valore di ogni chiave ({@code put}, {@code putQuiet});</li>
 *   <li><b>eventi</b>: gli ultimi 400 cambiamenti ed errori, con l'ora;</li>
 *   <li><b>errori</b>: gli ultimi 40 errori, senza ripetere quello appena scritto.</li>
 * </ul>
 * Tutto va anche su logcat (tag MG4L). {@link #buildLog} mette insieme il rapporto che si salva o si invia: il formato
 * (titoli «===== … =====», righe «hh:mm:ss  chiave = valore») è quello che si legge per analizzare i log, non cambiarlo.
 */
public final class Diag {
    private static final String TAG = "MG4L";
    private static final int MAX_EVENTS = 400, MAX_ERRORS = 40;
    /** prima del 1/1/2025: con l'orologio così indietro nessun certificato risulta valido */
    private static final long CLOCK_TOO_OLD = 1735689600000L;
    /** righe di sistema che si ripetono a centinaia e non dicono niente sul launcher */
    private static final String[] NOISE = {"disconnect failed", "ioctl failed", "jdwp agent", "chatty", "gralloc",
            "Background concurrent copying", "Background young concurrent copying", "Explicit concurrent copying"};

    private static final Map<String, String> values = new TreeMap<>();
    private static final LinkedList<String> events = new LinkedList<>(), errors = new LinkedList<>();
    /** contatore dei cambiamenti: il file {@code diagnostica.txt} si riscrive solo se è cambiato qualcosa */
    private static long version, writtenVersion = -1;
    /** errori nuovi scritti dall'avvio (per i log automatici: un errore nuovo fa partire un invio) */
    private static long errorCount;

    private Diag() { }

    // ------------------------------------------------------------------ scrittura

    public static synchronized void put(String key, Object value) {
        String text = String.valueOf(value);
        if (text.equals(values.put(key, text))) return;
        version++;
        Log.i(TAG, key + " = " + text);
        addEvent(clock() + "  " + key + " = " + text);
    }

    /** Solo il valore, senza evento né logcat: per i numeri che cambiano di continuo. */
    public static synchronized void putQuiet(String key, Object value) {
        values.put(key, String.valueOf(value));
    }

    public static synchronized void error(String where, String msg) {
        version++;
        String what = where + ": " + msg;
        String line = clock() + "  " + what;
        Log.w(TAG, line);
        addEvent(line);
        if (!errors.isEmpty() && errors.getLast().endsWith(what)) return;   // lo stesso errore di seguito: una volta
        errors.addLast(line);
        errorCount++;
        if (errors.size() > MAX_ERRORS) errors.removeFirst();
    }

    /** Contatore dei cambiamenti del registro (29/11/2026: i log automatici non mandano due volte lo stesso). */
    public static synchronized long version() { return version; }

    /** Errori nuovi dall'avvio (lo stesso errore ripetuto di seguito conta una volta). */
    public static synchronized long errorCount() { return errorCount; }

    /** true se il registro ha già un valore per questa chiave. */
    public static synchronized boolean has(String key) { return values.containsKey(key); }

    private static void addEvent(String line) {
        events.addLast(line);
        if (events.size() > MAX_EVENTS) events.removeFirst();
    }

    // ------------------------------------------------------------------ testi per gli errori

    /**
     * Errore di rete leggibile: il messaggio più le cause interne («A ← B ← C», senza ripetizioni) e, se è un problema
     * di certificati con l'orologio dell'auto indietro, la data dell'auto.
     */
    public static String netError(Throwable e) {
        StringBuilder sb = new StringBuilder(message(e));
        int depth = 0;
        for (Throwable c = e.getCause(); c != null && depth < 4; c = c.getCause(), depth++) {
            String m = message(c);
            if (sb.indexOf(m) < 0) sb.append(" ← ").append(m);
        }
        if (certificateProblem(e) && System.currentTimeMillis() < CLOCK_TOO_OLD)
            sb.append(" · orologio dell'auto al ").append(format("dd/MM/yyyy"));
        return sb.toString();
    }

    private static String message(Throwable t) {
        return t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
    }

    private static boolean certificateProblem(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause())
            if (t instanceof javax.net.ssl.SSLException || t instanceof java.security.cert.CertificateException) return true;
        return false;
    }

    /** L'eccezione con le prime 12 righe dello stack, rientrate. */
    public static String trace(Throwable t) {
        StringWriter w = new StringWriter();
        t.printStackTrace(new PrintWriter(w));
        String[] rows = w.toString().split("\n");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(rows.length, 12); i++) {
            if (i > 0) sb.append("\n      ");
            sb.append(rows[i].trim());
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ lettura

    /** Valori attuali, uno per riga, e gli errori recenti. */
    public static synchronized String dump() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> v : values.entrySet()) sb.append(v.getKey()).append(" = ").append(v.getValue()).append('\n');
        if (!errors.isEmpty()) {
            sb.append("\nERRORI RECENTI\n");
            for (String e : errors) sb.append(e).append('\n');
        }
        return sb.toString();
    }

    private static synchronized String eventText() {
        StringBuilder sb = new StringBuilder();
        for (String e : events) sb.append(e).append('\n');
        return sb.toString();
    }

    /** 03/12/2026 (Chat N): gli ultimi {@code max} eventi, per il rapporto anonimo del build pubblico ({@link AnonReport}). */
    static synchronized List<String> recentEvents(int max) {
        int from = Math.max(0, events.size() - max);
        return new ArrayList<>(events.subList(from, events.size()));
    }

    /** Scrive {@code Android/data/com.mg4.launcher/files/diagnostica.txt}, solo se qualcosa è cambiato. */
    public static void save(Context c) {
        synchronized (Diag.class) {
            if (version == writtenVersion) return;
            writtenVersion = version;
        }
        try {
            File dir = c.getExternalFilesDir(null);
            if (dir == null) return;
            write(new File(dir, "diagnostica.txt"), bytes(format("dd/MM/yyyy HH:mm:ss") + "\n\n" + dump()));
        } catch (Exception e) {
            Log.w(TAG, "salvataggio diagnostica", e);
        }
    }

    // ------------------------------------------------------------------ rapporto completo

    /** Il rapporto: versione, valori attuali, eventi recenti, crash di tutte le app, logcat del launcher. */
    public static String buildLog(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("Rivela MG4 Launcher ").append(appVersion(c)).append('\n');
        sb.append(format("dd/MM/yyyy HH:mm:ss")).append('\n');
        sb.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(") · ")
                .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" · ").append(Build.DISPLAY).append('\n');
        // 27/11/2026: chi manda il log (canale in comune dei tester); riga assente se il nome è vuoto
        String tester = new com.mg4.launcher.ui.Prefs(c).testerName();
        if (!tester.isEmpty()) sb.append("Tester: ").append(tester).append('\n');
        sb.append('\n');
        section(sb, "VALORI ATTUALI", dump()).append('\n');
        section(sb, "EVENTI RECENTI", eventText()).append('\n');
        section(sb, "CRASH RECENTI (tutte le app)", crashLog()).append('\n');
        section(sb, "LOGCAT DEL LAUNCHER", ownLogcat());
        return sb.toString();
    }

    private static StringBuilder section(StringBuilder sb, String title, String body) {
        return sb.append("===== ").append(title).append(" =====\n").append(body);
    }

    private static String appVersion(Context c) {
        try {
            PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return p.versionName + " (" + p.versionCode + ")";
        } catch (Exception e) {
            return "?";
        }
    }

    /**
     * Le ultime 1500 righe di logcat del nostro processo (un'app legge sempre le proprie). Le righe MG4L restano tutte;
     * delle righe di sistema ripetitive resta solo la prima «Skipped … frames», le altre si contano.
     */
    private static String ownLogcat() {
        StringBuilder sb = new StringBuilder();
        int left = 0;
        boolean skippedShown = false;
        try {
            for (String row : run("logcat", "-d", "-v", "time", "-t", "1500", "--pid=" + android.os.Process.myPid())) {
                boolean keep;
                if (row.contains("MG4L")) keep = true;
                else if (row.contains("Skipped ") && row.contains(" frames")) {
                    keep = !skippedShown;
                    skippedShown = true;
                } else keep = !noise(row);
                if (keep) sb.append(row).append('\n');
                else left++;
            }
            if (left > 0) sb.append('(').append(left).append(" righe di sistema ripetitive non incluse)\n");
        } catch (Exception e) {
            sb.append("logcat non disponibile: ").append(e).append('\n');
        }
        return sb.toString();
    }

    static boolean noise(String row) {
        for (String n : NOISE) if (row.contains(n)) return true;
        return false;
    }

    /** Le ultime 300 righe del buffer dei crash (tutte le app: serve READ_LOGS, concesso dalla firma platform). */
    private static String crashLog() {
        StringBuilder sb = new StringBuilder();
        try {
            for (String row : run("logcat", "-d", "-b", "crash", "-v", "time", "-t", "300")) sb.append(row).append('\n');
        } catch (Exception e) {
            sb.append("non disponibile: ").append(e).append('\n');
        }
        return sb.length() > 0 ? sb.toString() : "nessuno\n";
    }

    private static List<String> run(String... cmd) throws Exception {
        Process p = Runtime.getRuntime().exec(cmd);
        List<String> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            for (String row = r.readLine(); row != null; row = r.readLine()) rows.add(row);
        }
        p.waitFor();
        return rows;
    }

    // ------------------------------------------------------------------ «Salva log»

    /** Dove è finito il log salvato. */
    public static final class Saved {
        /** almeno una copia è sulla chiavetta USB */
        public boolean onUsb;
        public final List<String> paths = new ArrayList<>();
    }

    /** cartelle dell'app dove provare a scrivere: quelle esterne (memoria condivisa, chiavetta) e per ultima l'interna */
    private static List<File> logDirs(Context c) {
        List<File> dirs = new ArrayList<>();
        try {
            File[] external = c.getExternalFilesDirs(null);
            if (external != null) {
                for (File d : external) {
                    if (d != null) dirs.add(d);
                }
            }
        } catch (Exception ignored) {
            // memoria esterna non disponibile: resta quella interna
        }
        dirs.add(c.getFilesDir());
        return dirs;
    }

    /**
     * «Salva log»: scrive il rapporto in ogni cartella dell'app disponibile (memoria interna, memoria condivisa e
     * chiavetta USB se c'è) e chiede anche l'invio al repository dei log. Da chiamare fuori dal thread principale.
     */
    public static Saved saveLog(Context c) {
        byte[] data = bytes(buildLog(c));
        String name = "mg4-launcher-log-" + format("yyyyMMdd-HHmmss") + ".txt";
        LogUploader.requestNow();
        File shared;
        try {
            shared = c.getExternalFilesDir(null);
        } catch (Exception e) {
            // nessuna memoria condivisa: nessuna cartella sarà presa per la chiavetta per sbaglio
            shared = null;
        }
        Saved out = new Saved();
        for (File dir : logDirs(c)) {
            File f = new File(dir, name);
            try {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                write(f, data);
            } catch (Exception e) {
                Log.w(TAG, "log non salvato in " + dir + ": " + e);
                continue;
            }
            out.paths.add(f.getAbsolutePath());
            if (onUsbStick(dir, shared)) out.onUsb = true;
        }
        put("log.salvato", out.paths.isEmpty() ? "nessuna cartella scrivibile" : out.paths.get(0));
        return out;
    }

    /** una memoria rimovibile, oppure un'altra memoria sotto /storage che non è quella condivisa interna */
    private static boolean onUsbStick(File dir, File shared) {
        try {
            if (Environment.isExternalStorageRemovable(dir)) return true;
        } catch (Exception ignored) {
            // cartella non riconosciuta come memoria: si guarda il percorso
        }
        String p = dir.getAbsolutePath();
        return shared != null && !dir.equals(shared) && p.startsWith("/storage/") && !p.startsWith("/storage/emulated");
    }

    // ------------------------------------------------------------------ piccoli aiuti

    private static String clock() { return format("HH:mm:ss"); }

    private static String format(String pattern) {
        return new SimpleDateFormat(pattern, Locale.ITALY).format(new Date());
    }

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    private static void write(File f, byte[] data) throws Exception {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(data);
        }
    }
}
