package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.view.View;

import com.mg4.launcher.L;

/**
 * Chat E 02/12/2026 (l'utente: «popup di ricarica sul quadro»): due pagine della finestra sul quadro, sempre 260 × 260
 * (misure della finestra di {@code ClusterWindow}, 1 px = 1 px).
 * <ul>
 * <li>pagina 0, «Ricarica»: anello con la batteria e la tacca del limite, AC o DC, kW; sotto i kWh ricaricati e il tempo
 * al limite;</li>
 * <li>pagina 1, «Curva DC» (solo in ricarica rapida): kW nel tempo, percentuale come linea sottile, picco e media.</li>
 * </ul>
 * Le scritte e i tracciati si preparano in {@link #setData}: in {@code onDraw} non si crea nessun oggetto.
 * Misure scelte con l'anteprima approvata dall'utente (project-files/chat-e/popup-ricarica-quadro).
 */
public final class ClusterPageCharge extends View {
    /** Dati del momento, preparati dal chiamante (thread principale). Valori mancanti: NaN o negativi. */
    public static final class Data {
        public boolean dc, hasCurve;
        public int soc = -1, limit = -1, minutes = -1;
        public float kw = Float.NaN, kwh = Float.NaN;
        /** curva: secondi dall'inizio, kW e % (n punti) */
        public float[] t, curveKw, curveSoc;
        public int n;
        public float peakKw = Float.NaN, avgKw = Float.NaN;
    }

    private static final int BG = 0xFF0C0C0C, WHITE = 0xFFFFFFFF, SUB = 0xFFAAACB4, TRACK = 0xFF32343A, GRID = 0xFF2C2E34,
            AC = 0xFF7CF0B4, DC = 0xFFFFB020, DOT_OFF = 0xFF46484E, SOC_LINE = 0xFFE6E6EB;
    private static final float REF = 260f, RING_CY = 98, RING_R = 76, RING_W = 10;
    private static final float L0 = 44, R0 = 236, T0 = 72, B0 = 192;   // riquadro del grafico

    private final Paint ringP = new Paint(Paint.ANTI_ALIAS_FLAG), linePaint = new Paint(Paint.ANTI_ALIAS_FLAG),
            fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint numP = new TextPaint(Paint.ANTI_ALIAS_FLAG), pctP = new TextPaint(Paint.ANTI_ALIAS_FLAG),
            tagP = new TextPaint(Paint.ANTI_ALIAS_FLAG), kwP = new TextPaint(Paint.ANTI_ALIAS_FLAG),
            kwhP = new TextPaint(Paint.ANTI_ALIAS_FLAG), timeP = new TextPaint(Paint.ANTI_ALIAS_FLAG),
            titleP = new TextPaint(Paint.ANTI_ALIAS_FLAG), axisP = new TextPaint(Paint.ANTI_ALIAS_FLAG),
            footP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path bolt = new Path(), curve = new Path(), socCurve = new Path();

    // stato disegnato
    private int page, pages = 1;
    private boolean dc;
    private float soc01, limit01 = -1, k = 1f;
    private String numS = "", kwS = "", kwhS = "", timeS = "", titleS = "", footS = "", yMaxLbl = "";
    private String[] yLbl = new String[4], xLbl = new String[6];
    private float[] xPos = new float[6];
    private int xCount;
    private float numW, pctW;

    public ClusterPageCharge(Context c) {
        super(c);
        ringP.setStyle(Paint.Style.STROKE);
        ringP.setStrokeCap(Paint.Cap.BUTT);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        fillP.setStyle(Paint.Style.FILL);
        numP.setTypeface(Typeface.DEFAULT_BOLD);
        numP.setColor(WHITE);
        pctP.setTypeface(Typeface.DEFAULT_BOLD);
        pctP.setColor(SUB);
        tagP.setTypeface(Typeface.DEFAULT_BOLD);
        kwP.setTypeface(Typeface.DEFAULT_BOLD);
        kwP.setColor(WHITE);
        kwhP.setTypeface(Typeface.DEFAULT_BOLD);
        timeP.setColor(SUB);
        titleP.setTypeface(Typeface.DEFAULT_BOLD);
        titleP.setColor(WHITE);
        axisP.setColor(SUB);
        footP.setColor(SUB);
        for (TextPaint p : new TextPaint[]{numP, pctP, tagP, kwP, kwhP, timeP, titleP, footP}) p.setTextAlign(Paint.Align.LEFT);
        kwP.setTextAlign(Paint.Align.CENTER);
        kwhP.setTextAlign(Paint.Align.CENTER);
        timeP.setTextAlign(Paint.Align.CENTER);
        titleP.setTextAlign(Paint.Align.CENTER);
        footP.setTextAlign(Paint.Align.CENTER);
        setBackgroundColor(BG);   // copre la pagina MG che resta sotto
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        k = Math.min(w, h) / REF;
        ringP.setStrokeWidth(RING_W * k);
        sizes();
        buildBolt();
    }

    private void sizes() {
        boolean big = soc01 >= 0.995f;
        numP.setTextSize((big ? 46 : 54) * k);
        pctP.setTextSize((big ? 20 : 22) * k);
        tagP.setTextSize(16 * k);
        kwP.setTextSize(18 * k);
        kwhP.setTextSize(24 * k);
        timeP.setTextSize(18 * k);
        titleP.setTextSize(17 * k);
        axisP.setTextSize(13 * k);
        footP.setTextSize(16 * k);
        linePaint.setStrokeWidth(3 * k);
    }

    private void buildBolt() {
        float bx = (REF / 2 - 24) * k, by = (RING_CY - 54) * k;
        bolt.reset();
        bolt.moveTo(bx + 8 * k, by);
        bolt.lineTo(bx, by + 12 * k);
        bolt.lineTo(bx + 6 * k, by + 12 * k);
        bolt.lineTo(bx + 3 * k, by + 22 * k);
        bolt.lineTo(bx + 13 * k, by + 8 * k);
        bolt.lineTo(bx + 7 * k, by + 8 * k);
        bolt.lineTo(bx + 10 * k, by);
        bolt.close();
    }

    /** {@code page} 0 o 1; {@code pages} = quante pagine ci sono (1 in AC, 2 in DC), per i puntini */
    public void setData(Data d, int page, int pages) {
        this.page = page;
        this.pages = pages;
        dc = d.dc;
        soc01 = d.soc >= 0 ? Math.min(1f, d.soc / 100f) : 0f;
        limit01 = d.limit > 0 ? Math.min(1f, d.limit / 100f) : -1f;
        boolean it = L.it();
        java.util.Locale loc = L.locale();
        numS = d.soc >= 0 ? String.valueOf(d.soc) : "—";
        kwS = !Float.isNaN(d.kw) && d.kw > 0.05f ? String.format(loc, "%.1f kW", d.kw) : "—";
        kwhS = !Float.isNaN(d.kwh) && d.kwh >= 0.05f ? String.format(loc, "+%.1f kWh", d.kwh) : "";
        if (d.minutes > 0) {
            timeS = (d.minutes < 60 ? d.minutes + " min" : (d.minutes / 60) + " h " + (d.minutes % 60) + " min")
                    + (d.limit > 0 ? (it ? " al " : " to ") + d.limit + "%" : "");
        } else timeS = d.limit > 0 ? (it ? "Si ferma al " : "Stops at ") + d.limit + "%" : "";
        sizes();
        numW = numP.measureText(numS);
        pctW = pctP.measureText("%");
        if (page == 1) buildCurve(d, it, loc);
        invalidate();
    }

    private void buildCurve(Data d, boolean it, java.util.Locale loc) {
        titleS = it ? "Curva di ricarica DC" : "DC charging curve";
        footS = (it ? "Picco " : "Peak ") + (Float.isNaN(d.peakKw) ? "—" : Math.round(d.peakKw))
                + (it ? " · Media " : " · Avg ") + (Float.isNaN(d.avgKw) ? "—" : Math.round(d.avgKw)) + " kW";
        float peak = Float.isNaN(d.peakKw) ? 0 : d.peakKw;
        int[] steps = {10, 20, 25, 30, 40, 50, 60, 100};   // 3 intervalli: la scala sale a 30, 60, 75 … 300 kW
        int step = steps[steps.length - 1];
        for (int s : steps) if (s * 3 >= peak) { step = s; break; }
        float yMax = step * 3f;
        for (int i = 0; i < 4; i++) yLbl[i] = String.valueOf(step * i);
        float minutes = d.n > 0 ? d.t[d.n - 1] / 60f : 0f;
        int xs = minutes <= 60 ? 15 : minutes <= 120 ? 30 : 60;
        float xMax = Math.max(xs, (float) Math.ceil(minutes / xs) * xs);
        xCount = Math.min(xLbl.length, Math.round(xMax / xs) + 1);
        float xMaxUsed = xs * (xCount - 1);
        for (int i = 0; i < xCount; i++) {
            xLbl[i] = (int) (xs * i) + (i == xCount - 1 ? " min" : "");
            xPos[i] = xs * i;
        }
        float w = (R0 - L0) * k, h = (B0 - T0) * k;
        curve.reset();
        socCurve.reset();
        boolean first = true;
        for (int i = 0; i < d.n; i++) {
            float x = L0 * k + w * Math.min(1f, d.t[i] / 60f / xMaxUsed);
            float y = B0 * k - h * Math.max(0f, Math.min(1f, d.curveKw[i] / yMax));
            float ys = B0 * k - h * Math.max(0f, Math.min(1f, d.curveSoc[i] / 100f));
            if (first) { curve.moveTo(x, y); socCurve.moveTo(x, ys); first = false; }
            else { curve.lineTo(x, y); socCurve.lineTo(x, ys); }
        }
        xMaxShown = xMaxUsed;
    }

    private float xMaxShown = 15;

    @Override
    protected void onDraw(Canvas c) {
        if (page == 1) drawCurve(c); else drawRing(c);
        // puntini della posizione (solo con due pagine)
        if (pages > 1) {
            for (int i = 0; i < pages; i++) {
                fillP.setColor(i == page ? DC : DOT_OFF);
                c.drawCircle((REF / 2 - 10 + i * 20) * k, 7 * k, 4 * k, fillP);
            }
        }
    }

    private void drawRing(Canvas c) {
        int col = dc ? DC : AC;
        float cx = REF / 2 * k, cy = RING_CY * k, r = RING_R * k;
        box.set(cx - r, cy - r, cx + r, cy + r);
        ringP.setStrokeWidth(RING_W * k);   // la pagina della curva lo lascia sottile
        ringP.setColor(TRACK);
        c.drawArc(box, 0, 360, false, ringP);
        ringP.setColor(col);
        c.drawArc(box, -90, 360 * soc01, false, ringP);
        if (limit01 > 0) {   // tacca del limite
            double a = Math.toRadians(-90 + 360 * limit01);
            ringP.setColor(WHITE);
            float w0 = ringP.getStrokeWidth();
            ringP.setStrokeWidth(3 * k);
            float r0 = (RING_R - RING_W - 2) * k, r1 = (RING_R + 4) * k;
            c.drawLine(cx + r0 * (float) Math.cos(a), cy + r0 * (float) Math.sin(a),
                    cx + r1 * (float) Math.cos(a), cy + r1 * (float) Math.sin(a), ringP);
            ringP.setStrokeWidth(w0);
        }
        fillP.setColor(col);
        c.drawPath(bolt, fillP);
        tagP.setColor(col);
        float bx = (REF / 2 - 24) * k, by = (RING_CY - 54) * k;
        c.drawText(dc ? "DC" : "AC", bx + 20 * k, by + 11 * k - (tagP.ascent() + tagP.descent()) / 2f, tagP);
        float x0 = cx - (numW + pctW) / 2f, ny = (RING_CY - 2) * k - (numP.ascent() + numP.descent()) / 2f;
        c.drawText(numS, x0, ny, numP);
        c.drawText("%", x0 + numW + k, (RING_CY + 5) * k - (pctP.ascent() + pctP.descent()) / 2f, pctP);
        c.drawText(kwS, cx, (RING_CY + 36) * k - (kwP.ascent() + kwP.descent()) / 2f, kwP);
        boolean hasKwh = !kwhS.isEmpty();
        if (hasKwh) {
            kwhP.setColor(col);
            c.drawText(kwhS, cx, 202 * k - (kwhP.ascent() + kwhP.descent()) / 2f, kwhP);
        }
        c.drawText(timeS, cx, (hasKwh ? 230 : 206) * k - (timeP.ascent() + timeP.descent()) / 2f, timeP);
    }

    private void drawCurve(Canvas c) {
        float cx = REF / 2 * k;
        c.drawText(titleS, cx, 32 * k - (titleP.ascent() + titleP.descent()) / 2f, titleP);
        axisP.setTextAlign(Paint.Align.RIGHT);
        ringP.setStrokeWidth(k);
        ringP.setColor(GRID);
        for (int i = 0; i < 4; i++) {
            float y = (B0 - (B0 - T0) * i / 3f) * k;
            c.drawLine(L0 * k, y, R0 * k, y, ringP);
            c.drawText(yLbl[i], (L0 - 6) * k, y - (axisP.ascent() + axisP.descent()) / 2f, axisP);
        }
        c.drawText("kW", (L0 - 6) * k, (T0 - 14) * k - (axisP.ascent() + axisP.descent()) / 2f, axisP);
        float ay = (B0 + 14) * k - (axisP.ascent() + axisP.descent()) / 2f;
        for (int i = 0; i < xCount; i++) {
            float x = (L0 + (R0 - L0) * xPos[i] / xMaxShown) * k;
            if (i == xCount - 1) {   // l'ultimo porta «min» e si ferma a destra, dentro il riquadro
                axisP.setTextAlign(Paint.Align.RIGHT);
                c.drawText(xLbl[i], 252 * k, ay, axisP);
            } else {
                axisP.setTextAlign(Paint.Align.CENTER);
                c.drawText(xLbl[i], x, ay, axisP);
            }
        }
        axisP.setTextAlign(Paint.Align.RIGHT);
        linePaint.setStrokeWidth(k);
        linePaint.setColor(SOC_LINE);
        c.drawPath(socCurve, linePaint);
        c.drawText("%", (R0 - 4) * k, (T0 + 4) * k - axisP.ascent(), axisP);
        linePaint.setStrokeWidth(3 * k);
        linePaint.setColor(DC);
        c.drawPath(curve, linePaint);
        c.drawText(footS, cx, 231 * k - (footP.ascent() + footP.descent()) / 2f, footP);
    }
}
