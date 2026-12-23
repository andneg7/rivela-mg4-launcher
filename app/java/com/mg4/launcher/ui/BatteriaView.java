package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Obd;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;

/**
 * 1.0.1.120 – scheda «Batteria» di Energia: salute della batteria letta dal dongle OBD ({@link Obd}).
 * A destra lo stato di salute (SoH) nell'anello; al centro le celle (minima, massima, differenza con la scala e il
 * giudizio), tensione e corrente del pacco; a sinistra temperature, errori della centralina e «Leggi ora».
 * Senza dongle: spiegazione e «Scegli il dongle» (Impostazioni › Auto). I valori sono l'ultima lettura salvata.
 */
final class BatteriaView extends FrameLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0xB3FFFFFF;
    private static final int GREEN = 0xFF3BEA8F, AMBER = 0xFFFFC98A, RED = 0xFFE0434F, BLUE = 0xFF1F6BFF;
    private static final int HEAT_ON = 0xFFE87828;

    private final Theme t;
    private final HomeHost host;
    private final LinearLayout content, empty;
    private final Ring ring;
    private final TextView minTv, maxTv, diffTv, packTv, curTv, tempTv, coolTv, errTv, verdictTv, verdictSub, dongleTv, dongleSub, readBtn;
    private final View errDot;
    // 19/11/2026: riscaldamento della batteria (spostato qui dalla scheda Ricarica, richiesta dell'utente)
    private final LinearLayout heatRow;
    private final TextView heatState, heatPill;
    private int heatShown = -2;
    private final Scale scale;
    private final Runnable onBattery = this::update;

    BatteriaView(Context c, Theme t, HomeHost host) {
        super(c);
        this.t = t;
        this.host = host;

        // ---------------- con il dongle
        content = Ui.row(c);
        content.setGravity(Gravity.NO_GRAVITY);

        LinearLayout left = card(c);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView lc = caption(c, tr("STATO DI SALUTE", "STATE OF HEALTH"));
        left.addView(lc, new LinearLayout.LayoutParams(-1, -2));
        ring = new Ring(c);
        left.addView(ring, Ui.margins(new LinearLayout.LayoutParams(dp(290), dp(290)), 0, dp(2), 0, 0));
        TextView note = Ui.text(c, tr("Capacità rispetto alla batteria nuova,\nsecondo la centralina della batteria",
                "Capacity compared with a new battery,\naccording to the battery controller"), 18, SUB, Ui.REGULAR);
        note.setGravity(Gravity.CENTER_HORIZONTAL);
        left.addView(note, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(14), 0, 0));

        LinearLayout mid = card(c);
        mid.addView(caption(c, tr("CELLE", "CELLS")));
        LinearLayout r1 = Ui.row(c);
        minTv = tile(c, r1, tr("MINIMA", "LOWEST"), 0);
        maxTv = tile(c, r1, tr("MASSIMA", "HIGHEST"), dp(14));
        diffTv = tile(c, r1, tr("DIFFERENZA", "SPREAD"), dp(14));
        mid.addView(r1, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(4), 0, 0));
        scale = new Scale(c);
        mid.addView(scale, Ui.margins(new LinearLayout.LayoutParams(-1, dp(74)), dp(6), dp(24), dp(6), 0));
        LinearLayout vr = Ui.row(c);
        verdictTv = Ui.oneLine(Ui.text(c, "", 20, WHITE, Ui.MEDIUM));
        verdictTv.setPadding(dp(18), dp(10), dp(18), dp(10));
        vr.addView(verdictTv, new LinearLayout.LayoutParams(-2, -2));
        verdictSub = Ui.oneLine(Ui.text(c, "", 18, SUB, Ui.REGULAR));
        vr.addView(verdictSub, Ui.margins(Ui.lpWeight(0, -2, 1), dp(14), 0, 0, 0));
        mid.addView(vr, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(20), 0, 0));
        mid.addView(new View(c), Ui.lpWeight(-1, 0, 1));
        LinearLayout r2 = Ui.row(c);
        packTv = tile(c, r2, tr("TENSIONE PACCO", "PACK VOLTAGE"), 0);
        curTv = tile(c, r2, tr("CORRENTE", "CURRENT"), dp(14));
        mid.addView(r2, new LinearLayout.LayoutParams(-1, -2));
        content.addView(mid, Ui.margins(Ui.lpWeight(0, -1, 1), dp(14), 0, 0, 0));
        // a destra lo stato di salute (scambiato di posto con temperature e «Leggi ora», 23/12)
        content.addView(left, Ui.margins(new LinearLayout.LayoutParams(dp(520), -1), dp(14), 0, 0, 0));

        LinearLayout right = Ui.column(c);
        LinearLayout temps = card(c);
        temps.addView(caption(c, tr("TEMPERATURE", "TEMPERATURES")));
        LinearLayout tr2 = Ui.row(c);
        tempTv = tile(c, tr2, tr("BATTERIA", "BATTERY"), 0);
        coolTv = tile(c, tr2, tr("LIQUIDO", "COOLANT"), dp(12));
        temps.addView(tr2, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout er = Ui.row(c);
        errDot = new View(c);
        er.addView(errDot, new LinearLayout.LayoutParams(dp(12), dp(12)));
        errTv = Ui.oneLine(Ui.text(c, "", 18, WHITE, Ui.REGULAR));
        er.addView(errTv, Ui.margins(Ui.lpWeight(0, -2, 1), dp(10), 0, 0, 0));
        temps.addView(er, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(14), 0, 0));
        // riscaldamento batteria: un tasto grande che prende il resto della scheda (tocco = acceso/spento)
        heatRow = Ui.row(c);
        heatRow.setGravity(Gravity.CENTER_VERTICAL);
        heatRow.setPadding(dp(20), 0, dp(14), 0);
        heatRow.setClickable(true);
        heatRow.setOnClickListener(v -> toggleHeat());
        heatRow.addView(new Waves(c), new LinearLayout.LayoutParams(dp(76), dp(70)));
        LinearLayout ht = Ui.column(c);
        ht.addView(Ui.oneLine(Ui.text(c, tr("Riscaldamento batteria", "Battery heating"), 20, WHITE, Ui.REGULAR)));
        heatState = Ui.oneLine(Ui.text(c, "", 36, WHITE, Ui.MEDIUM));
        ht.addView(heatState, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(4), 0, 0));
        heatRow.addView(ht, Ui.margins(Ui.lpWeight(0, -2, 1), dp(16), 0, 0, 0));
        heatRow.setVisibility(GONE);
        temps.addView(heatRow, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(12), 0, 0));
        right.addView(temps, Ui.lpWeight(-1, 0, 1));
        LinearLayout dc = Ui.row(c);
        dc.setBackground(NewHomeView.glass(c, 28));
        dc.setPadding(dp(22), dp(9), dp(16), dp(9));
        dc.setMinimumHeight(dp(86));   // stessa altezza con una o due righe di stato
        LinearLayout dt = Ui.column(c);
        dongleTv = Ui.oneLine(Ui.text(c, "", 19, WHITE, Ui.MEDIUM));
        dt.addView(dongleTv);
        dongleSub = Ui.text(c, "", 15, DIM, Ui.REGULAR);   // due righe: su una sola le frasi in italiano erano tagliate
        dongleSub.setMaxLines(2);
        dongleSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        dt.addView(dongleSub, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(3), 0, 0));
        dc.addView(dt, Ui.lpWeight(0, -2, 1));
        readBtn = Ui.oneLine(Ui.text(c, tr("Leggi ora", "Read now"), 20, WHITE, Ui.MEDIUM));
        readBtn.setGravity(Gravity.CENTER);
        readBtn.setPadding(dp(24), 0, dp(24), 0);
        readBtn.setBackground(NewHomeView.pressChip(c, BLUE, 20, t));
        readBtn.setClickable(true);
        readBtn.setOnClickListener(v -> readNow());
        dc.addView(readBtn, Ui.margins(new LinearLayout.LayoutParams(-2, dp(58)), dp(12), 0, 0, 0));
        right.addView(dc, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(14), 0, 0));
        content.addView(right, 0, new LinearLayout.LayoutParams(dp(430), -1));
        addView(content, new LayoutParams(-1, -1));

        // ---------------- senza dongle
        empty = Ui.column(c);
        empty.setBackground(NewHomeView.glass(c, 28));
        empty.setGravity(Gravity.CENTER);
        empty.addView(Ui.icon(c, R.drawable.ic_battery_health, WHITE, 90), new LinearLayout.LayoutParams(dp(90), dp(90)));
        empty.addView(Ui.text(c, tr("Salute della batteria", "Battery health"), 32, WHITE, Ui.MEDIUM),
                Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(10), 0, 0));
        TextView et = Ui.text(c, tr("Con un dongle OBD Bluetooth (ELM327) il launcher legge dalla centralina della batteria lo stato di salute, "
                        + "le tensioni delle celle e le temperature. Solo lettura, solo ad auto accesa.",
                "With a Bluetooth OBD dongle (ELM327) the launcher reads the state of health, cell voltages and temperatures "
                        + "from the battery controller. Read only, only with the car on."), 20, SUB, Ui.REGULAR);
        et.setGravity(Gravity.CENTER_HORIZONTAL);
        empty.addView(et, Ui.margins(new LinearLayout.LayoutParams(dp(1100), -2), 0, dp(12), 0, 0));
        TextView pick = Ui.oneLine(Ui.text(c, tr("Scegli il dongle", "Choose the dongle"), 21, WHITE, Ui.MEDIUM));
        pick.setGravity(Gravity.CENTER);
        pick.setPadding(dp(30), 0, dp(30), 0);
        pick.setBackground(NewHomeView.pressChip(c, BLUE, 20, t));
        pick.setClickable(true);
        pick.setOnClickListener(v -> {
            SettingsView.openObd();
            host.openSettings();
        });
        empty.addView(pick, Ui.margins(new LinearLayout.LayoutParams(-2, dp(62)), 0, dp(26), 0, 0));
        // senza dongle il riscaldamento resta comandabile: tasto sotto «Scegli il dongle»
        heatPill = Ui.oneLine(Ui.text(c, "", 20, WHITE, Ui.MEDIUM));
        heatPill.setGravity(Gravity.CENTER);
        heatPill.setPadding(dp(26), 0, dp(26), 0);
        heatPill.setClickable(true);
        heatPill.setOnClickListener(v -> toggleHeat());
        heatPill.setVisibility(GONE);
        empty.addView(heatPill, Ui.margins(new LinearLayout.LayoutParams(-2, dp(56)), 0, dp(14), 0, 0));
        addView(empty, new LayoutParams(-1, -1));
        update();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Obd.addBatteryListener(onBattery);
        update();
    }

    @Override
    protected void onDetachedFromWindow() {
        Obd.removeBatteryListener(onBattery);
        super.onDetachedFromWindow();
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    private static String tr(String it, String en) { return L.it() ? it : en; }

    private LinearLayout card(Context c) {
        LinearLayout l = Ui.column(c);
        l.setBackground(NewHomeView.glass(c, 28));
        l.setPadding(dp(22), dp(16), dp(22), dp(18));
        return l;
    }

    private TextView caption(Context c, String s) {
        TextView tv = Ui.oneLine(Ui.text(c, s, 15, SUB, Ui.MEDIUM));
        tv.setLetterSpacing(0.13f);
        tv.setPadding(0, 0, 0, dp(10));
        return tv;
    }

    /** riquadro con didascalia e valore, affiancato in una riga */
    private TextView tile(Context c, LinearLayout row, String label, int marginLeft) {
        LinearLayout b = tileBox(c, label);
        row.addView(b, Ui.margins(Ui.lpWeight(0, -2, 1), marginLeft, 0, 0, 0));
        return (TextView) b.getChildAt(1);
    }

    private LinearLayout tileBox(Context c, String label) {
        LinearLayout b = Ui.column(c);
        b.setBackground(NewHomeView.chipBg(0x24FFFFFF, dp(20)));
        b.setPadding(dp(18), dp(12), dp(16), dp(12));
        TextView cap = Ui.oneLine(Ui.text(c, label, 14, SUB, Ui.REGULAR));
        cap.setLetterSpacing(0.09f);
        b.addView(cap);
        b.addView(Ui.oneLine(Ui.text(c, "—", 32, WHITE, Ui.MEDIUM)), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(4), 0, 0));
        return b;
    }

    /** «3,764» grande e «V» più piccola */
    private static CharSequence val(String num, String unit) {
        if (num == null) return "—";
        SpannableString s = new SpannableString(num + " " + unit);
        int a = num.length() + 1;
        s.setSpan(new RelativeSizeSpan(0.6f), a, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        s.setSpan(new ForegroundColorSpan(SUB), a, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    private static String n(double v, int dec) {
        return Double.isNaN(v) ? null : String.format(L.locale(), "%." + dec + "f", v);
    }

    /** sottotitolo della scheda (in alto, accanto al titolo «Batteria») */
    static String subtitle(Context c) {
        if (Obd.deviceAddress(c).isEmpty()) return tr("Serve un dongle OBD Bluetooth", "Needs a Bluetooth OBD dongle");
        Obd.Battery b = Obd.lastBattery(c);
        if (b == null) return tr("Letta dal dongle OBD · nessuna lettura ancora", "Read from the OBD dongle · no reading yet");
        return tr("Letta dal dongle OBD · ", "Read from the OBD dongle · ") + when(c, b.time);
    }

    /** «oggi alle 13:43», «ieri alle 9:10», «il 12/11 alle 18:05» */
    private static String when(Context c, long t) {
        boolean h24 = android.text.format.DateFormat.is24HourFormat(c);
        String hm = new SimpleDateFormat(h24 ? "HH:mm" : "h:mm a", L.locale()).format(new Date(t));
        Calendar now = Calendar.getInstance(), d = Calendar.getInstance();
        d.setTimeInMillis(t);
        int days = (now.get(Calendar.YEAR) - d.get(Calendar.YEAR)) * 366 + now.get(Calendar.DAY_OF_YEAR) - d.get(Calendar.DAY_OF_YEAR);
        if (days == 0) return tr("oggi alle ", "today at ") + hm;
        if (days == 1) return tr("ieri alle ", "yesterday at ") + hm;
        return new SimpleDateFormat(L.it() ? "'il' d/M 'alle' " : "d/M 'at' ", L.locale()).format(new Date(t)) + hm;
    }

    /** Riscaldamento batteria: v = 1 acceso, 0 spento, &lt; 0 l'auto non dà l'impostazione (riga nascosta). */
    void showHeat(int v) {
        if (v == heatShown) return;
        heatShown = v;
        if (v < 0) { heatRow.setVisibility(GONE); heatPill.setVisibility(GONE); return; }
        boolean on = v == 1;
        heatRow.setVisibility(VISIBLE);
        heatPill.setVisibility(VISIBLE);
        heatState.setText(on ? tr("Acceso", "On") : tr("Spento", "Off"));
        heatRow.setBackground(NewHomeView.pressChip(getContext(), on ? HEAT_ON : 0x24FFFFFF, 24, t));
        heatPill.setText(tr("Risc. batteria · ", "Battery heat · ") + (on ? tr("acceso", "on") : tr("spento", "off")));
        heatPill.setBackground(NewHomeView.pressChip(getContext(), on ? 0x66B98CFF : 0x2EFFFFFF, 22, t));
    }

    private void toggleHeat() {
        int cur = com.mg4.launcher.svc.EnergyMonitor.batteryHeatingCached();
        if (cur < 0) return;
        int want = cur == 1 ? 0 : 1;
        showHeat(want);   // subito sullo schermo; l'auto conferma alla prossima lettura
        new Thread(() -> {
            com.mg4.launcher.svc.CarProps cp = com.mg4.launcher.svc.VehicleClient.carProps();
            boolean ok = cp != null && cp.setInt(com.mg4.launcher.svc.CarProps.BATT_HEAT, want == 1 ? 1 : 2);
            com.mg4.launcher.svc.Diag.put("comando.ultimo", "riscaldamento batteria " + (want == 1 ? "acceso" : "spento")
                    + (ok ? " · inviato" : " · NON inviato"));
            if (ok) com.mg4.launcher.svc.EnergyMonitor.batteryHeatingChanged(want);
            else post(() -> showHeat(cur));
        }, "mg4-risc-batteria").start();
    }

    /** tre onde del calore sul tasto del riscaldamento (disegnate una volta: niente oggetti in onDraw) */
    private final class Waves extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Waves(Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(dp(6));
            p.setColor(WHITE);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            path.reset();
            float top = dp(6), step = (h - 2 * top) / 2f, wave = dp(9);
            for (int i = 0; i < 3; i++) {
                float x = w / 2f + (i - 1) * dp(23);
                path.moveTo(x, top);
                path.cubicTo(x + wave, top + step * 0.33f, x + wave, top + step * 0.66f, x, top + step);
                path.cubicTo(x - wave, top + step * 1.33f, x - wave, top + step * 1.66f, x, top + 2 * step);
            }
        }

        @Override
        protected void onDraw(Canvas cv) {
            cv.drawPath(path, p);
        }
    }

    void update() {
        Context c = getContext();
        showHeat(com.mg4.launcher.svc.EnergyMonitor.batteryHeatingCached());
        boolean has = !Obd.deviceAddress(c).isEmpty();
        content.setVisibility(has ? VISIBLE : GONE);
        empty.setVisibility(has ? GONE : VISIBLE);
        if (!has) return;
        Obd.Battery b = Obd.lastBattery(c);
        if (b == null) b = new Obd.Battery();
        ring.set(b.soh);
        minTv.setText(val(n(b.cellMin, 3), "V"));
        maxTv.setText(val(n(b.cellMax, 3), "V"));
        int mv = b.hasCells() ? (int) Math.round((b.cellMax - b.cellMin) * 1000) : -1;
        diffTv.setText(val(mv < 0 ? null : String.valueOf(mv), "mV"));
        scale.set(mv);
        if (mv < 0) {
            verdictTv.setVisibility(GONE);
            verdictSub.setText(tr("Premi «Leggi ora» ad auto accesa", "Press «Read now» with the car on"));
        } else {
            int col = mv < 30 ? GREEN : mv < 60 ? AMBER : RED;
            verdictTv.setVisibility(VISIBLE);
            verdictTv.setText(mv < 30 ? tr("Ben bilanciate", "Well balanced") : mv < 60 ? tr("Da tenere d'occhio", "Keep an eye on it")
                    : tr("Squilibrate", "Unbalanced"));
            verdictTv.setBackground(NewHomeView.chipBg((col & 0x00FFFFFF) | 0x38000000, dp(16), (col & 0x00FFFFFF) | 0x99000000, dp(1)));
            verdictSub.setText(mv < 30 ? tr("Celle quasi tutte alla stessa tensione: è quello che si vuole", "Cells at almost the same voltage: just what you want")
                    : mv < 60 ? tr("Differenza un po' alta: ricontrolla dopo una ricarica completa", "A bit high: check again after a full charge")
                    : tr("Differenza alta: conviene farla controllare", "High: worth having it checked"));
        }
        packTv.setText(val(n(b.pack, 1), "V"));
        String cur = n(b.current, 1);
        curTv.setText(val(cur == null ? null : (b.current > 0 ? "+" : "") + cur, "A"));
        tempTv.setText(val(n(b.temp, 1), "°C"));
        coolTv.setText(val(n(b.coolant, 1), "°C"));
        if (Double.isNaN(b.errors)) {
            errDot.setBackground(Ui.round(0x66FFFFFF, dp(6)));
            errTv.setText(tr("Errori della centralina: non letti", "Controller errors: not read"));
        } else if (b.errors == 0) {
            errDot.setBackground(Ui.round(GREEN, dp(6)));
            errTv.setText(tr("Nessun errore della centralina", "No controller errors"));
        } else {
            errDot.setBackground(Ui.round(RED, dp(6)));
            errTv.setText(tr("La centralina segnala un errore (codice ", "The controller reports an error (code ") + (int) b.errors + ")");
        }
        dongleTv.setText(Obd.deviceName(c));
        if (!Obd.busy()) dongleSub.setText(tr("Premi «Leggi ora» per una lettura nuova", "Tap «Read now» for a new reading"));
        readBtn.setEnabled(!Obd.busy());
        readBtn.setAlpha(Obd.busy() ? 0.5f : 1f);
    }

    /**
     * 1.0.1.151 (idea dell'utente): col telefono collegato la radio non riesce a collegarsi al dongle. «Leggi ora» mette il
     * telefono in attesa (PhoneHold: vivavoce e musica Bluetooth staccati), legge, si scollega dal dongle e riattacca il
     * telefono. Mai durante una chiamata; il telefono torna comunque entro 90 s.
     */
    private void readNow() {
        if (Obd.busy()) return;
        readBtn.setEnabled(false);
        readBtn.setAlpha(0.5f);
        // ponte OBD acceso (11/12/2026): il dongle passa dal telefono, che quindi resta collegato all'auto
        if (Obd.viaPhone(getContext()) || !com.mg4.launcher.svc.PhoneCalls.phoneConnected()) {
            runRead(false);
            return;
        }
        readDirect();
    }

    /** collegamento diretto della radio al dongle, col telefono «in attesa» */
    private void readDirect() {
        readBtn.setEnabled(false);
        readBtn.setAlpha(0.5f);
        dongleSub.setText(tr("Stacco per un momento il telefono…", "Disconnecting the phone for a moment…"));
        com.mg4.launcher.svc.PhoneHold.hold(getContext(), (ok, msg) -> {
            if (!ok) {
                dongleSub.setText(msg);
                readBtn.setEnabled(true);
                readBtn.setAlpha(1f);
                return;
            }
            runRead(true);
        });
    }

    private void runRead(boolean held) {
        Obd.test(getContext(), (text, done) -> {
            if (!done) {
                dongleSub.setText(text);
                return;
            }
            // ponte fallito: si ripiega da soli sul collegamento diretto (staccando il telefono, se è collegato)
            if (!held && Obd.bridgeFailed()) {
                readDirect();
                return;
            }
            if (held) com.mg4.launcher.svc.PhoneHold.release(getContext());
            update();
            boolean ok = text.startsWith(tr("Collegato", "Connected"));
            boolean phone = text.startsWith(tr("Con il telefono", "With the phone")) || text.startsWith(tr("Il telefono", "The phone"));
            String back = held ? tr(" · ricollego il telefono", " · reconnecting the phone") : "";
            dongleSub.setText((ok ? tr("Letta adesso", "Just read")
                    : phone ? tr("Telefono collegato: riprova «Leggi ora»", "Phone connected: try «Read now» again") : text) + back);
        }, held);
    }

    /** anello dello stato di salute, con il valore al centro */
    private final class Ring extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG), big = new Paint(Paint.ANTI_ALIAS_FLAG),
                unit = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private double soh = Double.NaN;

        Ring(Context c) {
            super(c);
            track.setStyle(Paint.Style.STROKE);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeCap(Paint.Cap.ROUND);
            big.setColor(WHITE);
            big.setTypeface(Ui.MEDIUM);
            big.setTextAlign(Paint.Align.CENTER);
            unit.setColor(SUB);
            unit.setTypeface(Ui.MEDIUM);
            small.setColor(SUB);
            small.setTypeface(Ui.REGULAR);
            small.setTextAlign(Paint.Align.CENTER);
        }

        void set(double v) {
            soh = v;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), s = Math.min(w, h), sw = s * 0.076f;
            float cx = w / 2f, cy = h / 2f, rad = s / 2f - sw / 2f - 1;
            r.set(cx - rad, cy - rad, cx + rad, cy + rad);
            track.setStrokeWidth(sw);
            track.setColor(EnergyScreen.trackColor());
            cv.drawOval(r, track);
            if (!Double.isNaN(soh)) {
                arc.setStrokeWidth(sw);
                SweepGradient g = new SweepGradient(cx, cy, new int[]{0xFF7CF0C0, GREEN, 0xFF7CF0C0}, new float[]{0f, 0.5f, 1f});
                android.graphics.Matrix m = new android.graphics.Matrix();
                m.setRotate(-90, cx, cy);
                g.setLocalMatrix(m);
                arc.setShader(g);
                cv.drawArc(r, -90, (float) (360 * Math.max(0, Math.min(1, soh / 100))), false, arc);
            }
            String num = Double.isNaN(soh) ? "—" : String.format(L.locale(), "%.1f", soh);
            big.setTextSize(s * 0.214f);
            unit.setTextSize(s * 0.097f);
            float nw = big.measureText(num), uw = Double.isNaN(soh) ? 0 : unit.measureText(" %");
            float x0 = cx - (nw + uw) / 2f, base = cy + s * 0.05f;
            big.setTextAlign(Paint.Align.LEFT);
            cv.drawText(num, x0, base, big);
            if (uw > 0) cv.drawText(" %", x0 + nw, base, unit);
            small.setTextSize(s * 0.066f);
            cv.drawText("SoH", cx, base + s * 0.13f, small);
        }
    }

    /** scala della differenza tra le celle: 0–100 mV, verde → ambra → rosso, con il segno */
    private final class Scale extends View {
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), mark = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int mv = -1;

        Scale(Context c) {
            super(c);
            mark.setColor(WHITE);
            txt.setColor(DIM);
            txt.setTypeface(Ui.REGULAR);
        }

        void set(int v) {
            mv = v;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), th = dp(14), top = dp(22);
            bar.setShader(new LinearGradient(0, 0, w, 0, new int[]{GREEN, GREEN, AMBER, RED}, new float[]{0f, 0.3f, 0.6f, 1f}, Shader.TileMode.CLAMP));
            bar.setAlpha(230);
            cv.drawRoundRect(0, top, w, top + th, th / 2, th / 2, bar);
            if (mv >= 0) {
                float x = Math.max(dp(2), Math.min(w - dp(2), w * Math.min(mv, 100) / 100f));
                cv.drawRoundRect(x - dp(2), top - dp(12), x + dp(2), top + th + dp(12), dp(2), dp(2), mark);
            }
            txt.setTextSize(dp(16));
            float y = top + th + dp(32);
            txt.setTextAlign(Paint.Align.LEFT);
            cv.drawText("0 mV", 0, y, txt);
            txt.setTextAlign(Paint.Align.CENTER);
            cv.drawText("30", w * 0.3f, y, txt);
            cv.drawText("60", w * 0.6f, y, txt);
            txt.setTextAlign(Paint.Align.RIGHT);
            cv.drawText("100+ mV", w, y, txt);
        }
    }
}
