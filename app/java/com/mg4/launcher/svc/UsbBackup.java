package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 26/11/2026 (chat N): «Salva su USB» e «Ripristina da USB» di Impostazioni › Sistema.
 * <p>Sulla chiavetta, in {@value #FOLDER}/AAAA-MM-GG_hh-mm/:
 * <ul>
 *   <li>{@value #PREFS_FILE}: le impostazioni del launcher (tutte le SharedPreferences), <b>senza</b> token, chiavi e
 *   valori cifrati (vedi {@link #SECRET_KEY});</li>
 *   <li>{@value #DOCS_DIR}/: copia di Documenti/RivelaMG4 (consumi, ricariche, gomme, tagliandi…);</li>
 *   <li>{@value #WALLS_DIR}/: gli sfondi personali ritagliati (files/sfondi, giorno e notte; richiesta dell'utente 26/11);</li>
 *   <li>{@value #LOGS_DIR}/: un log completo fatto adesso più i log salvati in memoria.</li>
 * </ul>
 * Si prova prima la radice della chiavetta; se Android non lascia scrivere lì, la cartella dell'app sulla chiavetta
 * (Android/data/com.mg4.launcher/files), che si scrive sempre senza permessi. Il ripristino cerca in tutte e due.
 * Tutto da chiamare fuori dal thread principale.
 */
public final class UsbBackup {
    public static final String FOLDER = "RivelaMG4-backup";
    static final String PREFS_FILE = "impostazioni.json", DOCS_DIR = "documenti", LOGS_DIR = "log",
            WALLS_DIR = "sfondi";

    /** esiti */
    public static final int OK = 0, NO_STICK = 1, NO_SPACE = 2, NOT_WRITABLE = 3, BAD_BACKUP = 4, FAILED = 5;

    /** chiavi mai copiate: token, chiavi delle API, valori cifrati (non si decifrano dopo una reinstallazione), dati del canale */
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i)(.*(token|chiave|secret|segret|password|apikey).*|seg\\..*|log_id|ghRepo|dismissedUpdate|novitaVersione)");
    /** 14/12/2026: data dell'ultimo salvataggio riuscito (solo per Impostazioni, non va nel salvataggio) */
    private static final String LAST_PREFS = "usbUltimoSalvataggio", LAST_KEY = "quando";
    /** file delle preferenze che sono solo stato interno o cache: non si copiano */
    private static final Set<String> SKIP_PREFS = new HashSet<>(java.util.Arrays.asList(
            "mg4salvavita", "radio_repair", "loghiNonTrovati", LAST_PREFS));
    /** margine di spazio libero richiesto oltre ai file */
    private static final long SPARE_BYTES = 1024 * 1024;

    private UsbBackup() { }

    /** Esito di un salvataggio o di un ripristino. */
    public static final class Result {
        public int code = FAILED;
        /** cartella del salvataggio (o null) */
        public File dir;
        public int prefs, files, walls;
        public String error = "";
    }

    /** Un salvataggio trovato sulla chiavetta. */
    public static final class Backup {
        public final File dir;
        public final long time;

        Backup(File dir, long time) {
            this.dir = dir;
            this.time = time;
        }
    }

    // ------------------------------------------------------------------ dove sono i dati

    /** Ora dell'ultimo salvataggio su USB riuscito, 0 se mai fatto (Impostazioni › «I tuoi dati»). */
    public static long lastSaved(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(LAST_PREFS, Context.MODE_PRIVATE).getLong(LAST_KEY, 0L);
    }

    /** {numero di file, byte} di Documenti/RivelaMG4 (consumi, ricariche, viaggi, gomme, tagliandi…). Fuori dal thread principale. */
    public static long[] docsInfo() {
        List<File> docs = new ArrayList<>();
        listFiles(DocsFile.DIR, docs, 0);
        long bytes = 0;
        for (File f : docs) bytes += f.length();
        return new long[]{docs.size(), bytes};
    }

    // ------------------------------------------------------------------ chiavetta

    /** Volumi montati sotto /storage che non sono la memoria interna (come per gli sfondi e i video). */
    static List<File> sticks() {
        List<File> out = new ArrayList<>();
        File[] roots = new File("/storage").listFiles();
        if (roots != null) for (File r : roots) {
            String n = r.getName();
            if (n.equals("emulated") || n.equals("self") || !r.isDirectory() || !r.canRead()) continue;
            out.add(r);
        }
        Diag.put("backup.chiavette", out.isEmpty() ? "nessuna" : out.toString());
        return out;
    }

    public static boolean stickPresent() { return !sticks().isEmpty(); }

    /** Cartella dell'app sulla chiavetta {@code stick}, se Android la dà. */
    private static File appDirOn(Context c, File stick) {
        try {
            File[] all = c.getExternalFilesDirs(null);
            if (all != null) for (File d : all)
                if (d != null && d.getAbsolutePath().startsWith(stick.getAbsolutePath() + "/")) return d;
        } catch (Exception e) {
            Diag.put("backup.cartellaApp", e.getClass().getSimpleName());
        }
        return null;
    }

    /** Le due cartelle possibili dei salvataggi su una chiavetta: radice e cartella dell'app. */
    private static List<File> bases(Context c, File stick) {
        List<File> out = new ArrayList<>();
        out.add(new File(stick, FOLDER));
        File app = appDirOn(c, stick);
        if (app != null) out.add(new File(app, FOLDER));
        return out;
    }

    // ------------------------------------------------------------------ salvataggio

    public static Result save(Context ctx) {
        Context c = ctx.getApplicationContext();
        Result r = new Result();
        List<File> sticks = sticks();
        if (sticks.isEmpty()) {
            r.code = NO_STICK;
            Diag.put("backup.salva", "nessuna chiavetta");
            return r;
        }
        DocsFile.ensurePermission(c, "backup.permessi");
        String stamp = new SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.ROOT).format(new Date());
        byte[] prefs;
        try {
            JSONObject all = prefsJson(c, r);
            prefs = all.toString(1).getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            r.error = e.getClass().getSimpleName();
            Diag.error("backup.salva", "impostazioni non lette: " + e);
            return r;
        }
        byte[] log = Diag.buildLog(c).getBytes(StandardCharsets.UTF_8);
        List<File> docs = new ArrayList<>();
        listFiles(DocsFile.DIR, docs, 0);
        List<File> walls = wallFiles(wallsDir(c));
        List<File> logs = localLogs(c);
        long need = prefs.length + log.length + SPARE_BYTES;
        for (File f : docs) need += f.length();
        for (File f : logs) need += f.length();
        for (File f : walls) need += f.length();

        boolean writable = false, anySpace = false;
        for (File stick : sticks) for (File base : bases(c, stick)) {
            File dir = new File(base, stamp);
            if (!dir.isDirectory() && !dir.mkdirs()) continue;   // qui Android non lascia scrivere: si prova la prossima
            writable = true;
            if (dir.getUsableSpace() < need) {
                Diag.put("backup.spazio", dir + ": liberi " + dir.getUsableSpace() / 1024 + " kB, servono " + need / 1024 + " kB");
                //noinspection ResultOfMethodCallIgnored
                dir.delete();
                continue;
            }
            anySpace = true;
            try {
                r.files = 0;
                r.walls = 0;
                write(new File(dir, PREFS_FILE), prefs);
                File docDir = new File(dir, DOCS_DIR);
                for (File f : docs) {
                    String rel = f.getAbsolutePath().substring(DocsFile.DIR.getAbsolutePath().length() + 1);
                    copy(f, new File(docDir, rel));
                    r.files++;
                }
                for (File f : walls) {
                    copy(f, new File(new File(dir, WALLS_DIR), f.getName()));
                    r.walls++;
                }
                File logDir = new File(dir, LOGS_DIR);
                write(new File(logDir, "log-" + stamp + ".txt"), log);
                for (File f : logs) copy(f, new File(logDir, f.getName()));
                r.code = OK;
                r.dir = dir;
                c.getSharedPreferences(LAST_PREFS, Context.MODE_PRIVATE).edit().putLong(LAST_KEY, System.currentTimeMillis()).apply();
                Diag.put("backup.salva", dir + " · " + r.prefs + " impostazioni, " + r.files + " registri, " + r.walls
                        + " immagini degli sfondi, " + (logs.size() + 1) + " log");
                return r;
            } catch (Exception e) {
                r.error = e.getClass().getSimpleName();
                Diag.error("backup.salva", dir + ": " + e);
                deleteTree(dir);   // salvataggio a metà: meglio niente che un ripristino sbagliato
            }
        }
        r.code = !writable ? NOT_WRITABLE : !anySpace ? NO_SPACE : FAILED;
        Diag.put("backup.salva", "non riuscito: " + r.code + " " + r.error);
        return r;
    }

    /** Tutte le SharedPreferences del launcher, tranne i segreti: {file: {chiave: {t, v}}}. */
    private static JSONObject prefsJson(Context c, Result r) throws Exception {
        JSONObject files = new JSONObject();
        File dir = new File(c.getApplicationInfo().dataDir, "shared_prefs");
        File[] xs = dir.listFiles();
        if (xs != null) for (File x : xs) {
            String n = x.getName();
            if (!n.endsWith(".xml")) continue;
            n = n.substring(0, n.length() - 4);
            if (SKIP_PREFS.contains(n) || n.contains("WebView") || n.startsWith("demo-")) continue;
            JSONObject values = new JSONObject();
            for (Map.Entry<String, ?> e : c.getSharedPreferences(n, Context.MODE_PRIVATE).getAll().entrySet()) {
                if (SECRET_KEY.matcher(e.getKey()).matches()) continue;
                Object v = e.getValue();
                JSONObject o = new JSONObject();
                if (v instanceof String) o.put("t", "s").put("v", v);
                else if (v instanceof Boolean) o.put("t", "b").put("v", v);
                else if (v instanceof Integer) o.put("t", "i").put("v", v);
                else if (v instanceof Long) o.put("t", "l").put("v", v);
                else if (v instanceof Float) o.put("t", "f").put("v", ((Float) v).doubleValue());
                else if (v instanceof Set) {
                    JSONArray a = new JSONArray();
                    for (Object s : (Set<?>) v) a.put(String.valueOf(s));
                    o.put("t", "ss").put("v", a);
                } else continue;
                values.put(e.getKey(), o);
                r.prefs++;
            }
            if (values.length() > 0) files.put(n, values);
        }
        JSONObject root = new JSONObject();
        root.put("formato", 1);
        root.put("creato", new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY).format(new Date()));
        try {
            root.put("versione", c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName);
        } catch (Exception e) {
            Diag.put("backup.versione", e.getClass().getSimpleName());
        }
        root.put("preferenze", files);
        return root;
    }

    /** log salvati da «Salva log» e diagnostica.txt, nella memoria dell'app */
    private static List<File> localLogs(Context c) {
        List<File> out = new ArrayList<>();
        Set<String> names = new HashSet<>();
        File ext = null;
        try {
            ext = c.getExternalFilesDir(null);
        } catch (Exception e) {
            Diag.put("backup.log", "memoria esterna: " + e.getClass().getSimpleName());
        }
        for (File d : new File[]{ext, c.getFilesDir()}) {
            File[] fs = d == null ? null : d.listFiles();
            if (fs != null) for (File f : fs) {
                String n = f.getName();
                if (f.isFile() && (n.equals("diagnostica.txt") || (n.startsWith("mg4-launcher-log-") && n.endsWith(".txt")))
                        && names.add(n)) out.add(f);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ ripristino

    /** Salvataggi trovati su tutte le chiavette, il più recente per primo. */
    public static List<Backup> list(Context ctx) {
        Context c = ctx.getApplicationContext();
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.ROOT);
        List<Backup> out = new ArrayList<>();
        for (File stick : sticks()) for (File base : bases(c, stick)) {
            File[] ds = base.listFiles();
            if (ds != null) for (File d : ds) {
                if (!new File(d, PREFS_FILE).isFile()) continue;
                try {
                    out.add(new Backup(d, f.parse(d.getName()).getTime()));
                } catch (Exception e) {
                    out.add(new Backup(d, d.lastModified()));   // cartella rinominata a mano: vale la data del file
                }
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.time, a.time));
        Diag.put("backup.trovati", String.valueOf(out.size()));
        return out;
    }

    /** Rimette impostazioni e registri del salvataggio {@code b} (sovrascrive quelli di adesso). */
    public static Result restore(Context ctx, Backup b) {
        Context c = ctx.getApplicationContext();
        Result r = new Result();
        r.dir = b.dir;
        DocsFile.ensurePermission(c, "backup.permessi");
        JSONObject files;
        try {
            files = new JSONObject(new String(readAll(new File(b.dir, PREFS_FILE)), StandardCharsets.UTF_8))
                    .getJSONObject("preferenze");
        } catch (Exception e) {
            r.code = BAD_BACKUP;
            r.error = e.getClass().getSimpleName();
            Diag.error("backup.ripristina", b.dir + ": file delle impostazioni non letto: " + e);
            return r;
        }
        try {
            for (java.util.Iterator<String> it = files.keys(); it.hasNext(); ) {
                String n = it.next();
                if (SKIP_PREFS.contains(n)) continue;
                JSONObject values = files.getJSONObject(n);
                SharedPreferences.Editor ed = c.getSharedPreferences(n, Context.MODE_PRIVATE).edit();
                // 26/11/2026: copia fatta prima che si togliessero Pesca e Grafite: l'indice dello sfondo è quello
                // dell'elenco vecchio, così Prefs lo riconverte alla prossima lettura
                if (!values.has("sfondoElenco8")) ed.remove("sfondoElenco8");
                for (java.util.Iterator<String> ks = values.keys(); ks.hasNext(); ) {
                    String k = ks.next();
                    if (SECRET_KEY.matcher(k).matches()) continue;   // anche se qualcuno li ha scritti a mano nel file
                    JSONObject o = values.getJSONObject(k);
                    switch (o.getString("t")) {
                        case "s": ed.putString(k, o.getString("v")); break;
                        case "b": ed.putBoolean(k, o.getBoolean("v")); break;
                        case "i": ed.putInt(k, o.getInt("v")); break;
                        case "l": ed.putLong(k, o.getLong("v")); break;
                        case "f": ed.putFloat(k, (float) o.getDouble("v")); break;
                        case "ss": {
                            JSONArray a = o.getJSONArray("v");
                            Set<String> s = new HashSet<>();
                            for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
                            ed.putStringSet(k, s);
                            break;
                        }
                        default: continue;
                    }
                    r.prefs++;
                }
                if (!ed.commit()) throw new IllegalStateException("preferenze " + n + " non scritte");
            }
            File docDir = new File(b.dir, DOCS_DIR);
            List<File> docs = new ArrayList<>();
            listFiles(docDir, docs, 0);
            for (File f : docs) {
                String rel = f.getAbsolutePath().substring(docDir.getAbsolutePath().length() + 1);
                File dst = new File(DocsFile.DIR, rel);
                File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
                copy(f, tmp);
                if (!tmp.renameTo(dst)) throw new IllegalStateException("rinomina non riuscita: " + rel);
                r.files++;
            }
            // sfondi personali: solo i file del salvataggio (gli altri restano), poi le preferenze già rimesse li ritrovano
            File wallDst = wallsDir(c);
            for (File f : wallFiles(new File(b.dir, WALLS_DIR))) {
                File tmp = new File(wallDst, f.getName() + ".tmp");
                copy(f, tmp);
                if (!tmp.renameTo(new File(wallDst, f.getName()))) throw new IllegalStateException("rinomina non riuscita: " + f.getName());
                r.walls++;
            }
            r.code = OK;
            Diag.put("backup.ripristina", b.dir + " · " + r.prefs + " impostazioni, " + r.files + " registri, "
                    + r.walls + " immagini degli sfondi");
        } catch (Exception e) {
            r.code = FAILED;
            r.error = e.getClass().getSimpleName();
            Diag.error("backup.ripristina", b.dir + ": " + e);
        }
        return r;
    }

    // ------------------------------------------------------------------ file

    /** cartella degli sfondi personali, la stessa di {@code ui.Walls.dir} (memoria dell'app, files/sfondi) */
    private static File wallsDir(Context c) {
        return new File(c.getFilesDir(), "sfondi");
    }

    /** immagini salvate degli sfondi personali (giorno e notte), senza quella in preparazione nell'editor («nuovo-») */
    private static List<File> wallFiles(File dir) {
        List<File> out = new ArrayList<>();
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) {
            String n = f.getName();
            if (f.isFile() && n.endsWith(".jpg") && !n.startsWith("nuovo")) out.add(f);
        }
        return out;
    }

    /** file sotto {@code dir} (al massimo 3 livelli), senza i .tmp delle scritture a metà */
    private static void listFiles(File dir, List<File> out, int depth) {
        File[] fs = dir.listFiles();
        if (fs == null || depth > 3) return;
        for (File f : fs) {
            if (f.isDirectory()) listFiles(f, out, depth + 1);
            else if (f.isFile() && !f.getName().endsWith(".tmp")) out.add(f);
        }
    }

    private static void copy(File src, File dst) throws Exception {
        File p = dst.getParentFile();
        if (p != null && !p.isDirectory() && !p.mkdirs()) throw new IllegalStateException("cartella non creata: " + p);
        try (InputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[64 * 1024];
            for (int n = in.read(buf); n > 0; n = in.read(buf)) out.write(buf, 0, n);
            out.getFD().sync();   // la chiavetta si può togliere subito dopo
        }
    }

    private static void write(File dst, byte[] data) throws Exception {
        File p = dst.getParentFile();
        if (p != null && !p.isDirectory() && !p.mkdirs()) throw new IllegalStateException("cartella non creata: " + p);
        try (FileOutputStream out = new FileOutputStream(dst)) {
            out.write(data);
            out.getFD().sync();
        }
    }

    private static byte[] readAll(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            for (int n = in.read(buf); n > 0; n = in.read(buf)) b.write(buf, 0, n);
            return b.toByteArray();
        }
    }

    private static void deleteTree(File f) {
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) deleteTree(x);
        if (!f.delete() && f.exists()) Diag.put("backup.pulizia", "non cancellato: " + f);
    }
}
