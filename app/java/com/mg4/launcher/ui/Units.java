package com.mg4.launcher.ui;

import com.mg4.launcher.svc.Diag;

/**
 * Chilometri o miglia (riscritto da capo il 16/11/2026). L'auto dà l'autonomia sempre in km: se si mostrano le miglia
 * il numero si converte, non si cambia solo la scritta.
 * <p>Con la scelta «Automatica» decide il quadro strumenti (0 = km, 1 = miglia); se il quadro non risponde, il
 * navigatore MG (1 = km, 2 = miglia); se non risponde nessuno dei due, km.
 */
public final class Units {
    /** miglia per chilometro */
    public static final double KM_TO_MI = 0.621371;
    /** unità del navigatore MG (1 km, 2 miglia, -1 non ancora letta); la scrive NavClient */
    public static volatile int navUnit = -1;

    private static String logged;

    private Units() { }

    /** true se le distanze vanno in miglia; quadro = unità del quadro (0 km, 1 miglia, negativo se non letta) */
    public static boolean miles(Prefs p, int quadro) {
        String choice = p.distUnit();
        boolean mi;
        String why;
        if (Prefs.DIST_KM.equals(choice) || Prefs.DIST_MI.equals(choice)) {
            mi = Prefs.DIST_MI.equals(choice);
            why = "scelta dell'utente";
        } else if (quadro >= 0) {
            mi = quadro == 1;
            why = "dal quadro";
        } else if (navUnit > 0) {
            mi = navUnit == 2;
            why = "dal navigatore";
        } else {
            mi = false;
            why = "nessuna fonte, km";
        }
        String line = (mi ? "miglia" : "km") + " (" + why + ") · quadro " + quadro + " · navigatore " + navUnit;
        if (!line.equals(logged)) {
            logged = line;
            Diag.put("veicolo.unitaDistanza", line);
        }
        return mi;
    }

    /** autonomia in km dell'auto, nell'unità mostrata */
    public static int range(int km, boolean mi) {
        return mi ? (int) Math.round(km * KM_TO_MI) : km;
    }
}
