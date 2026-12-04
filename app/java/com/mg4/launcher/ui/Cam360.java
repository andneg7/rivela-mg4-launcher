package com.mg4.launcher.ui;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import com.mg4.launcher.svc.Diag;

/**
 * Cosa apre il tasto 360 della barra (riscritto da capo il 16/11/2026). Scelte delle impostazioni: la 360 di serie
 * (predefinita), MG4 360, un'altra app, oppure tasto nascosto. Se l'app scelta non c'è più vale la predefinita; se
 * l'auto non ha la 360 di serie la predefinita è «nascosto».
 */
public final class Cam360 {
    /** le quattro scelte delle impostazioni (numeri salvati nelle preferenze: non cambiarli) */
    public static final int ORIGINAL = 0, MG4 = 1, APP = 2, HIDDEN = 3;

    /** la 360 di serie dell'auto (app SAIC) */
    public static final String ORIG_PKG = "com.saicmotor.hmi.aroundview",
            ORIG_CLS = ORIG_PKG + ".AVMActivity";

    /** cosa aprire: tipo, pacchetto e schermata (cls null = schermata principale dell'app), nome da mostrare */
    public static final class Target {
        public final String pkg, cls, label;
        public final int kind;

        Target(int type, String packageName, String screen, String name) {
            label = name;
            pkg = packageName;
            cls = screen;
            kind = type;
        }

        static Target hidden() { return new Target(HIDDEN, null, null, ""); }

        static Target original() { return new Target(ORIGINAL, ORIG_PKG, ORIG_CLS, ""); }
    }

    private static String logged;

    private Cam360() { }

    /** l'auto ha la 360 di serie */
    public static boolean hasOriginal(Context c) { return installed(c, ORIG_PKG); }

    /**
     * Pacchetto di MG4 360 se è installata, altrimenti null. 16/11/2026: si riconosce anche com.mg4mod.view360 (il
     * pacchetto vero di MG4 360): prima si cercava solo «com.mg4.» e la scelta «MG4 360» tornava sempre alla predefinita.
     */
    public static String mg4Package(Context c) {
        // 17/11: prima l'app vera (sull'auto c'è anche com.mg4mod.diag360, che veniva scelta per prima)
        for (String p : new String[]{"com.mg4mod.view360", "com.mg4mod.view360.demo"})
            if (installed(c, p) && c.getPackageManager().getLaunchIntentForPackage(p) != null) return p;
        PackageManager pm = c.getPackageManager();
        try {
            Intent launchable = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo ri : pm.queryIntentActivities(launchable, 0)) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(c.getPackageName())) continue;
                if (!pkg.startsWith("com.mg4mod.") && !pkg.startsWith("com.mg4.")) continue;
                if (pkg.contains("360") || pkg.contains("view360") || String.valueOf(ri.loadLabel(pm)).contains("360")) return pkg;
            }
        } catch (RuntimeException ignored) {
            // elenco delle app non leggibile: come se non ci fosse
        }
        return null;
    }

    static boolean installed(Context c, String pkg) {
        try {
            c.getPackageManager().getApplicationInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** nome dell'app come lo mostra Android (il pacchetto, se non si legge) */
    static String label(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    /** la scelta delle impostazioni tradotta in cosa aprire davvero */
    public static Target resolve(Context c, Prefs p) {
        String choice = p.cam360();
        boolean orig = hasOriginal(c);
        String mg4 = mg4Package(c);
        Target fallback = orig ? Target.original() : Target.hidden();
        Target t;
        String note = "";
        if (Prefs.CAM_HIDDEN.equals(choice)) {
            t = Target.hidden();
        } else if (Prefs.CAM_MG4.equals(choice)) {
            t = mg4 != null ? new Target(MG4, mg4, null, label(c, mg4)) : fallback;
            if (mg4 == null) note = ", MG4 360 non installata";
        } else if (choice.startsWith(Prefs.CAM_APP)) {
            String pkg = choice.substring(Prefs.CAM_APP.length());
            boolean there = installed(c, pkg);
            t = there ? new Target(APP, pkg, null, label(c, pkg)) : fallback;
            if (!there) note = ", " + pkg + " non installata";
        } else {
            // «orig», vuoto o valore sconosciuto: la 360 di serie, se c'è
            t = fallback;
            if (Prefs.CAM_ORIGINAL.equals(choice) && !orig) note = ", 360 di serie assente";
        }
        String what = t.kind == ORIGINAL ? "360 di serie" : t.kind == MG4 ? "MG4 360 (" + t.pkg + ")"
                : t.kind == APP ? "app " + t.pkg : "nascosto";
        String line = (choice.isEmpty() ? "predefinita" : choice) + " → " + what + note
                + " · 360 di serie " + (orig ? "sì" : "no") + " · MG4 360 " + (mg4 != null ? mg4 : "no");
        if (!line.equals(logged)) {
            logged = line;
            Diag.put("barra.tasto360", line);
        }
        return t;
    }
}
