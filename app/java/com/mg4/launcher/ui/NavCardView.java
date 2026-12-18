package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.CarLocation;
import com.mg4.launcher.svc.ChargeHistory;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.EnergyMonitor;
import com.mg4.launcher.svc.NavGuide;
import com.mg4.launcher.svc.VehicleClient;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Chat T 28/11/2026 (l'utente): riquadro Navigazione della home, 2 colonne × riga intera della griglia (456 × 535), con le
 * indicazioni di MG4Link ({@link NavGuide}). Idea presa da MG4Dash, disegno e codice nostri.
 *
 * <p>Misure scelte dall'utente nella pagina modificabile (28/11 22:24): quadrato blu della freccia 164 (angoli 11),
 * disegno della freccia alto 126 % e centrato nel quadrato col suo ingombro vero, margine 23; scritte metri 76 sp,
 * manovra 26, via 32 su due righe, valori 42, etichette 17. Dall'alto: freccia con metri e manovra accanto (gruppo
 * centrato in larghezza), la via centrata, la barra di avvicinamento, tre colonne centrate (Arrivo con «tra N min»,
 * Alla meta, Batteria all'arrivo: solo il valore, colorato). Spazi uguali fra i blocchi (al massimo 40, fra via e
 * barra la metà), quello che avanza metà sopra e metà sotto. Se una scritta non ci sta si rimpicciolisce fino a un
 * minimo e poi finisce con «…»: niente esce dal riquadro (verifica anti-taglio in {@code layoutActive}).
 *
 * <p>Senza navigazione (nessuna indicazione da 20 s o percorso finito) il riquadro resta al suo posto con una scritta
 * tranquilla. Tocco = apre la proiezione (Android Auto / MG4Link); la pressione lunga è quella della home («sposta»).
 * È dentro la home: non copre mai Android Auto, CarPlay o la retrocamera. In {@code onDraw} non si crea nessun oggetto.
 */
final class NavCardView extends View {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF, LINE = 0x33FFFFFF, TRACK = 0x4DFFFFFF;
    private static final int BLUE = 0xFF1F6BFF, GREEN = 0xFF7CF0B4, AMBER = 0xFFFFB020, RED = 0xFFFF5A5A;
    /** dopo quanto senza indicazioni il riquadro torna «senza percorso» */
    private static final long TICK_MS = 2_000;

    // misure dell'utente (28/11 22:24), in dp/sp (1 = 1 px sulla radio)
    private static final float PAD = 23, BOX = 164, BOX_R = 11, KY = 1.26f, TEXT_GAP = 18, COL_GAP = 14, BAR_H = 6;
    private static final float DIST_SP = 76, ACTION_SP = 26, ROAD_SP = 32, VALUE_SP = 42, LABEL_SP = 17;
    private static final float GAP_MAX = 40, GAP_MIN = 10;
    /** riga di testo alta 1,327 × la grandezza (Roboto) */
    private static final float LINE_H = 1.327f;

    private final Runnable onTap;
    private final VehicleClient vehicle;

    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG), arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headPaint = new Paint(Paint.ANTI_ALIAS_FLAG), ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sidePaint = new Paint(Paint.ANTI_ALIAS_FLAG), barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG), trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint distP = text(Ui.LIGHT, WHITE, false), actionP = text(Ui.REGULAR, SUB, false);
    private final TextPaint roadP = text(Ui.MEDIUM, WHITE, true), exitP = text(Ui.MEDIUM, WHITE, true);
    private final TextPaint idleTitleP = text(Ui.MEDIUM, WHITE, true), idleSubP = text(Ui.REGULAR, SUB, true);
    private final TextPaint idleHintP = text(Ui.REGULAR, DIM, true);
    /** riga «Casa» del riquadro senza percorso (l'utente 18/12) */
    private final TextPaint idleHomeP = text(Ui.MEDIUM, WHITE, true);
    private final TextPaint[] labelP = new TextPaint[3], valueP = new TextPaint[3], subP = new TextPaint[3];
    private final Path arrow = new Path(), head = new Path(), side = new Path(), glyph = new Path();
    /** senza percorso: freccia piena «navigazione» (bordi arrotondati) al posto della freccia sottile */
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG), shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG),
            dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shadow = new Path();
    private float dotX, dotY, dotR, shadowDx, shadowDy;
    /** sfumatura del quadrato senza percorso (creata in layoutIdle, mai in onDraw) */
    private Shader tileShader;
    private final RectF box = new RectF(), ring = new RectF(), bar = new RectF();
    private boolean ringOn, sideOn;
    /** centro del numero dell'uscita (nel quadrato) */
    private float exitX, exitY;

    // testi e posizioni già pronti per onDraw
    private String dist = "", action = "", exitNo = "", idleTitle = "", idleSub = "", idleHint = "", idleHome = "", homeKey = "";
    private final String[] road = {"", ""};
    private final String[] label = new String[3], value = new String[3], sub = new String[3];
    private float distY, actionY, textX, roadY0, roadStep, colTop, colW, labelY, valueY, subY, blockH;
    /**
     * misura del riquadro scelta in «sposta» (29/11, l'utente): 2 colonne piena, 2 colonne mezza, 1 colonna piena;
     * 29/11 02:05 (l'utente): anche 3 e 4 colonne a mezza altezza (WIDE), sotto l'Auto larga uguale
     */
    private static final int FULL = 0, HALF = 1, TALL = 2, WIDE = 3;
    private int mode = FULL;
    private float boxR, colLH, colVH, colPad, colGap, roadX, rowStep;
    /** WIDE: valori a righe (3 colonne, 692) da rowL a rowR; separatore verticale in sepX (0 = niente) */
    private boolean rows;
    private float rowL, rowR, sepX;
    private float idleTitleY, idleSubY, idleHintY, idleHomeY, idleHomeX;
    /** icona della casa a sinistra della riga «Casa» (disegnata, niente risorse) */
    private final Path homeRoof = new Path(), homeBody = new Path();
    private float barFrac;

    // stato
    private String arrowKey = "", shownKey = "";
    private boolean active, attached, idleBuilt;
    private int startDist = -1, lastType = -1, lastExit = -2;
    private String lastRoad = "";

    private final Runnable onData = this::refresh;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            if (attached) postDelayed(this, TICK_MS);
        }
    };

    NavCardView(Context c, VehicleClient vehicle, Runnable onTap) {
        super(c);
        this.vehicle = vehicle;
        this.onTap = onTap;
        for (int i = 0; i < 3; i++) {
            labelP[i] = text(Ui.REGULAR, SUB, true);
            valueP[i] = text(Ui.LIGHT, WHITE, true);
            subP[i] = text(Ui.REGULAR, SUB, true);
            label[i] = value[i] = sub[i] = "";
        }
        setBackground(NewHomeView.glass(c, 30));
        setClipToOutline(true);
        boxPaint.setColor(BLUE);
        arrowPaint.setColor(WHITE);
        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setStrokeJoin(Paint.Join.ROUND);
        headPaint.setColor(WHITE);
        headPaint.setStyle(Paint.Style.FILL);
        glyphPaint.setColor(WHITE);
        glyphPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        glyphPaint.setStrokeJoin(Paint.Join.ROUND);
        shadowPaint.set(glyphPaint);
        shadowPaint.setColor(0xFF0F3CA0);
        dotPaint.setColor(GREEN);
        ringPaint.setColor(0x66FFFFFF);
        ringPaint.setStyle(Paint.Style.STROKE);
        sidePaint.set(arrowPaint);
        sidePaint.setColor(0x80FFFFFF);
        linePaint.setColor(LINE);
        trackPaint.setColor(TRACK);
        barPaint.setColor(GREEN);
        setClickable(true);
        setOnClickListener(v -> {
            if (onTap != null) onTap.run();
        });
        setContentDescription(L.it() ? "Navigazione" : "Navigation");
    }

    private static TextPaint text(Typeface tf, int color, boolean center) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(tf);
        p.setColor(color);
        if (center) p.setTextAlign(Paint.Align.CENTER);
        return p;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private float sp(float v) {
        return v * getResources().getDisplayMetrics().scaledDensity;
    }

    /** riga alta 1,327 × la grandezza, arrotondata in su (come nella pagina modificabile) */
    private float lineH(TextPaint p) {
        return (float) Math.ceil(p.getTextSize() * LINE_H);
    }

    /** linea di base di una scritta centrata in altezza nella sua riga che parte da {@code top} */
    private static float base(TextPaint p, float top, float rowH) {
        return top + rowH / 2f - (p.ascent() + p.descent()) / 2f;
    }

    // ------------------------------------------------------------------ ciclo di vita

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        NavGuide.listen(onData);
        removeCallbacks(tick);
        post(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        NavGuide.unlisten(onData);
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        // la misura si sceglie dalla vista: stretta (220) = 1 colonna, bassa (259) = mezza altezza
        int m = w < dp(330) ? TALL : h < dp(400) ? (w >= dp(600) ? WIDE : HALF) : FULL;
        if (m != mode) Diag.put("navscheda.misura", (m == TALL ? "1 colonna" : m == HALF ? "2 colonne a mezza altezza"
                : m == WIDE ? "larga a mezza altezza" : "2 colonne")
                + " · " + w + " × " + h);
        mode = m;
        arrowKey = "";    // i Path dipendono dal quadrato
        shownKey = "";
        idleBuilt = false;   // le scritte vanno rimisurate per la misura nuova
        refresh();
    }

    // ------------------------------------------------------------------ dati

    /** l'utente 30/11: riquadro Navigazione «spento» = niente indicazioni, resta la scheda tranquilla */
    private boolean guidance = true;

    void setGuidance(boolean on) {
        if (on == guidance) return;
        guidance = on;
        refresh();
    }

    private void refresh() {
        if (getWidth() <= 0 || getHeight() <= 0) return;
        NavGuide.State last = NavGuide.last();
        NavGuide.State s = NavGuide.shown();   // 14/12: tiene la scheda nei messaggi vuoti e nelle pause da fermo
        boolean on = guidance && s != null;
        if (!on) {
            if (active) Diag.put("navscheda.nascosta", last == null ? "nessuna indicazione"
                    : last.active() ? "nessuna indicazione da 120 s" : "navigazione finita");
            active = false;
            startDist = -1;
            String hk = homeLine(true);
            if (!hk.equals(homeKey)) idleBuilt = false;   // distanza o batteria cambiate: si rimisura
            if (!idleBuilt) {
                homeKey = hk;
                layoutIdle();
                idleBuilt = true;
                invalidate();
            }
            return;
        }
        idleBuilt = false;   // alla fine del percorso si rimette la scritta tranquilla
        if (!active) Diag.put("navscheda.mostra", "tipo " + s.type + " · " + s.distM + " m · totale " + s.totalM + " m");
        active = true;
        layoutActive(s);
        invalidate();
    }

    /** senza percorso: quadrato tenue con la freccia dritta, «Navigazione» e due righe, tutto centrato */
    private void layoutIdle() {
        boolean it = L.it();
        float w = getWidth(), h = getHeight(), iw = w - 2 * dp(PAD);
        idleTitle = fit(idleTitleP, it ? "Navigazione" : "Navigation", iw, 32, 24);
        idleSub = fit(idleSubP, it ? "Nessun percorso attivo" : "No active route", iw, 22, 16);
        idleHint = fit(idleHintP, it ? "Tocca per aprire Android Auto" : "Tap to open Android Auto", iw, 17, 13);
        boolean low = mode == HALF || mode == WIDE;
        float b = low ? dp(72) : dp(BOX) * 0.7f, bg = low ? dp(12) : dp(24);
        boxR = dp(BOX_R);
        // riga «Casa»: solo con la posizione di casa e il GPS; se non sta nella larghezza si toglie la batteria
        idleHome = "";
        String full = homeLine(true), shortL = homeLine(false);
        if (!full.isEmpty()) {
            float hs = low ? 18 : 20;   // mezza altezza (259): 18 sp e spazio 4 per lasciare 18 px sotto
            float tw = iw - dp(8) - lineH(idleHomeP) * 0.8f;   // la larghezza dell'icona e dello spazio non è del testo
            idleHome = fit(idleHomeP, full, tw, hs, 14);
            if (idleHome.endsWith("…")) idleHome = fit(idleHomeP, shortL, tw, hs, 14);   // non sta: solo la distanza
        }
        float homeGap = low ? dp(4) : dp(6);
        float homeH = idleHome.isEmpty() ? 0 : homeGap + lineH(idleHomeP);
        float content = b + bg + lineH(idleTitleP) + dp(6) + lineH(idleSubP) + dp(4) + lineH(idleHintP) + homeH;
        float y = Math.max(dp(PAD), (h - content) / 2f);
        box.set((w - b) / 2f, y, (w + b) / 2f, y + b);
        arrowKey = "idle";
        buildGlyph(b);
        y += b + bg;
        idleTitleY = base(idleTitleP, y, lineH(idleTitleP));
        y += lineH(idleTitleP) + dp(6);
        idleSubY = base(idleSubP, y, lineH(idleSubP));
        y += lineH(idleSubP) + dp(4);
        idleHintY = base(idleHintP, y, lineH(idleHintP));
        if (!idleHome.isEmpty()) {
            y += lineH(idleHintP) + homeGap;
            idleHomeY = base(idleHomeP, y, lineH(idleHomeP));
            // icona + spazio 8 + testo, tutto centrato; il quadrato dell'icona è alto 0,8 × la riga, allineato alla riga
            float is = lineH(idleHomeP) * 0.8f, tw2 = idleHomeP.measureText(idleHome);
            float x0 = (w - (is + dp(8) + tw2)) / 2f, y0 = y + (lineH(idleHomeP) - is) / 2f;
            idleHomeX = x0 + is + dp(8) + tw2 / 2f;
            homeRoof.rewind();
            homeRoof.moveTo(x0, y0 + is * 0.5f);
            homeRoof.lineTo(x0 + is * 0.5f, y0 + is * 0.04f);
            homeRoof.lineTo(x0 + is, y0 + is * 0.5f);
            homeRoof.close();
            homeBody.rewind();
            homeBody.setFillType(Path.FillType.EVEN_ODD);
            homeBody.addRect(x0 + is * 0.17f, y0 + is * 0.5f, x0 + is * 0.83f, y0 + is * 0.96f, Path.Direction.CW);
            homeBody.addRect(x0 + is * 0.42f, y0 + is * 0.68f, x0 + is * 0.58f, y0 + is * 0.96f, Path.Direction.CW);   // porta
        }
    }

    /**
     * «Casa ≈ 12 km · arrivo ~45 %»: distanza in linea d'aria dalla posizione di casa che {@link ChargeHistory} ricava
     * dalle ricariche, batteria all'arrivo con lo stesso calcolo della scheda (consumo medio, altrimenti autonomia).
     * Vuota senza casa, senza GPS recente o a meno di 100 m da casa. Solo da refresh (mai da onDraw).
     */
    private String homeLine(boolean withBattery) {
        try {
            double[] h = ChargeHistory.homePos();
            android.location.Location l = CarLocation.last();
            if (h == null || l == null || System.currentTimeMillis() - l.getTime() > 10 * 60_000L) return "";
            double m = ChargeHistory.distanceM(l.getLatitude(), l.getLongitude(), h[0], h[1]);
            if (m < 100) return "";
            boolean it = L.it();
            float km = (float) (m / 1000.0);
            String d = km < 10 ? String.format(java.util.Locale.ROOT, "%.1f", km) : String.valueOf(Math.round(km));
            String out = (it ? "Casa ≈ " : "Home ≈ ") + (it ? d.replace('.', ',') : d) + " km";
            VehicleClient.State v = vehicle != null ? vehicle.last() : null;
            if (withBattery && v != null && v.soc >= 0 && v.soc <= 100) {
                float per100 = consumption(), need = Float.NaN;
                if (!Float.isNaN(per100)) need = km * per100 / ChargeHistory.USABLE_KWH;
                else if (v.rangeKm > 0 && v.soc > 0) need = km * v.soc / v.rangeKm;
                if (!Float.isNaN(need)) out += (it ? " · arrivo ~" : " · arrive ~") + Math.max(0, Math.round(v.soc - need)) + " %";
            }
            return out;
        } catch (RuntimeException e) {
            Diag.error("navscheda.casa", e.toString());
            return "";
        }
    }

    /**
     * Impaginazione con la navigazione attiva. Anti-taglio (456 × 535, area utile 410 × 489): riga della freccia 164,
     * via 2 × 43, barra 6, colonne 23 × 2 + 56 + 6 = 108; in tutto 364, spazi 40 + 40 + 20, sopra e sotto ~35 px liberi.
     * Caso peggiore (rampa a sinistra, 9,9 km, via lunga, «1.235 km»): metri 76 sp (≈ 158 su 228 px), manovra
     * rimpicciolita a ~20 sp, via a 2 righe (poi «…»), valore «1.235 km» rimpicciolito a ~31 sp nella colonna da 127.
     */
    private void layoutActive(NavGuide.State s) {
        boolean it = L.it();
        float w = getWidth(), h = getHeight(), pad = dp(PAD), iw = w - 2 * pad, b = dp(BOX);
        // barra di avvicinamento: piena alla manovra; riparte quando cambia manovra (tipo, uscita o via)
        if (s.type != lastType || s.exitNo != lastExit || !s.road.equals(lastRoad) || startDist < s.distM) startDist = s.distM;
        lastType = s.type;
        lastExit = s.exitNo;
        lastRoad = s.road;
        barFrac = startDist > 0 ? Math.max(0f, Math.min(1f, 1f - s.distM / (float) startDist)) : 1f;
        if (mode == HALF) { layoutHalf(s, it); return; }
        if (mode == WIDE) { layoutWide(s, it); return; }
        if (mode == TALL) { layoutTall(s, it); return; }
        rows = false;
        sepX = 0;
        boxR = dp(BOX_R);
        distP.setTextAlign(Paint.Align.LEFT);
        actionP.setTextAlign(Paint.Align.LEFT);
        roadP.setTextAlign(Paint.Align.CENTER);
        roadX = w / 2f;

        // 1) misure dei blocchi
        float maxTw = iw - b - dp(TEXT_GAP);
        dist = fit(distP, distance(s.distM, it), maxTw, DIST_SP, Math.max(36, DIST_SP * 0.6f));
        action = fit(actionP, actionText(s, it), maxTw, ACTION_SP, Math.max(14, ACTION_SP * 0.7f));
        float textW = Math.max(distP.measureText(dist), actionP.measureText(action));
        float textH = lineH(distP) + dp(2) + lineH(actionP);
        float rowW = b + dp(TEXT_GAP) + textW, rowH = Math.max(b, textH);
        int lines = road(s.road, iw, ROAD_SP, Math.max(16, ROAD_SP * 0.6f));
        float roadH = lines * lineH(roadP);
        colPad = pad;
        colGap = dp(COL_GAP);
        colW = (iw - 2 * colGap) / 3f;
        columns(s, it, colW, LABEL_SP, VALUE_SP, Math.max(22, VALUE_SP * 0.6f), true);
        blockH = colLH * 2 + colVH + dp(6);

        // 2) spazi uguali fra i blocchi (fra via e barra la metà), il resto metà sopra e metà sotto
        float content = rowH + roadH + dp(BAR_H) + blockH, free = h - 2 * pad - content;
        float g = Math.max(dp(GAP_MIN), Math.min(dp(GAP_MAX), free / 2.5f));
        float y0 = Math.max(0, (h - (content + 2 * g + g / 2f)) / 2f);

        // 3) freccia e scritte accanto, gruppo centrato in larghezza
        float rx = Math.round((w - rowW) / 2f), boxTop = Math.round(y0 + (rowH - b) / 2f);
        box.set(rx, boxTop, rx + b, boxTop + b);
        String key = arrowFor(s, b);
        textX = rx + b + dp(TEXT_GAP);
        float ty = Math.round(y0 + (rowH - textH) / 2f);
        distY = base(distP, ty, lineH(distP));
        actionY = base(actionP, ty + lineH(distP) + dp(2), lineH(actionP));
        // 4) via
        roadStep = lineH(roadP);
        float ry = Math.round(y0 + rowH + g);
        roadY0 = base(roadP, ry, roadStep);
        // 5) barra
        float by = Math.round(ry + roadH + g / 2f);
        bar.set(pad, by, w - pad, by + dp(BAR_H));
        // 6) colonne
        colTop = Math.round(by + dp(BAR_H) + g);
        labelY = colTop;
        valueY = colTop + colLH + dp(3);
        subY = valueY + colVH + dp(3);
        logFit(key, lines, free);
    }

    private String arrowFor(NavGuide.State s, float b) {
        String key = s.type + "/" + s.side + "/" + s.angle + "/" + s.exitNo + "/" + s.roundDir;
        if (!key.equals(arrowKey)) {
            arrowKey = key;
            buildArrow(s, b);
        }
        return key;
    }

    private void logFit(String key, int lines, float free) {
        if (!key.equals(shownKey)) {
            shownKey = key;
            if (lines == 0 || road[lines - 1].endsWith("…") || free < 0)
                Diag.put("navscheda.misure", "misura " + mode + " · via " + lines + " righe"
                        + (free < 0 ? ", troppo pieno di " + Math.round(-free) + " px" : ""));
        }
    }

    /**
     * 2 colonne a mezza altezza (456 × 259): quadrato 110 a sinistra, accanto metri 52 sp, manovra 20 e via 22 su una
     * riga; sotto la barra e tre colonne piccole (etichette 14, valori 30). Anti-taglio: riga 127 (70 + 27 + 30),
     * barra 6, colonne 19 + 40 + 2 = 61; spazi da 8 a 24; nel caso peggiore 17 px liberi sopra e sotto.
     */
    private void layoutHalf(NavGuide.State s, boolean it) {
        float w = getWidth(), h = getHeight(), pad = dp(18), iw = w - 2 * pad, b = dp(110), tg = dp(14);
        boxR = dp(9);
        rows = false;
        sepX = 0;
        distP.setTextAlign(Paint.Align.LEFT);
        actionP.setTextAlign(Paint.Align.LEFT);
        roadP.setTextAlign(Paint.Align.LEFT);
        float tw = iw - b - tg;
        dist = fit(distP, distance(s.distM, it), tw, 52, 36);
        action = fit(actionP, actionText(s, it), tw, 20, 14);
        road[0] = fit(roadP, s.road, tw, 22, 16);
        road[1] = "";
        int lines = road[0].isEmpty() ? 0 : 1;
        float textH = lineH(distP) + lineH(actionP) + (lines > 0 ? lineH(roadP) : 0), rowH = Math.max(b, textH);
        colPad = pad;
        colGap = dp(12);
        colW = (iw - 2 * colGap) / 3f;
        columns(s, it, colW, 14, 30, 20, false);
        blockH = colLH + colVH + dp(2);
        float content = rowH + dp(BAR_H) + blockH, free = h - 2 * pad - content;
        float g = Math.max(dp(8), Math.min(dp(24), free / 2f)), y0 = Math.max(0, (h - (content + 2 * g)) / 2f);
        float bt = Math.round(y0 + (rowH - b) / 2f);
        box.set(pad, bt, pad + b, bt + b);
        String key = arrowFor(s, b);
        textX = pad + b + tg;
        float ty = Math.round(y0 + (rowH - textH) / 2f);
        distY = base(distP, ty, lineH(distP));
        ty += lineH(distP);
        actionY = base(actionP, ty, lineH(actionP));
        ty += lineH(actionP);
        roadX = textX;
        roadStep = lineH(roadP);
        roadY0 = base(roadP, ty, roadStep);
        float by = Math.round(y0 + rowH + g);
        bar.set(pad, by, w - pad, by + dp(BAR_H));
        colTop = Math.round(by + dp(BAR_H) + g);
        labelY = colTop;
        valueY = colTop + colLH + dp(2);
        logFit(key, lines, free);
    }

    /**
     * 3 o 4 colonne a mezza altezza (692 × 259 o 928 × 259), 29/11 (l'utente, anteprima «auto-larga»): quadrato 150 a
     * sinistra, accanto metri 56 sp, manovra 20, via 22 su una riga e la barra; a destra, dopo una riga sottile,
     * Arrivo / Alla meta / Batteria: a 692 su tre righe (etichetta 16 a sinistra, valore 28 a destra, larghe 222), a
     * 928 in tre colonne (etichette 17, valori 34, «tra N min» sotto l'arrivo, larghe 470).
     * Anti-taglio (caso peggiore «12,5 km», «Roundabout, 2nd exit», «1.234 km»): parte centrale 170 su 227 di altezza;
     * a 692 metri 194 su 240 px; righe 3 × 38 su 211; «Alla meta» + «1.234 km» 186 su 222; a 928 «1.234 km» 139 su 157.
     */
    private void layoutWide(NavGuide.State s, boolean it) {
        float w = getWidth(), h = getHeight(), pad = dp(20), b = dp(150), tg = dp(22);
        boolean four = w >= dp(800);
        float rw = dp(four ? 470 : 222), rx = w - pad - rw;
        boxR = dp(11);
        distP.setTextAlign(Paint.Align.LEFT);
        actionP.setTextAlign(Paint.Align.LEFT);
        roadP.setTextAlign(Paint.Align.LEFT);
        textX = pad + b + tg;
        float tw = rx - dp(20) - textX;
        dist = fit(distP, distance(s.distM, it), tw, 56, 36);
        action = fit(actionP, actionText(s, it), tw, 20, 14);
        road[0] = fit(roadP, s.road, tw, 22, 16);
        road[1] = "";
        int lines = road[0].isEmpty() ? 0 : 1;
        float textH = lineH(distP) + dp(4) + lineH(actionP) + (lines > 0 ? lineH(roadP) : 0) + dp(14) + dp(BAR_H);
        float free = h - 2 * dp(16) - Math.max(b, textH);
        float bt = Math.round((h - b) / 2f);
        box.set(pad, bt, pad + b, bt + b);
        String key = arrowFor(s, b);
        float ty = Math.round((h - textH) / 2f);
        distY = base(distP, ty, lineH(distP));
        ty += lineH(distP) + dp(4);
        actionY = base(actionP, ty, lineH(actionP));
        ty += lineH(actionP);
        roadX = textX;
        roadStep = lineH(roadP);
        roadY0 = base(roadP, ty, roadStep);
        ty += lines > 0 ? lineH(roadP) : 0;
        float by = Math.round(ty + dp(14));
        bar.set(textX, by, textX + tw, by + dp(BAR_H));
        sepX = rx - dp(10);
        colPad = rx;
        rows = !four;
        if (rows) {   // tre righe, etichetta a sinistra e valore a destra
            columns(s, it, rw * 0.55f, 16, 28, 20, false);
            for (int i = 0; i < 3; i++) {
                label[i] = fit(labelP[i], label[i], rw * 0.42f, 16, 12);
                labelP[i].setTextAlign(Paint.Align.LEFT);
                valueP[i].setTextAlign(Paint.Align.RIGHT);
            }
            rowL = rx;
            rowR = w - pad;
            rowStep = Math.min((h - 2 * dp(24)) / 3f, colVH + dp(28));
            colTop = Math.round((h - 3 * rowStep) / 2f);
        } else {      // tre colonne con «tra N min» sotto l'arrivo
            colGap = dp(12);
            colW = (rw - 2 * colGap) / 3f;
            columns(s, it, colW - dp(8), 17, 34, 22, true);
            blockH = colLH * 2 + colVH + dp(6);
            colTop = Math.round((h - blockH) / 2f);
            labelY = colTop;
            valueY = colTop + colLH + dp(3);
            subY = valueY + colVH + dp(3);
        }
        logFit(key, lines, free);
    }

    /**
     * 1 colonna a piena altezza (220 × 535): tutto in colonna e centrato. Quadrato 132, metri 52 sp, manovra 20, via 24
     * su due righe (fino a 17), barra, poi Arrivo / Alla meta / Batteria su tre righe (etichetta 16 a sinistra, valore
     * 28 a destra). Anti-taglio (area 192 × 507): 132 + 70 + 27 + 64 + 6 + 3 × 38 = 413, spazi da 6 a 22; nel caso
     * peggiore ~30 px liberi sopra e sotto; «Alla meta» + «1.235 km» 67 + 110 su 192.
     */
    private void layoutTall(NavGuide.State s, boolean it) {
        float w = getWidth(), h = getHeight(), pad = dp(14), iw = w - 2 * pad, b = dp(132);
        boxR = dp(10);
        distP.setTextAlign(Paint.Align.CENTER);
        actionP.setTextAlign(Paint.Align.CENTER);
        roadP.setTextAlign(Paint.Align.CENTER);
        dist = fit(distP, distance(s.distM, it), iw, 52, 34);
        action = fit(actionP, actionText(s, it), iw, 20, 14);
        int lines = road(s.road, iw, 24, 17);
        float roadH = lines * lineH(roadP);
        columns(s, it, iw * 0.58f, 16, 28, 18, false);
        for (int i = 0; i < 3; i++) {   // etichetta a sinistra, valore a destra (le colonne diventano righe)
            label[i] = fit(labelP[i], label[i], iw * 0.45f, labelP[i].getTextSize() / getResources().getDisplayMetrics().scaledDensity, 12);
            labelP[i].setTextAlign(Paint.Align.LEFT);
            valueP[i].setTextAlign(Paint.Align.RIGHT);
        }
        rows = true;
        rowL = pad;
        rowR = w - pad;
        sepX = 0;
        rowStep = colVH;
        float content = b + lineH(distP) + lineH(actionP) + roadH + dp(BAR_H) + 3 * rowStep;
        float free = h - 2 * pad - content, g = Math.max(dp(6), Math.min(dp(22), free / 6f));
        float y = Math.max(0, (h - (content + 4 * g)) / 2f);
        box.set(Math.round((w - b) / 2f), Math.round(y), Math.round((w - b) / 2f) + b, Math.round(y) + b);
        String key = arrowFor(s, b);
        y += b + g;
        textX = w / 2f;
        distY = base(distP, y, lineH(distP));
        y += lineH(distP);
        actionY = base(actionP, y, lineH(actionP));
        y += lineH(actionP) + g;
        roadX = w / 2f;
        roadStep = lineH(roadP);
        roadY0 = base(roadP, y, roadStep);
        y += roadH + g;
        bar.set(pad, y, w - pad, y + dp(BAR_H));
        colTop = y + dp(BAR_H) + g;
        colPad = pad;
        logFit(key, lines, free);
    }

    /** via su una o due righe centrate: si rimpicciolisce fino a 19 sp, poi l'ultima riga finisce con «…» */
    private int road(String text, float iw, float size, float min) {
        road[0] = road[1] = "";
        if (text == null || text.isEmpty()) return 0;
        int n;
        while (true) {
            roadP.setTextSize(sp(size));
            n = wrap2(text, iw);
            boolean over = roadP.measureText(road[0]) > iw || (n > 1 && roadP.measureText(road[1]) > iw);
            if (!over || size <= min) break;
            size -= 1;
        }
        for (int i = 0; i < n; i++)
            if (roadP.measureText(road[i]) > iw) road[i] = TextUtils.ellipsize(road[i], roadP, iw, TextUtils.TruncateAt.END).toString();
        return n;
    }

    /** divide le parole su due righe (tutto quello che avanza va nella seconda) */
    private int wrap2(String text, float iw) {
        String[] words = text.trim().split("\\s+");
        StringBuilder l1 = new StringBuilder();
        int i = 0;
        for (; i < words.length; i++) {
            String t = l1.length() == 0 ? words[i] : l1 + " " + words[i];
            if (l1.length() > 0 && roadP.measureText(t) > iw) break;
            l1.setLength(0);
            l1.append(t);
        }
        road[0] = l1.toString();
        if (i >= words.length) return 1;
        StringBuilder l2 = new StringBuilder();
        for (; i < words.length; i++) {
            if (l2.length() > 0) l2.append(' ');
            l2.append(words[i]);
        }
        road[1] = l2.toString();
        return 2;
    }

    private void columns(NavGuide.State s, boolean it, float colW, float labelSp, float valueSp, float vmin, boolean withSub) {
        float lmin = labelSp - (labelSp > 15 ? 4 : 3);
        colLH = (float) Math.ceil(sp(labelSp) * LINE_H);
        colVH = (float) Math.ceil(sp(valueSp) * LINE_H);
        for (int i = 0; i < 3; i++) {
            labelP[i].setTextAlign(Paint.Align.CENTER);
            valueP[i].setTextAlign(Paint.Align.CENTER);
        }
        // 1) ora di arrivo
        label[0] = fit(labelP[0], it ? "Arrivo" : "Arrival", colW, labelSp, lmin);
        String eta = s.eta;
        if (eta.isEmpty() && s.totalS >= 0)
            eta = new SimpleDateFormat("HH:mm", Locale.ITALY).format(new Date(System.currentTimeMillis() + s.totalS * 1000));
        value[0] = fit(valueP[0], eta.isEmpty() ? "—" : eta, colW, valueSp, vmin);
        sub[0] = withSub ? fit(subP[0], s.totalS >= 0 ? (it ? "tra " : "in ") + duration(s.totalS) : "", colW, labelSp, lmin) : "";
        // 2) km alla meta
        label[1] = fit(labelP[1], it ? "Alla meta" : "To go", colW, labelSp, lmin);
        value[1] = fit(valueP[1], distance(s.totalM, it), colW, valueSp, vmin);
        sub[1] = "";
        // 3) batteria all'arrivo: % di adesso meno i km rimasti per il consumo medio
        label[2] = fit(labelP[2], it ? "Batteria" : "Battery", colW, labelSp, lmin);
        VehicleClient.State v = vehicle != null ? vehicle.last() : null;
        float soc = v != null ? v.soc : -1;
        int color = WHITE;
        String val = "—", note = "";
        if (soc >= 0 && soc <= 100 && s.totalM >= 0) {
            float km = s.totalM / 1000f, need = Float.NaN;
            float per100 = consumption();
            if (!Float.isNaN(per100)) need = km * per100 / ChargeHistory.USABLE_KWH;            // % di batteria
            else if (v.rangeKm > 0 && soc > 0) need = km * soc / v.rangeKm;                     // dall'autonomia dell'auto
            if (!Float.isNaN(need)) {
                int at = Math.round(soc - need);
                color = at >= 20 ? GREEN : at >= 10 ? AMBER : RED;
                val = Math.max(0, at) + " %";
                // l'utente 28/11: niente «ora %» né «non basta» (inutile): basta il colore, rosso sotto il 10 %
            }
        }
        valueP[2].setColor(color);
        value[2] = fit(valueP[2], val, colW, valueSp, vmin);
        subP[2].setColor(color == RED ? RED : SUB);
        sub[2] = fit(subP[2], note, colW, labelSp, lmin);
    }

    /** consumo medio in kWh/100 km (dati della Chat E, solo letti): dall'ultima ricarica, dall'avvio, dell'anno */
    static float consumption() {   // anche per ClusterNavView
        try {
            for (int p : new int[]{EnergyMonitor.P_CHARGE, EnergyMonitor.P_START, EnergyMonitor.P_YEAR}) {
                float c = EnergyMonitor.totals(p).per100();
                if (!Float.isNaN(c)) return c;
            }
        } catch (RuntimeException e) {
            Diag.error("navscheda.consumo", e.toString());
        }
        return Float.NaN;
    }

    /**
     * Rimpicciolisce la scritta fino a {@code minSp} perché stia in {@code maxW}; se non basta la accorcia con «…».
     * Solo da refresh (mai da onDraw).
     */
    private String fit(TextPaint p, String s, float maxW, float sizeSp, float minSp) {
        if (s == null) s = "";
        float size = sizeSp;
        p.setTextSize(sp(size));
        while (size > minSp && p.measureText(s) > maxW) {
            size -= 1;
            p.setTextSize(sp(size));
        }
        if (p.measureText(s) > maxW) s = TextUtils.ellipsize(s, p, maxW, TextUtils.TruncateAt.END).toString();
        return s;
    }

    static String distance(int m, boolean it) {   // anche per ClusterNavView
        if (m < 0) return "—";
        Locale loc = it ? Locale.ITALY : Locale.UK;
        if (m < 1000) {
            int r = m < 100 ? Math.round(m / 5f) * 5 : Math.round(m / 10f) * 10;
            if (r >= 1000) return String.format(loc, "%.1f km", 1.0f);
            return r + " m";
        }
        if (m < 10_000) return String.format(loc, "%.1f km", m / 1000f);
        return String.format(loc, "%,d km", Math.round(m / 1000f));
    }

    private static String duration(long sec) {
        long min = Math.max(1, Math.round(sec / 60.0));
        if (min < 60) return min + " min";
        return (min / 60) + " h " + (min % 60) + " min";
    }

    private static String actionText(NavGuide.State s, boolean it) {
        boolean left = s.side == 1, right = s.side == 2;
        String dir = left ? (it ? " a sinistra" : " left") : right ? (it ? " a destra" : " right") : "";
        switch (s.type) {
            case 1: return it ? "Parti" : "Start";
            case 2: return it ? "Prosegui" : "Continue";
            case 3: return dir.isEmpty() ? (it ? "Svolta leggera" : "Slight turn") : (it ? "Leggermente" : "Slight") + dir;
            case 4: return (it ? "Svolta" : "Turn") + dir;
            case 5: return (it ? "Svolta stretta" : "Sharp turn") + dir;
            case 6: return it ? "Inversione a U" : "U-turn";
            case 7: return (it ? "Prendi la rampa" : "Take the ramp") + dir;
            case 8: return (it ? "Esci" : "Exit") + dir;
            case 9: return left ? (it ? "Tieni la sinistra" : "Keep left") : right ? (it ? "Tieni la destra" : "Keep right")
                    : (it ? "Al bivio" : "At the fork");
            case 10: return it ? "Immettiti" : "Merge";
            case 11: case 12: case 13:
                if (s.exitNo > 0) return it ? "Rotonda, " + s.exitNo + "ª uscita" : "Roundabout, " + ordinal(s.exitNo) + " exit";
                return s.type == 12 ? (it ? "Esci dalla rotonda" : "Exit the roundabout") : (it ? "Rotonda" : "Roundabout");
            case 14: return it ? "Dritto" : "Go straight";
            case 16: case 17: return it ? "Traghetto" : "Ferry";
            case 19: return it ? "Destinazione" : "Destination";
            default: return s.action;
        }
    }

    private static String ordinal(int n) {
        int t = n % 100;
        if (t >= 11 && t <= 13) return n + "th";
        switch (n % 10) {
            case 1: return n + "st";
            case 2: return n + "nd";
            case 3: return n + "rd";
            default: return n + "th";
        }
    }

    // ------------------------------------------------------------------ freccia

    // ingombro del disegno (px nel quadrato) per centrarlo
    private float bx0, by0, bx1, by1, unit;

    private void grow(float x, float y, float pad) {
        bx0 = Math.min(bx0, x * unit - pad);
        by0 = Math.min(by0, y * unit - pad);
        bx1 = Math.max(bx1, x * unit + pad);
        by1 = Math.max(by1, y * unit + pad);
    }

    private void moveTo(float x, float y) {
        arrow.moveTo(x * unit, y * unit);
        grow(x, y, arrowPaint.getStrokeWidth() / 2f);
    }

    private void lineTo(float x, float y) {
        arrow.lineTo(x * unit, y * unit);
        grow(x, y, arrowPaint.getStrokeWidth() / 2f);
    }

    /**
     * Icona senza percorso: punta di navigazione piena (punta in alto, tacca dietro), spigoli arrotondati dal bordo,
     * alta il 66 % del quadrato e larga il 58 %: riempie il quadrato molto più della vecchia freccia sottile.
     * Solo da layoutIdle (mai da onDraw).
     */
    private void buildGlyph(float b) {
        glyph.reset();
        shadow.reset();
        float r = 0.04f * b;   // metà spessore del bordo che arrotonda gli spigoli (già dentro l'ingombro)
        float top = 0.25f * b + r, bot = 0.86f * b - r, cx = 0.5f * b, hw = 0.265f * b - r;
        glyph.moveTo(cx, top);
        glyph.lineTo(cx + hw, bot);
        glyph.lineTo(cx, top + (bot - top) * 0.74f);
        glyph.lineTo(cx - hw, bot);
        glyph.close();
        shadowDx = 0.018f * b;
        shadowDy = 0.026f * b;   // ombra morbida in basso a destra, dentro il quadrato (bot + 3 px + r < b)
        glyphPaint.setStrokeWidth(2 * r);
        shadowPaint.setStrokeWidth(2 * r);
        dotX = cx;
        dotY = 0.145f * b;
        dotR = 0.04f * b;
        tileShader = new LinearGradient(box.left, box.top, box.right, box.bottom, 0xFF3282FF, 0xFF285FD7, Shader.TileMode.CLAMP);
    }

    /**
     * Disegno della manovra nei Path, in coordinate del quadrato (0..b), poi spostato perché il suo ingombro vero
     * (spessore del tratto compreso) stia al centro del quadrato. Solo quando cambia la manovra. {@code s} null = dritto.
     */
    private void buildArrow(NavGuide.State s, float b) {
        arrow.reset();
        head.reset();
        side.reset();
        ringOn = sideOn = false;
        exitNo = "";
        unit = b;
        exitX = exitY = 0;
        bx0 = by0 = Float.MAX_VALUE;
        bx1 = by1 = -Float.MAX_VALUE;
        arrowPaint.setStrokeWidth(0.10f * b);
        int type = s == null ? 14 : s.type;
        int sign = s == null ? 0 : s.side == 1 ? -1 : s.side == 2 ? 1 : 0;
        switch (type) {
            case 3: case 7: case 8: case 9: turn(45 * sign); break;
            case 4: turn(90 * sign); break;
            case 5: turn(135 * sign); break;
            case 6: uTurn(s.side != 2); break;
            case 10:
                turn(0);
                sideOn = true;
                int from = sign == 0 ? -1 : -sign;   // la corsia che si unisce arriva dall'altro lato
                float sx = 0.5f + from * 0.30f;
                side.moveTo(sx * b, 0.86f * b);
                side.quadTo(sx * b, 0.62f * b, 0.5f * b, 0.52f * b);
                grow(sx, 0.86f, 0.035f * b);
                break;
            case 11: case 12: case 13: roundabout(s); break;
            case 19: flag(); break;
            default: turn(0);
        }
        float ox = b / 2f - (bx0 + bx1) / 2f, oy = b / 2f - (by0 + by1) / 2f;
        arrow.offset(ox, oy);
        head.offset(ox, oy);
        side.offset(ox, oy);
        ring.offset(ox, oy);
        exitX += ox;
        exitY += oy;
    }

    /** svolta di {@code deg} gradi dalla direzione di marcia (+ destra, − sinistra, 0 dritto); gambo alto {@link #KY} */
    private void turn(int deg) {
        float yb = 0.93f;
        if (deg == 0) {
            float top = yb - 0.52f * KY;
            moveTo(0.5f, yb);
            lineTo(0.5f, top);
            arrowHead(0.5f, top, 0f, -1f, 0.15f, 0.13f);
            return;
        }
        int a = Math.abs(deg), sg = deg > 0 ? 1 : -1;
        float stem = (a == 45 ? 0.36f : a == 90 ? 0.34f : 0.28f) * KY;
        float px = 0.5f - sg * (a >= 90 ? 0.10f : 0.06f), py = yb - stem;
        double r = Math.toRadians(deg);
        float dx = (float) Math.sin(r), dy = (float) -Math.cos(r), len = a == 45 ? 0.26f * KY : 0.26f;
        moveTo(px, yb);
        lineTo(px, py);
        lineTo(px + dx * len, py + dy * len);
        arrowHead(px + dx * len, py + dy * len, dx, dy, 0.15f, 0.13f);
    }

    /** inversione a U (in Italia verso sinistra; a destra se l'indicazione lo dice) */
    private void uTurn(boolean left) {
        float m = left ? 1 : -1;   // specchio
        float sx = 0.5f + m * 0.14f, ex = 0.5f - m * 0.18f, cx = (sx + ex) / 2f, rad = Math.abs(sx - ex) / 2f;
        float yb = 0.93f, ctr = yb - 0.42f * KY, ey = ctr + 0.18f * KY;
        moveTo(sx, yb);
        lineTo(sx, ctr);
        ring.set((cx - rad) * unit, (ctr - rad) * unit, (cx + rad) * unit, (ctr + rad) * unit);
        arrow.arcTo(ring, left ? 0 : 180, left ? -180 : 180, false);
        for (int i = 0; i <= 12; i++) {   // solo per l'ingombro
            double an = Math.toRadians((left ? 0 : 180) + (left ? -180 : 180) * i / 12.0);
            grow(cx + rad * (float) Math.cos(an), ctr + rad * (float) Math.sin(an), arrowPaint.getStrokeWidth() / 2f);
        }
        lineTo(ex, ey);
        arrowHead(ex, ey, 0f, 1f, 0.15f, 0.13f);
    }

    /**
     * Rotonda: anello tenue, ingresso dal basso, tratto pieno lungo l'anello fino all'uscita e freccia verso fuori.
     * {@code turn_angle} è l'angolo dell'uscita misurato dall'entrata nel senso di marcia (Italia: antiorario;
     * {@code roundabout_direction} 1 = orario). Uscita sconosciuta = dritto. Numero dell'uscita al centro.
     */
    private void roundabout(NavGuide.State s) {
        float b = unit;
        arrowPaint.setStrokeWidth(0.085f * b);
        ringPaint.setStrokeWidth(0.05f * b);
        ringOn = true;
        float cx = 0.5f, cy = 0.46f, r = 0.17f;
        ring.set((cx - r) * b, (cy - r) * b, (cx + r) * b, (cy + r) * b);
        grow(cx - r, cy - r, 0.025f * b);
        grow(cx + r, cy + r, 0.025f * b);
        int theta = s.angle > 0 && s.angle < 360 ? s.angle : 180;
        boolean cw = s.roundDir == 1;
        float exitDeg = cw ? 90 + theta : 90 - theta;   // angolo del Canvas (0 = destra, 90 = giù)
        moveTo(cx, 0.90f);
        lineTo(cx, cy + r);
        arrow.arcTo(ring, 90, cw ? theta : -theta, false);
        double e = Math.toRadians(exitDeg);
        float dx = (float) Math.cos(e), dy = (float) Math.sin(e), out = 0.08f;
        float ex = cx + dx * (r + out), ey = cy + dy * (r + out);
        lineTo(ex, ey);
        arrowHead(ex, ey, dx, dy, 0.13f, 0.11f);
        exitX = cx * b;
        exitY = cy * b;
        if (s.exitNo > 0) {
            exitNo = String.valueOf(s.exitNo);
            exitP.setTextSize(0.17f * b);
        }
    }

    private void flag() {
        float b = unit;
        arrowPaint.setStrokeWidth(0.07f * b);
        moveTo(0.36f, 0.84f);
        lineTo(0.36f, 0.16f);
        head.moveTo(0.36f * b, 0.17f * b);
        head.lineTo(0.74f * b, 0.29f * b);
        head.lineTo(0.36f * b, 0.42f * b);
        head.close();
        grow(0.74f, 0.29f, 0);
    }

    /** punta piena: base centrata in (x, y), verso (dx, dy), lunga {@code len}, larga 2×{@code half} (frazioni del quadrato) */
    private void arrowHead(float x, float y, float dx, float dy, float len, float half) {
        float px = -dy, py = dx, b = unit;
        head.moveTo((x + dx * len) * b, (y + dy * len) * b);
        head.lineTo((x + px * half) * b, (y + py * half) * b);
        head.lineTo((x - px * half) * b, (y - py * half) * b);
        head.close();
        grow(x + dx * len, y + dy * len, 0);
        grow(x + px * half, y + py * half, 0);
        grow(x - px * half, y - py * half, 0);
    }

    // ------------------------------------------------------------------ disegno

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        boxPaint.setColor(BLUE);
        boxPaint.setShader(active ? null : tileShader);
        c.drawRoundRect(box, boxR, boxR, boxPaint);
        int save = c.save();
        c.translate(box.left, box.top);
        if (!active) {
            c.translate(shadowDx, shadowDy);
            c.drawPath(glyph, shadowPaint);
            c.translate(-shadowDx, -shadowDy);
            c.drawPath(glyph, glyphPaint);
            c.drawCircle(dotX, dotY, dotR, dotPaint);
            c.restoreToCount(save);
            c.drawText(idleTitle, w / 2f, idleTitleY, idleTitleP);
            c.drawText(idleSub, w / 2f, idleSubY, idleSubP);
            c.drawText(idleHint, w / 2f, idleHintY, idleHintP);
            if (!idleHome.isEmpty()) {
                c.drawText(idleHome, idleHomeX, idleHomeY, idleHomeP);
                c.drawPath(homeRoof, headPaint);
                c.drawPath(homeBody, headPaint);
            }
            return;
        }
        if (ringOn) c.drawOval(ring, ringPaint);
        if (sideOn) {
            sidePaint.setStrokeWidth(arrowPaint.getStrokeWidth() * 0.7f);
            c.drawPath(side, sidePaint);
        }
        c.drawPath(arrow, arrowPaint);
        c.drawPath(head, headPaint);
        if (!exitNo.isEmpty()) c.drawText(exitNo, exitX, exitY - (exitP.ascent() + exitP.descent()) / 2f, exitP);
        c.restoreToCount(save);

        // metri e manovra accanto al quadrato
        c.drawText(dist, textX, distY, distP);
        c.drawText(action, textX, actionY, actionP);
        // via (centrata, o accanto alla freccia a mezza altezza)
        for (int i = 0; i < 2; i++) if (!road[i].isEmpty()) c.drawText(road[i], roadX, roadY0 + i * roadStep, roadP);
        // barra di avvicinamento alla manovra
        float r = bar.height() / 2f;
        c.drawRoundRect(bar, r, r, trackPaint);
        if (barFrac > 0) {
            float right = bar.right;
            bar.right = bar.left + Math.max(bar.height(), bar.width() * barFrac);
            c.drawRoundRect(bar, r, r, barPaint);
            bar.right = right;
        }
        if (sepX > 0) c.drawRect(sepX, dp(30), sepX + dp(1), getHeight() - dp(30), linePaint);   // larga: riga fra testo e valori
        if (rows) {   // una colonna (o larga 692): tre righe, etichetta a sinistra e valore a destra
            for (int i = 0; i < 3; i++) {
                float y = colTop + i * rowStep;
                c.drawText(label[i], rowL, base(labelP[i], y, rowStep), labelP[i]);
                c.drawText(value[i], rowR, base(valueP[i], y, rowStep), valueP[i]);
                if (i < 2) c.drawRect(rowL, y + rowStep - dp(1), rowR, y + rowStep, linePaint);
            }
            return;
        }
        // tre colonne centrate
        float pad = colPad, gap = colGap, lh = colLH, vh = colVH;
        for (int i = 0; i < 3; i++) {
            float x = pad + i * (colW + gap), cx = x + colW / 2f;
            c.drawText(label[i], cx, base(labelP[i], labelY, lh), labelP[i]);
            c.drawText(value[i], cx, base(valueP[i], valueY, vh), valueP[i]);
            if (!sub[i].isEmpty()) c.drawText(sub[i], cx, base(subP[i], subY, lh), subP[i]);
            if (i > 0) {
                float lx = x - gap / 2f;
                c.drawRect(lx, colTop + dp(6), lx + dp(1), colTop + blockH - dp(6), linePaint);
            }
        }
    }
}
