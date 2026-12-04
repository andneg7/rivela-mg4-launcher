package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.ConnClient;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.NavClient;
import com.mg4.launcher.svc.VehicleClient;

import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * 1.0.1.125: schermata di riserva, solo se la home non si riesce a costruire (errore scritto nel log).
 * Orologio, un messaggio e tre tasti: riprova, home MG originale, impostazioni. Niente dati dell'auto.
 */
public final class SafeHome extends LinearLayout implements HomeScreen {
    private final TextView clock;

    public SafeHome(Context c, Theme t, Runnable retry, Runnable mgHome, Runnable settings) {
        super(c);
        boolean it = L.it();
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setBackground(Ui.screenBg(t));

        clock = Ui.text(c, "", 64, t.text, Ui.LIGHT);
        clock.setGravity(Gravity.CENTER);
        addView(clock, Ui.lp(-2, -2));

        TextView title = Ui.text(c, it ? "La home non si è aperta" : "The home screen didn't open", 26, t.text, Ui.MEDIUM);
        title.setGravity(Gravity.CENTER);
        addView(title, Ui.margins(Ui.lp(-2, -2), 0, Ui.dp(c, 24), 0, Ui.dp(c, 8)));

        TextView sub = Ui.text(c, it ? "L'errore è nel log. Puoi riprovare, aprire la home MG o le impostazioni."
                : "The error is in the log. You can retry, open the MG home or the settings.", 18, t.sub, Ui.REGULAR);
        sub.setGravity(Gravity.CENTER);
        addView(sub, Ui.lp(-2, -2));

        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.CENTER);
        row.addView(button(c, t, it ? "Riprova" : "Retry", true, retry));
        row.addView(button(c, t, it ? "Home MG" : "MG home", false, mgHome));
        row.addView(button(c, t, it ? "Impostazioni" : "Settings", false, settings));
        addView(row, Ui.margins(Ui.lp(-2, -2), 0, Ui.dp(c, 36), 0, 0));
        updateClock();
    }

    private static TextView button(Context c, Theme t, String label, boolean main, Runnable r) {
        TextView b = Ui.text(c, label, 20, main ? t.onAccent : t.text, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.dp(c, 36), 0, Ui.dp(c, 36), 0);
        b.setBackground(Ui.pressable(c, main ? t.accent : t.chip, 28, t));
        b.setOnClickListener(v -> { if (r != null) r.run(); });
        LinearLayout.LayoutParams p = Ui.lp(-2, Ui.dp(c, 64));
        p.leftMargin = p.rightMargin = Ui.dp(c, 10);
        b.setLayoutParams(p);
        b.setTypeface(Ui.MEDIUM, Typeface.NORMAL);
        return b;
    }

    @Override public void onVehicle(VehicleClient.State s) { }

    @Override public void onConn(ConnClient.State s) { }

    @Override public void onMedia(MediaClient.State m) { }

    @Override public void onNav(NavClient.State n) { }

    @Override public void applyCarLook() { }

    @Override public void refreshNav() { }

    @Override public void updateClock() {
        clock.setText(new SimpleDateFormat("HH:mm", L.locale()).format(new Date()));
    }

    /** uguale a quello letto dall'auto, così il cambio di lato non ricostruisce questa schermata */
    @Override public boolean isRightHand() {
        Boolean k = com.mg4.launcher.svc.CarFeatures.knownRhd(getContext());
        return k != null && k;
    }

    @Override public boolean closePopup() { return false; }
}
