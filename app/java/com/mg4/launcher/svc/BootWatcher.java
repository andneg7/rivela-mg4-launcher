package com.mg4.launcher.svc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Accensione dell'auto: LOCKED_BOOT_COMPLETED e BOOT_COMPLETED (riscritto di nuovo il 29/11/2026, stesso
 * comportamento).
 * <ol>
 *   <li>subito, anche a utente bloccato: tempi nel log, salvavita, servizio di accessibilità;</li>
 *   <li>a utente sbloccato: officina scaduta, stato della home, controllo «launcher che non compare»;</li>
 *   <li>solo se il servizio di accessibilità ({@link BootAccessibility}) non è collegato: riserva che guarda l'app
 *   davanti ogni {@value #POLL_MS} ms per al massimo {@value #LIMIT_MS} ms (un receiver in sottofondo ha 60 s).</li>
 * </ol>
 */
public final class BootWatcher extends BroadcastReceiver {
    public static final String MG_HOME = "com.saicmotor.hmi.launcher";
    private static final long POLL_MS = 400, LIMIT_MS = 55_000;

    /** riserva già in corso (arrivano tutti e due gli avvisi di accensione) */
    private static volatile boolean fallbackRunning;

    /** l'utente ha aperto apposta la home MG */
    public static void userOpenedOriginal(Context c) {
        StartGuard.userOpenedOriginal(c);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = String.valueOf(intent.getAction());
        boolean locked = action.equals(Intent.ACTION_LOCKED_BOOT_COMPLETED);
        if (!locked && !action.equals(Intent.ACTION_BOOT_COMPLETED)) return;
        Context app = context.getApplicationContext();
        if (Firmware.wrong(app)) return;   // versione per SWI68 su un altro firmware: non si tocca niente
        firstSteps(app, locked);
        if (!afterUnlock(app)) return;
        if (StartGuard.a11yConnected || fallbackRunning) return;   // ci pensa il servizio di accessibilità
        fallbackRunning = true;
        StartGuard.openWindow(app, "accensione (riserva)");
        startFallback(app, goAsync());
    }

    /** passo 1: si può fare anche prima che l'utente sia sbloccato */
    private static void firstSteps(Context app, boolean locked) {
        String clock = new SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(new Date());
        long sinceOn = SystemClock.elapsedRealtime() / 1000;
        Diag.put("avvio.boot", "ricevuto alle " + clock + " (" + (locked ? "locked" : "normale") + ") · "
                + sinceOn + " s dall'accensione");
        StartGuard.markBoot();
        CrashGuard.install(app);
        BootAccessibility.ensureEnabled(app);
    }

    /** passo 2: false se c'è da fermarsi (utente non ancora sbloccato o Rivela non fa da home) */
    private static boolean afterUnlock(Context app) {
        // prima dello sblocco le preferenze non si leggono: si riprende con BOOT_COMPLETED
        if (!StartGuard.unlocked(app)) {
            Diag.put("avvio.homeRipresa", "in attesa dello sblocco");
            return false;
        }
        HomeMode.checkExpiry(app);
        HomeMode.diag(app);
        if (!HomeMode.active(app)) {
            Diag.put("avvio.homeRipresa", "no (" + HomeMode.reason(app) + ")");
            return false;
        }
        HangGuard.bootCheck(app);   // launcher che non compare: dopo 90 s si riapre, poi si torna alla home MG
        return true;
    }

    /** passo 3, riserva senza accessibilità: l'app davanti a intervalli finché la finestra dell'accensione è aperta */
    private static void startFallback(Context app, PendingResult pending) {
        HandlerThread thread = new HandlerThread("mg4-boot");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        long end = SystemClock.elapsedRealtime() + LIMIT_MS;
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (!StartGuard.a11yConnected) StartGuard.onForeground(app, StartGuard.topPackage(app));
                // il servizio di accessibilità può collegarsi proprio adesso: si rilegge
                boolean keepGoing = !StartGuard.a11yConnected && StartGuard.windowOpen() && SystemClock.elapsedRealtime() < end;
                if (keepGoing) {
                    handler.postDelayed(this, POLL_MS);
                    return;
                }
                fallbackRunning = false;
                thread.quitSafely();
                try {
                    pending.finish();
                } catch (Throwable e) {
                    // il sistema lo ha già chiuso: niente da fare
                    Diag.putQuiet("avvio.riserva", "chiusa dal sistema");
                }
            }
        });
    }
}
