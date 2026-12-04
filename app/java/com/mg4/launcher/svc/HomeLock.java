package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Avvio sicuro (riscritto di nuovo il 29/11/2026, stesso comportamento).
 * <p>All'accensione il firmware apre per nome la home MG, che ha una priorità che le app installate non superano. La
 * soluzione: spegnere <b>solo la sua schermata principale</b> ({@link HomeDefault#MG}), lasciando accesi il resto
 * dell'app MG e i suoi servizi. Così all'accensione e col tasto Home è Android ad aprire Rivela.
 * <p>La schermata MG si riaccende quando: «home predefinita» è spenta, c'è l'officina, si apre apposta la home MG, si
 * disinstalla, scatta il salvavita ({@link CrashGuard}) o si spegne l'opzione «Avvio sicuro». Il permesso di cambiare
 * lo stato dei componenti arriva dalla firma platform.
 */
public final class HomeLock {
    /** chiave dell'opzione «Avvio sicuro» (preferenze «mg4launcher», accesa di serie) */
    public static final String K_ON = "avvioSicuro";
    private static final String LOG = "home.avvioSicuro";

    private HomeLock() {}

    public static boolean option(Context c) {
        return c.getApplicationContext().getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getBoolean(K_ON, true);
    }

    /** cambia l'opzione e rimette subito la home MG nello stato giusto (su un thread a parte) */
    public static void setOption(Context c, boolean on) {
        c.getApplicationContext().getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().putBoolean(K_ON, on).apply();
        Thread t = new Thread(() -> apply(c, on ? "opzione accesa" : "opzione spenta"), "mg4-homelock");
        t.start();
    }

    /** true se adesso la schermata principale MG è spenta */
    public static boolean mgDisabled(Context c) {
        int state;
        try {
            state = c.getPackageManager().getComponentEnabledSetting(HomeDefault.MG);
        } catch (Throwable e) {
            // la schermata MG non c'è (emulatore, altra radio): vale come accesa
            state = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        }
        return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
    }

    /**
     * Mette la home MG come va adesso: spenta solo se Rivela fa da home, l'opzione è accesa e il salvavita non è
     * scattato; in ogni altro caso accesa. Se Rivela fa da home si riconferma predefinita. Da chiamare fuori dal thread
     * principale.
     */
    public static synchronized void apply(Context c, String why) {
        Context app = c.getApplicationContext();
        boolean ours = HomeMode.active(app);
        boolean off = ours && option(app) && !CrashGuard.tripped(app);
        setMgScreen(app, !off, why);
        if (ours) HomeDefault.ensure(app);
    }

    /** riaccende la schermata principale MG; si può chiamare in qualsiasi momento */
    public static synchronized void release(Context c, String why) {
        setMgScreen(c.getApplicationContext(), true, why);
    }

    /** accende o spegne la schermata principale MG, solo se è in uno stato diverso; tutto finisce nel log */
    private static void setMgScreen(Context app, boolean on, String why) {
        boolean off = mgDisabled(app);
        if (on != off) {   // già come serve
            if (on) Diag.putQuiet(LOG, "spento (" + why + ")");
            else Diag.put(LOG, "attivo (home MG disattivata)");
            return;
        }
        int state = on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        try {
            app.getPackageManager().setComponentEnabledSetting(HomeDefault.MG, state, PackageManager.DONT_KILL_APP);
            Diag.put(LOG, on ? "home MG riattivata (" + why + ")" : "attivato: home MG disattivata (" + why + ")");
        } catch (Throwable e) {
            Diag.put(LOG, (on ? "riattivazione non riuscita: " : "non possibile: ") + e);
        }
    }

    /** schermate «home» installate, anche spente; solo quelle di {@code pkg} se non è null */
    private static List<ResolveInfo> homeScreens(Context c, String pkg) {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        if (pkg != null) i.setPackage(pkg);
        return c.getPackageManager().queryIntentActivities(i, PackageManager.MATCH_DISABLED_COMPONENTS);
    }

    /** pacchetti di Android e di SAIC, che non contano come launcher concorrenti */
    private static boolean systemHome(String pkg) {
        return pkg.equals("android") || pkg.startsWith("com.android") || pkg.startsWith("com.saicmotor");
    }

    /** altri launcher installati (né Rivela, né MG, né di Android): possono rubare la home */
    public static List<String> otherLaunchers(Context c) {
        List<String> found = new ArrayList<>();
        try {
            PackageManager pm = c.getPackageManager();
            for (ResolveInfo ri : homeScreens(c, null)) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(c.getPackageName()) || systemHome(pkg) || found.contains(pkg)) continue;
                CharSequence label = ri.loadLabel(pm);
                found.add(label != null ? label + " (" + pkg + ")" : pkg);
            }
        } catch (Throwable e) {
            Diag.put("home.altriLauncher", "elenco non letto: " + e);
        }
        return found;
    }

    /** true se pkg è un'altra home (MG o un altro launcher), da sostituire all'accensione come la home MG */
    public static boolean isOtherHome(Context c, String pkg) {
        // la prima configurazione di Android a volte resta come home: non è la home MG
        if (pkg == null || pkg.equals(c.getPackageName()) || HomeDefault.isProvision(pkg)) return false;
        if (pkg.equals(HomeDefault.MG.getPackageName())) return true;
        if (pkg.startsWith("com.android")) return false;
        try {
            return !homeScreens(c, pkg).isEmpty();
        } catch (Throwable e) {
            Diag.put("home.altra", pkg + ": non letto (" + e + ")");
            return false;
        }
    }

    /** true se su questa auto c'è la schermata principale MG (altrimenti non c'è niente da spegnere) */
    public static boolean mgExists(Context c) {
        PackageManager pm = c.getPackageManager();
        android.content.pm.ActivityInfo info = null;
        try {
            // anche se spenta: conta che esista
            info = pm.getActivityInfo(HomeDefault.MG, PackageManager.MATCH_DISABLED_COMPONENTS);
        } catch (Throwable e) {
            // non installata: risposta prevista su emulatore e radio diverse
        }
        return info != null;
    }
}
