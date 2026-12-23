package com.mg4.launcher.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.ChargeHistory;
import com.mg4.launcher.svc.TripLog;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

/**
 * 02/12/2026 (l'utente, «Riepilogo viaggi», versione 2): Storico viaggi, dentro la scheda Consumi di Energia (tasto
 * «Viaggi»). Stessa forma dello storico delle ricariche: a sinistra «‹ Consumi», mese con ‹ ›, km del mese, numero di
 * viaggi, consumo medio, costo e costo ogni 100 km, e l'interruttore del riepilogo a fine viaggio; a destra l'elenco
 * dei viaggi del mese ({@link TripLog}). Riquadro 1872 × 453: sinistra 758, destra 1094 (pesi 9 e 13, come Consumi).
 */
final class TripsView extends LinearLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF, ORANGE = 0xFFFFB347;
    /** larghezze delle colonne dell'elenco: giorno e ore, distanza e tempo, consumo, costo */
    private static final float[] COLS = {1.1f, 1.2f, 1.3f, 0.9f};

    private final Theme t;
    private final TextView monthTv, prevTv, nextTv, bigTv, hintTv, countTv, per100Tv, costTv, costKmTv, popupTv, listTitleTv, emptyTv;
    private final LinearLayout list;
    private int shownMonth = -1, builtMonth = -1, builtVersion = -1;
    private boolean builtDriveOnly;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            update();
            if (isShown() && getWindowVisibility() == VISIBLE) postDelayed(this, 2000);
        }
    };

    TripsView(Context c, Theme t, Runnable back) {
        super(c);
        this.t = t;
        setOrientation(HORIZONTAL);
        boolean it = L.it();

        // ---- sinistra
        LinearLayout left = Ui.column(c);
        left.setBackground(NewHomeView.glass(c, 30));
        left.setPadding(dp(36), dp(28), dp(36), dp(28));
        LinearLayout mrow = Ui.row(c);
        mrow.setGravity(Gravity.CENTER_VERTICAL);
        TextView bk = Ui.oneLine(Ui.text(c, it ? "‹  Consumi" : "‹  Consumption", 21, WHITE, Ui.REGULAR));
        bk.setGravity(Gravity.CENTER);
        bk.setPadding(dp(20), 0, dp(24), 0);
        bk.setBackground(NewHomeView.pressChip(c, 0x2EFFFFFF, 26, t));
        bk.setClickable(true);
        bk.setOnClickListener(v -> { if (back != null) back.run(); });
        mrow.addView(bk, Ui.margins(new LayoutParams(-2, dp(52)), 0, 0, dp(16), 0));
        prevTv = arrow(c, "‹", v -> stepMonth(-1));
        mrow.addView(prevTv, new LayoutParams(dp(64), dp(56)));
        monthTv = Ui.oneLine(Ui.text(c, "", 28, WHITE, Ui.MEDIUM));
        monthTv.setGravity(Gravity.CENTER);
        mrow.addView(monthTv, Ui.lpWeight(0, -2, 1));
        nextTv = arrow(c, "›", v -> stepMonth(1));
        mrow.addView(nextTv, new LayoutParams(dp(64), dp(56)));
        left.addView(mrow);
        LinearLayout big = Ui.row(c);
        big.setGravity(Gravity.BOTTOM);
        bigTv = Ui.oneLine(Ui.text(c, "—", 84, WHITE, Ui.LIGHT));
        big.addView(bigTv);
        big.addView(Ui.oneLine(Ui.text(c, it ? "km percorsi" : "km driven", 28, SUB, Ui.REGULAR)),
                Ui.margins(new LayoutParams(-2, -2), dp(14), 0, 0, dp(14)));
        left.addView(big);
        hintTv = Ui.oneLine(Ui.text(c, "", 18, DIM, Ui.REGULAR));
        left.addView(hintTv, Ui.margins(new LayoutParams(-2, -2), 0, dp(2), 0, 0));
        LinearLayout srow = Ui.row(c);
        countTv = stat(c, srow, it ? "Viaggi" : "Trips");
        per100Tv = stat(c, srow, "kWh/100 km");
        costTv = stat(c, srow, it ? "Costo" : "Cost");
        costKmTv = stat(c, srow, it ? "Ogni 100 km" : "Per 100 km");
        left.addView(srow, Ui.margins(new LayoutParams(-1, -2), 0, dp(18), 0, 0));
        left.addView(Ui.spacer(c), Ui.margins(Ui.lpWeight(0, 0, 1), 0, dp(18), 0, 0));
        View line = new View(c);
        line.setBackgroundColor(0x1FFFFFFF);
        left.addView(line, new LayoutParams(-1, Math.max(1, dp(1))));
        // l'utente 02/12 11:12: il riepilogo a fine viaggio si spegne qui (i viaggi si salvano lo stesso)
        popupTv = Ui.oneLine(Ui.text(c, "", 18, SUB, Ui.REGULAR));
        popupTv.setGravity(Gravity.CENTER);
        popupTv.setPadding(dp(12), 0, dp(12), 0);
        popupTv.setBackground(NewHomeView.pressChip(c, 0x2EFFFFFF, 22, t));
        popupTv.setClickable(true);
        popupTv.setOnClickListener(v -> { TripLog.setPopupOn(!TripLog.popupOn()); update(); });
        left.addView(popupTv, Ui.margins(new LayoutParams(-1, dp(48)), 0, dp(14), 0, 0));
        addView(left, Ui.lpWeight(0, -1, 9f));

        // ---- destra: elenco del mese
        LinearLayout right = Ui.column(c);
        right.setBackground(NewHomeView.glass(c, 30));
        right.setPadding(dp(36), dp(28), dp(36), dp(24));
        listTitleTv = Ui.oneLine(Ui.text(c, "", 26, WHITE, Ui.MEDIUM));
        right.addView(listTitleTv, new LayoutParams(-1, dp(44)));
        LinearLayout hdr = Ui.row(c);
        String[] hn = {it ? "Giorno e ore" : "Day and time", it ? "Distanza e tempo" : "Distance and time",
                it ? "Consumo" : "Consumption", it ? "Costo" : "Cost"};
        for (int i = 0; i < hn.length; i++) hdr.addView(Ui.oneLine(Ui.text(c, hn[i], 15, DIM, Ui.REGULAR)), Ui.lpWeight(0, -2, COLS[i]));
        right.addView(hdr, Ui.margins(new LayoutParams(-1, -2), 0, dp(8), 0, 0));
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

    private TextView arrow(Context c, String s, OnClickListener l) {
        TextView a = Ui.oneLine(Ui.text(c, s, 44, WHITE, Ui.MEDIUM));
        a.setGravity(Gravity.CENTER);
        a.setBackground(Ui.pressable(c, 0x2EFFFFFF, 28, t));
        a.setClickable(true);
        a.setOnClickListener(l);
        return a;
    }

    /** mese più vecchio da mostrare: quello del primo viaggio (o il mese attuale) */
    private int firstMonth(int now) {
        List<TripLog.Trip> all = TripLog.all();
        return all.isEmpty() ? now : Math.min(now, all.get(all.size() - 1).month());
    }

    private void stepMonth(int d) {
        int now = ChargeHistory.monthOf(System.currentTimeMillis());
        shownMonth = Math.max(firstMonth(now), Math.min(now, (shownMonth < 0 ? now : shownMonth) + d));
        update();
    }

    private String monthName(int ym, boolean withYear) {
        Calendar k = Calendar.getInstance();
        k.clear();
        k.set(ym / 12, ym % 12, 1);
        String m = new SimpleDateFormat(withYear ? "LLLL yyyy" : "LLLL", L.locale()).format(k.getTime());
        return m.isEmpty() ? m : Character.toUpperCase(m.charAt(0)) + m.substring(1);
    }

    void update() {
        boolean it = L.it();
        int now = ChargeHistory.monthOf(System.currentTimeMillis());
        if (shownMonth < 0 || shownMonth > now) shownMonth = now;
        int first = firstMonth(now);
        prevTv.setAlpha(shownMonth > first ? 1f : 0.25f);
        prevTv.setEnabled(shownMonth > first);
        nextTv.setAlpha(shownMonth < now ? 1f : 0.25f);
        nextTv.setEnabled(shownMonth < now);
        monthTv.setText(monthName(shownMonth, true));
        boolean on = TripLog.popupOn();
        popupTv.setText(it ? "Riepilogo a fine viaggio: " + (on ? "sì" : "no") : "Trip summary popup: " + (on ? "on" : "off"));
        popupTv.setTextColor(on ? 0xFF8FB8FF : SUB);
        // si rifà solo se cambiano mese, viaggi o «Solo guida» (non a ogni giro)
        int ver = TripLog.version();
        boolean drv = com.mg4.launcher.svc.EnergyMonitor.driveOnly();
        if (builtMonth == shownMonth && builtVersion == ver && builtDriveOnly == drv) return;
        builtMonth = shownMonth;
        builtVersion = ver;
        builtDriveOnly = drv;
        List<TripLog.Trip> trips = TripLog.month(shownMonth);
        float km = 0f, kwh = 0f, cost = 0f;
        int known = 0;
        for (TripLog.Trip x : trips) {
            km += x.km;
            kwh += x.net();
            float cc = x.cost();
            if (!Float.isNaN(cc)) { cost += cc; known++; }
        }
        boolean allKnown = !trips.isEmpty() && known == trips.size();
        bigTv.setText(trips.isEmpty() ? "0" : String.format(L.locale(), "%,.0f", km));
        hintTv.setText(trips.isEmpty() ? (it ? "Nessun viaggio in questo mese" : "No trips this month")
                : (drv ? (it ? "Solo guida · " : "Driving only · ") : "") + (it ? "Senza il clima da remoto · costo stimato dalle ricariche"
                : "Without remote climate · cost estimated from charges"));
        countTv.setText(String.valueOf(trips.size()));
        per100Tv.setText(km >= 1f && kwh > 0.05f ? TripPopup.f1(kwh * 100f / km) : "—");
        // viaggi senza prezzo: il costo noto in arancione (come «Prezzo?» nell'elenco), senza «+ ?» che non ci sta
        costTv.setText(known == 0 ? "—" : TripPopup.euro(cost));
        costTv.setTextColor(known > 0 && !allKnown ? ORANGE : WHITE);
        costKmTv.setText(allKnown && km >= 20f ? TripPopup.euro(cost * 100f / km) : "—");
        String month = monthName(shownMonth, false);
        listTitleTv.setText(it ? "Viaggi di " + month.toLowerCase(L.locale()) : "Trips in " + month);
        list.removeAllViews();
        for (int i = 0; i < trips.size(); i++) list.addView(row(trips.get(i), i > 0), new LayoutParams(-1, -2));
        emptyTv.setText(trips.isEmpty() ? (it ? "Nessun viaggio in questo mese.\nUn viaggio si salva quando metti in P dopo almeno 1 km."
                : "No trips this month.\nA trip is saved when you shift to P after at least 1 km.") : "");
    }

    /** un viaggio: giorno e ore · km e tempo · consumo · costo */
    private View row(TripLog.Trip x, boolean line) {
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
        SimpleDateFormat d = new SimpleDateFormat("EEE d MMM", L.locale()), h = new SimpleDateFormat("HH:mm", L.locale());
        r.addView(cell(c, d.format(new Date(x.start)), h.format(new Date(x.start)) + " → " + h.format(new Date(x.end)), WHITE),
                Ui.lpWeight(0, -2, COLS[0]));
        float avg = x.avgKmh();
        r.addView(cell(c, TripPopup.km(x.km) + " km", TripPopup.duration(x.end - x.start)
                + (Float.isNaN(avg) ? "" : " · " + Math.round(avg) + " km/h"), WHITE), Ui.lpWeight(0, -2, COLS[1]));
        float p = x.per100();
        boolean soc = !Float.isNaN(x.socFrom) && !Float.isNaN(x.socTo);
        r.addView(cell(c, Float.isNaN(p) ? "—" : TripPopup.f1(p) + " kWh/100", TripPopup.f1(x.net()) + " kWh"
                + (soc ? (it ? " · batt. " : " · batt. ") + Math.round(x.socFrom) + " → " + Math.round(x.socTo) + " %" : ""), WHITE),
                Ui.lpWeight(0, -2, COLS[2]));
        float pr = x.priceUsed();
        r.addView(cell(c, TripPopup.euro(x.cost()), Float.isNaN(pr) ? (it ? "Prezzo?" : "Price?")
                : String.format(L.locale(), "%.2f €/kWh", pr), Float.isNaN(pr) ? ORANGE : WHITE), Ui.lpWeight(0, -2, COLS[3]));
        box.addView(r);
        return box;
    }

    private View cell(Context c, String top, String sub, int color) {
        LinearLayout col = Ui.column(c);
        col.addView(Ui.oneLine(Ui.text(c, top, 23, color, Ui.MEDIUM)));
        if (sub != null) col.addView(Ui.oneLine(Ui.text(c, sub, 16, DIM, Ui.REGULAR)));
        return col;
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
        if (vis == VISIBLE && isShown()) { shownMonth = -1; post(tick); }   // riapertura: il mese di adesso
    }
}
