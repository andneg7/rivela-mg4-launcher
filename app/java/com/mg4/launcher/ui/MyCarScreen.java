package com.mg4.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.svc.CarTurnPack;
import com.mg4.launcher.svc.EnergyMonitor;
import com.mg4.launcher.svc.Tagliando;
import com.mg4.launcher.svc.TyreLog;
import com.mg4.launcher.svc.VehicleClient;

import java.io.File;
import java.util.Locale;

/**
 * 1.0.1.147: scheda «La tua MG4». Al centro l'auto (dal 18/11/2026 le 8 viste della home, CarViewsView: tocco = vista
 * dopo; prima l'auto che si girava col dito, CarTurnView); a sinistra batteria, autonomia,
 * km totali e temperatura esterna; a destra (dal 19/11/2026) le 4 gomme insieme attorno alla sagoma dell'auto vista
 * dall'alto (TyresTopView); il clima impostato è stato tolto il 20/11/2026 (non serve, utente). I cartellini sulle ruote (ChipLayer) servivano con l'auto
 * girevole e restano spenti. Solo dati che l'auto dà davvero: niente porte né temperatura interna (non arrivano allo schermo).
 * Caratteri: Rajdhani (SIL OFL 1.1, assets/fonts). Senza il pacchetto delle immagini (CarTurnPack) l'auto è
 * l'immagine fissa di sempre e il pacchetto si scarica in sottofondo.
 */
public final class MyCarScreen extends FrameLayout {
    private static final int SOFT = 0xFFB9CDEB, ACCENT = 0xFF6EDCFF, WHITE = 0xFFFFFFFF;
    private static Typeface medium, semi;

    private final Prefs prefs;
    private final FrameLayout carBox;
    private CarTurnView turn;          // non più usata dal 18/11/2026 (resta per la colonna di destra: null = tutte le gomme)
    private CarViewsView views;
    private Car3DView still;
    private final TextView[] left = new TextView[3];
    /** 22/11/2026 (utente, proposta A): salute della batteria (SOH dal dongle OBD) accanto alla carica (SOC). */
    private TextView sohTv;
    private final TyresTopView tyres;
    private final TextView hint, status;
    private final ChipLayer chips;
    private VehicleClient.State last;
    // 20/11/2026 (chat A): riquadro «TAGLIANDO» sotto le gomme, tocco = pannello TagliandoView
    private final Tagliando tagliando;
    private final TextView serviceTv, serviceDue;
    private TagliandoView servicePanel;
    private ManualView manualPanel;
    // 26/11/2026 (chat B): registro del cambio gomme, tocco sulle gomme = pannello TyreLogView
    private final TyreLog tyreLog;
    private TyreLogView tyrePanel;
    private String packKey;

    static Typeface medium(Context c) {
        if (medium == null) {
            try { medium = Typeface.createFromAsset(c.getAssets(), "fonts/Rajdhani-Medium.ttf"); } catch (Exception e) { medium = Ui.MEDIUM; }
        }
        return medium;
    }

    static Typeface semi(Context c) {
        if (semi == null) {
            try { semi = Typeface.createFromAsset(c.getAssets(), "fonts/Rajdhani-SemiBold.ttf"); } catch (Exception e) { semi = Ui.MEDIUM; }
        }
        return semi;
    }

    private static String tr(String it, String en) {
        return com.mg4.launcher.L.it() ? it : en;
    }

    public MyCarScreen(Context c, Prefs prefs) {
        super(c);
        this.prefs = prefs;
        carBox = new FrameLayout(c);
        LayoutParams cl = new LayoutParams(-1, -1);
        cl.setMargins(dp(330), dp(40), dp(330), dp(40));
        addView(carBox, cl);

        chips = new ChipLayer(c);
        addView(chips, new LayoutParams(-1, -1));

        String[] lk = {tr("BATTERIA", "BATTERY"), tr("AUTONOMIA", "RANGE"), tr("TOTALE", "ODOMETER")};   // 11/12/2026 (l'utente): tolta la temperatura esterna
        LinearLayout leftCol = column(c, lk, left, false);
        addView(leftCol, colParams(Gravity.START));
        // 19/11/2026: colonna di destra = le 4 gomme attorno alla sagoma dall'alto (20/11: tolto il clima, richiesta dell'utente)
        LinearLayout rc = new LinearLayout(c);
        rc.setOrientation(LinearLayout.VERTICAL);
        rc.setGravity(Gravity.END);
        tyres = new TyresTopView(c);
        rc.addView(tyres, new LinearLayout.LayoutParams(dp(420), dp(370)));   // 300 + 70 per il pulsante «GOMME ›» sopra il muso
        tyreLog = new TyreLog(c);
        tyres.setOnClickListener(v -> openTyreLog());
        showTyreLog();
        tagliando = new Tagliando(c);
        LinearLayout sc = new LinearLayout(c);
        sc.setOrientation(LinearLayout.VERTICAL);
        sc.setGravity(Gravity.START);
        sc.setPadding(0, 0, dp(4), 0);   // senza spazio sopra e sotto: sta nei ~96 px di ESTERNA
        TextView sk = Ui.text(c, tr("TAGLIANDO  ›", "SERVICE  ›"), 15, SOFT, semi(c));
        sk.setLetterSpacing(0.2f);
        sc.addView(sk, new LinearLayout.LayoutParams(-2, -2));
        serviceTv = Ui.text(c, "", 34, WHITE, medium(c));
        sc.addView(serviceTv, new LinearLayout.LayoutParams(-2, -2));
        serviceDue = Ui.text(c, "", 16, SOFT, medium(c));
        sc.addView(serviceDue, new LinearLayout.LayoutParams(-2, -2));
        sc.setOnClickListener(v -> openService());
        // 11/12/2026 (l'utente): il tagliando passa nella colonna di sinistra, dove c'era la temperatura esterna
        LinearLayout.LayoutParams scl = new LinearLayout.LayoutParams(-2, -2);
        scl.topMargin = dp(6);
        leftCol.addView(sc, scl);
        showService();
        LayoutParams rl = new LayoutParams(-2, -1, Gravity.END | Gravity.TOP);
        rl.setMargins(0, dp(10), dp(20), dp(40));   // 80 → 10: la vista cresce di 70 in alto, il fondo resta dov'era
        addView(rc, rl);

        // 23/11/2026 (chat B, richiesta dell'utente): manuale di uso e manutenzione, tocco = pannello ManualView. In basso a
        // sinistra, sotto i valori (a destra gomme e tagliando occupano già tutta l'altezza)
        // 24/11/2026 (chat N, richiesta dell'utente «enfatizza di più la scritta manuale»): pulsante di vetro con il libro,
        // scritta più grande e chiara al posto della sola etichetta piccola
        LinearLayout mk = Ui.row(c);
        mk.setGravity(Gravity.CENTER_VERTICAL);
        mk.setPadding(dp(20), 0, dp(24), 0);
        mk.setBackground(Ui.round(0x336EDCFF, dp(28)));
        mk.addView(Ui.icon(c, com.mg4.launcher.R.drawable.ic_book, 0xFF6EDCFF, 28), new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView mkt = Ui.oneLine(Ui.text(c, tr("MANUALE  ›", "MANUAL  ›"), 19, WHITE, semi(c)));
        mkt.setLetterSpacing(0.16f);
        mk.addView(mkt, Ui.margins(Ui.lp(-2, -2), dp(12), 0, 0, 0));
        mk.setClickable(true);
        mk.setOnClickListener(v -> openManual());
        LayoutParams mkl = new LayoutParams(-2, dp(56), Gravity.BOTTOM | Gravity.START);
        mkl.leftMargin = dp(32);
        mkl.bottomMargin = dp(12);
        addView(mk, mkl);

        // 11/12/2026 (l'utente): badge «MG4» (sfondo trasparente) in basso a destra (280×62, +100%), nell'angolo ora libero
        android.widget.ImageView badge = new android.widget.ImageView(c);
        badge.setImageResource(com.mg4.launcher.R.drawable.mg4_badge);
        badge.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        LayoutParams bgl = new LayoutParams(dp(280), dp(62), Gravity.BOTTOM | Gravity.END);
        bgl.setMargins(0, 0, dp(32), dp(16));
        addView(badge, bgl);

        hint = Ui.text(c, tr("‹   TRASCINA PER GIRARE L'AUTO   ›", "‹   DRAG TO TURN THE CAR   ›"), 15, 0x99FFFFFF, semi(c));
        hint.setLetterSpacing(0.14f);
        LayoutParams hl = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hl.bottomMargin = dp(26);
        addView(hint, hl);

        status = Ui.text(c, "", 14, 0x99FFFFFF, semi(c));
        status.setLetterSpacing(0.08f);
        LayoutParams sl = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sl.bottomMargin = dp(26);
        addView(status, sl);

        applyCarLook();
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    private LayoutParams colParams(int g) {
        LayoutParams l = new LayoutParams(dp(300), -1, g | Gravity.TOP);
        l.setMargins(dp(40), dp(96), dp(40), dp(40));
        return l;
    }

    private LinearLayout column(Context c, String[] keys, TextView[] vals, boolean end) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(end ? Gravity.END : Gravity.START);
        for (int i = 0; i < keys.length; i++) {
            TextView k = Ui.text(c, keys[i], 15, SOFT, semi(c));
            k.setLetterSpacing(0.2f);
            k.setTag("k" + i);
            col.addView(k, new LinearLayout.LayoutParams(-2, -2));
            TextView v = Ui.text(c, "—", 56, WHITE, medium(c));
            LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(-2, -2);
            // 1.0.1.151: righe più strette, la quarta (ESTERNA) era tagliata in basso. Rajdhani a 56 sp ha ~16 px vuoti
            // sopra le cifre e ~19 sotto: si recuperano con i margini (passo da ~112 a ~92 px, spazi visibili quasi uguali)
            vl.topMargin = -dp(4);
            vl.bottomMargin = dp(6);
            if (i == 0 && !end) {
                // 22/11/2026 (proposta A): SOC grande e SOH accanto più piccolo, ognuno con la sua etichetta piccola.
                // Le etichette aggiungono ~16 dp: si tolgono dagli spazi tra le righe (sotto, bottomMargin delle altre)
                LinearLayout row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.BOTTOM);
                LinearLayout a = new LinearLayout(c);
                a.setOrientation(LinearLayout.VERTICAL);
                a.addView(tag(c, "SOC"), new LinearLayout.LayoutParams(-2, -2));
                LinearLayout.LayoutParams va = new LinearLayout.LayoutParams(-2, -2);
                va.topMargin = -dp(8);
                a.addView(v, va);
                row.addView(a, new LinearLayout.LayoutParams(-2, -2));
                LinearLayout h = new LinearLayout(c);
                h.setOrientation(LinearLayout.VERTICAL);
                h.addView(tag(c, "SOH"), new LinearLayout.LayoutParams(-2, -2));
                sohTv = Ui.text(c, "—", 34, WHITE, medium(c));
                LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
                sl.topMargin = -dp(4);
                sl.bottomMargin = dp(9);   // stessa linea di base del numero grande
                h.addView(sohTv, sl);
                LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-2, -2);
                hl.leftMargin = dp(28);
                row.addView(h, hl);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
                rl.topMargin = -dp(2);
                rl.bottomMargin = dp(2);
                col.addView(row, rl);
                vals[i] = v;
                continue;
            }
            if (!end) vl.bottomMargin = dp(2);
            col.addView(v, vl);
            vals[i] = v;
        }
        return col;
    }

    /** Etichetta piccola sopra SOC e SOH. */
    private static TextView tag(Context c, String t) {
        TextView k = Ui.text(c, t, 13, SOFT, semi(c));
        k.setLetterSpacing(0.15f);
        return k;
    }

    /** Numero grande e unità piccola accanto (in azzurro chiaro). */
    private static CharSequence num(String n, String unit) {
        SpannableStringBuilder b = new SpannableStringBuilder(n);
        if (unit != null && !unit.isEmpty()) {
            int s = b.length();
            b.append(' ').append(unit);
            b.setSpan(new RelativeSizeSpan(0.42f), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new ForegroundColorSpan(SOFT), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return b;
    }

    // ---- auto: girevole se c'è il pacchetto, altrimenti l'immagine fissa (e il pacchetto si scarica)

    public void applyCarLook() {
        com.mg4.launcher.svc.CarRims.init(getContext());
        int ci = prefs.carColorIndex();
        boolean roof = prefs.blackRoof();
        String key = CarTurnPack.key(ci, roof);
        if (key.equals(packKey) && (views != null || still != null)) {
            if (still != null) still.setLook(Prefs.CAR_COLOR_VALUES[ci], roof);
            return;
        }
        packKey = key;
        carBox.removeAllViews();
        turn = null;
        views = null;
        still = null;
        boolean fresh = CarTurnPack.ready(getContext(), key);
        // pacchetto di una versione vecchia: si usa intanto e si scarica quello nuovo in sottofondo
        if (!fresh && CarTurnPack.present(getContext(), key) && !CarTurnPack.busy(key)) {
            CarTurnPack.fetch(getContext(), prefs.updateRepo(), prefs.githubToken(), key, (ok, err) -> {
                if (ok && key.equals(packKey)) { packKey = null; applyCarLook(); }
            });
        }
        // 18/11/2026 (richiesta dell'utente): niente più auto girevole, le stesse 8 viste della home (tocco = vista dopo)
        File pd = CarTurnPack.dir(getContext(), key);
        if ((fresh || CarTurnPack.present(getContext(), key)) && CarViewsView.hasViews(pd)) {
            CarViewsView v = new CarViewsView(getContext(), pd, null);
            if (v.isReady()) {
                views = v;
                carBox.addView(v, new LayoutParams(-1, -1));
                status.setText("");
                hint.setVisibility(GONE);
                chips.show(false);
                return;
            }
        }
        Car3DView s = new Car3DView(getContext(), 1);
        s.setLook(Prefs.CAR_COLOR_VALUES[ci], roof);
        still = s;
        carBox.addView(s, new LayoutParams(-1, -1));
        hint.setVisibility(GONE);
        chips.show(false);
        if (CarTurnPack.busy(key)) status.setText(tr("SCARICO LE VISTE DELL'AUTO…", "DOWNLOADING THE CAR VIEWS…"));
        else {
            status.setText(tr("SCARICO LE VISTE DELL'AUTO…", "DOWNLOADING THE CAR VIEWS…"));
            CarTurnPack.fetch(getContext(), prefs.updateRepo(), prefs.githubToken(), key, (ok, err) -> {
                if (!key.equals(packKey)) return;
                if (ok) {
                    packKey = null;          // ricarica con le 8 viste
                    applyCarLook();
                } else status.setText(tr("VISTE NON DISPONIBILI PER QUESTO COLORE", "VIEWS NOT AVAILABLE FOR THIS COLOUR"));
            });
        }
    }

    // ---- tagliando (chat A, 20/11/2026)

    private void showService() {
        int lv = tagliando.level();
        Same.text(serviceTv, tagliando.shortText());
        serviceTv.setTextColor(lv == Tagliando.LEVEL_DUE ? TagliandoView.DUE : lv == Tagliando.LEVEL_NEAR ? TagliandoView.NEAR : WHITE);
        Same.text(serviceDue, tagliando.dueText());
    }

    private void openService() {
        if (servicePanel != null) return;
        servicePanel = new TagliandoView(getContext(), tagliando, () -> {
            removeView(servicePanel);
            servicePanel = null;
            showService();
        });
        addView(servicePanel, new LayoutParams(-1, -1));
    }

    // ---- registro del cambio gomme (chat B, 26/11/2026)

    private void showTyreLog() {
        tyres.setReminder(tyreReminderSoon());
        java.util.List<TyreLog.Entry> list = tyreLog.history();
        if (list.isEmpty()) {
            tyres.setLog("", "");
            return;
        }
        int km = TyreLog.kmDriven(list, 0);
        tyres.setLog(TyreLogView.typeName(list.get(0).type), km >= 0 ? Tagliando.km(km) : "");
    }

    /** 27/11 (l'utente): il prossimo promemoria delle gomme se manca poco (14 giorni) o è arrivato: «Oggi», «Domani», «15/10» */
    private String tyreReminderSoon() {
        long now = System.currentTimeMillis();
        for (com.mg4.launcher.svc.Reminders.Entry e : com.mg4.launcher.svc.Reminders.get(getContext()).all()) {
            if (!com.mg4.launcher.svc.Reminders.KIND_TYRES.equals(e.kind)) continue;
            long at = e.showAt();   // elenco in ordine: il primo delle gomme è il prossimo
            if (at - now > 14L * 24 * 60 * 60 * 1000) return "";
            int today = Tagliando.today();
            int day = e.date;
            if (at <= now || day <= today) return com.mg4.launcher.L.s(com.mg4.launcher.R.string.tyre_today);
            if (day == com.mg4.launcher.svc.Reminders.plusDays(today, 1)) return com.mg4.launcher.L.s(com.mg4.launcher.R.string.rem_tomorrow);
            return String.format(java.util.Locale.ROOT, "%02d/%02d", day % 100, day / 100 % 100);
        }
        return "";
    }

    private void openTyreLog() {
        if (tyrePanel != null) return;
        tyrePanel = new TyreLogView(getContext(), tyreLog, () -> {
            removeView(tyrePanel);
            tyrePanel = null;
            showTyreLog();
        });
        addView(tyrePanel, new LayoutParams(-1, -1));
    }

    // ---- manuale (chat B, 23/11/2026)

    private void openManual() {
        if (manualPanel != null) return;
        manualPanel = new ManualView(getContext(), prefs, () -> {
            removeView(manualPanel);
            manualPanel = null;
        });
        addView(manualPanel, new LayoutParams(-1, -1));
    }

    // ---- dati

    public void onVehicle(VehicleClient.State s) {
        if (s == null) return;
        last = s;
        boolean mi = Units.miles(prefs, s.distUnit);
        Same.text(left[0], s.soc >= 0 && s.soc <= 100 ? num(String.valueOf(Math.round(s.soc)), "%") : "—");
        left[0].setTextColor(ACCENT);
        if (sohTv != null) {
            // SOH: ultimo valore letto dal dongle OBD (salvato), «—» se non c'è mai stato
            com.mg4.launcher.svc.Obd.Battery ob = com.mg4.launcher.svc.Obd.lastBattery(getContext());
            double soh = ob == null ? Double.NaN : ob.soh;
            Same.text(sohTv, !Double.isNaN(soh) && soh > 50 && soh <= 110 ? num(String.format(com.mg4.launcher.L.locale(), "%.1f", soh), "%") : "—");
        }
        Same.text(left[1], s.rangeKm >= 0 ? num(String.valueOf(Units.range(s.rangeKm, mi)), mi ? "mi" : "km") : "—");
        int odo = EnergyMonitor.odometerKm();
        Same.text(left[2], odo > 0 ? num(String.format(Locale.ITALY, "%,d", mi ? Math.round(odo * Units.KM_TO_MI) : odo), mi ? "mi" : "km") : "—");
        // gomme: tutte e 4 insieme attorno alla sagoma dall'alto
        tyres.set(s.tireBar, s.tireTemp);
        showTyreLog();
        showService();
        chips.invalidate();
    }

    /** ordine di tireBar: anteriore sinistra, anteriore destra, posteriore sinistra, posteriore destra */
    private static String tyreName(int i) {
        String[] it = {"Gomma ant. sx", "Gomma ant. dx", "Gomma post. sx", "Gomma post. dx"};
        String[] en = {"Front left tyre", "Front right tyre", "Rear left tyre", "Rear right tyre"};
        return tr(it[i], en[i]);
    }

    // ---- cartellini sulle ruote

    private final class ChipLayer extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
                stroke = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG),
                lab = new Paint(Paint.ANTI_ALIAS_FLAG), val = new Paint(Paint.ANTI_ALIAS_FLAG), unit = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float alpha;
        private ValueAnimator anim;

        ChipLayer(Context c) {
            super(c);
            line.setColor(0xAAFFFFFF);
            line.setStrokeWidth(dp(1.5f));
            fill.setColor(0xB9081428);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1));
            stroke.setColor(0x5A6EDCFF);
            dot.setColor(ACCENT);
            lab.setTypeface(semi(c));
            lab.setTextSize(dp(14));
            lab.setColor(SOFT);
            lab.setLetterSpacing(0.15f);
            val.setTypeface(medium(c));
            val.setTextSize(dp(32));
            val.setColor(WHITE);
            unit.setTypeface(medium(c));
            unit.setTextSize(dp(18));
            unit.setColor(SOFT);
        }

        void show(boolean on) {
            float to = on ? 1f : 0f;
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(alpha, to);
            anim.setDuration(on ? 450 : 150);
            anim.addUpdateListener(a -> { alpha = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }

        private int frame;        // ultima vista su cui l'auto si è fermata (i cartellini restano dove erano mentre svaniscono)

        private int slot(int[] side) { return (side[1] < 0 ? 0 : 2) + (side[0] < 0 ? 0 : 1); }

        @Override
        protected void onDraw(Canvas c) {
            if (alpha <= 0.01f || turn == null || last == null) return;
            int a = Math.round(alpha * 255);
            int f = turn.restFrame();
            if (f >= 0) frame = f;
            int side = turn.sideInView(frame);
            if (side == 0) return;
            // le due ruote del lato che si vede: quella più a sinistra nello schermo ha il cartellino a sinistra, l'altra a destra
            int n = turn.wheelCount(), k = 0;
            int[] idx = new int[2];
            float[][] pts = new float[2][];
            for (int i = 0; i < n && k < 2; i++) {
                int[] sd = turn.wheelSide(i);
                if (sd == null || Integer.signum(sd[0]) != side) continue;
                float[] p = turn.wheelInView(frame, i);
                if (p == null) continue;
                idx[k] = i;
                pts[k++] = p;
            }
            for (int q = 0; q < k; q++) {
                int i = idx[q];
                int[] sd = turn.wheelSide(i);
                float px = pts[q][0] + carBox.getLeft(), py = pts[q][1] + carBox.getTop();
                int slot = slot(sd);
                boolean leftChip = k < 2 || pts[q][0] <= pts[1 - q][0];
                float w = dp(200), h = dp(70);
                float bx = leftChip ? px - dp(250) - w / 2 : px + dp(110), by = leftChip ? py + dp(36) : py + dp(56);
                bx = Math.max(dp(8), Math.min(getWidth() - w - dp(8), bx));
                by = Math.min(getHeight() - h - dp(60), by);
                // linea dal mozzo al cartellino, punto con anello
                line.setAlpha(Math.round(a * 0.67f));
                c.drawLine(px, py, leftChip ? bx + w : bx, by + h / 2, line);
                dot.setAlpha(a);
                dot.setStyle(Paint.Style.FILL);
                c.drawCircle(px, py, dp(7), dot);
                dot.setStyle(Paint.Style.STROKE);
                dot.setStrokeWidth(dp(2));
                dot.setAlpha(Math.round(a * 0.45f));
                c.drawCircle(px, py, dp(13), dot);
                RectF r = new RectF(bx, by, bx + w, by + h);
                fill.setAlpha(Math.round(a * 0.73f));
                c.drawRoundRect(r, dp(14), dp(14), fill);
                stroke.setAlpha(Math.round(a * 0.35f));
                c.drawRoundRect(r, dp(14), dp(14), stroke);
                dot.setStyle(Paint.Style.FILL);
                dot.setAlpha(a);
                c.drawRect(bx + dp(1), by + dp(12), bx + dp(4), by + h - dp(12), dot);
                lab.setAlpha(a);
                c.drawText(tyreName(slot).toUpperCase(Locale.ROOT), bx + dp(16), by + dp(22), lab);
                float b = last.tireBar[slot];
                String v = Float.isNaN(b) || b <= 0 ? "—" : String.format(Locale.ITALY, "%.1f", b);
                val.setAlpha(a);
                c.drawText(v, bx + dp(16), by + dp(56), val);
                if (!v.equals("—")) {
                    unit.setAlpha(a);
                    c.drawText("bar", bx + dp(16) + val.measureText(v) + dp(6), by + dp(56), unit);
                }
            }
        }
    }
}
