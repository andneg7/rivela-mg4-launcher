package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;

/**
 * 28/11/2026 (l'utente): griglia dei riquadri della home, con misure standard. 8 colonne × 2 righe: sulla radio
 * (riquadri larghi 1872, alti 535) una colonna è 220, gli spazi 16, quindi 1 colonna = 220, 2 = 456, 3 = 692, 4 = 928;
 * un riquadro è alto tutta la riga (535) o mezza ((535 − 16) / 2 = 259).
 *
 * 29/11/2026 (l'utente, anteprime coordinatore/widget-fissi): ogni riquadro sta nella cella dove lo si mette (colonna
 * 0–7 e, se è a mezza altezza, metà sopra o metà sotto). Niente più compattazione a sinistra: gli spazi vuoti restano
 * vuoti. Resta un LinearLayout per la modalità «sposta» della barra in NewHomeView, ma qui l'ordine dei figli non
 * conta più. I figli nascosti (GONE) non occupano posto.
 *
 * In «sposta» la griglia disegna sopra i riquadri la cornice ad angoli del riquadro scelto (come One UI), il menu
 * con il nome e «Rimuovi», e il riquadro tratteggiato dove andrà quello trascinato.
 * 29/11/2026 (l'utente, variante 2 di coordinatore/griglia-sposta): in «sposta» ogni posto libero (mezza cella) ha un
 * contorno chiaro (bianco 35 %) e un velo leggero (6 %), disegnati sotto i riquadri.
 */
final class HomeGrid extends LinearLayout {
    static final int COLS = 8;
    /** altezza del riquadro: mezza riga o riga intera */
    static final int HALF = 1, FULL = 2;

    private final java.util.Map<View, int[]> spans = new java.util.HashMap<>();
    /** posizione: colonna (0..7) e metà (0 sopra o riga intera, 1 sotto) */
    private final java.util.Map<View, int[]> pos = new java.util.HashMap<>();
    private final int gap;
    /** rettangoli calcolati in onMeasure (x0, y0, x1, y1 per ogni figlio, nell'ordine dei figli) */
    private int[] rects = new int[0];
    private String overflowLogged = "";

    HomeGrid(Context c) {
        super(c);
        setOrientation(HORIZONTAL);
        gap = Ui.dp(c, 16);
        initDecor(c);
    }

    // ------------------------------------------------------------------ misure e posizioni

    /** colonne (1..8) e altezza (HALF o FULL) del riquadro */
    void setSpan(View v, int cols, int rows) {
        spans.put(v, new int[]{Math.max(1, Math.min(COLS, cols)), rows == HALF ? HALF : FULL});
        requestLayout();
    }

    int[] spanOf(View v) {
        int[] s = spans.get(v);
        return s != null ? s : new int[]{1, FULL};
    }

    /** cella del riquadro: colonna e metà in basso (solo per i riquadri a mezza altezza) */
    void setPos(View v, int col, boolean bottom) {
        pos.put(v, new int[]{Math.max(0, Math.min(COLS - 1, col)), bottom ? 1 : 0});
        requestLayout();
    }

    /** {colonna, 0 sopra / 1 sotto}, null se il riquadro non ha ancora una cella */
    int[] posOf(View v) {
        return pos.get(v);
    }

    /** il riquadro (cols × rows) sta in quella cella senza uscire e senza coprire altri riquadri visibili? */
    boolean fits(View skip, int col, boolean bottom, int cols, int rows) {
        if (col < 0 || cols < 1 || col + cols > COLS) return false;
        boolean[][] busy = occupied(skip);
        for (int c = col; c < col + cols; c++) {
            if (rows == FULL) { if (busy[c][0] || busy[c][1]) return false; }
            else if (busy[c][bottom ? 1 : 0]) return false;
        }
        return true;
    }

    /** prima cella libera da sinistra (sopra prima di sotto) per un riquadro di quella misura; null se non c'è posto */
    int[] firstFree(View skip, int cols, int rows) {
        for (int c = 0; c + cols <= COLS; c++) {
            if (fits(skip, c, false, cols, rows)) return new int[]{c, 0};
            if (rows == HALF && fits(skip, c, true, cols, rows)) return new int[]{c, 1};
        }
        return null;
    }

    /** celle occupate dai riquadri visibili con una posizione ([colonna][metà]) */
    private boolean[][] occupied(View skip) {
        return occupied(skip, new boolean[COLS][2]);
    }

    /** come fits(), ma senza contare due riquadri (quelli che si scambiano) */
    private boolean fits2(View skipA, View skipB, int col, boolean bottom, int cols, int rows) {
        if (col < 0 || cols < 1 || col + cols > COLS) return false;
        boolean[][] busy = new boolean[COLS][2];
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            int[] p = pos.get(v);
            if (v == skipA || v == skipB || p == null || v.getVisibility() == GONE) continue;
            int[] sp = spanOf(v);
            for (int c = p[0]; c < Math.min(COLS, p[0] + sp[0]); c++) {
                if (sp[1] == FULL) busy[c][0] = busy[c][1] = true;
                else busy[c][p[1]] = true;
            }
        }
        for (int c = col; c < col + cols; c++) {
            if (rows == FULL) { if (busy[c][0] || busy[c][1]) return false; }
            else if (busy[c][bottom ? 1 : 0]) return false;
        }
        return true;
    }

    private static boolean overlap(int c1, int b1, int[] s1, int c2, int b2, int[] s2) {
        if (c1 + s1[0] <= c2 || c2 + s2[0] <= c1) return false;
        if (s1[1] == FULL || s2[1] == FULL) return true;
        return b1 == b2;
    }

    /**
     * Scambio (14/12): il riquadro a sulla cella (col, bottom) copre un solo altro riquadro b. Se a può andare nel
     * posto di b e b nel posto di a senza uscire e senza toccare altri, ritorna {b, colA, bassoA, colB, bassoB}
     * (come Object[]: View, Integer...); altrimenti null.
     */
    Object[] swapPlan(View a, int col, boolean bottom) {
        int[] sa = spanOf(a), pa = pos.get(a);
        if (pa == null) return null;
        View b = null;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            int[] p = pos.get(v);
            if (v == a || p == null || v.getVisibility() == GONE) continue;
            if (!overlap(col, bottom ? 1 : 0, sa, p[0], p[1], spanOf(v))) continue;
            if (b != null) return null;           // ne copre più d'uno: niente scambio
            b = v;
        }
        if (b == null) return null;
        int[] sb = spanOf(b), pb = pos.get(b);
        // a può prendere la cella scelta o la colonna di b; b il posto di a, allineato a sinistra o a destra
        int[] aCols = {Math.max(0, Math.min(COLS - sa[0], col)), pb[0]};
        int[] bCols = {pa[0], pa[0] + sa[0] - sb[0]};
        for (int ca : aCols) {
            for (int cb : bCols) {
                if (ca < 0 || cb < 0 || ca + sa[0] > COLS || cb + sb[0] > COLS) continue;
                boolean ba = sa[1] == HALF && (ca == col ? bottom : pb[1] == 1);
                boolean bb = sb[1] == HALF && pa[1] == 1;
                if (sa[1] == HALF && sb[1] == FULL) bb = false;
                if (overlap(ca, ba ? 1 : 0, sa, cb, bb ? 1 : 0, sb)) continue;
                if (!fits2(a, b, ca, ba, sa[0], sa[1]) || !fits2(a, b, cb, bb, sb[0], sb[1])) continue;
                return new Object[]{b, ca, ba, cb, bb};
            }
        }
        return null;
    }

    /** come sopra, nella tabella data (svuotata qui); skip può essere null */
    private boolean[][] occupied(View skip, boolean[][] busy) {
        for (boolean[] col : busy) col[0] = col[1] = false;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            int[] p = pos.get(v);
            if (v == skip || p == null || v.getVisibility() == GONE) continue;
            int[] s = spanOf(v);
            for (int c = p[0]; c < Math.min(COLS, p[0] + s[0]); c++) {
                if (s[1] == FULL) busy[c][0] = busy[c][1] = true;
                else busy[c][p[1]] = true;
            }
        }
        return busy;
    }

    /**
     * Celle come le metteva l'impaginazione di prima (uno dopo l'altro da sinistra, due mezzi uguali impilati), per i
     * riquadri che non ne hanno ancora una: chi aggiorna vede la home come prima.
     */
    void flow() {
        int col = 0, pendCol = -1, pendCols = -1;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            int[] s = spanOf(v);
            if (s[1] == HALF && pendCols == s[0]) {
                pos.put(v, new int[]{pendCol, 1});
                pendCols = -1;
            } else {
                pos.put(v, new int[]{Math.min(COLS - 1, col), 0});
                pendCol = col;
                pendCols = s[1] == HALF ? s[0] : -1;
                col += s[0];
            }
        }
        requestLayout();
    }

    /** passo di una colonna (colonna + spazio) in px */
    float step() {
        return (getWidth() - gap * (COLS - 1)) / (float) COLS + gap;
    }

    /** rettangolo (coordinate della griglia) di un riquadro in quella cella */
    void cellRect(int col, boolean bottom, int cols, int rows, Rect out) {
        int w = getWidth(), h = getHeight(), half = (h - gap) / 2;
        float st = step();
        int x0 = Math.round(col * st), x1 = Math.min(w, Math.round((col + cols) * st - gap));
        int y0 = rows == FULL ? 0 : bottom ? h - half : 0, y1 = rows == FULL ? h : bottom ? h : half;
        out.set(x0, y0, Math.max(x0, x1), y1);
    }

    private void place(int w, int h) {
        int n = getChildCount();
        if (rects.length != 4 * n) rects = new int[4 * n];
        float step = (w - gap * (COLS - 1)) / (float) COLS + gap;   // colonna + spazio
        int half = (h - gap) / 2;
        String bad = "";
        for (int i = 0; i < n; i++) {
            View v = getChildAt(i);
            int k = 4 * i;
            int[] p = pos.get(v);
            if (v.getVisibility() == GONE || p == null) { rects[k] = rects[k + 1] = rects[k + 2] = rects[k + 3] = 0; continue; }
            int[] s = spanOf(v);
            int c0 = p[0];
            if (c0 + s[0] > COLS) {           // misura salvata più larga del posto: si sposta a sinistra quanto basta
                bad = c0 + "+" + s[0];
                c0 = COLS - s[0];
            }
            int y0 = s[1] == FULL ? 0 : p[1] == 1 ? h - half : 0, y1 = s[1] == FULL ? h : p[1] == 1 ? h : half;
            int x0 = Math.min(w, Math.round(c0 * step)), x1 = Math.min(w, Math.round((c0 + s[0]) * step - gap));
            rects[k] = x0;
            rects[k + 1] = y0;
            rects[k + 2] = Math.max(x0, x1);
            rects[k + 3] = y1;
        }
        if (!bad.equals(overflowLogged)) {
            overflowLogged = bad;
            if (!bad.isEmpty()) com.mg4.launcher.svc.Diag.put("home.griglia", "riquadro oltre il bordo: colonna " + bad + " su " + COLS);
        }
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec), h = MeasureSpec.getSize(hSpec);
        place(w, h);
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            int k = 4 * i;
            v.measure(MeasureSpec.makeMeasureSpec(rects[k + 2] - rects[k], MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(rects[k + 3] - rects[k + 1], MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount() && 4 * i + 3 < rects.length; i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            int k = 4 * i;
            v.layout(rects[k], rects[k + 1], rects[k + 2], rects[k + 3]);
        }
    }

    // ------------------------------------------------------------------ disegni di «sposta»

    private final Paint frameP = new Paint(Paint.ANTI_ALIAS_FLAG), cornerP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashP = new Paint(Paint.ANTI_ALIAS_FLAG), menuP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint menuTopP = new Paint(Paint.ANTI_ALIAS_FLAG), iconP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chipP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint freeFillP = new Paint(Paint.ANTI_ALIAS_FLAG), freeLineP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect cellR = new Rect();
    private boolean editOn;
    private final TextPaint titleP = new TextPaint(Paint.ANTI_ALIAS_FLAG), removeP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint chipTextP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path corners = new Path();
    private final RectF frameF = new RectF(), menuF = new RectF(), tmpF = new RectF();
    private final Rect frame = new Rect(), target = new Rect();
    private boolean frameOn, targetOn, menuOn;
    private String menuTitle = "", removeText = "", chip = "";
    private float r24, r26, r30, off, chipH, menuW;

    private void initDecor(Context c) {
        off = dp(8);
        r24 = dp(24);
        r26 = dp(26);
        r30 = dp(30);
        chipH = dp(44);
        frameP.setStyle(Paint.Style.STROKE);
        frameP.setStrokeWidth(dp(2));
        frameP.setColor(0xC8FFFFFF);
        cornerP.setStyle(Paint.Style.STROKE);
        cornerP.setStrokeWidth(dp(7));
        cornerP.setStrokeCap(Paint.Cap.ROUND);
        cornerP.setColor(0xFFFFFFFF);
        dashP.setStyle(Paint.Style.STROKE);
        dashP.setStrokeWidth(dp(4));
        dashP.setColor(0xFF6EC8FF);
        dashP.setPathEffect(new DashPathEffect(new float[]{dp(18), dp(18)}, 0));
        menuP.setColor(0xFA2C2C32);
        menuP.setShadowLayer(dp(16), 0, dp(8), 0x96000000);   // ombra sotto il menu (API 28: anche in hardware)
        menuTopP.setColor(0xFF3A3A42);
        iconP.setStyle(Paint.Style.STROKE);
        iconP.setStrokeWidth(dp(3));
        iconP.setStrokeCap(Paint.Cap.ROUND);
        iconP.setColor(0xFFFFFFFF);
        chipP.setColor(0xFF6EC8FF);
        freeFillP.setColor(0x0FFFFFFF);          // velo bianco 6 %
        freeLineP.setStyle(Paint.Style.STROKE);
        freeLineP.setStrokeWidth(dp(2));
        freeLineP.setColor(0x5AFFFFFF);          // contorno bianco 35 %
        titleP.setTypeface(Ui.MEDIUM);
        titleP.setColor(0xFFFFFFFF);
        titleP.setTextAlign(Paint.Align.CENTER);
        titleP.setTextSize(sp(c, 30));
        removeP.setTypeface(Ui.REGULAR);
        removeP.setColor(0xFFFFFFFF);
        removeP.setTextAlign(Paint.Align.CENTER);
        removeP.setTextSize(sp(c, 24));
        chipTextP.setTypeface(Ui.MEDIUM);
        chipTextP.setColor(0xFF0A1428);
        chipTextP.setTextAlign(Paint.Align.CENTER);
        chipTextP.setTextSize(sp(c, 22));
    }

    private float dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private static float sp(Context c, float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, c.getResources().getDisplayMetrics());
    }

    /** cornice ad angoli intorno al rettangolo (null = niente) e scritta in mezzo («3 colonne»; "" = niente) */
    void setFrame(Rect r, String label) {
        frameOn = r != null;
        if (frameOn) {
            frame.set(r);
            // 8 px fuori dal riquadro, ma sempre dentro la griglia (ai bordi dello schermo si appoggia al riquadro)
            frameF.set(Math.max(dp(1), r.left - off), Math.max(dp(1), r.top - off),
                    Math.min(getWidth() - dp(1), r.right + off), Math.min(getHeight() - dp(1), r.bottom + off));
            buildCorners();
        }
        chip = label == null ? "" : label;
        invalidate();
    }

    /** menu del riquadro scelto: nome in alto, sotto il cestino e «Rimuovi» (null = niente menu) */
    void setMenu(String title, String remove) {
        menuOn = title != null;
        menuTitle = title == null ? "" : title;
        removeText = remove == null ? "" : remove;
        // 29/11 (l'utente, «troppo spazio vuoto»): largo quanto il testo più lungo più 36 per lato (minimo 180, massimo 360)
        float tw = Math.max(titleP.measureText(menuTitle), removeP.measureText(removeText));
        menuW = Math.min(dp(360), Math.max(dp(180), tw + dp(72)));
        invalidate();
    }

    /** modalità «sposta» aperta: si vedono i posti liberi della griglia */
    void setEditing(boolean on) {
        if (editOn == on) return;
        editOn = on;
        invalidate();
    }

    /** riquadro tratteggiato dove si fermerà quello trascinato (null = niente) */
    void setTarget(Rect r) {
        targetOn = r != null;
        if (targetOn) target.set(r);
        invalidate();
    }

    /** il punto (coordinate della griglia) è sulla parte «Rimuovi» del menu? */
    boolean onRemove(float x, float y) {
        if (!menuOn || !frameOn) return false;
        menuRect();
        return x >= menuF.left && x <= menuF.right && y >= menuF.top + dp(84) && y <= menuF.bottom;
    }

    /** il punto è dentro il menu (nome compreso)? */
    boolean onMenu(float x, float y) {
        if (!menuOn || !frameOn) return false;
        menuRect();
        return menuF.contains(x, y);
    }

    /** menu (largo quanto il testo, alto 202) in basso nel riquadro scelto, centrato (dentro lo schermo anche ai bordi) */
    private void menuRect() {
        float mw = menuW, mh = dp(84 + 118);
        float mx = Math.min(Math.max(dp(12), frame.exactCenterX() - mw / 2f), getWidth() - dp(12) - mw);
        float my = frame.bottom - dp(24) - mh;
        menuF.set(mx, my, mx + mw, my + mh);
    }

    /** angoli spessi a «L» arrotondati (come One UI) */
    private void buildCorners() {
        corners.reset();
        float ln = dp(46), r = r26, l = frameF.left, t = frameF.top, rr = frameF.right, b = frameF.bottom;
        // in alto a sinistra
        corners.moveTo(l, t + r + ln);
        corners.lineTo(l, t + r);
        corners.arcTo(l, t, l + 2 * r, t + 2 * r, 180, 90, false);
        corners.lineTo(l + r + ln, t);
        // in alto a destra
        corners.moveTo(rr - r - ln, t);
        corners.lineTo(rr - r, t);
        corners.arcTo(rr - 2 * r, t, rr, t + 2 * r, 270, 90, false);
        corners.lineTo(rr, t + r + ln);
        // in basso a destra
        corners.moveTo(rr, b - r - ln);
        corners.lineTo(rr, b - r);
        corners.arcTo(rr - 2 * r, b - 2 * r, rr, b, 0, 90, false);
        corners.lineTo(rr - r - ln, b);
        // in basso a sinistra
        corners.moveTo(l + r + ln, b);
        corners.lineTo(l + r, b);
        corners.arcTo(l, b - 2 * r, l + 2 * r, b, 90, 90, false);
        corners.lineTo(l, b - r - ln);
    }

    private final boolean[][] freeBusy = new boolean[COLS][2];

    /** posti liberi in «sposta»: ogni mezza cella vuota (il riquadro trascinato, trasparente, lascia libero il suo) */
    private void drawFree(Canvas c) {
        View hidden = null;
        for (int i = 0; i < getChildCount(); i++) if (getChildAt(i).getAlpha() == 0f) hidden = getChildAt(i);
        occupied(hidden, freeBusy);
        for (int col = 0; col < COLS; col++) {
            for (int half = 0; half < 2; half++) {
                if (freeBusy[col][half]) continue;
                cellRect(col, half == 1, 1, HALF, cellR);
                if (targetOn && Rect.intersects(cellR, target)) continue;   // lì c'è già il tratteggio azzurro
                float in = dp(1);   // il contorno da 2 resta tutto dentro la cella
                tmpF.set(cellR.left + in, cellR.top + in, cellR.right - in, cellR.bottom - in);
                c.drawRoundRect(tmpF, r24, r24, freeFillP);
                c.drawRoundRect(tmpF, r24, r24, freeLineP);
            }
        }
    }

    @Override
    protected void dispatchDraw(Canvas c) {
        if (editOn) drawFree(c);   // sotto i riquadri
        super.dispatchDraw(c);
        if (targetOn) {
            tmpF.set(target);
            c.drawRoundRect(tmpF, r30, r30, dashP);
        }
        if (!frameOn) return;
        c.drawRoundRect(frameF, r26, r26, frameP);
        c.drawPath(corners, cornerP);
        if (!chip.isEmpty()) {
            float w = chipTextP.measureText(chip) + dp(36), cx = frameF.centerX(), cy = frameF.centerY() - dp(60);
            tmpF.set(cx - w / 2f, cy - chipH / 2f, cx + w / 2f, cy + chipH / 2f);
            c.drawRoundRect(tmpF, chipH / 2f, chipH / 2f, chipP);
            c.drawText(chip, cx, cy - (chipTextP.ascent() + chipTextP.descent()) / 2f, chipTextP);
        }
        if (!menuOn) return;
        menuRect();
        float th = dp(84), cx = menuF.centerX();
        c.drawRoundRect(menuF, r30, r30, menuP);
        tmpF.set(menuF.left, menuF.top, menuF.right, menuF.top + th);
        c.save();
        c.clipRect(tmpF);
        c.drawRoundRect(menuF, r30, r30, menuTopP);
        c.restore();
        c.drawText(menuTitle, cx, menuF.top + th / 2f - (titleP.ascent() + titleP.descent()) / 2f, titleP);
        // cestino 40 × 40, centro 42 sotto la parte del nome
        float s = dp(40), ix = cx, iy = menuF.top + th + dp(42), w = s * 0.62f;
        c.drawLine(ix - s / 2f, iy - s * 0.36f, ix + s / 2f, iy - s * 0.36f, iconP);
        tmpF.set(ix - s * 0.14f, iy - s * 0.5f, ix + s * 0.14f, iy - s * 0.36f);
        c.drawRoundRect(tmpF, dp(3), dp(3), iconP);
        tmpF.set(ix - w / 2f, iy - s * 0.3f, ix + w / 2f, iy + s * 0.5f);
        c.drawRoundRect(tmpF, dp(6), dp(6), iconP);
        for (int k = -1; k <= 1; k++) c.drawLine(ix + k * w * 0.22f, iy - s * 0.12f, ix + k * w * 0.22f, iy + s * 0.34f, iconP);
        c.drawText(removeText, cx, menuF.top + th + dp(90) - (removeP.ascent() + removeP.descent()) / 2f, removeP);
    }
}
