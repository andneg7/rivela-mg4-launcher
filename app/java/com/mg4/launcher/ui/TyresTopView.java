package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

import java.util.Locale;

/**
 * 19/11/2026: le 4 gomme insieme in «La tua MG4». Sagoma stilizzata della nostra MG4 vista dall'alto (contorno ricavato
 * dal modello dell'auto, con parabrezza, tetto e lunotto), accanto a ogni ruota una barretta colorata e la pressione.
 * Arancione quando la gomma è bassa: sotto {@link #LOW} bar oppure {@link #GAP} bar meno della gomma più gonfia.
 * Ordine dei valori (come VehicleClient.State.tireBar): anteriore sinistra, anteriore destra, posteriore sinistra,
 * posteriore destra.
 */
final class TyresTopView extends View {
    static final float LOW = 2.2f, GAP = 0.3f;
    private static final int SOFT = 0xFFB9CDEB, ACCENT = 0xFF6EDCFF, ORANGE = 0xFFFFB547, OFF = 0x55B9CDEB;

    /** contorno dall'alto, muso in su, nel riquadro 359 × 705 */
    static final float[] OUTLINE = {132, 8, 60, 36, 56, 39, 48, 54, 36, 82, 33, 101, 31, 153, 33, 238, 18, 245,
            10, 253, 6, 261, 6, 269, 29, 261, 34, 262, 35, 331, 34, 343, 31, 346, 28, 355, 28, 371, 33, 378, 32, 526, 28, 536,
            28, 552, 30, 556, 30, 611, 32, 629, 38, 648, 53, 679, 71, 694, 130, 699, 161, 699, 167, 697, 230, 699, 289, 694,
            308, 676, 323, 643, 328, 623, 329, 556, 331, 552, 331, 536, 327, 526, 326, 378, 329, 376, 331, 371, 331, 355,
            329, 348, 325, 343, 324, 331, 325, 262, 330, 261, 353, 269, 353, 262, 349, 253, 338, 243, 326, 238, 328, 154,
            324, 86, 311, 54, 302, 38, 256, 18, 220, 7, 154, 6};
    static final float SW = 359, SH = 705;
    /** altezza dei due assi nel riquadro 359 × 705 */
    static final float FRONT_Y = 141, REAR_Y = 564;

    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG),
            glass = new Paint(Paint.ANTI_ALIAS_FLAG), glassEdge = new Paint(Paint.ANTI_ALIAS_FLAG),
            bar = new Paint(Paint.ANTI_ALIAS_FLAG), lab = new Paint(Paint.ANTI_ALIAS_FLAG),
            val = new Paint(Paint.ANTI_ALIAS_FLAG), unit = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outline = new Path(), wind = new Path(), roof = new Path(), rear = new Path(), hood = new Path();
    private final float[] bars = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};
    // 02/12/2026 (l'utente «Pannello gomme»): temperatura in °C sulla riga del nome, già mediata da VehicleClient
    private final float[] temps = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};
    private final Paint labLeft = new Paint(Paint.ANTI_ALIAS_FLAG), tempVal = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    // 26/11/2026 (chat B): registro del cambio gomme tra i due assi (tocco sulla vista = pannello TyreLogView)
    private final Paint logLab = new Paint(Paint.ANTI_ALIAS_FLAG), logVal = new Paint(Paint.ANTI_ALIAS_FLAG),
            kmVal = new Paint(Paint.ANTI_ALIAS_FLAG);   // valore dei km: come logVal ma con misura che si adatta
    // 26/11/2026 (utente: «chi non conosce il launcher non lo saprebbe»): «GOMME ›» dentro un pulsante come «MANUALE ›»
    private final Paint pillFill = new Paint(Paint.ANTI_ALIAS_FLAG), pillEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pill = new RectF();
    private String logType = "", logKm = "";
    private final String tileLab, tileNone, tileKm, tileRem;
    /** 27/11 (l'utente): promemoria delle gomme vicino (14 giorni o scaduto): il pulsante diventa arancione con la data */
    private String remWhen = "";
    private final Paint remFill = new Paint(Paint.ANTI_ALIAS_FLAG), remEdge = new Paint(Paint.ANTI_ALIAS_FLAG),
            remLab = new Paint(Paint.ANTI_ALIAS_FLAG);

    TyresTopView(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_SOFTWARE, null);   // alone delle barrette (setShadowLayer)
        body.setColor(0x14B9CDEB);
        edge.setStyle(Paint.Style.STROKE);
        edge.setColor(SOFT);
        edge.setStrokeJoin(Paint.Join.ROUND);
        glass.setColor(0x29B9CDEB);
        glassEdge.setStyle(Paint.Style.STROKE);
        glassEdge.setStrokeJoin(Paint.Join.ROUND);
        lab.setTypeface(MyCarScreen.semi(c));
        lab.setTextSize(dp(14));
        lab.setColor(SOFT);
        lab.setLetterSpacing(0.15f);
        lab.setTextAlign(Paint.Align.CENTER);
        labLeft.set(lab);
        labLeft.setTextAlign(Paint.Align.LEFT);
        tempVal.setTypeface(MyCarScreen.medium(c));
        tempVal.setTextSize(dp(24));   // 02/12 (l'utente «font troppo piccolo»): era 16, ora su una riga sua
        tempVal.setTextAlign(Paint.Align.CENTER);
        tempVal.setColor(0xFFFFFFFF);
        val.setTypeface(MyCarScreen.medium(c));
        val.setTextSize(dp(44));
        unit.setTypeface(MyCarScreen.medium(c));
        unit.setTextSize(dp(20));
        unit.setColor(SOFT);
        logLab.setTypeface(MyCarScreen.semi(c));
        logLab.setTextSize(dp(14));
        logLab.setColor(SOFT);
        logLab.setLetterSpacing(0.15f);
        logLab.setTextAlign(Paint.Align.CENTER);
        logVal.setTypeface(MyCarScreen.medium(c));
        logVal.setTextSize(dp(20));   // misura fissa: il testo più lungo (pt «4 estações») è largo 88 su 90
        logVal.setColor(0xFFFFFFFF);
        logVal.setTextAlign(Paint.Align.CENTER);
        kmVal.set(logVal);
        pillFill.setColor(0x336EDCFF);
        pillEdge.setStyle(Paint.Style.STROKE);
        pillEdge.setStrokeWidth(dp(1.5f));
        pillEdge.setColor(0x996EDCFF);
        tileLab = com.mg4.launcher.L.s(com.mg4.launcher.R.string.tyre_tile);
        tileNone = com.mg4.launcher.L.s(com.mg4.launcher.R.string.tyre_tile_none);
        tileKm = com.mg4.launcher.L.s(com.mg4.launcher.R.string.tyre_tile_km);
        tileRem = com.mg4.launcher.L.s(com.mg4.launcher.R.string.rem_tile);
        remFill.setColor(0x40FFA726);
        remEdge.setStyle(Paint.Style.STROKE);
        remEdge.setStrokeWidth(dp(1.5f));
        remEdge.setColor(0xE6FFA726);
        remLab.set(logLab);
        remLab.setColor(0xFFFFA726);
    }

    /** promemoria delle gomme vicino: «Oggi», «Domani», «15/10»; vuoto = nessuno */
    void setReminder(String when) {
        if (when == null) when = "";
        if (when.equals(remWhen)) return;
        remWhen = when;
        invalidate();
    }

    /** treno montato (tipo) e km che ha fatto; testi vuoti = nessun cambio registrato */
    void setLog(String type, String km) {
        if (type == null) type = "";
        if (km == null) km = "";
        if (type.equals(logType) && km.equals(logKm)) return;
        logType = type;
        logKm = km;
        invalidate();
    }

    private float dp(float v) { return Ui.dp(getContext(), v); }

    private static String tr(String it, String en) {
        return com.mg4.launcher.L.it() ? it : en;
    }

    void set(float[] tireBar, float[] tireTemp) {
        boolean same = true;
        for (int i = 0; i < 4; i++) {
            float t = tireTemp != null && tireTemp.length > i ? tireTemp[i] : Float.NaN;
            // un decimale: si ridisegna solo se cambia quello che si vede
            if (!Float.isNaN(t)) t = Math.round(t * 10f) / 10f;
            if (Float.compare(t, temps[i]) != 0) { temps[i] = t; same = false; }
        }
        for (int i = 0; i < 4; i++) {
            float v = tireBar != null && tireBar.length > i ? tireBar[i] : Float.NaN;
            if (Float.compare(v, bars[i]) != 0) { bars[i] = v; same = false; }
        }
        if (!same) invalidate();
    }

    private static boolean valid(float b) { return !Float.isNaN(b) && b > 0; }

    /** gomma bassa: sotto LOW bar o GAP bar meno della più gonfia */
    private boolean low(int i) {
        if (!valid(bars[i])) return false;
        float max = 0;
        for (float b : bars) if (valid(b)) max = Math.max(max, b);
        return bars[i] < LOW - 0.001f || max - bars[i] >= GAP - 0.001f;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        build();
    }

    // riquadro dell'auto nella vista: ox, oy, scala
    private float ox, oy, k;
    private static final float HEAD = 70;   // dp riservati sopra il muso per il pulsante «GOMME ›»

    private void build() {
        // 11/12/2026 (l'utente): il pulsante «GOMME ›» sta sopra il muso: fascia di 70 in cima, l'auto resta alta com'era
        float carH = getHeight() - dp(40) - dp(HEAD);
        k = carH / SH;
        ox = (getWidth() - SW * k) / 2f;
        oy = dp(20) + dp(HEAD);
        outline.reset();
        for (int i = 0; i < OUTLINE.length; i += 2) {
            float x = X(OUTLINE[i]), y = Y(OUTLINE[i + 1]);
            if (i == 0) outline.moveTo(x, y); else outline.lineTo(x, y);
        }
        outline.close();
        wind.reset();
        wind.moveTo(X(64), Y(186));
        wind.quadTo(X(180), Y(156), X(296), Y(186));
        wind.lineTo(X(284), Y(300));
        wind.quadTo(X(180), Y(290), X(76), Y(300));
        wind.close();
        roof.reset();
        roof.moveTo(X(78), Y(352));
        roof.quadTo(X(180), Y(344), X(282), Y(352));
        roof.lineTo(X(278), Y(590));
        roof.quadTo(X(180), Y(598), X(82), Y(590));
        roof.close();
        rear.reset();
        rear.moveTo(X(84), Y(600));
        rear.quadTo(X(180), Y(610), X(276), Y(600));
        rear.lineTo(X(262), Y(648));
        rear.quadTo(X(180), Y(660), X(98), Y(648));
        rear.close();
        hood.reset();
        hood.moveTo(X(120), Y(60));
        hood.quadTo(X(180), Y(45), X(240), Y(60));
        edge.setStrokeWidth(5 * k);
        glassEdge.setStrokeWidth(3 * k);
    }

    private float X(float x) { return ox + x * k; }
    private float Y(float y) { return oy + y * k; }

    @Override
    protected void onDraw(Canvas c) {
        if (k <= 0) return;
        c.drawPath(outline, body);
        c.drawPath(outline, edge);
        c.drawPath(wind, glass);
        glassEdge.setColor(0xB3B9CDEB);
        c.drawPath(wind, glassEdge);
        c.drawPath(rear, glass);
        c.drawPath(rear, glassEdge);
        glassEdge.setColor(0x80B9CDEB);
        c.drawPath(roof, glassEdge);
        glassEdge.setColor(0x73B9CDEB);
        c.drawPath(hood, glassEdge);

        String[] it = {"ANT. SX", "ANT. DX", "POST. SX", "POST. DX"};
        String[] en = {"FRONT L", "FRONT R", "REAR L", "REAR R"};
        float bw = dp(12), bh = dp(44);
        float xl = X(0), xr = X(SW);
        for (int i = 0; i < 4; i++) {
            boolean right = (i & 1) == 1;
            float cy = Y(i < 2 ? FRONT_Y : REAR_Y);
            int col = !valid(bars[i]) ? OFF : low(i) ? ORANGE : ACCENT;
            // barretta sulla ruota, a cavallo del fianco
            float bx = right ? xr - bw / 2 : xl - bw / 2;
            r.set(bx, cy - bh / 2, bx + bw, cy + bh / 2);
            bar.setColor(col);
            if (valid(bars[i])) bar.setShadowLayer(dp(8), 0, 0, col); else bar.clearShadowLayer();
            c.drawRoundRect(r, dp(5), dp(5), bar);
            // nome e pressione, centrati in una colonna accanto alla ruota
            float cx = right ? xr + dp(14) + dp(59) : xl - dp(14) - dp(59);
            String name = tr(it[i], en[i]);
            float dy = 0;
            if (Float.isNaN(temps[i])) {
                c.drawText(name, cx, cy - dp(10), lab);
            } else {
                // nome sopra, temperatura grande sotto (colonna larga 118: «118,4°» a 24 è largo 53), poi la pressione;
                // le gomme dietro scendono di 14 per non toccare il pulsante «GOMME ›» (resta a 10 px dal nome)
                String t = String.format(Locale.ITALY, "%.1f°", temps[i]);
                dy = i >= 2 ? dp(14) : 0;
                c.drawText(name, cx, cy + dy - dp(34), lab);
                c.drawText(t, cx, cy + dy - dp(9), tempVal);
            }
            String v = valid(bars[i]) ? String.format(Locale.ITALY, "%.1f", bars[i]) : "—";
            val.setColor(low(i) ? ORANGE : 0xFFFFFFFF);
            float vw = val.measureText(v), uw = valid(bars[i]) ? dp(5) + unit.measureText("bar") : 0;
            float x0 = cx - (vw + uw) / 2;
            c.drawText(v, x0, cy + dy + dp(30), val);
            if (uw > 0) c.drawText("bar", x0 + vw + dp(5), cy + dy + dp(30), unit);
        }
        // registro del cambio gomme: sopra il muso dell'auto il pulsante (vetro azzurro, come «MANUALE ›»), tocco = registro
        // 12/12/2026 (l'utente «il banner+km non è centrato ed i km vanno sotto la X»): i km stanno DENTRO lo stesso pulsante,
        // che resta centrato sull'asse della sagoma (prima: gruppo pulsante + km, con il pulsante spostato a sinistra).
        // Il bordo destro resta almeno 24 px prima della X di chiusura (a 366 dall'inizio della vista): il valore dei km
        // si rimpicciolisce se serve (6 cifre: ~253 di pulsante, 29 liberi).
        float my = dp(6) + dp(30), mx = getWidth() / 2f;
        boolean hasKm = !logKm.isEmpty();
        float cellW = dp(106), kmPad = dp(14), kmW = 0, kmSize = dp(20);
        if (hasKm) {
            kmVal.setTextSize(kmSize);
            kmW = Math.max(logLab.measureText(tileKm), kmVal.measureText(logKm));
            float maxKmW = 2 * Math.min(dp(132), getWidth() - dp(24) - mx - dp(8)) - cellW - dp(1) - 2 * kmPad;
            if (kmW > maxKmW && maxKmW > dp(40)) {
                kmSize = kmSize * maxKmW / kmW;
                kmVal.setTextSize(kmSize);
                kmW = Math.max(logLab.measureText(tileKm), kmVal.measureText(logKm));
            }
        }
        float total = cellW + (hasKm ? dp(1) + kmW + 2 * kmPad : 0);
        float left = mx - total / 2f;
        pill.set(left, my - dp(30), left + total, my + dp(30));
        boolean rem = !remWhen.isEmpty();
        c.drawRoundRect(pill, dp(18), dp(18), rem ? remFill : pillFill);
        c.drawRoundRect(pill, dp(18), dp(18), rem ? remEdge : pillEdge);
        c.drawText(rem ? tileRem : tileLab, left + cellW / 2f, my - dp(8), rem ? remLab : logLab);
        c.drawText(rem ? remWhen : logType.isEmpty() ? tileNone : logType, left + cellW / 2f, my + dp(16), logVal);
        if (hasKm) {
            float dx = left + cellW;
            c.drawLine(dx, my - dp(18), dx, my + dp(18), rem ? remEdge : pillEdge);
            float rx = dx + dp(1) + kmPad + kmW / 2f;
            c.drawText(tileKm, rx, my - dp(8), logLab);
            c.drawText(logKm, rx, my + dp(16), kmVal);
        }
    }
}
