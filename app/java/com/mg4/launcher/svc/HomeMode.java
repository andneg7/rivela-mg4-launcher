package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * «Usa come home predefinita» e «Modalità officina» (riscritto da capo il 21/11/2026).
 * <p><b>Interruttore spento</b> (per sempre): home predefinita = home MG, niente avvio all'accensione, niente
 * riconferma della home. Il launcher resta usabile come un'app.
 * <p><b>Officina</b> (1/3/7 giorni): si ricorda l'interruttore, lo si spegne, si sospendono aggiornamenti e avvisi.
 * Finisce alla scadenza (controllata all'accensione e di tanto in tanto), se l'utente la annulla aprendo il launcher
 * o se riaccende l'interruttore; alla fine l'interruttore torna com'era.
 * <p>Preferenze «mg4launcher»: {@code homePredefinita}, {@code officinaFinoA}, {@code officinaHomePrima}.
 */
public final class HomeMode {
    private static final String K_ENABLED = "homePredefinita", K_UNTIL = "officinaFinoA", K_BEFORE = "officinaHomePrima";
    private static final long DAY_MS = 24L * 60 * 60 * 1000;

    private HomeMode() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
    }

    private static boolean switchOn(Context c) {
        return prefs(c).getBoolean(K_ENABLED, true);
    }

    /** valore dell'interruttore (spento anche durante l'officina) */
    public static boolean enabled(Context c) {
        return switchOn(c) && !officina(c);
    }

    /** avvio all'accensione e riconferma della home attivi? (oggi coincide con l'interruttore) */
    public static boolean active(Context c) {
        boolean on = enabled(c);
        return on;
    }

    /** perché la home è (o non è) la nostra, in parole per i log */
    public static String reason(Context c) {
        String why;
        if (officina(c)) why = "officina";
        else if (switchOn(c)) why = "attiva";
        else why = "interruttore spento";
        return why;
    }

    /** officina in corso (alla scadenza si chiude da sola) */
    public static boolean officina(Context c) {
        long until = officinaUntil(c);
        if (until <= 0) return false;
        if (System.currentTimeMillis() < until) return true;
        end(c, "scadenza");
        return false;
    }

    public static long officinaUntil(Context c) {
        return prefs(c).getLong(K_UNTIL, 0);
    }

    /** giorno di fine dell'officina, es. «05/12» */
    public static String officinaDate(Context c) {
        Date until = new Date(officinaUntil(c));
        SimpleDateFormat dayMonth = new SimpleDateFormat("dd/MM", Locale.ITALY);
        return dayMonth.format(until);
    }

    /** controllo della scadenza (all'accensione e di tanto in tanto): officina() chiude da sola quella scaduta */
    public static void checkExpiry(Context c) {
        officina(c);   // il valore non serve: conta solo la chiusura di quella scaduta
    }

    /** interruttore «Usa come home predefinita»; riaccenderlo durante l'officina la annulla */
    public static void setEnabled(Context c, boolean on) {
        if (on && officinaUntil(c) > 0) {
            prefs(c).edit().putBoolean(K_BEFORE, true).apply();
            end(c, "interruttore");
            return;
        }
        prefs(c).edit().putBoolean(K_ENABLED, on).apply();
        applyHome(c, on);
        if (on) openOurs(c);
        else openMg(c);
    }

    public static void startOfficina(Context c, int days) {
        long until = System.currentTimeMillis() + days * DAY_MS;
        prefs(c).edit().putBoolean(K_BEFORE, switchOn(c)).putBoolean(K_ENABLED, false).putLong(K_UNTIL, until).apply();
        Diag.put("officina", "attiva fino al " + new SimpleDateFormat("dd/MM HH:mm", Locale.ITALY).format(new Date(until)));
        applyHome(c, false);
        openMg(c);
    }

    /** fine dell'officina: interruttore com'era, aggiornamenti di nuovo attivi, launcher riaperto se serve */
    public static void end(Context c, String why) {
        SharedPreferences p = prefs(c);
        if (p.getLong(K_UNTIL, 0) <= 0) return;
        boolean before = p.getBoolean(K_BEFORE, true);
        p.edit().remove(K_UNTIL).remove(K_BEFORE).putBoolean(K_ENABLED, before).apply();
        Diag.put("officina", "disattiva (motivo: " + why + ")");
        applyHome(c, before);
        if (before) openOurs(c);
    }

    /** effetto dell'interruttore sulla home (su un thread: tocca il PackageManager) */
    private static void applyHome(Context c, boolean ours) {
        Runnable work = ours ? () -> HomeLock.apply(c, "interruttore acceso") : () -> {
            String why = officina(c) ? "officina" : "interruttore spento";
            HomeLock.release(c, why);
            HomeDefault.setMg(c);
        };
        Thread t = new Thread(() -> {
            work.run();
            diag(c);
        }, "mg4-home");
        t.start();
    }

    /** scrive nel log quale home è quella predefinita */
    public static void diag(Context c) {
        String home;
        if (active(c)) home = "nostra";
        else home = officina(c) ? "MG (officina)" : "MG (interruttore spento)";
        Diag.put("home.predefinita", home);
    }

    private static void openMg(Context c) {
        HomeLock.release(c, "home MG aperta");
        open(c, HomeDefault.MG, Intent.FLAG_ACTIVITY_NEW_TASK, "home MG");
    }

    public static void openOurs(Context c) {
        open(c, HomeDefault.ours(c), Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED, "avvio launcher");
    }

    private static void open(Context c, android.content.ComponentName home, int flags, String what) {
        try {
            c.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(home).addFlags(flags));
        } catch (Throwable e) {
            Diag.error(what, e.toString());
        }
    }
}
