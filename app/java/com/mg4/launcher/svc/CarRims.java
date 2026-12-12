package com.mg4.launcher.svc;

import android.content.Context;

/**
 * Cerchi dell'auto disegnata (home, Energia, Veicolo, «La tua MG4»): di serie «Luxury/Trophy 18″», «X-Power»
 * (cerchi 3D del modello XPOWER con le pinze arancioni, stessa misura; utente 21/11/2026 23:34) oppure
 * «Luxury MY22 17″» (dalla foto dell'utente, gomma 215/50 R17; utente 22/11/2026 09:34).
 * Immagini: app/assets/car2d/&lt;vista&gt;_&lt;colore&gt;_&lt;tetto&gt;{@link #suffix}.webp; pacchetti delle 8 viste del nero:
 * releases/auto/1_1_xp.zip e 1_1_17.zip. Scelta nelle preferenze «mg4launcher», chiave {@link #KEY}.
 */
public final class CarRims {
    private CarRims() {}

    public static final int LUX18 = 0, XPOWER = 1, LUX17 = 2;
    /** Allestimenti da mostrare nelle impostazioni, nello stesso ordine (0, 1, 2 come salvato). */
    public static final String[] NAMES = {"Luxury / Trophy", "X-Power", "Luxury MY22"};   // 07/12/2026: allestimenti (prima con la misura dei cerchi); la chiave salvata non cambia
    private static final String[] SUFFIX = {"", "_xp", "_17"};

    public static final String KEY = "cerchi";
    private static final String OLD_KEY = "cerchiXpower";   // prima versione (21/11), solo sì/no
    private static volatile int style = -1;

    /** Legge la scelta una volta (va chiamata presto, per esempio all'avvio dell'attività). */
    public static void init(Context c) {
        if (style >= 0 || c == null) return;
        android.content.SharedPreferences sp = c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
        int v = sp.getInt(KEY, sp.getBoolean(OLD_KEY, false) ? XPOWER : LUX18);
        style = v >= 0 && v < SUFFIX.length ? v : LUX18;
    }

    public static int style(Context c) {
        init(c);
        return style();
    }

    /** Senza contesto: cerchi di serie finché nessuno ha chiamato init. */
    public static int style() { return Math.max(0, style); }

    public static void setStyle(Context c, int s) {
        if (s < 0 || s >= SUFFIX.length) s = LUX18;
        style = s;
        c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().putInt(KEY, s).remove(OLD_KEY).apply();
        Diag.put("auto.cerchi", NAMES[s]);
    }

    public static boolean xpower(Context c) { return style(c) == XPOWER; }

    /** Suffisso dei nomi delle immagini: "", "_xp" o "_17". */
    public static String suffix(Context c) { return SUFFIX[style(c)]; }

    /** XPOWER Hunter Green (indice 4 di Prefs.CAR_COLORS): colore solo dell'X-Power, sempre con i suoi cerchi
     *  (utente 22/11/2026, fatto dalla chat A in 7c2e56d; qui con le tre scelte). */
    public static final int XPOWER_ONLY_COLOR = 4;

    /** Scelta valida per quel colore: con l'Hunter Green sempre X-Power. */
    public static int styleFor(Context c, int color) { return color == XPOWER_ONLY_COLOR ? XPOWER : style(c); }

    /** Suffisso delle immagini per quel colore. */
    public static String suffix(Context c, int color) { return SUFFIX[styleFor(c, color)]; }

    /** Senza contesto: X-Power scelto? (falso finché nessuno ha chiamato init) */
    public static boolean xpower() { return style() == XPOWER; }

    /** Suffisso senza contesto, per quel colore (pacchetti delle 8 viste). */
    public static String suffixFor(int color) { return SUFFIX[color == XPOWER_ONLY_COLOR ? XPOWER : style()]; }

    /** Tetto da disegnare: l'X-Power (cerchi X-Power o Hunter Green) ha sempre il tetto nero, qualunque sia il colore
     *  (l'utente, 29/11/2026); per le altre vale la scelta salvata. Il valore salvato non cambia. */
    public static boolean roofFor(Context c, int color, boolean savedRoof) {
        return savedRoof || styleFor(c, color) == XPOWER;
    }

    /** Come {@link #roofFor(Context, int, boolean)}, senza contesto (pacchetti delle 8 viste). */
    public static boolean roofFor(int color, boolean savedRoof) {
        return savedRoof || SUFFIX[XPOWER].equals(suffixFor(color));
    }

    /** Suffisso senza contesto (per i pacchetti delle 8 viste). */
    public static String suffix() { return SUFFIX[style()]; }
}
