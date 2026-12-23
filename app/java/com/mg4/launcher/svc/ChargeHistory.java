package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Storico delle ricariche, per la voce «Ricariche» di Energia › Consumi (23/11/2026, chat B, richiesta dell'utente).
 * Idea presa da MG4 Control (sessioni di ricarica con le ricariche notturne ricostruite dopo), riscritta qui.
 * <ul>
 * <li><b>vista tutta</b> ({@link #SEEN}): il launcher era acceso dall'inizio alla fine; i kWh sono quelli misurati
 * (potenza di ricarica dell'auto integrata nel tempo, la stessa di «Aggiunta»);</li>
 * <li><b>vista in parte</b> ({@link #PART}): iniziata o finita ad auto spenta; kWh dalla differenza di batteria;</li>
 * <li><b>ad auto spenta</b> ({@link #OFF}): il launcher non l'ha vista; si capisce alla riaccensione perché la batteria
 * è salita di almeno 5 punti (come «Dalla ricarica»). Inizio e fine sono solo i due momenti che la racchiudono:
 * l'ultima volta che l'auto era accesa e la riaccensione.</li>
 * </ul>
 * kWh dalla batteria: differenza di % × {@link #capacityKwh()} (capacità utile della MG4 Luxury 64 kWh × salute).
 * <p>Potenza media (23/11/2026, richiesta dell'utente; la schermata la mostra solo per le ricariche rapide DC, utente
 * 20:36): per una ricarica vista tutta è kWh ÷ durata; per una vista in
 * parte è la media delle potenze lette mentre il launcher era acceso (almeno 2 minuti); per una ricarica ad auto spenta
 * non si sa (la durata vera non è nota: dividere per la finestra tra due accensioni darebbe un numero falso).
 * Il mese di una ricarica è quello in cui finisce. Costo = kWh × prezzo al kWh: per le ricariche di casa un prezzo unico
 * ({@link #priceHome()}); per tutte le altre (rapide) un prezzo per ogni ricarica, scritto a mano (utente 23/11 20:41: i
 * prezzi cambiano molto tra un gestore e l'altro).
 * <p>Casa o fuori casa (utente 23/11 20:44, «sia in automatico sia in manuale»): ogni ricarica si salva con la posizione
 * dell'auto (GPS dell'auto o ultima posizione nota; ad auto spenta l'auto non si è mossa, quindi vale quella alla
 * riaccensione). La posizione di casa si impara da sola (il posto con più ricariche lente, almeno 2, entro
 * {@value #HOME_RADIUS_M} m) oppure si imposta a mano («Casa qui»). Una ricarica è di casa se è lenta (AC) ed è entro
 * {@value #HOME_RADIUS_M} m da casa; se la casa o la posizione non sono note conta come casa (come prima). Le rapide (DC)
 * sono sempre fuori casa. Per ogni ricarica si può anche scegliere a mano «A casa» o «Fuori casa».
 * <p>Operatore e luogo (utente 23/11 22:56): per ogni ricarica si può scrivere l'operatore della colonnina (Ionity, Enel X…).
 * Una ricarica nuova entro {@value #SAME_PLACE_M} m da una vecchia con l'operatore lo prende da quella (stessa colonnina).
 * Il luogo GPS si salva da solo; se manca (ricariche vecchie o posizione non letta) si può salvare a mano quello di adesso.
 * Le coordinate stanno solo nel file sull'auto, mai nel log.
 * <p>Lo storico sta in un file fuori dall'app ({@link #FILE}, come quello del tagliando): resta anche se il launcher
 * viene disinstallato; una copia resta nelle preferenze «ricariche», per quando il file non si può scrivere.
 * <p>Una ricarica si può eliminare (l'utente, 23/12/2026): nel file resta una riga «#eliminata», così non ritorna dalla
 * wallbox né dalle ricariche iniziali, nemmeno dopo una reinstallazione.
 */
public final class ChargeHistory {
    public static final float USABLE_KWH = 61.7f;
    /** 01/12/2026 (l'utente): salute della batteria (SoH) quando il dongle OBD non l'ha mai letta */
    public static final float DEFAULT_SOH = 95.5f;

    /**
     * Capacità utile di adesso in kWh: {@link #USABLE_KWH} × salute della batteria (ultima lettura del dongle OBD,
     * altrimenti {@link #DEFAULT_SOH}). La % della batteria è riferita a questa, non alla capacità da nuova.
     */
    public static float capacityKwh() {
        double soh = Double.NaN;
        Obd.Battery b = app == null ? null : Obd.lastBattery(app);
        if (b != null) soh = b.soh;
        if (Double.isNaN(soh) || soh < 50 || soh > 110) soh = DEFAULT_SOH;
        return (float) (USABLE_KWH * Math.min(100.0, soh) / 100.0);
    }
    public static final char SEEN = 'm', PART = 'p', OFF = 'r';
    /** 24/11/2026: ricarica che l'auto non ha visto, presa dalla wallbox V2C (batteria non nota: % NaN) */
    public static final char WALLBOX = 'w';
    /**
     * Una sessione della wallbox si abbina a una ricarica dell'auto se comincia dentro il suo intervallo (con 15 minuti
     * di margine: l'auto e la wallbox non segnano lo stesso minuto) e finisce al più mezz'ora dopo la sua fine. Con
     * un'ora di margine una sessione piccola del 19/11 alle 0:41 si attaccava alla ricarica del 18/11 finita alle 23:49.
     */
    private static final long WB_START_MS = 15 * 60_000L, WB_END_MS = 30 * 60_000L;

    /** la sessione della wallbox [ws, we] sta nella ricarica dell'auto [s, e] */
    private static boolean wbInside(long ws, long we, long s, long e) {
        return ws >= s - WB_START_MS && ws <= e + WB_START_MS && we <= e + WB_END_MS;
    }
    /** sotto questo (kW, limite inferiore) una ricarica ad auto spenta è di casa; sopra è per forza rapida (DC) */
    private static final float AC_MAX_KW = 12f;
    /** distanza massima da casa per una ricarica di casa, metri */
    public static final int HOME_RADIUS_M = 250;
    /** scelta a mano per una ricarica: '-' automatico, 'H' a casa, 'A' fuori casa */
    public static final char AUTO = '-', AT_HOME = 'H', AWAY = 'A';
    /** entro questa distanza (metri) due ricariche sono alla stessa colonnina: l'operatore passa dalla vecchia alla nuova */
    public static final int SAME_PLACE_M = 150;
    /** lunghezza massima del nome dell'operatore */
    public static final int OPERATOR_MAX = 30;

    public static final File FILE = new File(DocsFile.DIR, "ricariche.txt");
    /** demo dell'emulatore (24/11/2026): storico finto a parte, quello vero non si tocca mai */
    public static final File DEMO_FILE = new File(DocsFile.DIR, "demo-ricariche.txt");
    private static boolean demo;
    private static final String PREFS = "ricariche", K_COPY = "storico", K_OPEN = "aperta", K_HOME = "prezzoCasa",
            K_SEED = "iniziali1", K_FIX1 = "correzioni1", K_HOME_LAT = "casaLat", K_HOME_LON = "casaLon", K_HOME_MANUAL = "casaAMano";

    /** Una ricarica. Tempi in ms; % con un decimale; kWh caricati nella batteria. */
    public static final class Entry {
        public final long start, end;
        public final float socFrom, socTo, kwh;
        /** potenza media in kW, NaN se non nota (vedi sopra) */
        public final float kw;
        /** prezzo al kWh di questa ricarica (non di casa), NaN se non ancora scritto */
        public final float price;
        /** posizione dell'auto durante la ricarica, NaN se non nota */
        public final double lat, lon;
        /** {@link #AUTO}, {@link #AT_HOME} o {@link #AWAY} */
        public final char where;
        public final boolean dc;
        public final char how;
        /** operatore della colonnina scritto a mano (o preso da una ricarica nello stesso posto), "" se non noto */
        public final String operator;
        /**
         * 24/11/2026: sessioni della wallbox V2C abbinate (id separati da «+», "" se nessuna) e il loro costo totale (€,
         * NaN se la wallbox non lo dà). Con una sessione abbinata {@link #kwh} è quello misurato dalla wallbox (scelta
         * dell'utente: valgono i numeri della wallbox).
         */
        public final String wb;
        public final float wbCost;
        /**
         * 14/12/2026 (l'utente, richiesta di un tester): costo totale scritto a mano in euro (sconti, buoni, dispersione), NaN se
         * non scritto. Se c'è vince su tutto: sul costo della wallbox e su kWh × prezzo.
         */
        public final float manualCost;
        /**
         * 23/12/2026 (l'utente): kWh erogati dalla colonnina o dalla wallbox scritti a mano, perdite comprese; NaN se non
         * scritti. {@link #kwh} resta quello misurato e torna a valere se si cancellano.
         */
        public final float manualKwh;

        Entry(long start, long end, float socFrom, float socTo, float kwh, boolean dc, char how, float kw, double[] pos) {
            this(start, end, socFrom, socTo, kwh, dc, how, kw, Float.NaN, pos == null ? Double.NaN : pos[0],
                    pos == null ? Double.NaN : pos[1], AUTO, "");
        }

        Entry(long start, long end, float socFrom, float socTo, float kwh, boolean dc, char how, float kw, float price,
              double lat, double lon, char where, String operator) {
            this(start, end, socFrom, socTo, kwh, dc, how, kw, price, lat, lon, where, operator, "", Float.NaN);
        }

        Entry(long start, long end, float socFrom, float socTo, float kwh, boolean dc, char how, float kw, float price,
              double lat, double lon, char where, String operator, String wb, float wbCost) {
            this(start, end, socFrom, socTo, kwh, dc, how, kw, price, lat, lon, where, operator, wb, wbCost, Float.NaN, Float.NaN);
        }

        Entry(long start, long end, float socFrom, float socTo, float kwh, boolean dc, char how, float kw, float price,
              double lat, double lon, char where, String operator, String wb, float wbCost, float manualCost, float manualKwh) {
            this.start = start; this.end = end; this.socFrom = socFrom; this.socTo = socTo; this.kwh = kwh;
            this.dc = dc; this.how = how; this.kw = kw; this.price = price; this.lat = lat; this.lon = lon; this.where = where;
            this.operator = cleanOperator(operator);
            this.wb = wb == null ? "" : wb;
            this.wbCost = wbCost;
            this.manualCost = manualCost;
            this.manualKwh = manualKwh;
        }

        Entry withPrice(float p) { return new Entry(start, end, socFrom, socTo, kwh, dc, how, kw, p, lat, lon, where, operator, wb, wbCost, manualCost, manualKwh); }

        Entry withWhere(char w) { return new Entry(start, end, socFrom, socTo, kwh, dc, how, kw, price, lat, lon, w, operator, wb, wbCost, manualCost, manualKwh); }

        Entry withOperator(String o) { return new Entry(start, end, socFrom, socTo, kwh, dc, how, kw, price, lat, lon, where, o, wb, wbCost, manualCost, manualKwh); }

        Entry withPos(double la, double lo) { return new Entry(start, end, socFrom, socTo, kwh, dc, how, kw, price, la, lo, where, operator, wb, wbCost, manualCost, manualKwh); }

        Entry withManualCost(float c) { return new Entry(start, end, socFrom, socTo, kwh, dc, how, kw, price, lat, lon, where, operator, wb, wbCost, c, manualKwh); }

        Entry withManualKwh(float k) { return new Entry(start, end, socFrom, socTo, kwh, dc, how, kw, price, lat, lon, where, operator, wb, wbCost, manualCost, k); }

        /** con in più una sessione della wallbox: kWh e costo della wallbox (sommati se più sessioni), fine come sotto */
        Entry withWallbox(String id, long wEnd, float wKwh, float wCost) {
            boolean first = wb.isEmpty();
            float k = first ? wKwh : kwh + wKwh;
            float c = first ? wCost : Float.isNaN(wbCost) || Float.isNaN(wCost) ? Float.NaN : wbCost + wCost;
            // 29/11/2026 (l'utente 21:44): fine non vista dal launcher (l'auto spenta in carica: segna l'ora della
            // riaccensione, es. 10:59 invece di 07:09) → vale la fine della wallbox
            long e = end;
            if (how != SEEN && wEnd > start) e = first ? wEnd : Math.max(end, wEnd);
            return new Entry(start, e, socFrom, socTo, k, dc, how, kw, price, lat, lon, where == AUTO ? AT_HOME : where,
                    operator, first ? id : wb + "+" + id, c, manualCost, manualKwh);
        }

        /** abbinata ad almeno una sessione della wallbox V2C */
        public boolean fromWallbox() { return !wb.isEmpty(); }

        boolean hasWallbox(String id) {
            for (String x : wb.split("\\+")) if (x.equals(id)) return true;
            return false;
        }

        public boolean hasPos() { return !Double.isNaN(lat) && !Double.isNaN(lon); }

        /** ricarica di casa (prezzo unico); le altre hanno un prezzo ciascuna. Vedi la spiegazione in cima. */
        public boolean home() {
            if (where == AT_HOME) return true;
            if (where == AWAY || dc) return false;
            double[] h = homePos;
            if (h == null || !hasPos()) return true;
            return distanceM(lat, lon, h[0], h[1]) <= HOME_RADIUS_M;
        }

        /** mese della ricarica come anno × 12 + mese (0 = gennaio): quello in cui finisce */
        public int month() { return monthOf(end); }

        /** durata vera solo per una ricarica vista tutta; -1 se non nota */
        public long durationMs() { return how == SEEN ? Math.max(0, end - start) : -1; }

        /** costo in euro, NaN se il prezzo non è noto */
        public float cost() {
            return hasManualCost() ? manualCost : calcCost();   // scritto a mano: vale sopra tutto (14/12/2026)
        }

        /** costo calcolato (wallbox o kWh × prezzo), senza il costo scritto a mano */
        float calcCost() {
            if (!Float.isNaN(wbCost)) return wbCost;   // il costo calcolato dalla wallbox V2C (24/11/2026)
            // casa: 0 vuol dire prezzo non ancora scritto; fuori casa 0 vuol dire gratis (24/11/2026, Lidl)
            if (home()) return priceHome > 0f ? billedKwh() * priceHome : Float.NaN;
            return !Float.isNaN(price) && price >= 0f ? billedKwh() * price : Float.NaN;
        }

        /** ricarica fuori casa gratis (prezzo scritto 0) */
        public boolean free() { return hasManualCost() ? manualCost == 0f : !home() && price == 0f; }

        /** costo totale scritto a mano */
        public boolean hasManualCost() { return !Float.isNaN(manualCost) && manualCost >= 0f; }

        /** kWh erogati scritti a mano */
        public boolean hasManualKwh() { return !Float.isNaN(manualKwh) && manualKwh > 0f; }

        /** kWh da mostrare e da pagare: quelli erogati se scritti a mano, altrimenti quelli misurati */
        public float billedKwh() { return hasManualKwh() ? manualKwh : kwh; }

        String line() {
            return String.format(Locale.ROOT, "%s|%s|%.1f|%.1f|%.2f|%s|%c|%s|%s|%s|%s|%c|%s", stamp(start), stamp(end), socFrom, socTo, kwh,
                    dc ? "DC" : "AC", how, Float.isNaN(kw) ? "-" : String.format(Locale.ROOT, "%.2f", kw),
                    Float.isNaN(price) ? "-" : String.format(Locale.ROOT, "%.3f", price),
                    hasPos() ? String.format(Locale.ROOT, "%.5f", lat) : "-", hasPos() ? String.format(Locale.ROOT, "%.5f", lon) : "-", where,
                    operator.isEmpty() ? "-" : operator)
                    + "|" + (wb.isEmpty() ? "-" : wb) + "|" + (Float.isNaN(wbCost) ? "-" : String.format(Locale.ROOT, "%.3f", wbCost))
                    + "|" + (Float.isNaN(manualCost) ? "-" : String.format(Locale.ROOT, "%.2f", manualCost))
                    + "|" + (Float.isNaN(manualKwh) ? "-" : String.format(Locale.ROOT, "%.2f", manualKwh));
        }

        /** riga per il log: come quella del file ma senza coordinate (solo se è di casa) */
        String logLine() {
            return String.format(Locale.ROOT, "%s|%s|%.1f|%.1f|%.2f|%s|%c|%s|%s", stamp(start), stamp(end), socFrom, socTo, kwh,
                    dc ? "DC" : "AC", how, Float.isNaN(kw) ? "-" : String.format(Locale.ROOT, "%.2f", kw), home() ? "casa" : "fuori casa")
                    + (operator.isEmpty() ? "" : "|" + operator);
        }

        static Entry parse(String line) {
            String[] p = line.split("\\|");
            if (p.length < 7) return null;
            try {
                long a = unstamp(p[0]), b = unstamp(p[1]);
                if (a <= 0 || b < a) return null;
                float kw = p.length > 7 && !p[7].trim().equals("-") ? Float.parseFloat(p[7]) : Float.NaN;
                float pr = p.length > 8 && !p[8].trim().equals("-") ? Float.parseFloat(p[8]) : Float.NaN;
                double la = p.length > 10 && !p[9].trim().equals("-") ? Double.parseDouble(p[9]) : Double.NaN;
                double lo = p.length > 10 && !p[10].trim().equals("-") ? Double.parseDouble(p[10]) : Double.NaN;
                char w = p.length > 11 && !p[11].trim().isEmpty() ? p[11].trim().charAt(0) : AUTO;
                if (w != AT_HOME && w != AWAY) w = AUTO;
                String op = p.length > 12 && !p[12].trim().equals("-") ? p[12] : "";
                String wbIds = p.length > 13 && !p[13].trim().equals("-") ? p[13].trim() : "";
                float wbC = p.length > 14 && !p[14].trim().equals("-") ? Float.parseFloat(p[14]) : Float.NaN;
                float man = p.length > 15 && !p[15].trim().equals("-") ? Float.parseFloat(p[15]) : Float.NaN;
                float manKwh = p.length > 16 && !p[16].trim().equals("-") ? Float.parseFloat(p[16]) : Float.NaN;
                return new Entry(a, b, Float.parseFloat(p[2]), Float.parseFloat(p[3]), Float.parseFloat(p[4]),
                        "DC".equals(p[5].trim()), p[6].trim().isEmpty() ? OFF : p[6].trim().charAt(0), kw, pr, la, lo, w, op, wbIds, wbC, man, manKwh);
            } catch (Exception e) {
                return null;   // riga rovinata o scritta a mano male: si salta
            }
        }
    }

    private static final Object LOCK = new Object();
    private static Context app;
    private static SharedPreferences sp;
    private static List<Entry> list = new ArrayList<>();
    /** ricariche eliminate a mano (vedi {@link #delete}) */
    private static final List<Deleted> deleted = new ArrayList<>();
    private static volatile int version;
    private static volatile float priceHome;
    /** posizione di casa {lat, lon}, null se non ancora nota; homeManual: impostata a mano («Casa qui») */
    private static volatile double[] homePos;
    private static volatile boolean homeManual;
    /** ricarica in corso vista dal launcher: inizio, % iniziale, DC, vista dall'inizio; 0 = nessuna */
    private static long openStart;
    private static float openSoc = Float.NaN;
    private static boolean openDc, openFromStart;
    private static double openLat = Double.NaN, openLon = Double.NaN;
    /** potenze lette durante la ricarica aperta (una al secondo): somma e numero */
    private static double openKwSum;
    private static int openKwN;
    private static final int MIN_SAMPLES = 120;   // 2 minuti

    private ChargeHistory() { }

    public static void init(Context c) {
        synchronized (LOCK) {
            if (sp != null) return;
            app = c.getApplicationContext();
            demo = Demo.wanted(app);
            sp = app.getSharedPreferences(demo ? "demo-" + PREFS : PREFS, Context.MODE_PRIVATE);
            priceHome = sp.getFloat(K_HOME, 0f);
            homeManual = sp.getBoolean(K_HOME_MANUAL, false);
            if (sp.contains(K_HOME_LAT)) homePos = new double[]{sp.getFloat(K_HOME_LAT, 0f), sp.getFloat(K_HOME_LON, 0f)};
            String[] o = sp.getString(K_OPEN, "").split("\\|");
            if (o.length >= 4) {
                try {
                    openStart = Long.parseLong(o[0]);
                    openSoc = Float.parseFloat(o[1]);
                    openDc = "1".equals(o[2]);
                    openFromStart = "1".equals(o[3]);
                    if (o.length >= 6) { openKwSum = Double.parseDouble(o[4]); openKwN = Integer.parseInt(o[5]); }
                    if (o.length >= 8) { openLat = Double.parseDouble(o[6]); openLon = Double.parseDouble(o[7]); }
                } catch (NumberFormatException e) {
                    openStart = 0;   // ricarica aperta salvata male: si perde, la ritrova il confronto della batteria
                }
            }
            list = load();
            seed();
            fixes();
            learnHome();
            version++;
        }
    }

    // ---- lettura per la schermata

    /** tutte le ricariche, la più recente per prima */
    public static List<Entry> all() {
        synchronized (LOCK) { return new ArrayList<>(list); }
    }

    /** ricariche di un mese (anno × 12 + mese), la più recente per prima */
    public static List<Entry> month(int ym) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : all()) if (e.month() == ym) out.add(e);
        return out;
    }

    /** cambia a ogni ricarica salvata o prezzo cambiato: la schermata si ridisegna solo allora */
    public static int version() { return version; }

    public static float priceHome() { return priceHome; }

    /** prezzo al kWh di casa, uguale per tutte le ricariche di casa (0 = non impostato) */
    public static void setHomePrice(float home) {
        priceHome = Math.max(0f, home);
        if (sp != null) sp.edit().putFloat(K_HOME, priceHome).apply();
        Diag.put("ricariche.prezzoCasa", priceHome + " €/kWh");
        version++;
        writeAsync();
    }

    /** prezzo al kWh di una sola ricarica (non di casa), riconosciuta dall'inizio; NaN lo toglie */
    public static void setPrice(long start, float price) {
        synchronized (LOCK) {
            for (int i = 0; i < list.size(); i++) {
                Entry e = list.get(i);
                if (e.start != start) continue;
                list.set(i, e.withPrice(price));
                Diag.put("ricariche.prezzo", stamp(start) + " → " + price + " €/kWh");
            }
            version++;
        }
        writeAsync();
    }

    /** costo totale scritto a mano per una ricarica (€), riconosciuta dall'inizio; NaN lo toglie e torna il calcolo */
    public static void setManualCost(long start, float cost) {
        synchronized (LOCK) {
            for (int i = 0; i < list.size(); i++) {
                Entry e = list.get(i);
                if (e.start != start) continue;
                list.set(i, e.withManualCost(cost));
                Diag.put("ricariche.costoManuale", stamp(start) + " → " + (Float.isNaN(cost) ? "tolto" : cost + " €"));
            }
            version++;
        }
        writeAsync();
    }

    /** kWh erogati scritti a mano per una ricarica, riconosciuta dall'inizio; NaN li toglie e tornano quelli misurati */
    public static void setManualKwh(long start, float kwh) {
        synchronized (LOCK) {
            for (int i = 0; i < list.size(); i++) {
                Entry e = list.get(i);
                if (e.start != start) continue;
                list.set(i, e.withManualKwh(kwh));
                Diag.put("ricariche.kwhManuali", stamp(start) + " → " + (Float.isNaN(kwh) ? "tolti" : kwh + " kWh (misurati " + e.kwh + ")"));
            }
            version++;
        }
        writeAsync();
    }

    /** quello che resta di una ricarica eliminata: basta per non rimetterla nello storico */
    private static final class Deleted {
        final long start, end;
        /** può contenere sessioni della wallbox (AC e non «fuori casa»): quelle del suo orario non si riaggiungono */
        final boolean wallboxTime;
        final String wb;

        Deleted(long start, long end, boolean wallboxTime, String wb) {
            this.start = start; this.end = end; this.wallboxTime = wallboxTime; this.wb = wb;
        }

        boolean covers(WbSession w) {
            for (String x : wb.split("\\+")) if (x.equals(w.id)) return true;
            return wallboxTime && wbInside(w.start, w.end, start, end);
        }

        String line() {
            return "#eliminata|" + stamp(start) + "|" + stamp(end) + "|" + (wallboxTime ? "w" : "-") + "|" + (wb.isEmpty() ? "-" : wb);
        }

        static Deleted parse(String line) {
            String[] p = line.split("\\|");
            if (p.length < 5) return null;
            try {
                return new Deleted(unstamp(p[1]), unstamp(p[2]), "w".equals(p[3]), "-".equals(p[4].trim()) ? "" : p[4].trim());
            } catch (java.text.ParseException e) {
                return null;
            }
        }
    }

    /** elimina una ricarica, riconosciuta dall'inizio */
    public static void delete(long start) {
        synchronized (LOCK) {
            boolean found = false;
            for (int i = list.size() - 1; i >= 0; i--) {
                Entry e = list.get(i);
                if (e.start != start) continue;
                list.remove(i);
                deleted.add(new Deleted(e.start, e.end, !e.dc && e.where != AWAY, e.wb));
                Diag.put("ricariche.eliminata", e.logLine());
                found = true;
            }
            if (!found) return;
            if (!homeManual) learnHome();
            version++;
        }
        writeAsync();
    }

    /** costo calcolato di una ricarica, senza quello scritto a mano (per mostrarlo nel campo) */
    public static float calcCost(Entry e) { return e.calcCost(); }

    /** scelta a mano per una ricarica: {@link #AT_HOME}, {@link #AWAY} o {@link #AUTO} */
    public static void setWhere(long start, char where) {
        synchronized (LOCK) {
            for (int i = 0; i < list.size(); i++) {
                Entry e = list.get(i);
                if (e.start != start) continue;
                list.set(i, e.withWhere(where));
                Diag.put("ricariche.dove", stamp(start) + " → " + where);
            }
            if (!homeManual) learnHome();
            version++;
        }
        writeAsync();
    }

    /** Una sessione della wallbox V2C (vedi {@link V2cSync}). */
    public static final class WbSession {
        public final String id;
        public final long start, end;
        public final float kwh, cost;

        public WbSession(String id, long start, long end, float kwh, float cost) {
            this.id = id; this.start = start; this.end = end; this.kwh = kwh; this.cost = cost;
        }
    }

    /**
     * 24/11/2026 (utente 09:21): sessioni lette dalla wallbox V2C. Ognuna si abbina alla ricarica dell'auto (non rapida,
     * non segnata «fuori casa») che la contiene ({@link #wbInside}): la ricarica prende kWh e costo della wallbox e
     * diventa «a casa». Più sessioni nella stessa ricarica (per esempio il timer e poi un'aggiunta al mattino) si
     * sommano. Una sessione senza ricarica dell'auto (auto mai vista, o batteria salita meno del 5%) diventa una
     * ricarica di casa nuova, «dalla wallbox». Le sessioni già abbinate non si contano due volte.
     * @return {abbinate adesso, aggiunte adesso}
     */
    public static int[] applyWallbox(List<WbSession> sessions) {
        int linked = 0, added = 0;
        synchronized (LOCK) {
            outer:
            for (WbSession w : sessions) {
                for (Entry x : list) if (x.hasWallbox(w.id)) continue outer;   // già abbinata
                for (Deleted d : deleted) if (d.covers(w)) continue outer;    // eliminata a mano
                int best = -1;
                long bestGap = Long.MAX_VALUE;
                for (int i = 0; i < list.size(); i++) {
                    Entry x = list.get(i);
                    if (x.dc || x.where == AWAY) continue;
                    if (x.how == WALLBOX || !wbInside(w.start, w.end, x.start, x.end)) continue;
                    long gap = Math.abs(w.start - x.start);
                    if (gap < bestGap) { bestGap = gap; best = i; }
                }
                if (best >= 0) {
                    list.set(best, list.get(best).withWallbox(w.id, w.end, w.kwh, w.cost));
                    linked++;
                } else {
                    list.add(new Entry(w.start, w.end, Float.NaN, Float.NaN, w.kwh, false, WALLBOX, Float.NaN, Float.NaN,
                            Double.NaN, Double.NaN, AT_HOME, "", w.id, w.cost));
                    added++;
                }
            }
            if (linked + added > 0) {
                sort(list);
                version++;
            }
        }
        if (linked + added > 0) writeAsync();
        return new int[]{linked, added};
    }

    /** quante ricariche dello storico sono abbinate alla wallbox V2C */
    public static int wallboxCount() {
        int n = 0;
        for (Entry e : all()) if (e.fromWallbox()) n++;
        return n;
    }

    /** operatore della colonnina di una ricarica; "" lo toglie */
    public static void setOperator(long start, String operator) {
        String o = cleanOperator(operator);
        synchronized (LOCK) {
            for (int i = 0; i < list.size(); i++) {
                Entry e = list.get(i);
                if (e.start != start) continue;
                list.set(i, e.withOperator(o));
                Diag.put("ricariche.operatore", stamp(start) + " → " + (o.isEmpty() ? "nessuno" : o));
            }
            version++;
        }
        writeAsync();
    }

    /**
     * Salva come luogo di una ricarica la posizione attuale dell'auto (per le ricariche senza luogo, o per correggerlo
     * stando alla colonnina); falso se la posizione non è nota. Nel log nessuna coordinata.
     */
    public static boolean setPosHere(long start) {
        double[] h = here();
        if (h == null) return false;
        synchronized (LOCK) {
            for (int i = 0; i < list.size(); i++) {
                Entry e = list.get(i);
                if (e.start != start) continue;
                list.set(i, e.withPos(h[0], h[1]));
                Diag.put("ricariche.luogo", stamp(start) + " → posizione attuale salvata");
            }
            if (!homeManual) learnHome();
            version++;
        }
        writeAsync();
        return true;
    }

    /** operatori già scritti, il più usato per primo (per sceglierli senza riscriverli) */
    public static List<String> operators() {
        java.util.Map<String, Integer> n = new java.util.LinkedHashMap<>();
        java.util.Map<String, String> shown = new java.util.HashMap<>();
        for (Entry e : all()) {
            if (e.operator.isEmpty()) continue;
            String k = e.operator.toLowerCase(Locale.ROOT);
            Integer c = n.get(k);
            n.put(k, c == null ? 1 : c + 1);
            if (!shown.containsKey(k)) shown.put(k, e.operator);   // la scrittura più recente
        }
        List<String> keys = new ArrayList<>(n.keySet());
        Collections.sort(keys, (a, b) -> Integer.compare(n.get(b), n.get(a)));
        List<String> out = new ArrayList<>();
        for (String k : keys) out.add(shown.get(k));
        return out;
    }

    /** nome dell'operatore pulito: niente «|» né a capo (rovinerebbero il file), spazi tolti, al massimo {@value #OPERATOR_MAX} lettere */
    static String cleanOperator(String s) {
        if (s == null) return "";
        String o = s.replace('|', ' ').replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim().replaceAll(" {2,}", " ");
        return o.length() > OPERATOR_MAX ? o.substring(0, OPERATOR_MAX).trim() : o;
    }

    /** operatore di una ricarica vecchia nello stesso posto (entro {@value #SAME_PLACE_M} m), "" se nessuna */
    private static String operatorNear(double la, double lo) {
        if (Double.isNaN(la) || Double.isNaN(lo)) return "";
        for (Entry x : list)   // la più recente per prima
            if (!x.operator.isEmpty() && x.hasPos() && distanceM(la, lo, x.lat, x.lon) <= SAME_PLACE_M) return x.operator;
        return "";
    }

    /** posizione di casa {lat, lon}, null se non nota */
    public static double[] homePos() { return homePos; }

    /** vero se la posizione di casa è stata impostata a mano */
    public static boolean homeManual() { return homeManual; }

    /** «Casa qui»: la posizione attuale dell'auto diventa casa; falso se la posizione non è nota */
    public static boolean setHomeHere() {
        double[] h = here();
        if (h == null) return false;
        synchronized (LOCK) {
            homePos = h;
            homeManual = true;
            saveHome();
            version++;
        }
        Diag.put("ricariche.casa", "impostata a mano");   // 23/11 (chat A): niente coordinate di casa nel log
        writeAsync();
        return true;
    }

    /** torna al riconoscimento automatico della casa */
    public static void setHomeAuto() {
        synchronized (LOCK) {
            homeManual = false;
            homePos = null;
            learnHome();
            saveHome();
            version++;
        }
        writeAsync();
    }

    /** distanza in metri tra due punti (abbastanza precisa per poche centinaia di metri) */
    public static double distanceM(double la1, double lo1, double la2, double lo2) {
        double k = Math.cos(Math.toRadians((la1 + la2) / 2));
        double dy = (la2 - la1) * 111_195.0, dx = (lo2 - lo1) * 111_195.0 * k;
        return Math.sqrt(dx * dx + dy * dy);
    }

    /** posizione attuale dell'auto: GPS dell'auto, altrimenti l'ultima posizione nota; null se non nota */
    private static double[] here() {
        Demo d = Demo.current();
        if (demo && d != null) return d.position();   // emulatore: casa o colonnina inventate
        try {
            android.location.Location l = CarLocation.last();
            if (l != null && (l.getLatitude() != 0 || l.getLongitude() != 0)) return new double[]{l.getLatitude(), l.getLongitude()};
            double[] w = app == null ? null : Weather.location(app);
            if (w != null && (w[0] != 0 || w[1] != 0)) return w;
        } catch (Throwable e) {
            Diag.put("ricariche.posizione", "non letta: " + e);
        }
        return null;
    }

    /**
     * Casa in automatico: il posto con più ricariche lente (AC) non segnate «fuori casa», almeno 2 entro
     * {@value #HOME_RADIUS_M} m l'una dall'altra; la posizione è la media di quelle ricariche.
     */
    private static void learnHome() {
        if (homeManual) return;
        List<Entry> pts = new ArrayList<>();
        for (Entry e : list) if (!e.dc && e.where != AWAY && e.hasPos()) pts.add(e);
        int best = 0;
        double[] pos = null;
        for (Entry a : pts) {
            double sl = 0, so = 0;
            int n = 0;
            for (Entry b : pts) {
                if (distanceM(a.lat, a.lon, b.lat, b.lon) <= HOME_RADIUS_M) { sl += b.lat; so += b.lon; n++; }
            }
            if (n > best) { best = n; pos = new double[]{sl / n, so / n}; }
        }
        double[] old = homePos;
        homePos = best >= 2 ? pos : null;
        if (homePos != null && (old == null || distanceM(old[0], old[1], homePos[0], homePos[1]) > 30))
            Diag.put("ricariche.casa", "riconosciuta da " + best + " ricariche");   // niente coordinate nel log
        saveHome();
    }

    private static void saveHome() {
        if (sp == null) return;
        SharedPreferences.Editor ed = sp.edit().putBoolean(K_HOME_MANUAL, homeManual);
        double[] h = homePos;
        if (h == null) ed.remove(K_HOME_LAT).remove(K_HOME_LON);
        else ed.putFloat(K_HOME_LAT, (float) h[0]).putFloat(K_HOME_LON, (float) h[1]);
        ed.apply();
    }

    public static int monthOf(long ms) {
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(ms);
        return k.get(Calendar.YEAR) * 12 + k.get(Calendar.MONTH);
    }

    // ---- demo dell'emulatore (24/11/2026)

    /**
     * «Riempi lo storico» della demo: un mese di ricariche finte al posto di quelle della demo (mai sull'auto vera):
     * a casa di notte, rapide in DC a pagamento, in AC fuori casa a pagamento e gratis. Luoghi e operatori inventati.
     */
    static void demoFill(double[] home, double[] dc, String dcOperator) {
        if (!demo || sp == null) return;
        // giorni fa, ora d'inizio, durata (ore), % da, % a, rapida, dove, prezzo (€/kWh, NaN = di casa), posizione, operatore
        Object[][] rows = {
                {28, 21.5f, 7.0f, 35f, 80f, false, AT_HOME, Float.NaN, home, ""},
                {25, 14.2f, 0.5f, 18f, 78f, true, AWAY, 0.69f, dc, dcOperator},
                {22, 22.0f, 5.0f, 42f, 80f, false, AT_HOME, Float.NaN, home, ""},
                {19, 10.3f, 1.3f, 30f, 48f, false, AWAY, 0f, new double[]{45.6040, 8.8521}, "Supermercato Demo"},
                {16, 20.8f, 8.0f, 25f, 80f, false, AT_HOME, Float.NaN, home, ""},
                {12, 17.5f, 0.6f, 15f, 80f, true, AWAY, 0.79f, new double[]{45.4920, 9.1880}, "Enel X"},
                {9, 23.0f, 4.0f, 50f, 80f, false, AT_HOME, Float.NaN, home, ""},
                {6, 9.0f, 2.0f, 40f, 58f, false, AWAY, 0.45f, new double[]{45.8170, 8.8250}, "Be Charge"},
                {3, 21.0f, 6.0f, 33f, 80f, false, AT_HOME, Float.NaN, home, ""},
                {1, 22.5f, 3.0f, 60f, 80f, false, AT_HOME, Float.NaN, home, ""},
        };
        List<Entry> l = new ArrayList<>();
        for (Object[] r : rows) {
            Calendar c = Calendar.getInstance();
            c.add(Calendar.DAY_OF_YEAR, -(Integer) r[0]);
            float h = (Float) r[1];
            c.set(Calendar.HOUR_OF_DAY, (int) h);
            c.set(Calendar.MINUTE, Math.round((h - (int) h) * 60f));
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            long start = c.getTimeInMillis(), end = start + Math.round((Float) r[2] * 3_600_000f);
            float kwh = byBattery((Float) r[3], (Float) r[4]);
            float kw = Math.round(kwh / (Float) r[2] * 100f) / 100f;
            double[] pos = (double[]) r[8];
            l.add(new Entry(start, end, (Float) r[3], (Float) r[4], kwh, (Boolean) r[5], SEEN, kw, (Float) r[7],
                    pos[0], pos[1], (Character) r[6], (String) r[9]));
        }
        synchronized (LOCK) {
            sort(l);
            list = l;
            deleted.clear();
            if (priceHome <= 0f) {
                priceHome = 0.25f;
                sp.edit().putFloat(K_HOME, priceHome).apply();
            }
            learnHome();
            version++;
        }
        writeAsync();
        Diag.put("demo.storico", l.size() + " ricariche finte");
    }

    // ---- dalle letture dell'auto (thread di EnergyMonitor)

    /** è iniziata una ricarica vista dal launcher; {@code fromStart}: vista dall'inizio ad auto accesa */
    static void begin(long now, float soc, boolean dc, boolean fromStart, long lastSeen, float lastSoc) {
        synchronized (LOCK) {
            if (openStart > 0) { openDc |= dc; return; }   // la stessa ricarica, ripresa dopo un riavvio del launcher
            openStart = now;
            openSoc = soc;
            openDc = dc;
            openFromStart = fromStart;
            openKwSum = 0;
            openKwN = 0;
            double[] h = here();
            openLat = h == null ? Double.NaN : h[0];
            openLon = h == null ? Double.NaN : h[1];
            // già in carica all'avvio: è cominciata ad auto spenta, dopo l'ultima volta che l'auto era accesa
            if (!fromStart && lastSeen > 0 && lastSeen < now && lastSoc > 0 && lastSoc < soc) { openStart = lastSeen; openSoc = lastSoc; }
            saveOpen();
        }
        Diag.put("ricariche.inCorso", "dalle " + stamp(openStart) + " al " + Math.round(openSoc) + "%" + (dc ? " · rapida" : "")
                + (fromStart ? "" : " · iniziata ad auto spenta"));
    }

    /** una lettura della potenza di ricarica (kW) mentre la ricarica è aperta, una al secondo */
    static void sample(float kw) {
        if (Float.isNaN(kw) || kw <= 0.05f || kw >= 400f) return;
        synchronized (LOCK) {
            if (openStart <= 0) return;
            openKwSum += kw;
            openKwN++;
            if (openKwN % 60 == 0) saveOpen();   // una volta al minuto: sopravvive a uno spegnimento
        }
    }

    /** posizione della ricarica aperta; se all'inizio non era nota, quella di adesso (in carica l'auto è ferma) */
    private static double[] openPos() {
        return !Double.isNaN(openLat) && !Double.isNaN(openLon) ? new double[]{openLat, openLon} : here();
    }

    /** potenza media delle letture della ricarica aperta, NaN se meno di 2 minuti */
    private static float openAvg() {
        return openKwN >= MIN_SAMPLES ? Math.round(openKwSum / openKwN * 100f) / 100f : Float.NaN;
    }

    /**
     * fine della ricarica vista; {@code measuredKwh}: energia misurata se la ricarica è stata vista tutta, NaN se no.
     * Se il launcher l'ha persa a metà (auto spenta in carica) la chiude {@link #offCharge} alla riaccensione.
     */
    static void end(long now, float soc, float measuredKwh, boolean dc) {
        Entry e;
        synchronized (LOCK) {
            if (openStart <= 0) return;
            boolean seen = openFromStart && !Float.isNaN(measuredKwh);
            float kwh = seen ? measuredKwh : byBattery(openSoc, soc);
            float hours = (now - openStart) / 3_600_000f;
            float kw = seen && hours > 0.05f ? Math.round(kwh / hours * 100f) / 100f : openAvg();
            e = new Entry(openStart, now, openSoc, soc, kwh, openDc || dc, seen ? SEEN : PART, kw, openPos());
            openStart = 0;
            saveOpen();
            addLocked(e);
        }
        Diag.put("ricariche.salvata", e.logLine());
    }

    /** vero se c'è una ricarica vista dal launcher non ancora chiusa */
    static boolean isOpen() { synchronized (LOCK) { return openStart > 0; } }

    /**
     * Alla riaccensione la batteria è salita (≥ 5 punti): ricarica ad auto spenta tra {@code lastSeen} (l'ultima volta che
     * l'auto era accesa) e {@code now}. Se il launcher ne aveva vista l'inizio, la chiude come «vista in parte».
     */
    static void offCharge(long lastSeen, long now, float socFrom, float socTo) {
        synchronized (LOCK) {
            if (openStart > 0) {
                Entry e = new Entry(openStart, now, openSoc, socTo, byBattery(openSoc, socTo), openDc, PART, openAvg(), openPos());
                openStart = 0;
                saveOpen();
                addLocked(e);
                Diag.put("ricariche.salvata", e.logLine() + " (finita ad auto spenta)");
                return;
            }
            if (lastSeen <= 0 || lastSeen >= now) lastSeen = now;
            float kwh = byBattery(socFrom, socTo);
            float hours = (now - lastSeen) / 3_600_000f;
            boolean dc = hours > 0.05f && kwh / hours > AC_MAX_KW;   // più veloce di qualunque presa di casa
            Entry e = new Entry(lastSeen, now, socFrom, socTo, kwh, dc, OFF, Float.NaN, here());   // l'auto non si è mossa
            addLocked(e);
            Diag.put("ricariche.salvata", e.logLine());
        }
    }

    // ---- interni

    static float byBattery(float from, float to) {
        if (Float.isNaN(from) || Float.isNaN(to) || to <= from) return 0f;
        return Math.round((to - from) / 100f * capacityKwh() * 10f) / 10f;
    }

    private static void addLocked(Entry e) {
        if (e.kwh <= 0f) return;
        // 24/11/2026: una ricarica presa prima dalla wallbox V2C (stessa ora) diventa questa, con i numeri della wallbox
        for (int i = 0; i < list.size(); i++) {
            Entry x = list.get(i);
            if (x.how != WALLBOX || e.dc || !wbInside(x.start, x.end, e.start, e.end)) continue;
            Entry m = new Entry(e.start, e.end, e.socFrom, e.socTo, x.kwh, false, e.how, e.kw, e.price, e.lat, e.lon,
                    x.where, e.operator, x.wb, x.wbCost, x.manualCost, x.manualKwh);
            list.set(i, m);
            sort(list);
            learnHome();
            version++;
            writeAsync();
            return;
        }
        for (Entry x : list) if (x.start < e.end && e.start < x.end) return;   // già nello storico (si sovrappone)
        // stessa colonnina di una ricarica vecchia: l'operatore è lo stesso (si può sempre cambiare toccando la ricarica)
        if (e.operator.isEmpty() && e.hasPos() && !e.home()) {
            String o = operatorNear(e.lat, e.lon);
            if (!o.isEmpty()) e = e.withOperator(o);
        }
        list.add(e);
        sort(list);
        learnHome();
        version++;
        writeAsync();
    }

    private static void sort(List<Entry> l) {
        Collections.sort(l, (a, b) -> Long.compare(b.end, a.end));
    }

    private static void saveOpen() {
        if (sp == null) return;
        sp.edit().putString(K_OPEN, openStart <= 0 ? "" : openStart + "|" + openSoc + "|" + (openDc ? 1 : 0) + "|" + (openFromStart ? 1 : 0)
                + "|" + openKwSum + "|" + openKwN + "|" + openLat + "|" + openLon).apply();
    }

    /**
     * Ricariche di novembre 2026 ricostruite dai log dell'auto dell'utente (richiesta del 23/11/2026), solo per la sua
     * installazione (codice dei log dell'autore) e una volta sola: le auto dei tester partono vuote.
     * Tutte a casa (posizione dell'auto a casa); fra parentesi i log da cui vengono.
     */
    private static final String[] SEED_PERSONAL = {
    };

    private static void seed() {
        if (sp.getBoolean(K_SEED, false)) return;
        sp.edit().putBoolean(K_SEED, true).apply();
        String id = app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getString("log_id", "");
        if (!"-".equals(id)) return;
        int n = 0;
        for (String s : SEED_PERSONAL) {
            Entry e = Entry.parse(s);
            if (e == null) continue;
            int before = list.size();
            for (Entry x : new ArrayList<>(list)) if (x.start < e.end && e.start < x.end) { e = null; break; }
            for (Deleted d : deleted) if (e != null && d.start < e.end && e.start < d.end) { e = null; break; }   // eliminata
            if (e == null) continue;
            list.add(e);
            if (list.size() > before) n++;
        }
        sort(list);
        Diag.put("ricariche.iniziali", n + " ricariche di novembre dai log");
        if (n > 0) writeAsync();
    }

    /**
     * Correzioni una volta sola dello storico già scritto sull'auto dell'utente (log_id dell'autore), da quello che
     * ha detto confrontandolo con le statistiche della wallbox (24/11/2026): la ricarica del 21/11 alle 12:03 era alla
     * Lidl, gratis. Solo se non è già stata cambiata a mano; la posizione (sbagliata, era quella di casa) si toglie.
     */
    private static void fixes() {
        removeV2lFake();
        if (sp.getBoolean(K_FIX1, false)) return;
        sp.edit().putBoolean(K_FIX1, true).apply();
        String id = app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getString("log_id", "");
        if (!"-".equals(id)) return;
        try {
            long lidl = unstamp("2026-11-21 12:03");
            for (int i = 0; i < list.size(); i++) {
                Entry e = list.get(i);
                if (e.start != lidl) continue;
                if (e.where != AUTO || !e.operator.isEmpty() || !Float.isNaN(e.price)) {
                    Diag.put("ricariche.correzioni", "21/11 12:03 già cambiata a mano: lasciata com'è");
                    return;
                }
                list.set(i, e.withWhere(AWAY).withPrice(0f).withOperator("Lidl").withPos(Double.NaN, Double.NaN));
                Diag.put("ricariche.correzioni", "21/11 12:03 → fuori casa, Lidl, gratis");
                writeAsync();
                return;
            }
        } catch (java.text.ParseException e) {
            Diag.put("ricariche.correzioni", "errore: " + e);
        }
    }

    /**
     * 03/12/2026: toglie la ricarica falsa di 0,05 kWh registrata alle 18:40 quando l'adattatore V2L è stato collegato
     * (era il consumo dell'auto, non una ricarica). Una volta sola, solo se è quella: vista dal launcher, sotto 0,2 kWh,
     * sotto i 10 minuti, iniziata tra le 18:40 e le 18:41 di quel giorno.
     */
    private static void removeV2lFake() {
        if (sp.getBoolean("correzioniV2l", false)) return;
        sp.edit().putBoolean("correzioniV2l", true).apply();
        try {
            long from = unstamp("2026-12-03 18:40"), to = from + 60_000L;
            for (int i = 0; i < list.size(); i++) {
                Entry e = list.get(i);
                if (e.start < from || e.start >= to || e.how != SEEN || e.kwh >= 0.2f || e.end - e.start >= 600_000L) continue;
                list.remove(i);
                Diag.put("ricariche.correzioni", "tolta la ricarica falsa del V2L (03/12 18:40, " + e.kwh + " kWh)");
                writeAsync();
                return;
            }
        } catch (java.text.ParseException e) {
            Diag.put("ricariche.correzioni", "errore V2L: " + e);
        }
    }

    private static String stamp(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(ms));
    }

    private static long unstamp(String s) throws java.text.ParseException {
        Date d = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).parse(s.trim());
        return d == null ? 0 : d.getTime();
    }

    private static List<Entry> load() {
        List<Entry> out = new ArrayList<>();
        String text = readFile();
        if (text == null) text = sp.getString(K_COPY, "");   // il file non si legge: copia nelle preferenze
        for (String line : text.split("\n")) {
            line = line.trim();
            if (line.startsWith("#prezzi|")) {
                // prezzo di casa salvato nel file: torna dopo una reinstallazione
                String[] p = line.split("\\|");
                if (p.length >= 2 && priceHome == 0f) {
                    try {
                        priceHome = Float.parseFloat(p[1]);
                        sp.edit().putFloat(K_HOME, priceHome).apply();
                    } catch (NumberFormatException e) {
                        Diag.put("ricariche.file", "prezzi non letti: " + line);
                    }
                }
                continue;
            }
            if (line.startsWith("#casa|") && homePos == null) {
                // casa impostata a mano, salvata nel file: torna dopo una reinstallazione
                String[] p = line.split("\\|");
                try {
                    homePos = new double[]{Double.parseDouble(p[1]), Double.parseDouble(p[2])};
                    homeManual = true;
                    saveHome();
                } catch (Exception e) {
                    Diag.put("ricariche.file", "casa non letta: " + line);
                }
                continue;
            }
            if (line.startsWith("#eliminata|")) {
                Deleted d = Deleted.parse(line);
                if (d != null) deleted.add(d);
                else Diag.put("ricariche.file", "eliminata non letta: " + line);
                continue;
            }
            if (line.isEmpty() || line.startsWith("#")) continue;
            Entry e = Entry.parse(line);
            if (e != null) out.add(e);
        }
        sort(out);
        Diag.put("ricariche.storico", out.size() + " ricariche");
        return out;
    }

    private static String text() {
        StringBuilder b = new StringBuilder("# Rivela MG4 Launcher: storico delle ricariche\n"
                + "# inizio|fine|% da|% a|kWh|AC o DC|m vista tutta, p vista in parte, r ad auto spenta|kW medi|€ al kWh (solo fuori casa)"
                + "|latitudine|longitudine|H a casa, A fuori casa (scelti a mano), - automatico|operatore|sessioni wallbox V2C|costo wallbox; - se non noti|costo totale a mano in € (vince su tutto); - se non scritto|kWh erogati a mano; - se non scritti"
                + " (come: m vista, p vista in parte, r ad auto spenta, w solo dalla wallbox)\n");
        b.append(String.format(Locale.ROOT, "#prezzi|%.3f\n", priceHome));
        double[] h = homePos;
        if (homeManual && h != null) b.append(String.format(Locale.ROOT, "#casa|%.5f|%.5f\n", h[0], h[1]));
        synchronized (LOCK) {
            for (Deleted d : deleted) b.append(d.line()).append('\n');
            for (Entry e : list) b.append(e.line()).append('\n');
        }
        return b.toString();
    }

    private static void writeAsync() {
        final String t = text();
        if (sp != null) sp.edit().putString(K_COPY, t).apply();
        new Thread(() -> writeFile(t), "mg4-ricariche").start();
    }

    // 24/11/2026: lettura e scrittura del file in comune con i consumi (DocsFile), stesse righe nel log
    private static String readFile() {
        return DocsFile.read(app, demo ? DEMO_FILE : FILE, "ricariche.file", "ricariche.permesso");
    }

    private static void writeFile(String text) {
        DocsFile.write(app, demo ? DEMO_FILE : FILE, text, "ricariche.file", "ricariche.permesso");
    }
}
