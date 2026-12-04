package com.mg4.launcher.svc;

import android.content.Context;
import android.os.SystemClock;

import java.util.Calendar;

/**
 * Ora data dall'auto (25/11/2026, chat B, richiesta dell'utente 19:47).
 * <p>All'accensione remota (clima da remoto) la radio riparte con l'orologio di sistema al 01/01 e, nel box senza GPS
 * e con la rete di bordo spenta, ci resta anche 15 minuti: il tema automatico non sa che è notte. L'auto però manda
 * l'ora alla radio con la proprietà {@code CLOCK_TIME_INQUIRE} (0x21705B5E, CarVendorExtensionManager): è quella con
 * cui il servizio SAIC {@code systemsettingservice} (IGeneralBinder) imposta l'orologio. Formato, letto dal suo
 * codice: almeno 8 byte, anno su due byte ({@code b0 << 8 | b1}), mese 1–12, giorno, ora, minuti, secondi, formato
 * 12/24 ore; ora locale.
 * <p>Solo lettura, mai scritture (CLOCK_SET_TIME 0x21705B5C non si usa). Si legge solo finché l'orologio di sistema
 * non è valido (anno prima del 2026), ogni 10 s per al massimo 30 minuti. Nel log: {@code orologio.auto}.
 */
public final class CarClock {

    /** ora mandata dall'auto alla radio (byte) */
    private static final int TIME_INQUIRE = 0x21705B5E;
    /** ora dell'accensione (byte, stesso formato: provata come seconda scelta) */
    private static final int POWER_ON_TIME = 0x21705B61;

    private static final long EVERY_MS = 10_000L, FOR_MS = 30 * 60_000L;

    private static volatile boolean started;
    /** ultima ora valida letta dall'auto (ms) e quando è stata letta (elapsedRealtime); -1 = nessuna */
    private static volatile long carMs = -1, readAt;
    private static volatile Object car;

    private CarClock() { }

    /** vero se l'orologio di sistema è credibile (dopo l'accensione parte dal 01/01) */
    public static boolean systemClockValid() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.YEAR) >= 2026;
    }

    /**
     * Ora attuale secondo l'auto (ms, ora di sistema equivalente), stimata dall'ultima lettura più il tempo passato;
     * -1 se l'auto non l'ha data.
     */
    public static long now() {
        long ms = carMs;
        return ms < 0 ? -1 : ms + (SystemClock.elapsedRealtime() - readAt);
    }

    /** Avvia la lettura in un thread, una volta sola e solo se l'orologio di sistema non è ancora valido. */
    public static void start(Context c) {
        if (started || systemClockValid()) return;
        started = true;
        final Context app = c.getApplicationContext();
        Thread t = new Thread(() -> {
            long until = SystemClock.elapsedRealtime() + FOR_MS;
            String lastRaw = null;
            while (SystemClock.elapsedRealtime() < until && !systemClockValid()) {
                try {
                    byte[] inq = readBytes(app, TIME_INQUIRE), on = readBytes(app, POWER_ON_TIME);
                    String raw = "richiesta " + hex(inq) + " · accensione " + hex(on);
                    long ms = parse(inq);
                    String from = "richiesta";
                    if (ms < 0) {
                        ms = parse(on);
                        from = "accensione";
                    }
                    if (ms >= 0) {
                        carMs = ms;
                        readAt = SystemClock.elapsedRealtime();
                    }
                    if (!raw.equals(lastRaw)) {
                        lastRaw = raw;
                        Diag.put("orologio.auto", raw + (ms >= 0
                                ? " → " + new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", java.util.Locale.ITALY)
                                        .format(new java.util.Date(ms)) + " (da " + from + ")"
                                : " → nessuna ora valida"));
                    }
                } catch (Throwable e) {
                    Diag.put("orologio.auto", "lettura non riuscita: " + e);
                }
                SystemClock.sleep(EVERY_MS);
            }
            disconnect();
            Diag.put("orologio.fine", systemClockValid() ? "orologio di sistema valido: lettura finita"
                    : "30 minuti senza orologio valido: lettura finita");
        }, "orologio-auto");
        t.setDaemon(true);
        t.start();
    }

    /** ms dell'ora nei byte dell'auto, -1 se mancano o non sono un'ora credibile */
    static long parse(byte[] b) {
        if (b == null || b.length < 8) return -1;
        int year = (b[0] << 8) | (b[1] & 0xFF);
        int month = b[2] & 0xFF, day = b[3] & 0xFF, hour = b[4] & 0xFF, min = b[5] & 0xFF, sec = b[6] & 0xFF;
        if (year < 2026 || year > 2100 || month < 1 || month > 12 || day < 1 || day > 31 || hour > 23 || min > 59 || sec > 59) {
            return -1;
        }
        Calendar c = Calendar.getInstance();   // ora locale, come fa il servizio SAIC
        c.clear();
        c.set(year, month - 1, day, hour, min, sec);
        return c.getTimeInMillis();
    }

    private static String hex(byte[] b) {
        if (b == null) return "?";
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < b.length && i < 12; i++) s.append(i == 0 ? "" : " ").append(String.format("%02x", b[i] & 0xFF));
        return s.toString();
    }

    /** a fine lettura scollega il servizio dell'auto, così il collegamento non resta aperto (25/11/2026) */
    private static void disconnect() {
        Object c = car;
        car = null;
        if (c == null) return;
        try {
            c.getClass().getMethod("disconnect").invoke(c);
        } catch (Throwable e) {
            Diag.put("orologio.auto", "scollegamento non riuscito: " + e);
        }
    }

    /** proprietà a byte dell'auto, per reflection come le altre letture (null se non c'è) */
    private static byte[] readBytes(Context app, int id) throws Exception {
        Class<?> carCls = Class.forName("android.car.Car");
        if (car == null) {
            car = carCls.getMethod("createCar", Context.class, android.content.ServiceConnection.class).invoke(null, app,
                    new android.content.ServiceConnection() {
                        @Override public void onServiceConnected(android.content.ComponentName n, android.os.IBinder b) { }
                        @Override public void onServiceDisconnected(android.content.ComponentName n) { car = null; }
                    });
            carCls.getMethod("connect").invoke(car);
        }
        Object pm = null;
        for (int i = 0; i < 20 && pm == null; i++) {
            try {
                pm = carCls.getMethod("getCarManager", String.class).invoke(car, "property");
            } catch (Throwable e) {
                Thread.sleep(250);   // collegamento al servizio dell'auto non ancora pronto: si riprova
            }
        }
        if (pm == null) throw new IllegalStateException("gestore delle proprietà non disponibile");
        Object v;
        try {
            v = pm.getClass().getMethod("getProperty", Class.class, int.class, int.class).invoke(pm, byte[].class, id, 0);
        } catch (java.lang.reflect.InvocationTargetException e) {
            return null;   // proprietà non in elenco o non leggibile su questa unità: si prova l'altra
        }
        if (v == null) return null;
        Object val = v.getClass().getMethod("getValue").invoke(v);
        return val instanceof byte[] ? (byte[]) val : null;
    }
}
