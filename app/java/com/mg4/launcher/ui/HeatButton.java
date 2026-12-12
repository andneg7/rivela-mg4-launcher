package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Chat B 05/12/2026 (l'utente): icona del riscaldamento batteria della scheda Auto, senza testo: batteria orizzontale
 * con due onde di calore che salgono dentro (11/12, l'utente: al posto della fiamma, come i sedili riscaldati). Il disegno sta in un quadrato di riferimento 100 x 100 scalato alla vista.
 * Sfumata come la spia ( P ): niente disco, solo l'icona arancione con un alone morbido sotto; la vista sta al 72 %
 * (acceso) o al 45 % (spento, senza alone, grigio-azzurro). La vista è più grande dell'icona di un 15 % per lato (alone).
 * Percorsi e Paint creati una volta (costruttore e onSizeChanged), niente oggetti in onDraw.
 * Anteprima: project-files/chat-b/riscaldamento-batteria/anteprima-icona-*.png.
 */
final class HeatButton extends View {
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowLine = new Paint(Paint.ANTI_ALIAS_FLAG), glowFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF body = new RectF(), cap = new RectF();
    private final Paint wave = new Paint(Paint.ANTI_ALIAS_FLAG), glowWave = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path waves = new Path();
    private static final int ON_COLOR = 0xFFFFB020, OFF_COLOR = 0xFFFFFFFF;   // 12/12: come il retronebbia (ambra / bianco)
    private boolean on;

    HeatButton(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_SOFTWARE, null);   // BlurMaskFilter dell'alone funziona solo in software (vista piccola)
        line.setStyle(Paint.Style.STROKE);
        glowLine.setStyle(Paint.Style.STROKE);
        fill.setStyle(Paint.Style.FILL);
        wave.setStyle(Paint.Style.STROKE);
        glowWave.setStyle(Paint.Style.STROKE);
        wave.setStrokeCap(Paint.Cap.ROUND);
        glowWave.setStrokeCap(Paint.Cap.ROUND);
        glowFill.setStyle(Paint.Style.FILL);
        setOn(false);
    }

    /** larghezza della vista per un'icona di lato dato (icona + alone di 15 % della vista per lato) */
    static int sizeFor(int iconPx) {
        return Math.round(iconPx / 0.7f);
    }

    void setOn(boolean b) {
        on = b;
        int col = b ? ON_COLOR : OFF_COLOR;
        line.setColor(col);
        fill.setColor(col);
        glowLine.setColor(col);
        glowFill.setColor(col);
        wave.setColor(col);
        glowWave.setColor(col);
        glowLine.setAlpha(212);   // alone: 60 % sotto l'icona al 72 % (vista intera al 72 %): 0,60 / 0,72
        glowFill.setAlpha(212);
        glowWave.setAlpha(212);
        setAlpha(1f);   // 12/12: il tasto di vetro ha già il suo stile, niente trasparenza sull'icona
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        float s = Math.min(w, h) * 0.7f / 100f;   // icona = 70 % della vista, il resto è l'alone
        float ox = (w - 100f * s) / 2f, oy = (h - 100f * s) / 2f;
        line.setStrokeWidth(6f * s);
        glowLine.setStrokeWidth(6f * s);
        android.graphics.BlurMaskFilter blur = new android.graphics.BlurMaskFilter(Math.max(2f, 6f * s * 0.5f), android.graphics.BlurMaskFilter.Blur.NORMAL);
        glowLine.setMaskFilter(blur);
        glowFill.setMaskFilter(blur);
        wave.setStrokeWidth(6.3f * s);
        glowWave.setStrokeWidth(6.3f * s);
        glowWave.setMaskFilter(blur);
        body.set(ox + 9f * s, oy + 26f * s, ox + 83f * s, oy + 78f * s);
        cap.set(ox + 86f * s, oy + 41f * s, ox + 92f * s, oy + 63f * s);
        waves.reset();   // due onde a «S» come nel disegno dell'utente (11/12): punti nel riquadro 100 x 100, la seconda 25,5 a destra
        for (int i = 0; i < 2; i++) {
            float dx = ox + 25.5f * i * s;
            waves.moveTo(dx + 33.2f * s, oy + 37.5f * s);
            waves.cubicTo(dx + 27.3f * s, oy + 41.4f * s, dx + 27.3f * s, oy + 48.1f * s, dx + 33.0f * s, oy + 52.0f * s);
            waves.cubicTo(dx + 39.1f * s, oy + 55.9f * s, dx + 39.1f * s, oy + 63.1f * s, dx + 32.7f * s, oy + 67.0f * s);
        }
    }

    @Override protected void onDraw(Canvas c) {
        float r = body.height() * 0.22f;
        if (on) {   // alone morbido sotto l'icona (da spento niente alone)
            c.drawRoundRect(body, r, r, glowLine);
            c.drawRoundRect(cap, cap.width() / 2f, cap.width() / 2f, glowFill);
            c.drawPath(waves, glowWave);
        }
        c.drawRoundRect(body, r, r, line);
        c.drawRoundRect(cap, cap.width() / 2f, cap.width() / 2f, fill);
        c.drawPath(waves, wave);
    }
}
