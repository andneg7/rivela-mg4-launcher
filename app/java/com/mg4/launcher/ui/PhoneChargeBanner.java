package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Diag;

/**
 * 07/12/2026 (l'utente, Chat T): banner nostro quando il telefono si appoggia sul caricatore wireless (stato 2) o c'è un
 * oggetto estraneo sull'area (stato 5). Il Toast di serie lo manda SystemUI e noi non lo possiamo togliere: questo lo
 * <b>copre</b>. Dalla foto dell'utente (07/12 19:19) il Toast di serie è grigio, circa 737×90 px, al centro dello schermo
 * un po' a destra (x 723–1460, y 308–398 su 1920×720). Il nostro è opaco 800×150 centrato su di lui (spostato di 120 px
 * a destra), sul livello più alto che l'auto accetta. Sparisce da solo dopo {@value #SHOW_S} s (il Toast dura ~3,5 s) o toccandolo.
 * Si accende e si spegne con l'interruttore «Telefono in carica» (Impostazioni › Home e barra › Barra in alto).
 * Log {@code wlc.banner}.
 */
public final class PhoneChargeBanner {
    private static final int SHOW_S = 4;
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, AMBER = 0xFFFFB020;
    private static final int TYPE_SYSTEM_ERROR = 2010;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable HIDE = PhoneChargeBanner::hide;
    private static View shown;
    private static WindowManager wm;

    private PhoneChargeBanner() { }

    /** warn = oggetto estraneo (stato 5); da qualsiasi thread */
    public static void show(Context c, boolean warn) {
        Context app = c.getApplicationContext();
        MAIN.post(() -> showNow(app, warn));
    }

    /** tolta anche alla chiusura della home: banner e ritardo spariscono insieme */
    public static void hide() {
        MAIN.removeCallbacks(HIDE);
        if (shown != null && wm != null) {
            try {
                wm.removeViewImmediate(shown);
            } catch (Throwable e) {
                Diag.put("wlc.banner", "non tolto: " + e.getClass().getSimpleName());
            }
        }
        shown = null;
    }

    private static void showNow(Context app, boolean warn) {
        hide();
        View v = build(app, warn);
        wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        int[] types = {TYPE_SYSTEM_ERROR, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY};   // prima il livello più alto, per stare sopra il Toast
        for (int type : types) {
            if (type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY && Build.VERSION.SDK_INT >= 23
                    && !Settings.canDrawOverlays(app)) continue;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.CENTER;
            lp.x = Ui.dp(app, 120);   // dove sta il Toast di serie (foto del 07/12)
            lp.setTitle("RivelaCaricaWireless");
            try {
                wm.addView(v, lp);
                shown = v;
                MAIN.postDelayed(HIDE, SHOW_S * 1000L);
                Diag.put("wlc.banner", (warn ? "oggetto estraneo" : "in carica") + " · mostrato (tipo " + type + ")");
                return;
            } catch (Throwable e) {
                Diag.put("wlc.banner", "tipo " + type + " rifiutato: " + e.getClass().getSimpleName());
            }
        }
    }

    /** scheda opaca 800×150: icona 44, titolo 32 sp (~43 px), riga sotto 22 sp (~29 px); colonna di testo 676 px, testi lunghi con «…» */
    private static View build(Context c, boolean warn) {
        boolean it = L.it();
        FrameLayout root = new FrameLayout(c);
        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(c, 150));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF202430);
        bg.setStroke(Math.max(1, Ui.dp(c, 1)), warn ? 0x99FFB020 : 0x33FFFFFF);
        bg.setCornerRadius(Ui.dp(c, 28));
        row.setBackground(bg);
        row.setPadding(Ui.dp(c, 28), Ui.dp(c, 22), Ui.dp(c, 32), Ui.dp(c, 22));
        row.addView(Ui.icon(c, warn ? R.drawable.ic_phone_charge_warn : R.drawable.ic_phone_charge, warn ? AMBER : WHITE, 44));
        LinearLayout col = Ui.column(c);
        col.addView(Ui.oneLine(Ui.text(c, warn ? (it ? "Oggetto sul caricatore" : "Object on the charger")
                : (it ? "Telefono in carica" : "Phone charging"), 32, WHITE, Ui.MEDIUM)));
        col.addView(Ui.oneLine(Ui.text(c, warn ? (it ? "Controlla l'area di ricarica del telefono" : "Check the phone charging area")
                : (it ? "Ricarica wireless attiva" : "Wireless charging is on"), 22, SUB, Ui.REGULAR)),
                Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, Ui.dp(c, 2), 0, 0));
        row.addView(col, Ui.margins(new LinearLayout.LayoutParams(Ui.dp(c, 676), -2), Ui.dp(c, 20), 0, 0, 0));
        root.addView(row, new FrameLayout.LayoutParams(Ui.dp(c, 800), -2));
        root.setClickable(true);
        root.setOnClickListener(x -> hide());
        return root;
    }
}
