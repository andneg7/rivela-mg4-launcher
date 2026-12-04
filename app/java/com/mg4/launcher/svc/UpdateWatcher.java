package com.mg4.launcher.svc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Versione nuova del launcher installata (MY_PACKAGE_REPLACED, 28/11/2026): Android lo manda al processo nuovo
 * subito dopo l'aggiornamento OTA. Parte il controllo del segno di vita di {@link HangGuard#updateCheck}: se la home
 * non si disegna, si riapre il launcher e poi si torna alla home MG, così lo schermo non resta fermo.
 * Non tocca il servizio di accessibilità. Log {@code salvavita.aggiornamento}.
 */
public final class UpdateWatcher extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;
        Context app = context.getApplicationContext();
        if (Firmware.wrong(app)) return;   // versione per SWI68 su un altro firmware: non si tocca nulla
        CrashGuard.install(app);
        String version = "?";
        try {
            version = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
        } catch (Throwable e) {
            Diag.put("salvavita.aggiornamentoVersione", e.getClass().getSimpleName());
        }
        Diag.put("salvavita.aggiornamento", "installata la versione " + version);
        // le preferenze si leggono solo a utente sbloccato (un aggiornamento OTA arriva sempre dopo lo sblocco)
        if (!StartGuard.unlocked(app)) {
            Diag.put("salvavita.aggiornamento", "utente non sbloccato: nessun controllo");
            return;
        }
        if (!HomeMode.active(app)) {
            Diag.put("salvavita.aggiornamento", "no (" + HomeMode.reason(app) + ")");
            return;
        }
        HangGuard.updateCheck(app);
    }
}
