package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Consumi misurati con i metodi di MG4Control (SliDeeN), riscritti qui in Java: sulla SWI68 i contatori di
 * energia dell'auto restano a zero, ma tensione e corrente del pacco si leggono.
 * <ul>
 *   <li>potenza P = V × I, positiva in scarica; letture fuori scala (V 200..500, I −1000..2276,75) o
 *       valori sentinella (82,3 e 511,5) scartate: meglio un campione in meno che un viaggio falsato;</li>
 *   <li>energia: integrazione a trapezi, in double; un intervallo che cambia segno si divide al passaggio per
 *       lo zero (consumo da una parte, recupero dall'altra); oltre 5 s di buco l'intervallo non si conta;</li>
 *   <li>distanza: integrazione a trapezi della velocità (già in km/h sul VHAL SAIC), con l'odometro al km
 *       come controllo: se i due differiscono più di 2 km o del 15 % vale l'odometro;</li>
 *   <li>consumo = energia netta (recupero tolto) × 100 / distanza, sui totali del periodo, da 1 km
 *       (distanza integrata) o 5 km (solo odometro).</li>
 * </ul>
 *
 * Tre periodi: dall'ultima ricarica (si azzera quando la batteria risale di 3 punti oltre il minimo),
 * dall'ultima accensione (pausa di oltre 10 minuti) e gli ultimi 12 mesi, un totale per mese.
 * In carica e in V2L non si conta (non è consumo di marcia).
 * <p>24/11/2026 (utente 01:15, «come sulle Tesla»): Trip A e Trip B, due contatori in più che si azzerano solo a mano
 * (mai alla ricarica, allo spegnimento o a un aggiornamento), con anche il tempo di guida.
 * <p>24/11/2026 (utente 12:30): opzione «Solo guida». L'energia consumata con la marcia in P si conta anche a parte
 * (totale, recupero, clima, accessori, riscaldamento e un grafico per km senza di lei); con l'opzione accesa tutti i
 * numeri per la schermata la tolgono. Vale da questa versione in poi (prima l'energia in P non si sapeva).
 */
public final class EnergyMonitor {
    public static final int P_CHARGE = 0, P_START = 1, P_YEAR = 2;
    /** Trip A e Trip B (24/11/2026): numeri diversi dalle voci della scheda Consumi (3 = «Ricariche») */
    public static final int P_TRIP_A = 10, P_TRIP_B = 11;

    private static final int PACK_VOL = 560002054, PACK_CRNT = 560002055, ODOMETER = 0x21401566;
    private static final long GAP_NEW_START_MS = 10 * 60_000L;
    // 1.0.1.65: 5 punti e solo all'accensione (dopo una notte al freddo la batteria a riposo risale di 2-3 punti da sola)
    private static final int RECHARGE_PCT = 5, MAX_POINTS = 120, MONTHS = 12;
    /** km che il grafico per chilometro tiene (gli ultimi): uno per punto */
    public static final int CURVE_KM = MAX_POINTS;

    public static final class Totals {
        public double out, regen;    // kWh
        /** parte di «out» per utenza (stima): clima, accessori (12 V, schermo, luci, sedili e volante), riscaldamento batteria */
        public double clim, acc, heat;
        public float kmInt;          // distanza integrata dalla velocità
        public int kmOdo;            // chilometri interi dell'odometro
        public float km;             // distanza mostrata (vedi distance())
        /** parte dei totali consumata con la marcia in P (24/11/2026, opzione «Solo guida») */
        public double pOut, pRegen, pClim, pAcc, pHeat;

        /** guida: quello che resta del consumo tolte le altre utenze, kWh */
        public float drive() { return (float) Math.max(0, out - clim - acc - heat); }

        /** energia netta (recupero tolto), kWh */
        public float net() { return (float) Math.max(0, out - regen); }

        /** Integrata se concorda con l'odometro (entro 2 km o il 15 %), altrimenti l'odometro. */
        float distance() {
            if (kmOdo <= 0) return kmInt;
            if (kmInt <= 0) return kmOdo;
            return Math.abs(kmInt - kmOdo) <= Math.max(2f, kmOdo * 0.15f) ? kmInt : kmOdo;
        }

        boolean precise() { return kmInt > 0 && distance() == kmInt; }

        /** kWh/100 km netti sui totali del periodo; NaN sotto 1 km (integrata) o 5 km (odometro). */
        public float per100() {
            float d = distance();
            if (d < (precise() ? 1f : 5f) || net() < 0.05f) return Float.NaN;
            float v = net() * 100f / d;
            return v >= 3f && v <= 80f ? v : Float.NaN;
        }

        Totals copy() {
            Totals t = new Totals();
            t.out = out; t.regen = regen; t.kmInt = kmInt; t.kmOdo = kmOdo; t.km = distance();
            t.clim = clim; t.acc = acc; t.heat = heat;
            t.pOut = pOut; t.pRegen = pRegen; t.pClim = pClim; t.pAcc = pAcc; t.pHeat = pHeat;
            return t;
        }

        /** per la schermata: con «Solo guida» senza l'energia consumata in P */
        Totals view() {
            Totals t = copy();
            if (!driveOnly) return t;
            t.out = Math.max(0, out - pOut); t.regen = Math.max(0, regen - pRegen);
            t.clim = Math.max(0, clim - pClim); t.acc = Math.max(0, acc - pAcc); t.heat = Math.max(0, heat - pHeat);
            t.pOut = t.pRegen = t.pClim = t.pAcc = t.pHeat = 0;
            return t;
        }

        void clear() { out = regen = 0; clim = acc = heat = 0; kmInt = 0; kmOdo = 0; km = 0; pOut = pRegen = pClim = pAcc = pHeat = 0; }
    }

    private static final Object LOCK = new Object();
    private static final Totals charge = new Totals(), start = new Totals();
    /** 07/12/2026 (l'utente): «Viaggio» della scheda Batteria: da quando l'unità è accesa; riparte a ogni avvio e quando parte la ricarica */
    private static final Totals session = new Totals();
    private static int sessionBoot = -1;
    private static final TreeMap<String, Totals> months = new TreeMap<>();
    private static final List<Float> chargeCurve = new ArrayList<>(), startCurve = new ArrayList<>();
    /** 16/11/2026: quota GPS (m, NaN se non nota) per ogni punto delle curve, stessi indici */
    private static final List<Float> chargeAlt = new ArrayList<>(), startAlt = new ArrayList<>();
    // Trip A (0) e Trip B (1): totali, grafico per km con la quota, km in corso, da quando contano, tempo di guida
    private static final Totals[] trip = {new Totals(), new Totals()};
    @SuppressWarnings("unchecked")
    private static final List<Float>[] tripCurve = new List[]{new ArrayList<Float>(), new ArrayList<Float>()};
    @SuppressWarnings("unchecked")
    private static final List<Float>[] tripAlt = new List[]{new ArrayList<Float>(), new ArrayList<Float>()};
    private static final double[] segOutTrip = new double[2], segRegenTrip = new double[2];
    private static final float[] segKmTrip = new float[2];
    private static final long[] tripSince = new long[2], tripDriveMs = new long[2];
    private static final boolean[] resetTrip = new boolean[2];
    private static volatile float powerKw = Float.NaN;
    private static volatile double addedKwh;   // energia aggiunta dalla ricarica in corso (o dall'ultima), kWh
    // 19/11/2026: «Aggiunta» vale solo se il launcher ha visto la ricarica dall'inizio, senza buchi (ricarica fatta ad
    // auto spenta, iniziata prima dell'avvio o con letture interrotte: il numero sarebbe solo un pezzo, fuorviante)
    private static volatile boolean addedOk;
    private static boolean seenIdle;           // dall'avvio del launcher l'auto è stata vista almeno una volta non in carica
    private static final long ADDED_GAP_MS = 60_000L;
   // potenza istantanea, kW (negativa = recupero)
    private static volatile String source = "";
    private static SharedPreferences sp;
    private static Context app;
    /**
     * 24/11/2026: copia dei consumi (Trip A e B, 12 mesi, dalla ricarica, «Solo guida», consumi imparati) in
     * Documenti/RivelaMG4: resta se il launcher viene disinstallato e si rilegge da sola alla reinstallazione.
     */
    public static final File FILE = new File(DocsFile.DIR, "consumi.txt");
    /** demo dell'emulatore (24/11/2026): preferenze e file a parte, i consumi veri non si toccano mai */
    public static final File DEMO_FILE = new File(DocsFile.DIR, "demo-consumi.txt");
    private static boolean demo;

    private static File file() {
        return demo ? DEMO_FILE : FILE;
    }
    private static boolean started;
    private static Handler h;
    private static long lastTick, lastWall, seenWall;
    private static long chargeSince;   // ora d'inizio del periodo «dalla ricarica» (0 = non nota)
    private static int lastSoc = -1;   // ultima % vista (salvata): confronto all'accensione
    private static boolean socChecked;
    // 23/11/2026: storico delle ricariche (ChargeHistory). Ultima % e ultima ora salvate prima di questo avvio, e stato
    // della ricarica per lo storico: si registra solo con l'orologio valido (all'accensione l'unità segna 01:00 per
    // qualche secondo, prima di sincronizzarsi)
    private static int savedSoc = -1;
    private static long savedSeen;
    private static boolean histChecked, histCharging;
    /** 23/12/2026: la % e lo stato di ricarica valgono solo con la tensione vera (all'accensione l'auto dà 100 % di serie) */
    private static SocCheck socCheck;
    /**
     * 29/11/2026 (l'utente 21:44): lettura della wallbox V2C da sola dopo una ricarica (prima solo aprendo la schermata
     * delle ricariche). Ora ({@code elapsedRealtime}) dopo cui leggere, 0 = niente da leggere. Si aspetta un po' perché
     * V2C chiuda la sessione (le sessioni non finite si saltano).
     */
    private static long v2cAt;
    private static final long V2C_AFTER_END_MS = 10 * 60_000L, V2C_AFTER_OFF_MS = 2 * 60_000L;

    /** Ora d'inizio del periodo «dalla ricarica» (ms, 0 se non nota). */
    public static long chargeSince() { return chargeSince; }
    private static int lastOdo = -1, lowSoc = -1, soc0 = -1;
    private static int saveTick;
    /**
     * Meno scritture sulla memoria interna: i consumi si salvano ogni 5 minuti solo se sono cambiati, a fine ricarica
     * e quando l'auto si ferma dopo aver viaggiato (prima: ogni minuto, sempre).
     */
    private static final int SAVE_EVERY = 150;   // giri da 2 s = 5 minuti
    private static boolean dirty, moving;

    private static void maybeSave() {
        if (dirty && saveTick % SAVE_EVERY == 0) save();
    }
    private static volatile boolean resetCharge, resetStart, resetYear;

    private EnergyMonitor() { }

    public static void start(Context c) {
        synchronized (LOCK) {
            if (started) return;
            started = true;
        }
        app = c.getApplicationContext();
        demo = Demo.wanted(app);
        sp = app.getSharedPreferences(demo ? "demo-consumi" : "consumi", Context.MODE_PRIVATE);
        restoreFromFile();
        CarLocation.start(c);   // quota per il grafico dell'altitudine (GPS dell'auto, ogni 5 s)
        load();
        FastCharge.init(c);
        ChargeHistory.init(c);
        socCheck = new SocCheck(app, demo);
        RemoteClimate.init(c);
        GridClimate.init(c);   // 03/12/2026: clima remoto a carica finita con la corrente della wallbox
        PlugHold.init(c);   // 04/12/2026: niente ricarica all'inserimento del cavo (se acceso)
        TripLog.init(c, demo);   // 02/12/2026: viaggi uno per uno (riepilogo a fine viaggio)
        HandlerThread t = new HandlerThread("mg4-consumi");
        t.start();
        h = new Handler(t.getLooper());
        lastTick = SystemClock.elapsedRealtime();
        h.postDelayed(new Runnable() {
            @Override public void run() {
                try { tick(); } catch (Throwable e) { Diag.put("consumi.errore", e.toString()); }
                h.postDelayed(this, 1000);
            }
        }, 1000);
    }

    // ---------------------------------------------------------------- lettura per la schermata

    /**
     * kWh netti e km del viaggio dall'accensione dell'unità (non dal READY). Riparte a ogni avvio dell'unità (contatore
     * di avvii di Android) e quando parte una ricarica; solo per la scheda Batteria, le voci dei Consumi non cambiano.
     */
    public static Totals sessionTotals() {
        synchronized (LOCK) { return session.view(); }
    }

    /** contatore degli avvii di Android (API 24+), -1 se non letto */
    private static int bootCount() {
        try {
            return android.provider.Settings.Global.getInt(app.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, -1);
        } catch (Throwable e) {
            Diag.put("consumi.viaggioAvvii", e.toString());
            return -1;
        }
    }

    public static Totals totals(int period) {
        synchronized (LOCK) {
            if (period == P_TRIP_A || period == P_TRIP_B) return trip[period - P_TRIP_A].view();
            if (period == P_START) return start.view();
            if (period == P_YEAR) {
                Totals t = new Totals();
                for (Totals m : months.values()) {
                    t.out += m.out; t.regen += m.regen; t.kmInt += m.kmInt; t.kmOdo += m.kmOdo;
                    t.pOut += m.pOut; t.pRegen += m.pRegen;
                }
                return t.view();
            }
            return charge.view();
        }
    }

    /** 24/11/2026: opzione «Solo guida» (senza l'energia consumata in P), salvata */
    private static volatile boolean driveOnly;

    public static boolean driveOnly() { return driveOnly; }

    public static void setDriveOnly(boolean on) {
        driveOnly = on;
        if (sp != null) {
            sp.edit().putBoolean("soloGuida", on).apply();
            writeFileAsync();
        }
        Diag.put("consumi.soloGuida", on ? "sì (senza P)" : "no");
    }

    /** Punti del grafico: un valore (kWh/100 km) per chilometro, o per mese negli ultimi 12 mesi. */
    public static float[] curve(int period) {
        synchronized (LOCK) {
            List<Float> src = new ArrayList<>();
            if (period == P_YEAR) {
                for (Totals m : months.values()) { Totals v = m.view(); src.add(v.distance() >= 20f ? v.per100() : Float.NaN); }
            } else {
                boolean tr = period == P_TRIP_A || period == P_TRIP_B;
                List<Float> c = tr ? tripCurve[period - P_TRIP_A] : period == P_START ? startCurve : chargeCurve;
                src.addAll(c);
                // «Solo guida»: i punti senza l'energia in P; quelli più vecchi di questa versione restano com'erano
                List<Float> d = driveCurve.get(c);
                if (driveOnly && d != null) for (int i = 0; i < d.size() && i < src.size(); i++) src.set(src.size() - d.size() + i, d.get(i));
            }
            float[] a = new float[src.size()];
            for (int i = 0; i < a.length; i++) a[i] = src.get(i);
            return a;
        }
    }

    /** Etichette dei mesi ("11/26") nello stesso ordine di curve(P_YEAR). */
    public static String[] monthLabels() {
        synchronized (LOCK) {
            String[] a = new String[months.size()];
            int i = 0;
            for (String k : months.keySet()) a[i++] = k.substring(5) + "/" + k.substring(2, 4);
            return a;
        }
    }

    public static float powerKw() { return powerKw; }

    /** Da quando conta il trip (ms, 0 se non noto: l'orologio dell'auto non era ancora valido). */
    public static long tripSince(int period) {
        synchronized (LOCK) { return tripSince[period - P_TRIP_A]; }
    }

    /** Tempo di guida del trip (ms): solo con l'auto in movimento. */
    public static long tripDriveMs(int period) {
        synchronized (LOCK) { return tripDriveMs[period - P_TRIP_A]; }
    }

    /** 23/11/2026: km percorsi in un mese (anno × 12 + mese, 0 = gennaio), per il costo ogni 100 km; NaN se non noto */
    public static float monthKm(int ym) {
        String key = String.format(Locale.US, "%04d-%02d", ym / 12, ym % 12 + 1);
        synchronized (LOCK) {
            Totals m = months.get(key);
            return m == null ? Float.NaN : m.distance();
        }
    }

    /** 1.0.1.112: odometro dell'auto in km interi (-1 se non letto). */
    public static int odometerKm() { return lastOdo; }

    /**
     * Quota di clima e accessori sul consumo del periodo (0..1), calcolata dall'auto stessa (Impostazioni veicolo ›
     * Consumi, la torta «Potenza di guida / Condizionatore d'aria e altri componenti»). NaN se l'auto non la dà o
     * per i 12 mesi (l'auto conosce solo «dall'ultima ricarica» e «dall'accensione»).
     */
    public static float accShare(int period) {
        VehicleClient vc = VehicleClient.instance;
        VehicleClient.State s = vc == null ? null : vc.last();
        if (s == null || period != P_CHARGE && period != P_START) return Float.NaN;   // l'auto non conosce i 12 mesi e i trip
        if (driveOnly) return Float.NaN;   // la torta dell'auto conta anche la P: si usa la stima del launcher
        float acc = period == P_CHARGE ? s.accCharge : s.accStart, tot = period == P_CHARGE ? s.totCharge : s.totStart;
        if (Float.isNaN(acc) || Float.isNaN(tot) || tot <= 0f || acc < 0f || acc > tot) return Float.NaN;
        return acc / tot;
    }

    /** kWh aggiunti dalla ricarica in corso (l'ultima, se non sta caricando): potenza dell'auto integrata nel tempo. */
    public static float addedKwh() { return (float) addedKwh; }

    /** vero solo se la ricarica di {@link #addedKwh()} è stata vista tutta ad auto accesa */
    public static boolean addedValid() { return addedOk; }

    public static String source() { return source; }

    public static void reset(int period) {
        if (period == P_TRIP_A || period == P_TRIP_B) { synchronized (LOCK) { resetTrip[period - P_TRIP_A] = true; } return; }
        if (period == P_CHARGE) resetCharge = true;
        else if (period == P_START) resetStart = true;
        else resetYear = true;
    }

    // ---------------------------------------------------------------- campionamento

    private static final float V_MIN = 200f, V_MAX = 500f, A_MIN = -1000f, A_MAX = 2276.75f;
    private static final float SENTINEL_MEASURE = 82.3f, SENTINEL_HALF = 511.5f;
    private static final long MAX_GAP_MS = 5_000L;

    private static boolean hasLast, wasCharging;
    private static float lastKw, lastSpeed = Float.NaN;
    private static double segOutCharge, segRegenCharge, segOutStart, segRegenStart;   // energia del km in corso
    private static float segKmCharge, segKmStart;
    /** energia netta consumata in P nel km in corso (per i punti «Solo guida») */
    private static double segParkCharge, segParkStart;
    private static final double[] segParkTrip = new double[2];
    /** per ogni grafico per km, lo stesso senza l'energia in P (24/11/2026) */
    private static final java.util.IdentityHashMap<List<Float>, List<Float>> driveCurve = new java.util.IdentityHashMap<>();
    static {
        driveCurve.put(chargeCurve, new ArrayList<Float>());
        driveCurve.put(startCurve, new ArrayList<Float>());
        driveCurve.put(tripCurve[0], new ArrayList<Float>());
        driveCurve.put(tripCurve[1], new ArrayList<Float>());
    }

    /** Potenza della batteria in kW, positiva in scarica; NaN se tensione o corrente mancano o sono fuori scala. */
    static float batteryKw(float v, float i) {
        if (Float.isNaN(v) || Float.isNaN(i) || Float.isInfinite(v) || Float.isInfinite(i)) return Float.NaN;
        if (v == SENTINEL_MEASURE || v == SENTINEL_HALF || i == SENTINEL_MEASURE || i == SENTINEL_HALF) return Float.NaN;
        if (v < V_MIN || v > V_MAX || i < A_MIN || i > A_MAX) return Float.NaN;
        return v * i / 1000f;
    }

    private static void tick() {
        long now = SystemClock.elapsedRealtime();
        long dt = now - lastTick;
        lastTick = now;
        VehicleClient vc = VehicleClient.instance;
        VehicleClient.State s = vc == null ? null : vc.last();
        if (s == null || !s.connected) { powerKw = Float.NaN; hasLast = false; lastSpeed = Float.NaN; return; }
        GridClimate.tick(vc, s);   // 03/12/2026: alza e rimette il limite di carica col clima remoto (se acceso)
        PlugHold.tick(vc, s);   // 04/12/2026: «ferma» quando la carica parte all'inserimento del cavo (se acceso)
        ChargeTrace.tick(s);   // 11/12/2026: solo log dei cambi di stato ricarica/clima

        long wallNow = System.currentTimeMillis();
        if (wallNow > 1_767_225_600_000L && wallNow >= seenWall - 60_000L) seenWall = wallNow;   // orologio valido (dal 2026)
        // il primo giro dopo un riavvio del launcher non azzera: lo decide load() con l'ora dell'ultimo salvataggio
        if (dt > GAP_NEW_START_MS && dt != now) {
            synchronized (LOCK) { start.clear(); startCurve.clear(); driveCurve.get(startCurve).clear(); startAlt.clear(); segOutStart = segRegenStart = 0; segKmStart = 0; segParkStart = 0; }
            hasLast = false;
            lastSpeed = Float.NaN;
        }
        applyResets(s);
        batteryHeating();   // impostazione del riscaldamento batteria, riletta ogni 30 s

        CarProps cp = VehicleClient.carProps();
        // odometro al km intero
        int dOdo = 0, odo = -1;
        if (cp != null) {
            int o = cp.getIntQuiet(ODOMETER);
            if (o > 0 && o < 2_000_000) odo = o;
        }
        if (odo > 0) {
            if (lastOdo > 0 && odo > lastOdo && odo - lastOdo <= 50) dOdo = odo - lastOdo;
            lastOdo = odo;
        }
        // distanza fine: trapezi della velocità (km/h)
        float speed = VehicleClient.speedKmh();
        float dKm = 0f;
        if (!Float.isNaN(speed) && !Float.isNaN(lastSpeed) && dt > 0 && dt <= MAX_GAP_MS) {
            dKm = (lastSpeed + speed) / 2f * (dt / 3_600_000f);
        }
        if (!Float.isNaN(speed)) lastSpeed = speed;

        // ricarica: inizio di una carica vista, oppure batteria risalita oltre il minimo (carica a sistema spento)
        boolean charging = VehicleClient.isCharging(s);
        // 23/12/2026: per le ricariche contano solo letture vere; finché non lo sono resta tutto com'era
        float packV = cp == null ? Float.NaN : cp.getFloat(PACK_VOL);
        if (!(packV >= V_MIN && packV <= V_MAX)) packV = s.batteryV;
        boolean socTrue = socCheck.update(now, s.soc, s.chargingStatus, packV, wouldChange(charging, s.soc), savedSoc, "avvio " + sessionBoot);
        boolean chargeSeen = socTrue ? charging : wasCharging;
        int soc = socTrue ? Math.round(s.soc) : -1;
        synchronized (LOCK) {
            boolean newCharge = chargeSeen && !wasCharging;
            if (soc > 0 && soc <= 100) {
                // carica fatta a launcher spento: alla prima lettura dopo l'avvio la batteria è salita di almeno 5 punti
                if (!socChecked) {
                    socChecked = true;
                    if (lastSoc > 0 && soc >= lastSoc + RECHARGE_PCT) {
                        newCharge = true;
                        Diag.put("consumi.nuovaRicarica", "batteria " + lastSoc + "% → " + soc + "% mentre il launcher era spento");
                    }
                }
                lastSoc = soc;
                if (soc0 < 0) soc0 = soc;
            }
            if (newCharge && chargeSeen && !wasCharging) Diag.put("consumi.nuovaRicarica", "ricarica iniziata (stato " + s.chargingStatus + ")");
            if (newCharge) {
                charge.clear();
                chargeCurve.clear();
                driveCurve.get(chargeCurve).clear();
                chargeAlt.clear();
                segOutCharge = segRegenCharge = 0;
                segKmCharge = 0;
                segParkCharge = 0;
                if (soc >= 0) { lowSoc = soc; soc0 = soc; }
                chargeSince = seenWall;
                if (!(chargeSeen && !wasCharging && seenIdle)) { addedKwh = 0; addedOk = false; }   // carica ad auto spenta
                dirty = true;
            }
        }
        // energia aggiunta: potenza di ricarica dell'auto integrata nel tempo (riparte da zero a ogni nuova ricarica)
        if (chargeSeen && !wasCharging) {
            addedKwh = 0;
            addedOk = seenIdle;
            Diag.put("consumi.aggiunta", addedOk ? "si conta da zero (ricarica vista dall'inizio)"
                    : "nascosta (ricarica già in corso all'avvio del launcher)");
        }
        if (chargeSeen && addedOk && dt > ADDED_GAP_MS && dt != now) {   // letture interrotte durante la ricarica
            addedOk = false;
            Diag.put("consumi.aggiunta", "nascosta (letture ferme " + (dt / 1000) + " s durante la ricarica)");
        }
        history(s, chargeSeen, soc, packV);
        if (socTrue && !chargeSeen) seenIdle = true;
        if (chargeSeen && dt > 0 && dt <= MAX_GAP_MS && s.chargeKw > 0.05f && s.chargeKw < 400f) { addedKwh += s.chargeKw * Demo.chargeSpeedup() * dt / 3_600_000.0; dirty = true; }
        if (wasCharging && !chargeSeen) save();
        wasCharging = chargeSeen;

        // tensione e corrente del pacco: CarService (come MG4Control), poi il servizio di ricarica
        float kw = Float.NaN;
        String src = "";
        float v = Float.NaN, i = Float.NaN;
        if (cp != null) {
            v = cp.getFloat(PACK_VOL);
            i = cp.getFloat(PACK_CRNT);
            kw = batteryKw(v, i);
            if (!Float.isNaN(kw)) src = "CarService";
        }
        if (Float.isNaN(kw) && !Float.isNaN(s.batteryV) && !Float.isNaN(s.batteryA)) {
            v = s.batteryV;
            i = s.batteryA;
            kw = batteryKw(v, i);
            if (!Float.isNaN(kw)) src = "servizio ricarica";
        }
        source = src;
        if (++saveTick % 30 == 0) {
            Totals c = charge.copy();
            Diag.put("consumi.sonda", "V=" + v + " I=" + i + " kW=" + kw + " fonte=" + src + " velocità=" + speed + " odometro=" + odo
                    + " | dalla ricarica " + String.format(Locale.US, "%.2f km (integr. %.2f, odo %d) %.3f kWh netti",
                    c.km, c.kmInt, c.kmOdo, c.net()));
        }
        FastCharge.sample(now, s, charging, kw);   // curva della ricarica rapida (scheda Curva DC)
        boolean plugged = charging || VehicleClient.isDischarging(s.dischargeStatus);
        if (plugged) {          // in carica o in V2L non è consumo di marcia
            if (charging) synchronized (LOCK) { session.clear(); }   // 07/12/2026: il «Viaggio» della Batteria riparte dopo la ricarica
            if (s.ignition >= 0 && s.hvacPower >= 0) RemoteClimate.sample(false, s.soc, 0, Float.NaN);   // chiude un clima da remoto aperto
            powerKw = Float.NaN;
            hasLast = false;
            maybeSave();
            return;
        }
        powerKw = kw;

        double out = 0, regen = 0;
        if (!Float.isNaN(kw)) {
            if (hasLast && dt > 0 && dt <= MAX_GAP_MS) {
                double[] r = trapeze(lastKw, kw, dt);
                out = r[0];
                regen = r[1];
            }
            lastKw = kw;
            hasLast = true;
        }
        // 01/12/2026 (l'utente): il clima acceso da remoto (auto spenta, accensione 0, clima 1) non è un consumo dell'auto:
        // si conta a parte in RemoteClimate e non entra in nessun periodo né nel grafico. Accensione o clima non ancora
        // letti (primi secondi dopo l'avvio della radio): non si decide.
        if (s.ignition >= 0 && s.hvacPower >= 0) {
            boolean remote = s.ignition == 0 && s.hvacPower == 1;
            RemoteClimate.sample(remote, s.soc, out - regen, s.outsideTemp);
            if (remote) {
                maybeSave();
                return;
            }
        }
        // 24/11/2026: in P (marcia letta = 1) l'energia si conta anche a parte, per l'opzione «Solo guida»
        boolean park = s.gear == 1;
        synchronized (LOCK) {
            Totals m = monthTotals();
            double[] parts = out > 0 ? split(s, kw, speed, out) : null;
            for (Totals t : new Totals[]{charge, start, m, trip[0], trip[1], session}) {
                if (t == null) continue;
                t.out += out;
                t.regen += regen;
                if (parts != null) { t.clim += parts[0]; t.acc += parts[1]; t.heat += parts[2]; }
                if (park) {
                    t.pOut += out;
                    t.pRegen += regen;
                    if (parts != null) { t.pClim += parts[0]; t.pAcc += parts[1]; t.pHeat += parts[2]; }
                }
                t.kmInt += dKm;
                t.kmOdo += dOdo;
            }
            double pk = park ? out - regen : 0;
            segOutCharge += out; segRegenCharge += regen; segKmCharge += dKm; segParkCharge += pk;
            segOutStart += out; segRegenStart += regen; segKmStart += dKm; segParkStart += pk;
            if (segKmCharge >= 1f) { point(chargeCurve, chargeAlt, segOutCharge - segRegenCharge, segParkCharge, segKmCharge); segOutCharge = segRegenCharge = 0; segKmCharge = 0; segParkCharge = 0; }
            if (segKmStart >= 1f) { point(startCurve, startAlt, segOutStart - segRegenStart, segParkStart, segKmStart); segOutStart = segRegenStart = 0; segKmStart = 0; segParkStart = 0; }
            boolean drive = !Float.isNaN(speed) && speed > 1f && dt > 0 && dt <= MAX_GAP_MS;
            for (int k = 0; k < 2; k++) {
                segOutTrip[k] += out; segRegenTrip[k] += regen; segKmTrip[k] += dKm; segParkTrip[k] += pk;
                if (segKmTrip[k] >= 1f) { point(tripCurve[k], tripAlt[k], segOutTrip[k] - segRegenTrip[k], segParkTrip[k], segKmTrip[k]); segOutTrip[k] = segRegenTrip[k] = 0; segKmTrip[k] = 0; segParkTrip[k] = 0; }
                if (drive) tripDriveMs[k] += dt;
            }
            // senza velocità: un punto per km d'odometro
            if (Float.isNaN(speed) && dOdo > 0) {
                point(chargeCurve, chargeAlt, segOutCharge - segRegenCharge, segParkCharge, dOdo); segOutCharge = segRegenCharge = 0; segParkCharge = 0;
                point(startCurve, startAlt, segOutStart - segRegenStart, segParkStart, dOdo); segOutStart = segRegenStart = 0; segParkStart = 0;
                for (int k = 0; k < 2; k++) { point(tripCurve[k], tripAlt[k], segOutTrip[k] - segRegenTrip[k], segParkTrip[k], dOdo); segOutTrip[k] = segRegenTrip[k] = 0; segParkTrip[k] = 0; }
            }
        }
        if (out > 0 || regen > 0 || dKm > 0 || dOdo > 0) dirty = true;
        // 02/12/2026: stessi numeri al viaggio in corso (TripLog), senza ricarica e clima da remoto (già usciti sopra)
        TripLog.sample(seenWall, s.soc, out, regen, park, dKm, dOdo, speed, dt);
        // auto ferma dopo aver viaggiato: si salva subito (lo spegnimento di solito arriva poco dopo)
        boolean nowMoving = !Float.isNaN(speed) && speed > 1f;
        if (moving && !nowMoving && dirty) save();
        else maybeSave();
        moving = nowMoving;
    }

    /** questa lettura cambierebbe lo storico: batteria salita di colpo, o ricarica rimasta aperta da chiudere all'accensione */
    private static boolean wouldChange(boolean charging, float soc) {
        return lastSoc > 0 && Math.round(soc) >= lastSoc + RECHARGE_PCT || !histChecked && !charging && ChargeHistory.isOpen();
    }

    /**
     * 23/11/2026: storico delle ricariche ({@link ChargeHistory}), solo con l'orologio valido.
     * Alla prima lettura: batteria salita di almeno {@value #RECHARGE_PCT} punti dall'ultima volta (o ricarica rimasta
     * aperta) → ricarica ad auto spenta. Poi: inizio e fine delle ricariche viste.
     */
    private static void history(VehicleClient.State s, boolean charging, int soc, float packV) {
        if (seenWall <= 0 || soc <= 0 || soc > 100) return;
        boolean dc = Boolean.TRUE.equals(FastCharge.plugDc());
        if (!histChecked) {
            histChecked = true;
            boolean jump = savedSoc > 0 && soc >= savedSoc + RECHARGE_PCT;
            socCheck.decided(s.soc, packV, savedSoc, charging ? "in carica" : ChargeHistory.isOpen() ? "chiusa la ricarica rimasta aperta"
                    : jump ? "ricarica ad auto spenta" : "nessuna ricarica");
            if (!charging && (jump || ChargeHistory.isOpen())) {
                ChargeHistory.offCharge(savedSeen, seenWall, savedSoc, s.soc);
                v2cAt = SystemClock.elapsedRealtime() + V2C_AFTER_OFF_MS;
            }
        }
        if (charging && !histCharging) ChargeHistory.begin(seenWall, s.soc, dc, seenIdle, savedSeen, savedSoc);
        if (charging) ChargeHistory.sample(s.chargeKw);   // potenza media della ricarica
        if (!charging && histCharging) {
            ChargeHistory.end(seenWall, s.soc, addedOk ? (float) addedKwh : Float.NaN, dc);
            v2cAt = SystemClock.elapsedRealtime() + V2C_AFTER_END_MS;
        }
        if (charging) v2cAt = 0;   // ripartita: si legge alla fine di questa
        if (v2cAt > 0 && (demo || !(V2cSync.linked(app) || DazeSync.linked(app)))) v2cAt = 0;   // wallbox non collegata: niente da leggere
        if (v2cAt > 0 && SystemClock.elapsedRealtime() >= v2cAt && !V2cSync.busy() && !DazeSync.busy()) {   // occupata: al giro dopo
            v2cAt = 0;
            if (DazeSync.linked(app)) DazeSync.sync(app, true, null);   // in sottofondo, sul suo thread
            else V2cSync.sync(app, true, null);
            Diag.put("v2c.dopoRicarica", "lettura avviata alle " + new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date()));
        }
        histCharging = charging;
    }

    // ---- consumi per utenza (stima) ---------------------------------------------------------------------------
    // L'auto dà solo «clima e accessori» insieme, al kWh intero. Qui si divide la potenza misurata (V × I) ogni secondo:
    //  - fermi, clima spento, sedili e volante spenti: è tutta degli accessori → si impara (media lenta);
    //  - fermi, clima spento, sedili/volante accesi: la parte in più si impara per livello (vanno negli accessori);
    //  - fermi, clima acceso: quello che supera gli accessori è il clima → si impara per impostazione;
    //  - riscaldamento batteria possibile (opzione accesa e ≤ 10 °C fuori; l'auto non dice quando scalda):
    //    fermi e clima spento, quello che supera di 300 W gli accessori è riscaldamento → si impara;
    //  - in marcia: clima, accessori e riscaldamento valgono quanto imparato, il resto è guida.
    private static final float ACC_DEFAULT_KW = 0.35f, CLIM_DEFAULT_KW = 1.0f, HEAT_MAX_OUTSIDE = 10f;
    private static final java.util.HashMap<String, Float> learned = new java.util.HashMap<>();
    private static int heatSetting = -1;   // riscaldamento batteria: 1 acceso, 0 spento, -1 non letto
    private static long heatReadAt;
    private static int splitLog;

    private static float lw(String k, float def) {
        Float v = learned.get(k);
        return v == null ? def : v;
    }

    private static void learn(String k, float v, float def) {
        if (Float.isNaN(v) || v < 0f || v > 15f) return;
        Float old = learned.get(k);
        learned.put(k, old == null ? v : old + (v - old) * 0.03f);
    }

    /** Riscaldamento batteria dall'auto (letto ogni 30 s): 1 acceso, 0 spento, -1 non disponibile. */
    public static int batteryHeating() {
        long now = SystemClock.elapsedRealtime();
        if (now - heatReadAt > 30_000L) {
            heatReadAt = now;
            CarProps cp = VehicleClient.carProps();
            int v = cp == null ? Integer.MIN_VALUE : cp.getIntQuiet(CarProps.BATT_HEAT);
            heatSetting = v == 0 ? 1 : v == 1 ? 0 : -1;
        }
        return heatSetting;
    }

    /** ultimo valore letto (per lo schermo: nessuna lettura dall'auto nel thread principale) */
    public static int batteryHeatingCached() { return heatSetting; }

    /** dopo un comando: si rilegge subito */
    public static void batteryHeatingChanged(int now) {
        heatSetting = now;
        heatReadAt = SystemClock.elapsedRealtime();
    }

    private static String climKey(VehicleClient.State s) {
        int f = s.fanLevel;
        String fan = f == 15 ? "auto" : f <= 0 ? "0" : f <= 3 ? "1" : f <= 7 ? "2" : "3";
        boolean warm = s.outsideTemp > -100f && s.acTemp > 0 && s.acTemp > s.outsideTemp + 2f;
        return "c_" + (s.defrostOn == 1 ? "sbr" : warm ? "cal" : "fre") + (s.acOn == 1 ? "_ac" : "") + "_" + fan;
    }

    /** {clima, accessori, riscaldamento} in kWh, parte dei «out» kWh di questo secondo (kw = potenza misurata). */
    private static double[] split(VehicleClient.State s, float kw, float speed, double out) {
        if (Float.isNaN(kw) || kw <= 0f) return null;
        boolean known = !Float.isNaN(speed);
        boolean stopped = known && speed < 1f;
        boolean hvac = s.hvacPower == 1;
        int comfort = Math.max(0, s.seatLeft) + Math.max(0, s.seatRight) + (s.wheelHeat > 0 ? 2 : 0);
        boolean heatOk = batteryHeating() == 1 && s.outsideTemp > -100f && s.outsideTemp <= HEAT_MAX_OUTSIDE;
        float accW = lw("acc", ACC_DEFAULT_KW) + (comfort > 0 ? lw("comf_" + comfort, 0.1f * comfort) : 0f);
        String ck = climKey(s);
        float c, a, h;
        if (stopped) {
            if (!hvac) {
                float extra = kw - accW;
                if (heatOk && extra > 0.3f) {            // non è degli accessori: riscaldamento della batteria
                    learn("heat", extra, 0f);
                    c = 0f; a = accW; h = extra;
                } else {
                    if (comfort == 0) learn("acc", kw, ACC_DEFAULT_KW);
                    else learn("comf_" + comfort, kw - lw("acc", ACC_DEFAULT_KW), 0f);
                    c = 0f; a = kw; h = 0f;
                }
            } else {
                float cw = kw - accW;
                if (!heatOk) learn(ck, cw, CLIM_DEFAULT_KW);
                c = Math.max(0f, cw); a = Math.min(kw, accW); h = 0f;
            }
        } else {
            c = hvac ? lw(ck, CLIM_DEFAULT_KW) : 0f;
            a = accW;
            h = heatOk ? lw("heat", 0f) : 0f;
        }
        float sum = c + a + h;
        if (sum > kw) { float k = kw / sum; c *= k; a *= k; h *= k; }   // mai più della potenza misurata
        if (++splitLog % 60 == 0) Diag.put("consumi.utenze", String.format(Locale.US,
                "%s · %.2f kW → clima %.2f, accessori %.2f, batteria %.2f · imparati: %s · risc. batteria %s",
                stopped ? "fermi" : known ? "in marcia" : "velocità ?", kw, c, a, h, learnedText(),
                heatSetting == 1 ? "acceso" : heatSetting == 0 ? "spento" : "?"));
        return new double[]{out * c / kw, out * a / kw, out * h / kw};
    }

    private static String learnedText() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Float> e : new java.util.TreeMap<>(learned).entrySet()) {
            if (b.length() > 0) b.append(';');
            b.append(e.getKey()).append('=').append(String.format(Locale.US, "%.3f", e.getValue()));
        }
        return b.toString();
    }

    private static void readLearned(String t) {
        learned.clear();
        if (t == null || t.isEmpty()) return;
        for (String kv : t.split(";")) {
            int i = kv.indexOf('=');
            if (i <= 0) continue;
            try { learned.put(kv.substring(0, i), Float.parseFloat(kv.substring(i + 1))); } catch (Exception ignored) { }
        }
    }

    /** Trapezio fra due potenze (kW) su dt ms: {consumo, recupero} in kWh, diviso al passaggio per lo zero. */
    private static double[] trapeze(float a, float b, long dt) {
        double cons = 0, reg = 0;
        if (a >= 0 && b >= 0) cons = (a + b) / 2.0 * dt;
        else if (a <= 0 && b <= 0) reg = -(a + b) / 2.0 * dt;
        else {
            double before = dt * (a / (double) (a - b)), after = dt - before;
            double areaBefore = a / 2.0 * before, areaAfter = b / 2.0 * after;
            if (areaBefore >= 0) cons += areaBefore; else reg -= areaBefore;
            if (areaAfter >= 0) cons += areaAfter; else reg -= areaAfter;
        }
        return new double[]{cons / 3_600_000.0, reg / 3_600_000.0};
    }

    /** {@code parkKwh}: parte di {@code kwh} consumata in P (il punto «Solo guida» la toglie) */
    private static void point(List<Float> curve, List<Float> alt, double kwh, double parkKwh, float km) {
        if (km <= 0) return;
        float v = (float) Math.max(0, Math.min(60, kwh / km * 100));
        float vd = (float) Math.max(0, Math.min(60, (kwh - parkKwh) / km * 100));
        int n = Math.max(1, Math.min(5, Math.round(km)));
        float a = altitude();
        padAlt(curve, alt);
        List<Float> d = driveCurve.get(curve);
        for (int k = 0; k < n; k++) { curve.add(v); alt.add(a); if (d != null) d.add(vd); }
        while (curve.size() > MAX_POINTS) curve.remove(0);
        while (alt.size() > curve.size()) alt.remove(0);
        while (d != null && d.size() > curve.size()) d.remove(0);
    }

    /** quota GPS dell'auto in metri, NaN se manca o è vecchia di oltre 30 s */
    private static float altitude() {
        android.location.Location l = CarLocation.last();
        if (l == null || !l.hasAltitude()) return Float.NaN;
        long age = System.currentTimeMillis() - l.getTime();
        if (age > 30_000L || age < -60_000L) return Float.NaN;
        return (float) l.getAltitude();
    }

    /** quote mancanti (curve salvate prima del 16/11/2026): NaN in testa fino alla stessa lunghezza */
    private static void padAlt(List<Float> curve, List<Float> alt) {
        while (alt.size() < curve.size()) alt.add(0, Float.NaN);
        while (alt.size() > curve.size()) alt.remove(0);
    }

    /** Quota (m, NaN se non nota) di ogni punto di curve(period); vuota per i 12 mesi. */
    public static float[] altitudes(int period) {
        synchronized (LOCK) {
            if (period == P_YEAR) return new float[0];
            boolean tr = period == P_TRIP_A || period == P_TRIP_B;
            List<Float> c = tr ? tripCurve[period - P_TRIP_A] : period == P_START ? startCurve : chargeCurve,
                    a = tr ? tripAlt[period - P_TRIP_A] : period == P_START ? startAlt : chargeAlt;
            padAlt(c, a);
            float[] r = new float[a.size()];
            for (int i = 0; i < r.length; i++) r[i] = a.get(i);
            return r;
        }
    }

    /** Totale del mese in corso, o null se l'orologio non è ancora affidabile (all'accensione parte da 01/01). */
    private static Totals monthTotals() {
        long now = System.currentTimeMillis();
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        if (c.get(Calendar.YEAR) < 2026 || now < lastWall - 3_600_000L) return null;
        lastWall = Math.max(lastWall, now);
        String key = new SimpleDateFormat("yyyy-MM", Locale.US).format(new Date(now));
        Totals m = months.get(key);
        if (m == null) {
            m = new Totals();
            months.put(key, m);
            while (months.size() > MONTHS) months.remove(months.firstKey());
        }
        return m;
    }

    private static void applyResets(VehicleClient.State s) {
        synchronized (LOCK) {
            if (resetCharge) {
                resetCharge = false;
                charge.clear();
                chargeCurve.clear();
                driveCurve.get(chargeCurve).clear();
                segParkCharge = 0;
                chargeAlt.clear();
                segOutCharge = segRegenCharge = 0;
                segKmCharge = 0;
                soc0 = lowSoc = s.soc >= 0 ? Math.round(s.soc) : -1;
                chargeSince = seenWall;
                save();
            }
            if (resetStart) {
                resetStart = false;
                start.clear();
                startCurve.clear();
                startAlt.clear();
                segOutStart = segRegenStart = 0;
                segKmStart = 0;
            }
            if (resetYear) {
                resetYear = false;
                months.clear();
                save();
            }
            for (int k = 0; k < 2; k++) {
                // trip mai partito (prima versione con i trip): conta da adesso, appena l'orologio è valido
                if (!resetTrip[k] && tripSince[k] == 0 && seenWall > 0 && trip[k].out == 0 && trip[k].kmInt == 0 && trip[k].kmOdo == 0) {
                    tripSince[k] = seenWall;
                    dirty = true;
                }
                if (!resetTrip[k]) continue;
                resetTrip[k] = false;
                trip[k].clear();
                tripCurve[k].clear();
                driveCurve.get(tripCurve[k]).clear();
                segParkTrip[k] = 0;
                tripAlt[k].clear();
                segOutTrip[k] = segRegenTrip[k] = 0;
                segKmTrip[k] = 0;
                tripDriveMs[k] = 0;
                tripSince[k] = seenWall;
                Diag.put("consumi.trip", (k == 0 ? "A" : "B") + " azzerato");
                save();
            }
        }
    }

    // ---------------------------------------------------------------- memoria

    private static void load() {
        synchronized (LOCK) {
            readTotals(charge, sp.getString("c", ""));
            readCurve(chargeCurve, sp.getString("cc", ""));
            readCurve(driveCurve.get(chargeCurve), sp.getString("ccd", ""));
            driveOnly = sp.getBoolean("soloGuida", false);
            readCurve(chargeAlt, sp.getString("ca", ""));
            padAlt(chargeCurve, chargeAlt);
            soc0 = sp.getInt("soc0", -1);
            lowSoc = sp.getInt("low", -1);
            lastWall = sp.getLong("wall", 0L);
            chargeSince = sp.getLong("cw", 0L);
            lastSoc = sp.getInt("lastSoc", -1);
            savedSoc = lastSoc;
            savedSeen = sp.getLong("seen", 0L);
            // «dall'accensione» sopravvive a un riavvio del launcher (aggiornamento, crash) se l'auto non è rimasta
            // spenta più di 10 minuti: altrimenti ricomincia
            long seen = sp.getLong("seen", 0L), wn = System.currentTimeMillis();
            if (seen > 0 && wn >= seen && wn - seen < GAP_NEW_START_MS) {
                readTotals(start, sp.getString("s", ""));
                readCurve(startCurve, sp.getString("sc", ""));
                readCurve(driveCurve.get(startCurve), sp.getString("scd", ""));
                readCurve(startAlt, sp.getString("sa", ""));
                padAlt(startCurve, startAlt);
            }
            // «Viaggio» della Batteria: resta se l'unità non si è riavviata (aggiornamento o crash del solo launcher);
            // senza contatore degli avvii vale la pausa di 10 minuti come «dall'accensione»
            sessionBoot = bootCount();
            if (sessionBoot >= 0 ? sessionBoot == sp.getInt("vBoot", -2) : seen > 0 && wn >= seen && wn - seen < GAP_NEW_START_MS)
                readTotals(session, sp.getString("v", ""));
            Diag.put("consumi.viaggio", "avvio " + sessionBoot + ", ripreso " + String.format(java.util.Locale.ROOT, "%.2f kWh %.1f km", session.net(), session.distance()));
            addedKwh = sp.getFloat("added", 0f);
            addedOk = sp.getBoolean("addedOk", false);
            readLearned(sp.getString("imparati", ""));
            for (int k = 0; k < 2; k++) {
                String n = k == 0 ? "ta" : "tb";
                readTotals(trip[k], sp.getString(n, ""));
                readCurve(tripCurve[k], sp.getString(n + "c", ""));
                readCurve(driveCurve.get(tripCurve[k]), sp.getString(n + "cd", ""));
                readCurve(tripAlt[k], sp.getString(n + "q", ""));
                padAlt(tripCurve[k], tripAlt[k]);
                tripSince[k] = sp.getLong(n + "w", 0L);
                tripDriveMs[k] = sp.getLong(n + "t", 0L);
            }
            months.clear();
            for (String e : sp.getString("m", "").split(";")) {
                int q = e.indexOf('=');
                if (q < 0) continue;
                Totals t = new Totals();
                readTotals(t, e.substring(q + 1));
                if (e.substring(0, q).compareTo("2026") >= 0) months.put(e.substring(0, q), t);
            }
        }
    }

    private static void save() {
        if (sp == null) return;
        synchronized (LOCK) {
            StringBuilder m = new StringBuilder();
            for (Map.Entry<String, Totals> e : months.entrySet()) {
                if (m.length() > 0) m.append(';');
                m.append(e.getKey()).append('=').append(fmt(e.getValue()));
            }
            StringBuilder cc = new StringBuilder(), sc = new StringBuilder();
            for (float f : chargeCurve) { if (cc.length() > 0) cc.append(','); cc.append(String.format(Locale.US, "%.1f", f)); }
            for (float f : startCurve) { if (sc.length() > 0) sc.append(','); sc.append(String.format(Locale.US, "%.1f", f)); }
            StringBuilder ca = new StringBuilder(), sa = new StringBuilder();
            for (float f : chargeAlt) { if (ca.length() > 0) ca.append(','); ca.append(Float.isNaN(f) ? "x" : String.valueOf(Math.round(f))); }
            for (float f : startAlt) { if (sa.length() > 0) sa.append(','); sa.append(Float.isNaN(f) ? "x" : String.valueOf(Math.round(f))); }
            dirty = false;
            SharedPreferences.Editor ed = sp.edit();
            for (int k = 0; k < 2; k++) {
                String n = k == 0 ? "ta" : "tb";
                StringBuilder tc = new StringBuilder(), tq = new StringBuilder();
                for (float f : tripCurve[k]) { if (tc.length() > 0) tc.append(','); tc.append(String.format(Locale.US, "%.1f", f)); }
                for (float f : tripAlt[k]) { if (tq.length() > 0) tq.append(','); tq.append(Float.isNaN(f) ? "x" : String.valueOf(Math.round(f))); }
                ed.putString(n, fmt(trip[k])).putString(n + "c", tc.toString()).putString(n + "q", tq.toString())
                        .putString(n + "cd", curveText(driveCurve.get(tripCurve[k])))
                        .putLong(n + "w", tripSince[k]).putLong(n + "t", tripDriveMs[k]);
            }
            ed.putString("ccd", curveText(driveCurve.get(chargeCurve))).putString("scd", curveText(driveCurve.get(startCurve)));
            ed.putString("c", fmt(charge)).putString("cc", cc.toString()).putString("m", m.toString())
                    .putString("v", fmt(session)).putInt("vBoot", sessionBoot).putString("s", fmt(start)).putString("sc", sc.toString()).putString("ca", ca.toString()).putString("sa", sa.toString()).putLong("seen", seenWall).putLong("cw", chargeSince)
                    .putInt("lastSoc", lastSoc)
                    .putFloat("added", (float) addedKwh).putBoolean("addedOk", addedOk).putInt("soc0", soc0).putInt("low", lowSoc).putLong("wall", lastWall)
                    .putString("imparati", learnedText()).apply();
        }
        writeFileAsync();
    }

    /**
     * 25/11/2026: salva subito, e aspetta che sia scritto, preferenze e consumi.txt. Prima di un aggiornamento, che
     * riavvia il launcher: senza, si perdeva quello che era stato contato dopo l'ultimo salvataggio (ogni 5 minuti).
     */
    public static void saveNow() {
        if (sp == null) return;
        save();
        TripLog.saveNow();   // 02/12/2026: anche il viaggio aperto
        boolean ok = sp.edit().commit();   // scrive su disco anche quello che save() ha messo in coda
        boolean file = DocsFile.write(app, file(), fileText(), "consumi.file", "consumi.permesso");
        Diag.put("consumi.salvaSubito", (ok ? "preferenze salvate" : "preferenze NON salvate") + (file ? ", file salvato" : ", file NON salvato"));
    }

    // ---------------------------------------------------------------- copia su file (24/11/2026)

    /**
     * Testo del file: una riga per ogni valore delle preferenze «consumi», chiave|tipo|valore (s testo, l intero
     * lungo, i intero, f decimale, b sì/no). Stessi valori delle preferenze, nessuna conversione.
     */
    private static String fileText() {
        StringBuilder b = new StringBuilder("# Rivela MG4 Launcher: consumi (Trip A e B, 12 mesi, dalla ricarica, «Solo guida»)\n"
                + "# Si rilegge da solo dopo una reinstallazione del launcher. Non modificare a mano.\n"
                + "# chiave|tipo (s testo, l intero lungo, i intero, f decimale, b sì/no)|valore\n");
        long now = System.currentTimeMillis();
        b.append("#salvato|").append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(now)))
                .append('|').append(now).append('\n');
        for (Map.Entry<String, ?> e : new TreeMap<>(sp.getAll()).entrySet()) {
            Object v = e.getValue();
            char type = v instanceof String ? 's' : v instanceof Long ? 'l' : v instanceof Integer ? 'i'
                    : v instanceof Float ? 'f' : v instanceof Boolean ? 'b' : 0;
            if (type == 0) continue;   // insiemi di testi: nelle preferenze dei consumi non ce ne sono
            String val = String.valueOf(v);
            if (e.getKey().indexOf('|') >= 0 || e.getKey().indexOf('\n') >= 0 || val.indexOf('\n') >= 0) {
                Diag.put("consumi.file", "valore saltato: " + e.getKey());
                continue;
            }
            b.append(e.getKey()).append('|').append(type).append('|').append(val).append('\n');
        }
        return b.toString();
    }

    /** Scrive il file nel thread dei consumi (o in uno a parte, prima che parta). */
    private static void writeFileAsync() {
        if (sp == null) return;
        final String t = fileText();
        Runnable r = () -> DocsFile.write(app, file(), t, "consumi.file", "consumi.permesso");
        Handler hh = h;
        if (hh != null) hh.post(r); else new Thread(r, "mg4-consumi-file").start();
    }

    /**
     * Dopo una reinstallazione (preferenze dei consumi vuote) rimette i valori salvati nel file. Se le preferenze
     * ci sono già, vincono loro: sono sempre aggiornate almeno quanto il file.
     */
    private static void restoreFromFile() {
        if (sp.contains("seen") || sp.contains("c") || sp.contains("ta")) {
            // chi aggiorna da una versione senza file: la copia si crea subito, non al prossimo salvataggio
            if (!file().isFile()) writeFileAsync();
            return;
        }
        String text = DocsFile.read(app, file(), "consumi.file", "consumi.permesso");
        if (text == null) {
            Diag.put("consumi.file", "nessuna copia da ripristinare");
            return;
        }
        SharedPreferences.Editor ed = sp.edit();
        int n = 0, bad = 0;
        String when = "?";
        for (String line : text.split("\n")) {
            line = line.trim();
            if (line.startsWith("#salvato|")) {
                String[] p = line.split("\\|");
                if (p.length >= 2) when = p[1];
                continue;
            }
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] p = line.split("\\|", 3);
            if (p.length < 3 || p[1].length() != 1) { bad++; continue; }
            try {
                switch (p[1].charAt(0)) {
                    case 's': ed.putString(p[0], p[2]); break;
                    case 'l': ed.putLong(p[0], Long.parseLong(p[2])); break;
                    case 'i': ed.putInt(p[0], Integer.parseInt(p[2])); break;
                    case 'f': ed.putFloat(p[0], Float.parseFloat(p[2])); break;
                    case 'b': ed.putBoolean(p[0], Boolean.parseBoolean(p[2])); break;
                    default: bad++; continue;
                }
                n++;
            } catch (NumberFormatException e) {
                bad++;
            }
        }
        if (n == 0) {
            Diag.put("consumi.file", "copia vuota o illeggibile (" + bad + " righe scartate)");
            return;
        }
        boolean ok = ed.commit();
        Diag.put("consumi.file", (ok ? "ripristinati " : "NON ripristinati ") + n + " valori (salvato il " + when + ")"
                + (bad > 0 ? ", " + bad + " righe scartate" : ""));
    }

    private static String fmt(Totals t) {
        return String.format(Locale.US, "%.5f,%.5f,%.3f,%d,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f", t.out, t.regen, t.kmInt, t.kmOdo,
                t.clim, t.acc, t.heat, t.pOut, t.pRegen, t.pClim, t.pAcc, t.pHeat);
    }

    private static String curveText(List<Float> l) {
        StringBuilder b = new StringBuilder();
        for (float f : l) { if (b.length() > 0) b.append(','); b.append(String.format(Locale.US, "%.1f", f)); }
        return b.toString();
    }

    private static void readTotals(Totals t, String s) {
        try {
            String[] a = s.split(",");
            if (a.length >= 4) {
                t.out = Double.parseDouble(a[0]); t.regen = Double.parseDouble(a[1]);
                t.kmInt = Float.parseFloat(a[2]); t.kmOdo = Integer.parseInt(a[3]);
            }
            if (a.length >= 7) { t.clim = Double.parseDouble(a[4]); t.acc = Double.parseDouble(a[5]); t.heat = Double.parseDouble(a[6]); }
            if (a.length >= 12) {   // 24/11/2026: parte in P
                t.pOut = Double.parseDouble(a[7]); t.pRegen = Double.parseDouble(a[8]);
                t.pClim = Double.parseDouble(a[9]); t.pAcc = Double.parseDouble(a[10]); t.pHeat = Double.parseDouble(a[11]);
            }
        } catch (Exception ignored) { }
    }

    private static void readCurve(List<Float> l, String s) {
        l.clear();
        if (s.isEmpty()) return;
        for (String p : s.split(",")) {
            try { l.add(p.equals("x") ? Float.NaN : Float.parseFloat(p)); } catch (Exception ignored) { }
        }
    }
}
