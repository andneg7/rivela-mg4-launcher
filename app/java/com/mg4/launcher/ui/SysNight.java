package com.mg4.launcher.ui;

import android.app.UiModeManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.SystemClock;

/**
 * 01/12/2026 (chat N, l'utente 22:43): notte di sistema dopo il clima da remoto.
 * Se la radio si accende per il clima da remoto a fari spenti, l'auto mette il sistema su «giorno» e non lo aggiorna
 * quando si sale e i fari si accendono (log 01/12: giorno dalle 20:12 alle 21:03 con la manopola luci su AUTO).
 * Il tema del launcher passa già a notte con l'ora del tramonto, ma schermo e app MG restano chiari.
 * Qui, quando il launcher va su notte per l'ora (tema Automatico, auto su «giorno», sole tramontato), si mette subito
 * il sistema su notte con {@link UiModeManager#setNightMode}; al mattino (sole sorto) si rimette il modo di prima.
 * Al massimo {@link #MAX_TRIES} tentativi per processo: se l'auto rimette subito «giorno» non si fa a braccio di ferro.
 * Nel log: {@code tema.sistema} (ogni tentativo e cosa ha risposto il sistema).
 */
final class SysNight {
    /** dopo la forzatura, se l'auto dice ancora giorno dopo questo tempo, si è ripresa il comando */
    private static final long TAKEN_BACK_MS = 6 * 60_000L;
    private static final int MAX_TRIES = 3;

    private static int tries;
    /** modo di sistema prima della forzatura (-1: non forzato da noi) */
    private static int forcedFrom = -1;
    private static long forcedAt;

    private SysNight() { }

    /** Chiamato a ogni calcolo del tema automatico (build, ritorno nel launcher, ogni minuto). */
    static synchronized void check(Context c, boolean carSaysNight, boolean darkByClock) {
        long now = SystemClock.elapsedRealtime();
        if (forcedFrom >= 0) {
            // forzato da noi: al mattino si restituisce il modo di prima
            if (!darkByClock) {
                restore(c);
            } else if (!carSaysNight && now - forcedAt > TAKEN_BACK_MS) {
                // il segnale (che ha 1 minuto di attesa verso notte) è ancora giorno: l'auto si è ripresa il comando
                com.mg4.launcher.svc.Diag.put("tema.sistema", "l'auto ha rimesso giorno dopo la forzatura");
                forcedFrom = -1;
            }
            return;
        }
        if (carSaysNight || !darkByClock) return;
        // l'utente 01/12 22:51: se lo sfondo è su notte l'auto deve seguirlo, subito e senza attese
        if (tries >= MAX_TRIES) return;
        tries++;
        force(c);
    }

    private static void force(Context c) {
        try {
            UiModeManager um = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
            int before = um.getNightMode();
            boolean perm = c.checkSelfPermission("android.permission.MODIFY_DAY_NIGHT_MODE")
                    == PackageManager.PERMISSION_GRANTED;
            // se il modo è bloccato e manca il permesso il sistema non cambia nulla e non dà errore: si rilegge dopo
            um.setNightMode(UiModeManager.MODE_NIGHT_YES);
            int after = um.getNightMode();
            boolean applied = after == UiModeManager.MODE_NIGHT_YES;
            if (applied) {
                forcedFrom = before;
                forcedAt = SystemClock.elapsedRealtime();
            }
            com.mg4.launcher.svc.Diag.put("tema.sistema", "tentativo " + tries + ": auto su giorno dopo il tramonto · modo "
                    + name(before) + " → " + name(after) + " · permesso " + (perm ? "sì" : "no")
                    + " · configurazione " + uiNight(c) + (applied ? " · notte forzata" : " · non accettato"));
        } catch (Throwable e) {
            com.mg4.launcher.svc.Diag.error("tema.sistema", "tentativo " + tries + ": " + e);
        }
    }

    private static void restore(Context c) {
        int back = forcedFrom;
        forcedFrom = -1;
        try {
            UiModeManager um = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
            um.setNightMode(back);
            com.mg4.launcher.svc.Diag.put("tema.sistema", "sole sorto: modo rimesso a " + name(back)
                    + " (ora " + name(um.getNightMode()) + ")");
        } catch (Throwable e) {
            com.mg4.launcher.svc.Diag.error("tema.sistema", "ripristino: " + e);
        }
    }

    private static String name(int mode) {
        switch (mode) {
            case UiModeManager.MODE_NIGHT_YES: return "notte";
            case UiModeManager.MODE_NIGHT_NO: return "giorno";
            case UiModeManager.MODE_NIGHT_AUTO: return "auto";
            default: return String.valueOf(mode);
        }
    }

    private static String uiNight(Context c) {
        int ui = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return ui == Configuration.UI_MODE_NIGHT_YES ? "notte" : "giorno";
    }
}
