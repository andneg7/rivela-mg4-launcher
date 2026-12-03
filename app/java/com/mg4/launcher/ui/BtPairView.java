package com.mg4.launcher.ui;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.BtDevices;
import com.mg4.launcher.svc.BtPairing;

import java.util.List;
import java.util.Locale;

/**
 * Chat D, 20/11/2026: «Abbina un nuovo telefono» nello stile del launcher (anteprima approvata dall'utente 20/11 23:52).
 * Tre momenti nella stessa schermata: ricerca (dal telefono: auto visibile con il conto alla rovescia; dall'auto:
 * telefoni vicini con «Abbina»), codice da confermare, esito. Si apre sopra la schermata Bluetooth ({@link BtDevicesView}).
 */
final class BtPairView extends FrameLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF;
    private static final int SEG = 0x29FFFFFF, TILE = 0x1FFFFFFF;
    private static final int BLUE = 0xFF1F6BFF, GREEN = 0xFF40D680;

    private final Theme t;
    private final Runnable onClose;
    private final FrameLayout stage;
    private final View searchPage;
    private final LinearLayout nearList;
    private final TextView searchingTx, visibleTx, nearEmpty;
    private final View visibleDot;
    private String waitingFor;     // telefono scelto con «Abbina», in attesa della richiesta
    private boolean finished;

    BtPairView(Context c, Theme t, Runnable onClose) {
        super(c);
        this.t = t;
        this.onClose = onClose;
        setClickable(true);

        LinearLayout main = Ui.column(c);
        addView(main, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout top = Ui.row(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout back = new FrameLayout(c);
        back.setBackground(NewHomeView.pressChip(c, SEG, 36, t));
        back.addView(Ui.icon(c, R.drawable.ic_chev_left, WHITE, 36), new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
        back.setClickable(true);
        back.setContentDescription(tr("Indietro", "Back"));
        back.setOnClickListener(v -> close());
        top.addView(back, new LinearLayout.LayoutParams(dp(72), dp(72)));
        top.addView(Ui.text(c, tr("Abbina un nuovo telefono", "Pair a new phone"), 36, WHITE, Ui.MEDIUM),
                Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(24), 0, 0, 0));
        main.addView(top, new LinearLayout.LayoutParams(-1, dp(84)));

        stage = new FrameLayout(c);
        main.addView(stage, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(16), 0, 0));

        // ---------------- ricerca
        LinearLayout search = Ui.row(c);
        searchPage = search;

        LinearLayout left = Ui.column(c);
        left.setBackground(NewHomeView.glass(c, 30));
        left.setPadding(dp(36), dp(26), dp(36), dp(24));
        left.addView(Ui.text(c, tr("Dal telefono", "From the phone"), 28, WHITE, Ui.MEDIUM));
        left.addView(step(c, "1", tr("Apri le impostazioni Bluetooth del telefono", "Open the phone's Bluetooth settings")),
                Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(22), 0, 0));
        left.addView(step(c, "2", tr("Cerca e tocca il nome dell'auto:", "Find and tap the car's name:")),
                Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(18), 0, 0));
        TextView carName = Ui.oneLine(Ui.text(c, BtDevices.carName(), 30, WHITE, Ui.MEDIUM));
        carName.setPadding(dp(22), dp(10), dp(22), dp(10));
        carName.setBackground(Ui.round(0x2EFFFFFF, dp(18)));
        left.addView(carName, Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(64), dp(12), 0, 0));
        left.addView(step(c, "3", tr("Conferma lo stesso codice sui due schermi", "Confirm the same code on both screens")),
                Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(18), 0, 0));
        left.addView(new View(c), Ui.lpWeight(-1, 0, 1));
        LinearLayout vis = Ui.row(c);
        vis.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable vg = Ui.round(0x3C1F6BFF, dp(24));
        vg.setStroke(dp(2), 0x8C1F6BFF);
        vis.setBackground(vg);
        vis.setPadding(dp(26), dp(12), dp(14), dp(12));
        visibleDot = new View(c);
        visibleDot.setBackground(Ui.round(GREEN, dp(16)));
        vis.addView(visibleDot, new LinearLayout.LayoutParams(dp(30), dp(30)));
        visibleTx = Ui.text(c, "", 23, SUB, Ui.REGULAR);
        visibleTx.setLineSpacing(0, 1.1f);
        vis.addView(visibleTx, Ui.margins(Ui.lpWeight(0, -2, 1), dp(20), 0, dp(12), 0));
        TextView more = button(c, tr("+2 min", "+2 min"), SEG, 0);
        more.setOnClickListener(v -> {
            BtPairing.setVisible(BtPairing.VISIBLE_S);
            tickVisible();
        });
        vis.addView(more, new LinearLayout.LayoutParams(-2, dp(68)));
        left.addView(vis, new LinearLayout.LayoutParams(-1, -2));
        search.addView(left, Ui.lpWeight(0, -1, 0.9f));

        LinearLayout right = Ui.column(c);
        right.setBackground(NewHomeView.glass(c, 30));
        right.setPadding(dp(30), dp(26), dp(30), dp(20));
        LinearLayout rh = Ui.row(c);
        rh.setGravity(Gravity.CENTER_VERTICAL);
        rh.addView(Ui.oneLine(Ui.text(c, tr("Oppure dall'auto: telefoni vicini", "Or from the car: nearby phones"), 28, WHITE, Ui.MEDIUM)),
                Ui.lpWeight(0, -2, 1));
        searchingTx = Ui.text(c, "", 22, DIM, Ui.REGULAR);
        rh.addView(searchingTx);
        right.addView(rh, new LinearLayout.LayoutParams(-1, -2));
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(OVER_SCROLL_NEVER);
        nearList = Ui.column(c);
        sv.addView(nearList, new FrameLayout.LayoutParams(-1, -2));
        FrameLayout listWrap = new FrameLayout(c);
        listWrap.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        nearEmpty = Ui.text(c, tr("Cerco i telefoni vicini…", "Looking for nearby phones…"), 24, SUB, Ui.REGULAR);
        nearEmpty.setPadding(dp(4), dp(20), dp(4), dp(20));
        listWrap.addView(nearEmpty, new FrameLayout.LayoutParams(-1, -2));
        right.addView(listWrap, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(14), 0, 0));
        right.addView(Ui.oneLine(Ui.text(c, tr("Si vedono solo i telefoni con il Bluetooth aperto",
                "Only phones with Bluetooth settings open are shown"), 21, DIM, Ui.REGULAR)), Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(10), 0, 0));
        search.addView(right, Ui.margins(Ui.lpWeight(0, -1, 1.1f), dp(28), 0, 0, 0));
        stage.addView(search, new FrameLayout.LayoutParams(-1, -1));
    }

    // ---------------- ciclo di vita

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            tickVisible();
            postDelayed(this, 1000);
        }
    };

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        boolean ok = BtPairing.start(getContext(), listener);
        if (!ok) {
            showResult(false, tr("Il Bluetooth è spento", "Bluetooth is off"),
                    tr("Accendilo con l'interruttore della schermata Bluetooth e riprova.", "Turn it on with the switch on the Bluetooth screen and try again."));
            return;
        }
        post(ticker);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(ticker);
        BtPairing.stop();
        super.onDetachedFromWindow();
    }

    private void close() {
        onClose.run();
    }

    private void tickVisible() {
        long left = BtPairing.visibleLeft();
        boolean on = left > 0;
        visibleDot.setBackground(Ui.round(on ? GREEN : 0x66FFFFFF, dp(16)));
        long s = (left + 999) / 1000;
        visibleTx.setText(on
                ? tr("L'auto è visibile\nancora ", "The car is visible\n") + String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60) + (L.it() ? "" : " left")
                : tr("L'auto non è più visibile\ntocca +2 min", "The car is no longer visible\ntap +2 min"));
    }

    // ---------------- eventi dell'abbinamento (sul thread principale)

    private final BtPairing.Listener listener = new BtPairing.Listener() {
        @Override public void found(List<BtPairing.Found> phones) {
            if (finished) return;
            nearList.removeAllViews();
            nearEmpty.setVisibility(phones.isEmpty() ? VISIBLE : GONE);
            for (BtPairing.Found f : phones)
                nearList.addView(nearCard(f), Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, nearList.getChildCount() == 0 ? 0 : dp(14), 0, 0));
        }

        @Override public void request(String address, String name, int variant, int key) {
            if (finished) return;
            showCode(address, name, variant, key);
        }

        @Override public void bond(String address, String name, int state) {
            if (finished) return;
            if (state == BluetoothDevice.BOND_BONDING) {
                if (waitingFor == null) waitingFor = address;
                return;
            }
            if (state == BluetoothDevice.BOND_BONDED) {
                showResult(true, String.format(tr("%s è abbinato", "%s is paired"), name),
                        tr("Vivavoce e musica si collegano da soli tra qualche secondo", "Hands-free and music will connect by themselves in a few seconds"));
            } else if (address.equals(waitingFor) || searchPage.getVisibility() != VISIBLE) {
                showResult(false, tr("Abbinamento non riuscito", "Pairing failed"),
                        tr("Riprova: tieni aperte le impostazioni Bluetooth del telefono e conferma il codice su tutti e due.",
                                "Try again: keep the phone's Bluetooth settings open and confirm the code on both."));
            }
        }

        @Override public void searching(boolean on) {
            searchingTx.setText(on ? tr("↻ Cerco…", "↻ Searching…") : "");
        }
    };

    // ---------------- i tre momenti

    private View nearCard(BtPairing.Found f) {
        Context c = getContext();
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(20), dp(16), dp(20), dp(16));
        r.setBackground(Ui.round(TILE, dp(22)));
        FrameLayout ic = new FrameLayout(c);
        ic.setBackground(Ui.round(0x1EFFFFFF, dp(40)));
        ic.addView(Ui.icon(c, R.drawable.ic_smartphone, SUB, 36), new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
        r.addView(ic, new LinearLayout.LayoutParams(dp(80), dp(80)));
        LinearLayout tx = Ui.column(c);
        tx.addView(Ui.oneLine(Ui.text(c, f.name, 28, WHITE, Ui.MEDIUM)));
        tx.addView(signalBars(c, f.bars()), Ui.margins(new LinearLayout.LayoutParams(-2, dp(28)), 0, dp(8), 0, 0));
        r.addView(tx, Ui.margins(Ui.lpWeight(0, -2, 1), dp(24), 0, dp(16), 0));
        TextView b = button(c, tr("Abbina", "Pair"), BLUE, dp(170));
        b.setOnClickListener(v -> {
            waitingFor = f.address;
            if (BtPairing.pair(f.address)) showWaiting(f.name);
            else Confirm.toast(this, t, tr("Non è riuscito, riprova", "It didn't work, try again"));
        });
        r.addView(b, new LinearLayout.LayoutParams(-2, dp(70)));
        return r;
    }

    private LinearLayout centerPanel() {
        LinearLayout p = Ui.column(getContext());
        p.setGravity(Gravity.CENTER);
        p.setBackground(NewHomeView.glass(getContext(), 30));
        p.setPadding(dp(40), dp(24), dp(40), dp(24));
        return p;
    }

    private void swap(View page) {
        searchPage.setVisibility(GONE);
        for (int i = stage.getChildCount() - 1; i >= 0; i--) if (stage.getChildAt(i) != searchPage) stage.removeViewAt(i);
        stage.addView(page, new FrameLayout.LayoutParams(-1, -1));
    }

    private void showWaiting(String name) {
        Context c = getContext();
        LinearLayout p = centerPanel();
        p.addView(Ui.text(c, String.format(tr("Abbino %s…", "Pairing %s…"), name), 36, WHITE, Ui.MEDIUM));
        p.addView(Ui.text(c, tr("Tra poco compare il codice: tieni il telefono a portata di mano", "The code will appear shortly: keep the phone at hand"),
                26, SUB, Ui.REGULAR), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(18), 0, 0));
        TextView cancel = button(c, tr("Annulla", "Cancel"), SEG, dp(300));
        cancel.setOnClickListener(v -> close());
        p.addView(cancel, Ui.margins(new LinearLayout.LayoutParams(-2, dp(84)), 0, dp(44), 0, 0));
        swap(p);
    }

    private void showCode(String address, String name, int variant, int key) {
        Context c = getContext();
        waitingFor = address;
        boolean typeOnPhone = variant == BtPairing.VARIANT_DISPLAY_PASSKEY || variant == BtPairing.VARIANT_DISPLAY_PIN;
        String code = variant == BtPairing.VARIANT_PIN ? "0000"
                : key < 0 ? null : variant == BtPairing.VARIANT_DISPLAY_PIN ? String.valueOf(key)
                : String.format(Locale.ROOT, "%06d", key).replaceAll("(\\d{3})(\\d{3})", "$1 $2");
        LinearLayout p = centerPanel();
        p.addView(Ui.oneLine(Ui.text(c, String.format(tr("%s vuole collegarsi", "%s wants to connect"), name), 34, WHITE, Ui.MEDIUM)));
        String hint = variant == BtPairing.VARIANT_PIN || typeOnPhone ? tr("Scrivi questo codice sul telefono", "Type this code on the phone")
                : code == null ? tr("Conferma per abbinare il telefono", "Confirm to pair the phone")
                : tr("Controlla che sul telefono ci sia lo stesso codice", "Check that the phone shows the same code");
        p.addView(Ui.text(c, hint, 26, SUB, Ui.REGULAR), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(12), 0, 0));
        if (code != null) {
            TextView ct = Ui.text(c, code, 80, WHITE, Ui.MEDIUM);
            ct.setGravity(Gravity.CENTER);
            ct.setIncludeFontPadding(false);
            ct.setBackground(Ui.round(0x24FFFFFF, dp(30)));
            ct.setPadding(dp(60), dp(26), dp(60), dp(26));
            p.addView(ct, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(26), 0, 0));
        }
        LinearLayout row = Ui.row(c);
        TextView no = button(c, tr("Annulla", "Cancel"), SEG, dp(300));
        no.setOnClickListener(v -> {
            BtPairing.answer(address, variant, false);
            close();
        });
        row.addView(no, new LinearLayout.LayoutParams(-2, dp(84)));
        if (!typeOnPhone) {
            TextView yes = button(c, tr("Conferma", "Confirm"), 0xFF2EBF68, dp(300));
            yes.setOnClickListener(v -> {
                BtPairing.answer(address, variant, true);
                yes.setEnabled(false);
                yes.setAlpha(0.5f);
            });
            row.addView(yes, Ui.margins(new LinearLayout.LayoutParams(-2, dp(84)), dp(28), 0, 0, 0));
        }
        p.addView(row, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(32), 0, 0));
        p.addView(Ui.text(c, tr("Poi conferma anche sul telefono e consenti la rubrica e le chiamate",
                "Then confirm on the phone too and allow contacts and calls"), 22, DIM, Ui.REGULAR), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(22), 0, 0));
        swap(p);
    }

    private void showResult(boolean ok, String title, String text) {
        Context c = getContext();
        finished = ok;
        LinearLayout p = centerPanel();
        TextView mark = Ui.text(c, ok ? "✓" : "!", 64, WHITE, Ui.MEDIUM);
        mark.setGravity(Gravity.CENTER);
        mark.setIncludeFontPadding(false);
        mark.setBackground(Ui.round(ok ? GREEN : 0xFFE0565B, dp(70)));
        p.addView(mark, new LinearLayout.LayoutParams(dp(140), dp(140)));
        p.addView(Ui.oneLine(Ui.text(c, title, 38, WHITE, Ui.MEDIUM)), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(30), 0, 0));
        p.addView(Ui.text(c, text, 26, SUB, Ui.REGULAR), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(14), 0, 0));
        TextView done = button(c, ok ? tr("Fatto", "Done") : tr("Riprova", "Try again"), BLUE, dp(300));
        done.setOnClickListener(v -> {
            if (ok) {
                close();
                return;
            }
            waitingFor = null;
            for (int i = stage.getChildCount() - 1; i >= 0; i--) if (stage.getChildAt(i) != searchPage) stage.removeViewAt(i);
            searchPage.setVisibility(VISIBLE);
            BtPairing.stop();
            BtPairing.start(getContext(), listener);
        });
        p.addView(done, Ui.margins(new LinearLayout.LayoutParams(-2, dp(84)), 0, dp(36), 0, 0));
        swap(p);
    }

    // ---------------- pezzi grafici

    /** Quattro tacche del segnale (accese quelle fino a {@code bars}), come sul cellulare. */
    private View signalBars(Context c, int bars) {
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.BOTTOM);
        r.setContentDescription(String.format(tr("Segnale %d su 4", "Signal %d of 4"), bars));
        for (int k = 0; k < 4; k++) {
            View b = new View(c);
            b.setBackground(Ui.round(k < bars ? WHITE : 0x46FFFFFF, dp(3)));
            r.addView(b, Ui.margins(new LinearLayout.LayoutParams(dp(10), dp(10 + k * 6)), k == 0 ? 0 : dp(5), 0, 0, 0));
        }
        return r;
    }

    private View step(Context c, String n, String text) {
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView num = Ui.text(c, n, 24, WHITE, Ui.MEDIUM);
        num.setGravity(Gravity.CENTER);
        num.setIncludeFontPadding(false);
        num.setBackground(Ui.round(BLUE, dp(24)));
        r.addView(num, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView tx = Ui.text(c, text, 25, SUB, Ui.REGULAR);
        r.addView(tx, Ui.margins(Ui.lpWeight(0, -2, 1), dp(16), 0, 0, 0));
        return r;
    }

    private TextView button(Context c, String s, int color, int minW) {
        TextView b = Ui.oneLine(Ui.text(c, s, 26, WHITE, Ui.MEDIUM));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(30), 0, dp(30), 0);
        if (minW > 0) b.setMinWidth(minW);
        b.setBackground(NewHomeView.pressChip(c, color, 40, t));
        b.setClickable(true);
        return b;
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private static String tr(String it, String en) {
        return L.it() ? it : en;
    }
}
