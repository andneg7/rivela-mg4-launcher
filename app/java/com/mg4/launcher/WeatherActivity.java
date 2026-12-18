package com.mg4.launcher;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.Weather;
import com.mg4.launcher.ui.Prefs;
import com.mg4.launcher.ui.Theme;
import com.mg4.launcher.ui.Ui;
import com.mg4.launcher.ui.WeatherIcon;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 1.0.1.110: Meteo del launcher, al posto dell'app meteo MG. Stessa grafica delle altre schermate: sfondo scelto,
 * pannelli di vetro, testo del tema giorno/notte. A sinistra il tempo di adesso nel punto in cui si trova l'auto,
 * a destra le prossime 24 ore e i prossimi 7 giorni. Dati: Open-Meteo (vedi {@link Weather}); senza rete si vedono
 * gli ultimi salvati. Si aggiorna all'apertura e ogni 15 minuti finché è aperta.
 */
public final class WeatherActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private Theme t;
    private FrameLayout root;
    private LinearLayout content;
    private TextView status;
    private boolean loading;
    private final Runnable tick = () -> refresh(false);

    private int dp(float v) { return Ui.dp(this, v); }

    private static String tr(String it, String en) { return L.it() ? it : en; }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Prefs prefs = new Prefs(this);
        t = Theme.resolve(this, prefs);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        root = new FrameLayout(this);
        // sfondo di serie o personale (24/11/2026, ui/Walls)
        root.setBackground(t.day ? com.mg4.launcher.ui.Walls.day(this, prefs) : com.mg4.launcher.ui.Walls.night(this, prefs));
        LinearLayout col = Ui.column(this);
        col.setPadding(dp(28), dp(20), dp(28), dp(22));

        LinearLayout head = Ui.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = pill("‹", v -> finish());
        back.setTextSize(30);
        head.addView(back, new LinearLayout.LayoutParams(dp(64), dp(64)));
        head.addView(Ui.text(this, tr("Meteo", "Weather"), 34, t.text, Ui.MEDIUM), Ui.margins(Ui.lpWeight(0, -2, 1), dp(18), 0, 0, 0));
        status = Ui.text(this, "", 18, t.sub, Ui.REGULAR);
        head.addView(status, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, 0, dp(16), 0));
        head.addView(pill(tr("Aggiorna", "Refresh"), v -> refresh(true)), new LinearLayout.LayoutParams(-2, dp(60)));
        col.addView(head);

        content = Ui.row(this);
        col.addView(content, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(16), 0, 0));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        Weather.Data d = Weather.cached(this);
        if (d != null) show(d);
        else showMessage(tr("Carico il meteo…", "Loading weather…"));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh(false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(tick);
    }

    private TextView pill(String s, View.OnClickListener l) {
        TextView b = Ui.text(this, s, 20, t.text, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(24), 0, dp(24), 0);
        b.setBackground(Ui.panelBg(Theme.glass(t), dp(32)));
        b.setClickable(true);
        b.setOnClickListener(l);
        return b;
    }

    private View panel(View child, int padH, int padV) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(Ui.panelBg(Theme.glass(t), dp(28)));
        f.setPadding(dp(padH), dp(padV), dp(padH), dp(padV));
        f.addView(child, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    private void refresh(boolean user) {
        main.removeCallbacks(tick);
        Weather.Data cached = Weather.cached(this);
        if (!user && cached != null && System.currentTimeMillis() - cached.fetchedAt < 10 * 60_000 && !Weather.moved(this)) {
            main.postDelayed(tick, 15 * 60_000);
            return;
        }
        if (loading) return;
        loading = true;
        status.setText(tr("aggiorno…", "updating…"));
        new Thread(() -> {
            Weather.Data d = null;
            String err = null;
            try {
                d = Weather.fetch(this);
            } catch (Exception e) {
                err = e.getMessage();
                Diag.error("meteo", String.valueOf(e));
            }
            final Weather.Data fd = d;
            final String fe = err;
            main.post(() -> {
                loading = false;
                if (isFinishing()) return;
                if (fd != null) show(fd);
                else {
                    Weather.Data old = Weather.cached(this);
                    if (old == null) showMessage(tr("Meteo non disponibile: ", "Weather not available: ") + fe);
                    status.setText(tr("non aggiornato · ", "not updated · ") + (fe == null ? "" : fe));
                }
                main.postDelayed(tick, 15 * 60_000);
            });
        }, "mg4-meteo").start();
    }

    private void showMessage(String s) {
        content.removeAllViews();
        TextView v = Ui.text(this, s, 24, t.text, Ui.REGULAR);
        v.setGravity(Gravity.CENTER);
        content.addView(panel(v, 30, 30), new LinearLayout.LayoutParams(-1, -1));
    }

    private static String deg(double v) {
        return Double.isNaN(v) ? "—" : Math.round(v) + "°";
    }

    private void show(Weather.Data d) {
        content.removeAllViews();
        status.setText(tr("aggiornato alle ", "updated at ") + new SimpleDateFormat("HH:mm", Locale.ITALY).format(new Date(d.fetchedAt)));

        // ---- adesso
        LinearLayout now = Ui.column(this);
        TextView place = Ui.text(this, d.place.isEmpty() ? tr("Posizione dell'auto", "Car position") : d.place, 26, t.text, Ui.MEDIUM);
        place.setSingleLine(true);
        now.addView(place);
        LinearLayout big = Ui.row(this);
        big.setGravity(Gravity.CENTER_VERTICAL);
        WeatherIcon ic = new WeatherIcon(this);
        ic.set(d.code, d.day);
        big.addView(ic, new LinearLayout.LayoutParams(dp(150), dp(150)));
        TextView temp = Ui.text(this, deg(d.temp), 118, t.text, Ui.LIGHT);
        temp.setIncludeFontPadding(false);
        big.addView(temp, Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(18), 0, 0, 0));
        now.addView(big, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(6), 0, 0));
        now.addView(Ui.text(this, Weather.describe(d.code), 26, t.text, Ui.REGULAR));
        Weather.Day today = d.days.length > 0 ? d.days[0] : null;
        if (today != null) now.addView(Ui.text(this, tr("Max ", "High ") + deg(today.max) + "   " + tr("Min ", "Low ") + deg(today.min), 21, t.sub, Ui.REGULAR),
                Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(4), 0, 0));
        LinearLayout facts = Ui.column(this);
        facts.addView(fact(tr("Percepita", "Feels like"), deg(d.feels)));
        facts.addView(fact(tr("Umidità", "Humidity"), d.humidity + "%"));
        facts.addView(fact(tr("Vento", "Wind"), Math.round(d.wind) + " km/h " + compass(d.windDir)));
        if (today != null) {
            facts.addView(fact(tr("Alba · tramonto", "Sunrise · sunset"), today.sunrise + " · " + today.sunset));
            facts.addView(fact(tr("Indice UV", "UV index"), String.valueOf(Math.round(today.uv))));
        }
        now.addView(facts, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(18), 0, 0));
        content.addView(panel(now, 30, 24), new LinearLayout.LayoutParams(dp(560), -1));

        // ---- destra: ore e giorni
        LinearLayout right = Ui.column(this);
        LinearLayout hours = Ui.row(this);
        for (Weather.Hour h : d.hours) hours.addView(hourCell(h), new LinearLayout.LayoutParams(dp(92), -2));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.addView(hours);
        LinearLayout hb = Ui.column(this);
        hb.addView(label(tr("PROSSIME 24 ORE", "NEXT 24 HOURS")));
        hb.addView(hs, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(8), 0, 0));
        right.addView(panel(hb, 22, 16), new LinearLayout.LayoutParams(-1, -2));

        LinearLayout days = Ui.column(this);
        days.addView(label(tr("PROSSIMI 7 GIORNI", "NEXT 7 DAYS")));
        double lo = 99, hi = -99;
        for (Weather.Day x : d.days) { lo = Math.min(lo, x.min); hi = Math.max(hi, x.max); }
        for (int i = 0; i < d.days.length; i++) days.addView(dayRow(d.days[i], i, lo, hi), Ui.lpWeight(-1, 0, 1));
        right.addView(panel(days, 22, 14), Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(14), 0, 0));
        content.addView(right, Ui.margins(Ui.lpWeight(0, -1, 1), dp(16), 0, 0, 0));
    }

    private View fact(String k, String v) {
        LinearLayout r = Ui.row(this);
        r.setPadding(0, dp(5), 0, dp(5));
        r.addView(Ui.text(this, k, 20, t.sub, Ui.REGULAR), Ui.lpWeight(0, -2, 1));
        r.addView(Ui.text(this, v, 20, t.text, Ui.MEDIUM));
        return r;
    }

    private TextView label(String s) {
        TextView v = Ui.text(this, s, 16, t.sub, Ui.MEDIUM);
        v.setLetterSpacing(0.05f);
        return v;
    }

    private static String compass(int deg) {
        String[] it = {"N", "NE", "E", "SE", "S", "SO", "O", "NO"}, en = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        int i = Math.round(((deg % 360) + 360) % 360 / 45f) % 8;
        return (L.it() ? it : en)[i];
    }

    private View hourCell(Weather.Hour h) {
        LinearLayout c = Ui.column(this);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        boolean first = System.currentTimeMillis() - h.time < 3600_000 && System.currentTimeMillis() >= h.time;
        c.addView(Ui.text(this, first ? tr("Ora", "Now") : new SimpleDateFormat("HH", Locale.ITALY).format(new Date(h.time)), 18, t.sub, Ui.MEDIUM));
        WeatherIcon ic = new WeatherIcon(this);
        ic.set(h.code, h.day);
        c.addView(ic, Ui.margins(new LinearLayout.LayoutParams(dp(48), dp(48)), 0, dp(6), 0, dp(4)));
        c.addView(Ui.text(this, deg(h.temp), 22, t.text, Ui.MEDIUM));
        TextView r = Ui.text(this, h.rain >= 20 ? h.rain + "%" : " ", 15, 0xFF5AA9FF, Ui.MEDIUM);
        c.addView(r);
        return c;
    }

    private View dayRow(Weather.Day x, int i, double lo, double hi) {
        LinearLayout r = Ui.row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        String name = i == 0 ? tr("Oggi", "Today") : new SimpleDateFormat("EEEE", L.it() ? Locale.ITALIAN : Locale.ENGLISH).format(new Date(x.date));
        name = name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
        r.addView(Ui.text(this, name, 21, t.text, Ui.MEDIUM), new LinearLayout.LayoutParams(dp(160), -2));
        WeatherIcon ic = new WeatherIcon(this);
        ic.set(x.code, true);
        r.addView(ic, new LinearLayout.LayoutParams(dp(40), dp(40)));
        r.addView(Ui.text(this, x.rain >= 20 ? x.rain + "%" : "", 17, 0xFF5AA9FF, Ui.MEDIUM), Ui.margins(new LinearLayout.LayoutParams(dp(64), -2), dp(12), 0, 0, 0));
        r.addView(Ui.text(this, deg(x.min), 20, t.sub, Ui.REGULAR), new LinearLayout.LayoutParams(dp(56), -2));
        r.addView(new RangeBar(x.min, x.max, lo, hi), Ui.margins(Ui.lpWeight(0, dp(10), 1), dp(8), 0, dp(12), 0));
        r.addView(Ui.text(this, deg(x.max), 20, t.text, Ui.MEDIUM), new LinearLayout.LayoutParams(dp(56), -2));
        return r;
    }

    /** Barra minima–massima del giorno sulla scala della settimana, dal blu (freddo) all'arancio (caldo). */
    private final class RangeBar extends View {
        final double a, b, lo, hi;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        RangeBar(double a, double b, double lo, double hi) {
            super(WeatherActivity.this);
            this.a = a; this.b = b; this.lo = lo; this.hi = hi;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            p.setShader(null);
            p.setColor(t.track);
            c.drawRoundRect(new RectF(0, 0, w, h), r, r, p);
            double span = Math.max(1, hi - lo);
            float x0 = (float) ((a - lo) / span * w), x1 = (float) ((b - lo) / span * w);
            if (x1 - x0 < h) x1 = Math.min(w, x0 + h);
            p.setShader(new android.graphics.LinearGradient(0, 0, w, 0, new int[]{0xFF4FA3FF, 0xFF7FD3A8, 0xFFFFC53D, 0xFFFF7A3D}, null,
                    android.graphics.Shader.TileMode.CLAMP));
            c.drawRoundRect(new RectF(x0, 0, x1, h), r, r, p);
        }
    }
}
