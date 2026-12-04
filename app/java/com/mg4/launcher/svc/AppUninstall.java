package com.mg4.launcher.svc;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;


/**
 * Disinstallazione rapida delle app installate da fuori (non di sistema), dalla pagina App con una pressione lunga.
 * Con la firma platform il launcher ha DELETE_PACKAGES: PackageInstaller.uninstall senza la schermata di Android;
 * se il sistema chiede comunque conferma si apre la sua, se non riesce si ripiega su ACTION_DELETE.
 * 1.0.1.138: sulla SWI68 PackageInstaller.uninstall chiede sempre conferma (esito -1, log del 12/11) e la finestra
 * di Android fa ricomparire la barra di sistema MG. Prima si prova la via diretta del PackageManager
 * (deletePackage, la stessa che usano le Impostazioni), che non apre finestre; se il sistema la rifiuta si torna al giro di prima.
 * 20/11/2026: tolta la via diretta (non diceva mai quando serviva la conferma); ora il launcher diventa installatore
 * dove Android lo permette e PackageInstaller dà sempre l'esito.
 */
public final class AppUninstall {
    private static final String ACTION = "com.mg4.launcher.APP_UNINSTALL_RESULT";

    public interface Done {
        /** sul thread principale: ok = rimossa; why = motivo se non è riuscita */
        void done(boolean ok, String why);
    }

    private AppUninstall() { }

    /** true se l'app è stata installata da fuori (né di sistema né aggiornamento di un'app di sistema) e non è il launcher. */
    public static boolean removable(Context c, String pkg) {
        if (pkg == null || pkg.equals(c.getPackageName())) return false;
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            return (ai.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0;
        } catch (Throwable e) {
            return false;
        }
    }

    public static void run(Context c, String pkg, Done cb) {
        final Context app = c.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        if (!removable(app, pkg)) {
            main.post(() -> cb.done(false, "app di sistema"));
            return;
        }
        permDiag(app);
        // 20/11/2026 23:59: una sola via. Android 9 disinstalla senza chiedere se il chiamante è l'«installatore»
        // dell'app (o l'app non ne ha più uno): prima si prova a diventarlo, poi PackageInstaller dà l'esito vero
        // (fatto, oppure «serve conferma» → schermata di Android). Prima la via diretta del PackageManager non avvisava
        // mai quando serviva la conferma: si aspettavano 20 s per niente.
        becomeInstaller(app, app.getPackageManager(), pkg);
        withConfirmation(app, pkg, main, cb);
    }

    /** PackageInstaller.uninstall: senza finestre se il launcher è l'installatore, altrimenti con la conferma di Android. */
    private static void withConfirmation(Context app, String pkg, Handler main, Done cb) {
        final String action = ACTION + "." + pkg;
        try {
            app.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context ctx, Intent i) {
                    int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                    String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                    Diag.put("app.disinstalla", pkg + ": esito " + st + (msg == null ? "" : " " + msg));
                    if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                        Object x = i.getParcelableExtra(Intent.EXTRA_INTENT);
                        if (x instanceof Intent) {
                            try {
                                ctx.startActivity(((Intent) x).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                                Diag.put("app.disinstalla.via", "conferma di Android aperta");
                                return;   // l'esito arriva dopo la conferma
                            } catch (Exception e) {
                                Diag.put("app.disinstalla.via", "conferma di Android non aperta: " + e);
                            }
                        }
                        try { ctx.unregisterReceiver(this); } catch (Exception ignored) { }
                        main.post(() -> askAndroid(app, pkg, cb));
                        return;
                    }
                    try { ctx.unregisterReceiver(this); } catch (Exception ignored) { }
                    boolean ok = st == PackageInstaller.STATUS_SUCCESS || !installed(app.getPackageManager(), pkg);
                    main.post(() -> cb.done(ok, ok ? null : reason(st, msg)));
                }
            }, new IntentFilter(action), Updater.PERM_RESULT, null);
            PendingIntent pi = PendingIntent.getBroadcast(app, pkg.hashCode(),
                    new Intent(action).setPackage(app.getPackageName()), PendingIntent.FLAG_UPDATE_CURRENT);
            app.getPackageManager().getPackageInstaller().uninstall(pkg, pi.getIntentSender());
            Diag.put("app.disinstalla", pkg + ": inviata");
        } catch (Throwable e) {
            Diag.error("app.disinstalla", pkg + ": " + e);
            askAndroid(app, pkg, cb);
        }
    }

    /** ultima strada: la schermata di disinstallazione di Android (ACTION_DELETE) */
    private static void askAndroid(Context app, String pkg, Done cb) {
        try {
            app.startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Diag.put("app.disinstalla.via", "schermata di Android (ACTION_DELETE)");
        } catch (Throwable e) {
            Diag.put("app.disinstalla.via", "nessuna schermata di Android: " + e);
            cb.done(false, e.getClass().getSimpleName());
        }
    }

    /** motivo in parole semplici per l'avviso */
    private static String reason(int st, String msg) {
        boolean it = com.mg4.launcher.L.it();
        switch (st) {
            case PackageInstaller.STATUS_FAILURE_ABORTED: return it ? "annullata" : "cancelled";
            case PackageInstaller.STATUS_FAILURE_BLOCKED: return it ? "bloccata dal sistema dell'auto" : "blocked by the car system";
            case PackageInstaller.STATUS_FAILURE_CONFLICT: return it ? "un'altra app la usa" : "in use by another app";
            default: return msg == null ? (it ? "codice " : "code ") + st : msg;
        }
    }

    private static boolean permLogged;

    /** una volta per avvio: i permessi che decidono se Android chiede conferma (per capire la SWI68 dal log). */
    private static void permDiag(Context c) {
        if (permLogged) return;
        permLogged = true;
        try {
            PackageManager pm = c.getPackageManager();
            Diag.put("app.disinstalla.permesso", "DELETE_PACKAGES " + granted(c, "android.permission.DELETE_PACKAGES")
                    + " · INSTALL_PACKAGES " + granted(c, "android.permission.INSTALL_PACKAGES")
                    + " · firma platform " + (pm.checkSignatures("android", c.getPackageName())
                    == PackageManager.SIGNATURE_MATCH ? "sì" : "no")
                    + " · divieto di disinstallare " + ((android.os.UserManager) c.getSystemService(Context.USER_SERVICE))
                    .hasUserRestriction(android.os.UserManager.DISALLOW_UNINSTALL_APPS));
        } catch (Throwable e) {
            Diag.put("app.disinstalla.permesso", "non letto: " + e.getClass().getSimpleName());
        }
    }

    private static String granted(Context c, String perm) {
        return c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED ? "concesso" : "negato";
    }

    /**
     * Il launcher diventa l'«installatore» dell'app, così Android gli lascia fare la disinstallazione diretta. Android
     * lo permette solo se l'installatore attuale non c'è (app installata da USB o con adb) o ha la nostra stessa firma
     * (es. MG4 360, che si aggiorna da sola). Per le altre (Aurora, Play) resta com'è e si chiederà conferma.
     */
    private static void becomeInstaller(Context app, PackageManager pm, String pkg) {
        String before;
        try {
            before = pm.getInstallerPackageName(pkg);
        } catch (Throwable e) {
            return;
        }
        if (app.getPackageName().equals(before)) return;
        try {
            pm.setInstallerPackageName(pkg, app.getPackageName());
            Diag.put("app.disinstalla.installatore", pkg + ": era " + before + ", ora il launcher");
        } catch (Throwable e) {
            Diag.put("app.disinstalla.installatore", pkg + ": resta " + before + " (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static boolean installed(PackageManager pm, String pkg) {
        try {
            pm.getApplicationInfo(pkg, 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }
}
