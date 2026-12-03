package com.mg4.launcher.apps;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;

import java.util.HashMap;
import java.util.Map;

/**
 * Icone delle app installate nello stile del launcher (riscritto da capo il 19/11/2026).
 * <p>{@link #style} cerca di ricavare dal disegno originale un simbolo a tinta unita su trasparente, in quest'ordine:
 * <ol>
 *   <li>icona adattiva: il suo livello in primo piano;</li>
 *   <li>icona con poco colore attorno (meno del 55 % pieno): la sua sagoma;</li>
 *   <li>icona piena: quello che si stacca dal colore dello sfondo (letto sul bordo interno);</li>
 * </ol>
 * e accetta il risultato solo se è un simbolo credibile (tra il 3 % e il 60 % della tessera). Altrimenti usa l'icona
 * originale quasi in bianco e nero, arrotondata. {@link #accent} dà il colore tipico dell'icona, {@link #squircled}
 * l'icona a colori ritagliata come le tessere.
 */
public final class IconStyler {
    private static final int SIZE = 96;
    /** il livello in primo piano di un'icona adattiva è 108 dp con il simbolo nei 72 centrali: si ingrandisce 1,5 volte */
    private static final float ADAPTIVE_ZOOM = 1.5f;
    private static final Map<String, Bitmap> STYLED = new HashMap<>();
    private static final Map<String, Integer> ACCENTS = new HashMap<>();

    private IconStyler() {}

    /** da chiamare quando cambia il tema (i simboli sono colorati) */
    public static synchronized void clearCache() {
        STYLED.clear();
    }

    /** bitmap SIZE×SIZE: simbolo nel colore {@code fg} su trasparente, oppure l'icona originale quasi grigia */
    public static synchronized Bitmap style(String key, Drawable d, int fg) {
        String id = key + "#" + Integer.toHexString(fg);
        Bitmap known = STYLED.get(id);
        if (known != null) return known;
        Bitmap result = null;
        try {
            result = glyphOf(d, fg);
        } catch (RuntimeException | OutOfMemoryError ignored) {
            // disegno che non si lascia leggere: icona grigia
        }
        if (result == null) result = greyed(draw(d, SIZE, 1f));
        STYLED.put(id, result);
        return result;
    }

    private static Bitmap glyphOf(Drawable d, int fg) {
        if (d instanceof AdaptiveIconDrawable) {
            Drawable front = ((AdaptiveIconDrawable) d).getForeground();
            if (front != null) {
                Bitmap g = Pixels.of(draw(front, SIZE, ADAPTIVE_ZOOM)).silhouette(fg);
                if (credible(g)) return g;
            }
        }
        Bitmap whole = draw(d, SIZE, 1f);
        Pixels px = Pixels.of(whole);
        Bitmap g = px.filled() < 0.55f ? px.silhouette(fg) : px.awayFromBackground(fg);
        return credible(g) ? g : greyed(whole);
    }

    /** un simbolo credibile copre tra il 3 % e il 60 % della tessera */
    private static boolean credible(Bitmap b) {
        if (b == null) return false;
        float f = Pixels.of(b).filled();
        return f > 0.03f && f < 0.6f;
    }

    /** true per un simbolo a tinta unita (le icone grigie hanno colori diversi) */
    public static boolean isGlyph(Bitmap b) {
        if (b == null) return false;
        int seen = -1;
        for (int y = 0; y < b.getHeight(); y += 7)
            for (int x = 0; x < b.getWidth(); x += 7) {
                int p = b.getPixel(x, y);
                if (Color.alpha(p) < 40) continue;
                int rgb = p & 0xFFFFFF;
                if (seen < 0) seen = rgb;
                else if (seen != rgb) return false;
            }
        return true;
    }

    /** colore tipico dell'icona (media pesata dei pixel più vivi), per la tessera colorata; 0 per un'icona grigia */
    public static synchronized int accent(String key, Drawable d) {
        Integer known = ACCENTS.get(key);
        if (known != null) return known;
        int color = 0;
        try {
            color = Pixels.of(draw(d, 48, 1f)).liveliest();
        } catch (RuntimeException | OutOfMemoryError ignored) {
            // nessun colore
        }
        ACCENTS.put(key, color);
        return color;
    }

    /** icona originale a colori ritagliata nella stessa superellisse delle tessere */
    public static Bitmap squircled(Drawable d) {
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.clipPath(com.mg4.launcher.ui.AppIcon.squircle(0, 0, SIZE, SIZE));
        canvas.drawBitmap(draw(d, SIZE, 1f), 0, 0, new Paint(Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    // ------------------------------------------------------------------ disegno

    /** il drawable su una bitmap quadrata; zoom > 1 ingrandisce attorno al centro */
    private static Bitmap draw(Drawable d, int side, float zoom) {
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        int margin = Math.round(side * (1 - zoom) / 2f);
        d.setBounds(margin, margin, side - margin, side - margin);
        d.draw(new Canvas(b));
        return b;
    }

    /** icona quasi in bianco e nero (15 % del colore), con gli angoli arrotondati */
    private static Bitmap greyed(Bitmap src) {
        int side = src.getWidth();
        Bitmap out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Path corners = new Path();
        corners.addRoundRect(0, 0, side, side, 0.24f * side, 0.24f * side, Path.Direction.CW);
        canvas.clipPath(corners);
        ColorMatrix little = new ColorMatrix();
        little.setSaturation(0.15f);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setColorFilter(new ColorMatrixColorFilter(little));
        canvas.drawBitmap(src, 0, 0, paint);
        return out;
    }

    /** i pixel di una bitmap, per i calcoli */
    private static final class Pixels {
        final int w, h;
        final int[] argb;

        private Pixels(int w, int h, int[] argb) {
            this.w = w;
            this.h = h;
            this.argb = argb;
        }

        static Pixels of(Bitmap b) {
            int w = b.getWidth(), h = b.getHeight();
            int[] all = new int[w * h];
            b.getPixels(all, 0, w, 0, 0, w, h);
            return new Pixels(w, h, all);
        }

        Bitmap toBitmap(int[] data) {
            return Bitmap.createBitmap(data, w, h, Bitmap.Config.ARGB_8888);
        }

        /** parte della tessera coperta (pixel più che semitrasparenti) */
        float filled() {
            int n = 0;
            for (int p : argb) if (p >>> 24 > 128) n++;
            return n / (float) argb.length;
        }

        /** stessa forma, tutta nel colore {@code fg} */
        Bitmap silhouette(int fg) {
            int[] out = new int[argb.length];
            int rgb = fg & 0xFFFFFF;
            for (int i = 0; i < out.length; i++) out[i] = (argb[i] & 0xFF000000) | rgb;
            return toBitmap(out);
        }

        /**
         * Icona piena: il colore dello sfondo è la media dell'anello a 1/6 dal bordo (gli angoli arrotondati restano
         * fuori); ogni pixel diventa tanto più pieno quanto più se ne allontana. null se l'anello è trasparente.
         */
        Bitmap awayFromBackground(int fg) {
            int inset = w / 6;
            long sr = 0, sg = 0, sb = 0;
            int count = 0;
            for (int i = inset; i < w - inset; i += 2) {
                int[] ring = {at(i, inset), at(i, h - 1 - inset), at(inset, i), at(w - 1 - inset, i)};
                for (int p : ring) {
                    if (p >>> 24 < 200) continue;
                    sr += (p >> 16) & 0xFF;
                    sg += (p >> 8) & 0xFF;
                    sb += p & 0xFF;
                    count++;
                }
            }
            if (count == 0) return null;
            double br = sr / (double) count, bg = sg / (double) count, bb = sb / (double) count;
            int rgb = fg & 0xFFFFFF;
            int[] out = new int[argb.length];
            for (int i = 0; i < out.length; i++) {
                int p = argb[i], a = p >>> 24;
                if (a < 60) continue;   // resta trasparente
                double dr = ((p >> 16) & 0xFF) - (int) br, dg = ((p >> 8) & 0xFF) - (int) bg, db = (p & 0xFF) - (int) bb;
                double far = Math.sqrt(dr * dr + dg * dg + db * db);
                int strength = (int) Math.max(0, Math.min(255, 3.2 * (far - 40)));
                out[i] = ((strength * a / 255) << 24) | rgb;
            }
            return toBitmap(out);
        }

        private int at(int x, int y) {
            return argb[y * w + x];
        }

        /**
         * Media dei colori vivi (saturazione e luminosità almeno 25 %), pesata per quanto sono vivi; la tinta è mediata
         * come un angolo. 0 se i pixel vivi sono meno del 4 % della superficie.
         */
        int liveliest() {
            float[] hsv = new float[3];
            double cx = 0, cy = 0, sat = 0, val = 0, weight = 0;
            for (int p : argb) {
                if (p >>> 24 < 160) continue;
                Color.colorToHSV(p, hsv);
                if (hsv[1] < 0.25f || hsv[2] < 0.25f) continue;
                double k = hsv[1] * hsv[2], angle = Math.toRadians(hsv[0]);
                cx += k * Math.cos(angle);
                cy += k * Math.sin(angle);
                sat += k * hsv[1];
                val += k * hsv[2];
                weight += k;
            }
            if (weight <= 0.04 * argb.length) return 0;
            float hue = (float) ((Math.toDegrees(Math.atan2(cy, cx)) + 360) % 360);
            return Color.HSVToColor(new float[]{hue, (float) (sat / weight), (float) (val / weight)});
        }
    }
}
