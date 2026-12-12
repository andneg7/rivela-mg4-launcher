package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;

import java.lang.reflect.InvocationTargetException;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Proprietà del veicolo dal CarService di Android Automotive (riscritto da capo il 20/11/2026).
 * <p>{@code android.car} non è nell'SDK pubblico: tutto passa per reflection ({@code Car.createCar},
 * {@code getCarManager("property")}, {@code get/setIntProperty}…). Serve per quello che il servizio veicolo SAIC non
 * dà: pressione delle gomme, ricarica programmata, riscaldamento della batteria, velocità, validità della temperatura
 * esterna, motivo dell'accensione. ID delle proprietà dal firmware SWI68 (YFVehicleProperty).
 * <p>Ogni proprietà si legge nella sua area (la prima dell'elenco dell'auto, 0 per le globali). Una proprietà che l'auto
 * rifiuta (argomento non valido) o protegge con un permesso che non concede non si rilegge più in questa sessione.
 * Se il CarService cade si riparte da zero al giro di lettura successivo. Log {@code auto.carservice},
 * {@code auto.proprietà}, {@code auto.permesso.*}.
 */
public final class CarProps {
    /** ricarica programmata: stato (1 sì, 2 no, 3 sì e prosegue fino al limite) e orari di inizio e fine */
    public static final int RESER_CTRL = 557904909, RESER_ST_HOUR = 557904910, RESER_ST_MIN = 557904911,
            RESER_SP_HOUR = 557904912, RESER_SP_MIN = 557904913;
    /**
     * Riscaldamento della batteria in marcia (come nell'app Energia MG): si scrive 1 acceso, 2 spento; si legge
     * 0 acceso, 1 spento. Riferimento: MG4Dash (GPLv3), verificato là su un'MG4 il 15/10/2026.
     */
    public static final int BATT_HEAT = 557904937;
    /** pressione delle gomme (intero, area globale): anteriore sinistra, anteriore destra, posteriore sinistra, posteriore destra */
    public static final int TIRE_FL = 557847891, TIRE_FR = 557847892, TIRE_RL = 557847893, TIRE_RR = 557847894;
    /** temperatura del clima: «corrente» (sull'auto vale 0) e «ambiente» (sull'auto è l'esterna) */
    public static final int HVAC_TEMPERATURE_CURRENT = 358614274, HVAC_AMBIENT_TEMPERATURE = 358622506;
    /** validità della temperatura esterna (0 valida, 1 non valida), come la usa il SystemUI */
    public static final int HVAC_TEMPERATURE_OUTCARV = 356525352;
    /** velocità (decimale, m/s), protetta dal permesso {@link #PERM_CAR_SPEED} */
    public static final int PERF_VEHICLE_SPEED = 291504647;
    public static final String PERM_CAR_SPEED = "android.car.permission.CAR_SPEED";

    private final Context app;
    private Object car, properties;
    private volatile boolean connected;
    /** area da usare per ogni proprietà dell'elenco dell'auto */
    private final Map<Integer, Integer> areaOf = new HashMap<>();
    private boolean listed;
    private final Set<Integer> refused = Collections.synchronizedSet(new HashSet<>());
    private final Set<Integer> forbidden = Collections.synchronizedSet(new HashSet<>());
    private String lastError = "";
    private static String lastBootError;

    public CarProps(Context c) {
        app = c.getApplicationContext();
    }

    // ------------------------------------------------------------------ collegamento

    /**
     * Permesso del CarService (es. CAR_SPEED): sull'auto è «a richiesta» e il launcher se lo concede da solo grazie alla
     * firma platform. true se alla fine è concesso.
     */
    public boolean ensurePermission(String permission) {
        String label = "auto.permesso." + permission.substring(permission.lastIndexOf('.') + 1);
        if (granted(permission)) {
            Diag.put(label, "concesso");
            return true;
        }
        String why = "";
        try {
            PackageManager pm = app.getPackageManager();
            pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                    .invoke(pm, app.getPackageName(), permission, android.os.Process.myUserHandle());
        } catch (Throwable e) {
            Throwable c = cause(e);
            why = c.getClass().getSimpleName() + (c.getMessage() == null ? "" : ": " + c.getMessage());
        }
        boolean ok = granted(permission);
        Diag.put(label, ok ? "concesso ora" : "non concesso dall'auto" + (why.isEmpty() ? "" : " (" + why + ")"));
        return ok;
    }

    private boolean granted(String permission) {
        return app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    /** collegamento al CarService (da un thread in sottofondo) */
    public synchronized void connect() {
        if (car != null) return;
        if (!ensurePermission(PERM_CAR_SPEED)) {   // senza permesso la velocità non si prova nemmeno a leggerla
            forbidden.add(PERF_VEHICLE_SPEED);
            Diag.put("auto.velocità", "non letta: l'auto non concede il permesso CAR_SPEED (scritto una sola volta)");
        }
        try {
            Class<?> carClass = Class.forName("android.car.Car");
            ServiceConnection link = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder service) {
                    connected = true;
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    forget();   // su Android 9 Car non si ricollega da solo
                    Diag.put("auto.carservice", "scollegato: ci si ricollega al prossimo giro");
                }
            };
            car = carClass.getMethod("createCar", Context.class, ServiceConnection.class).invoke(null, app, link);
            carClass.getMethod("connect").invoke(car);
            Diag.put("auto.carservice", "collegamento…");
        } catch (Throwable e) {
            error("collegamento", e);
        }
    }

    /** chiude il collegamento al CarService (la sonda carica wireless lo apre solo per 10 minuti) */
    public synchronized void disconnect() {
        Object c = car;
        forget();
        if (c == null) return;
        try {
            c.getClass().getMethod("disconnect").invoke(c);
        } catch (Throwable e) {
            error("scollegamento", e);
        }
    }

    private synchronized void forget() {
        connected = false;
        car = null;
        properties = null;
        listed = false;
        areaOf.clear();
    }

    public boolean ready() {
        return connected;
    }

    /** il gestore delle proprietà, chiesto al primo uso; null se il CarService non è collegato */
    private synchronized Object manager() throws Exception {
        if (properties == null && car != null && connected) {
            properties = car.getClass().getMethod("getCarManager", String.class).invoke(car, "property");
            Diag.put("auto.carservice", properties != null ? "collegato" : "nessun property manager");
        }
        return properties;
    }

    /** legge una volta l'elenco delle proprietà dell'auto con le loro aree */
    private synchronized void readList() {
        if (listed) return;
        listed = true;
        try {
            Object m = manager();
            if (m == null) {   // CarService non ancora collegato: l'elenco si legge al prossimo uso (prima restava vuoto)
                listed = false;
                return;
            }
            List<?> configs = (List<?>) m.getClass().getMethod("getPropertyList").invoke(m);
            for (Object cfg : configs) {
                int id = (Integer) cfg.getClass().getMethod("getPropertyId").invoke(cfg);
                int[] areas = (int[]) cfg.getClass().getMethod("getAreaIds").invoke(cfg);
                areaOf.put(id, areas != null && areas.length > 0 ? areas[0] : 0);
            }
            Diag.put("auto.proprietà", configs.size() + " disponibili; TPMS " + (areaOf.containsKey(TIRE_FL) ? "sì" : "no")
                    + ", temp. interna " + (areaOf.containsKey(HVAC_TEMPERATURE_CURRENT) || areaOf.containsKey(HVAC_AMBIENT_TEMPERATURE) ? "sì" : "no"));
        } catch (Throwable e) {
            listed = false;   // si riprova al prossimo uso
            error("elenco proprietà", e);
        }
    }

    private synchronized int areaFor(int prop) {
        readList();
        Integer a = areaOf.get(prop);
        return a == null ? 0 : a;
    }

    private synchronized boolean listedProp(int prop) {
        readList();
        return areaOf.containsKey(prop);
    }

    /** {@code get<kind>Property(prop, area)} del gestore; null se il CarService non è collegato */
    private Object get(String kind, int prop) throws Exception {
        Object m = manager();
        if (m == null) return null;
        return m.getClass().getMethod("get" + kind + "Property", int.class, int.class).invoke(m, prop, areaFor(prop));
    }

    /**
     * Chat T 07/12/2026 (sonda carica wireless, solo lettura): tutte le proprietà dell'elenco dell'auto che si lasciano
     * leggere, come testo («id → valore»). Il tipo si ricava dai bit alti dell'ID (stringa, booleano, intero, decimale);
     * vettori e byte si saltano. Una proprietà che rifiuta la lettura (permesso, area) si salta senza errore nel log:
     * sull'auto sono molte e non servono qui.
     */
    public synchronized java.util.Map<Integer, String> dumpAll() {
        java.util.Map<Integer, String> out = new java.util.TreeMap<>();
        try {
            readList();
            Object m = manager();
            if (m == null) return out;
            for (Map.Entry<Integer, Integer> e : new HashMap<>(areaOf).entrySet()) {
                int id = e.getKey(), type = id & 0x00FF0000;
                String kind = type == 0x00100000 ? "String" : type == 0x00200000 ? "Boolean"
                        : type == 0x00400000 ? "Int" : type == 0x00600000 ? "Float" : null;
                if (kind == null) continue;
                try {
                    Object v = m.getClass().getMethod("get" + kind + "Property", int.class, int.class).invoke(m, id, e.getValue());
                    out.put(id, String.valueOf(v));
                } catch (Throwable ignored) {
                    // proprietà non leggibile per questo launcher: prevista per molte, si salta
                }
            }
        } catch (Throwable t) {
            error("lettura completa", t);
        }
        return out;
    }

    // ------------------------------------------------------------------ letture e scritture

    /** intero, o Integer.MIN_VALUE se non leggibile (l'errore va nel log) */
    public synchronized int getInt(int prop) {
        try {
            Object v = get("Int", prop);
            return v == null ? Integer.MIN_VALUE : (Integer) v;
        } catch (Throwable e) {
            error("lettura " + prop, e);
            return Integer.MIN_VALUE;
        }
    }

    /** come {@link #getInt}, senza errori nel log: per le proprietà che l'auto potrebbe non avere */
    public synchronized int getIntQuiet(int prop) {
        try {
            if (manager() == null || !listedProp(prop)) return Integer.MIN_VALUE;
            Object v = get("Int", prop);
            return v == null ? Integer.MIN_VALUE : (Integer) v;
        } catch (Throwable e) {
            return Integer.MIN_VALUE;
        }
    }

    /** decimale, o NaN; dopo un rifiuto dell'auto (permesso o proprietà assente) non si rilegge più */
    public synchronized float getFloat(int prop) {
        if (refused.contains(prop) || forbidden.contains(prop)) return Float.NaN;
        try {
            Object v = get("Float", prop);
            return v == null ? Float.NaN : (Float) v;
        } catch (Throwable e) {
            Throwable c = cause(e);
            String hex = Integer.toHexString(prop);
            if (c instanceof SecurityException) {
                forbidden.add(prop);
                Diag.put("auto.permessoNegato." + hex, "non letta più in questa sessione (" + c.getMessage() + ")");
            } else if (c instanceof IllegalArgumentException) {
                refused.add(prop);
                Diag.put("auto.proprietàNonSupportata." + hex, "non disponibile su questa auto (" + c.getClass().getSimpleName() + ")");
            } else {
                error("lettura " + prop, e);
            }
            return Float.NaN;
        }
    }

    /** scrive un intero in un'area precisa (comandi del pannello rapido) */
    public synchronized boolean setIntArea(int prop, int area, int value) {
        try {
            Object m = manager();
            if (m == null) return false;
            m.getClass().getMethod("setIntProperty", int.class, int.class, int.class).invoke(m, prop, area, value);
            return true;
        } catch (Throwable e) {
            error("scrittura " + prop, e);
            return false;
        }
    }

    /** scrive un intero nell'area della proprietà */
    public synchronized boolean setInt(int prop, int value) {
        return setIntArea(prop, areaFor(prop), value);
    }

    /** false se la proprietà non è nell'elenco dell'auto o è stata rifiutata; null se non si sa ancora */
    public synchronized Boolean available(int prop) {
        if (refused.contains(prop)) return false;
        if (!connected) return null;
        readList();
        return listed ? areaOf.containsKey(prop) : null;
    }

    /**
     * Motivo dell'ultima accensione dell'unità (CarPowerManager.getBootReason): 1 utente, 2 sblocco, 3 timer, 4 porta,
     * 5 avvio da remoto; -1 se non si legge (il motivo va una volta nel log).
     */
    public synchronized int bootReason() {
        try {
            if (car == null || !connected) return -1;
            Object power = car.getClass().getMethod("getCarManager", String.class).invoke(car, "power");
            if (power == null) {
                bootError("gestore «power» assente");
                return -1;
            }
            return (Integer) power.getClass().getMethod("getBootReason").invoke(power);
        } catch (Throwable e) {
            bootError(cause(e).toString());
            return -1;
        }
    }

    private static void bootError(String why) {
        if (why.equals(lastBootError)) return;
        lastBootError = why;
        Diag.error("remoto.motivoAccensione", why);
    }

    // ------------------------------------------------------------------ attrezzi

    private static Throwable cause(Throwable e) {
        return e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
    }

    /** errore nel log, una volta sola finché non cambia */
    private void error(String what, Throwable e) {
        String text = what + ": " + cause(e);
        if (text.equals(lastError)) return;
        lastError = text;
        Diag.error("auto.carservice", text);
    }

    /**
     * Pressione in bar dal valore grezzo del sensore: kPa (es. 250), decimi di bar o millibar. NaN se fuori scala.
     */
    public static float toBar(int raw) {
        // l'unità si capisce dall'ordine di grandezza: 10–99 decimi di bar, 100–500 kPa, 501–5000 millibar
        float divisor;
        if (raw < 10 || raw > 5000) divisor = 0f;            // vuoto, negativo (anche MIN_VALUE) o fuori scala
        else if (raw < 100) divisor = 10f;
        else if (raw <= 500) divisor = 100f;
        else divisor = 1000f;
        return divisor == 0f ? Float.NaN : raw / divisor;
    }
}
