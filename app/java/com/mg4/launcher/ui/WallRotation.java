package com.mg4.launcher.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import com.mg4.launcher.svc.Diag;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * 23/12/2026 (l'utente): rotazione automatica degli sfondi (Impostazioni › Schermo › Sfondo).
 * Si sceglie ogni quanto cambiare e quali sfondi far ruotare; il cambio si fa solo con la home davanti e libera.
 */
public final class WallRotation {
    public static final int OFF = 0, IGNITION = 1, HOUR = 2, SIX_HOURS = 3, DAY = 4, WEEK = 5;

    private static final String K_EVERY = "sfondoRotazione", K_SET = "sfondoRotazioneScelti", K_LAST = "sfondoRotazioneUltima",
            K_ON = "sfondoRotazioneAccesa", K_BOOT = "sfondoRotazioneBoot", K_PENDING = "sfondoRotazioneAttesa";

    private WallRotation() { }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE);
    }

    public static int every(Context c) {
        int v = sp(c).getInt(K_EVERY, OFF);
        return v < OFF || v > WEEK ? OFF : v;
    }

    /** nome della scelta, per il pulsante e per l'elenco */
    public static String[] names(boolean it) {
        return it ? new String[]{"Mai", "All’accensione", "Ogni ora", "Ogni 6 ore", "Ogni giorno", "Ogni settimana"}
                : new String[]{"Never", "At start-up", "Every hour", "Every 6 hours", "Every day", "Every week"};
    }

    public static void setEvery(Context c, int every) {
        SharedPreferences p = sp(c);
        SharedPreferences.Editor e = p.edit().putInt(K_EVERY, every).putBoolean(K_PENDING, false)
                .putLong(K_LAST, System.currentTimeMillis());
        // prima volta: sono scelti tutti, si tolgono quelli che non piacciono
        if (every != OFF && !p.contains(K_SET)) e.putString(K_SET, join(all(c)));
        // si sceglie con l'auto accesa: il primo cambio è alla prossima accensione, non subito
        e.putBoolean(K_ON, true).putInt(K_BOOT, bootCount(c));
        e.commit();
        Diag.put("sfondo.rotazione", "scelta " + every);
    }

    /** tutti gli sfondi disponibili, come salvati in «sfondo»: di serie 0..n, poi i personali completi */
    private static List<Integer> all(Context c) {
        List<Integer> l = new ArrayList<>();
        for (int i = 0; i < Prefs.WALL_DAY.length; i++) l.add(i);
        for (int id : Walls.ids(c)) if (Walls.complete(c, id)) l.add(Walls.BASE + id);
        return l;
    }

    /** quelli spuntati che esistono ancora, nell'ordine in cui si vedono */
    public static List<Integer> chosen(Context c) {
        List<Integer> saved = new ArrayList<>(), out = new ArrayList<>();
        for (String s : sp(c).getString(K_SET, "").split(",")) {
            try {
                saved.add(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                // elenco vuoto
            }
        }
        for (int v : all(c)) if (saved.contains(v)) out.add(v);
        return out;
    }

    /** spunta o toglie uno sfondo */
    public static void toggle(Context c, int value) {
        List<Integer> l = chosen(c);
        if (!l.remove(Integer.valueOf(value))) l.add(value);
        sp(c).edit().putString(K_SET, join(l)).commit();
    }

    private static String join(List<Integer> l) {
        StringBuilder b = new StringBuilder();
        for (int v : l) b.append(b.length() == 0 ? "" : ",").append(v);
        return b.toString();
    }

    /**
     * Ogni stato letto dall'auto: segna che c'è stata un'accensione (il passaggio a «avviato», o una radio riavviata).
     * Ritorna true se ce n'è una nuova.
     */
    public static boolean track(Context c, int ignition) {
        if (ignition < 0 || every(c) != IGNITION) return false;
        SharedPreferences p = sp(c);
        boolean on = ignition == 2, was = p.getBoolean(K_ON, false);
        int boot = bootCount(c);
        boolean fresh = on && (!was || p.getInt(K_BOOT, -1) != boot);
        if (fresh) p.edit().putBoolean(K_ON, true).putInt(K_BOOT, boot).putBoolean(K_PENDING, true).commit();
        else if (!on && was) p.edit().putBoolean(K_ON, false).commit();
        return fresh;
    }

    /** È ora di cambiare? Allora passa allo sfondo spuntato successivo e ritorna true. */
    public static boolean advance(Context c, Prefs prefs) {
        int every = every(c);
        if (every == OFF) return false;
        SharedPreferences p = sp(c);
        long now = System.currentTimeMillis(), last = p.getLong(K_LAST, 0);
        boolean due;
        switch (every) {
            case IGNITION: due = p.getBoolean(K_PENDING, false); break;
            // Math.abs: se l'ora dell'auto torna indietro non si resta fermi
            case HOUR: due = Math.abs(now - last) >= 3_600_000L; break;
            case SIX_HOURS: due = Math.abs(now - last) >= 6 * 3_600_000L; break;
            case DAY: due = !sameDay(now, last); break;
            default: due = Math.abs(now - last) >= 7 * 86_400_000L; break;
        }
        if (!due) return false;
        p.edit().putBoolean(K_PENDING, false).putLong(K_LAST, now).commit();
        List<Integer> l = chosen(c);
        if (l.isEmpty()) return false;
        int cur = prefs.wallpaperRaw(), next = l.get(0);
        for (int v : l) {
            if (v > cur) {
                next = v;
                break;
            }
        }
        if (next == cur) return false;
        prefs.setWallpaper(next);
        Diag.put("sfondo.rotazione", "cambiato " + cur + " → " + next + " (scelta " + every + ")");
        return true;
    }

    private static int bootCount(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    private static boolean sameDay(long a, long b) {
        Calendar x = Calendar.getInstance(), y = Calendar.getInstance();
        x.setTimeInMillis(a);
        y.setTimeInMillis(b);
        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR);
    }
}
