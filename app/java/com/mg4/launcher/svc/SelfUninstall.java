package com.mg4.launcher.svc;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.provider.Settings;

/**
 * Disinstallazione del launcher dall'auto, senza computer (riscritta da capo il 21/11/2026).
 * <ol>
 * <li>si rimette la home MG originale (riattivandone la schermata, se l'avvio sicuro l'aveva spenta);</li>
 * <li>si toglie il servizio di accessibilità del launcher dall'elenco di quelli attivi (gli altri restano);</li>
 * <li>si chiede ad Android di disinstallare il pacchetto con PackageInstaller (DELETE_PACKAGES, dalla firma
 * platform); se Android vuole conferma si apre la sua schermata, se non si può si usa ACTION_DELETE.</li>
 * </ol>
 * Se non riesce, il servizio di accessibilità torna attivo come prima. Log {@code disinstalla*}.
 */
public final class SelfUninstall {
    /** chi chiede la disinstallazione viene avvisato solo se non riesce */
    public interface Result {
        void onFailed(String why);
    }

    /** risposta di PackageInstaller, solo per noi (permesso {@link Updater#PERM_RESULT}) */
    private static final String ACTION_RESULT = "com.mg4.launcher.UNINSTALL_RESULT";

    private SelfUninstall() {}

    public static void run(Context c, Result result) {
        Context app = c.getApplicationContext();
        Diag.put("disinstalla", "richiesta");
        restoreMgHome(app);
        dropAccessibility(app);
        uninstall(app, result);
    }

    /** prima si toglie il blocco della home, poi la home MG torna quella predefinita */
    private static void restoreMgHome(Context app) {
        String why = "disinstalla";
        HomeLock.release(app, why);
        try {
            HomeDefault.setMg(app);
        } catch (Throwable e) {
            Diag.error(why + ".home", e.toString());
        }
    }

    /** il nostro servizio esce dall'elenco ENABLED_ACCESSIBILITY_SERVICES («a:b:c»), gli altri restano */
    private static void dropAccessibility(Context app) {
        try {
            String ours = new ComponentName(app, BootAccessibility.class).flattenToString();
            String list = Settings.Secure.getString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (list == null || list.isEmpty()) return;
            StringBuilder others = new StringBuilder();
            for (String service : list.split(":")) {
                if (service.isEmpty() || service.equalsIgnoreCase(ours)) continue;
                others.append(others.length() == 0 ? "" : ":").append(service);
            }
            Settings.Secure.putString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.toString());
        } catch (Throwable e) {
            Diag.error("disinstalla.accessibilita", e.toString());
        }
    }

    private static void uninstall(Context app, Result result) {
        BroadcastReceiver answerReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent i) {
                int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                String message = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Diag.put("disinstalla", "esito " + status + (message == null ? "" : " " + message));
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && confirm(ctx, i)) return;   // esito dopo
                try {
                    ctx.unregisterReceiver(this);
                } catch (Exception ignored) {
                    // già tolto
                }
                if (status == PackageInstaller.STATUS_SUCCESS || result == null) return;
                result.onFailed(message == null ? "codice " + status : message);
                BootAccessibility.ensureEnabled(ctx);   // non riuscita: si torna come prima
            }
        };
        try {
            app.registerReceiver(answerReceiver, new IntentFilter(ACTION_RESULT), Updater.PERM_RESULT, null);
            PendingIntent answer = PendingIntent.getBroadcast(app, 0,
                    new Intent(ACTION_RESULT).setPackage(app.getPackageName()), PendingIntent.FLAG_UPDATE_CURRENT);
            app.getPackageManager().getPackageInstaller().uninstall(app.getPackageName(), answer.getIntentSender());
            Diag.put("disinstalla", "inviata a PackageInstaller");
        } catch (Throwable e) {
            Diag.error("disinstalla", e.toString());
            askAndroid(app, result);
        }
    }

    /** apre la conferma che Android chiede; false se non si apre */
    private static boolean confirm(Context ctx, Intent status) {
        Object extra = status.getParcelableExtra(Intent.EXTRA_INTENT);
        if (!(extra instanceof Intent)) return false;
        try {
            ctx.startActivity(((Intent) extra).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void askAndroid(Context app, Result result) {
        try {
            app.startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable e) {
            BootAccessibility.ensureEnabled(app);
            if (result != null) result.onFailed(e.getClass().getSimpleName());
        }
    }
}
