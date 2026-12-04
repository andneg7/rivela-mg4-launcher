package com.mg4.launcher.svc;

import android.content.Context;

import java.io.DataInputStream;
import java.io.InputStream;

/**
 * 1.0.1.130: altezza del geoide (livello del mare) sopra l'ellissoide WGS84, dal modello EGM96 della NGA (pubblico).
 * Serve quando il GPS dell'auto non manda le frasi NMEA: altitudine sul mare = altitudine di Android − geoide.
 * Griglia solo per l'Europa (lat 30–72° N, lon 25° O – 45° E, passo 0,25°), in centimetri, in res/raw/geoide_europa.bin
 * (ricavata da us_nga_egm96_15.tif di PROJ-data). Fuori dalla griglia: NaN.
 */
public final class Geoid {
    private static final double LAT_N = 72, LON_W = -25, STEP = 0.25;
    private static final int ROWS = 169, COLS = 281;
    private static short[] grid;
    private static boolean failed;

    private Geoid() { }

    /** metri del geoide sopra l'ellissoide in quel punto (interpolazione bilineare), NaN se non disponibile */
    public static synchronized double at(Context c, double lat, double lon) {
        if (!load(c)) return Double.NaN;
        double y = (LAT_N - lat) / STEP, x = (lon - LON_W) / STEP;
        int y0 = (int) Math.floor(y), x0 = (int) Math.floor(x);
        if (y0 < 0 || x0 < 0 || y0 + 1 >= ROWS || x0 + 1 >= COLS) return Double.NaN;
        double fy = y - y0, fx = x - x0;
        double v = g(y0, x0) * (1 - fx) * (1 - fy) + g(y0, x0 + 1) * fx * (1 - fy)
                + g(y0 + 1, x0) * (1 - fx) * fy + g(y0 + 1, x0 + 1) * fx * fy;
        return v / 100.0;
    }

    private static double g(int r, int col) {
        return grid[r * COLS + col];
    }

    private static boolean load(Context c) {
        if (grid != null) return true;
        if (failed) return false;
        try (InputStream in = c.getResources().openRawResource(com.mg4.launcher.R.raw.geoide_europa);
             DataInputStream d = new DataInputStream(new java.io.BufferedInputStream(in))) {
            short[] a = new short[ROWS * COLS];
            for (int i = 0; i < a.length; i++) a[i] = d.readShort();   // big endian, come nel file
            grid = a;
            return true;
        } catch (Throwable e) {
            failed = true;
            Diag.error("gps.geoide", e.toString());
            return false;
        }
    }
}
