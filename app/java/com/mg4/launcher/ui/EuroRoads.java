package com.mg4.launcher.ui;

import android.location.Location;

/**
 * Strade europee («E..») in Italia: quali corrono sempre su autostrada, quali mai, e per quelle miste i tratti che
 * non sono autostrada, riconosciuti dalla posizione GPS (rettangoli larghi, solo per distinguere i tratti).
 * Elenco dei percorsi: wiki di OpenStreetMap «Italy/Strade_Europee» e numeri delle strade ANAS/Autostrade (29/11/2026).
 * Una «E» che non è nell'elenco, o una strada mista senza posizione recente, vale autostrada (come prima).
 */
final class EuroRoads {
    static final int MOTORWAY = 1, MAIN_ROAD = 2;

    /** tutto il tratto italiano su autostrada (A.., tangenziali) */
    private static final int[] ALL_MOTORWAY = {
            33,     // A15 Parma - La Spezia
            35,     // A9, A1 Chiasso - Milano - Roma
            64,     // A4 Torino - Milano - Brescia
            70,     // A32, A21, A4 Susa - Torino - Brescia - Trieste
            76,     // A11 Migliarino - Firenze
            612,    // A5 Ivrea - Torino
            717,    // A6 Torino - Savona
            821,    // A1 diramazione Roma sud - San Cesareo
            842,    // A16 Napoli - Avellino - Canosa
            843,    // A14 Bari - Taranto
            932,    // A19 Buonfornello - Enna - Catania
            933,    // A29 diramazione Alcamo - Trapani
    };

    /** nessun tratto italiano su autostrada (statali e superstrade) */
    private static final int[] NO_MOTORWAY = {
            27,     // SS27 Gran San Bernardo - Aosta
            78,     // SS223, raccordo Siena - Bettolle, SS73 Grosseto - Siena - Arezzo - Fano
            840,    // SS597/SS199 Sassari - Olbia
            841,    // raccordo Avellino - Salerno
            844,    // SS534 Spezzano Albanese - Sibari
            846,    // SS107 Cosenza - Crotone
            847,    // raccordo Sicignano - Potenza, SS407 Basentana
            848,    // SS280 dei Due Mari
            931,    // SS115/SS640 Mazara del Vallo - Agrigento - Gela
    };

    /** strade miste: numero E, lat min, lat max, lon min, lon max del tratto NON autostradale */
    private static final double[][] MAIN_PARTS = {
            {25, 38.80, 41.30, 8.00, 9.90},      // Sardegna, SS131 Porto Torres - Sassari - Cagliari
            {45, 42.45, 44.12, 11.90, 12.60},    // SS3bis/E45 Cesena - Perugia - Orte
            {45, 36.85, 37.10, 14.20, 14.75},    // SS115 Modica - Gela (dopo la fine dell'A18)
            {55, 44.14, 45.40, 11.95, 12.45},    // SS309 Romea Mestre - Ravenna, E45 Ravenna - Cesena
            {55, 40.60, 41.15, 16.95, 18.00},    // SS16 Bari - Brindisi
            {62, 45.95, 46.30, 7.95, 8.50},      // SS33 del Sempione, Sempione - Gravellona Toce
            {74, 44.05, 44.36, 7.35, 7.65},      // SS20 Colle di Tenda - Cuneo
            {80, 42.12, 43.38, 10.40, 11.85},    // SS1 Aurelia Rosignano - Grosseto - Civitavecchia
            {90, 37.90, 40.75, 15.60, 18.05},    // SS106 Ionica Reggio C. - Taranto, SS7 Taranto - Brindisi
    };

    /** posizione più vecchia di così non conta (la strada può essere cambiata) */
    private static final long MAX_AGE_MS = 120_000;

    private EuroRoads() { }

    /** classe della strada europea {@code n} nel punto {@code l} (può essere null) */
    static int classify(int n, Location l) {
        for (int k : NO_MOTORWAY) if (k == n) return MAIN_ROAD;
        for (int k : ALL_MOTORWAY) if (k == n) return MOTORWAY;
        if (l == null || Math.abs(System.currentTimeMillis() - l.getTime()) > MAX_AGE_MS) return MOTORWAY;
        double lat = l.getLatitude(), lon = l.getLongitude();
        for (double[] p : MAIN_PARTS)
            if (p[0] == n && lat >= p[1] && lat <= p[2] && lon >= p[3] && lon <= p[4]) return MAIN_ROAD;
        return MOTORWAY;
    }
}
