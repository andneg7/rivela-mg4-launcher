package com.mg4.launcher.svc;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Registro del cambio gomme (26/11/2026, chat B, richiesta dell'utente). Per ogni cambio: data esatta, km dell'auto
 * (dall'odometro, modificabili a mano), tipo (estive, invernali, 4 stagioni), marca e modello, note. I km fatti da un
 * treno di gomme vanno dal suo cambio al cambio dopo; per quello montato adesso, fino ai km di oggi
 * ({@link EnergyMonitor#odometerKm()}).
 * <p>Come lo storico dei tagliandi ({@link Tagliando}), il registro sta in un file fuori dall'app ({@link #FILE}), così
 * resta anche se il launcher viene disinstallato; una copia resta nelle preferenze «gomme», per quando il file non si
 * può scrivere.
 */
public final class TyreLog {
    public static final int SUMMER = 0, WINTER = 1, ALL_SEASON = 2;
    private static final String[] CODES = {"estive", "invernali", "4stagioni"};

    /** file del registro, nella memoria condivisa (Documenti): non si cancella con la disinstallazione */
    public static final File FILE = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "RivelaMG4/gomme.txt");

    private static final String PREFS = "gomme", K_LIST = "registro";

    private final Context app;
    private final SharedPreferences sp;
    private List<Entry> cache;

    public TyreLog(Context c) {
        app = c.getApplicationContext();
        sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- un cambio: data (aaaammgg), km, tipo, marca e modello, note

    public static final class Entry {
        public final int date, km, type;
        public final String brand, notes;

        public Entry(int date, int km, int type, String brand, String notes) {
            this.date = date;
            this.km = km;
            this.type = type;
            this.brand = clean(brand);
            this.notes = clean(notes);
        }

        String line() {
            return String.format(Locale.ROOT, "%04d-%02d-%02d|%d|%s|%s|%s", date / 10000, date / 100 % 100, date % 100, km,
                    CODES[type], brand, notes);
        }

        static Entry parse(String line) {
            String[] p = line.split("\\|", 5);
            if (p.length < 3) return null;
            try {
                String[] d = p[0].trim().split("-");
                int date = Integer.parseInt(d[0]) * 10000 + Integer.parseInt(d[1]) * 100 + Integer.parseInt(d[2]);
                int type = -1;
                for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(p[2].trim())) type = i;
                if (type < 0) return null;
                return new Entry(date, Integer.parseInt(p[1].trim()), type, p.length > 3 ? p[3] : "", p.length > 4 ? p[4] : "");
            } catch (Exception e) {
                return null;   // riga rovinata o scritta a mano male: saltata (il resto del file si legge)
            }
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\n', ' ').replace('|', ' ').trim();
    }

    // ---- registro

    /** tutti i cambi, il più recente per primo */
    public List<Entry> history() {
        if (cache == null) cache = load();
        return new ArrayList<>(cache);
    }

    /** il treno montato adesso (il cambio più recente), null se nessuno */
    public Entry current() {
        List<Entry> l = history();
        return l.isEmpty() ? null : l.get(0);
    }

    /**
     * I km sono in ordine con le date? Un cambio con data prima di questa non può avere più km, uno dopo non può averne
     * meno (altrimenti i km percorsi verrebbero negativi). Il cambio con la stessa data viene sostituito e non conta.
     */
    public boolean kmInOrder(int date, int km) {
        for (Entry e : history()) {
            if (e.date < date && e.km > km) return false;
            if (e.date > date && e.km < km) return false;
        }
        return true;
    }

    /** salva un cambio (un altro con la stessa data viene sostituito) */
    public void add(int date, int km, int type, String brand, String notes) {
        List<Entry> list = history();
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).date == date) list.remove(i);
        list.add(new Entry(date, km, type, brand, notes));
        save(list);
        Diag.put("gomme.registro", list.size() + " cambi · salvato " + Tagliando.dateText(date) + " a " + Tagliando.km(km)
                + " · " + CODES[type]);
    }

    public void remove(int date) {
        List<Entry> list = history();
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).date == date) list.remove(i);
        save(list);
        Diag.put("gomme.registro", list.size() + " cambi · tolto " + Tagliando.dateText(date));
    }

    /**
     * km fatti dal treno del cambio in posizione {@code i} di {@link #history()}: fino al cambio dopo (quello in
     * posizione i − 1) o, per quello montato, fino ai km di oggi. -1 se i km di oggi non si conoscono.
     */
    public static int kmDriven(List<Entry> list, int i) {
        int end = i == 0 ? EnergyMonitor.odometerKm() : list.get(i - 1).km;
        if (end <= 0) return -1;
        return Math.max(0, end - list.get(i).km);
    }

    private static void sort(List<Entry> l) {
        Collections.sort(l, (a, b) -> a.date != b.date ? Integer.compare(b.date, a.date) : Integer.compare(b.km, a.km));
    }

    private List<Entry> load() {
        List<Entry> out = new ArrayList<>();
        String text = readFile();
        boolean fromFile = text != null;
        if (text == null) text = sp.getString(K_LIST, "");   // il file non si legge: copia nelle preferenze
        for (String line : text.split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            Entry e = Entry.parse(line);
            if (e != null) out.add(e);
        }
        sort(out);
        if (!fromFile && !out.isEmpty()) writeFile(out);   // il file mancava: lo rifà dalla copia
        return out;
    }

    private void save(List<Entry> list) {
        sort(list);
        cache = new ArrayList<>(list);
        StringBuilder b = new StringBuilder();
        for (Entry e : list) b.append(e.line()).append('\n');
        sp.edit().putString(K_LIST, b.toString()).apply();
        writeFile(list);
    }

    private String readFile() {
        ensurePermission();
        if (!FILE.isFile()) return null;
        try (FileInputStream in = new FileInputStream(FILE)) {
            byte[] buf = new byte[(int) Math.min(FILE.length(), 256 * 1024)];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            return new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Diag.put("gomme.file", "non letto: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private void writeFile(List<Entry> list) {
        ensurePermission();
        StringBuilder b = new StringBuilder("# Rivela MG4 Launcher: registro del cambio gomme (data|km|tipo|marca e modello|note)\n");
        b.append("# tipo: estive, invernali, 4stagioni\n");
        for (Entry e : list) b.append(e.line()).append('\n');
        try {
            File dir = FILE.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("cartella non creata");
            File tmp = new File(dir, "gomme.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(b.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!tmp.renameTo(FILE)) throw new IllegalStateException("rinomina non riuscita");
            Diag.put("gomme.file", "salvati " + list.size() + " cambi in " + FILE);
        } catch (Exception e) {
            Diag.put("gomme.file", "NON salvato: " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
    }

    /** permessi della memoria condivisa: il launcher se li concede da solo (firma di sistema), come per il tagliando */
    private void ensurePermission() {
        for (String p : new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE}) {
            if (app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) continue;
            try {
                PackageManager pm = app.getPackageManager();
                pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                        .invoke(pm, app.getPackageName(), p, android.os.Process.myUserHandle());
            } catch (Throwable e) {
                Throwable t = e.getCause() != null ? e.getCause() : e;
                Diag.put("gomme.permesso", p.substring(p.lastIndexOf('.') + 1) + " non concesso: " + t.getClass().getSimpleName());
            }
        }
    }
}
