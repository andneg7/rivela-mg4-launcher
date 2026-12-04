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
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Promemoria a data e ora (27/11/2026, chat B, richiesta dell'utente: «temporale e liberamente impostabile, con un pop-up
 * di avviso»). Si impostano nel pannello «Cambio gomme» ({@code ui.TyreLogView}); all'ora scelta il launcher mostra un
 * avviso ({@code ui.ReminderPopup}) con il solo «OK». Un promemoria «ogni anno» dopo l'OK passa
 * all'anno dopo (es. invernali a metà ottobre, estive a metà aprile). Solo tempo, niente km.
 * <p>Come il registro gomme ({@link TyreLog}) i promemoria stanno in un file fuori dall'app ({@link #FILE}), così restano
 * dopo un aggiornamento e anche dopo una disinstallazione; una copia resta nelle preferenze «promemoria».
 * <p>Il campo {@code kind} dice di chi è: «gomme» (pannello Cambio gomme) o «tagliando» (pannello Tagliando, l'utente
 * 27/11 22:15); ogni pannello mostra solo i suoi.
 */
public final class Reminders {
    public static final String KIND_TYRES = "gomme", KIND_SERVICE = "tagliando";

    /** file dei promemoria, nella memoria condivisa (Documenti) */
    public static final File FILE = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "RivelaMG4/promemoria.txt");

    private static final String PREFS = "promemoria", K_LIST = "elenco";
    private static final String ONCE = "una-volta", YEARLY = "ogni-anno";

    private static Reminders shared;

    /** unico registro per tutto il launcher: il pannello e l'avviso vedono gli stessi dati */
    public static synchronized Reminders get(Context c) {
        if (shared == null) shared = new Reminders(c.getApplicationContext());
        return shared;
    }

    private final Context app;
    private final SharedPreferences sp;
    private List<Entry> cache;

    private Reminders(Context app) {
        this.app = app;
        sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- un promemoria: id (ms della creazione), data (aaaammgg), minuto del giorno, ogni anno, rinvio, tipo, testo

    public static final class Entry {
        public final long id;
        public final int date, minute;
        public final boolean yearly;
        /** rinviato fino a questo istante (ms), 0 = nessun rinvio */
        public final long snoozeUntil;
        public final String kind, text;

        Entry(long id, int date, int minute, boolean yearly, long snoozeUntil, String kind, String text) {
            this.id = id;
            this.date = date;
            this.minute = minute;
            this.yearly = yearly;
            this.snoozeUntil = snoozeUntil;
            this.kind = clean(kind).isEmpty() ? KIND_TYRES : clean(kind);
            this.text = clean(text);
        }

        /** istante della data e ora impostate (ora locale dell'auto) */
        public long dueAt() {
            return at(date, minute);
        }

        /** quando l'avviso compare davvero: la data impostata o, se rinviato, la fine del rinvio */
        public long showAt() {
            return Math.max(dueAt(), snoozeUntil);
        }

        public String timeText() {
            return Reminders.timeText(minute);
        }

        Entry with(int newDate, long newSnooze) {
            return new Entry(id, newDate, minute, yearly, newSnooze, kind, text);
        }

        String line() {
            return String.format(Locale.ROOT, "%d|%04d-%02d-%02d|%02d:%02d|%s|%d|%s|%s", id, date / 10000, date / 100 % 100,
                    date % 100, minute / 60, minute % 60, yearly ? YEARLY : ONCE, snoozeUntil, kind, text);
        }

        static Entry parse(String line) {
            String[] p = line.split("\\|", 7);
            if (p.length < 7) return null;
            try {
                String[] d = p[1].trim().split("-");
                int date = Integer.parseInt(d[0]) * 10000 + Integer.parseInt(d[1]) * 100 + Integer.parseInt(d[2]);
                String[] t = p[2].trim().split(":");
                int minute = Integer.parseInt(t[0]) * 60 + Integer.parseInt(t[1]);
                if (!validDate(date) || minute < 0 || minute >= 24 * 60) return null;
                return new Entry(Long.parseLong(p[0].trim()), date, minute, YEARLY.equals(p[3].trim()),
                        Long.parseLong(p[4].trim()), p[5], p[6]);
            } catch (Exception e) {
                return null;   // riga rovinata o scritta a mano male: saltata (il resto del file si legge)
            }
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\n', ' ').replace('|', ' ').trim();
    }

    // ---- date e ore

    /** istante di una data (aaaammgg) e di un minuto del giorno, nell'ora locale */
    public static long at(int date, int minute) {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(date / 10000, date / 100 % 100 - 1, date % 100, minute / 60, minute % 60, 0);
        return c.getTimeInMillis();
    }

    /** «09:00» */
    public static String timeText(int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }

    /** data vera (es. niente 31/02), dal 2020 al 2100; anche nel futuro */
    public static boolean validDate(int d) {
        int y = d / 10000, m = d / 100 % 100, day = d % 100;
        if (y < 2020 || y > 2100 || m < 1 || m > 12 || day < 1) return false;
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(y, m - 1, 1);
        return day <= c.getActualMaximum(Calendar.DAY_OF_MONTH);
    }

    /** la prossima volta (oggi compreso) che cade il giorno {@code day} del mese {@code month} (1-12) */
    public static int nextOccurrence(int month, int day) {
        int today = Tagliando.today();
        int d = today / 10000 * 10000 + month * 100 + day;
        return d >= today ? d : d + 10000;
    }

    /** la stessa data tra {@code months} mesi (il 31 diventa l'ultimo giorno del mese, se serve) */
    public static int plusMonths(int date, int months) {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(date / 10000, date / 100 % 100 - 1, 1);
        c.add(Calendar.MONTH, months);
        int day = Math.min(date % 100, c.getActualMaximum(Calendar.DAY_OF_MONTH));
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + day;
    }

    /** la data {@code days} giorni dopo */
    public static int plusDays(int date, int days) {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(date / 10000, date / 100 % 100 - 1, date % 100);
        c.add(Calendar.DAY_OF_MONTH, days);
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH);
    }

    /** inizio di domani (mezzanotte): «Domani» fa ricomparire l'avviso alla prima apertura del launcher di domani */
    public static long tomorrowStart(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.DAY_OF_MONTH, 1);
        return c.getTimeInMillis();
    }

    // ---- elenco

    /** tutti i promemoria, il prossimo per primo */
    public synchronized List<Entry> all() {
        if (cache == null) cache = load();
        return new ArrayList<>(cache);
    }

    /** il primo promemoria da mostrare adesso (data passata e nessun rinvio in corso), null se nessuno */
    public synchronized Entry firstDue(long now) {
        for (Entry e : all()) if (e.showAt() <= now) return e;
        return null;
    }

    /** false se c'è già lo stesso promemoria (stesso tipo, data, ora e testo): niente doppioni */
    public synchronized boolean add(int date, int minute, boolean yearly, String kind, String text) {
        List<Entry> list = all();
        String k = clean(kind).isEmpty() ? KIND_TYRES : clean(kind), t = clean(text);
        for (Entry e : list)
            if (e.date == date && e.minute == minute && e.kind.equals(k) && e.text.equalsIgnoreCase(t)) {
                Diag.put("promemoria.registro", "doppione non salvato " + Tagliando.dateShort(date) + " " + e.timeText());
                return false;
            }
        long id = System.currentTimeMillis();
        for (Entry e : list) if (e.id >= id) id = e.id + 1;   // id sempre unico
        Entry n = new Entry(id, date, minute, yearly, 0, kind, text);
        list.add(n);
        save(list);
        Diag.put("promemoria.registro", list.size() + " promemoria · aggiunto " + Tagliando.dateShort(date) + " " + n.timeText()
                + (yearly ? " ogni anno" : ""));
        return true;
    }

    public synchronized void remove(long id) {
        List<Entry> list = all();
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).id == id) list.remove(i);
        save(list);
        Diag.put("promemoria.registro", list.size() + " promemoria · tolto " + id);
    }

    /** «OK» sull'avviso: se è «ogni anno» passa all'anno dopo (fino a una data futura), altrimenti si toglie */
    public synchronized void done(long id, long now) {
        List<Entry> list = all();
        for (int i = 0; i < list.size(); i++) {
            Entry e = list.get(i);
            if (e.id != id) continue;
            if (!e.yearly) {
                list.remove(i);
                save(list);
                Diag.put("promemoria.avviso", "OK · tolto (una volta)");
                return;
            }
            int d = e.date;
            do d = plusMonths(d, 12); while (at(d, e.minute) <= now);
            list.set(i, e.with(d, 0));
            save(list);
            Diag.put("promemoria.avviso", "OK · prossimo " + Tagliando.dateShort(d) + " " + e.timeText());
            return;
        }
    }

    private static void sort(List<Entry> l) {
        Collections.sort(l, (a, b) -> a.showAt() != b.showAt() ? Long.compare(a.showAt(), b.showAt()) : Long.compare(a.id, b.id));
    }

    // ---- file e copia nelle preferenze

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
            byte[] buf = new byte[(int) Math.min(FILE.length(), 64 * 1024)];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            return new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Diag.put("promemoria.file", "non letto: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private void writeFile(List<Entry> list) {
        ensurePermission();
        StringBuilder b = new StringBuilder("# Rivela MG4 Launcher: promemoria (id|data|ora|una-volta/ogni-anno|rinviato fino a (ms)|tipo|testo)\n");
        for (Entry e : list) b.append(e.line()).append('\n');
        try {
            File dir = FILE.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("cartella non creata");
            File tmp = new File(dir, "promemoria.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(b.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!tmp.renameTo(FILE)) throw new IllegalStateException("rinomina non riuscita");
            Diag.put("promemoria.file", "salvati " + list.size() + " promemoria in " + FILE);
        } catch (Exception e) {
            Diag.put("promemoria.file", "NON salvato: " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
    }

    /** permessi della memoria condivisa: il launcher se li concede da solo (firma di sistema), come per le gomme */
    private void ensurePermission() {
        for (String p : new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE}) {
            if (app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) continue;
            try {
                PackageManager pm = app.getPackageManager();
                pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                        .invoke(pm, app.getPackageName(), p, android.os.Process.myUserHandle());
            } catch (Throwable e) {
                Throwable t = e.getCause() != null ? e.getCause() : e;
                Diag.put("promemoria.permesso", p.substring(p.lastIndexOf('.') + 1) + " non concesso: " + t.getClass().getSimpleName());
            }
        }
    }
}
