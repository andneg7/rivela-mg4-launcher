package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/**
 * Chat D, 21/11/2026: il tasto cornetta del volante apre il nostro Telefono invece dell'app Telefono MG.
 *
 * <p>Il tasto non arriva ad Android (nei log non compare mai tra i tasti, `tasti.ultimo`): è l'auto ad aprire
 * direttamente {@code com.saicmotor.hmi.btcall}. Come per il tasto 360, ci si accorge che quell'app è venuta davanti
 * (servizio di accessibilità) e al suo posto si apre il launcher con la pagina Telefono.
 *
 * <p>Non si interviene: durante una chiamata (in arrivo, in corso, in attesa: lì l'app MG serve), se l'app MG l'ha
 * aperta il launcher stesso negli ultimi 5 s (pressione lunga sull'icona Telefono, elenco App) o se l'abbiamo appena
 * rimandata indietro (niente rimbalzi). Log: {@code telefono.tastoVolante}.
 *
 * <p>Chat T, 03/12/2026: chiamata partita dal telefono (es. WhatsApp, stato 2 «in composizione») con il launcher
 * davanti: il firmware apre lo stesso l'app Telefono MG a tutto schermo (log 02/12 23:56:52, primo piano
 * {@code com.saicmotor.hmi.btcall} 1 s dopo il nostro {@code callViewHide(false)}). Se la chiamata è partita col
 * launcher davanti ({@link PhoneCalls#ownsCallScreen()}), si rimette il nostro Telefono, al massimo 2 volte per
 * chiamata (se il firmware insiste si lascia la sua). Log: {@code telefono.schermataMg}.
 */
public final class PhoneKey {
    public static final String STOCK_PHONE = "com.saicmotor.hmi.btcall";
    /** Extra per MainActivity: quale pagina aprire. */
    public static final String EXTRA_OPEN = "com.mg4.launcher.apri", OPEN_PHONE = "telefono";

    private static volatile long ourLaunchAt, redirectedAt;
    /** chiamata (PhoneCalls.callStartedAt) per cui si è già rimesso il nostro Telefono, e quante volte */
    private static long callRedirectFor;
    private static int callRedirects;
    private static final int MAX_CALL_REDIRECTS = 2;
    private static String lastPkg = "";

    private PhoneKey() { }

    /** Il launcher sta aprendo {@code pkg} di sua volontà (AppCatalog): se è il Telefono MG va lasciato aperto. */
    public static void ourLaunch(String pkg) {
        if (STOCK_PHONE.equals(pkg)) ourLaunchAt = SystemClock.elapsedRealtime();
    }

    /** App venuta in primo piano (servizio di accessibilità, evento di finestra). */
    public static void onForeground(Context c, String pkg) {
        String prev = lastPkg;
        lastPkg = pkg == null ? "" : pkg;
        if (!STOCK_PHONE.equals(pkg) || STOCK_PHONE.equals(prev)) return;   // solo quando l'app MG arriva davanti
        // con una chiamata in arrivo l'app MG può venire davanti un attimo prima che il launcher sappia dello squillo:
        // si aspetta 0,7 s e si ricontrolla (chiamate e app ancora davanti)
        final Context app = c.getApplicationContext();
        MAIN.postDelayed(() -> decide(app), 700);
    }

    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());

    private static void decide(Context c) {
        if (!STOCK_PHONE.equals(lastPkg)) return;   // l'app MG non è più davanti: niente da fare
        long now = SystemClock.elapsedRealtime();
        String why = null;
        if (now - ourLaunchAt < 6000) why = "aperta dal launcher";
        else if (!PhoneCalls.current().isEmpty()) {
            if (!PhoneCalls.ownsCallScreen()) why = "chiamata in corso";
            else {
                long call = PhoneCalls.callStartedAt;
                if (call != callRedirectFor) { callRedirectFor = call; callRedirects = 0; }
                if (callRedirects >= MAX_CALL_REDIRECTS) why = "chiamata in corso, già rimandata " + callRedirects + " volte";
                else {
                    callRedirects++;
                    redirectedAt = now;
                    openOurPhone(c, "telefono.schermataMg", "in chiamata l'auto ha aperto l'app Telefono MG: rimesso il nostro Telefono (" + callRedirects + ")");
                    PhoneCalls.reclaimCallScreen();
                    return;
                }
            }
        }
        else if (now - redirectedAt < 3000) why = "appena rimandata";
        if (why != null) {
            Diag.put("telefono.tastoVolante", "app Telefono MG davanti: la lascio (" + why + ")");
            return;
        }
        redirectedAt = now;
        openOurPhone(c, "telefono.tastoVolante", "app Telefono MG davanti (tasto cornetta?): aperto il nostro Telefono");
    }

    /** Porta davanti il launcher con la pagina Telefono. */
    private static void openOurPhone(Context c, String key, String what) {
        try {
            Intent i = new Intent(c, com.mg4.launcher.MainActivity.class)
                    .putExtra(EXTRA_OPEN, OPEN_PHONE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            c.startActivity(i);
            Diag.put(key, what);
        } catch (Throwable e) {
            Diag.error(key, e.toString());
        }
    }
}
