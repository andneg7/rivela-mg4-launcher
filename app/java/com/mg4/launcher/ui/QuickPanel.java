package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.QuickControls;
import com.mg4.launcher.svc.VehicleClient;

/**
 * Versione privata: pannello rapido che scende dal bordo in alto (come il launcher MG): luminosità e volumi,
 * Sistema (schermo, Bluetooth, Wi-Fi, hotspot, dati), Veicolo (spegni auto, AUTO HOLD, ESC).
 * Si chiude trascinando in su, toccando fuori o col tasto Home.
 */
public final class QuickPanel extends FrameLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, ACCENT = 0xFF6B4FA0;
    private final Theme t;
    private final QuickControls qc;
    private final FrameLayout overlay;
    private final LinearLayout panel;
    private final Runnable onClosed;
    private TileRef bt, wifi, hs, data, esc, hold, abrp, doors;
    /** 01/12/2026: un comando dei dati mobili alla volta */
    private boolean dataBusy;
    private TextView doorsTv;
    /** 22/11/2026: sotto il pulsante Wi-Fi il nome della rete collegata (o «Wi-Fi» se non collegata) */
    private TextView wifiTv;
    /** 22/11/2026: sotto il pulsante Bluetooth il nome del dispositivo collegato (o «Bluetooth») */
    private TextView btTv;
    private String doorsShown;
    private boolean doorsBusy;
    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
    private float downY;
    private boolean closing;

    private static final class TileRef {
        LinearLayout box;
        FrameLayout ib;
        ImageView iv;
    }

    public QuickPanel(Context c, Theme t, QuickControls qc, FrameLayout overlay, Runnable onClosed) {
        super(c);
        this.t = t;
        this.qc = qc;
        this.overlay = overlay;
        this.onClosed = onClosed;
        // di notte (home Nuova sullo sfondo notturno) velo e pannello blu notte invece dei viola del tramonto;
        // i colori seguono la miscela anche a pannello aperto (vedi NewHomeView.setNightMix)
        GradientDrawable veil = new GradientDrawable();
        NewHomeView.trackMix(veil, new int[]{0x8C281446}, new int[]{0x8C050A1E}, 0, 0, 0);
        setBackground(veil);
        setClickable(true);
        setOnClickListener(v -> close());

        panel = Ui.row(c);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xF06B4FA0, 0xF0A770A8});
        g.setCornerRadius(dp(32));
        NewHomeView.trackMix(g, new int[]{0xF06B4FA0, 0xF0A770A8}, new int[]{0xF0182A5C, 0xF0101C40},
                0x59FFFFFF, NewHomeView.nightOf(0x59FFFFFF), dp(1));
        panel.setBackground(g);
        panel.setPadding(dp(40), dp(28), dp(40), dp(28));
        panel.setClickable(true);   // i tocchi sul pannello non lo chiudono
        panel.setElevation(dp(16));
        LayoutParams pl = new LayoutParams(-1, dp(540), Gravity.TOP);
        pl.setMargins(dp(24), dp(10), dp(24), 0);
        addView(panel, pl);

        // colonna 1: luminosità e volumi
        LinearLayout col1 = Ui.column(c);
        col1.addView(head(c, L.it() ? "Schermo e volumi" : "Screen and volume"));
        col1.addView(slider(c, L.it() ? "Luminosità" : "Brightness", R.drawable.ic_sun, qc.brightness(), qc::setBrightness));
        String[] names = L.it() ? new String[]{"Multimedia", "Voce navigatore", "Telefono"} : new String[]{"Media", "Navigation voice", "Phone"};
        int[] icons = {R.drawable.ic_music, R.drawable.ic_mic, R.drawable.ic_phone};
        for (int i = 0; i < 3; i++) {
            final int st = QuickControls.STREAMS[i];
            col1.addView(slider(c, names[i], icons[i], qc.volume(st), v -> qc.setVolume(st, v)));
        }
        panel.addView(col1, new LinearLayout.LayoutParams(dp(600), -1));

        // colonna 2: sistema
        LinearLayout col2 = Ui.column(c);
        col2.addView(head(c, L.it() ? "Sistema" : "System"));
        GridBox g2 = new GridBox(c);
        g2.add(tile(c, L.it() ? "Spegni schermo" : "Screen off", R.drawable.ic_screen_off, v -> {
            close();
            h.postDelayed(qc::screenOff, 300);
        }));
        bt = ref(g2, tile(c, "Bluetooth", R.drawable.ic_bluetooth, v -> { qc.setBt(!qc.btOn()); refreshSoon(); }));
        btTv = (TextView) bt.box.getChildAt(1);
        wifi = ref(g2, tile(c, "Wi-Fi", R.drawable.ic_wifi, v -> { qc.setWifi(!qc.wifiOn()); refreshSoon(); }));
        wifiTv = (TextView) wifi.box.getChildAt(1);
        hs = ref(g2, tile(c, "Hotspot", R.drawable.ic_hotspot, v -> { close(); qc.openHotspot(); }));
        // 01/12/2026 (l'utente): dati mobili = interruttore MG «Intrattenimento online»; grigio finché lo stato non è letto
        data = ref(g2, tile(c, L.it() ? "Dati mobili" : "Mobile data", R.drawable.ic_data, v -> toggleData()));
        data.box.setAlpha(0.4f);
        // assistente vocale nostro: il volante non ha il tasto voce, si avvia da qui (il pannello si chiude prima di ascoltare)
        g2.add(tile(c, L.it() ? "Voce" : "Voice", R.drawable.ic_mic, v -> {
            close();
            h.postDelayed(() -> com.mg4.launcher.svc.Voce.ascolta(getContext(), "pannello rapido"), 300);
        }));
        col2.addView(g2);
        panel.addView(col2, Ui.margins(new LinearLayout.LayoutParams(0, -1, 1), dp(60), 0, 0, 0));

        // colonna 3: veicolo
        LinearLayout col3 = Ui.column(c);
        col3.addView(head(c, L.it() ? "Veicolo" : "Vehicle"));
        GridBox g3 = new GridBox(c);
        g3.add(tile(c, L.it() ? "Spegni auto" : "Power off", R.drawable.ic_power, v -> confirmPowerOff()));
        hold = ref(g3, tile(c, "AUTO HOLD", R.drawable.ic_autohold, v -> toggleHold()));
        esc = ref(g3, tile(c, "ESC OFF", R.drawable.ic_esc, v -> confirmEsc()));
        // 1.0.1.112: ABRP, tocco = acceso/spento, pressione lunga = impostazioni
        abrp = ref(g3, tile(c, "ABRP", R.drawable.ic_set_abrp, v -> toggleAbrp()));
        abrp.ib.setOnLongClickListener(v -> { openAbrpSettings(); return true; });
        // 22/11/2026 (utente): tenendo premuti Wi-Fi e Bluetooth si aprono le loro sezioni delle Impostazioni
        wifi.ib.setOnLongClickListener(v -> { openSettingsAt(SettingsView.SEC_WIFI); return true; });
        bt.ib.setOnLongClickListener(v -> { openSettingsAt(SettingsView.SEC_BT); return true; });
        // chat B, 17/11/2026 (scelta B dell'utente): stato della serratura, letto ogni secondo a pannello aperto;
        // tocco = chiude se aperta, apre se chiusa, senza conferma e solo a auto ferma in P (svc.DoorLock)
        doors = ref(g3, tile(c, L.it() ? "Portiere" : "Doors", R.drawable.ic_lock_closed, v -> askDoors()));
        doorsTv = (TextView) doors.box.getChildAt(1);
        doors.box.setAlpha(0.4f);
        h.post(doorsTick);
        col3.addView(g3);
        panel.addView(col3, Ui.margins(new LinearLayout.LayoutParams(0, -1, 1), dp(40), 0, 0, 0));

        // maniglia
        View grab = new View(c);
        grab.setBackground(Ui.round(0xCCFFFFFF, dp(3)));
        LayoutParams gl = new LayoutParams(dp(120), dp(6), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        gl.topMargin = dp(562);
        addView(grab, gl);
        refresh();
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    /** Apre il pannello con un'animazione dall'alto. */
    public void show() {
        panel.setTranslationY(-dp(560));
        setAlpha(0f);
        animate().alpha(1f).setDuration(180).start();
        panel.animate().translationY(0).setDuration(240).start();
    }

    public void close() {
        if (closing) return;
        closing = true;
        h.removeCallbacks(doorsTick);
        animate().alpha(0f).setDuration(160).start();
        panel.animate().translationY(-dp(560)).setDuration(200).withEndAction(() -> {
            if (getParent() != null) ((FrameLayout) getParent()).removeView(this);
            if (onClosed != null) onClosed.run();
        }).start();
    }

    /** Trascinando in su sul pannello si chiude. */
    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) downY = e.getY();
        else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && downY - e.getY() > dp(60)) {
            close();
            return true;
        }
        return false;
    }

    private void confirmPowerOff() {
        float v = VehicleClient.speedKmh();
        if (Float.isNaN(v) || v > 1f) {
            Confirm.notice(overlay, t, L.it() ? "Spegni auto" : "Power off", "",
                    new String[]{L.it() ? "Solo ad auto ferma." : "Only when the car is stopped."}, L.s(R.string.btn_ok), null);
            return;
        }
        Confirm.show(overlay, t, L.it() ? "Spegnere l'auto?" : "Switch the car off?",
                L.it() ? "Come il pulsante del pannello originale." : "Like the stock panel button.",
                L.s(R.string.btn_cancel), L.it() ? "Spegni" : "Switch off", () -> {
                    if (!qc.powerOff(VehicleClient.carProps())) refreshSoon();
                });
    }

    private void toggleHold() {
        new Thread(() -> {
            final Boolean on = qc.autoHoldOn();
            if (on == null) {
                post(() -> Confirm.notice(overlay, t, "AUTO HOLD", "", new String[]{L.it()
                        ? "L'auto non risponde: AUTO HOLD si comanda solo con l'auto accesa e il sistema di frenata pronto."
                        : "The car does not answer: AUTO HOLD needs the car on and the brake system ready."}, L.s(R.string.btn_ok), null));
                return;
            }
            qc.setAutoHold(!on);
            post(this::refreshSoon);
        }, "mg4-autohold").start();
    }

    private void confirmEsc() {
        new Thread(() -> {
            final Boolean on = qc.escActive();
            post(() -> confirmEsc(on));
        }, "mg4-esc").start();
    }

    private void confirmEsc(Boolean on) {
        if (on == null) {
            Confirm.notice(overlay, t, "ESC", "", new String[]{L.it() ? "L'auto non risponde al comando ESC." : "The car does not answer the ESC command."},
                    L.s(R.string.btn_ok), null);
            return;
        }
        if (!on) {
            qc.toggleEsc();
            refreshSoon();
            return;
        }
        Confirm.show(overlay, t, L.it() ? "Spegnere l'ESC?" : "Switch ESC off?",
                L.it() ? "Il controllo di stabilità resta spento finché non lo riaccendi o non riavvii l'auto." :
                        "Stability control stays off until you switch it back on or restart the car.",
                L.s(R.string.btn_cancel), L.it() ? "Spegni ESC" : "ESC off", () -> { qc.toggleEsc(); refreshSoon(); });
    }

    /**
     * Tocco su «Dati mobili»: su un thread legge lo stato, manda il comando opposto e rilegge fino a 3 volte. Se lo
     * stato non cambia il riquadro resta com'è e un avviso lo dice (niente stato finto).
     */
    private void toggleData() {
        if (dataBusy) return;
        dataBusy = true;
        final boolean it = L.it();
        new Thread(() -> {
            Integer now = qc.mobileData();
            Integer after = now;
            boolean want = now != null && now == 0;
            if (now != null && qc.setMobileData(want)) {
                for (int i = 0; i < 3; i++) {
                    android.os.SystemClock.sleep(800);
                    after = qc.mobileData();
                    if (after != null && after == (want ? 1 : 0)) break;
                }
            }
            final Integer a = after;
            final boolean done = now != null && a != null && a == (want ? 1 : 0);
            com.mg4.launcher.svc.Diag.put("pannello.datiMobili", "prima " + now + ", dopo " + a + (done ? " (cambiati)" : " (non cambiati)"));
            post(() -> {
                dataBusy = false;
                if (closing) return;
                showData(a);
                if (done) return;
                String msg = now == null || a == null
                        ? (it ? "Il servizio dati dell'auto non risponde." : "The car's data service does not answer.")
                        : a == 1 ? (it ? "L'auto non ha accettato il comando: i dati mobili restano accesi." : "The car did not accept the command: mobile data stays on.")
                        : (it ? "L'auto non ha accettato il comando: i dati mobili restano spenti." : "The car did not accept the command: mobile data stays off.");
                Confirm.notice(overlay, t, it ? "Dati mobili" : "Mobile data", "", new String[]{msg}, L.s(R.string.btn_ok), null);
            });
        }, "mg4-dati-mobili").start();
    }

    /** stato dei dati mobili sul riquadro: null = non letto (grigio) */
    private void showData(Integer v) {
        style(data, v != null && v == 1);
        data.box.setAlpha(v == null ? 0.4f : 1f);
    }

    private void toggleAbrp() {
        Context c = getContext().getApplicationContext();
        boolean on = com.mg4.launcher.svc.Abrp.on(c);
        if (!on && (!com.mg4.launcher.svc.Abrp.hasCredentials(c) || !com.mg4.launcher.svc.Abrp.consent(c))) {
            openAbrpSettings();   // prima volta: account e consenso nelle impostazioni
            return;
        }
        com.mg4.launcher.svc.Abrp.setOn(c, !on);
        style(abrp, !on);
    }

    private void openAbrpSettings() {
        openSettingsAt(SettingsView.SEC_ABRP);
    }

    /** chiude la tendina e apre le Impostazioni sulla sezione chiesta */
    private void openSettingsAt(int section) {
        close();
        SettingsView.openAt(section);
        if (getContext() instanceof com.mg4.launcher.MainActivity) {
            com.mg4.launcher.MainActivity m = (com.mg4.launcher.MainActivity) getContext();
            m.closeSettings();
            m.openSettings();
        }
    }

    // ---- portiere (chat B, 17/11/2026) -------------------------------------------------------------------------

    private final Runnable doorsTick = new Runnable() {
        @Override public void run() {
            if (closing) return;
            readDoors();
            h.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        h.removeCallbacks(doorsTick);
    }

    /**
     * Tocco sul riquadro: su un thread, controlli (auto ferma in P) e subito UN comando, senza conferma (scelta
     * dell'utente 17/11/2026 13:04). Se l'auto non è ferma in P, solo un avviso. Grigio (stato non letto) = niente.
     */
    private void askDoors() {
        final String k = doorsShown;
        if (k == null || k.equals("?") || doorsBusy) return;
        // secondo controllo (chat A): un comando alla volta; due tocchi veloci mandavano due comandi uguali
        doorsBusy = true;
        final boolean lock = k.equals("o"), it = L.it();
        new Thread(() -> {
            String err = com.mg4.launcher.svc.DoorLock.send(lock, it);
            post(() -> {
                doorsBusy = false;
                if (err != null) Confirm.notice(overlay, t, it ? "Portiere" : "Doors", "", new String[]{err}, L.s(R.string.btn_ok), null);
                readDoors();
            });
        }, "mg4-portiere-comando").start();
    }

    /** Legge la serratura (codice 3: 2 chiusa, 0 aperta, vedi DoorLock.LOCK_CLOSED) su un thread e aggiorna il riquadro solo se cambia. */
    private void readDoors() {
        VehicleClient vc = VehicleClient.instance;
        if (vc == null) return;
        new Thread(() -> {
            Integer v = vc.doorLockRaw();
            String k = v == null ? "?" : v == com.mg4.launcher.svc.DoorLock.LOCK_CLOSED ? "c"
                    : v == com.mg4.launcher.svc.DoorLock.LOCK_OPEN ? "o" : "?";
            post(() -> {
                if (k.equals(doorsShown)) return;
                doorsShown = k;
                boolean it = L.it();
                doors.box.setAlpha(k.equals("?") ? 0.4f : 1f);
                doors.iv.setImageResource(k.equals("o") ? R.drawable.ic_lock_open : R.drawable.ic_lock_closed);
                doors.iv.setColorFilter(k.equals("o") ? 0xFFFFB547 : WHITE);
                doorsTv.setText(k.equals("c") ? (it ? "Chiuse" : "Locked") : k.equals("o") ? (it ? "Aperte" : "Unlocked") : (it ? "Portiere" : "Doors"));
                doorsTv.setTextColor(k.equals("o") ? 0xFFFFB547 : WHITE);
            });
        }, "mg4-portiere-stato").start();
    }

    /** nome della rete Wi-Fi a cui l'auto è collegata ora, o null (scollegata o nome nascosto) */
    private String wifiName() {
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getContext().getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            android.net.wifi.WifiInfo wi = wm == null ? null : wm.getConnectionInfo();
            if (wi == null || wi.getSupplicantState() != android.net.wifi.SupplicantState.COMPLETED) return null;
            String n = wi.getSSID();
            if (n == null) return null;
            if (n.length() > 1 && n.startsWith("\"") && n.endsWith("\"")) n = n.substring(1, n.length() - 1);
            return n.isEmpty() || "<unknown ssid>".equals(n) ? null : n;
        } catch (Throwable t) {
            return null;
        }
    }

    /** nome del dispositivo Bluetooth collegato ora (il primo trovato tra quelli associati), o null */
    private String btDeviceName() {
        try {
            android.bluetooth.BluetoothAdapter a = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (a == null || !a.isEnabled()) return null;
            for (android.bluetooth.BluetoothDevice d : a.getBondedDevices()) {
                Object on = d.getClass().getMethod("isConnected").invoke(d);
                if (Boolean.TRUE.equals(on)) {
                    String n = d.getName();
                    return n == null || n.trim().isEmpty() ? null : n.trim();
                }
            }
        } catch (Throwable ignored) {
            // Bluetooth non leggibile: nessun nome
        }
        return null;
    }

    private void refreshSoon() {
        h.postDelayed(this::refresh, 600);
        h.postDelayed(this::refresh, 2000);
    }

    private void refresh() {
        new Thread(() -> {
            final boolean b = qc.btOn(), w = qc.wifiOn(), x = qc.hotspotOn();
            final String ap = w ? wifiName() : null;
            final String dev = b ? btDeviceName() : null;
            final Boolean e = qc.escActive(), ah = qc.autoHoldOn();
            post(() -> {
                style(hold, ah != null && ah);
                hold.box.setAlpha(ah == null ? 0.4f : 1f);
                style(bt, b);
                style(wifi, w);
                if (wifiTv != null) Same.text(wifiTv, ap != null ? ap : "Wi-Fi");
                if (btTv != null) Same.text(btTv, dev != null ? dev : "Bluetooth");
                style(hs, x);
                // ESC OFF evidenziato quando l'ESC è spento
                style(esc, e != null && !e);
                esc.box.setAlpha(e == null ? 0.4f : 1f);
                style(abrp, com.mg4.launcher.svc.Abrp.on(getContext()));
            });
            // dati mobili per ultimi: la lettura dal servizio MG può durare fino a 3 s e non deve frenare gli altri riquadri
            final Integer md = qc.mobileData();
            post(() -> { if (!closing && !dataBusy) showData(md); });
        }, "mg4-pannello").start();
    }

    private void style(TileRef r, boolean on) {
        if (r == null) return;
        GradientDrawable g = NewHomeView.chipBg(on ? 0xFFFFFFFF : 0x33FFFFFF, dp(26), 0x4DFFFFFF, dp(1));
        r.ib.setBackground(g);
        r.iv.setColorFilter(on ? ACCENT : WHITE);
    }

    private TextView head(Context c, String s) {
        TextView tv = Ui.text(c, s, 24, WHITE, Ui.MEDIUM);
        tv.setPadding(0, 0, 0, dp(16));
        return tv;
    }

    interface FloatCb {
        void set(float v);
    }

    /** Barra trascinabile (0..1) con icona a destra, come l'originale. */
    private View slider(Context c, String label, int icon, float value, FloatCb cb) {
        LinearLayout box = Ui.column(c);
        box.addView(Ui.text(c, label, 16, SUB, Ui.REGULAR));
        FrameLayout bar = new FrameLayout(c);
        Fill fill = new Fill(c, value);
        bar.addView(fill, new LayoutParams(-1, -1));
        ImageView iv = Ui.icon(c, icon, value > 0.88f ? ACCENT : WHITE, 28);
        LayoutParams il = new LayoutParams(dp(28), dp(28), Gravity.END | Gravity.CENTER_VERTICAL);
        il.rightMargin = dp(22);
        bar.addView(iv, il);
        if (value < 0) bar.setAlpha(0.4f);
        bar.setOnTouchListener((v, e) -> {
            if (value < 0) return false;
            float x = Math.max(0, Math.min(1, e.getX() / v.getWidth()));
            fill.set(x);
            iv.setColorFilter(x > 0.88f ? ACCENT : WHITE);
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) v.getParent().requestDisallowInterceptTouchEvent(true);
            long now = android.os.SystemClock.uptimeMillis();
            Long last = (Long) v.getTag();
            if (e.getActionMasked() == MotionEvent.ACTION_UP || (e.getActionMasked() == MotionEvent.ACTION_MOVE && (last == null || now - last > 120))) {
                v.setTag(now);   // al massimo 8 comandi al secondo mentre si trascina, l'ultimo al rilascio
                cb.set(x);
            }
            return true;
        });
        box.addView(bar, Ui.margins(new LinearLayout.LayoutParams(-1, dp(72)), 0, dp(8), 0, dp(14)));
        return box;
    }

    /** Riempimento arrotondato della barra. */
    static final class Fill extends View {
        private float v;
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Fill(Context c, float v) {
            super(c);
            this.v = v;
            bg.setColor(0x38FFFFFF);
            fg.setColor(0xE6FFFFFF);
            NewHomeView.trackView(this);
        }

        void set(float x) {
            v = x;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float rad = Ui.dp(getContext(), 22);
            r.set(0, 0, getWidth(), getHeight());
            bg.setColor(NewHomeView.tint(0x38FFFFFF));
            c.drawRoundRect(r, rad, rad, bg);
            if (v > 0) {
                c.save();
                c.clipRect(0, 0, getWidth() * Math.min(1, v), getHeight());
                c.drawRoundRect(r, rad, rad, fg);
                c.restore();
            }
        }
    }

    /** Griglia a 3 colonne delle caselle. */
    static final class GridBox extends LinearLayout {
        private LinearLayout row;

        GridBox(Context c) {
            super(c);
            setOrientation(VERTICAL);
        }

        void add(View v) {
            if (row == null || row.getChildCount() == 3) {
                row = Ui.row(getContext());
                addView(row, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, getChildCount() == 0 ? 0 : Ui.dp(getContext(), 20), 0, 0));
            }
            row.addView(v, Ui.margins(new LinearLayout.LayoutParams(Ui.dp(getContext(), 128), -2), row.getChildCount() == 0 ? 0 : Ui.dp(getContext(), 22), 0, 0, 0));
        }
    }

    private TileRef ref(GridBox g, LinearLayout box) {
        g.add(box);
        TileRef r = new TileRef();
        r.box = box;
        r.ib = (FrameLayout) box.getChildAt(0);
        r.iv = (ImageView) r.ib.getChildAt(0);
        return r;
    }

    private LinearLayout tile(Context c, String label, int icon, View.OnClickListener l) {
        LinearLayout box = Ui.column(c);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout ib = new FrameLayout(c);
        ib.setBackground(NewHomeView.chipBg(0x33FFFFFF, dp(26), 0x4DFFFFFF, dp(1)));
        ib.setForeground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, Ui.round(0xFFFFFFFF, dp(26))));
        ib.setClickable(true);
        ib.setOnClickListener(l);
        // 22/11/2026: icona da 36 a 54, il pulsante da 118×108 ha spazio
        ImageView iv = Ui.icon(c, icon, WHITE, 54);
        ib.addView(iv, new LayoutParams(dp(54), dp(54), Gravity.CENTER));
        box.addView(ib, new LinearLayout.LayoutParams(dp(118), dp(108)));
        TextView tv = Ui.oneLine(Ui.text(c, label, 16, WHITE, Ui.REGULAR));
        tv.setGravity(Gravity.CENTER);
        box.addView(tv, Ui.margins(new LinearLayout.LayoutParams(dp(128), -2), 0, dp(10), 0, 0));
        return box;
    }
}
