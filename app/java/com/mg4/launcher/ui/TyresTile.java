package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import com.mg4.launcher.L;

import java.util.Locale;

/**
 * 29/11/2026 (l'utente, Chat B, anteprima chat-b/widget-gomme v4): riquadro Gomme 1×1 della home (220 × 259, mezza
 * cella della griglia). Senza titolo (tolto il 29/11 22:47), sagoma dell'auto vista dall'alto (62 × 122, stessa di
 * {@link TyresTopView}) con le 4 gomme disegnate e le pressioni accanto alle ruote (32 sp, 21:55: prima 40) e «bar» sotto. Numero arancione quando la gomma
 * è bassa, con la stessa regola di «La tua MG4» (sotto {@link TyresTopView#LOW} bar o {@link TyresTopView#GAP} bar
 * meno della più gonfia). Tocco = «La tua MG4» (lo collega NewHomeView).
 *
 * Conto (caso peggiore «3,5» / «0,0», it/en): altezza (senza titolo dal 29/11 22:47) 122 + 8 + 24 = 154 su 259; dal 30/11
 * sagoma al centro: 68 sopra, «bar» finisce a 222, 37 liberi sotto;
 * larghezza: numero 42 px nella colonna di 57 tra il bordo (16 px liberi) e la sagoma (6 px di spazio).
 */
final class TyresTile extends View {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, SOFT = 0xFFB9CDEB, ORANGE = 0xFFFFB547;
    /** ordine come VehicleClient.State.tireBar: anteriore sinistra, anteriore destra, posteriore sinistra, posteriore destra */
    private final String[] texts = {"—", "—", "—", "—"};
    private final boolean[] low = new boolean[4];
    /** nome del riquadro, solo per l'accessibilità (il titolo disegnato è stato tolto il 29/11 22:47) */
    private final String title;
    private final Paint valP = new Paint(Paint.ANTI_ALIAS_FLAG),
            unitP = new Paint(Paint.ANTI_ALIAS_FLAG), body = new Paint(Paint.ANTI_ALIAS_FLAG),
            edge = new Paint(Paint.ANTI_ALIAS_FLAG), tyreP = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 29/11 21:55 (l'utente): pittogrammi delle 4 gomme sulle ruote della sagoma, stesso ordine delle pressioni */
    private final android.graphics.RectF[] tyres = {new android.graphics.RectF(), new android.graphics.RectF(),
            new android.graphics.RectF(), new android.graphics.RectF()};
    private final Path outline = new Path();
    /** posizioni calcolate in onSizeChanged */
    private float carTop, carH, unitY, leftX, rightX;

    TyresTile(Context c) {
        super(c);
        title = L.it() ? "Gomme" : "Tyres";
        setBackground(NewHomeView.glass(c, 30));
        valP.setTypeface(Ui.LIGHT);
        valP.setTextSize(sp(32));   // 29/11 21:55 (l'utente): 20 % più piccoli (prima 40)
        valP.setTextAlign(Paint.Align.CENTER);
        unitP.setTypeface(Ui.REGULAR);
        unitP.setTextSize(sp(18));
        unitP.setColor(SUB);
        unitP.setTextAlign(Paint.Align.CENTER);
        body.setColor(0x14B9CDEB);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(dp(2));
        edge.setStrokeJoin(Paint.Join.ROUND);
        edge.setColor(SOFT);
        tyreP.setColor(SOFT);
        setContentDescription(title);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private float sp(float v) {
        return v * getResources().getDisplayMetrics().scaledDensity;
    }

    private static boolean valid(float b) {
        return !Float.isNaN(b) && b > 0;
    }

    /** pressioni in bar (VehicleClient.State.tireBar); ridisegna solo se cambia qualcosa di visibile */
    void set(float[] in) {
        if (in == null || in.length < 4) return;
        float max = 0;
        for (int i = 0; i < 4; i++) if (valid(in[i])) max = Math.max(max, in[i]);
        boolean changed = false;
        for (int i = 0; i < 4; i++) {
            String s = valid(in[i]) ? String.format(Locale.ITALY, "%.1f", in[i]) : "—";
            boolean l = valid(in[i]) && (in[i] < TyresTopView.LOW - 0.001f || max - in[i] >= TyresTopView.GAP - 0.001f);
            if (!s.equals(texts[i]) || l != low[i]) changed = true;
            texts[i] = s;
            low[i] = l;
        }
        if (changed) invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        // 29/11 22:47 (l'utente «sta male»): niente titolo.
        // 30/11 (l'utente «decentrato verso l'alto»): al centro va la sagoma con le pressioni, non il gruppo sagoma + «bar»
        // (la scritta piccola contava 16 px e alzava l'auto); «bar» resta sotto la sagoma.
        float unitH = sp(18) * 1.33f, gap = dp(8);
        float carW = dp(62);
        carH = carW * TyresTopView.SH / TyresTopView.SW;
        carTop = Math.max(0, (h - carH) / 2);
        unitY = carTop + carH + gap + unitH / 2;
        float carX = (w - carW) / 2, side = dp(16), col = carX - side - dp(6);
        leftX = side + col / 2;
        rightX = w - side - col / 2;
        float sx = carW / TyresTopView.SW, sy = carH / TyresTopView.SH;
        float[] o = TyresTopView.OUTLINE;
        outline.reset();
        outline.moveTo(carX + o[0] * sx, carTop + o[1] * sy);
        for (int i = 2; i < o.length; i += 2) outline.lineTo(carX + o[i] * sx, carTop + o[i + 1] * sy);
        outline.close();
        // gomme 8 × 24 fuori dalla carrozzeria, al centro dei due assi; il bordo della sagoma copre l'attacco
        float tw = dp(8), th = dp(24);
        for (int i = 0; i < 4; i++) {
            float cy = carTop + (i < 2 ? TyresTopView.FRONT_Y : TyresTopView.REAR_Y) * sy;
            float ex = carX + (i % 2 == 0 ? 33 : 326) * sx;
            float l = i % 2 == 0 ? ex - dp(7) : ex - dp(1);
            tyres[i].set(l, cy - th / 2, l + tw, cy + th / 2);
        }
    }

    /** y della linea di base per centrare il testo in verticale su cy */
    private static float baseline(Paint p, float cy) {
        return cy - (p.descent() + p.ascent()) / 2;
    }

    @Override
    protected void onDraw(Canvas c) {
        float rr = dp(3);
        for (android.graphics.RectF t : tyres) c.drawRoundRect(t, rr, rr, tyreP);
        c.drawPath(outline, body);
        c.drawPath(outline, edge);
        float sy = carH / TyresTopView.SH;
        for (int i = 0; i < 4; i++) {
            float cy = carTop + (i < 2 ? TyresTopView.FRONT_Y : TyresTopView.REAR_Y) * sy;
            valP.setColor(low[i] ? ORANGE : WHITE);
            c.drawText(texts[i], (i % 2 == 0) ? leftX : rightX, baseline(valP, cy), valP);
        }
        c.drawText("bar", getWidth() / 2f, baseline(unitP, unitY), unitP);
    }
}
