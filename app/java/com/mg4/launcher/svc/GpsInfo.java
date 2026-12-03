package com.mg4.launcher.svc;

import android.content.Context;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.OnNmeaMessageListener;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * 1.0.1.124: dati del GPS dell'auto per la pagina Impostazioni › Sistema › GPS (e in seguito per l'altitudine altrove).
 * Ascolta solo finché qualcuno li chiede (start/stop con contatore), come {@link CarLocation}.
 * <ul>
 *   <li>posizione, velocità, direzione e precisioni da {@link Location} (provider GPS);</li>
 *   <li>altitudine <b>sul livello del mare</b> e separazione del geoide dalle frasi NMEA GGA: Android invece dà
 *   l'altitudine sull'ellissoide WGS84, che in Italia è circa 40–50 m più alta;</li>
 *   <li>satelliti visibili e in uso, per sistema (GPS, GLONASS, Galileo, BeiDou), da {@link GnssStatus}.</li>
 * </ul>
 */
public final class GpsInfo {
    /** Istantanea dei dati; i valori mancanti sono NaN o -1. */
    public static final class Data {
        public Location loc;
        public long locAt;                       // System.currentTimeMillis() dell'ultima posizione
        public double altMsl = Double.NaN, geoid = Double.NaN, hdop = Double.NaN;
        public int fixQuality = -1, ggaSats = -1;
        public long ggaAt;
        public int satVisible = -1, satUsed = -1;
        public final int[] usedBy = new int[8], seenBy = new int[8];   // indice = GnssStatus.CONSTELLATION_*
        public String provider = "";
        /** 1.0.1.130: frasi NMEA arrivate e geoide dal modello EGM96 (quando le NMEA non ci sono) */
        public int nmeaCount;
        public double geoidModel = Double.NaN;
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Data data = new Data();
    private static int users;
    private static LocationListener locL;
    private static OnNmeaMessageListener nmeaL;
    private static GnssStatus.Callback gnssL;
    private static final java.util.Set<String> nmeaTypes = new java.util.TreeSet<>();

    private GpsInfo() { }

    public static Data data() { return data; }

    @SuppressWarnings("MissingPermission")
    public static synchronized void start(Context c) {
        if (users++ > 0) return;
        final Context app = c.getApplicationContext();
        Weather.location(app);   // concede il permesso di posizione (firma platform)
        try {
            LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
            boolean gps = lm.getProviders(true).contains(LocationManager.GPS_PROVIDER);
            data.provider = gps ? "gps" : "passive";
            try {
                Location l = lm.getLastKnownLocation(gps ? LocationManager.GPS_PROVIDER : LocationManager.PASSIVE_PROVIDER);
                if (l != null && data.loc == null) {
                    data.loc = l;
                    data.locAt = l.getTime();
                    data.geoidModel = Geoid.at(app, l.getLatitude(), l.getLongitude());
                }
            } catch (SecurityException ignored) {
            }
            locL = new LocationListener() {
                @Override public void onLocationChanged(Location l) {
                    data.loc = l;
                    data.locAt = System.currentTimeMillis();
                    data.geoidModel = Geoid.at(app, l.getLatitude(), l.getLongitude());
                }
                @Override public void onStatusChanged(String p, int s, Bundle b) { }
                @Override public void onProviderEnabled(String p) { }
                @Override public void onProviderDisabled(String p) { }
            };
            lm.requestLocationUpdates(gps ? LocationManager.GPS_PROVIDER : LocationManager.PASSIVE_PROVIDER, 1000, 0, locL, Looper.getMainLooper());
            nmeaL = (msg, ts) -> {
                if (data.nmeaCount++ == 0) Diag.put("gps.nmea", "arrivano (prima: " + (msg == null ? "?" : msg.trim()) + ")");
                if (msg != null && msg.length() > 6 && nmeaTypes.size() < 12 && nmeaTypes.add(msg.substring(1, 6)))
                    Diag.put("gps.nmeaTipi", nmeaTypes.toString());
                parseNmea(msg);
            };
            lm.addNmeaListener(nmeaL, MAIN);
            gnssL = new GnssStatus.Callback() {
                @Override public void onSatelliteStatusChanged(GnssStatus st) { satellites(st); }
            };
            lm.registerGnssStatusCallback(gnssL, MAIN);
            Diag.put("gps.ascolto", "acceso (" + data.provider + ")");
            // dopo 20 s: le frasi NMEA arrivano? (sulla SWI68 il 13/11 l'altitudine sul mare restava in attesa)
            MAIN.postDelayed(() -> {
                if (users > 0) Diag.put("gps.nmeaDopo20s", data.nmeaCount + " frasi · geoide " + (Double.isNaN(data.geoid) ? "dal modello EGM96" : "dalle NMEA"));
            }, 20_000);
        } catch (Throwable e) {
            Diag.error("gps.ascolto", e.toString());
        }
    }

    public static synchronized void stop(Context c) {
        if (users == 0 || --users > 0) return;
        try {
            LocationManager lm = (LocationManager) c.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
            if (locL != null) lm.removeUpdates(locL);
            if (nmeaL != null) lm.removeNmeaListener(nmeaL);
            if (gnssL != null) lm.unregisterGnssStatusCallback(gnssL);
        } catch (Throwable ignored) {
        }
        locL = null;
        nmeaL = null;
        gnssL = null;
        Diag.put("gps.ascolto", "spento");
    }

    private static void satellites(GnssStatus st) {
        int used = 0, n = st.getSatelliteCount();
        java.util.Arrays.fill(data.usedBy, 0);
        java.util.Arrays.fill(data.seenBy, 0);
        for (int i = 0; i < n; i++) {
            int k = st.getConstellationType(i);
            if (k < 0 || k >= data.seenBy.length) k = 0;
            data.seenBy[k]++;
            if (st.usedInFix(i)) {
                used++;
                data.usedBy[k]++;
            }
        }
        data.satVisible = n;
        data.satUsed = used;
    }

    /** $GPGGA/$GNGGA,hhmmss,lat,N,lon,E,qualità,satelliti,HDOP,altitudine,M,geoide,M,… */
    static void parseNmea(String msg) {
        if (msg == null || msg.length() < 7 || !msg.startsWith("$") || !msg.regionMatches(3, "GGA", 0, 3)) return;
        int star = msg.indexOf('*');
        String[] f = (star > 0 ? msg.substring(0, star) : msg).trim().split(",", -1);
        if (f.length < 12) return;
        try {
            data.fixQuality = f[6].isEmpty() ? 0 : Integer.parseInt(f[6]);
            data.ggaSats = f[7].isEmpty() ? -1 : Integer.parseInt(f[7]);
            data.hdop = f[8].isEmpty() ? Double.NaN : Double.parseDouble(f[8]);
            if (data.fixQuality > 0 && !f[9].isEmpty()) {
                data.altMsl = Double.parseDouble(f[9]);
                data.geoid = f[11].isEmpty() ? Double.NaN : Double.parseDouble(f[11]);
                data.ggaAt = System.currentTimeMillis();
            }
        } catch (NumberFormatException ignored) {
        }
    }

    /**
     * Altitudine sul livello del mare in metri, o NaN. Prima la NMEA (più giusta); se manca, quella di Android così
     * com'è: il GPS dell'auto la dà già sul livello del mare, non sull'ellissoide come vorrebbe Android.
     * Verificato il 17/11/2026 (chat B, segnalazione dell'utente): a 45.73500, 8.71687 il terreno è a 286 m (EU-DEM
     * 25 m), Android dell'auto dava 288 m e togliendo il geoide EGM96 (46 m) si mostravano 242 m. Il modello del
     * geoide resta solo come informazione nella pagina GPS.
     */
    public static double altitudeMsl() {
        long now = System.currentTimeMillis();
        if (!Double.isNaN(data.altMsl) && now - data.ggaAt < 10_000) return data.altMsl;
        Location l = data.loc;
        if (l != null && l.hasAltitude() && now - data.locAt < 10_000) return l.getAltitude();
        return Double.NaN;
    }
}
