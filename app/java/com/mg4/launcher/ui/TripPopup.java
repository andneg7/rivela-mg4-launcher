package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.EnergyMonitor;
import com.mg4.launcher.svc.StartGuard;
import com.mg4.launcher.svc.TripLog;

import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * 02/12/2026 (l'utente, «Riepilogo viaggi», versione 2): riepilogo a fine viaggio, sopra qualsiasi app (come la barra del
 * volume), quando {@link TripLog} vede la marcia in P dopo almeno 1 km. Scheda 980 dp centrata: titolo, giorno e ore,
 * tre numeri grandi (km, kWh/100 km, costo), quattro piccoli (energia, recupero, media, batteria), una nota su clima da
 * remoto e prezzo, il tasto «Chiudi». Si chiude da sola dopo {@value #SHOW_S} s, col tasto o toccando fuori.
 * Si spegne nello Storico viaggi (Energia › Consumi › Viaggi). Log {@code viaggi.popup}.
 */
public final class TripPopup {
    private static final int SHOW_S = 20;
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF, BLUE = 0xFF1F6BFF;
    /** con queste app davanti (retrocamera, modalità tecnica, voce, prima configurazione, aggiornamento) niente popup */
    private static final String[] QUIET = {"com.saicmotor.hmi.aroundview", "com.saicmotor.hmi.engmode", "com.saicmotor.voicevui",
            "com.saicvehicleservice", "com.saicmotor.hmi.setupwizard", "com.abupdate.ota"};
    private static final int TYPE_SYSTEM_ERROR = 2010;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static View shown;
    private static WindowManager wm;

    private TripPopup() { }

    /** da qualsiasi thread */
    public static void show(Context c, TripLog.Trip t) {
        Context app = c.getApplicationContext();
        MAIN.post(() -> showNow(app, t));
    }

    private static final Runnable HIDE = TripPopup::hide;

    public static void hide() {
        MAIN.removeCallbacks(HIDE);
        if (shown != null && wm != null) {
            try {
                wm.removeViewImmediate(shown);
            } catch (Throwable e) {
                Diag.put("viaggi.popup", "non tolto: " + e.getClass().getSimpleName());
            }
        }
        shown = null;
    }

    private static void showNow(Context app, TripLog.Trip t) {
        String top = StartGuard.topPackage(app);
        if (top != null) for (String q : QUIET) if (q.equals(top)) { Diag.put("viaggi.popup", "non mostrato: davanti " + top); return; }
        hide();
        View v = build(app, t);
        wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        int[] types = {WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, TYPE_SYSTEM_ERROR};
        for (int type : types) {
            if (type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY && Build.VERSION.SDK_INT >= 23
                    && !Settings.canDrawOverlays(app)) continue;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.CENTER;
            lp.setTitle("RivelaViaggio");
            try {
                wm.addView(v, lp);
                shown = v;
                MAIN.postDelayed(HIDE, SHOW_S * 1000L);
                Diag.put("viaggi.popup", "mostrato (tipo " + type + ")");
                return;
            } catch (Throwable e) {
                Diag.put("viaggi.popup", "tipo " + type + " rifiutato: " + e.getClass().getSimpleName());
            }
        }
    }

    private static int dp(Context c, float v) { return Ui.dp(c, v); }

    private static View build(Context c, TripLog.Trip t) {
        boolean it = L.it();
        FrameLayout root = new FrameLayout(c) {
            @Override public boolean onTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) { hide(); return true; }
                return super.onTouchEvent(e);
            }
        };
        LinearLayout card = Ui.column(c);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2202430);
        bg.setStroke(Math.max(1, dp(c, 1)), 0x33FFFFFF);
        bg.setCornerRadius(dp(c, 28));
        card.setBackground(bg);
        card.setPadding(dp(c, 40), dp(c, 36), dp(c, 40), dp(c, 32));
        root.addView(card, new FrameLayout.LayoutParams(dp(c, 980), -2));

        card.addView(Ui.oneLine(Ui.text(c, it ? "Viaggio concluso" : "Trip finished", 30, WHITE, Ui.MEDIUM)));
        card.addView(Ui.oneLine(Ui.text(c, when(t), 20, SUB, Ui.REGULAR)), Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(c, 4), 0, 0));

        LinearLayout big = Ui.row(c);
        float p100 = t.per100(), cost = t.cost();
        big(c, big, km(t.km), "km");
        big(c, big, Float.isNaN(p100) ? "—" : f1(p100), "kWh/100 km");
        big(c, big, euro(cost), it ? "costo" : "cost");
        card.addView(big, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(c, 24), 0, 0));

        View line = new View(c);
        line.setBackgroundColor(0x1FFFFFFF);
        card.addView(line, Ui.margins(new LinearLayout.LayoutParams(-1, Math.max(1, dp(c, 1))), 0, dp(c, 22), 0, 0));

        LinearLayout small = Ui.row(c);
        float avg = t.avgKmh();
        small(c, small, it ? "Energia" : "Energy", f1(t.net()) + " kWh");
        small(c, small, it ? "Recuperata" : "Regen", f1(t.regenShown()) + " kWh");
        small(c, small, it ? "Media" : "Average", Float.isNaN(avg) ? "—" : Math.round(avg) + " km/h");
        boolean soc = !Float.isNaN(t.socFrom) && !Float.isNaN(t.socTo);
        small(c, small, it ? "Batteria" : "Battery", soc ? Math.round(t.socFrom) + " % → " + Math.round(t.socTo) + " %" : "—");
        card.addView(small, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(c, 18), 0, 0));

        card.addView(Ui.oneLine(Ui.text(c, note(t), 16, DIM, Ui.REGULAR)), Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(c, 14), 0, 0));

        LinearLayout foot = Ui.row(c);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.addView(Ui.oneLine(Ui.text(c, it ? "Lo storico è in Energia › Consumi › Viaggi" : "History in Energy › Consumption › Trips",
                16, DIM, Ui.REGULAR)), Ui.lpWeight(0, -2, 1));
        TextView close = Ui.oneLine(Ui.text(c, it ? "Chiudi" : "Close", 22, WHITE, Ui.MEDIUM));
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(c, 28), 0, dp(c, 28), 0);
        close.setBackground(Ui.round(BLUE, dp(c, 28)));
        close.setClickable(true);
        close.setOnClickListener(v -> hide());
        foot.addView(close, new LinearLayout.LayoutParams(-2, dp(c, 56)));
        card.addView(foot, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(c, 20), 0, 0));
        return root;
    }

    private static void big(Context c, LinearLayout row, String value, String unit) {
        LinearLayout col = Ui.column(c);
        col.addView(Ui.oneLine(Ui.text(c, value, 52, WHITE, Ui.LIGHT)));   // 52: «1.234,56 €» ci sta nel terzo della scheda
        col.addView(Ui.oneLine(Ui.text(c, unit, 20, SUB, Ui.REGULAR)));
        row.addView(col, Ui.lpWeight(0, -2, 1));
    }

    private static void small(Context c, LinearLayout row, String label, String value) {
        LinearLayout col = Ui.column(c);
        col.addView(Ui.oneLine(Ui.text(c, label, 17, DIM, Ui.REGULAR)));
        col.addView(Ui.oneLine(Ui.text(c, value, 24, WHITE, Ui.REGULAR)));
        row.addView(col, Ui.lpWeight(0, -2, 1));
    }

    /** «mer 2 dic · 07:42 → 08:15 · 33 min» */
    static String when(TripLog.Trip t) {
        SimpleDateFormat d = new SimpleDateFormat("EEE d MMM", L.locale()), h = new SimpleDateFormat("HH:mm", L.locale());
        return d.format(new Date(t.start)) + " · " + h.format(new Date(t.start)) + " → " + h.format(new Date(t.end))
                + " · " + duration(t.end - t.start);
    }

    static String duration(long ms) {
        long m = Math.max(0, ms) / 60_000L;
        return m >= 60 ? (m / 60) + " h " + (m % 60) + " min" : m + " min";
    }

    /** nota: clima da remoto, «Solo guida» e da dove viene il prezzo */
    static String note(TripLog.Trip t) {
        boolean it = L.it();
        StringBuilder b = new StringBuilder();
        if (EnergyMonitor.driveOnly()) b.append(it ? "Solo guida · " : "Driving only · ");
        b.append(it ? "Clima da remoto escluso · " : "Remote climate excluded · ");
        float p = t.priceUsed();
        if (Float.isNaN(p)) b.append(it ? "costo: manca il prezzo dell'energia" : "cost: energy price missing");
        else {
            String ps = String.format(L.locale(), "%.2f", p);
            b.append(it ? "costo con " + ps + " €/kWh" : "cost at " + ps + " €/kWh");
            if (!t.priceFromCharges()) b.append(it ? " (prezzo di casa)" : " (home price)");
            else b.append(it ? " (media ricariche 30 giorni)" : " (30-day charge average)");
        }
        return b.toString();
    }

    static String f1(float v) { return String.format(L.locale(), "%.1f", v); }

    /** km con il separatore delle migliaia: «1.234,5» */
    static String km(float v) { return String.format(L.locale(), "%,.1f", v); }

    static String euro(float v) { return Float.isNaN(v) ? "—" : String.format(L.locale(), "%,.2f €", v); }
}
