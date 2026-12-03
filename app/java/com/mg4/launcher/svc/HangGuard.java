package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Salvavita per i blocchi senza crash (il {@link CrashGuard} vede solo i crash):
 * <ul>
 * <li><b>schermata ferma</b>: un thread a parte chiede al thread principale di rispondere ogni 2 s; se non risponde
 * per 15 s lo scrive nel log (con il punto in cui è fermo), lo conta come un crash e chiude il processo, così Android
 * riapre la home. Al terzo problema in 3 minuti la home MG torna attiva (come per i crash);</li>
 * <li><b>launcher che non compare all'accensione</b>: 90 s dopo l'accensione, se la nostra schermata non si è mai
 * aperta e davanti non c'è un'altra app (CarPlay, retrocamera, chiamata…), si prova ad aprirla; se dopo altri 30 s
 * ancora niente, si riattiva la home MG e la si apre: lo schermo non resta mai fermo sul logo.</li>
 * <li><b>home che non si disegna dopo un aggiornamento</b> (28/11/2026): avvisato da {@link UpdateWatcher}, aspetta il
 * «segno di vita» (il primo disegno della finestra del launcher) per 60 s; se non arriva riapre il launcher, e se dopo
 * altri 30 s ancora niente riattiva la home MG. Log {@code salvavita.aggiornamento}.</li>
 * </ul>
 */
public final class HangGuard {
    private static final long PING_MS = 2000, FROZEN_MS = 15_000;
    private static final long BOOT_CHECK_MS = 90_000, BOOT_RETRY_MS = 30_000;
    private static final long UPDATE_CHECK_MS = 60_000, UPDATE_RETRY_MS = 30_000;
    /** controlli al massimo dopo un aggiornamento (app davanti o schermo spento: si riguarda), circa 10 minuti */
    private static final int UPDATE_MAX_CHECKS = 20;
    private static final String MAIN_CLS = "com.mg4.launcher.MainActivity";

    private static volatile long pong = SystemClock.uptimeMillis();
    private static volatile boolean watching, bootChecking, updateChecking;
    /** segno di vita: la finestra del launcher si è disegnata almeno una volta in questo processo */
    private static volatile boolean drawn;
    /** la nostra schermata si è aperta almeno una volta in questo processo */
    private static volatile boolean shown;
    private static Handler work;

    private HangGuard() { }

    private static synchronized Handler work() {
        if (work == null) {
            HandlerThread t = new HandlerThread("mg4-salvavita");
            t.start();
            work = new Handler(t.getLooper());
        }
        return work;
    }

    private static android.content.SharedPreferences mem(Context c) {
        Context d = c;
        try { d = c.createDeviceProtectedStorageContext(); } catch (Throwable ignored) { }
        return d.getSharedPreferences("mg4salvavita", Context.MODE_PRIVATE);
    }

    /** La schermata del launcher è comparsa (onResume). */
    public static void markShown() {
        shown = true;
    }

    // ---- schermata ferma ----------------------------------------------------------------------

    /** Controllo del thread principale (da chiamare all'avvio dell'attività). */
    public static synchronized void watchMain(Context c) {
        // segno di vita su ogni attività aperta finché non c'è il primo disegno (anche se ricreata prima di disegnare)
        if (!drawn && c instanceof android.app.Activity) watchFirstDraw((android.app.Activity) c);
        if (watching) return;
        watching = true;
        final Context app = c.getApplicationContext();
        try {
            String last = mem(app).getString("ultimoBlocco", "");
            if (!last.isEmpty()) {
                Diag.put("salvavita.bloccoPrecedente", last);
                mem(app).edit().remove("ultimoBlocco").apply();
            }
        } catch (Throwable ignored) {
        }
        final Handler main = new Handler(Looper.getMainLooper());
        final Runnable answer = () -> pong = SystemClock.uptimeMillis();
        pong = SystemClock.uptimeMillis();
        work().post(new Runnable() {
            @Override public void run() {
                long late = SystemClock.uptimeMillis() - pong;   // uptime: si ferma quando l'unità dorme
                if (late >= FROZEN_MS) {
                    String where = "schermata ferma da " + late / 1000 + " s · " + stack(Looper.getMainLooper().getThread());
                    android.util.Log.w("MG4L", "salvavita.blocco = " + where);   // senza blocchi: logcat resta
                    try {   // riletto e scritto nel log al prossimo avvio
                        mem(app).edit().putString("ultimoBlocco", new java.text.SimpleDateFormat("dd/MM HH:mm:ss",
                                java.util.Locale.ITALY).format(new java.util.Date()) + " · " + where).commit();
                    } catch (Throwable ignored) {
                    }
                    Diag.put("salvavita.blocco", where);
                    CrashGuard.record(app, "schermata ferma");
                    try { Thread.sleep(300); } catch (InterruptedException ignored) { }   // il log fa in tempo a partire
                    android.os.Process.killProcess(android.os.Process.myPid());
                    return;
                }
                main.post(answer);
                work().postDelayed(this, PING_MS);
            }
        });
    }

    /** Segno di vita: al primo disegno della finestra; poi l'ascolto si toglie da solo (una volta per processo). */
    private static void watchFirstDraw(android.app.Activity a) {
        try {
            final android.view.View decor = a.getWindow().getDecorView();
            final android.view.ViewTreeObserver.OnDrawListener[] self = new android.view.ViewTreeObserver.OnDrawListener[1];
            final boolean[] removing = {false};
            self[0] = () -> {
                drawn = true;
                if (removing[0]) return;
                removing[0] = true;
                // dentro onDraw non si può togliere: si toglie subito dopo
                decor.post(() -> {
                    android.view.ViewTreeObserver o = decor.getViewTreeObserver();
                    if (o.isAlive()) o.removeOnDrawListener(self[0]);
                });
            };
            decor.getViewTreeObserver().addOnDrawListener(self[0]);
        } catch (Throwable e) {
            drawn = true;   // senza segno di vita il controllo dopo l'aggiornamento non deve scattare a vuoto
            Diag.put("salvavita.segnoDiVita", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** Le prime righe della pila del thread principale: dove è fermo. */
    private static String stack(Thread t) {
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (StackTraceElement e : t.getStackTrace()) {
            if (n++ >= 8) break;
            if (b.length() > 0) b.append(" ← ");
            b.append(e.getClassName().replace("com.mg4.launcher.", "")).append('.').append(e.getMethodName())
                    .append(':').append(e.getLineNumber());
        }
        return b.length() == 0 ? "pila non disponibile" : b.toString();
    }

    // ---- launcher che non compare all'accensione --------------------------------------------

    /** Dall'accensione (BootWatcher, utente sbloccato, launcher attivo come home). */
    public static synchronized void bootCheck(Context c) {
        if (bootChecking) return;
        bootChecking = true;
        final Context app = c.getApplicationContext();
        work().postDelayed(() -> checkBoot(app, false), BOOT_CHECK_MS);
    }

    private static void checkBoot(Context app, boolean retry) {
        if (shown) { Diag.put("salvavita.avvio", "ok: launcher comparso"); return; }
        if (!HomeMode.active(app)) return;
        // schermo spento (es. unità accesa per la ricarica): la schermata non può comparire, si riguarda più tardi
        try {
            android.os.PowerManager pm = (android.os.PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) {
                work().postDelayed(() -> checkBoot(app, retry), BOOT_RETRY_MS);
                return;
            }
        } catch (Throwable ignored) {
        }
        String top = StartGuard.topPackage(app);
        if (BootWatcher.MG_HOME.equals(top)) {   // c'è la home MG (magari aperta apposta): lo schermo non è fermo
            Diag.put("salvavita.avvio", "launcher non comparso, ma davanti c'è la home MG: niente da fare");
            return;
        }
        boolean otherApp = top != null && !top.equals(app.getPackageName())
                && !top.equals("android") && !top.equals("com.android.systemui");
        if (otherApp) {   // davanti c'è un'altra app (CarPlay, retrocamera…): si riguarda più tardi
            Diag.put("salvavita.avvio", "launcher non ancora comparso, davanti " + top + ": controllo tra 30 s");
            work().postDelayed(() -> checkBoot(app, retry), BOOT_RETRY_MS);
            return;
        }
        if (!retry) {
            Diag.put("salvavita.avvio", "launcher non comparso in " + BOOT_CHECK_MS / 1000 + " s (davanti " + top
                    + "): lo riapro");
            open(app, new ComponentName(app.getPackageName(), MAIN_CLS));
            work().postDelayed(() -> checkBoot(app, true), BOOT_RETRY_MS);
            return;
        }
        // ancora niente: home MG riattivata e aperta (l'avvio sicuro resta sospeso finché si riapre il launcher a mano)
        Diag.put("salvavita.avvio", "launcher ancora assente (davanti " + top + "): home MG riattivata");
        CrashGuard.trip(app, "launcher non comparso all'accensione");
        open(app, HomeDefault.MG);
    }

    private static void open(Context app, ComponentName cn) {
        try {
            app.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(cn)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (Throwable e) {
            Diag.put("salvavita.apertura", cn.flattenToShortString() + ": " + e.getClass().getSimpleName());
        }
    }

    // ---- home che non si disegna dopo un aggiornamento ---------------------------------------

    /** Dopo l'installazione di una versione nuova ({@link UpdateWatcher}, launcher attivo come home). */
    public static synchronized void updateCheck(Context c) {
        if (updateChecking) return;
        updateChecking = true;
        final Context app = c.getApplicationContext();
        Diag.put("salvavita.aggiornamento", "controllo del segno di vita tra " + UPDATE_CHECK_MS / 1000 + " s");
        work().postDelayed(() -> checkUpdate(app, false, 1), UPDATE_CHECK_MS);
    }

    private static void checkUpdate(Context app, boolean retry, int n) {
        if (drawn) { Diag.put("salvavita.aggiornamento", "ok: home disegnata"); return; }
        if (!HomeMode.active(app)) { Diag.put("salvavita.aggiornamento", "no (" + HomeMode.reason(app) + ")"); return; }
        String top = StartGuard.topPackage(app);
        boolean screenOff = false;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) app.getSystemService(Context.POWER_SERVICE);
            screenOff = pm != null && !pm.isInteractive();
        } catch (Throwable e) {
            Diag.put("salvavita.aggiornamento", "schermo: " + e.getClass().getSimpleName());
        }
        boolean otherApp = top != null && !top.equals(app.getPackageName()) && !BootWatcher.MG_HOME.equals(top)
                && !top.equals("android") && !top.equals("com.android.systemui");
        if (screenOff || otherApp) {   // schermo spento, o davanti CarPlay, retrocamera, chiamata…: si riguarda più tardi
            if (n >= UPDATE_MAX_CHECKS) {
                Diag.put("salvavita.aggiornamento", "lasciato: " + (screenOff ? "schermo spento" : "davanti " + top));
                return;
            }
            work().postDelayed(() -> checkUpdate(app, retry, n + 1), UPDATE_RETRY_MS);
            return;
        }
        if (BootWatcher.MG_HOME.equals(top)) {   // la home MG è già davanti: lo schermo non è fermo
            Diag.put("salvavita.aggiornamento", "home non disegnata, ma davanti c'è la home MG: niente da fare");
            return;
        }
        if (!retry) {
            Diag.put("salvavita.aggiornamento", "home non disegnata in " + UPDATE_CHECK_MS / 1000 + " s (davanti " + top
                    + "): riapro il launcher");
            open(app, new ComponentName(app.getPackageName(), MAIN_CLS));
            work().postDelayed(() -> checkUpdate(app, true, n + 1), UPDATE_RETRY_MS);
            return;
        }
        // ancora niente: home MG riattivata e aperta (il launcher torna attivo quando lo si riapre a mano)
        Diag.put("salvavita.aggiornamento", "home ancora non disegnata (davanti " + top + "): home MG riattivata");
        CrashGuard.trip(app, "home non disegnata dopo l'aggiornamento");
        open(app, HomeDefault.MG);
    }
}
