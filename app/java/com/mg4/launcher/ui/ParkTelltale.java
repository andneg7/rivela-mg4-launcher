package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * Chat B 04/12/2026 (l'utente): spia rossa «( P )» della scheda Auto della home, disegnata come la spia del freno di
 * stazionamento (ISO 7000-0238): cerchio con la P al centro (un po' spostata a destra per la centratura ottica) e due
 * archi di 80° staccati dal cerchio, stesso spessore per tutto. Sfumata: alone rosso morbido sotto la spia, e la vista
 * sta al 72 % di opacità (la mette NewHomeView). Le misure seguono l'altezza della spia: si disegna uguale a piena e a
 * mezza scheda. La vista è più grande della spia di {@link #padFor(int)} per lato, per l'alone.
 * Anteprima: project-files/chat-b/marcia-p/anteprima-p2-rossa-*.png.
 */
final class ParkTelltale extends View {
    /** proporzioni sull'altezza della spia (disegno di riferimento 84 x 64) */
    private static final float W_REF = 84f, H_REF = 64f, R_REF = 25f, ARC_GAP_REF = 9f, STROKE_REF = 5f, GLOW_REF = 6f;
    private static final int RED = 0xFFEB2828;

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowLetter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF circle = new RectF(), arcs = new RectF();
    private float cx, cy, letterX, letterY;

    ParkTelltale(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_SOFTWARE, null);   // BlurMaskFilter dell'alone funziona solo in software (vista piccola)
        for (Paint p : new Paint[]{line, glowLine}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setColor(RED);
        }
        for (Paint p : new Paint[]{letter, glowLetter}) {
            p.setColor(RED);
            p.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            p.setTextAlign(Paint.Align.CENTER);
        }
        // l'alone: 60 % sotto la spia al 72 % (la vista intera è al 72 %): 0,60 / 0,72 = 0,83
        glowLine.setAlpha(212);
        glowLetter.setAlpha(212);
    }

    /** larghezza della spia (senza alone) per un'altezza data */
    static int widthFor(int iconH) {
        return Math.round(iconH * W_REF / H_REF);
    }

    /** spazio per l'alone attorno alla spia (12 a piena altezza) */
    static int padFor(int iconH) {
        return Math.round(iconH * 12f / H_REF);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        // la vista è alta spia + 2 pad (pad = 12/64 della spia): si ricava l'altezza della spia
        float iconH = h / (1f + 24f / H_REF);
        float k = iconH / H_REF;
        cx = w / 2f;
        cy = h / 2f;
        float r = R_REF * k, ra = r + ARC_GAP_REF * k, sw = STROKE_REF * k;
        circle.set(cx - r, cy - r, cx + r, cy + r);
        arcs.set(cx - ra, cy - ra, cx + ra, cy + ra);
        line.setStrokeWidth(sw);
        glowLine.setStrokeWidth(sw);
        // P alta ~58 % del diametro interno: per sans-serif bold l'altezza della maiuscola è ~0,72 della misura
        float size = (2 * r - 2 * sw) * 0.58f / 0.72f;
        letter.setTextSize(size);
        glowLetter.setTextSize(size);
        float blur = Math.max(1f, GLOW_REF * k);
        BlurMaskFilter mf = new BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL);
        glowLine.setMaskFilter(mf);
        glowLetter.setMaskFilter(mf);
        // centratura ottica: 4 % del diametro verso destra; in verticale si centra la maiuscola
        letterX = cx + 0.04f * 2 * r;
        letterY = cy + size * 0.72f / 2f + 0.02f * r;
    }

    @Override protected void onDraw(Canvas cv) {
        drawLamp(cv, glowLine, glowLetter);
        drawLamp(cv, line, letter);
    }

    private void drawLamp(Canvas cv, Paint ln, Paint tx) {
        cv.drawOval(circle, ln);
        cv.drawArc(arcs, 140, 80, false, ln);   // arco di sinistra (centrato a 180°)
        cv.drawArc(arcs, -40, 80, false, ln);   // arco di destra (centrato a 0°)
        cv.drawText("P", letterX, letterY, tx);
    }
}
