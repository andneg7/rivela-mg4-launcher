package com.mg4.launcher.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 19/12/2026 (l'utente): sfondo «studio» della scheda «La tua MG4» a schermo intero, come il menù di GT7. Dopo la prova
 * sull'emulatore (sfondo a bande) è reso uniforme: un solo colore scuro e un faro molto largo e morbido dietro l'auto,
 * con il dither attivo per non avere scalini. Niente orizzonte, pavimento o bordi scuri. Il gradiente si crea una volta
 * sola quando cambia la misura (nessuna allocazione in draw). A 1920×720 il faro sta a (935, 302).
 */
final class StudioBg extends Drawable {
    private static final int BASE = 0xFF0D1015;
    private final Paint base = new Paint(), glow = new Paint();
    private final Matrix mx = new Matrix();
    private RadialGradient glowSh;

    StudioBg() {
        base.setStyle(Paint.Style.FILL);
        base.setColor(BASE);
        glow.setStyle(Paint.Style.FILL);
        glow.setDither(true);
    }

    @Override
    protected void onBoundsChange(Rect b) {
        if (b.width() <= 0 || b.height() <= 0) return;
        // dal centro (grigio-azzurro appena più chiaro) al colore di base, senza scalini bruschi
        glowSh = new RadialGradient(0, 0, 1f,
                new int[]{0xFF1E232C, 0xFF171B22, BASE}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        glow.setShader(glowSh);
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float w = b.width(), h = b.height();
        if (w <= 0 || h <= 0 || glowSh == null) return;
        c.drawRect(b, base);
        // faro: centro (0,487 w; 0,42 h), raggi 0,62 w × 0,95 h: arriva a sfumare del tutto fuori dallo schermo
        mx.setScale(0.62f * w, 0.95f * h);
        mx.postTranslate(b.left + 0.487f * w, b.top + 0.42f * h);
        glowSh.setLocalMatrix(mx);
        c.drawRect(b, glow);
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter f) { }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
