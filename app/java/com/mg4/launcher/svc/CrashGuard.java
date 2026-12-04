package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

/**
 * Salvavita dell'avvio sicuro (riscritto da capo il 21/11/2026).
 * <p>Se il launcher va in crash (o si blocca, vedi {@link HangGuard}) {@value #LIMIT} volte in {@value #WINDOW_MIN}
 * minuti, l'avvio sicuro si sospende e la home MG torna attiva ({@link HomeLock#release}): lo schermo dell'auto non
 * resta mai senza home. Resta sospeso finché l'utente non apre di nuovo il launcher a mano (o non riaccende
 * l'opzione), che chiama {@link #reset}.
 * <p>I dati stanno nella memoria «device protected», leggibile anche prima dello sblocco dell'utente. Le scritture
 * sono sincrone (commit): dopo un crash il processo muore subito. Nessun metodo lancia eccezioni.
 */
public final class CrashGuard {
    private static final int LIMIT = 3;
    private static final int WINDOW_MIN = 3;
    private static final long WINDOW_MS = WINDOW_MIN * 60_000L;
    private static final String PREFS = "mg4salvavita", K_TRIPPED = "scattato", K_TRIPPED_AT = "scattatoAlle", K_TIMES = "crash";

    private static volatile boolean installed;

    private CrashGuard() {}

    private static SharedPreferences store(Context c) {
        Context app = c.getApplicationContext();
        try {
            app = app.createDeviceProtectedStorageContext();
        } catch (Throwable ignored) {
            // memoria normale
        }
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** avvio sicuro sospeso dopo troppi problemi? */
    public static boolean tripped(Context c) {
        boolean on = false;
        try {
            on = store(c).getBoolean(K_TRIPPED, false);
        } catch (Throwable e) {
            // memoria non leggibile (prima dello sblocco): avvio sicuro non sospeso
        }
        return on;
    }

    /** l'utente ha aperto il launcher a mano: si può riprovare l'avvio sicuro */
    public static void reset(Context c) {
        try {
            SharedPreferences s = store(c);
            boolean dirty = s.getBoolean(K_TRIPPED, false) || !s.getString(K_TIMES, "").isEmpty();
            if (dirty) s.edit().putBoolean(K_TRIPPED, false).putString(K_TIMES, "").apply();
        } catch (Throwable ignored) {
            // niente da fare
        }
    }

    /**
     * Un problema in più (crash o schermata ferma). Gli istanti sono in tempo dall'accensione: quelli di prima di un
     * riavvio (più grandi di adesso) non contano.
     */
    public static synchronized void record(Context c, String why) {
        try {
            Context app = c.getApplicationContext();
            SharedPreferences s = store(app);
            long now = SystemClock.elapsedRealtime();
            StringBuilder times = new StringBuilder();
            int count = 1;   // questo
            for (String part : s.getString(K_TIMES, "").split(",")) {
                long at = parse(part);
                if (at < 0 || at > now || now - at >= WINDOW_MS) continue;
                times.append(at).append(',');
                count++;
            }
            times.append(now);
            SharedPreferences.Editor e = s.edit().putString(K_TIMES, times.toString());
            boolean trip = count >= LIMIT;
            if (trip) e.putBoolean(K_TRIPPED, true).putLong(K_TRIPPED_AT, System.currentTimeMillis());
            e.commit();
            if (trip) HomeLock.release(app, "salvavita: " + count + " problemi in " + WINDOW_MIN + " minuti (ultimo: " + why + ")");
        } catch (Throwable ignored) {
            // il salvavita non deve mai causare un altro crash
        }
    }

    private static long parse(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** sospende subito l'avvio sicuro (home MG riattivata) finché l'utente non riapre il launcher a mano */
    public static void trip(Context c, String why) {
        Context app = c.getApplicationContext();
        try {
            SharedPreferences.Editor e = store(app).edit();
            e.putBoolean(K_TRIPPED, true);
            e.putLong(K_TRIPPED_AT, System.currentTimeMillis());
            e.commit();
            HomeLock.release(app, "salvavita: " + why);
        } catch (Throwable ignored) {
            // il salvavita non deve mai causare un altro crash
        }
    }

    /** Conta il crash e lo passa al gestore che c'era prima (il crash originale resta com'è). */
    private static final class Counter implements Thread.UncaughtExceptionHandler {
        private final Context app;
        private final Thread.UncaughtExceptionHandler previous;

        Counter(Context app, Thread.UncaughtExceptionHandler previous) {
            this.app = app;
            this.previous = previous;
        }

        @Override
        public void uncaughtException(Thread thread, Throwable error) {
            record(app, "crash");
            if (previous != null) previous.uncaughtException(thread, error);
        }
    }

    /** all'avvio del processo (attività, servizio di accessibilità, receiver): una volta sola per processo */
    public static synchronized void install(Context c) {
        if (installed) return;
        installed = true;
        Thread.setDefaultUncaughtExceptionHandler(new Counter(c.getApplicationContext(), Thread.getDefaultUncaughtExceptionHandler()));
    }
}
