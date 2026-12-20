package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.IBinder;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Segnali di guida per l'auto 3D della home (gli stessi dell'app 360):
 * - proprietà di sistema arcsoft.avm.*: marcia (1 P, 2 R, 3 N, 4 D), freccia (0, 1 sinistra, 2 destra),
 *   velocità in km/h, angolo del volante in gradi (positivo = sinistra);
 * - gestore «lamp» del servizio auto (android.car): uscite vere delle frecce sinistra/destra (valgono anche per le
 *   quattro frecce), spia delle frecce sul cruscotto (0 / 1 sinistra / 2 destra, la sola che cambia in auto), quattro frecce, stato dei fari (HEADLIGHTS_STATE standard: 0 spenti, 1 accesi, 2 diurne).
 * Tutto per riflessione: quello che sull'unità non c'è resta a -1 e la vista 3D ne fa a meno.
 */
public final class DriveSignals {
    static final int ID_LDIRCN_IO = 555782948, ID_RDIRCN_IO = 555782949, ID_DIRCN_IND_LAMP = 557880102;
    static final int ID_HEADLIGHTS_STATE = 289410560, ID_HAZARD = 289410563, ID_HEADLIGHTS_SWITCH = 289410576;
    /** manopola delle luci dell'MG4 (provata in auto: 0 spente, 3 AUTO; 1 posizione e 2 anabbaglianti da confermare) */
    static final int ID_LIGHT_KNOB = 557880099;

    public static volatile int lampL = -1, lampR = -1, ind = -1, hazard = -1, headlights = -1, headSwitch = -1, knob = -1;
    private static volatile String state = "off";
    private static Object car;
    private static final long[] flips = new long[8];
    private static int flipIx;

    // proprietà di sistema (lette al massimo ogni 100 ms)
    private static long readAt;
    private static int gear = 1, turnLamp;
    private static double speed, steer;
    private static Method getProp;

    private DriveSignals() { }

    public static synchronized void start(Context c) {
        if (car != null) return;
        final Context app = c.getApplicationContext();
        try {
            Class<?> carCls = Class.forName("android.car.Car");
            ServiceConnection sc = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder b) {
                    new Thread(DriveSignals::connected, "mg4-drive-signals").start();
                }
                @Override public void onServiceDisconnected(ComponentName n) { state = "scollegato"; }
            };
            car = carCls.getMethod("createCar", Context.class, ServiceConnection.class).invoke(null, app, sc);
            carCls.getMethod("connect").invoke(car);
            state = "collegamento";
        } catch (Throwable t) {
            state = "niente servizio auto: " + t.getClass().getSimpleName();
        }
        Diag.put("auto3d.segnali", state);
    }

    private static void connected() {
        try {
            Object lamp = car.getClass().getMethod("getCarManager", String.class).invoke(car, "lamp");
            if (lamp == null) { state = "nessun gestore luci"; Diag.put("auto3d.segnali", state); return; }
            Method get = lamp.getClass().getMethod("getGlobalProperty", Class.class, int.class);
            lampL = readBool(get, lamp, ID_LDIRCN_IO);
            lampR = readBool(get, lamp, ID_RDIRCN_IO);
            ind = readInt(get, lamp, ID_DIRCN_IND_LAMP);
            hazard = readInt(get, lamp, ID_HAZARD);
            headlights = readInt(get, lamp, ID_HEADLIGHTS_STATE);
            headSwitch = readInt(get, lamp, ID_HEADLIGHTS_SWITCH);
            knob = readInt(get, lamp, ID_LIGHT_KNOB);
            Class<?> cb = null;
            for (Class<?> k : lamp.getClass().getDeclaredClasses()) if (k.getSimpleName().equals("CarLampEventCallback")) cb = k;
            if (cb == null) cb = Class.forName("android.car.hardware.CarLampManager$CarLampEventCallback");
            Object listener = Proxy.newProxyInstance(cb.getClassLoader(), new Class<?>[]{cb}, new InvocationHandler() {
                @Override public Object invoke(Object p, Method m, Object[] a) {
                    String n = m.getName();
                    if (n.equals("onChangeEvent") && a != null && a.length == 1 && a[0] != null) onEvent(a[0]);
                    else if (n.equals("toString")) return "mg4-launcher lamp listener";
                    else if (n.equals("hashCode")) return System.identityHashCode(p);
                    else if (n.equals("equals")) return a != null && a.length == 1 && p == a[0];
                    return null;
                }
            });
            lamp.getClass().getMethod("registerCallback", cb).invoke(lamp, listener);
            state = "ok";
            dumpLamp(lamp, get);
        } catch (Throwable t) {
            state = "errore: " + t.getClass().getSimpleName() + (t.getCause() != null ? " / " + t.getCause() : "");
        }
        Diag.put("auto3d.segnali", state + " · frecce L " + lampL + " R " + lampR + " · spia frecce " + ind + " · 4 frecce " + hazard
                + " · fari " + headlights + " · comando fari " + headSwitch + " · manopola luci " + knob);
    }

    /**
     * Diagnostica per trovare gli abbaglianti (15/11/2026): nomi delle costanti intere del gestore luci e valori
     * iniziali di tutte le proprietà luci vicine a quelle note (0x21409300–0x2140937F). Poi ogni cambiamento va nel
     * log come luci.ev.&lt;id&gt; (onEvent): accendendo e spegnendo gli abbaglianti si vede quale proprietà cambia.
     */
    private static void dumpLamp(Object lamp, Method get) {
        StringBuilder k = new StringBuilder();
        try {
            for (Class<?> c = lamp.getClass(); c != null && c != Object.class; c = c.getSuperclass())
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (!java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.getType() != int.class) continue;
                    f.setAccessible(true);
                    k.append(f.getName()).append('=').append(f.getInt(null)).append(' ');
                }
        } catch (Throwable t) { k.append("errore ").append(t.getClass().getSimpleName()); }
        Diag.put("luci.costanti", k.toString().trim());
        StringBuilder v = new StringBuilder();
        for (int id = 0x21409300; id < 0x21409380; id++) {
            int iv = readInt(get, lamp, id);
            if (iv == -2) { iv = readBool(get, lamp, id); if (iv < 0) continue; v.append("b"); }
            else if (iv < 0) continue;
            v.append(id).append('=').append(iv).append(' ');
        }
        Diag.put("luci.iniziali", v.toString().trim());
    }

    private static int evLogged;

    private static int readBool(Method get, Object lamp, int id) {
        try { Object v = get.invoke(lamp, Boolean.class, id); return v == null ? -1 : ((Boolean) v) ? 1 : 0; } catch (Throwable t) { return -2; }
    }

    private static int readInt(Method get, Object lamp, int id) {
        try { Object v = get.invoke(lamp, Integer.class, id); return v == null ? -1 : (Integer) v; } catch (Throwable t) { return -2; }
    }

    private static void onEvent(Object cpv) {
        try {
            int id = (Integer) cpv.getClass().getMethod("getPropertyId").invoke(cpv);
            Object v = cpv.getClass().getMethod("getValue").invoke(cpv);
            int iv = v instanceof Boolean ? (((Boolean) v) ? 1 : 0) : v instanceof Number ? ((Number) v).intValue() : -3;
            boolean known = true;
            if (id == ID_LDIRCN_IO || id == ID_RDIRCN_IO) { synchronized (flips) { flips[flipIx++ & 7] = System.currentTimeMillis(); } }
            if (id == ID_LDIRCN_IO) lampL = iv;
            else if (id == ID_RDIRCN_IO) lampR = iv;
            else if (id == ID_DIRCN_IND_LAMP) { ind = iv; Diag.put("auto3d.freccia", iv == 1 ? "sinistra" : iv == 2 ? "destra" : iv == 3 ? "entrambe" : "spenta"); }
            else if (id == ID_HAZARD) hazard = iv;
            else if (id == ID_HEADLIGHTS_STATE) headlights = iv;
            else if (id == ID_HEADLIGHTS_SWITCH) headSwitch = iv;
            else if (id == ID_LIGHT_KNOB) knob = iv;
            else known = false;
            // ogni cambiamento delle luci nel log (per trovare gli abbaglianti), tranne le frecce che lampeggiano;
            // al massimo 300 per avvio
            if (evLogged < 300 && id != ID_DIRCN_IND_LAMP && id != ID_LDIRCN_IO && id != ID_RDIRCN_IO) { evLogged++; Diag.put("luci.ev." + id, String.valueOf(v)); }
        } catch (Throwable ignored) { }
    }

    /** true se le uscite delle frecce cambiano da sole (seguono il lampeggio vero): niente lampeggio interno */
    public static boolean liveBlink() {
        long now = System.currentTimeMillis();
        int n = 0;
        synchronized (flips) { for (long t : flips) if (now - t < 3000) n++; }
        return n >= 2;
    }

    private static String prop(String k) {
        try {
            if (getProp == null) getProp = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
            return (String) getProp.invoke(null, k);
        } catch (Throwable t) {
            return "";
        }
    }

    private static double num(String k, double def) {
        try { String s = prop(k).trim(); return s.isEmpty() ? def : Double.parseDouble(s); } catch (Throwable t) { return def; }
    }

    private static synchronized void readProps() {
        long now = System.currentTimeMillis();
        if (now - readAt < 100) return;
        readAt = now;
        gear = (int) Math.round(num("arcsoft.avm.mCurCarGear", 1));
        turnLamp = (int) Math.round(num("arcsoft.avm.mCurCarTurnLamp", 0));
        speed = num("arcsoft.avm.mCurCarSpeed", 0);
        updateBraking(now);
        steer = num("arcsoft.avm.mCurCarWheelAngle", 0);
    }

    // ---- luce freno ricavata dalla decelerazione (la SWI68 non dà il segnale di stop): derivata della velocità, non
    // dell'accelerometro (niente pendenze, dossi o orientamento della radio). Soglie: accesa sopra 1,3 m/s² per 200 ms,
    // spenta sotto 0,7 m/s² (o dopo 400 ms senza frenata). Da provare in auto: log «luce.freno».
    private static final double BRAKE_ON = 1.3, BRAKE_OFF = 0.7;
    private static final long BRAKE_ON_MS = 200, BRAKE_HOLD_MS = 400;
    private static double lastSpeed = -1, decel;
    private static long lastSpeedAt, aboveSince, belowSince;
    private static boolean braking;

    private static void updateBraking(long now) {
        if (lastSpeed < 0 || now - lastSpeedAt > 1000) {      // primo campione o lettura ferma da troppo
            lastSpeed = speed; lastSpeedAt = now; decel = 0; aboveSince = 0; belowSince = now;
            setBraking(false, now);
            return;
        }
        double dt = (now - lastSpeedAt) / 1000.0;
        // decelerazione in m/s² (positiva = rallenta), media mobile su circa 300 ms
        decel += 0.4 * (((lastSpeed - speed) / 3.6) / dt - decel);
        lastSpeed = speed; lastSpeedAt = now;
        if (speed < 3) { aboveSince = 0; setBraking(false, now); return; }
        if (decel >= BRAKE_ON) {
            if (aboveSince == 0) aboveSince = now;
            belowSince = 0;
            if (now - aboveSince >= BRAKE_ON_MS) setBraking(true, now);
        } else if (decel < BRAKE_OFF) {
            aboveSince = 0;
            if (belowSince == 0) belowSince = now;
            if (now - belowSince >= BRAKE_HOLD_MS) setBraking(false, now);
        }
    }

    private static void setBraking(boolean on, long now) {
        if (on == braking) return;
        braking = on;
        // ogni cambio nel log, al massimo 200 per avvio (per tarare le soglie in auto)
        if (brakeLogged < 200) { brakeLogged++; Diag.put("luce.freno", (on ? "accesa" : "spenta") + " decel=" + Math.round(decel * 100) / 100.0 + " m/s2 v=" + Math.round(speed) + " km/h"); }
    }
    private static int brakeLogged;

    /** Stato attuale per la vista 3D. */
    public static final class Now {
        /** gradi delle ruote anteriori (positivo = sinistra) */
        public double wheelDeg;
        public double kmh;
        public boolean reverse, lights;
        /** luce freno dedotta dalla decelerazione */
        public boolean braking;
        /** solo luci di posizione (fanali dietro accesi, fari davanti spenti) */
        public boolean parkOnly;
        /** 1 sinistra, 2 destra, 3 entrambe (quattro frecce), 0 niente */
        public int turn;
        /** le uscite seguono già il lampeggio vero */
        public boolean live;
    }

    /** night: il sistema è in modalità notte (serve per la manopola su AUTO) */
    public static void read(Now out, boolean night) {
        readProps();
        out.wheelDeg = Math.signum(steer) * wheelAngle(steer);
        out.kmh = Math.max(0, speed);
        out.reverse = gear == 2;
        out.braking = braking;
        // manopola: 2 anabbaglianti, 3 AUTO (accesi quando è buio, come decide il sistema), 1 posizione
        int k = knob;
        if (k >= 0) {
            out.lights = k == 2 || (k == 3 && night);
            out.parkOnly = k == 1;
        } else {
            out.lights = headlights == 1 || (headlights < 0 && headSwitch == 1);
            out.parkOnly = false;
        }
        int lamp = turnLamp == 1 ? 1 : turnLamp == 2 ? 2 : 0;
        boolean fromCar = lampL >= 0 && lampR >= 0;
        boolean live = fromCar && liveBlink();
        int car = (lampL == 1 ? 1 : 0) | (lampR == 1 ? 2 : 0);
        if (fromCar) lamp = live ? car : car | lamp;
        // spia delle frecce sul cruscotto (0 spenta, 1 sinistra, 2 destra): l'unico segnale che sull'MG4 avvisa davvero
        // quando si aziona la leva; le uscite sinistra/destra restano ferme a 0
        if (!live && ind >= 1 && ind <= 3) lamp |= ind;
        if (hazard == 1 && !live) lamp = 3;
        out.turn = lamp;
        out.live = live;
    }

    /** angolo delle ruote dall'angolo del volante (tabella dell'MG4, come l'app 360) */
    static double wheelAngle(double sw) {
        double[][] T = {{0, 0}, {99.65, 6.89}, {199.3, 14.07}, {249.13, 17.81}, {298.96, 21.69}, {348.78, 25.72},
            {398.61, 29.95}, {448.44, 34.41}, {485.81, 37.94}, {516.95, 41.04}};
        double a = Math.min(Math.abs(sw), 516.95);
        for (int i = 1; i < T.length; i++)
            if (a <= T[i][0]) return T[i - 1][1] + (a - T[i - 1][0]) * (T[i][1] - T[i - 1][1]) / (T[i][0] - T[i - 1][0]);
        return 41.04;
    }
}
