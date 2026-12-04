package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 02/12/2026 (l'utente, «Riepilogo viaggi», versione 2): i viaggi uno per uno, con km, energia, consumo, tempo, batteria
 * e costo. I numeri vengono da {@link EnergyMonitor} (tensione × corrente del pacco, velocità integrata con
 * l'odometro come controllo), che chiama {@link #sample} a ogni giro; il clima da remoto e la ricarica non arrivano qui.
 * <ul>
 *   <li><b>Inizio:</b> la prima volta che l'auto si muove (oltre 1 km/h). Se l'ultima volta che si era mossa è più
 *       vecchia di {@value #GAP_MIN} minuti, il viaggio di prima si chiude e ne comincia uno nuovo (stessa pausa della
 *       voce «Dall'accensione»). Prima della partenza l'energia non si conta (preriscaldamento ad auto ferma).</li>
 *   <li><b>Fine:</b> marcia in P per {@value #PARK_S} s, dopo almeno 1 km: il viaggio si salva (o si aggiorna, se
 *       si riparte entro la pausa) e compare il riepilogo ({@code TripPopup}, se acceso). Non allo spegnimento: la
 *       radio si spegne poco dopo e il riepilogo non si vedrebbe.</li>
 *   <li><b>Costo:</b> kWh netti × prezzo medio delle ricariche degli ultimi 30 giorni ({@link ChargeHistory}, solo
 *       quelle col costo noto), altrimenti il prezzo di casa. Il prezzo usato si salva col viaggio. È una stima: le
 *       perdite della ricarica non ci sono.</li>
 * </ul>
 * Lo storico sta in {@link #FILE} (Documenti/RivelaMG4: resta dopo una disinstallazione) e in copia nelle preferenze
 * «viaggi»; il viaggio aperto solo nelle preferenze. Log: {@code viaggi.*}.
 */
public final class TripLog {
    public static final File FILE = new File(DocsFile.DIR, "viaggi.txt");
    /** demo dell'emulatore: file a parte, i viaggi veri non si toccano */
    public static final File DEMO_FILE = new File(DocsFile.DIR, "demo-viaggi.txt");
    private static final int GAP_MIN = 10, PARK_S = 5;
    private static final long GAP_MS = GAP_MIN * 60_000L, PARK_MS = PARK_S * 1000L;
    private static final float MIN_KM = 1f;
    public static final char SRC_CHARGES = 'r', SRC_HOME = 'h';
    /** viaggi tenuti (i più vecchi si tolgono): circa 100 byte l'uno, il file resta sotto il limite di lettura */
    private static final int MAX_TRIPS = 3000;
    private static final long PRICE_DAYS_MS = 30L * 24 * 3_600_000L;
    private static final String PREFS = "viaggi", K_LIST = "storico", K_OPEN = "aperto", K_POPUP = "popup";

    /** un viaggio salvato */
    public static final class Trip {
        public final long start, end, driveMs;
        public final float km, out, regen, pOut, pRegen, socFrom, socTo;
        /** prezzo al kWh usato per il costo, NaN se non noto quando il viaggio si è chiuso */
        public final float price;
        /** da dove viene il prezzo salvato: {@link #SRC_CHARGES}, {@link #SRC_HOME}, '-' se non noto */
        public final char priceSrc;

        Trip(long start, long end, float km, float out, float regen, float pOut, float pRegen, long driveMs,
             float socFrom, float socTo, float price, char priceSrc) {
            this.start = start; this.end = end; this.km = km; this.out = out; this.regen = regen; this.pOut = pOut;
            this.pRegen = pRegen; this.driveMs = driveMs; this.socFrom = socFrom; this.socTo = socTo; this.price = price;
            this.priceSrc = Float.isNaN(price) ? '-' : priceSrc;
        }

        /** prezzo usato adesso viene dalle ricariche (salvato o di adesso) */
        public boolean priceFromCharges() {
            return !Float.isNaN(price) ? priceSrc == SRC_CHARGES : TripLog.priceFromCharges();
        }

        /** energia netta (recupero tolto), kWh; con «Solo guida» senza quella consumata in P */
        public float net() {
            float n = Math.max(0f, out - regen);
            return EnergyMonitor.driveOnly() ? Math.max(0f, n - Math.max(0f, pOut - pRegen)) : n;
        }

        /** recupero, kWh (con «Solo guida» senza quello in P) */
        public float regenShown() {
            return EnergyMonitor.driveOnly() ? Math.max(0f, regen - pRegen) : regen;
        }

        /** kWh/100 km, NaN sotto 1 km o fuori scala (stessi limiti dei consumi) */
        public float per100() {
            if (km < MIN_KM || net() < 0.05f) return Float.NaN;
            float v = net() * 100f / km;
            return v >= 3f && v <= 80f ? v : Float.NaN;
        }

        /** prezzo per il costo: quello salvato, altrimenti quello di adesso (es. prezzo di casa scritto dopo) */
        public float priceUsed() {
            return !Float.isNaN(price) ? price : priceNow();
        }

        /** costo in euro, NaN se il prezzo non è noto */
        public float cost() {
            float p = priceUsed();
            return Float.isNaN(p) ? Float.NaN : net() * p;
        }

        /** velocità media sul tempo di guida (km/h), NaN se il tempo non è noto */
        public float avgKmh() {
            return driveMs >= 60_000L ? km / (driveMs / 3_600_000f) : Float.NaN;
        }

        public int month() { return ChargeHistory.monthOf(end); }

        String line() {
            return String.format(Locale.US, "%d|%d|%.2f|%.3f|%.3f|%.3f|%.3f|%d|%.1f|%.1f|%s|%c", start, end, km, out, regen,
                    pOut, pRegen, driveMs, socFrom, socTo, Float.isNaN(price) ? "x" : String.format(Locale.US, "%.4f", price), priceSrc);
        }

        static Trip parse(String l) {
            String[] p = l.split("\\|");
            if (p.length < 11) return null;
            try {
                return new Trip(Long.parseLong(p[0]), Long.parseLong(p[1]), Float.parseFloat(p[2]), Float.parseFloat(p[3]),
                        Float.parseFloat(p[4]), Float.parseFloat(p[5]), Float.parseFloat(p[6]), Long.parseLong(p[7]),
                        Float.parseFloat(p[8]), Float.parseFloat(p[9]), "x".equals(p[10]) ? Float.NaN : Float.parseFloat(p[10]),
                        p.length > 11 && p[11].length() == 1 ? p[11].charAt(0) : SRC_CHARGES);
            } catch (NumberFormatException e) {
                return null;   // riga rovinata: si salta (contata nel log da load)
            }
        }
    }

    private static final Object LOCK = new Object();
    private static Context app;
    private static SharedPreferences sp;
    private static boolean demo;
    private static List<Trip> list = new ArrayList<>();   // il più recente per primo
    private static volatile int version;

    // viaggio aperto (thread dei consumi)
    private static final EnergyMonitor.Totals cur = new EnergyMonitor.Totals();
    private static long curStart, curLastMove, curDriveMs, parkSince;
    private static float curSocFrom = Float.NaN, curSocTo = Float.NaN;
    private static boolean movedSinceEnd, curStored, openDirty;
    private static int ticks;

    private TripLog() { }

    static void init(Context c, boolean demoMode) {
        synchronized (LOCK) {
            if (sp != null) return;
            app = c.getApplicationContext();
            demo = demoMode;
            sp = app.getSharedPreferences(demo ? "demo-" + PREFS : PREFS, Context.MODE_PRIVATE);
            list = load();
            readOpen(sp.getString(K_OPEN, ""));
            version++;
        }
    }

    // ---------------------------------------------------------------- lettura per la schermata

    /** tutti i viaggi, il più recente per primo */
    public static List<Trip> all() {
        synchronized (LOCK) { return new ArrayList<>(list); }
    }

    /** viaggi di un mese (anno × 12 + mese, quello in cui finiscono), il più recente per primo */
    public static List<Trip> month(int ym) {
        List<Trip> out = new ArrayList<>();
        for (Trip t : all()) if (t.month() == ym) out.add(t);
        return out;
    }

    /** cambia a ogni viaggio salvato: la schermata rifà l'elenco solo allora */
    public static int version() { return version; }

    /** riepilogo a fine viaggio acceso (03/12/2026, l'utente: di serie spento, si accende in Viaggi) */
    public static boolean popupOn() { return sp != null && sp.getBoolean(K_POPUP, false); }

    public static void setPopupOn(boolean on) {
        if (sp != null) sp.edit().putBoolean(K_POPUP, on).apply();
        Diag.put("viaggi.popup", on ? "acceso" : "spento");
    }

    /**
     * Prezzo al kWh di adesso: costo ÷ kWh delle ricariche finite negli ultimi 30 giorni col costo noto (le gratis
     * contano), altrimenti il prezzo di casa; NaN se nessuno dei due.
     */
    public static float priceNow() {
        long now = System.currentTimeMillis();
        double kwh = 0, cost = 0;
        for (ChargeHistory.Entry e : ChargeHistory.all()) {
            if (now - e.end > PRICE_DAYS_MS || e.end > now + 60_000L) continue;
            float c = e.cost();
            if (Float.isNaN(c) || e.kwh <= 0f) continue;
            kwh += e.kwh;
            cost += c;
        }
        if (kwh >= 1.0) return (float) (cost / kwh);
        float h = ChargeHistory.priceHome();
        return h > 0f ? h : Float.NaN;
    }

    /** da dove viene il prezzo di {@link #priceNow()}: true = media delle ricariche, false = prezzo di casa */
    public static boolean priceFromCharges() {
        long now = System.currentTimeMillis();
        double kwh = 0;
        for (ChargeHistory.Entry e : ChargeHistory.all()) {
            if (now - e.end > PRICE_DAYS_MS || e.end > now + 60_000L) continue;
            if (!Float.isNaN(e.cost()) && e.kwh > 0f) kwh += e.kwh;
        }
        return kwh >= 1.0;
    }

    // ---------------------------------------------------------------- campionamento (thread dei consumi)

    /**
     * Un giro di {@link EnergyMonitor} con l'auto in marcia o ferma, non in carica e senza clima da remoto.
     * {@code wall} = ora valida (0 se l'orologio dell'auto non è ancora sincronizzato).
     */
    static void sample(long wall, float soc, double out, double regen, boolean park, float dKm, int dOdo, float speed, long dt) {
        if (sp == null || wall <= 0) return;
        boolean moving = !Float.isNaN(speed) && speed > 1f;
        // ferma da più della pausa (radio rimasta accesa, o riaccesa dopo): il viaggio di prima è finito
        if (curStart > 0 && wall - curLastMove > GAP_MS) closeOpen("pausa di " + (wall - curLastMove) / 60_000L + " min");
        if (moving) {
            if (curStart <= 0) {
                cur.clear();
                curStart = wall;
                curDriveMs = 0;
                curSocFrom = soc >= 0f ? soc : Float.NaN;
                Diag.put("viaggi.inizio", String.format(Locale.ROOT, "batteria %.1f %%", soc));
            }
            curLastMove = wall;
            movedSinceEnd = true;
            curStored = false;
            parkSince = 0;
            if (dt > 0 && dt <= 5_000L) curDriveMs += dt;
        }
        // nessun viaggio aperto, o già salvato in P e auto ancora ferma: l'energia di dopo (clima in sosta) non è del viaggio
        if (curStart <= 0 || !movedSinceEnd) return;
        cur.out += out;
        cur.regen += regen;
        if (park) { cur.pOut += out; cur.pRegen += regen; }
        cur.kmInt += dKm;
        cur.kmOdo += dOdo;
        if (soc >= 0f) curSocTo = soc;
        if (out > 0 || regen > 0 || dKm > 0 || dOdo > 0) openDirty = true;
        // fine: in P da qualche secondo, dopo essersi mossi
        if (park && !moving && movedSinceEnd) {
            if (parkSince == 0) parkSince = wall;
            else if (wall - parkSince >= PARK_MS) {
                movedSinceEnd = false;
                Trip t = snapshot(wall);
                if (t.km >= MIN_KM) {
                    store(t);
                    curStored = true;
                    Diag.put("viaggi.fine", String.format(Locale.ROOT, "%.1f km, %.2f kWh netti, %d min di guida, batteria %.0f→%.0f %%, prezzo %s",
                            t.km, Math.max(0f, t.out - t.regen), t.driveMs / 60_000L, t.socFrom, t.socTo,
                            Float.isNaN(t.price) ? "non noto" : String.format(Locale.ROOT, "%.3f €/kWh", t.price)));
                    if (popupOn()) com.mg4.launcher.ui.TripPopup.show(app, t);
                } else {
                    Diag.put("viaggi.fine", String.format(Locale.ROOT, "%.2f km: sotto 1 km, non salvato", t.km));
                }
                saveOpen();
            }
        } else if (!park) {
            parkSince = 0;
        }
        if (++ticks % 150 == 0 && openDirty) saveOpen();   // ogni 5 minuti (giri da 2 s), come i consumi
    }

    /** prima di un aggiornamento (EnergyMonitor.saveNow): il viaggio aperto non si perde */
    static void saveNow() {
        if (sp == null) return;
        saveOpen();
        sp.edit().commit();
    }

    private static Trip snapshot(long end) {
        return new Trip(curStart, end, cur.distance(), (float) cur.out, (float) cur.regen, (float) cur.pOut, (float) cur.pRegen,
                curDriveMs, curSocFrom, curSocTo, priceNow(), priceFromCharges() ? SRC_CHARGES : SRC_HOME);
    }

    /** chiude il viaggio aperto: si salva se ha almeno 1 km (quello già salvato in P si aggiorna) */
    private static void closeOpen(String why) {
        Trip t = snapshot(curLastMove);
        if (!curStored && t.km >= MIN_KM) store(t);   // già salvato in P: resta com'era
        Diag.put("viaggi.chiuso", String.format(Locale.ROOT, "%.1f km (%s)", t.km, why));
        curStart = 0;
        cur.clear();
        movedSinceEnd = false;
        curStored = false;
        parkSince = 0;
        saveOpen();
    }

    /** aggiunge il viaggio, o lo sostituisce se c'è già (stesso inizio: si è ripartiti entro la pausa) */
    private static void store(Trip t) {
        String text;
        synchronized (LOCK) {
            List<Trip> l = new ArrayList<>(list);
            for (int i = 0; i < l.size(); i++) if (l.get(i).start == t.start) { l.remove(i); break; }
            l.add(0, t);
            Collections.sort(l, (a, b) -> Long.compare(b.start, a.start));
            while (l.size() > MAX_TRIPS) l.remove(l.size() - 1);
            list = l;
            version++;
            text = text(l);
            sp.edit().putString(K_LIST, listText(l)).apply();
        }
        DocsFile.write(app, demo ? DEMO_FILE : FILE, text, "viaggi.file", "viaggi.permesso");
    }

    private static void saveOpen() {
        openDirty = false;
        String o = curStart <= 0 ? "" : String.format(Locale.US, "%d|%d|%d|%.4f|%.4f|%.4f|%.4f|%.4f|%d|%s|%s|%d", curStart, curLastMove,
                curDriveMs, cur.out, cur.regen, cur.pOut, cur.pRegen, cur.kmInt, cur.kmOdo,
                Float.isNaN(curSocFrom) ? "x" : String.valueOf(curSocFrom), Float.isNaN(curSocTo) ? "x" : String.valueOf(curSocTo), curStored ? 1 : 0);
        sp.edit().putString(K_OPEN, o).apply();
    }

    private static void readOpen(String o) {
        String[] p = o.split("\\|");
        if (p.length < 11) return;
        try {
            curStart = Long.parseLong(p[0]);
            curLastMove = Long.parseLong(p[1]);
            curDriveMs = Long.parseLong(p[2]);
            cur.out = Double.parseDouble(p[3]);
            cur.regen = Double.parseDouble(p[4]);
            cur.pOut = Double.parseDouble(p[5]);
            cur.pRegen = Double.parseDouble(p[6]);
            cur.kmInt = Float.parseFloat(p[7]);
            cur.kmOdo = Integer.parseInt(p[8]);
            curSocFrom = "x".equals(p[9]) ? Float.NaN : Float.parseFloat(p[9]);
            curSocTo = "x".equals(p[10]) ? Float.NaN : Float.parseFloat(p[10]);
            curStored = p.length > 11 && "1".equals(p[11]);
        } catch (NumberFormatException e) {
            curStart = 0;
            cur.clear();
            Diag.put("viaggi.aperto", "salvato male, perso: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- file

    private static String listText(List<Trip> l) {
        StringBuilder b = new StringBuilder();
        for (Trip t : l) b.append(t.line()).append('\n');
        return b.toString();
    }

    private static String text(List<Trip> l) {
        return "# Rivela MG4 Launcher: viaggi, il più recente per primo. Si rilegge da solo dopo una reinstallazione.\n"
                + "# inizio (ms)|fine (ms)|km|kWh usati|kWh recuperati|kWh usati in P|kWh recuperati in P|guida (ms)|batteria da %|a %|prezzo €/kWh (x = non noto)|r ricariche 30 giorni, h casa\n"
                + listText(l);
    }

    /** preferenze, altrimenti il file (dopo una reinstallazione) */
    private static List<Trip> load() {
        String s = sp.getString(K_LIST, null);
        boolean fromFile = s == null;
        if (fromFile) s = DocsFile.read(app, demo ? DEMO_FILE : FILE, "viaggi.file", "viaggi.permesso");
        List<Trip> l = new ArrayList<>();
        if (s == null) return l;
        int bad = 0;
        for (String line : s.split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            Trip t = Trip.parse(line);
            if (t == null) bad++; else l.add(t);
        }
        Collections.sort(l, (a, b) -> Long.compare(b.start, a.start));
        if (fromFile) {
            sp.edit().putString(K_LIST, listText(l)).apply();
            Diag.put("viaggi.file", "ripristinati " + l.size() + " viaggi dal file" + (bad > 0 ? ", " + bad + " righe scartate" : ""));
        } else if (bad > 0) {
            Diag.put("viaggi.file", bad + " righe scartate");
        }
        return l;
    }
}
