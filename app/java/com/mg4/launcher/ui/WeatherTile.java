package com.mg4.launcher.ui;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.Weather;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 1.0.1.131: riquadro Meteo della home (accanto a Batteria e Auto): icona, temperatura, massima/minima, località e le
 * prossime 3 ore. Dati dalla copia salvata di {@link Weather}; se è più vecchia di 30 minuti la aggiorna da solo in
 * sfondo (al massimo un tentativo ogni 5 minuti). Il tocco apre la schermata Meteo (lo gestisce la home).
 */
final class WeatherTile extends LinearLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF;
    private static final long FRESH_MS = 30 * 60_000L, RETRY_MS = 5 * 60_000L;
    private static long lastTry;
    private static volatile boolean loading;

    private final WeatherIcon icon;
    private final TextView temp, range, place;
    private final LinearLayout hoursRow;
    /** 28/11: titolo e gruppo icona + gradi (cambiano a mezza altezza) */
    private final TextView title;
    private final LinearLayout top;
    private final android.view.View gap;
    private boolean half;   // spazio elastico sopra le ore (tolto a mezza altezza)
    private final WeatherIcon[] hIcon = new WeatherIcon[3];
    private final TextView[] hTime = new TextView[3], hTemp = new TextView[3];
    private String sig = "";

    WeatherTile(Context c) {
        super(c);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setBackground(NewHomeView.glass(c, 30));
        // 24/11/2026 (utente): testi circa +40 % (titolo 23→32, gradi 74→100, max/min 20→28, città 19→26, ore 22→30).
        // Misure nella scheda alta 535 (spazio utile 212 × 501): occupati ~470, larghezza peggiore «-12°» 177 su 212.
        // Per starci la massima e la minima sono «↑ 12°   ↓ 3°» (prima «Max 12° · Min 3°», a 28 sarebbe 219 > 212),
        // l'icona grande passa da 104 a 92 e i margini laterali da 18 a 14.
        // 28/11: scheda a 220 (griglia della home): margini laterali 10, così le 3 ore hanno colonne da 66 («-15°» 53)
        setPadding(dp(10), dp(18), dp(10), dp(16));
        title = Ui.oneLine(Ui.text(c, L.it() ? "Meteo" : "Weather", 32, WHITE, Ui.MEDIUM));
        title.setGravity(Gravity.CENTER);
        addView(title, new LayoutParams(-1, -2));
        // 28/11: icona e gradi in un gruppo: uno sopra l'altro a piena altezza, affiancati a mezza (setHalf)
        top = new LinearLayout(c);
        top.setOrientation(VERTICAL);
        top.setGravity(Gravity.CENTER);
        icon = new WeatherIcon(c);
        top.addView(icon, Ui.margins(new LayoutParams(dp(92), dp(92)), 0, dp(4), 0, 0));
        temp = Ui.oneLine(Ui.text(c, "—", 100, WHITE, Ui.LIGHT));
        temp.setIncludeFontPadding(false);
        top.addView(temp, new LayoutParams(-2, -2));
        addView(top, new LayoutParams(-2, -2));
        range = Ui.oneLine(Ui.text(c, "", 28, SUB, Ui.REGULAR));
        range.setGravity(Gravity.CENTER);
        addView(range, Ui.margins(new LayoutParams(-1, -2), 0, dp(6), 0, 0));
        place = Ui.oneLine(Ui.text(c, "", 26, SUB, Ui.REGULAR));
        place.setGravity(Gravity.CENTER);
        addView(place, Ui.margins(new LayoutParams(-1, -2), 0, dp(2), 0, 0));
        gap = new android.view.View(c);
        addView(gap, Ui.lpWeight(-1, 0, 1));
        hoursRow = Ui.row(c);
        for (int i = 0; i < 3; i++) {
            LinearLayout col = Ui.column(c);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            hTime[i] = Ui.text(c, "", 30, SUB, Ui.REGULAR);
            col.addView(hTime[i], new LayoutParams(-2, -2));
            hIcon[i] = new WeatherIcon(c);
            col.addView(hIcon[i], new LayoutParams(dp(54), dp(54)));
            hTemp[i] = Ui.text(c, "", 30, WHITE, Ui.REGULAR);
            col.addView(hTemp[i], new LayoutParams(-2, -2));
            hoursRow.addView(col, Ui.lpWeight(0, -2, 1));
        }
        addView(hoursRow, new LayoutParams(-1, -2));
        show();
    }

    /**
     * 28/11 (l'utente): riquadro a mezza altezza (220 × 259): niente titolo né previsioni delle ore, icona 60 e gradi a
     * 64 sp affiancati, massima/minima 24, località 22, tutto centrato. Conto: 75 + 6 + 32 + 2 + 29 = 144 su 233
     * (259 − 14 − 12); larghezza icona + «-12°» 182 su 200.
     */
    void setHalf(boolean half) {
        this.half = half;
        setPadding(dp(10), dp(half ? 14 : 18), dp(10), dp(half ? 12 : 16));
        title.setVisibility(half ? GONE : VISIBLE);
        hoursRow.setVisibility(half ? GONE : VISIBLE);
        gap.setVisibility(half ? GONE : VISIBLE);
        setGravity(half ? Gravity.CENTER : Gravity.CENTER_HORIZONTAL);
        place.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, half ? 22 : 26);
        top.setOrientation(half ? HORIZONTAL : VERTICAL);
        LayoutParams il = (LayoutParams) icon.getLayoutParams();
        il.width = il.height = dp(half ? 60 : 92);
        il.topMargin = half ? 0 : dp(4);
        il.rightMargin = half ? dp(8) : 0;
        icon.setLayoutParams(il);
        temp.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, half ? 64 : 100);
        range.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, half ? 24 : 28);
        sig = "";   // ridisegna i dati (la riga delle ore torna visibile solo se ci sono)
        show();
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private static String deg(double v) {
        return Double.isNaN(v) ? "—" : Math.round(v) + "°";
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            show();
            maybeFetch();
            postDelayed(this, 60_000);
        }
    };

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(tick);
        post(tick);
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(tick);
    }

    /** dati salvati più vecchi di 30 minuti (o assenti): aggiornamento in sfondo, un tentativo ogni 5 minuti */
    private void maybeFetch() {
        Weather.Data d = Weather.cached(getContext());
        long now = System.currentTimeMillis();
        if (d != null && now - d.fetchedAt < FRESH_MS && !Weather.moved(getContext())) return;
        if (loading || now - lastTry < RETRY_MS) return;
        lastTry = now;
        loading = true;
        final Context app = getContext().getApplicationContext();
        new Thread(() -> {
            try {
                Weather.fetch(app);
                Diag.put("meteo.home", "aggiornato");
            } catch (Exception e) {
                Diag.put("meteo.home", "non aggiornato: " + e.getMessage());
            } finally {
                loading = false;
                post(this::show);
            }
        }, "mg4-meteo-home").start();
    }

    private void show() {
        Weather.Data d = Weather.cached(getContext());
        boolean it = L.it();
        if (d == null) {
            if (!"vuoto".equals(sig)) {
                sig = "vuoto";
                icon.set(3, true);
                temp.setText("—");
                range.setText(it ? "In attesa dei dati" : "Waiting for data");
                place.setText("");
                if (!half) hoursRow.setVisibility(INVISIBLE);
            }
            return;
        }
        String s = d.fetchedAt + "|" + (System.currentTimeMillis() / 3_600_000L);   // anche al cambio d'ora (prossime ore)
        if (s.equals(sig)) return;
        sig = s;
        icon.set(d.code, d.day);
        temp.setText(deg(d.temp));
        Weather.Day today = d.days.length > 0 ? d.days[0] : null;
        range.setText(today == null ? Weather.describe(d.code)
                : "\u2191 " + deg(today.max) + "   \u2193 " + deg(today.min));   // ↑ massima, ↓ minima
        place.setText(d.place == null ? "" : d.place);
        // prossime 3 ore piene dopo adesso
        long now = System.currentTimeMillis() / 1000L;
        int start = 0;
        while (start < d.hours.length && d.hours[start].time <= now) start++;
        SimpleDateFormat hf = new SimpleDateFormat("H", Locale.ROOT);
        int shown = 0;
        for (int i = 0; i < 3; i++) {
            int k = start + i;
            if (k >= d.hours.length) { hTime[i].setText(""); hTemp[i].setText(""); hIcon[i].setVisibility(INVISIBLE); continue; }
            Weather.Hour h = d.hours[k];
            hTime[i].setText(hf.format(new Date(h.time * 1000L)));
            hIcon[i].set(h.code, h.day);
            hIcon[i].setVisibility(VISIBLE);
            hTemp[i].setText(deg(h.temp));
            shown++;
        }
        if (!half) hoursRow.setVisibility(shown > 0 ? VISIBLE : INVISIBLE);
    }
}
