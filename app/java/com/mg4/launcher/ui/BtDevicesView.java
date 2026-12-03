package com.mg4.launcher.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.BtDevices;

import java.util.List;

/**
 * Chat D, 18/11/2026: schermata Bluetooth nello stile del launcher (anteprima approvata dall'utente il 17/11 23:59),
 * al posto della schermata Telefono MG. Si apre da «Cambia ›» della Musica Bluetooth. A sinistra i telefoni abbinati
 * (Collega / Scollega, pressione lunga = togli dall'elenco), a destra il nome dell'auto e «Abbina un nuovo telefono»
 * (per ora apre l'abbinamento MG). In alto la freccia indietro e l'interruttore del Bluetooth.
 */
final class BtDevicesView extends FrameLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF;
    private static final int SEG = 0x29FFFFFF, TILE = 0x1FFFFFFF, TILE_ON = 0x3DFFFFFF, CHIP = 0x2EFFFFFF;
    private static final int BLUE = 0xFF1F6BFF, GREEN = 0xFF40D680;
    private static final long REFRESH_MS = 2000;

    private final Theme t;
    private final FrameLayout overlay;
    private final Runnable onClose, onPairNew;
    private final LinearLayout list;
    private final TextView countTx, carNameTx, switchTx;
    private final FrameLayout switchTrack;
    private final View switchKnob;
    private String busy;          // indirizzo del telefono con un comando in corso
    private boolean switchBusy;
    private String lastSig = "";

    BtDevicesView(Context c, Theme t, FrameLayout overlay, Runnable onClose, Runnable onPairNew) {
        this(c, t, overlay, onClose, onPairNew, false);
    }

    /**
     * Chat N, 22/11/2026: {@code inSettings} = dentro il pannello di destra delle Impostazioni (sezione Bluetooth):
     * niente freccia indietro né titolo grande (li mette già la pagina delle Impostazioni). Il resto è uguale.
     */
    BtDevicesView(Context c, Theme t, FrameLayout overlay, Runnable onClose, Runnable onPairNew, boolean inSettings) {
        super(c);
        this.t = t;
        this.overlay = overlay;
        this.onClose = onClose;
        this.onPairNew = onPairNew;
        setClickable(true);

        LinearLayout main = Ui.column(c);
        addView(main, new FrameLayout.LayoutParams(-1, -1));

        // ---- intestazione
        LinearLayout top = Ui.row(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout back = new FrameLayout(c);
        back.setBackground(NewHomeView.pressChip(c, SEG, 36, t));
        back.addView(Ui.icon(c, R.drawable.ic_chev_left, WHITE, 36), new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
        back.setClickable(true);
        back.setContentDescription(tr("Indietro", "Back"));
        back.setOnClickListener(v -> onClose.run());
        top.addView(back, new LinearLayout.LayoutParams(dp(72), dp(72)));
        TextView bigTitle = Ui.text(c, "Bluetooth", 36, WHITE, Ui.MEDIUM);
        top.addView(bigTitle, Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(24), 0, 0, 0));
        top.addView(Ui.oneLine(Ui.text(c, tr("Telefoni collegati all'auto", "Phones connected to the car"), 24, DIM, Ui.REGULAR)),
                Ui.margins(Ui.lpWeight(0, -2, 1), inSettings ? 0 : dp(22), 0, dp(12), 0));
        if (inSettings) {
            back.setVisibility(GONE);
            bigTitle.setVisibility(GONE);
        }
        top.addView(Ui.text(c, "Bluetooth", 24, SUB, Ui.MEDIUM));
        switchTrack = new FrameLayout(c);
        switchKnob = new View(c);
        switchKnob.setBackground(Ui.round(WHITE, dp(20)));
        switchTrack.addView(switchKnob, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER_VERTICAL));
        switchTrack.setPadding(dp(4), 0, dp(4), 0);
        switchTrack.setClickable(true);
        switchTrack.setOnClickListener(v -> toggleBluetooth());
        top.addView(switchTrack, Ui.margins(new LinearLayout.LayoutParams(dp(100), dp(48)), dp(20), 0, 0, 0));
        switchTx = Ui.text(c, "", 22, DIM, Ui.REGULAR);
        switchTx.setMinWidth(dp(90));
        switchTx.setGravity(Gravity.END);
        top.addView(switchTx, Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(16), 0, 0, 0));
        main.addView(top, new LinearLayout.LayoutParams(-1, dp(84)));

        LinearLayout body = Ui.row(c);
        main.addView(body, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(16), 0, 0));

        // ---- sinistra: telefoni abbinati
        LinearLayout left = Ui.column(c);
        left.setBackground(NewHomeView.glass(c, 30));
        left.setPadding(dp(30), dp(24), dp(30), dp(20));
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(c, tr("Telefoni abbinati", "Paired phones"), 27, WHITE, Ui.MEDIUM), Ui.lpWeight(0, -2, 1));
        countTx = Ui.text(c, "", 25, DIM, Ui.REGULAR);
        head.addView(countTx);
        left.addView(head, new LinearLayout.LayoutParams(-1, -2));
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(OVER_SCROLL_NEVER);
        list = Ui.column(c);
        sv.addView(list, new FrameLayout.LayoutParams(-1, -2));
        left.addView(sv, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(14), 0, 0));
        TextView hint = Ui.oneLine(Ui.text(c, tr("Tieni premuto un telefono per toglierlo dall'elenco",
                "Press and hold a phone to remove it from the list"), 21, DIM, Ui.REGULAR));
        left.addView(hint, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(12), 0, 0));
        body.addView(left, Ui.lpWeight(0, -1, 2f));

        // ---- destra: nome dell'auto e nuovo telefono
        LinearLayout right = Ui.column(c);
        body.addView(right, Ui.margins(Ui.lpWeight(0, -1, 1f), dp(28), 0, 0, 0));

        LinearLayout car = Ui.column(c);
        car.setBackground(NewHomeView.glass(c, 30));
        car.setPadding(dp(32), dp(28), dp(32), dp(24));
        LinearLayout carRow = Ui.row(c);
        carRow.setGravity(Gravity.CENTER_VERTICAL);
        carRow.addView(circleIcon(c, R.drawable.ic_bluetooth, 0x461F6BFF, WHITE), new LinearLayout.LayoutParams(dp(80), dp(80)));
        LinearLayout carTx = Ui.column(c);
        carTx.addView(Ui.text(c, tr("Nome dell'auto", "Car name"), 21, DIM, Ui.REGULAR));
        carNameTx = Ui.oneLine(Ui.text(c, "", 32, WHITE, Ui.MEDIUM));
        carTx.addView(carNameTx);
        carRow.addView(carTx, Ui.margins(Ui.lpWeight(0, -2, 1), dp(24), 0, 0, 0));
        car.addView(carRow, new LinearLayout.LayoutParams(-1, -2));
        TextView carHelp = Ui.text(c, tr("Cerca questo nome nel Bluetooth del telefono per abbinarlo.",
                "Look for this name in the phone's Bluetooth to pair it."), 23, SUB, Ui.REGULAR);
        carHelp.setLineSpacing(0, 1.15f);
        car.addView(carHelp, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(22), 0, 0));
        right.addView(car, Ui.lpWeight(-1, 0, 1));

        LinearLayout pair = Ui.column(c);
        android.graphics.drawable.GradientDrawable pg = Ui.round(0x3C1F6BFF, dp(30));
        pg.setStroke(dp(2), 0x8C1F6BFF);
        pair.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), pg, null));
        pair.setPadding(dp(32), dp(28), dp(32), dp(24));
        pair.setClickable(true);
        pair.setOnClickListener(v -> openPairing());   // 20/11: nostra schermata di abbinamento (prima quella MG)
        LinearLayout pairRow = Ui.row(c);
        pairRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView plus = Ui.text(c, "+", 48, BLUE, Ui.MEDIUM);
        plus.setGravity(Gravity.CENTER);
        plus.setIncludeFontPadding(false);
        plus.setBackground(Ui.round(WHITE, dp(40)));
        pairRow.addView(plus, new LinearLayout.LayoutParams(dp(80), dp(80)));
        pairRow.addView(Ui.text(c, tr("Abbina un nuovo telefono", "Pair a new phone"), 30, WHITE, Ui.MEDIUM),
                Ui.margins(Ui.lpWeight(0, -2, 1), dp(24), 0, 0, 0));
        pair.addView(pairRow, new LinearLayout.LayoutParams(-1, -2));
        TextView pairHelp = Ui.text(c, tr("Dal telefono o dall'auto, con il codice da confermare sui due schermi",
                "From the phone or from the car, confirming the code on both screens"), 22, SUB, Ui.REGULAR);
        pairHelp.setLineSpacing(0, 1.15f);
        pair.addView(pairHelp, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(22), 0, 0));
        right.addView(pair, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(20), 0, 0));

        showSwitch(BtDevices.enabled());
        carNameTx.setText(BtDevices.carName());
    }

    // ---- abbinamento di un nuovo telefono (BtPairView sopra questa schermata)

    private BtPairView pairView;

    private void openPairing() {
        if (pairView != null) return;
        if (!BtDevices.enabled()) {
            Confirm.toast(overlay, t, tr("Accendi prima il Bluetooth con l'interruttore in alto", "Turn Bluetooth on first with the switch at the top"));
            return;
        }
        pairView = new BtPairView(getContext(), t, this::closePairing);
        getChildAt(0).setVisibility(INVISIBLE);
        addView(pairView, new FrameLayout.LayoutParams(-1, -1));
    }

    private void closePairing() {
        if (pairView == null) return;
        removeView(pairView);
        pairView = null;
        getChildAt(0).setVisibility(VISIBLE);
        lastSig = "";
        post(refresh);
    }

    // ---- aggiornamento

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (!isAttachedToWindow()) return;
            BtDevices.prepare(getContext(), () -> new Thread(() -> {
                final List<BtDevices.Phone> phones = BtDevices.list();
                final boolean on = BtDevices.enabled();
                final String name = BtDevices.carName();
                post(() -> show(phones, on, name));
            }, "mg4-bt-elenco").start());
            postDelayed(this, REFRESH_MS);
        }
    };

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(refresh);
        post(refresh);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(refresh);
        super.onDetachedFromWindow();
    }

    private void show(List<BtDevices.Phone> phones, boolean on, String name) {
        if (!switchBusy) showSwitch(on);
        if (!name.equals(String.valueOf(carNameTx.getText()))) carNameTx.setText(name);
        StringBuilder sig = new StringBuilder(on + "|" + busy);
        for (BtDevices.Phone p : phones) sig.append('|').append(p.address).append(p.name).append(p.handsfree).append(p.music).append(p.connecting);
        if (sig.toString().equals(lastSig)) return;
        lastSig = sig.toString();
        countTx.setText(on ? String.valueOf(phones.size()) : "");
        list.removeAllViews();
        if (!on) {
            list.addView(note(tr("Il Bluetooth è spento. Accendilo con l'interruttore in alto.",
                    "Bluetooth is off. Turn it on with the switch at the top.")));
            return;
        }
        if (phones.isEmpty()) {
            list.addView(note(tr("Nessun telefono abbinato. Usa «Abbina un nuovo telefono».",
                    "No paired phones. Use “Pair a new phone”.")));
            return;
        }
        for (BtDevices.Phone p : phones) list.addView(card(p), Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, list.getChildCount() == 0 ? 0 : dp(16), 0, 0));
    }

    private View card(BtDevices.Phone p) {
        Context c = getContext();
        boolean conn = p.connected();
        boolean working = p.address.equals(busy) || p.connecting;
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(24), dp(22), dp(24), dp(22));
        android.graphics.drawable.GradientDrawable bg = Ui.round(conn ? TILE_ON : TILE, dp(24));
        if (conn) bg.setStroke(dp(2), 0x3CFFFFFF);
        r.setBackground(bg);
        r.setLongClickable(true);
        r.setOnLongClickListener(v -> {
            confirmForget(p);
            return true;
        });
        r.addView(circleIcon(c, R.drawable.ic_smartphone, conn ? 0x461F6BFF : 0x1EFFFFFF, conn ? WHITE : SUB),
                new LinearLayout.LayoutParams(dp(96), dp(96)));
        LinearLayout tx = Ui.column(c);
        tx.addView(Ui.oneLine(Ui.text(c, p.name, 31, WHITE, Ui.MEDIUM)));
        LinearLayout st = Ui.row(c);
        st.setGravity(Gravity.CENTER_VERTICAL);
        if (conn) {
            View dot = new View(c);
            dot.setBackground(Ui.round(GREEN, dp(8)));
            st.addView(dot, new LinearLayout.LayoutParams(dp(16), dp(16)));
        }
        String state = working ? tr("Un momento…", "One moment…") : conn ? tr("Collegato", "Connected") : tr("Non collegato", "Not connected");
        st.addView(Ui.text(c, state, 23, conn && !working ? GREEN : DIM, Ui.MEDIUM), Ui.margins(new LinearLayout.LayoutParams(-2, -2), conn ? dp(10) : 0, 0, 0, 0));
        tx.addView(st, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(6), 0, 0));
        if (conn) {
            LinearLayout chips = Ui.row(c);
            if (p.handsfree) chips.addView(chip(c, "✓  " + tr("Vivavoce", "Hands-free")));
            if (p.music) chips.addView(chip(c, "✓  " + tr("Musica", "Music")), Ui.margins(new LinearLayout.LayoutParams(-2, dp(48)), p.handsfree ? dp(12) : 0, 0, 0, 0));
            tx.addView(chips, Ui.margins(new LinearLayout.LayoutParams(-2, dp(48)), 0, dp(12), 0, 0));
        }
        r.addView(tx, Ui.margins(Ui.lpWeight(0, -2, 1), dp(28), 0, dp(16), 0));
        TextView b = Ui.oneLine(Ui.text(c, conn ? tr("Scollega", "Disconnect") : tr("Collega", "Connect"), 25, WHITE, Ui.MEDIUM));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(30), 0, dp(30), 0);
        b.setMinWidth(dp(176));
        b.setBackground(NewHomeView.pressChip(c, conn ? SEG : BLUE, 36, t));
        b.setAlpha(working || busy != null ? 0.5f : 1f);
        b.setClickable(true);
        b.setOnClickListener(v -> {
            if (busy != null || p.connecting) return;
            busy = p.address;
            lastSig = "";
            BtDevices.Done done = ok -> {
                busy = null;
                lastSig = "";
                if (!ok) Confirm.toast(overlay, t, tr("Non è riuscito, riprova", "It didn't work, try again"));
                post(refresh);
            };
            if (conn) BtDevices.disconnect(p.address, done);
            else BtDevices.connect(p.address, done);
            post(refresh);
        });
        r.addView(b, new LinearLayout.LayoutParams(-2, dp(72)));
        return r;
    }

    private void confirmForget(BtDevices.Phone p) {
        Confirm.show(overlay, t, tr("Togli dall'elenco", "Remove from the list"),
                tr("Togliere «" + p.name + "» dai telefoni abbinati? Per ricollegarlo andrà abbinato di nuovo (togli l'auto anche dal telefono).",
                        "Remove “" + p.name + "” from the paired phones? To use it again it must be paired again (remove the car from the phone too)."),
                tr("Annulla", "Cancel"), tr("Togli", "Remove"),
                () -> BtDevices.forget(p.address, ok -> {
                    Confirm.toast(overlay, t, ok ? tr("Tolto dall'elenco", "Removed from the list") : tr("Non è riuscito, riprova", "It didn't work, try again"));
                    lastSig = "";
                    post(refresh);
                }));
    }

    private void toggleBluetooth() {
        if (switchBusy) return;
        final boolean on = !BtDevices.enabled();
        switchBusy = true;
        showSwitch(on);
        switchTx.setText(tr("Un momento…", "One moment…"));
        BtDevices.setEnabled(on, ok -> {
            if (!ok) Confirm.toast(overlay, t, tr("Non è riuscito, riprova", "It didn't work, try again"));
            // il Bluetooth impiega qualche secondo ad accendersi o spegnersi
            postDelayed(() -> {
                switchBusy = false;
                lastSig = "";
                post(refresh);
            }, 3000);
        });
    }

    private void showSwitch(boolean on) {
        switchTrack.setBackground(Ui.round(on ? BLUE : SEG, dp(24)));
        ((FrameLayout.LayoutParams) switchKnob.getLayoutParams()).gravity = Gravity.CENTER_VERTICAL | (on ? Gravity.END : Gravity.START);
        switchKnob.requestLayout();
        if (!switchBusy) switchTx.setText(on ? tr("Acceso", "On") : tr("Spento", "Off"));
    }

    // ---- pezzi grafici

    private TextView note(String s) {
        TextView tv = Ui.text(getContext(), s, 24, SUB, Ui.REGULAR);
        tv.setPadding(dp(4), dp(20), dp(4), dp(20));
        return tv;
    }

    private TextView chip(Context c, String s) {
        TextView tv = Ui.oneLine(Ui.text(c, s, 21, SUB, Ui.MEDIUM));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(22), 0, dp(22), 0);
        tv.setBackground(NewHomeView.chipBg(CHIP, dp(24)));
        return tv;
    }

    private FrameLayout circleIcon(Context c, int res, int bg, int color) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(Ui.round(bg, dp(48)));
        f.addView(Ui.icon(c, res, color, 40), new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
        return f;
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private static String tr(String it, String en) {
        return L.it() ? it : en;
    }
}
