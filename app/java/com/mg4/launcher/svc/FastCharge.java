package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/**
 * Curva della ricarica rapida (DC). Metodo ripreso da MG4 Control (ChargeLog / ChargeEnCours / ChargeMonitor),
 * riscritto qui:
 * <ul>
 * <li>potenza che ENTRA nella batteria = −(V × I) del pacco (fonte e filtri di {@link EnergyMonitor}); se manca,
 * la potenza di ricarica dichiarata dall'auto;</li>
 * <li>un punto della curva ogni 5 s (tempo, kW, %), il picco preso a ogni lettura;</li>
 * <li>energia a trapezi tra due letture, solo la parte positiva; oltre 10 s senza letture il tratto non si conta
 * e la ricarica è segnata «vista in parte»;</li>
 * <li>se riparte entro 10 minuti dallo stop è la stessa ricarica (le colonnine rapide fanno pause).</li>
 * </ul>
 * La ricarica è rapida se l'auto segnala la presa DC (proprietà della presa, come MG4 Control), non per la potenza.
 * Si tiene solo una ricarica rapida: quella in corso o l'ultima, salvata anche dopo un riavvio del launcher.
 * Le ricariche AC non vengono registrate.
 */
public final class FastCharge {
    private static final long POINT_MS = 5_000L, GAP_MS = 10_000L, RESUME_MS = 10 * 60_000L;
    private static final int MAX_POINTS = 2_400;   // 3 h e 20 min a un punto ogni 5 s

    /** Una ricarica: curva e totali. I tempi dei punti sono in secondi dall'inizio. */
    public static final class Session {
        public float[] t = new float[64], kw = new float[64], soc = new float[64];
        public int n;
        public long startWall;            // ora di inizio (0 se l'orologio non era valido)
        public long durationMs;
        public float socStart = Float.NaN, socEnd = Float.NaN, kwMax, energy;
        public boolean dc, partial, live;

        void add(float ts, float k, float s) {
            if (n >= MAX_POINTS) return;
            if (n == t.length) {
                int m = Math.min(MAX_POINTS, n * 2);
                t = java.util.Arrays.copyOf(t, m);
                kw = java.util.Arrays.copyOf(kw, m);
                soc = java.util.Arrays.copyOf(soc, m);
            }
            t[n] = ts;
            kw[n] = k;
            soc[n] = s;
            n++;
        }

        Session copy() {
            Session c = new Session();
            c.t = java.util.Arrays.copyOf(t, Math.max(1, n));
            c.kw = java.util.Arrays.copyOf(kw, Math.max(1, n));
            c.soc = java.util.Arrays.copyOf(soc, Math.max(1, n));
            c.n = n;
            c.startWall = startWall;
            c.durationMs = durationMs;
            c.socStart = socStart;
            c.socEnd = socEnd;
            c.kwMax = kwMax;
            c.energy = energy;
            c.dc = dc;
            c.partial = partial;
            c.live = live;
            return c;
        }

        /** potenza media sulla durata, kW (NaN se troppo breve) */
        public float avgKw() {
            return durationMs > 60_000L ? energy / (durationMs / 3_600_000f) : Float.NaN;
        }
    }

    private static final Object LOCK = new Object();
    private static SharedPreferences sp;
    private static Session cur, saved;
    private static boolean finished;
    private static long startEl, endEl, lastRead, lastPoint, lastSave;
    private static float lastIn = Float.NaN;
    private static volatile int version;

    /** presa AC / DC dell'auto (come MG4 Control: AC 2 / DC 0 in alternata, 4 / 1 in continua; 1023 = non valido) */
    private static final int PLUG_AC = 0x2140f43e, PLUG_DC = 0x2140f43f, INVALID = 1023;
    private static volatile Boolean plugDc;   // null = non si sa (proprietà non leggibili)
    private static long typeAt;

    /** true in continua, false in alternata, null se l'auto non lo dice: deciso dal tipo di presa, non dalla potenza */
    public static Boolean plugDc() { return plugDc; }

    private static void readType(long now, boolean charging, VehicleClient.State s) {
        if (!charging && now - typeAt < 5_000L) return;
        typeAt = now;
        CarProps cp = VehicleClient.carProps();
        int ac = cp == null ? Integer.MIN_VALUE : cp.getIntQuiet(PLUG_AC), dc = cp == null ? Integer.MIN_VALUE : cp.getIntQuiet(PLUG_DC);
        boolean dcOn = dc != Integer.MIN_VALUE && dc != 0 && dc != INVALID;
        boolean acOn = ac != Integer.MIN_VALUE && ac != 0 && ac != INVALID;
        Boolean t = dcOn ? Boolean.TRUE : acOn ? Boolean.FALSE : null;
        // proprietà non leggibili: lo stato di ricarica dell'auto (10 = ricarica rapida)
        if (t == null && charging) t = s.chargingStatus == 10;
        if (t != plugDc) Diag.put("ricarica.tipo", "presa AC=" + raw(ac) + " DC=" + raw(dc) + " stato=" + s.chargingStatus + " → " + (t == null ? "?" : t ? "DC" : "AC"));
        plugDc = t;
    }

    private static String raw(int v) { return v == Integer.MIN_VALUE ? "?" : String.valueOf(v); }

    private FastCharge() { }

    static void init(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("curva_dc", Context.MODE_PRIVATE);
        synchronized (LOCK) { saved = load(); }
    }

    /** La ricarica rapida da mostrare: quella in corso se è DC, altrimenti l'ultima salvata (null se nessuna). */
    public static Session shown() {
        synchronized (LOCK) {
            if (cur != null && cur.dc) return cur.copy();
            return saved == null ? null : saved.copy();
        }
    }

    /** cambia a ogni nuovo punto: la scheda ridisegna solo allora */
    public static int version() { return version; }

    /**
     * Una lettura (ogni secondo, dal giro di EnergyMonitor). {@code batteryKw} è la potenza del pacco con il segno
     * dei consumi (positiva in scarica), NaN se non nota.
     */
    static void sample(long now, VehicleClient.State s, boolean charging, float batteryKw) {
        float soc = s.soc >= 0 && s.soc <= 100 ? s.soc : Float.NaN;
        readType(now, charging, s);
        synchronized (LOCK) {
            if (charging) {
                float in = !Float.isNaN(batteryKw) ? -batteryKw : s.chargeKw > 0.05f && s.chargeKw < 400f ? s.chargeKw : Float.NaN;
                if (cur == null || finished && now - endEl > RESUME_MS) {
                    cur = new Session();
                    long wall = System.currentTimeMillis();
                    cur.startWall = wall > 1_767_225_600_000L ? wall : 0L;   // dal 2026: orologio valido
                    cur.socStart = soc;
                    startEl = now;
                    lastRead = 0;
                    lastPoint = 0;
                    lastIn = Float.NaN;
                    finished = false;
                } else if (finished) {
                    finished = false;   // ripresa dopo una pausa: stessa ricarica
                    lastRead = 0;
                    lastIn = Float.NaN;
                }
                if (Boolean.TRUE.equals(plugDc)) cur.dc = true;   // tipo di presa, non soglia di potenza
                if (lastRead != 0 && now - lastRead > GAP_MS) cur.partial = true;
                if (!Float.isNaN(in) && !Float.isNaN(lastIn) && lastRead != 0) {
                    long dt = now - lastRead;
                    if (dt > 0 && dt <= GAP_MS) cur.energy += Math.max(0f, (lastIn + in) / 2f) * dt / 3_600_000f;
                }
                lastRead = now;
                lastIn = in;
                if (!Float.isNaN(in) && in > cur.kwMax) cur.kwMax = in;
                if (!Float.isNaN(soc)) cur.socEnd = soc;
                cur.durationMs = now - startEl;
                cur.live = true;
                if (lastPoint == 0 || now - lastPoint >= POINT_MS) {
                    cur.add((now - startEl) / 1000f, Float.isNaN(in) ? Float.NaN : Math.max(0f, in), soc);
                    lastPoint = now;
                    version++;
                }
                if (cur.dc && now - lastSave > 60_000L) { lastSave = now; saved = cur; save(cur); }
            } else if (cur != null && !finished) {
                finished = true;
                endEl = now;
                if (now - lastRead > GAP_MS) cur.partial = true;
                cur.live = false;
                version++;
                if (cur.dc) { saved = cur; save(cur); }
                Diag.put("ricarica.rapida", cur.dc ? String.format(Locale.US, "fine: %.1f kWh in %d min, picco %.0f kW, %s → %s %%%s",
                        cur.energy, cur.durationMs / 60_000L, cur.kwMax, fmt(cur.socStart), fmt(cur.socEnd), cur.partial ? " (vista in parte)" : "")
                        : "ricarica AC: non registrata");
            }
            if (cur != null && cur.live && cur.dc && saveTick++ % 30 == 0) {
                Diag.put("ricarica.rapida", String.format(Locale.US, "in corso: %.1f kW, %.2f kWh, %d punti, %s %%", lastIn, cur.energy, cur.n, fmt(soc)));
            }
        }
    }

    private static int saveTick;

    private static String fmt(float v) { return Float.isNaN(v) ? "?" : String.format(Locale.US, "%.0f", v); }

    // ---------------------------------------------------------------- memoria

    private static void save(Session s) {
        if (sp == null) return;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.n; i++) {
            if (i > 0) b.append(';');
            b.append(String.format(Locale.US, "%.0f,%.1f,%.1f", s.t[i], s.kw[i], s.soc[i]));
        }
        sp.edit().putString("pts", b.toString())
                .putString("tot", String.format(Locale.US, "%d,%d,%.1f,%.1f,%.2f,%.4f,%d", s.startWall, s.durationMs, s.socStart, s.socEnd,
                        s.kwMax, s.energy, s.partial ? 1 : 0))
                .apply();
    }

    private static Session load() {
        if (sp == null) return null;
        String tot = sp.getString("tot", "");
        if (tot.isEmpty()) return null;
        try {
            String[] a = tot.split(",");
            Session s = new Session();
            s.startWall = Long.parseLong(a[0]);
            s.durationMs = Long.parseLong(a[1]);
            s.socStart = Float.parseFloat(a[2]);
            s.socEnd = Float.parseFloat(a[3]);
            s.kwMax = Float.parseFloat(a[4]);
            s.energy = Float.parseFloat(a[5]);
            s.partial = "1".equals(a[6]);
            s.dc = true;
            for (String p : sp.getString("pts", "").split(";")) {
                String[] q = p.split(",");
                if (q.length == 3) s.add(Float.parseFloat(q[0]), Float.parseFloat(q[1]), Float.parseFloat(q[2]));
            }
            return s;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
