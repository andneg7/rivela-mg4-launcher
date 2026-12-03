package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.FastCharge;

import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Scheda «Curva DC» di Energia: la curva della ricarica rapida in corso o dell'ultima (registrata da
 * {@link FastCharge}). A sinistra picco, media, energia, durata e batteria; a destra la potenza per livello di
 * batteria (la classica curva DC) oppure nel tempo, con la percentuale.
 */
final class CurvaView extends LinearLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF;
    private static final int CHIP_ON = 0xFF1F6BFF, GREEN = 0xFF3BEA8F, BLUE = 0xFF6FA8FF;

    private final Theme t;
    private boolean bySoc = true;
    private final TextView statusTv, bigLbl, bigTv, peakTv, avgTv, kwhTv, timeTv, socTv, rateTv, noteTv, titleTv, emptyTv;
    private final TextView[] mode = new TextView[2];
    private final Chart chart;
    private int shownVersion = -1;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            update(false);
            // 26/11/2026: fermo anche col launcher dietro un'altra app (isShown() non lo vede); riparte in onWindowVisibilityChanged
            if (isShown() && getWindowVisibility() == VISIBLE) postDelayed(this, 1000);
        }
    };

    CurvaView(Context c, Theme t) {
        super(c);
        this.t = t;
        setOrientation(HORIZONTAL);
        boolean it = L.it();

        LinearLayout left = Ui.column(c);
        left.setBackground(NewHomeView.glass(c, 30));
        left.setPadding(dp(36), dp(28), dp(36), dp(28));
        statusTv = Ui.oneLine(Ui.text(c, "", 20, SUB, Ui.REGULAR));
        left.addView(statusTv);
        bigLbl = Ui.oneLine(Ui.text(c, "", 17, DIM, Ui.REGULAR));
        left.addView(bigLbl, Ui.margins(new LayoutParams(-2, -2), 0, dp(16), 0, 0));
        LinearLayout big = Ui.row(c);
        big.setGravity(Gravity.BOTTOM);
        bigTv = Ui.oneLine(Ui.text(c, "—", 96, WHITE, Ui.LIGHT));
        big.addView(bigTv);
        big.addView(Ui.oneLine(Ui.text(c, "kW", 28, SUB, Ui.REGULAR)), Ui.margins(new LayoutParams(-2, -2), dp(14), 0, 0, dp(16)));
        left.addView(big);
        LinearLayout r1 = Ui.row(c), r2 = Ui.row(c), r3 = Ui.row(c);
        peakTv = stat(c, r1, it ? "Picco" : "Peak");
        avgTv = stat(c, r1, it ? "Media" : "Average");
        kwhTv = stat(c, r2, it ? "Energia" : "Energy");
        timeTv = stat(c, r2, it ? "Durata" : "Duration");
        socTv = stat(c, r3, it ? "Batteria" : "Battery");
        rateTv = stat(c, r3, it ? "Velocità" : "Speed");
        left.addView(r1, Ui.margins(new LayoutParams(-1, -2), 0, dp(14), 0, 0));
        left.addView(r2, Ui.margins(new LayoutParams(-1, -2), 0, dp(12), 0, 0));
        left.addView(r3, Ui.margins(new LayoutParams(-1, -2), 0, dp(12), 0, 0));
        left.addView(Ui.spacer(c), Ui.lpWeight(0, 0, 1));
        noteTv = Ui.text(c, "", 16, DIM, Ui.REGULAR);
        left.addView(noteTv);
        addView(left, Ui.lpWeight(0, -1, 9f));

        LinearLayout right = Ui.column(c);
        right.setBackground(NewHomeView.glass(c, 30));
        right.setPadding(dp(36), dp(28), dp(36), dp(24));
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        titleTv = Ui.oneLine(Ui.text(c, "", 26, WHITE, Ui.MEDIUM));
        head.addView(titleTv, Ui.lpWeight(0, -2, 1));
        String[] mn = {it ? "Per %" : "By %", it ? "Nel tempo" : "Over time"};
        for (int i = 0; i < 2; i++) {
            final boolean soc = i == 0;
            TextView tv = Ui.oneLine(Ui.text(c, mn[i], 20, WHITE, Ui.REGULAR));
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(22), 0, dp(22), 0);
            tv.setClickable(true);
            tv.setOnClickListener(v -> { bySoc = soc; update(true); });
            mode[i] = tv;
            head.addView(tv, Ui.margins(new LayoutParams(-2, dp(48)), dp(8), 0, 0, 0));
        }
        right.addView(head);
        FrameLayout cf = new FrameLayout(c);
        chart = new Chart(c);
        cf.addView(chart, new FrameLayout.LayoutParams(-1, -1));
        emptyTv = Ui.text(c, "", 22, DIM, Ui.REGULAR);
        emptyTv.setGravity(Gravity.CENTER);
        cf.addView(emptyTv, new FrameLayout.LayoutParams(-1, -1));
        right.addView(cf, Ui.margins(new LayoutParams(-1, 0, 1f), 0, dp(14), 0, 0));
        addView(right, Ui.margins(Ui.lpWeight(0, -1, 13f), dp(20), 0, 0, 0));
        update(true);
    }

    private TextView stat(Context c, LinearLayout row, String label) {
        LinearLayout col = Ui.column(c);
        col.addView(Ui.text(c, label, 17, DIM, Ui.REGULAR));
        TextView v = Ui.oneLine(Ui.text(c, "—", 30, WHITE, Ui.MEDIUM));
        col.addView(v);
        row.addView(col, Ui.lpWeight(0, -2, 1));
        return v;
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    private static String f1(float v) { return String.format(L.locale(), "%.1f", v); }

    private static String pct(float v) { return Float.isNaN(v) ? "?" : String.valueOf(Math.round(v)); }

    private static String minutes(long ms) {
        long m = ms / 60_000L;
        return m < 60 ? m + " min" : (m / 60) + " h " + (m % 60) + " min";
    }

    /** Riga di stato della scheda (titolo di EnergyScreen). */
    static String subtitle() {
        boolean it = L.it();
        FastCharge.Session s = FastCharge.shown();
        if (s == null) return it ? "Nessuna ricarica rapida registrata" : "No fast charge recorded yet";
        if (s.live) return (it ? "In corso da " : "Charging for ") + minutes(s.durationMs);
        if (s.startWall > 0) {
            String d = new SimpleDateFormat(it ? "d MMM 'alle' HH:mm" : "d MMM 'at' HH:mm", L.locale()).format(new Date(s.startWall));
            return (it ? "Ultima ricarica rapida: " : "Last fast charge: ") + d;
        }
        return it ? "Ultima ricarica rapida" : "Last fast charge";
    }

    void update(boolean force) {
        boolean it = L.it();
        for (int i = 0; i < 2; i++) {
            boolean on = (i == 0) == bySoc;
            mode[i].setBackground(on ? Ui.round(CHIP_ON, dp(24)) : Ui.pressable(getContext(), 0x2EFFFFFF, 24, t));
            mode[i].setTextColor(on ? WHITE : SUB);
        }
        titleTv.setText(bySoc ? (it ? "Potenza per livello batteria" : "Power by battery level")
                : (it ? "Potenza e batteria nel tempo" : "Power and battery over time"));
        FastCharge.Session s = FastCharge.shown();
        statusTv.setText(subtitle());
        if (s == null) {
            bigLbl.setText("");
            bigTv.setText("—");
            for (TextView v : new TextView[]{peakTv, avgTv, kwhTv, timeTv, socTv, rateTv}) v.setText("—");
            noteTv.setText("");
            emptyTv.setText(it ? "La curva si disegna alla prossima ricarica in corrente continua (colonnina rapida)."
                    : "The curve is drawn at the next DC (fast charger) session.");
            chart.set(null, bySoc);
            return;
        }
        float now = s.n > 0 ? s.kw[s.n - 1] : Float.NaN;
        bigLbl.setText(s.live ? (it ? "Potenza adesso" : "Power now") : (it ? "Picco" : "Peak"));
        bigTv.setText(s.live ? (Float.isNaN(now) ? "—" : String.valueOf(Math.round(now))) : String.valueOf(Math.round(s.kwMax)));
        peakTv.setText(Math.round(s.kwMax) + " kW");
        float avg = s.avgKw();
        avgTv.setText(Float.isNaN(avg) ? "—" : Math.round(avg) + " kW");
        kwhTv.setText(f1(s.energy) + " kWh");
        timeTv.setText(minutes(s.durationMs));
        socTv.setText(pct(s.socStart) + " → " + pct(s.socEnd) + " %");
        float gained = s.socEnd - s.socStart, mins = s.durationMs / 60_000f;
        rateTv.setText(!Float.isNaN(gained) && mins >= 2f && gained > 0 ? "+" + f1(gained / mins) + " %/min" : "—");
        noteTv.setText(s.partial ? (it ? "Vista in parte: per un tratto il launcher non ha letto i dati (energia sottostimata)."
                : "Partly seen: for a while the launcher did not read the data (energy underestimated).") : "");
        int v = FastCharge.version();
        if (force || v != shownVersion) {
            shownVersion = v;
            chart.set(s, bySoc);
        }
        emptyTv.setText(s.n < 2 ? (it ? "La curva compare dopo qualche secondo di ricarica." : "The curve appears after a few seconds.") : "");
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(tick);
        post(tick);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int vis) {
        super.onWindowVisibilityChanged(vis);
        removeCallbacks(tick);
        if (vis == VISIBLE && isShown()) post(tick);
    }

    @Override protected void onVisibilityChanged(View changed, int vis) {
        super.onVisibilityChanged(changed, vis);
        removeCallbacks(tick);
        if (vis == VISIBLE) { update(true); post(tick); }
    }

    // ---- grafico: kW (area blu) per % di batteria, oppure nel tempo con la % (linea verde, asse a destra)
    private static final class Chart extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path line = new Path(), area = new Path(), socLine = new Path();
        private FastCharge.Session s;
        private boolean bySoc;

        Chart(Context c) {
            super(c);
            tp.setColor(DIM);
            tp.setTextSize(Ui.tp(c, 16));
        }

        void set(FastCharge.Session s, boolean bySoc) {
            this.s = s;
            this.bySoc = bySoc;
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            float d = Ui.dp(getContext(), 1);
            float w = getWidth(), h = getHeight();
            float left = 76 * d, right = w - (bySoc ? 24 : 56) * d, bottom = h - 30 * d, top = 8 * d;
            float ymax = 20f;
            if (s != null) ymax = Math.max(ymax, (float) Math.ceil(Math.max(s.kwMax, 1f) / 10f) * 10f);
            p.setStyle(Paint.Style.FILL);
            p.setStrokeWidth(d);
            for (int i = 0; i <= 4; i++) {
                float y = bottom - (bottom - top) * i / 4f;
                p.setColor(0x26FFFFFF);
                cv.drawLine(left, y, right, y, p);
                tp.setTextAlign(Paint.Align.RIGHT);
                cv.drawText(Math.round(ymax * i / 4f) + (i == 4 ? " kW" : ""), left - 10 * d, y + 5 * d, tp);
                if (!bySoc) {
                    tp.setTextAlign(Paint.Align.LEFT);
                    cv.drawText((25 * i) + " %", right + 10 * d, y + 5 * d, tp);
                }
            }
            // asse x
            float x0, x1;
            if (bySoc) {
                float lo = 100, hi = 0;
                if (s != null) for (int i = 0; i < s.n; i++) if (!Float.isNaN(s.soc[i])) { lo = Math.min(lo, s.soc[i]); hi = Math.max(hi, s.soc[i]); }
                if (lo > hi) { lo = 0; hi = 100; }
                x0 = (float) Math.floor(lo / 10f) * 10f;
                x1 = Math.max(x0 + 20f, (float) Math.ceil(hi / 10f) * 10f);
                x1 = Math.min(100f, x1);
                if (x1 - x0 < 20f) x0 = Math.max(0f, x1 - 20f);
                int step = x1 - x0 > 50 ? 20 : 10;
                for (float v = x0; v <= x1 + 0.1f; v += step) {
                    tp.setTextAlign(v + step > x1 + 0.1f ? Paint.Align.RIGHT : v == x0 ? Paint.Align.LEFT : Paint.Align.CENTER);
                    cv.drawText(Math.round(v) + " %", left + (right - left) * (v - x0) / (x1 - x0), h - 6 * d, tp);
                }
            } else {
                x0 = 0;
                float mins = s == null ? 30f : Math.max(10f, s.durationMs / 60_000f);
                int step = mins > 90 ? 30 : mins > 40 ? 15 : mins > 20 ? 5 : 2;
                x1 = (float) Math.ceil(mins / step) * step;
                for (float v = 0; v <= x1 + 0.1f; v += step) {
                    tp.setTextAlign(v + step > x1 + 0.1f ? Paint.Align.RIGHT : v == 0 ? Paint.Align.LEFT : Paint.Align.CENTER);
                    cv.drawText(Math.round(v) + " min", left + (right - left) * v / x1, h - 6 * d, tp);
                }
            }
            if (s == null || s.n < 2) return;
            line.reset();
            area.reset();
            socLine.reset();
            boolean first = true, firstSoc = true;
            float lastX = left, firstX = left;
            for (int i = 0; i < s.n; i++) {
                float xv = bySoc ? s.soc[i] : s.t[i] / 60f;
                if (Float.isNaN(xv)) continue;
                float x = left + (right - left) * Math.max(0f, Math.min(1f, (xv - x0) / (x1 - x0)));
                if (!bySoc && !Float.isNaN(s.soc[i])) {
                    float ys = bottom - (bottom - top) * s.soc[i] / 100f;
                    if (firstSoc) { socLine.moveTo(x, ys); firstSoc = false; } else socLine.lineTo(x, ys);
                }
                if (Float.isNaN(s.kw[i])) continue;
                float y = bottom - (bottom - top) * Math.min(1f, s.kw[i] / ymax);
                if (first) { line.moveTo(x, y); area.moveTo(x, bottom); area.lineTo(x, y); firstX = x; first = false; }
                else { line.lineTo(x, y); area.lineTo(x, y); }
                lastX = x;
            }
            if (!first) {
                area.lineTo(lastX, bottom);
                area.close();
                p.setStyle(Paint.Style.FILL);
                p.setColor(0x406FA8FF);
                cv.drawPath(area, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeJoin(Paint.Join.ROUND);
                p.setStrokeWidth(3 * d);
                p.setColor(BLUE);
                cv.drawPath(line, p);
            }
            if (!firstSoc) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(3 * d);
                p.setColor(GREEN);
                cv.drawPath(socLine, p);
            }
            // picco: linea tratteggiata
            float yp = bottom - (bottom - top) * Math.min(1f, s.kwMax / ymax);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * d);
            p.setColor(0x99FFFFFF);
            p.setPathEffect(new DashPathEffect(new float[]{12 * d, 9 * d}, 0));
            cv.drawLine(left, yp, right, yp, p);
            p.setPathEffect(null);
            p.setStyle(Paint.Style.FILL);
        }
    }
}
