package com.mg4.launcher.ui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * Ombra a terra sotto l'auto 2D (l'utente 27/11/2026 23:21 e 28/11 00:26): un'ellisse nera sfumata, diversa per ogni
 * inquadratura. La larghezza viene dalla sagoma dell'immagine, la profondità dall'angolo della vista (yaw) e
 * dall'inclinazione della camera (pitch): di lato è stretta e lunga, davanti e dietro più alta. È leggera, come
 * l'ombra di contatto che le immagini hanno già. Usata da CarViewsView (8 viste) e Car3DView (immagine fissa).
 * Il cerchio sfumato si fa una volta sola; il disegno riusa Paint e RectF di chi chiama (niente oggetti in onDraw).
 */
final class CarShadow {
    private static final float CAR_L = 4.29f, CAR_W = 1.84f;      // metri (MG4)
    static final int PEAK = 190;                                   // alfa al centro (su 255)
    private static Bitmap sprite;

    private CarShadow() { }

    /** Cerchio nero sfumato (centro pieno, bordo trasparente, curva morbida): stirato diventa l'ellisse dell'ombra. */
    static synchronized Bitmap sprite() {
        if (sprite != null) return sprite;
        int n = 128;
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        // alfa = smoothstep(1 - r): 1 · 0,84 · 0,5 · 0,16 · 0
        p.setShader(new RadialGradient(n / 2f, n / 2f, n / 2f,
                new int[]{0xFF000000, 0xD6000000, 0x80000000, 0x28000000, 0x00000000},
                new float[]{0f, 0.25f, 0.5f, 0.75f, 1f}, Shader.TileMode.CLAMP));
        new Canvas(b).drawCircle(n / 2f, n / 2f, n / 2f, p);
        sprite = b;
        return b;
    }

    /**
     * Ellisse dell'ombra per un'immagine (da chiamare sul thread che legge le immagini): {cx, cy, rx, ry} in pixel
     * dell'immagine, o null. Sagoma piena = alfa ≥ 200 (senza l'ombra di contatto già nell'immagine): punto più basso
     * delle gomme e larghezza dell'auto.
     */
    static float[] measure(Bitmap b, float yawDeg, float pitchDeg) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        int[] row = new int[w];
        int minX = w, maxX = -1, maxY = -1;
        for (int y = 0; y < h; y += 2) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x += 2) {
                if ((row[x] >>> 24) < 200) continue;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                maxY = y;
            }
        }
        if (maxX <= minX || maxY < 0) return null;
        double a = Math.toRadians(yawDeg);
        float across = (float) (CAR_L * Math.abs(Math.sin(a)) + CAR_W * Math.abs(Math.cos(a)));   // larghezza vista
        float deep = (float) (CAR_L * Math.abs(Math.cos(a)) + CAR_W * Math.abs(Math.sin(a)));     // profondità a terra
        float tilt = (float) Math.sin(Math.toRadians(pitchDeg));
        float rx = (maxX - minX) / 2f * 1.10f;
        float ry = Math.max(rx * deep / across * tilt, rx * 0.10f) * 1.5f;
        return new float[]{(minX + maxX) / 2f, maxY - ry * 0.30f, rx, ry};
    }

    /**
     * Disegna l'ombra. Punto (px, py) dell'immagine → (ox + px·s, oy + py·s) nella vista. L'ellisse resta ad almeno
     * {@code edge} px dal bordo della vista, così il bordo sfumato non finisce tagliato dal riquadro.
     */
    static void draw(Canvas c, float[] g, float s, float ox, float oy, int viewW, int viewH, float edge,
                     int alpha, Paint paint, RectF rect) {
        if (g == null || alpha <= 0) return;
        float cx = ox + g[0] * s, cy = oy + g[1] * s;
        float rx = Math.min(g[2] * s, Math.min(cx, viewW - cx) - edge);
        float ry = Math.min(g[3] * s, Math.min(cy, viewH - cy) - edge);
        if (rx <= 0 || ry <= 0) return;
        rect.set(cx - rx, cy - ry, cx + rx, cy + ry);
        paint.setAlpha(PEAK * alpha / 255);
        c.drawBitmap(sprite(), null, rect, paint);
    }
}
