package com.mg4.launcher.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.RemoteClimate;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;

/**
 * 05/12/2026 (l'utente, «dove vedo in auto i consumi del clima remoto? se non c'è creami una tabella»): tabella dei
 * precondizionamenti, dentro la scheda Consumi di Energia (tasto «Tabella» sulla riga del clima da remoto). Stessa forma
 * dello Storico viaggi: a sinistra «‹ Consumi», totale e numeri; a destra l'elenco, dalla più recente: giorno e ora di
 * inizio, durata, kWh misurati ({@link RemoteClimate}), temperatura esterna. Solo kWh misurati (V × I), «≥» se la radio
 * era spenta per un tratto: niente stime dal calo della %. Riquadro 1872 × 453: sinistra 758, destra 1094 (pesi 9 e 13).
 */
final class RemoteClimateView extends LinearLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF, ORANGE = 0xFFFFB347;
    /** larghezze delle colonne: giorno e ora, durata, energia, temperatura esterna */
    private static final float[] COLS = {1.2f, 0.8f, 1.5f, 0.8f};

    private final Theme t;
    private final TextView bigTv, hintTv, countTv, durTv, avgTv, listTitleTv, emptyTv;
    private final LinearLayout list;
    private final MonthBars bars;
    private int builtVersion = -1;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            update();
            if (isShown() && getWindowVisibility() == VISIBLE) postDelayed(this, 2000);
        }
    };

    RemoteClimateView(Context c, Theme t, Runnable back) {
        super(c);
        this.t = t;
        setOrientation(HORIZONTAL);
        boolean it = L.it();

        // ---- sinistra
        LinearLayout left = Ui.column(c);
        left.setBackground(NewHomeView.glass(c, 30));
        left.setPadding(dp(36), dp(28), dp(36), dp(28));
        TextView bk = Ui.oneLine(Ui.text(c, it ? "‹  Consumi" : "‹  Consumption", 21, WHITE, Ui.REGULAR));
        bk.setGravity(Gravity.CENTER);
        bk.setPadding(dp(20), 0, dp(24), 0);
        bk.setBackground(NewHomeView.pressChip(c, 0x2EFFFFFF, 26, t));
        bk.setClickable(true);
        bk.setOnClickListener(v -> { if (back != null) back.run(); });
        left.addView(bk, new LayoutParams(-2, dp(52)));
        LinearLayout big = Ui.row(c);
        big.setGravity(Gravity.BOTTOM);
        bigTv = Ui.oneLine(Ui.text(c, "—", 84, WHITE, Ui.LIGHT));
        big.addView(bigTv);
        big.addView(Ui.oneLine(Ui.text(c, it ? "kWh misurati" : "kWh measured", 28, SUB, Ui.REGULAR)),
                Ui.margins(new LayoutParams(-2, -2), dp(14), 0, 0, dp(14)));
        left.addView(big, Ui.margins(new LayoutParams(-2, -2), 0, dp(14), 0, 0));
        hintTv = Ui.oneLine(Ui.text(c, "", 18, DIM, Ui.REGULAR));
        left.addView(hintTv, Ui.margins(new LayoutParams(-2, -2), 0, dp(2), 0, 0));
        LinearLayout srow = Ui.row(c);
        countTv = stat(c, srow, it ? "Accensioni" : "Sessions");
        durTv = stat(c, srow, it ? "Durata" : "Duration");
        avgTv = stat(c, srow, it ? "Media" : "Average");
        left.addView(srow, Ui.margins(new LayoutParams(-1, -2), 0, dp(18), 0, 0));
        addView(left, Ui.lpWeight(0, -1, 9f));

        // ---- destra: tabella
        LinearLayout right = Ui.column(c);
        right.setBackground(NewHomeView.glass(c, 30));
        right.setPadding(dp(36), dp(28), dp(36), dp(24));
        listTitleTv = Ui.oneLine(Ui.text(c, it ? "Clima da remoto, fuori dai consumi" : "Remote climate, not in consumption", 26, WHITE, Ui.MEDIUM));
        right.addView(listTitleTv, new LayoutParams(-1, dp(44)));
        LinearLayout hdr = Ui.row(c);
        String[] hn = {it ? "Giorno e ora" : "Day and start", it ? "Durata" : "Duration", it ? "Energia" : "Energy",
                it ? "Esterna" : "Outside"};
        for (int i = 0; i < hn.length; i++) hdr.addView(Ui.oneLine(Ui.text(c, hn[i], 15, DIM, Ui.REGULAR)), Ui.lpWeight(0, -2, COLS[i]));
        right.addView(hdr, Ui.margins(new LayoutParams(-1, -2), 0, dp(8), 0, 0));
        // l'utente 06/12: una barra per mese sopra l'elenco (kWh misurati del mese, «≥» se in parte non misurati)
        bars = new MonthBars(c);
        right.addView(bars, Ui.margins(new LayoutParams(-1, dp(64)), 0, dp(8), 0, 0));
        FrameLayout lf = new FrameLayout(c);
        android.widget.ScrollView sv = new android.widget.ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(OVER_SCROLL_NEVER);
        list = Ui.column(c);
        sv.addView(list, new FrameLayout.LayoutParams(-1, -2));
        lf.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        emptyTv = Ui.text(c, "", 22, DIM, Ui.REGULAR);
        emptyTv.setGravity(Gravity.CENTER);
        lf.addView(emptyTv, new FrameLayout.LayoutParams(-1, -1));
        right.addView(lf, Ui.margins(new LayoutParams(-1, 0, 1f), 0, dp(10), 0, 0));
        addView(right, Ui.margins(Ui.lpWeight(0, -1, 13f), dp(20), 0, 0, 0));
        update();
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    private TextView stat(Context c, LinearLayout row, String label) {
        LinearLayout col = Ui.column(c);
        col.addView(Ui.oneLine(Ui.text(c, label, 16, DIM, Ui.REGULAR)));
        TextView v = Ui.oneLine(Ui.text(c, "—", 27, WHITE, Ui.MEDIUM));
        col.addView(v);
        row.addView(col, Ui.lpWeight(0, -2, 1));
        return v;
    }

    /** «1 h 05» o «28 min» */
    private static String duration(long min) {
        return min >= 60 ? (min / 60) + " h " + String.format(L.locale(), "%02d", min % 60) : min + " min";
    }

    void update() {
        int ver = RemoteClimate.version();
        if (ver == builtVersion) return;   // si rifà solo se cambia l'elenco o la sessione in corso
        builtVersion = ver;
        boolean it = L.it();
        List<RemoteClimate.Session> all = RemoteClimate.all();
        double kwh = 0;
        long min = 0;
        boolean partial = false;
        for (RemoteClimate.Session s : all) {
            kwh += s.kwh;
            min += s.minutes();
            partial |= s.partial;
        }
        int n = all.size();
        bigTv.setText(n == 0 ? "0" : (partial ? "≥" : "") + String.format(L.locale(), "%.2f", kwh));
        hintTv.setText(n == 0 ? (it ? "Nessuna accensione da remoto registrata" : "No remote climate session recorded")
                : (it ? "Dal " : "Since ") + new SimpleDateFormat("d MMM", L.locale()).format(new Date(all.get(n - 1).start))
                + (it ? " · senza stime dalla batteria" : " · no battery estimates"));
        countTv.setText(String.valueOf(n));
        durTv.setText(n == 0 ? "—" : duration(min));
        avgTv.setText(n == 0 ? "—" : String.format(L.locale(), "%.2f kWh", kwh / n));
        setBars(all);
        list.removeAllViews();
        for (int i = 0; i < n; i++) list.addView(row(all.get(i), i > 0, i == 0 && RemoteClimate.running()), new LayoutParams(-1, -2));
        emptyTv.setText(n == 0 ? (it ? "Nessuna accensione da remoto.\nSi registra quando accendi il clima con l'auto spenta."
                : "No remote climate session yet.\nIt is recorded when you turn the climate on with the car off.") : "");
    }

    /** kWh per mese, dal più vecchio al mese di adesso (al massimo 12 mesi) */
    private void setBars(List<RemoteClimate.Session> all) {
        int now = com.mg4.launcher.svc.ChargeHistory.monthOf(System.currentTimeMillis());
        int first = now;
        for (RemoteClimate.Session x : all) first = Math.min(first, com.mg4.launcher.svc.ChargeHistory.monthOf(x.start));
        first = Math.max(first, now - 11);
        int cnt = now - first + 1;
        float[] kwh = new float[cnt];
        boolean[] part = new boolean[cnt];
        String[] names = new String[cnt];
        java.util.Calendar k = java.util.Calendar.getInstance();
        for (RemoteClimate.Session x : all) {
            int m = com.mg4.launcher.svc.ChargeHistory.monthOf(x.start) - first;
            if (m < 0 || m >= cnt) continue;
            kwh[m] += (float) x.kwh;
            part[m] |= x.partial;
        }
        SimpleDateFormat f = new SimpleDateFormat("LLL", L.locale());
        for (int i = 0; i < cnt; i++) {
            k.clear();
            k.set((first + i) / 12, (first + i) % 12, 1);
            names[i] = f.format(k.getTime()).replace(".", "");
        }
        bars.set(names, kwh, part);
    }

    /** una accensione: giorno e ora · durata · energia · temperatura esterna */
    private View row(RemoteClimate.Session x, boolean line, boolean running) {
        Context c = getContext();
        boolean it = L.it();
        LinearLayout box = Ui.column(c);
        if (line) {
            View l = new View(c);
            l.setBackgroundColor(0x1FFFFFFF);
            box.addView(l, new LayoutParams(-1, Math.max(1, dp(1))));
        }
        LinearLayout r = Ui.row(c);
        r.setPadding(0, dp(12), 0, dp(12));
        r.addView(cell(c, new SimpleDateFormat("EEE d MMM", L.locale()).format(new Date(x.start)),
                (it ? "dalle " : "from ") + new SimpleDateFormat("HH:mm", L.locale()).format(new Date(x.start)), WHITE),
                Ui.lpWeight(0, -2, COLS[0]));
        r.addView(cell(c, duration(x.minutes()), running ? (it ? "in corso" : "running") : null, WHITE), Ui.lpWeight(0, -2, COLS[1]));
        r.addView(cell(c, (x.partial && !running ? "≥" : "") + String.format(L.locale(), "%.2f kWh", x.kwh),
                x.partial && !running ? (it ? "radio spenta per un tratto" : "radio was off for a while")
                        : String.format(L.locale(), "%.1f%% ", RemoteClimate.percent(x.kwh)) + (it ? "della batteria" : "of battery"),
                x.partial && !running ? ORANGE : WHITE), Ui.lpWeight(0, -2, COLS[2]));
        r.addView(cell(c, Float.isNaN(x.outTemp) ? "—" : Math.round(x.outTemp) + " °C", null, WHITE), Ui.lpWeight(0, -2, COLS[3]));
        box.addView(r);
        return box;
    }

    private View cell(Context c, String top, String sub, int color) {
        LinearLayout col = Ui.column(c);
        col.addView(Ui.oneLine(Ui.text(c, top, 23, color, Ui.MEDIUM)));
        if (sub != null) col.addView(Ui.oneLine(Ui.text(c, sub, 16, color == ORANGE ? ORANGE : DIM, Ui.REGULAR)));
        return col;
    }

    /** Una colonna per mese: barra arancione (clima) alta come i kWh, sotto «mese kWh». Nessun oggetto creato in onDraw. */
    private static final class MonthBars extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private String[] labels = new String[0];
        private float[] kwh = new float[0];

        MonthBars(Context c) {
            super(c);
            p.setTextSize(Ui.dp(c, 14));
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
        }

        void set(String[] names, float[] v, boolean[] partial) {
            String[] l = new String[names.length];
            for (int i = 0; i < l.length; i++)
                l[i] = names[i] + " " + (v[i] <= 0f ? "–" : (partial[i] ? "≥" : "") + String.format(L.locale(), "%.1f", v[i]));
            labels = l;
            kwh = v;
            invalidate();
        }

        @Override protected void onDraw(android.graphics.Canvas cv) {
            int n = kwh.length;
            if (n == 0) return;
            float max = 0.01f;
            for (float v : kwh) max = Math.max(max, v);
            float col = getWidth() / (float) Math.max(n, 6);   // con pochi mesi le colonne non si allargano troppo
            float barW = Math.min(Ui.dp(getContext(), 56), col - Ui.dp(getContext(), 16));
            float labelH = Ui.dp(getContext(), 24), top = 0, area = getHeight() - labelH - Ui.dp(getContext(), 4);
            for (int i = 0; i < n; i++) {
                float cx = col * i + col / 2f;
                float h = kwh[i] <= 0f ? Ui.dp(getContext(), 2) : Math.max(Ui.dp(getContext(), 4), area * kwh[i] / max);
                p.setColor(i == n - 1 ? 0xFFFFB45C : 0x99FFB45C);   // il mese di adesso più acceso
                r.set(cx - barW / 2f, top + area - h, cx + barW / 2f, top + area);
                cv.drawRoundRect(r, Ui.dp(getContext(), 4), Ui.dp(getContext(), 4), p);
                p.setColor(0x99FFFFFF);
                cv.drawText(labels[i], cx, getHeight() - Ui.dp(getContext(), 5), p);
            }
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(tick);
        builtVersion = -1;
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
        if (vis == VISIBLE && isShown()) { builtVersion = -1; post(tick); }
    }
}
