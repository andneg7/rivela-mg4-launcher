package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.VehicleClient;

/**
 * Pannello rapido del clima (Chat B, 18/12/2026, richiesta dell'utente): compare sopra la barra in basso toccando la
 * temperatura. AUTO (con le tre tacche dell'aria in AUTO), A/C, ricircolo, barra della ventola (swipe) e direzione dell'aria (vetro, viso, piedi). Niente sbrinatori: ci
 * sono i tasti fisici. Stile come i popup di vetro del launcher (stessi colori e arrotondamenti di {@link Confirm}).
 * Si chiude toccando fuori o 8 s dopo l'ultimo tocco. Un solo pannello alla volta; {@link #close()} lo toglie subito.
 * Disegni creati una volta (nessuna allocazione in onDraw).
 */
final class ClimaPanel {
    private static final int GLASS_BLUE = 0xFF1F6BFF, GLASS_OFF = 0x29FFFFFF, WHITE = 0xFFFFFFFF, DIM = 0xB3FFFFFF;
    private static final long IDLE_MS = 8000;
    private static final int TILE_W = 224, TILE_H = 168, GAP = 12, BAR_H = 112;

    private static ClimaPanel current;

    private final Context c;
    private final Theme t;
    private final VehicleClient vehicle;
    private final FrameLayout root;
    private final FrameLayout scrim;
    private final Runnable idleClose = ClimaPanel::close;
    private VehicleClient.State last;
    // pezzi che cambiano con lo stato dell'auto
    private LinearLayout autoTile, acTile, loopTile;
    private TextView autoTv, acTv, loopLabel;
    private ImageView loopIv;
    private FanBar fanBar;
    private Notches autoNotches;
    private final LinearLayout[] dirTile = new LinearLayout[3];
    private final ImageView[] dirIcon = new ImageView[3];
    // livello della ventola appena scelto: si vede subito, senza aspettare l'auto
    private int localFan;
    private long localFanUntil;
    // volume dell'aria in AUTO scelto con il tocco lungo: resta finché l'auto conferma (come la «A» della barra)
    private int localAir = -1;
    private long localAirUntil;
    private static int lastAir = -1;   // ultimo valore noto, anche fra un'apertura e l'altra

    private ClimaPanel(FrameLayout root, Theme t, VehicleClient vehicle) {
        this.root = root;
        this.c = root.getContext();
        this.t = t;
        this.vehicle = vehicle;
        scrim = new FrameLayout(c);
        scrim.setClickable(true);
        scrim.setOnClickListener(v -> close());
    }

    /** apre il pannello centrato sopra {@code anchor} (la temperatura); se è già aperto lo chiude */
    static void toggle(FrameLayout root, View anchor, Theme t, VehicleClient vehicle, VehicleClient.State s) {
        if (current != null) {
            current.close();
            return;
        }
        if (root == null || anchor == null || vehicle == null) return;
        ClimaPanel p = new ClimaPanel(root, t, vehicle);
        current = p;
        p.build(anchor);
        p.update(s);
        Diag.put("clima.pannello", "aperto");
    }

    /** nuovo stato dell'auto: aggiorna i tasti del pannello aperto */
    static void onVehicle(VehicleClient.State s) {
        if (current != null) current.update(s);
    }

    /** toglie il pannello subito (chiusura della vista o toccando fuori) */
    static void close() {
        ClimaPanel p = current;
        if (p == null) return;
        current = null;
        p.scrim.removeCallbacks(p.idleClose);
        p.scrim.animate().cancel();
        if (p.scrim.getParent() == p.root) p.root.removeView(p.scrim);
    }

    private static String tr(String it, String en) {
        return L.it() ? it : en;
    }

    // ------------------------------------------------------------------ costruzione

    private void build(View anchor) {
        // 18/12/2026 (l'utente): sopra sei tasti (224 × 168), sotto la barra della ventola (1404 × 112).
        // Misure fisse in dp, senza la grandezza dei comandi: larghezza 1404 + 44 = 1448 px su 1872, altezza 168 + 12 + 112 + 44 = 336
        LinearLayout card = Ui.column(c);
        int pad = Ui.dp(c, 22);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(cardBg());
        card.setClickable(true);   // un tocco sul pannello non lo chiude
        int gap = Ui.dp(c, GAP);

        LinearLayout top = Ui.row(c);
        autoTv = bigText("AUTO", 54);
        autoTile = tile(autoTv, null);
        autoTile.setOnClickListener(v -> { touched(); onAuto(); });
        // tre tacche sotto la scritta; tocco lungo = volume dell'aria in AUTO al gradino dopo (come la «A» della barra)
        autoNotches = new Notches(c);
        autoTile.addView(autoNotches, Ui.margins(new LinearLayout.LayoutParams(Ui.dp(c, 96), Ui.dp(c, 10)), 0, Ui.dp(c, 8), 0, 0));
        autoTile.setOnLongClickListener(v -> { touched(); cycleAutoAir(); return true; });
        autoTile.setContentDescription(tr("Clima in automatico (tieni premuto per il volume dell'aria in AUTO)", "Climate to AUTO (hold for AUTO air volume)"));
        acTv = bigText("A/C", 58);
        acTile = tile(acTv, null);
        acTile.setOnClickListener(v -> { touched(); onAc(); });
        loopIv = Ui.icon(c, R.drawable.ic_ricircolo_mg_auto_grassetto, WHITE, 88);
        loopLabel = label("");
        loopTile = tile(loopIv, loopLabel);
        loopTile.setOnClickListener(v -> { touched(); vehicle.toggleRecirc(); });
        top.addView(autoTile, tileLp(0, 1));
        top.addView(acTile, tileLp(gap, 1));
        top.addView(loopTile, tileLp(gap, 1));
        // direzione dell'aria: vetro, viso, piedi (si accendono e si spengono, ne resta sempre una)
        String[] names = {tr("Parabrezza", "Windshield"), tr("Viso", "Face"), tr("Piedi", "Feet")};
        for (int i = 0; i < 3; i++) {
            final int which = i;
            // simboli ISO 2575 di Rivela Clima (disegni dell'utente, copiati identici in res/drawable/iso_*.xml)
            dirIcon[i] = Ui.icon(c, i == 0 ? R.drawable.iso_vetro : i == 1 ? R.drawable.iso_viso : R.drawable.iso_piedi, WHITE, 88);
            dirTile[i] = tile(dirIcon[i], label(names[i]));
            dirTile[i].setOnClickListener(v -> { touched(); vehicle.toggleDirection(which); });
            top.addView(dirTile[i], tileLp(gap, 1));
        }
        card.addView(top, new LinearLayout.LayoutParams(-2, -2));

        // ventola (18/12/2026, l'utente): una sola barra animata, si cambia il livello trascinando il dito
        fanBar = new FanBar(c);
        fanBar.setOnLevel(this::setFan);
        card.addView(fanBar, Ui.margins(new LinearLayout.LayoutParams(Ui.dp(c, 6 * TILE_W + 5 * GAP), Ui.dp(c, BAR_H)), 0, gap, 0, 0));

        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int[] at = new int[2], ro = new int[2];
        anchor.getLocationInWindow(at);
        root.getLocationInWindow(ro);
        int cx = at[0] - ro[0] + anchor.getWidth() / 2;
        int margin = Ui.dp(c, 16);
        int maxLeft = Math.max(margin, root.getWidth() - card.getMeasuredWidth() - margin);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        lp.leftMargin = Math.max(margin, Math.min(maxLeft, cx - card.getMeasuredWidth() / 2));
        lp.bottomMargin = Ui.dp(c, 120);   // sopra la barra, come gli altri avvisi
        scrim.addView(card, lp);
        scrim.setAlpha(0f);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        scrim.animate().alpha(1f).setDuration(160).start();
        touched();
    }

    /** ogni tocco rimanda la chiusura automatica */
    private void touched() {
        scrim.removeCallbacks(idleClose);
        scrim.postDelayed(idleClose, IDLE_MS);
    }

    /** tasto largo {@code cols} colonne (224 px a colonna, più i 12 px fra colonne unite) e alto 168 */
    private LinearLayout.LayoutParams tileLp(int left, int cols) {
        int w = cols * TILE_W + (cols - 1) * GAP;
        return Ui.margins(new LinearLayout.LayoutParams(Ui.dp(c, w), Ui.dp(c, TILE_H)), left, 0, 0, 0);
    }

    private TextView bigText(String s, float sp) {
        TextView tv = Ui.text(c, s, sp, WHITE, Ui.MEDIUM);
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    private TextView label(String s) {
        TextView tv = Ui.text(c, s, 28, DIM, Ui.REGULAR);
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    /** tasto del pannello: contenuto al centro (e scritta sotto, se c'è) */
    private LinearLayout tile(View content, TextView label) {
        LinearLayout b = Ui.column(c);
        b.setGravity(Gravity.CENTER);
        b.setClickable(true);
        b.setBackground(Ui.pressable(c, GLASS_OFF, 32, t));
        if (content instanceof ImageView) {
            int side = Ui.dp(c, 88);
            b.addView(content, new LinearLayout.LayoutParams(side, side));
        } else {
            b.addView(content, new LinearLayout.LayoutParams(-2, -2));
        }
        if (label != null) b.addView(label, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, Ui.dp(c, 6), 0, 0));
        return b;
    }

    private void setOn(LinearLayout b, boolean on) {
        Object tag = b.getTag();
        if (tag != null && (Boolean) tag == on) return;
        b.setTag(on);
        b.setBackground(Ui.pressable(c, on ? GLASS_BLUE : GLASS_OFF, 32, t));
    }

    /** vetro sfumato con bordo chiaro, come il pannello dei popup (giorno e notte come la home) */
    private Drawable cardBg() {
        float night = NewHomeView.nightMix();
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{
                NewHomeView.mixArgb(0xF06B4FA0, 0xF0182A5C, night), NewHomeView.mixArgb(0xF0A770A8, 0xF0101C40, night)});
        g.setCornerRadius(Ui.dp(c, 30));
        g.setStroke(Math.max(1, Ui.dp(c, 1)), NewHomeView.mixArgb(0x59FFFFFF, 0x40A0BEFF, night));
        return g;
    }

    // ------------------------------------------------------------------ comandi

    private void onAuto() {
        VehicleClient.State s = last;
        if (s == null || !s.connected) return;
        if (s.hvacPower != 1) vehicle.setHvacPower(true);   // il clima riparte in AUTO
        else vehicle.toggleAuto();
        Diag.put("clima.pannello", "AUTO");
    }

    private void onAc() {
        VehicleClient.State s = last;
        if (s == null || !s.connected) return;
        vehicle.toggleAc();
        Diag.put("clima.pannello", "A/C");
    }

    /** livello scelto con la barra: resta fra 1 e il massimo dell'auto, si vede subito e va all'auto solo se cambia */
    private void setFan(int n) {
        VehicleClient.State s = last;
        if (s == null || !s.connected) return;
        localFan = n;
        localFanUntil = SystemClock.uptimeMillis() + 3000;
        touched();
        vehicle.setFanLevel(n);
        Diag.put("clima.pannello", "ventola " + n);
    }

    /** tocco lungo su AUTO, come la «A» della barra: aria in AUTO basso → medio → alto → basso (vale anche col clima non in AUTO) */
    private void cycleAutoAir() {
        VehicleClient.State st = last;
        if (st == null || !st.connected) return;
        int cur = SystemClock.uptimeMillis() < localAirUntil && localAir >= 0 ? localAir : st.autoAir >= 0 ? st.autoAir : lastAir;
        final int next = cur == VehicleClient.AUTO_AIR_LOW ? VehicleClient.AUTO_AIR_MID
                : cur == VehicleClient.AUTO_AIR_MID ? VehicleClient.AUTO_AIR_HIGH : VehicleClient.AUTO_AIR_LOW;
        localAir = next;
        localAirUntil = SystemClock.uptimeMillis() + 5000;   // le tacche restano sul nuovo valore finché l'auto conferma
        lastAir = next;
        autoNotches.setLevel(notchCount(next));
        Diag.put("clima.pannello", "aria AUTO " + next);
        final VehicleClient v = vehicle;
        new Thread(() -> {
            if (!v.setAutoAirVolume(next)) Diag.error("clima.pannello", "aria in AUTO non impostata: " + next);
        }, "mg4-auto-aria").start();
    }

    /** tacche accese: 1 basso, 2 medio, 3 alto; 0 valore non noto */
    private static int notchCount(int v) {
        return v == VehicleClient.AUTO_AIR_LOW ? 1 : v == VehicleClient.AUTO_AIR_MID ? 2 : v == VehicleClient.AUTO_AIR_HIGH ? 3 : 0;
    }

    // ------------------------------------------------------------------ stato

    private void update(VehicleClient.State s) {
        if (s == null || !s.connected) return;
        last = s;
        boolean on = s.hvacPower == 1;
        setOn(autoTile, on && s.autoOn == 1);
        setOn(acTile, on && s.acOn == 1);
        int loop = s.loopMode;
        if (loop >= 0 && loop <= 2) {
            loopIv.setImageResource(loop == 0 ? R.drawable.ic_ricircolo_mg_interno_grassetto
                    : loop == 1 ? R.drawable.ic_ricircolo_mg_esterno_grassetto : R.drawable.ic_ricircolo_mg_auto_grassetto);
            loopLabel.setText(loop == 0 ? tr("Interno", "Inside") : loop == 1 ? tr("Esterno", "Outside") : "Auto");
        }
        setOn(loopTile, loop == 0);   // acceso = ricircolo dell'aria interna
        boolean[] d = VehicleClient.directions(s.blowerMode);
        for (int i = 0; i < 3; i++) setOn(dirTile[i], on && d[i]);
        int air = SystemClock.uptimeMillis() < localAirUntil && localAir >= 0 ? localAir : s.autoAir >= 0 ? s.autoAir : lastAir;
        if (s.autoAir >= 0) {
            lastAir = s.autoAir;
            if (s.autoAir == localAir) localAirUntil = 0;   // l'auto ha confermato
        }
        autoNotches.setLevel(notchCount(air));
        if (fanBar.isDragging()) return;   // mentre il dito è sulla barra non la tocca l'auto
        int max = Math.max(1, s.fanMax);
        boolean local = SystemClock.uptimeMillis() < localFanUntil && localFan > 0;
        boolean auto = !local && on && (s.autoOn == 1 || s.fanLevel == VehicleClient.FAN_AUTO);
        int lvl = local ? localFan : !on || auto ? 0 : s.fanLevel > 0 && s.fanLevel <= max ? s.fanLevel : 0;
        fanBar.setState(lvl, max, auto, on || local);
    }

    // ------------------------------------------------------------------ barra e tacche

    /** tre tacche orizzontali (come quelle sotto la «A» della barra); {@code level} accese (0..3) */
    private static final class Notches extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private int level;

        Notches(Context c) { super(c); }

        void setLevel(int l) {
            if (l == level) return;
            level = l;
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            float h = getHeight(), gap = h * 1.1f, w = (getWidth() - 2 * gap) / 3f;
            for (int i = 0; i < 3; i++) {
                float x = i * (w + gap);
                r.set(x, 0, x + w, h);
                p.setColor(i < level ? WHITE : 0x59FFFFFF);
                cv.drawRoundRect(r, h / 2f, h / 2f, p);
            }
        }
    }

    /**
     * Barra della ventola: pillola di vetro che si riempie di blu da sinistra in proporzione al livello (con un po' di
     * animazione), un trattino per gradino, simbolo a sinistra e numero («A» in automatica) a destra. Il livello si
     * cambia toccando o trascinando il dito: la barra segue, all'auto va solo il livello nuovo. Tutto è creato una volta.
     */
    private static final class FanBar extends View {
        interface OnLevel { void set(int level); }

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), track = new Paint(Paint.ANTI_ALIAS_FLAG),
                tick = new Paint(), txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final Path clip = new Path();
        private final Paint.FontMetrics fm = new Paint.FontMetrics();   // creato una volta, non in onDraw
        private final Drawable glyph;
        private OnLevel listener;
        private int level, max = 1, sent = -1;
        private boolean auto, dragging;
        private float shown, target;   // frazione riempita: quella mostrata rincorre quella voluta
        private String label = "OFF";

        FanBar(Context c) {
            super(c);
            track.setColor(GLASS_OFF);
            fill.setColor(GLASS_BLUE);
            tick.setColor(0x33000000);
            txt.setColor(WHITE);
            txt.setTextAlign(Paint.Align.RIGHT);
            txt.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 48, c.getResources().getDisplayMetrics()));
            glyph = c.getResources().getDrawable(R.drawable.clima_ventola, null).mutate();
            glyph.setTint(WHITE);
        }

        void setOnLevel(OnLevel l) { listener = l; }

        boolean isDragging() { return dragging; }

        void setState(int lvl, int m, boolean isAuto, boolean on) {
            level = Math.max(0, lvl);
            max = Math.max(1, m);
            auto = isAuto;
            target = auto ? 1f : Math.min(1f, level / (float) max);
            label = auto ? "A" : level > 0 ? String.valueOf(level) : "OFF";
            setAlpha(on ? 1f : 0.5f);
            setContentDescription(auto ? (L.it() ? "Ventola automatica" : "Fan automatic")
                    : level > 0 ? (L.it() ? "Ventola " : "Fan ") + level + "/" + max : (L.it() ? "Ventola spenta" : "Fan off"));
            postInvalidateOnAnimation();
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            rect.set(0, 0, w, h);
            clip.reset();
            float r = Math.min(w, h) * 0.2857f;   // 32 su 112, come i tasti
            clip.addRoundRect(rect, r, r, Path.Direction.CW);
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            int a = e.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_DOWN) {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                dragging = true;
                sent = -1;
            }
            if (dragging && (a == android.view.MotionEvent.ACTION_DOWN || a == android.view.MotionEvent.ACTION_MOVE)) {
                int w = Math.max(1, getWidth());
                int n = Math.max(1, Math.min(max, Math.round(e.getX() / w * max)));
                if (n != sent) {
                    sent = n;
                    level = n;
                    auto = false;
                    target = n / (float) max;
                    label = String.valueOf(n);
                    invalidate();
                    if (listener != null) listener.set(n);
                }
            }
            if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) dragging = false;
            return true;
        }

        @Override protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            float r = h * 0.2857f;
            cv.drawRoundRect(rect, r, r, track);
            if (Math.abs(target - shown) < 0.004f) shown = target;
            else {
                shown += (target - shown) * 0.3f;
                postInvalidateOnAnimation();
            }
            cv.save();
            cv.clipPath(clip);
            fill.setAlpha(auto ? 150 : 255);   // in automatica piena ma più tenue
            cv.drawRect(0, 0, w * shown, h, fill);
            for (int i = 1; i < max; i++) {
                float x = w * i / (float) max;
                cv.drawRect(x - 1f, 0, x + 1f, h, tick);
            }
            cv.restore();
            int g = (int) (h * 0.64f), gx = (int) (h * 0.28f), gy = (h - g) / 2;
            glyph.setBounds(gx, gy, gx + g, gy + g);
            glyph.draw(cv);
            txt.getFontMetrics(fm);
            cv.drawText(label, w - h * 0.3f, h / 2f - (fm.ascent + fm.descent) / 2f, txt);
        }
    }
}
