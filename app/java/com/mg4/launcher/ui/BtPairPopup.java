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
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.BtPairing;
import com.mg4.launcher.svc.Diag;

import java.util.Locale;

/**
 * Chat T, 01/12/2026 (l'utente 21:27 «Voglio la nostra grafica»): la richiesta di abbinamento Bluetooth che arriva da
 * sola (telefono che si riabbina, MG4Link che chiede l'abbinamento) si vede in questa finestra al posto di quella MG.
 * Stessi testi e codice della schermata «Abbina un nuovo telefono» ({@link BtPairView}), in un riquadro al centro
 * sopra qualsiasi app. Dopo «Conferma» aspetta l'esito, mostra «Telefono abbinato» e si chiude da sola.
 * La finestra si aggiunge solo quando serve e si toglie alla chiusura (niente resta registrato).
 */
public final class BtPairPopup {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF;
    private static final int SEG = 0x29FFFFFF, BLUE = 0xFF1F6BFF, GREEN = 0xFF40D680, CONFIRM = 0xFF2EBF68, RED = 0xFFE0565B;
    private static final int TYPE_SYSTEM_ERROR = 2010;
    /** senza risposta la richiesta scade (circa 30 s): la finestra si toglie comunque */
    private static final long TIMEOUT_MS = 45_000;
    private static final long CLOSE_OK_MS = 2500, CLOSE_FAIL_MS = 5000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WindowManager wm;
    private static FrameLayout root;
    private static String address;
    private static boolean confirmed;
    private static final Runnable CLOSE = BtPairPopup::close;

    private BtPairPopup() { }

    /**
     * Mostra la richiesta (dal thread principale). false se la finestra non si può aggiungere: in quel caso la
     * richiesta va lasciata alla finestra MG.
     */
    public static boolean show(Context c, String addr, String name, int variant, int key) {
        Context app = c.getApplicationContext();
        if (root == null && !add(app)) return false;
        address = addr;
        confirmed = false;
        fill(app, codePanel(app, addr, name, variant, key));
        MAIN.removeCallbacks(CLOSE);
        MAIN.postDelayed(CLOSE, TIMEOUT_MS);
        return true;
    }

    /** Esito dell'abbinamento (dal thread principale): conta solo per il telefono della finestra aperta. */
    public static void bond(String addr, String name, int state) {
        if (root == null || address == null || !address.equals(addr)) return;
        Context c = root.getContext();
        if (state == android.bluetooth.BluetoothDevice.BOND_BONDED) {
            fill(c, resultPanel(c, true, tr("Telefono abbinato", "Phone paired"),
                    String.format(tr("%s è collegato all'auto", "%s is connected to the car"), name)));
            MAIN.removeCallbacks(CLOSE);
            MAIN.postDelayed(CLOSE, CLOSE_OK_MS);
        } else if (state == android.bluetooth.BluetoothDevice.BOND_NONE) {
            fill(c, resultPanel(c, false, tr("Abbinamento non riuscito", "Pairing failed"),
                    confirmed ? tr("Riprova dal telefono", "Try again from the phone")
                            : tr("Richiesta annullata o scaduta", "Request cancelled or expired")));
            MAIN.removeCallbacks(CLOSE);
            MAIN.postDelayed(CLOSE, CLOSE_FAIL_MS);
        }
    }

    public static void close() {
        MAIN.removeCallbacks(CLOSE);
        if (root != null && wm != null) {
            try {
                wm.removeViewImmediate(root);
            } catch (Throwable e) {
                Diag.put("bt.finestra", "chiusura: " + e.getClass().getSimpleName());
            }
        }
        root = null;
        address = null;
        confirmed = false;
    }

    // ---------------- finestra

    private static boolean add(Context app) {
        wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        FrameLayout r = new FrameLayout(app);
        r.setBackgroundColor(0x99000000);   // schermo velato sotto il riquadro, come le finestre MG
        r.setClickable(true);               // i tocchi fuori dal riquadro non passano all'app sotto
        int[] types = {TYPE_SYSTEM_ERROR, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY};
        for (int type : types) {
            if (type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY && Build.VERSION.SDK_INT >= 23
                    && !Settings.canDrawOverlays(app)) continue;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.setTitle("RivelaAbbinamento");
            try {
                wm.addView(r, lp);
                root = r;
                Diag.put("bt.finestra", "aperta (tipo " + type + ")");
                return true;
            } catch (Throwable e) {
                Diag.put("bt.finestra", "tipo " + type + " rifiutato: " + e.getClass().getSimpleName());
            }
        }
        Diag.put("bt.finestra", "non disponibile: resta la finestra MG");
        return false;
    }

    private static void fill(Context c, View panel) {
        if (root == null) return;
        root.removeAllViews();
        GradientDrawable card = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xF2141C28, 0xF20B111A});
        card.setCornerRadius(dp(c, 40));
        card.setStroke(Math.max(1, dp(c, 1)), 0x33FFFFFF);
        panel.setBackground(card);
        panel.setClickable(true);
        root.addView(panel, new FrameLayout.LayoutParams(dp(c, 1040), -2, Gravity.CENTER));
    }

    /** come BtPairView.showCode: titolo, spiegazione, codice grande, Annulla / Conferma, nota per il telefono */
    private static LinearLayout codePanel(Context c, String addr, String name, int variant, int key) {
        boolean typeOnPhone = variant == BtPairing.VARIANT_DISPLAY_PASSKEY || variant == BtPairing.VARIANT_DISPLAY_PIN;
        String code = variant == BtPairing.VARIANT_PIN ? "0000"
                : key < 0 ? null : variant == BtPairing.VARIANT_DISPLAY_PIN ? String.valueOf(key)
                : String.format(Locale.ROOT, "%06d", key).replaceAll("(\\d{3})(\\d{3})", "$1 $2");
        LinearLayout p = panel(c);
        p.addView(Ui.oneLine(Ui.text(c, String.format(tr("%s vuole collegarsi", "%s wants to connect"), name), 34, WHITE, Ui.MEDIUM)),
                new LinearLayout.LayoutParams(-2, -2));
        String hint = variant == BtPairing.VARIANT_PIN || typeOnPhone ? tr("Scrivi questo codice sul telefono", "Type this code on the phone")
                : code == null ? tr("Conferma per abbinare il telefono", "Confirm to pair the phone")
                : tr("Controlla che sul telefono ci sia lo stesso codice", "Check that the phone shows the same code");
        p.addView(Ui.oneLine(Ui.text(c, hint, 26, SUB, Ui.REGULAR)), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(c, 12), 0, 0));
        if (code != null) {
            TextView ct = Ui.text(c, code, 80, WHITE, Ui.MEDIUM);
            ct.setGravity(Gravity.CENTER);
            ct.setIncludeFontPadding(false);
            ct.setBackground(Ui.round(0x24FFFFFF, dp(c, 30)));
            ct.setPadding(dp(c, 60), dp(c, 26), dp(c, 60), dp(c, 26));
            p.addView(ct, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(c, 26), 0, 0));
        }
        LinearLayout row = Ui.row(c);
        TextView no = button(c, tr("Annulla", "Cancel"), SEG);
        no.setOnClickListener(v -> {
            BtPairing.answer(addr, variant, false);
            Diag.put("bt.finestra", "annullata");
            close();
        });
        row.addView(no, new LinearLayout.LayoutParams(-2, dp(c, 84)));
        if (!typeOnPhone) {
            TextView yes = button(c, tr("Conferma", "Confirm"), CONFIRM);
            yes.setOnClickListener(v -> {
                BtPairing.answer(addr, variant, true);
                confirmed = true;
                yes.setText(tr("Abbinamento…", "Pairing…"));
                yes.setEnabled(false);
                yes.setAlpha(0.5f);
            });
            row.addView(yes, Ui.margins(new LinearLayout.LayoutParams(-2, dp(c, 84)), dp(c, 28), 0, 0, 0));
        }
        p.addView(row, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(c, 32), 0, 0));
        p.addView(Ui.oneLine(Ui.text(c, tr("Poi conferma anche sul telefono e consenti la rubrica e le chiamate",
                "Then confirm on the phone too and allow contacts and calls"), 22, DIM, Ui.REGULAR)),
                Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(c, 22), 0, 0));
        return p;
    }

    private static LinearLayout resultPanel(Context c, boolean ok, String title, String text) {
        LinearLayout p = panel(c);
        TextView mark = Ui.text(c, ok ? "✓" : "!", 64, WHITE, Ui.MEDIUM);
        mark.setGravity(Gravity.CENTER);
        mark.setIncludeFontPadding(false);
        mark.setBackground(Ui.round(ok ? GREEN : RED, dp(c, 70)));
        p.addView(mark, new LinearLayout.LayoutParams(dp(c, 140), dp(c, 140)));
        p.addView(Ui.oneLine(Ui.text(c, title, 38, WHITE, Ui.MEDIUM)), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(c, 30), 0, 0));
        p.addView(Ui.oneLine(Ui.text(c, text, 26, SUB, Ui.REGULAR)), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(c, 14), 0, 0));
        TextView done = button(c, tr("Chiudi", "Close"), BLUE);
        done.setOnClickListener(v -> close());
        p.addView(done, Ui.margins(new LinearLayout.LayoutParams(-2, dp(c, 84)), 0, dp(c, 32), 0, 0));
        return p;
    }

    private static LinearLayout panel(Context c) {
        LinearLayout p = Ui.column(c);
        p.setGravity(Gravity.CENTER_HORIZONTAL);
        p.setPadding(dp(c, 48), dp(c, 40), dp(c, 48), dp(c, 40));
        return p;
    }

    private static TextView button(Context c, String s, int color) {
        TextView b = Ui.oneLine(Ui.text(c, s, 26, WHITE, Ui.MEDIUM));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 30), 0, dp(c, 30), 0);
        b.setMinWidth(dp(c, 300));
        int r = dp(c, 40);   // riquadro scuro: tocco chiaro come di notte
        b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF),
                Ui.round(color, r), Ui.round(0xFFFFFFFF, r)));
        b.setClickable(true);
        return b;
    }

    private static int dp(Context c, float v) {
        return Ui.dp(c, v);
    }

    private static String tr(String it, String en) {
        return L.it() ? it : en;
    }
}
