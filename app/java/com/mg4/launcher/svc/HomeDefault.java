package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;

/**
 * Home predefinita (ACTION_MAIN + CATEGORY_HOME): la nostra o quella MG (riscritto da capo il 21/11/2026).
 * <p>Si cambia con {@code PackageManager.replacePreferredActivity} (nascosto in Android 9, per nome; permesso
 * SET_PREFERRED_APPLICATIONS dalla firma platform). Un aggiornamento del firmware o di un'app di sistema può
 * azzerarla: per questo la si riconferma a ogni avvio del launcher. Log {@code avvio.homePredefinita}.
 */
public final class HomeDefault {
    public static final ComponentName MG = new ComponentName(BootWatcher.MG_HOME, BootWatcher.MG_HOME + ".ui.MainActivity");
    /** la prima configurazione di Android: su alcune auto resta come home, ma non è la home MG */
    public static final String PROVISION = "com.android.provision";

    private HomeDefault() {}

    public static boolean isProvision(String pkg) {
        return PROVISION.equals(pkg);
    }

    public static ComponentName ours(Context c) {
        return new ComponentName(c.getPackageName(), "com.mg4.launcher.MainActivity");
    }

    /** riconferma la nostra home, solo se è attiva (interruttore acceso e niente officina) */
    public static void ensure(Context c) {
        if (HomeMode.active(c)) Diag.put("avvio.homePredefinita", set(c, ours(c)));
        else Diag.put("avvio.homePredefinita", "non riconfermata (" + HomeMode.reason(c) + ")");
    }

    /** rende predefinita la home MG */
    public static void setMg(Context c) {
        Diag.put("avvio.homePredefinita", "MG: " + set(c, MG));
    }

    /** «user_setup_complete=0, device_provisioned=1», per il log */
    private static String provisionState(Context c) {
        String setup, provisioned;
        try {
            setup = String.valueOf(Settings.Secure.getInt(c.getContentResolver(), "user_setup_complete", -1));
        } catch (Throwable e) {
            setup = "?";
        }
        try {
            provisioned = String.valueOf(Settings.Global.getInt(c.getContentResolver(), Settings.Global.DEVICE_PROVISIONED, -1));
        } catch (Throwable e) {
            provisioned = "?";
        }
        return "user_setup_complete=" + setup + ", device_provisioned=" + provisioned;
    }

    /** se la home è la prima configurazione di Android lo scrive nel log; il testo va aggiunto all'esito */
    private static String provisionNote(Context c, String pkg) {
        if (!isProvision(pkg)) return "";
        String state = provisionState(c);
        Diag.put("avvio.homePrimaConfigurazione", "la home risulta " + PROVISION + " (prima configurazione di Android, non la home MG) · " + state);
        return " (prima configurazione di Android, non la home MG · " + state + ")";
    }

    private static String currentHome(PackageManager pm, Intent home) {
        ResolveInfo ri = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        return ri != null && ri.activityInfo != null ? ri.activityInfo.packageName : "";
    }

    /** imposta la home predefinita: «ok» (era già così), «ripristinata (era …)», «non cambiata…» o «errore: …» */
    private static String set(Context c, ComponentName target) {
        try {
            PackageManager pm = c.getPackageManager();
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            String before = currentHome(pm, home);
            if (target.getPackageName().equals(before)) return "ok";
            provisionNote(c, before);
            // tutte le home candidate e la corrispondenza migliore, come vuole replacePreferredActivity
            List<ComponentName> candidates = new ArrayList<>();
            int best = 0;
            for (ResolveInfo ri : pm.queryIntentActivities(home, 0)) {
                candidates.add(new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
                best = Math.max(best, ri.match);
            }
            IntentFilter filter = new IntentFilter(Intent.ACTION_MAIN);
            filter.addCategory(Intent.CATEGORY_HOME);
            filter.addCategory(Intent.CATEGORY_DEFAULT);
            PackageManager.class.getMethod("replacePreferredActivity", IntentFilter.class, int.class, ComponentName[].class, ComponentName.class)
                    .invoke(pm, filter, best != 0 ? best : IntentFilter.MATCH_CATEGORY_EMPTY, candidates.toArray(new ComponentName[0]), target);
            String after = currentHome(pm, home);
            if (target.getPackageName().equals(after)) {
                return "ripristinata (era " + (before.isEmpty() ? "nessuna" : before) + provisionNote(c, before) + ")";
            }
            if (after.isEmpty()) after = "nessuna";
            return isProvision(after) ? "non cambiata: davanti c'è " + after + provisionNote(c, after) : "errore: ancora " + after;
        } catch (Throwable e) {
            Throwable why = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            return "errore: " + why;
        }
    }
}
