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
 * temperatura. AUTO, A/C, ricircolo, ventola − / + e direzione dell'aria (vetro, viso, piedi). Niente sbrinatori: ci
 * sono i tasti fisici. Stile come i popup di vetro del launcher (stessi colori e arrotondamenti di {@link Confirm}).
 * Si chiude toccando fuori o 8 s dopo l'ultimo tocco. Un solo pannello alla volta; {@link #close()} lo toglie subito.
 * Disegni creati una volta (nessuna allocazione in onDraw).
 */
final class ClimaPanel {
    private static final int GLASS_BLUE = 0xFF1F6BFF, GLASS_OFF = 0x29FFFFFF, WHITE = 0xFFFFFFFF, DIM = 0xB3FFFFFF;
    private static final long IDLE_MS = 8000;
    private static final int TILE_W = 224, TILE_H = 168, GAP = 12;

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
    private TextView autoTv, acTv, loopLabel, fanTv;
    private ImageView loopIv;
    private FanFill fanIv;
    private final LinearLayout[] dirTile = new LinearLayout[3];
    private final ImageView[] dirIcon = new ImageView[3];
    // livello della ventola appena scelto: si vede subito, senza aspettare l'auto
    private int localFan;
    private long localFanUntil;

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
        // 18/12/2026 (l'utente): tasti doppi (224 × 168) su due righe: sopra sei tasti, sotto la ventola con − e + larghi due tasti.
        // Misure fisse in dp, senza la grandezza dei comandi: 6 × 224 + 5 × 12 + 44 = 1448 px su 1872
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

        // ventola: − , icona con livello, +  (ognuno largo due tasti)
        LinearLayout fan = Ui.row(c);
        TextView minus = bigText("−", 96), plus = bigText("+", 96);
        LinearLayout minusB = tile(minus, null), plusB = tile(plus, null);
        minusB.setOnClickListener(v -> { touched(); stepFan(-1); });
        plusB.setOnClickListener(v -> { touched(); stepFan(1); });
        minusB.setContentDescription(tr("Ventola meno", "Fan down"));
        plusB.setContentDescription(tr("Ventola più", "Fan up"));
        LinearLayout mid = Ui.row(c);
        mid.setGravity(Gravity.CENTER);
        // 18/12/2026 (l'utente): solo il simbolo, che si riempie in proporzione al livello; «A» accanto se è automatica
        fanIv = new FanFill(c);
        mid.addView(fanIv, new LinearLayout.LayoutParams(Ui.dp(c, 120), Ui.dp(c, 120)));
        fanTv = Ui.text(c, "A", 64, WHITE, Ui.MEDIUM);
        fanTv.setSingleLine(true);
        fanTv.setGravity(Gravity.CENTER);
        fanTv.setVisibility(View.GONE);
        mid.addView(fanTv, Ui.margins(new LinearLayout.LayoutParams(-2, -2), Ui.dp(c, 16), 0, 0, 0));
        fan.addView(minusB, tileLp(0, 2));
        fan.addView(mid, tileLp(gap, 2));
        fan.addView(plusB, tileLp(gap, 2));
        card.addView(fan, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, gap, 0, 0));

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

    /** come i tasti della barra: il livello resta fra 1 e il massimo dell'auto */
    private void stepFan(int d) {
        VehicleClient.State s = last;
        if (s == null || !s.connected) return;
        int max = Math.max(1, s.fanMax);
        int cur = SystemClock.uptimeMillis() < localFanUntil && localFan > 0 ? localFan
                : (s.hvacPower == 1 && s.fanLevel > 0 && s.fanLevel <= max ? s.fanLevel : 0);
        int n = Math.max(1, Math.min(max, cur + d));
        localFan = n;
        localFanUntil = SystemClock.uptimeMillis() + 3000;
        showFan(n);
        vehicle.setFanLevel(n);
        Diag.put("clima.pannello", "ventola " + n);
    }

    private void showFan(int lvl) {
        fanIv.setLevel(lvl, Math.max(1, last != null ? last.fanMax : 11));
        fanTv.setVisibility(View.GONE);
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
        int max = Math.max(1, s.fanMax);
        boolean local = SystemClock.uptimeMillis() < localFanUntil && localFan > 0;
        boolean auto = !local && on && (s.autoOn == 1 || s.fanLevel == VehicleClient.FAN_AUTO);
        int lvl = local ? localFan : !on || auto ? 0 : s.fanLevel > 0 && s.fanLevel <= max ? s.fanLevel : 0;
        fanIv.setLevel(auto ? max : lvl, max);   // automatica: simbolo pieno e «A» accanto
        fanIv.setAlpha(on || local ? 1f : 0.5f);
        int vis = auto ? View.VISIBLE : View.GONE;
        if (fanTv.getVisibility() != vis) fanTv.setVisibility(vis);
    }

    // ------------------------------------------------------------------ icone della direzione

    /** simbolo della ventola che si riempie a spicchio (da ore 12, in senso orario) in proporzione al livello */
    private static final class FanFill extends View {
        /** misure del disegno (riquadro 48): centro del mozzo e raggio che copre tutte le pale */
        private static final float CX = 23.76f, CY = 24.64f, R_ALL = 30f;
        private final android.graphics.RectF oval = new android.graphics.RectF();
        private final Drawable glyph, body;
        private final Path clip = new Path();
        private int level, max = 1;

        FanFill(Context c) {
            super(c);
            glyph = c.getResources().getDrawable(R.drawable.clima_ventola, null).mutate();
            glyph.setTint(WHITE);
            body = c.getResources().getDrawable(R.drawable.clima_ventola_sagoma, null).mutate();
            body.setTint(WHITE);
        }

        void setLevel(int l, int m) {
            l = Math.max(0, l);
            m = Math.max(1, m);
            if (l == level && m == max) return;
            level = l;
            max = m;
            setContentDescription(level > 0 ? (L.it() ? "Ventola " : "Fan ") + level + "/" + max : (L.it() ? "Ventola spenta" : "Fan off"));
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            glyph.setBounds(0, 0, w, h);
            body.setBounds(0, 0, w, h);
            if (level > 0) {
                float k = w / 48f, f = Math.min(1f, level / (float) max);
                cv.save();
                if (f < 1f) {
                    float cx = CX * k, cy = CY * k, r = R_ALL * k;
                    oval.set(cx - r, cy - r, cx + r, cy + r);
                    clip.reset();
                    clip.moveTo(cx, cy);
                    clip.arcTo(oval, -90f, 360f * f, false);
                    clip.close();
                    cv.clipPath(clip);
                }
                body.draw(cv);
                cv.restore();
            }
            glyph.draw(cv);
        }
    }
}
