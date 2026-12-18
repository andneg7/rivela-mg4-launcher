package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.CarLocation;
import com.mg4.launcher.svc.ChargeHistory;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.NavGuide;
import com.mg4.launcher.svc.VehicleClient;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chat T 28/11/2026 (l'utente, «idea 3»): indicazioni di navigazione nel riquadro Android del quadro strumenti, disegnate
 * dal launcher al posto della pagina MG (che mostra solo freccia, metri e via). La finestra la mette {@code svc/ClusterNav}.
 *
 * <p>Dall'alto: freccia grande della manovra (nelle rotonde il numero dell'uscita al centro dell'anello, come chiesto da
 * l'utente), metri alla manovra in grande, la via, una riga con ora di arrivo · km alla meta · batteria prevista all'arrivo.
 *
 * <p>Misure in pixel del riquadro, non in dp: il riquadro del quadro è sempre 260 × 260 px (misura dell'app SAIC del quadro,
 * schermo n. 1 800 × 480) qualunque sia la densità dichiarata da quello schermo. Tutto è calcolato in frazioni del lato,
 * così resta dentro anche se il lato cambia. Margine libero di almeno {@link #MARGIN} px su ogni bordo; le scritte si
 * rimpiccioliscono o si accorciano con «…» se non ci stanno. Le scritte e i disegni si preparano in {@link #show}, in
 * {@code onDraw} non si crea nessun oggetto.
 */
public final class ClusterNavView extends View {
    private static final int BG = 0xFF0C0C0C, WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, RING = 0x55FFFFFF;
    private static final int GREEN = 0xFF7CF0B4, AMBER = 0xFFFFB020, RED = 0xFFFF5A5A;
    /** lato di riferimento dei numeri qui sotto (px) */
    private static final float REF = 260f;
    private static final float MARGIN = 12, ARROW_W = 11, DIST_SIZE = 40, ROAD_SIZE = 20, INFO_SIZE = 17;
    /** riga di base delle tre scritte (dall'alto, px su 260) */
    private static final float DIST_BASE = 188, ROAD_BASE = 218, INFO_BASE = 244;
    /** rotonda: centro, raggio, gambo d'ingresso, tratto d'uscita e punta */
    private static final float RB_CX = 130, RB_CY = 74, RB_R = 32, RB_STEM = 34, RB_OUT = 12, RB_HEAD = 16;
    /** colonna del cartello: larghezza, numero della strada (y, altezza), simbolo (y, altezza/larghezza) */
    private static final float SIGN_W = 64, SHIELD_Y = 14, SHIELD_H = 52, SYM_Y = 70, SYM_RATIO = 498f / 512f;
    private static final int SIGN_GREEN = 0xFF007A3D, SIGN_GREEN_DARK = 0xFF006E3C, SIGN_BLUE = 0xFF00529B, DARK = 0xFF5A5A5A;

    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG), headPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG), greyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hatchBg = new Paint(Paint.ANTI_ALIAS_FLAG), stripePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint darkPaint = new Paint(Paint.ANTI_ALIAS_FLAG), bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG), shieldOutP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shieldInP = new Paint(Paint.ANTI_ALIAS_FLAG), bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint numP = text(Typeface.DEFAULT_BOLD, WHITE);
    private final Path grey = new Path(), hatch = new Path(), fill = new Path(), holes = new Path(), darkFill = new Path();
    private final Path waves = new Path(), shieldOut = new Path(), shieldMid = new Path(), shieldIn = new Path();
    private final RectF tmp = new RectF(), symRect = new RectF();
    private final float[] stripes = new float[4 * 64];
    private final Bitmap symMotorway, symMainRoad;
    private int stripeCount;
    private boolean hatchOn, sideCol;
    private char roadCls;
    private String roadNum = "", lastMotorway = "";
    private float numX, numY;
    private final TextPaint distP = text(Typeface.DEFAULT_BOLD, WHITE), roadP = text(Ui.REGULAR, SUB);
    private final TextPaint infoP = text(Typeface.DEFAULT_BOLD, GREEN), battP = text(Typeface.DEFAULT_BOLD, GREEN);
    private final TextPaint exitP = text(Typeface.DEFAULT_BOLD, WHITE);
    private final Path arrow = new Path(), head = new Path();
    private final RectF ring = new RectF();
    private boolean ringOn;
    private String dist = "", road = "", info = "", batt = "", exitNo = "", arrowKey = "";
    private float k = 1f, infoX, battX;

    public ClusterNavView(Context c) {
        super(c);
        arrowPaint.setColor(WHITE);
        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setStrokeCap(Paint.Cap.BUTT);
        arrowPaint.setStrokeJoin(Paint.Join.ROUND);
        headPaint.setColor(WHITE);
        headPaint.setStyle(Paint.Style.FILL);
        ringPaint.setColor(RING);
        ringPaint.setStyle(Paint.Style.STROKE);
        distP.setTextAlign(Paint.Align.CENTER);
        roadP.setTextAlign(Paint.Align.CENTER);
        exitP.setTextAlign(Paint.Align.CENTER);
        numP.setTextAlign(Paint.Align.CENTER);
        greyPaint.setColor(RING);
        greyPaint.setStyle(Paint.Style.STROKE);
        greyPaint.setStrokeCap(Paint.Cap.ROUND);
        stripePaint.setColor(WHITE);
        darkPaint.setColor(DARK);
        bgPaint.setColor(BG);
        wavePaint.setColor(WHITE);
        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeCap(Paint.Cap.ROUND);
        shieldOutP.setColor(SIGN_GREEN_DARK);
        symMotorway = BitmapFactory.decodeResource(c.getResources(), R.drawable.quadro_autostrada);
        symMainRoad = BitmapFactory.decodeResource(c.getResources(), R.drawable.quadro_superstrada);
        setBackgroundColor(BG);   // copre la pagina MG che resta sotto
    }

    private static TextPaint text(Typeface tf, int color) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(tf);
        p.setColor(color);
        return p;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        arrowKey = "";   // i disegni dipendono dal lato
    }

    /** px di un numero pensato per il lato di 260 */
    private float px(float v) {
        return v * k;
    }

    /** nuova indicazione (thread principale): prepara scritte e freccia, poi ridisegna */
    public void show(NavGuide.State s) {
        int side = Math.min(getWidth(), getHeight());
        if (s == null || side <= 0) return;
        k = side / REF;
        boolean it = L.it();
        String before = roadCls + roadNum;
        roadClass(s);
        if (!before.equals(roadCls + roadNum))
            Diag.put("quadro.classe", (roadCls == 0 ? "nessuna" : roadCls + " " + roadNum) + " da «" + s.road + "», tipo " + s.type);
        String key = side + "/" + roadCls + roadNum + "/" + s.type + "/" + s.side + "/" + s.angle + "/" + s.exitNo + "/" + s.roundDir;
        if (!key.equals(arrowKey)) {
            arrowKey = key;
            buildArrow(s);
        }
        float maxW = side - 2 * px(MARGIN);
        dist = fit(distP, distance(s.distM, it), maxW, DIST_SIZE, 28);
        road = fit(roadP, s.road, maxW, ROAD_SIZE, 16);
        // riga in basso: arrivo · km · batteria (la batteria nel colore del livello)
        String eta = s.eta.isEmpty() && s.totalS > 0
                ? new SimpleDateFormat("HH:mm", Locale.ITALY).format(new Date(System.currentTimeMillis() + s.totalS * 1000))
                : s.eta;
        String km = s.totalM >= 0 ? distance(s.totalM, it) : "";
        StringBuilder b = new StringBuilder(eta);
        if (!km.isEmpty()) b.append(b.length() > 0 ? " · " : "").append(km);
        int soc = arrivalSoc(s);
        batt = soc == Integer.MIN_VALUE ? "" : Math.max(0, soc) + " %";
        String sep = batt.isEmpty() || b.length() == 0 ? "" : " · ";
        info = b.append(sep).toString();
        int color = soc >= 20 || soc == Integer.MIN_VALUE ? GREEN : soc >= 10 ? AMBER : RED;
        battP.setColor(color);
        // la riga intera deve stare: si rimpicciolisce insieme, al limite si toglie la batteria
        float size = INFO_SIZE;
        infoP.setTextSize(px(size));
        battP.setTextSize(px(size));
        while (size > 13 && infoP.measureText(info) + battP.measureText(batt) > maxW) {
            size -= 1;
            infoP.setTextSize(px(size));
            battP.setTextSize(px(size));
        }
        if (infoP.measureText(info) + battP.measureText(batt) > maxW) {
            batt = "";
            info = fitAt(infoP, b.toString().replaceAll(" · $", ""), maxW);
        }
        float total = infoP.measureText(info) + battP.measureText(batt);
        infoX = (side - total) / 2f;
        battX = infoX + infoP.measureText(info);
        invalidate();
    }

    /** batteria prevista all'arrivo (stesso calcolo della scheda della home); MIN_VALUE se non si sa */
    private static int arrivalSoc(NavGuide.State s) {
        VehicleClient vc = VehicleClient.instance;
        VehicleClient.State v = vc != null ? vc.last() : null;
        if (v == null || v.soc < 0 || v.soc > 100 || s.totalM < 0) return Integer.MIN_VALUE;
        float km = s.totalM / 1000f, per100 = NavCardView.consumption(), need = Float.NaN;
        if (!Float.isNaN(per100)) need = km * per100 / ChargeHistory.USABLE_KWH;
        else if (v.rangeKm > 0 && v.soc > 0) need = km * v.soc / v.rangeKm;
        return Float.isNaN(need) ? Integer.MIN_VALUE : Math.round(v.soc - need);
    }

    /** rimpicciolisce fino a {@code minSize} (px su 260), poi accorcia con «…» */
    private String fit(TextPaint p, String s, float maxW, float size, float minSize) {
        if (s == null) s = "";
        p.setTextSize(px(size));
        while (size > minSize && p.measureText(s) > maxW) {
            size -= 1;
            p.setTextSize(px(size));
        }
        return fitAt(p, s, maxW);
    }

    private static String fitAt(TextPaint p, String s, float maxW) {
        return p.measureText(s) > maxW ? TextUtils.ellipsize(s, p, maxW, TextUtils.TruncateAt.END).toString() : s;
    }

    /** metri come la scheda della home: 5 o 10 m sotto il km, un decimale fino a 10 km, poi interi */
    private static String distance(int m, boolean it) {
        return NavCardView.distance(m, it);
    }

    // ------------------------------------------------------------------ freccia

    /** codici di Android Auto per le manovre in autostrada: rampa, uscita, bivio, immissione */
    private static final int T_RAMP = 7, T_EXIT = 8, T_FORK = 9, T_MERGE = 10;
    private static final Pattern MOTORWAY = Pattern.compile("\\bA ?(\\d{1,2})(?:dir|bis|var)?\\b");   // anche «A26dir» (MG4Link sull'A26, 29/11)
    private static final Pattern MAIN_ROAD = Pattern.compile("\\b(SS|SR) ?(\\d{1,3})(?:dir|bis|ter|var)?\\b");
    /** provinciali: nessun cartello (l'utente 29/11), ma non devono finire tra le «E» */
    private static final Pattern PROVINCIAL = Pattern.compile("\\bSP ?\\d{1,3}");
    /** strade europee: in Italia quasi sempre su un'autostrada (Maps sull'A8 scrive solo «E62», 29/11) */
    private static final Pattern EURO_ROAD = Pattern.compile("\\bE ?(\\d{1,3})\\b");

    /**
     * Classe della strada dal nome (MG4Link non la manda): «A8…» o «E62» autostrada, «SS33…» statale/superstrada. All'uscita
     * Maps può scrivere solo «Uscita …»: vale l'ultima autostrada vista nel viaggio. Da verificare col primo log in
     * autostrada ({@code quadro.classe}).
     */
    private void roadClass(NavGuide.State s) {
        String r = s.road == null ? "" : s.road;
        Matcher m = MOTORWAY.matcher(r);
        if (m.find()) {
            lastMotorway = "A" + m.group(1);
            roadCls = 'A';
            roadNum = lastMotorway;
            return;
        }
        m = MAIN_ROAD.matcher(r);
        if (m.find()) {
            roadCls = 'S';
            roadNum = m.group(1) + m.group(2);
            return;
        }
        // dopo le statali: «SS33 E62» (Sempione) resta superstrada, «E62» da sola è autostrada (tranne i tratti in EuroRoads)
        // provinciali senza cartello: la «E» non conta, resta solo la regola dell'uscita qui sotto
        m = EURO_ROAD.matcher(r);
        if (!PROVINCIAL.matcher(r).find() && m.find()) {
            // le «E» miste (es. E45 a Perugia, E62 sul Sempione): tratto dalla posizione, vedi EuroRoads
            if (EuroRoads.classify(Integer.parseInt(m.group(1)), CarLocation.last()) == EuroRoads.MAIN_ROAD) {
                roadCls = 'S';
                roadNum = "E" + m.group(1);
                return;
            }
            lastMotorway = "E" + m.group(1);
            roadCls = 'A';
            roadNum = lastMotorway;
            return;
        }
        // l'utente 14/12 (svincolo di Castelletto Ticino): all'uscita il cartello «A26» era sbagliato, la strada che si
        // lascia non è quella dell'indicazione. All'uscita niente cartello (lastMotorway resta per le altre regole).
        roadCls = 0;
        roadNum = "";
    }

    private void buildArrow(NavGuide.State s) {
        arrow.reset();
        head.reset();
        grey.reset();
        hatch.reset();
        fill.reset();
        holes.reset();
        darkFill.reset();
        waves.reset();
        shieldOut.reset();
        shieldMid.reset();
        shieldIn.reset();
        ringOn = false;
        hatchOn = false;
        exitNo = "";
        arrowPaint.setStrokeWidth(px(ARROW_W));
        greyPaint.setStrokeWidth(px(ARROW_W));
        ringPaint.setStrokeWidth(px(ARROW_W));
        wavePaint.setStrokeWidth(px(4));
        stripePaint.setStrokeWidth(px(4));
        boolean highway = s.type >= T_RAMP && s.type <= T_MERGE;
        sideCol = highway && roadCls != 0;
        float ox = sideCol ? 92 : 130;   // con la colonna del cartello il disegno va a sinistra
        int sg = s.side == 1 ? -1 : 1;
        switch (s.type) {
            case 3: turn(ox, 45, s.side); break;
            case 4: turn(ox, 90, s.side); break;
            case 5: turn(ox, 135, s.side); break;
            case 6: uTurn(ox, s.side != 2); break;
            case T_RAMP: ramp(ox, sg); break;
            case T_EXIT: exit(ox, sg); break;
            case T_FORK: fork(ox, sg); break;
            case T_MERGE: merge(ox, sg); break;
            case 11: roundabout(s, true); break;
            case 12: leaveRoundabout(); break;
            case 13: roundabout(s, false); break;
            case 16: ferry(); break;
            case 17: train(); break;
            case 19: if (s.side == 1 || s.side == 2) pin(ox, sg); else flag(); break;
            case 1: straight(ox); depart(ox); break;
            default: straight(ox);   // 0 sconosciuto, 2 cambio nome, 14 dritto e codici nuovi
        }
        if (sideCol) buildSign();
    }

    private void straight(float ox) {
        arrow.moveTo(px(ox), px(128));
        arrow.lineTo(px(ox), px(40));
        arrowHead(px(ox), px(40), 0f, -1f);
    }

    /** partenza: anello pieno alla base della freccia */
    private void depart(float ox) {
        fill.addCircle(px(ox), px(128), px(11), Path.Direction.CW);
        holes.addCircle(px(ox), px(128), px(5), Path.Direction.CW);
    }

    /** svolta di {@code a} gradi (45 leggera, 90, 135 stretta) con la curva arrotondata; side 1 = sinistra */
    private void turn(float ox, int a, int side) {
        int sg = side == 1 ? -1 : 1;
        double r = Math.toRadians(a * sg);
        float dx = (float) Math.sin(r), dy = (float) -Math.cos(r);
        float x0 = ox - sg * (a >= 90 ? 26 : 16), bend = a == 45 ? 84 : a == 90 ? 80 : 66, len = a == 45 ? 46 : a == 90 ? 50 : 40;
        float rr = 14;
        arrow.moveTo(px(x0), px(128));
        arrow.lineTo(px(x0), px(bend + rr));
        arrow.quadTo(px(x0), px(bend), px(x0 + dx * rr), px(bend + dy * rr));
        arrow.lineTo(px(x0 + dx * len), px(bend + dy * len));
        arrowHead(px(x0 + dx * len), px(bend + dy * len), dx, dy);
    }

    /** inversione a U (in Italia verso sinistra) */
    private void uTurn(float ox, boolean left) {
        float m = left ? 1 : -1, rad = 24, cy = 60;
        float sx = ox + m * rad, ex = ox - m * rad;
        arrow.moveTo(px(sx), px(128));
        arrow.lineTo(px(sx), px(cy));
        tmp.set(px(ox - rad), px(cy - rad), px(ox + rad), px(cy + rad));
        arrow.arcTo(tmp, left ? 0 : 180, left ? -180 : 180, false);
        arrow.lineTo(px(ex), px(84));
        arrowHead(px(ex), px(84), 0f, 1f);
    }

    /** rampa: la strada (grigia) prosegue, la rampa (bianca) si stacca verso il lato */
    private void ramp(float ox, int sg) {
        grey.moveTo(px(ox), px(100));
        grey.lineTo(px(ox), px(40));
        arrow.moveTo(px(ox), px(128));
        arrow.lineTo(px(ox), px(100));
        curveHead(ox, 100, ox, 76, ox + sg * 30, 72, ox + sg * 36, 42);
    }

    /** uscita: corsia grigia che prosegue, zebratura, corsia d'uscita bianca */
    private void exit(float ox, int sg) {
        float gx = ox - sg * 16, wx = ox + sg * 2;
        grey.moveTo(px(gx), px(128));
        grey.lineTo(px(gx), px(24));
        hatchPoly(gx + sg * 8, 26, gx + sg * 8, 94, gx + sg * 14, 94, wx + sg * 14, 26);
        arrow.moveTo(px(wx), px(128));
        arrow.lineTo(px(wx), px(94));
        curveHead(wx, 94, wx, 70, wx + sg * 30, 64, wx + sg * 38, 36);
    }

    /** bivio a Y: ramo da prendere bianco, l'altro grigio, zebratura in mezzo */
    private void fork(float ox, int sg) {
        grey.moveTo(px(ox), px(92));
        grey.cubicTo(px(ox), px(70), px(ox - sg * 34), px(64), px(ox - sg * 36), px(30));
        hatchPoly(ox, 80, ox - sg * 14, 30, ox + sg * 14, 30, ox, 80);
        arrow.moveTo(px(ox), px(128));
        arrow.lineTo(px(ox), px(92));
        curveHead(ox, 92, ox, 70, ox + sg * 34, 64, ox + sg * 36, 40);
    }

    /** immissione: la rampa bianca entra nella strada grigia */
    private void merge(float ox, int sg) {
        float gx = ox - sg * 14;
        grey.moveTo(px(gx), px(128));
        grey.lineTo(px(gx), px(22));
        arrow.moveTo(px(gx + sg * 40), px(128));
        arrow.cubicTo(px(gx + sg * 40), px(100), px(gx), px(96), px(gx), px(70));
        arrow.lineTo(px(gx), px(38));
        arrowHead(px(gx), px(38), 0f, -1f);
    }

    /** curva da (x0, y0) a (x3, y3) con la punta nella direzione d'arrivo */
    private void curveHead(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3) {
        arrow.cubicTo(px(x1), px(y1), px(x2), px(y2), px(x3), px(y3));
        float dx = x3 - x2, dy = y3 - y2, l = (float) Math.hypot(dx, dy);
        arrowHead(px(x3), px(y3), dx / l, dy / l);
    }

    /** zebratura (verde in autostrada, blu sulle statali) dentro il quadrilatero dato; righe a 45° ogni 8 px */
    private void hatchPoly(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3) {
        hatchOn = true;
        hatch.moveTo(px(x0), px(y0));
        hatch.lineTo(px(x1), px(y1));
        hatch.lineTo(px(x2), px(y2));
        hatch.lineTo(px(x3), px(y3));
        hatch.close();
        hatchBg.setColor(roadCls == 'S' ? SIGN_BLUE : SIGN_GREEN);
        hatch.computeBounds(tmp, true);
        int n = 0;
        for (float i = tmp.left - tmp.height(); i < tmp.right && n + 4 <= stripes.length; i += px(8)) {
            stripes[n++] = i;
            stripes[n++] = tmp.top;
            stripes[n++] = i + tmp.height();
            stripes[n++] = tmp.bottom;
        }
        stripeCount = n;
    }

    /**
     * Rotonda: anello tenue, ingresso dal basso che curva dolce nell'anello (niente spigolo, l'utente 28/11), tratto pieno
     * lungo l'anello fino all'uscita e freccia verso fuori; numero dell'uscita al centro. {@code turn_angle} = gradi
     * percorsi dall'entrata nel senso di marcia (Italia: antiorario; {@code roundabout_direction} 1 = orario). Angolo
     * sconosciuto = dritto. {@code enterOnly} (codice 11): solo l'entrata, un tratto breve senza punta.
     */
    private void roundabout(NavGuide.State s, boolean enterOnly) {
        ringOn = true;
        float cx = px(RB_CX), cy = px(RB_CY), r = px(RB_R);
        ring.set(cx - r, cy - r, cx + r, cy + r);
        int theta = s.angle > 0 && s.angle < 360 ? s.angle : 180;
        boolean cw = s.roundDir == 1;
        int off = Math.min(35, theta / 2);
        if (enterOnly) theta = Math.min(theta, 60);
        float exitDeg = cw ? 90 + theta : 90 - theta;   // angolo del Canvas (0 = destra, 90 = giù)
        // il gambo sale fin sotto l'anello e poi curva dolce fino a toccarlo, tangente, dopo OFF gradi: niente spigolo
        float a0 = cw ? 90 + off : 90 - off;
        double ar = Math.toRadians(a0);
        float jx = cx + r * (float) Math.cos(ar), jy = cy + r * (float) Math.sin(ar);
        float tx = (cw ? -1 : 1) * (float) Math.sin(ar), ty = (cw ? 1 : -1) * (float) Math.cos(ar);
        float y0 = cy + r + px(ARROW_W) / 2f + px(2), kk = px(10);
        arrow.moveTo(cx, cy + r + px(RB_STEM));
        arrow.lineTo(cx, y0);
        arrow.cubicTo(cx, y0 - kk, jx - tx * kk, jy - ty * kk, jx, jy);
        arrow.arcTo(ring, a0, cw ? theta - off : -(theta - off), false);
        if (enterOnly) return;
        double e = Math.toRadians(exitDeg);
        float dx = (float) Math.cos(e), dy = (float) Math.sin(e);
        float ex = cx + dx * (r + px(RB_OUT)), ey = cy + dy * (r + px(RB_OUT));
        arrow.lineTo(ex, ey);
        arrowHead(ex, ey, dx, dy);
        if (s.exitNo > 0) {
            exitNo = String.valueOf(s.exitNo);
            // dentro l'anello: diametro libero 2r − spessore
            exitP.setTextSize(px(exitNo.length() > 1 ? 24 : 30));
        }
    }

    /** codice 12, esci dalla rotonda: arco lungo l'anello e via verso l'alto a destra */
    private void leaveRoundabout() {
        ringOn = true;
        float cx = px(104), cy = px(70), r = px(RB_R);
        ring.set(cx - r, cy - r, cx + r, cy + r);
        arrow.arcTo(ring, 150, -120, true);
        double e = Math.toRadians(30);
        float sx = cx + r * (float) Math.cos(e), sy = cy + r * (float) Math.sin(e);
        float ex = sx + px(30), ey = sy - px(34), l = (float) Math.hypot(30, 34);
        arrow.lineTo(ex, ey);
        arrowHead(ex, ey, 30 / l, -34 / l);
    }

    /** arrivo: asta con la bandiera a scacchi */
    private void flag() {
        arrow.moveTo(px(104), px(128));
        arrow.lineTo(px(104), px(22));
        for (int i = 0; i < 4; i++)
            for (int j = 0; j < 3; j++) {
                Path p = (i + j) % 2 == 0 ? fill : darkFill;
                p.addRect(px(110 + i * 15), px(24 + j * 13), px(110 + (i + 1) * 15), px(24 + (j + 1) * 13), Path.Direction.CW);
            }
    }

    /** arrivo a lato: la strada e il segnaposto dalla parte della meta */
    private void pin(float ox, int sg) {
        arrow.moveTo(px(ox), px(128));
        arrow.lineTo(px(ox), px(50));
        float fx = ox + sg * 46;
        fill.addCircle(px(fx), px(62), px(16), Path.Direction.CW);
        fill.moveTo(px(fx - 14), px(68));
        fill.lineTo(px(fx + 14), px(68));
        fill.lineTo(px(fx), px(100));
        fill.close();
        holes.addCircle(px(fx), px(62), px(6), Path.Direction.CW);
    }

    /** traghetto: scafo, ponte, fumaiolo, finestrini e onde */
    private void ferry() {
        fill.moveTo(px(70), px(80));
        fill.lineTo(px(190), px(80));
        fill.lineTo(px(172), px(108));
        fill.lineTo(px(88), px(108));
        fill.close();
        fill.addRect(px(100), px(56), px(160), px(78), Path.Direction.CW);
        fill.addRect(px(118), px(36), px(134), px(54), Path.Direction.CW);
        for (int x = 110; x <= 146; x += 18) holes.addRect(px(x), px(62), px(x + 8), px(70), Path.Direction.CW);
        for (int x = 64; x < 196; x += 24) {
            tmp.set(px(x), px(114), px(x + 24), px(128));
            waves.arcTo(tmp, 200, 140, true);
        }
    }

    /** treno navetta: muso del treno con finestra, fari e binari */
    private void train() {
        tmp.set(px(92), px(30), px(168), px(106));
        fill.addRoundRect(tmp, px(14), px(14), Path.Direction.CW);
        holes.addRect(px(102), px(42), px(158), px(70), Path.Direction.CW);
        holes.addCircle(px(110), px(88), px(6), Path.Direction.CW);
        holes.addCircle(px(150), px(88), px(6), Path.Direction.CW);
        waves.moveTo(px(100), px(106));
        waves.lineTo(px(88), px(126));
        waves.moveTo(px(160), px(106));
        waves.lineTo(px(172), px(126));
    }

    /** punta piena con la base in (x, y), verso (dx, dy) */
    private void arrowHead(float x, float y, float dx, float dy) {
        float len = px(RB_HEAD), half = px(RB_HEAD) * 0.95f, qx = -dy, qy = dx;
        head.moveTo(x + dx * len, y + dy * len);
        head.lineTo(x + qx * half, y + qy * half);
        head.lineTo(x - qx * half, y - qy * half);
        head.close();
    }

    // ------------------------------------------------------------------ cartello a destra

    /**
     * Colonna a destra (solo rampe, uscite, bivi e immissioni su autostrade e statali): sopra il numero della strada
     * (sagoma verde dell'autostrada o targa blu), sotto il simbolo (immagini ritagliate dalle foto dell'utente, 28/11).
     */
    private void buildSign() {
        float w = SIGN_W, h = SHIELD_H, x = REF - MARGIN - w - 2, y = SHIELD_Y;
        symRect.set(px(x), px(SYM_Y), px(x + w), px(SYM_Y + w * SYM_RATIO));
        if (roadNum.isEmpty()) return;
        if (roadCls == 'A') {
            octagon(shieldOut, x, y, w, h, 0f);
            octagon(shieldMid, x, y, w, h, 0.035f);
            octagon(shieldIn, x, y, w, h, 0.075f);
            shieldInP.setColor(SIGN_GREEN);
        } else {
            tmp.set(px(x), px(y + h * 0.14f), px(x + w), px(y + h * 0.86f));
            shieldMid.addRoundRect(tmp, px(h * 0.1f), px(h * 0.1f), Path.Direction.CW);
            tmp.set(px(x + w * 0.04f), px(y + h * 0.14f + w * 0.04f), px(x + w * 0.96f), px(y + h * 0.86f - w * 0.04f));
            shieldIn.addRoundRect(tmp, px(h * 0.07f), px(h * 0.07f), Path.Direction.CW);
            shieldInP.setColor(SIGN_BLUE);
        }
        // numero: il più grande che sta lontano dal bordo bianco
        float size = h * 0.52f, maxW = w * (roadCls == 'A' ? 0.60f : 0.74f);
        numP.setTextSize(px(size));
        while (size > 10 && numP.measureText(roadNum) > px(maxW)) {
            size -= 1;
            numP.setTextSize(px(size));
        }
        numX = px(x + w / 2f);
        numY = px(y + h / 2f) - (numP.ascent() + numP.descent()) / 2f;
    }

    /** sagoma a otto lati dei cartelli delle autostrade italiane, rientrata di {@code m} (frazione) */
    private void octagon(Path p, float x, float y, float w, float h, float m) {
        float[] f = {0.13f + m * 0.7f, 0.12f + m, 0.5f, 0.04f + m, 0.87f - m * 0.7f, 0.12f + m, 0.96f - m, 0.5f,
                0.87f - m * 0.7f, 0.88f - m, 0.5f, 0.96f - m, 0.13f + m * 0.7f, 0.88f - m, 0.04f + m, 0.5f};
        p.moveTo(px(x + w * f[0]), px(y + h * f[1]));
        for (int i = 2; i < f.length; i += 2) p.lineTo(px(x + w * f[i]), px(y + h * f[i + 1]));
        p.close();
    }

    // ------------------------------------------------------------------ disegno

    @Override
    protected void onDraw(Canvas c) {
        if (ringOn) c.drawOval(ring, ringPaint);
        c.drawPath(grey, greyPaint);
        if (hatchOn) {
            c.save();
            c.clipPath(hatch);
            c.drawPath(hatch, hatchBg);
            c.drawLines(stripes, 0, stripeCount, stripePaint);
            c.restore();
        }
        c.drawPath(arrow, arrowPaint);
        c.drawPath(head, headPaint);
        c.drawPath(fill, headPaint);
        c.drawPath(darkFill, darkPaint);
        c.drawPath(holes, bgPaint);
        c.drawPath(waves, wavePaint);
        if (!exitNo.isEmpty())
            c.drawText(exitNo, ring.centerX(), ring.centerY() - (exitP.ascent() + exitP.descent()) / 2f, exitP);
        if (sideCol) {
            if (!roadNum.isEmpty()) {
                c.drawPath(shieldOut, shieldOutP);
                c.drawPath(shieldMid, headPaint);
                c.drawPath(shieldIn, shieldInP);
                c.drawText(roadNum, numX, numY, numP);
            }
            Bitmap b = roadCls == 'A' ? symMotorway : symMainRoad;
            if (b != null) c.drawBitmap(b, null, symRect, bmpPaint);
        }
        float mid = getWidth() / 2f;
        c.drawText(dist, mid, px(DIST_BASE), distP);
        c.drawText(road, mid, px(ROAD_BASE), roadP);
        c.drawText(info, infoX, px(INFO_BASE), infoP);
        if (!batt.isEmpty()) c.drawText(batt, battX, px(INFO_BASE), battP);
    }

    /** per il log: che cosa si vede adesso */
    public String describe() {
        return dist + " · " + road + " · " + info + batt + (exitNo.isEmpty() ? "" : " · uscita " + exitNo);
    }
}
