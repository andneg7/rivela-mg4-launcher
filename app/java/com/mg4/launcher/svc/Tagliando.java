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
 * Promemoria del tagliando e officina di fiducia (20/11/2026, al posto di MG Touchpoint).
 * <p>L'auto non dà i km al prossimo tagliando (verificato nel firmware R63: né il servizio veicolo né MG Touchpoint li
 * leggono). L'intervallo è fisso, quello della MG4 dell'utente: 24.000 km o 1 anno, vale il primo che arriva; i km
 * totali li dà l'auto ({@link EnergyMonitor#odometerKm()}).
 * <p>21/11/2026 (chat B, richiesta dell'utente): ogni tagliando si scrive con la <b>data esatta</b> e i <b>km esatti</b> e
 * si salva nello <b>storico</b>; l'ultimo tagliando è il più recente dello storico. Lo storico e i dati dell'officina
 * stanno in un file fuori dall'app ({@link #FILE}), così restano anche se il launcher viene disinstallato e si
 * riaprono reinstallandolo; una copia resta anche nelle preferenze «tagliando», per quando il file non si può scrivere.
 */
public final class Tagliando {
    /** 21/11/2026: intervallo fisso della MG4 dell'utente (libretto): 24.000 km o 1 anno, vale il primo */
    public static final int EVERY_KM = 24_000, EVERY_MONTHS = 12;
    /** avviso: arancione a meno di questi km o mesi, rosso quando è scaduto */
    public static final int NEAR_KM = 1_500, NEAR_MONTHS = 1;
    public static final int LEVEL_OK = 0, LEVEL_NEAR = 1, LEVEL_DUE = 2;

    /** file dello storico, nella memoria condivisa (Documenti): non si cancella con la disinstallazione */
    public static final File FILE = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "RivelaMG4/tagliandi.txt");

    private static final String PREFS = "tagliando";
    private static final String K_MONTH = "mese", K_KM = "km", K_NAME = "officina", K_HISTORY = "storico",
            K_HISTORY2 = "storico2", K_PHONE = "telefono", K_ADDRESS = "indirizzo";
    /** 27/11/2026 (l'utente): più officine; una riga per officina «nome|telefono|indirizzo», e quella scelta */
    private static final String K_SHOPS = "officine", K_SHOP_SEL = "officina_scelta";

    /** 27/11/2026 (chat B, l'utente): chiave inglese sulla scheda Auto della home quando mancano meno di questi km o giorni */
    private static final String K_WARN_KM = "avviso_km", K_WARN_DAYS = "avviso_giorni", K_ALERT_MUTED = "avviso_muto";
    public static final int[] WARN_KM_STEPS = {500, 1_000, 1_500, 2_000, 3_000, 5_000};
    public static final int[] WARN_DAYS_STEPS = {7, 15, 30, 60, 90};
    private static final int WARN_KM_DEF = 1_500, WARN_DAYS_DEF = 30;

    /** cresce a ogni salvataggio: un'altra istanza (es. la home) rilegge lo storico invece di usare la sua copia */
    private static volatile int version;

    private final Context app;
    private final SharedPreferences sp;
    private List<Entry> cache;
    private int cacheVersion = -1;

    public Tagliando(Context c) {
        app = c.getApplicationContext();
        sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- un tagliando: data esatta (aaaammgg), km, officina

    public static final class Entry {
        public final int date, km;
        public final String workshop;
        /** 27/11/2026 (l'utente): costo in centesimi di euro, -1 se non scritto */
        public final int costCents;

        public Entry(int date, int km, String workshop) {
            this(date, km, workshop, -1);
        }

        public Entry(int date, int km, String workshop, int costCents) {
            this.date = date;
            this.km = km;
            this.workshop = workshop == null ? "" : workshop;
            this.costCents = costCents;
        }

        /** mese come anno × 12 + mese (0 = gennaio) */
        public int month() { return (date / 10000) * 12 + (date / 100 % 100) - 1; }

        String line() {
            String w = workshop.replace('\n', ' ').replace('|', ' ');
            String base = String.format(Locale.ROOT, "%04d-%02d-%02d|%d|%s", date / 10000, date / 100 % 100, date % 100, km, w);
            // costo in fondo (in euro, punto decimale): le righe vecchie senza costo si leggono uguali
            return costCents >= 0 ? base + "|" + String.format(Locale.ROOT, "%d.%02d", costCents / 100, costCents % 100) : base;
        }

        static Entry parse(String line) {
            String[] p = line.split("\\|", 4);
            if (p.length < 2) return null;
            try {
                String[] d = p[0].trim().split("-");
                int date = Integer.parseInt(d[0]) * 10000 + Integer.parseInt(d[1]) * 100 + Integer.parseInt(d[2]);
                int cost = p.length > 3 ? parseCost(p[3]) : -1;
                return new Entry(date, Integer.parseInt(p[1].trim()), p.length > 2 ? p[2].trim() : "", cost);
            } catch (Exception e) {
                return null;
            }
        }
    }

    // ---- storico

    /** tutti i tagliandi, il più recente per primo */
    public List<Entry> history() {
        if (cache == null || cacheVersion != version) {
            cacheVersion = version;
            cache = load();
        }
        return new ArrayList<>(cache);
    }

    /** salva un tagliando (un altro con la stessa data viene sostituito); {@code costCents} -1 = non scritto */
    public void add(int date, int km, String workshop, int costCents) {
        List<Entry> list = history();
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).date == date) list.remove(i);
        list.add(new Entry(date, km, workshop, costCents));
        save(list);
        Diag.put("tagliando.storico", list.size() + " tagliandi · salvato " + dateText(date) + " a " + km(km)
                + (costCents >= 0 ? " · " + euro(costCents) : ""));
    }

    /** somma dei costi scritti (centesimi) e quanti tagliandi hanno un costo */
    public int[] totalCost() {
        int sum = 0, n = 0;
        for (Entry e : history()) if (e.costCents >= 0) {
            sum += e.costCents;
            n++;
        }
        return new int[]{sum, n};
    }

    /**
     * «180», «180,50», «1.234,56», «1234.5», «€ 99» → centesimi; -1 se vuoto o non si capisce. La virgola è il
     * decimale; il punto è decimale solo se dopo ha 1 o 2 cifre (altrimenti separa le migliaia).
     */
    public static int parseCost(String s) {
        if (s == null) return -1;
        String t = s.replace("€", "").replace(" ", "").replace("\u00A0", "").trim();
        if (t.isEmpty()) return -1;
        if (t.indexOf(',') >= 0) t = t.replace(".", "").replace(',', '.');
        else {
            int dot = t.lastIndexOf('.');
            if (dot >= 0 && t.length() - dot - 1 > 2) t = t.replace(".", "");
        }
        try {
            double v = Double.parseDouble(t);
            if (v < 0 || v > 100_000) return -1;
            return (int) Math.round(v * 100);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** «1.234,56 €» */
    public static String euro(int cents) {
        return String.format(Locale.ITALY, "%,.2f €", cents / 100d);
    }

    public void remove(int date) {
        List<Entry> list = history();
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).date == date) list.remove(i);
        save(list);
    }

    private static void sort(List<Entry> l) {
        Collections.sort(l, (a, b) -> a.date != b.date ? Integer.compare(b.date, a.date) : Integer.compare(b.km, a.km));
    }

    private List<Entry> load() {
        List<Entry> out = new ArrayList<>();
        String text = readFile();
        if (text == null) text = sp.getString(K_HISTORY2, "");   // il file non si legge: copia nelle preferenze
        boolean fromFile = readFileOk;
        List<Shop> fileShops = new ArrayList<>();
        for (String line : text.split("\n")) {
            line = line.trim();
            if (line.startsWith("#officina|")) {
                // officine salvate nel file (una riga ciascuna): tornano dopo una reinstallazione
                String[] p = line.split("\\|", 4);
                if (p.length == 4) fileShops.add(new Shop(p[1], p[2], p[3]));
                continue;
            }
            if (line.isEmpty() || line.startsWith("#")) continue;
            Entry e = Entry.parse(line);
            if (e != null) out.add(e);
        }
        // passaggio dal primo storico (21/11 mattina: «mese|km|officina») e dall'ultimo tagliando a mese
        if (out.isEmpty()) {
            for (String line : sp.getString(K_HISTORY, "").split("\n")) {
                String[] p = line.split("\\|", 3);
                if (p.length < 2) continue;
                try {
                    int m = Integer.parseInt(p[0]);
                    out.add(new Entry((m / 12) * 10000 + (m % 12 + 1) * 100 + 1, Integer.parseInt(p[1]), p.length > 2 ? p[2] : ""));
                } catch (NumberFormatException ignored) {
                    // riga del registro rovinata: saltata
                }
            }
            int m = sp.getInt(K_MONTH, -1), k = sp.getInt(K_KM, -1);
            if (out.isEmpty() && m >= 0 && k >= 0) out.add(new Entry((m / 12) * 10000 + (m % 12 + 1) * 100 + 1, k, workshop()));
            if (!out.isEmpty()) {
                sort(out);
                save(out);
                return out;
            }
        }
        if (shopsRaw().isEmpty() && !fileShops.isEmpty()) storeShops(fileShops, 0);   // reinstallazione: dal file
        sort(out);
        if (!fromFile && !out.isEmpty()) writeFile(out);   // il file mancava: lo rifà dalla copia
        return out;
    }

    private void save(List<Entry> list) {
        sort(list);
        cache = new ArrayList<>(list);
        cacheVersion = ++version;
        StringBuilder b = new StringBuilder();
        for (Entry e : list) b.append(e.line()).append('\n');
        sp.edit().putString(K_HISTORY2, b.toString()).apply();
        writeFile(list);
    }

    private boolean readFileOk;

    private String readFile() {
        readFileOk = false;
        ensurePermission();
        if (!FILE.isFile()) return null;
        try (FileInputStream in = new FileInputStream(FILE)) {
            byte[] buf = new byte[(int) Math.min(FILE.length(), 256 * 1024)];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            readFileOk = true;
            return new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Diag.put("tagliando.file", "non letto: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private void writeFile(List<Entry> list) {
        ensurePermission();
        StringBuilder b = new StringBuilder("# Rivela MG4 Launcher: storico dei tagliandi (data|km|officina)\n");
        for (Shop sh : shops()) b.append("#officina|").append(sh.name).append('|').append(sh.phone).append('|').append(sh.address).append('\n');
        for (Entry e : list) b.append(e.line()).append('\n');
        try {
            File dir = FILE.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("cartella non creata");
            File tmp = new File(dir, "tagliandi.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(b.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!tmp.renameTo(FILE)) throw new IllegalStateException("rinomina non riuscita");
            Diag.put("tagliando.file", "salvato " + list.size() + " tagliandi in " + FILE);
        } catch (Exception e) {
            Diag.put("tagliando.file", "NON salvato: " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
    }

    /** permessi della memoria condivisa: il launcher se li concede da solo (firma di sistema), come per il telefono */
    private void ensurePermission() {
        for (String p : new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE}) {
            if (app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) continue;
            try {
                PackageManager pm = app.getPackageManager();
                pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                        .invoke(pm, app.getPackageName(), p, android.os.Process.myUserHandle());
            } catch (Throwable e) {
                Throwable t = e.getCause() != null ? e.getCause() : e;
                Diag.put("tagliando.permesso", p.substring(p.lastIndexOf('.') + 1) + " non concesso: " + t.getClass().getSimpleName());
            }
        }
    }

    // ---- officina

    // 27/11/2026 (chat B, l'utente): più officine in un elenco; una è quella scelta (chiamata, navigatore, tagliando nuovo)

    public static final class Shop {
        public final String name, phone, address;

        public Shop(String name, String phone, String address) {
            this.name = clean(name);
            this.phone = clean(phone);
            this.address = clean(address);
        }

        boolean empty() { return name.isEmpty() && phone.isEmpty() && address.isEmpty(); }
    }

    private String shopsRaw() { return sp.getString(K_SHOPS, ""); }

    /** officine salvate; la prima volta prende l'officina unica di prima (nome, telefono, indirizzo) */
    public List<Shop> shops() {
        List<Shop> out = new ArrayList<>();
        for (String line : shopsRaw().split("\n")) {
            if (line.isEmpty()) continue;
            String[] p = line.split("\\|", 3);
            Shop sh = new Shop(p[0], p.length > 1 ? p[1] : "", p.length > 2 ? p[2] : "");
            if (!sh.empty()) out.add(sh);
        }
        if (out.isEmpty()) {
            Shop old = new Shop(sp.getString(K_NAME, ""), sp.getString(K_PHONE, ""), sp.getString(K_ADDRESS, ""));
            if (!old.empty()) out.add(old);
        }
        return out;
    }

    /** posizione dell'officina scelta (0 se l'elenco è vuoto) */
    public int selectedShop() {
        int n = shops().size();
        return n == 0 ? 0 : Math.max(0, Math.min(n - 1, sp.getInt(K_SHOP_SEL, 0)));
    }

    public void selectShop(int i) { sp.edit().putInt(K_SHOP_SEL, i).apply(); }

    private Shop current() {
        List<Shop> l = shops();
        return l.isEmpty() ? new Shop("", "", "") : l.get(selectedShop());
    }

    public String workshop() { return current().name; }

    public String phone() { return current().phone; }

    public String address() { return current().address; }

    /** salva i dati dell'officina in posizione {@code i} (oltre la fine = nuova); vuota = tolta */
    public void setShop(int i, String name, String phone, String address) {
        List<Shop> l = shops();
        Shop sh = new Shop(name, phone, address);
        if (i < l.size()) {
            Shop old = l.get(i);
            if (old.name.equals(sh.name) && old.phone.equals(sh.phone) && old.address.equals(sh.address)) return;
            if (sh.empty()) l.remove(i);
            else l.set(i, sh);
        } else if (!sh.empty()) l.add(sh);
        else return;
        storeShops(l, Math.min(i, Math.max(0, l.size() - 1)));
        writeFile(history());
    }

    public void removeShop(int i) {
        List<Shop> l = shops();
        if (i < 0 || i >= l.size()) return;
        l.remove(i);
        storeShops(l, Math.max(0, Math.min(i, l.size() - 1)));
        writeFile(history());
        Diag.put("tagliando.officine", l.size() + " officine · tolta la " + (i + 1) + "ª");
    }

    private void storeShops(List<Shop> l, int sel) {
        StringBuilder b = new StringBuilder();
        for (Shop sh : l) b.append(sh.name).append('|').append(sh.phone).append('|').append(sh.address).append('\n');
        // l'officina unica di prima si svuota: d'ora in poi conta solo l'elenco
        sp.edit().putString(K_SHOPS, b.toString()).putInt(K_SHOP_SEL, sel)
                .putString(K_NAME, "").putString(K_PHONE, "").putString(K_ADDRESS, "").apply();
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\n', ' ').replace('|', ' ').trim();
    }

    // ---- ultimo tagliando = il più recente dello storico

    private Entry last() {
        List<Entry> l = history();
        return l.isEmpty() ? null : l.get(0);
    }

    public boolean configured() { return last() != null; }

    /** data dell'ultimo tagliando (aaaammgg), -1 se nessuno */
    public int lastDate() { Entry e = last(); return e == null ? -1 : e.date; }

    public int lastMonth() { Entry e = last(); return e == null ? -1 : e.month(); }

    public int lastKm() { Entry e = last(); return e == null ? -1 : e.km; }

    public int everyKm() { return EVERY_KM; }

    public int everyMonths() { return EVERY_MONTHS; }

    // ---- conti

    public static int today() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH);
    }

    public static int nowMonth() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.YEAR) * 12 + c.get(Calendar.MONTH);
    }

    /** data valida e non nel futuro? */
    public static boolean validDate(int d) {
        int y = d / 10000, m = d / 100 % 100, day = d % 100;
        if (y < 2020 || m < 1 || m > 12 || day < 1) return false;
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(y, m - 1, 1);
        return day <= c.getActualMaximum(Calendar.DAY_OF_MONTH) && d <= today();
    }

    public int dueKm() { return lastKm() + everyKm(); }

    /** scadenza per data: stesso giorno, un anno dopo (aaaammgg) */
    public int dueDate() { return lastDate() + 10000; }

    public int dueMonth() { return lastMonth() + everyMonths(); }

    /** km che mancano (negativi = superati); MIN_VALUE se i km dell'auto non sono noti */
    public int kmLeft() {
        int odo = EnergyMonitor.odometerKm();
        return odo > 0 ? dueKm() - odo : Integer.MIN_VALUE;
    }

    /** mesi che mancano (0 = è questo mese, negativi = scaduto) */
    public int monthsLeft() { return dueMonth() - nowMonth(); }

    // ---- chiave inglese sulla home (27/11/2026, chat B)

    public int warnKm() { return sp.getInt(K_WARN_KM, WARN_KM_DEF); }

    public int warnDays() { return sp.getInt(K_WARN_DAYS, WARN_DAYS_DEF); }

    public void setWarn(int km, int days) {
        sp.edit().putInt(K_WARN_KM, km).putInt(K_WARN_DAYS, days).apply();
        Diag.put("tagliando.avviso", "chiave in home a " + km(km) + " o " + days + " giorni");
    }

    /** 28/11 (l'utente): «Non mostrare più» sull'avviso del tagliando scaduto: vale finché non si salva un tagliando nuovo */
    public boolean alertMuted() { return configured() && sp.getInt(K_ALERT_MUTED, -1) == lastDate(); }

    public void muteAlert() {
        sp.edit().putInt(K_ALERT_MUTED, lastDate()).apply();
        Diag.put("tagliando.avvisoSonoro", "non mostrare più (fino al prossimo tagliando)");
    }

    /** giorni che mancano alla scadenza per data (negativi = superata); MAX_VALUE se non c'è un tagliando */
    public int daysLeft() {
        if (!configured()) return Integer.MAX_VALUE;
        int due = dueDate();
        java.util.Calendar a = java.util.Calendar.getInstance(), b = java.util.Calendar.getInstance();
        a.clear();
        a.set(today() / 10000, today() / 100 % 100 - 1, today() % 100, 12, 0);
        b.clear();
        b.set(due / 10000, due / 100 % 100 - 1, due % 100, 12, 0);   // il 29/02 diventa 01/03: va bene
        return (int) Math.round((b.getTimeInMillis() - a.getTimeInMillis()) / 86_400_000d);
    }

    /**
     * Chiave inglese sulla scheda Auto della home: LEVEL_OK = nascosta, LEVEL_NEAR = arancione (mancano meno km o giorni
     * delle soglie scelte nel pannello), LEVEL_DUE = rossa (scaduto).
     */
    public int homeLevel() {
        if (!configured()) return LEVEL_OK;
        int km = kmLeft(), days = daysLeft();
        boolean kmKnown = km != Integer.MIN_VALUE;
        if (days < 0 || kmKnown && km <= 0) return LEVEL_DUE;
        if (days <= warnDays() || kmKnown && km <= warnKm()) return LEVEL_NEAR;
        return LEVEL_OK;
    }

    public int level() {
        if (!configured()) return LEVEL_OK;
        int km = kmLeft(), months = monthsLeft();
        boolean kmKnown = km != Integer.MIN_VALUE;
        if (today() > dueDate() || kmKnown && km <= 0) return LEVEL_DUE;
        if (months <= NEAR_MONTHS || kmKnown && km <= NEAR_KM) return LEVEL_NEAR;
        return LEVEL_OK;
    }

    // ---- testi

    private static final String[] IT = {"gennaio", "febbraio", "marzo", "aprile", "maggio", "giugno", "luglio", "agosto",
            "settembre", "ottobre", "novembre", "dicembre"};
    private static final String[] EN = {"January", "February", "March", "April", "May", "June", "July", "August",
            "September", "October", "November", "December"};

    /** «21 novembre 2025» */
    public static String dateText(int d) {
        int m = d / 100 % 100 - 1;
        if (m < 0 || m > 11) return "—";
        return italian() ? (d % 100) + " " + IT[m] + " " + (d / 10000) : EN[m] + " " + (d % 100) + ", " + (d / 10000);
    }

    /** «21/11/2025» */
    public static String dateShort(int d) {
        return String.format(Locale.ROOT, "%02d/%02d/%04d", d % 100, d / 100 % 100, d / 10000);
    }

    public static String km(int km) {
        return String.format(Locale.ITALY, "%,d km", km);
    }

    static boolean italian() {
        return com.mg4.launcher.L.it();
    }

    /** riga breve per il riquadro: «tra 12.400 km», «superato di 300 km», «scaduto», «Imposta» */
    public String shortText() {
        boolean it = italian();
        if (!configured()) return it ? "Imposta" : "Set up";
        int km = kmLeft(), months = monthsLeft();
        if (level() == LEVEL_DUE) {
            if (km != Integer.MIN_VALUE && km <= 0) return (it ? "superato di " : "overdue by ") + km(-km);
            return it ? "scaduto" : "overdue";
        }
        if (km != Integer.MIN_VALUE && (months > NEAR_MONTHS || km <= NEAR_KM)) return (it ? "tra " : "in ") + km(km);
        return months == 0 ? (it ? "questo mese" : "this month")
                : (it ? "tra " + months + (months == 1 ? " mese" : " mesi") : "in " + months + (months == 1 ? " month" : " months"));
    }

    /** seconda riga del riquadro: la scadenza per data */
    public String dueText() {
        if (!configured()) return italian() ? "ultimo tagliando e officina" : "last service and workshop";
        return (italian() ? "entro il " : "by ") + dateText(dueDate());
    }

    /** riga completa per il pannello */
    public String summary() {
        boolean it = italian();
        if (!configured()) return it ? "Scrivi data e km dell'ultimo tagliando e premi «Salva tagliando»: il launcher conta i km e i mesi che mancano."
                : "Enter date and km of your last service and press «Save service»: the launcher counts the km and months left.";
        int km = kmLeft(), months = monthsLeft();
        StringBuilder b = new StringBuilder(it ? "Prossimo tagliando a " : "Next service at ").append(km(dueKm()))
                .append(it ? " o entro il " : " or by ").append(dateText(dueDate())).append(" · ");
        if (km != Integer.MIN_VALUE) {
            b.append(km > 0 ? (it ? "mancano " : "") + km(km) + (it ? "" : " left") : (it ? "superato di " : "overdue by ") + km(-km));
            b.append(" · ");
        }
        if (months > 0) b.append(it ? months + (months == 1 ? " mese" : " mesi") : months + (months == 1 ? " month" : " months"));
        else if (months == 0) b.append(it ? "è questo mese" : "this month");
        else b.append(it ? "data superata" : "date passed");
        return b.toString();
    }
}
