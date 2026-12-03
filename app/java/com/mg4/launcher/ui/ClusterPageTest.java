package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.view.View;

/**
 * Chat T 30/11/2026 (l'utente: «per ora metti dei mock-up di prova, 3 schede»): pagina di prova della finestra sul quadro,
 * solo per vedere che su/giù del joystick cambiano pagina. Numero grande in un anello colorato (un colore per pagina) e
 * puntini della posizione in basso. Nessuna scritta da tradurre. Da sostituire con le pagine vere. Lato pensato per
 * 260 px (schermo del quadro 800 × 480, 1 px = 1 px); in {@code onDraw} non si crea nessun oggetto.
 */
public final class ClusterPageTest extends View {
    private static final int BG = 0xFF0C0C0C, WHITE = 0xFFFFFFFF, DOT_OFF = 0x55FFFFFF;
    private static final int[] COLORS = {0xFF7CF0B4, 0xFF5AB4FF, 0xFFFFB020};
    private static final float REF = 260f;
    /** anello: centro y, raggio, spessore; numero alto 84; puntini: riga, raggio, passo; frecce su/giù */
    private static final float RING_CY = 112, RING_R = 70, RING_W = 6, NUM_SIZE = 84, DOT_Y = 226, DOT_R = 5,
            DOT_STEP = 20, HINT_SIZE = 18;

    private final Paint ringP = new Paint(Paint.ANTI_ALIAS_FLAG), dotP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint numP = new TextPaint(Paint.ANTI_ALIAS_FLAG), hintP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private String num = "";
    private int pos, total, color = COLORS[0];
    private float k = 1f;

    public ClusterPageTest(Context c) {
        super(c);
        ringP.setStyle(Paint.Style.STROKE);
        numP.setTypeface(Typeface.DEFAULT_BOLD);
        numP.setColor(WHITE);
        numP.setTextAlign(Paint.Align.CENTER);
        hintP.setColor(DOT_OFF);
        hintP.setTextAlign(Paint.Align.CENTER);
        setBackgroundColor(BG);   // copre la pagina MG che resta sotto
    }

    /** {@code number} = pagina di prova (1, 2, 3); {@code pos}/{@code total} = posizione fra tutte le pagine (da 0) */
    public void show(int number, int pos, int total) {
        num = String.valueOf(number);
        color = COLORS[Math.floorMod(number - 1, COLORS.length)];
        this.pos = pos;
        this.total = total;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        k = Math.min(w, h) / REF;
        ringP.setStrokeWidth(RING_W * k);
        numP.setTextSize(NUM_SIZE * k);
        hintP.setTextSize(HINT_SIZE * k);
    }

    @Override
    protected void onDraw(Canvas c) {
        float mid = getWidth() / 2f, cy = RING_CY * k;
        ringP.setColor(color);
        c.drawCircle(mid, cy, RING_R * k, ringP);
        c.drawText(num, mid, cy - (numP.ascent() + numP.descent()) / 2f, numP);
        c.drawText("▲ ▼", mid, (RING_CY + RING_R + 30) * k, hintP);
        float x0 = mid - (total - 1) * DOT_STEP * k / 2f;
        for (int i = 0; i < total; i++) {
            dotP.setColor(i == pos ? color : DOT_OFF);
            c.drawCircle(x0 + i * DOT_STEP * k, DOT_Y * k, DOT_R * k, dotP);
        }
    }
}
