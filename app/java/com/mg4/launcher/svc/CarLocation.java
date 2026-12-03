package com.mg4.launcher.svc;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;

/**
 * 1.0.1.112: posizione dell'auto in diretta per ABRP (GPS dell'auto, aggiornamenti ogni 5 s) solo finché qualcuno
 * la chiede (start/stop con contatore). Il permesso se lo concede il launcher con la firma platform, come il Meteo.
 */
public final class CarLocation {
    private static int users;
    private static volatile Location last;
    private static LocationListener listener;

    private CarLocation() { }

    public static Location last() { return last; }

    public static synchronized void start(Context c) {
        if (users++ > 0) return;
        final Context app = c.getApplicationContext();
        Weather.location(app);   // concede il permesso e salva l'ultima posizione nota
        try {
            LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
            for (String p : lm.getProviders(true)) {
                try {
                    @SuppressWarnings("MissingPermission") Location l = lm.getLastKnownLocation(p);
                    if (l != null && (last == null || l.getTime() > last.getTime())) last = l;
                } catch (SecurityException ignored) {
                }
            }
            listener = new LocationListener() {
                @Override public void onLocationChanged(Location l) { last = l; }
                @Override public void onStatusChanged(String p, int s, Bundle b) { }
                @Override public void onProviderEnabled(String p) { }
                @Override public void onProviderDisabled(String p) { }
            };
            String prov = lm.getProviders(true).contains(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER
                    : LocationManager.PASSIVE_PROVIDER;
            //noinspection MissingPermission
            lm.requestLocationUpdates(prov, 5000, 0, listener, Looper.getMainLooper());
            Diag.put("abrp.gps", "in ascolto (" + prov + ")");
        } catch (Throwable e) {
            Diag.error("abrp.gps", e.toString());
        }
    }

    public static synchronized void stop(Context c) {
        if (users == 0 || --users > 0) return;
        try {
            LocationManager lm = (LocationManager) c.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
            if (listener != null) lm.removeUpdates(listener);
        } catch (Throwable ignored) {
        }
        listener = null;
        Diag.put("abrp.gps", "spento");
    }
}
