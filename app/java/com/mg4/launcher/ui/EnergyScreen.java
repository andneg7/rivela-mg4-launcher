package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.EnergyMonitor;
import com.mg4.launcher.svc.VehicleClient;

import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Versione privata: schermata «Energia» della home Nuova (mostrata da NewHomeView al posto delle schede, tra la riga
 * di stato e la barra in basso). Tre schede:
 * <ul>
 * <li>Ricarica: l'auto 3D vera a 3/4 davanti (Car3DView a inquadratura fissa) con la colonnina (wallbox AC o
 * colonnina rapida DC), il cavo che arriva allo sportello di ricarica e l'energia che scorre lungo il cavo mentre
 * carica; a destra percentuale, autonomia, barra con il limite trascinabile, corrente AC oppure potenza e tempo (DC);</li>
 * <li>Scarica (V2L): barra arancione con il limite di scarica (si imposta da qui), potenza e
 * tempo stimato, avvio/arresto;</li>
 * <li>Consumi: l'auto non dà i dati dei consumi alle altre app, quindi niente numeri inventati: si apre l'app originale.</li>
 * </ul>
 * Prestazioni: il 3D si ridisegna solo quando cambia qualcosa; l'animazione del cavo gira solo se la schermata si vede
 * e l'auto sta caricando.
 */
public final class EnergyScreen extends LinearLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF;
    private static final int CHIP = 0x2EFFFFFF, CHIP_ON = 0xF2FFFFFF, ACCENT = 0xFF6B4FA0, BLUE = 0xFF1F6BFF;
    private static final int RED = 0xFFE0434F, GREEN = 0xFF3BEA8F;

    public static final int TAB_CHARGE = 0, TAB_V2L = 1, TAB_USAGE = 2, TAB_CURVE = 3, TAB_BATTERY = 4;
    /**
     * 24/11/2026 (utente 13:05, scelta «A» 13:15): lo storico delle ricariche sta dentro la scheda Ricarica, aperto dal
     * tasto «Storico ricariche» nell'angolo in alto a sinistra del riquadro con l'auto; prende il posto dei due
     * riquadri e «‹ Ricarica» lo chiude. Non è più una scheda della barra (lo era stato per un'ora, c8bd240).
     */
    private boolean history;

    /**
     * Sportello di ricarica sul modello 3D (mm: x a destra, y verso il retro, z verso il basso, origine a terra al
     * centro): parafango posteriore sinistro (il lato che si vede), davanti al fanale, sopra la ruota.
     * Ricavato dalle coordinate di car3d.bin (fanali y 1788..2129, carrozzeria a x -905 a quell'altezza).
     */
    private static final float PORT_X = -905f, PORT_Y = 1640f, PORT_Z = -960f;
    /** inquadratura dell'auto come nel mockup: 3/4 davanti a sinistra, camera bassa, poca prospettiva */
    private static final float CAM_YAW = -45f, CAM_PITCH = 7f, CAM_FOV = 20f, CAM_ZOOM = 1.064f, CAM_TARGET_Z = -760f;
    /** larghezza della vista 3D rispetto all'altezza della scheda (900 × 435 nel mockup) */
    private static final float CAR_ASPECT = 900f / 435f;

    private final Theme t;
    private final Prefs prefs;
    private final HomeHost host;
    private final VehicleClient vehicle;

    private VehicleClient.State lastV;
    private int tab = TAB_CHARGE;
    private boolean paused;

    // riga in alto
    private final TextView[] tabTv = new TextView[5];
    private final ImageView titleIcon;
    private final TextView titleTv, tagTv, subTv;
    private final FrameLayout lockBtn, actBtn, chLock, chAct;
    private final ImageView chLockIv, chActIv, v2lActIv, v2lLockIv;
    private final FrameLayout v2lLock;
    private final FrameLayout v2lAct;
    private final TextView v2lActTv;
    private long v2lLogAt;
    private final LinearLayout chBtns, acRow;
    private final ImageView lockIv, actIv;

    // schede
    private final FrameLayout body;
    private final View chargeBody, v2lBody, usageBody, chargesBody, curveBody, batteryBody, tripsBody, climateBody;
    /** Storico viaggi aperto dentro Consumi (02/12/2026) */
    private boolean trips;
    /** tabella del clima da remoto aperta (05/12/2026) */
    private boolean climate;

    // ricarica
    private final Car3DView car;
    private final ChargerView charger;
    // 20/11/2026: grafica alternativa «batteria nell'auto» (impostazioni); la grafica di serie resta auto 3D + colonnina
    private View credit;
    private FrameLayout chargeCard;
    private final TextView socTv, kmTv, kmUnit, limitLbl, planChip;
    private final ChargeBar bar;
    private final LinearLayout acBox, dcBox;
    private final TextView[] curTv = new TextView[4];
    private final TextView vaTv;
    private TextView addedCap;
    private final TextView dcKw, dcTime;
    // 22/11/2026 (utente): in DC al posto della programmazione i kWh caricati nella sessione
    private final LinearLayout planRow, sessRow;
    private final TextView sessKwh;
    private int localLimit = -1, localCur = -1;
    private long localLimitUntil, localCurUntil;

    // V2L
    private final DischargeBar dbar;
    private final TextView v2lKw, v2lTime;

    public EnergyScreen(Context c, Theme t, Prefs prefs, HomeHost host, VehicleClient vehicle) {
        super(c);
        setOrientation(VERTICAL);
        this.vehicle = vehicle;
        this.host = host;
        this.prefs = prefs;
        this.t = t;

        // ---------------- riga in alto: schede, titolo, pulsanti
        LinearLayout top = Ui.row(c);
        LinearLayout seg = Ui.row(c);
        seg.setPadding(dp(6), dp(6), dp(6), dp(6));
        seg.setBackground(NewHomeView.glass(c, 30));
        String[] names = {tr("Ricarica", "Charging"), tr("Scarica (V2L)", "Discharge (V2L)"), tr("Consumi", "Consumption"), tr("Curva DC", "DC curve"),
                tr("Batteria", "Battery")};
        for (int i = 0; i < 5; i++) {
            final int k = i;
            TextView tv = Ui.oneLine(Ui.text(c, names[i], 25, WHITE, Ui.REGULAR));
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(24), 0, dp(24), 0);
            tv.setClickable(true);
            tv.setOnClickListener(v -> { trips = false; climate = false; setTab(k); });   // toccare una scheda chiude lo Storico viaggi
            tabTv[i] = tv;
            seg.addView(tv, new LayoutParams(-2, -1));
        }
        top.addView(seg, new LayoutParams(-2, dp(84)));

        LinearLayout head = Ui.column(c);
        LinearLayout hl = Ui.row(c);
        titleIcon = Ui.icon(c, R.drawable.ic_bolt, WHITE, 34);
        hl.addView(titleIcon, Ui.margins(new LayoutParams(dp(34), dp(34)), 0, 0, dp(14), 0));
        titleTv = Ui.oneLine(Ui.text(c, "", 34, WHITE, Ui.MEDIUM));
        hl.addView(titleTv, new LayoutParams(-2, -2));
        tagTv = Ui.text(c, "", 17, WHITE, Ui.MEDIUM);
        tagTv.setPadding(dp(10), dp(3), dp(10), dp(3));
        tagTv.setBackground(NewHomeView.chipBg(0x40FFFFFF, dp(8)));
        hl.addView(tagTv, Ui.margins(new LayoutParams(-2, -2), dp(14), 0, 0, 0));
        head.addView(hl);
        subTv = Ui.oneLine(Ui.text(c, "", 20, SUB, Ui.REGULAR));
        head.addView(subTv, Ui.margins(new LayoutParams(-2, -2), 0, dp(8), 0, 0));
        top.addView(head, Ui.margins(Ui.lpWeight(0, -2, 1), dp(30), 0, dp(16), 0));
        // 24/11/2026 (utente 21:59): demo dell'emulatore, pressione lunga sul titolo → pannello degli scenari (mai sull'auto)
        if (vehicle != null && vehicle.demo() != null) head.setOnLongClickListener(v -> { askDemo(); return true; });

        lockBtn = new FrameLayout(c);
        lockBtn.setBackground(NewHomeView.pressChip(c, 0x38FFFFFF, 24, t));
        lockBtn.setClickable(true);
        lockBtn.setOnClickListener(v -> unlockSocket());
        lockIv = Ui.icon(c, R.drawable.ic_lock_closed, WHITE, 36);
        lockBtn.addView(lockIv, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
        lockBtn.setContentDescription(tr("Sblocca la presa", "Unlock the socket"));
        top.addView(lockBtn, new LayoutParams(dp(78), dp(78)));
        actBtn = new FrameLayout(c);
        actBtn.setClickable(true);
        actBtn.setOnClickListener(v -> startStop());
        actIv = Ui.icon(c, R.drawable.ic_play, WHITE, 34);
        actBtn.addView(actIv, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
        top.addView(actBtn, Ui.margins(new LayoutParams(dp(78), dp(78)), dp(14), 0, 0, 0));
        addView(top, new LayoutParams(-1, dp(84)));

        body = new FrameLayout(c);
        addView(body, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(13), 0, 0));

        // ---------------- Ricarica
        LinearLayout cb = Ui.row(c);
        cb.setGravity(Gravity.NO_GRAVITY);
        final FrameLayout card = new FrameLayout(c);
        card.setBackground(NewHomeView.glass(c, 30));
        card.setClipToOutline(true);
        car = new Car3DView(c, Car3DView.SLOT_ENERGY);
        car.setFixedView(CAM_YAW, CAM_PITCH, CAM_FOV, CAM_ZOOM, CAM_TARGET_Z);
        card.addView(car, new FrameLayout.LayoutParams(dp(900), -1, Gravity.START | Gravity.TOP));
        charger = new ChargerView(c, car);
        card.addView(charger, new FrameLayout.LayoutParams(-1, -1));
        // la vista 3D cambia misura: lo sportello si riproietta e il cavo si rifà
        car.addOnLayoutChangeListener((v, l, tt, r, b, ol, ot, or, ob) -> charger.invalidateCable());
        // la vista 3D è larga in proporzione all'altezza della scheda (così auto e colonnina restano allineate)
        card.addOnLayoutChangeListener((v, l, tt, r, b, ol, ot, or, ob) -> {
            int hh = b - tt, want = Math.min(r - l, Math.round(hh * CAR_ASPECT));
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) car.getLayoutParams();
            if (hh > 0 && lp.width != want) {
                lp.width = want;
                v.post(() -> car.setLayoutParams(lp));
            }
        });
        // 24/11/2026 (utente 13:19): niente riquadro della potenza qui («deve rimanere solo sulla wallbox e sulla
        // colonnina»); prima restava solo con la grafica «batteria nell'auto»
        // in alto a sinistra: tasto «Storico ricariche» (24/11/2026)
        LinearLayout corner = Ui.column(c);
        LinearLayout hb = Ui.row(c);
        hb.setGravity(Gravity.CENTER_VERTICAL);
        hb.setPadding(dp(18), 0, dp(24), 0);
        hb.setBackground(NewHomeView.pressChip(c, 0x2EFFFFFF, 30, t));
        hb.setClickable(true);
        hb.setOnClickListener(v -> showHistory(true));
        hb.addView(Ui.icon(c, R.drawable.ic_history, WHITE, 30), new LayoutParams(dp(30), dp(30)));
        hb.addView(Ui.oneLine(Ui.text(c, tr("Storico ricariche", "Charge history"), 21, WHITE, Ui.REGULAR)),
                Ui.margins(new LayoutParams(-2, -2), dp(12), 0, 0, 0));
        corner.addView(hb, new LayoutParams(-2, dp(60)));
        FrameLayout.LayoutParams kl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        kl.setMargins(dp(24), dp(24), 0, 0);
        card.addView(corner, kl);
        TextView cr = Ui.text(c, "3D © MattDoesBlender · CC BY-NC-SA", 11, DIM, Ui.REGULAR);
        credit = cr;
        chargeCard = card;
        FrameLayout.LayoutParams crl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        crl.setMargins(0, 0, dp(22), dp(14));
        card.addView(cr, crl);
        cb.addView(card, Ui.lpWeight(0, -1, 1));

        LinearLayout st = Ui.column(c);
        st.setBackground(NewHomeView.glass(c, 30));
        st.setPadding(dp(28), dp(18), dp(28), dp(22));
        socTv = Ui.text(c, "—", 92, WHITE, Ui.MEDIUM);   // non mostrati: percentuale e autonomia stanno dentro la barra
        kmTv = Ui.text(c, "—", 34, WHITE, Ui.REGULAR);
        kmUnit = Ui.text(c, "km", 20, SUB, Ui.REGULAR);
        bar = new ChargeBar(c);
        bar.listener = new ChargeBar.Listener() {
            @Override public void moving(int pct) { showLimit(pct); }
            @Override public void picked(int pct) { pickLimit(pct); }
        };
        st.addView(bar, Ui.margins(new LayoutParams(-1, dp(186)), 0, 0, 0, 0));
        limitLbl = Ui.text(c, "", 19, SUB, Ui.REGULAR);   // non mostrata: il limite sta nell'etichetta sopra la barra
        // ricarica programmata: riepilogo, si tocca per cambiare orari
        planChip = Ui.oneLine(Ui.text(c, "", 20, WHITE, Ui.MEDIUM));
        planChip.setGravity(Gravity.CENTER_VERTICAL);
        planChip.setPadding(dp(22), 0, dp(22), 0);
        planChip.setBackground(NewHomeView.pressChip(c, CHIP, 22, t));
        planChip.setClickable(true);
        planChip.setOnClickListener(v -> askPlan());
        // 19/11/2026: il riscaldamento della batteria è passato nella scheda Batteria (BatteriaView)
        planRow = Ui.row(c);
        planRow.addView(planChip, Ui.lpWeight(0, -1, 1));
        st.addView(planRow, Ui.margins(new LayoutParams(-1, dp(60)), 0, dp(14), 0, 0));
        // DC: energia caricata nella sessione (stessa misura di «Aggiunta»), al posto della programmazione
        sessRow = Ui.row(c);
        sessRow.setGravity(Gravity.CENTER_VERTICAL);
        sessRow.setPadding(dp(22), 0, dp(22), 0);
        sessRow.setBackground(NewHomeView.chipBg(CHIP, dp(22)));
        sessRow.addView(caption(c, tr("CARICATI IN QUESTA SESSIONE", "CHARGED THIS SESSION")), Ui.lpWeight(0, -2, 1));
        sessKwh = Ui.oneLine(Ui.text(c, "—", 30, WHITE, Ui.MEDIUM));
        sessRow.addView(sessKwh, new LayoutParams(-2, -2));
        sessRow.setVisibility(GONE);
        st.addView(sessRow, Ui.margins(new LayoutParams(-1, dp(60)), 0, dp(14), 0, 0));
        st.addView(new View(c), Ui.lpWeight(-1, 0, 1));
        // corrente AC (selettore) oppure potenza e tempo (DC: l'auto non dà tensione e corrente)
        acBox = Ui.column(c);
        acBox.setBackground(NewHomeView.chipBg(0x24FFFFFF, dp(22)));
        acBox.setPadding(dp(18), dp(12), dp(18), dp(14));
        LinearLayout ar = Ui.row(c);
        ar.setGravity(Gravity.BOTTOM);
        acRow = ar;
        LinearLayout sel = Ui.column(c);
        sel.addView(caption(c, tr("CORRENTE AC", "AC CURRENT")));
        LinearLayout cs = Ui.row(c);
        cs.setPadding(dp(4), dp(4), dp(4), dp(4));
        cs.setBackground(NewHomeView.chipBg(0x1FFFFFFF, dp(22)));
        for (int i = 0; i < 4; i++) {
            final int code = i + 1;
            TextView tv = Ui.text(c, VehicleClient.CURRENT_LABELS[i], 21, SUB, Ui.MEDIUM);
            tv.setGravity(Gravity.CENTER);
            tv.setClickable(true);
            tv.setOnClickListener(v -> pickCurrent(code));
            curTv[i] = tv;
            cs.addView(tv, new LayoutParams(dp(66), -1));
        }
        sel.addView(cs, Ui.margins(new LayoutParams(-2, dp(58)), 0, dp(8), 0, 0));
        ar.addView(sel, new LayoutParams(-2, -2));
        // a destra, nello spazio libero: energia aggiunta dalla ricarica (in corso o l'ultima)
        LinearLayout info = Ui.column(c);
        info.setGravity(Gravity.END);
        TextView ic = caption(c, tr("AGGIUNTA", "ADDED"));
        ic.setGravity(Gravity.END);
        ic.setSingleLine(true);
        ic.setEllipsize(null);
        addedCap = ic;
        info.addView(ic);
        vaTv = Ui.oneLine(Ui.text(c, "—", 32, WHITE, Ui.MEDIUM));
        vaTv.setGravity(Gravity.END);
        info.addView(vaTv, Ui.margins(new LayoutParams(-2, dp(58)), 0, dp(8), 0, 0));
        ar.addView(info, Ui.margins(Ui.lpWeight(0, -2, 1f), dp(10), 0, 0, 0));   // prende lo spazio libero: niente scritte troncate
        // sblocco presa e avvia/ferma: nella tile in basso (AC qui, DC accanto a potenza e tempo)
        chBtns = Ui.row(c);
        chLock = new FrameLayout(c);
        chLock.setBackground(NewHomeView.pressChip(c, 0x38FFFFFF, 22, t));
        chLock.setClickable(true);
        chLock.setOnClickListener(v -> unlockSocket());
        chLockIv = Ui.icon(c, R.drawable.ic_lock_closed, WHITE, 40);
        chLock.addView(chLockIv, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
        chLock.setContentDescription(tr("Sblocca la presa", "Unlock the socket"));
        chBtns.addView(chLock, new LayoutParams(dp(78), dp(78)));
        chAct = new FrameLayout(c);
        chAct.setClickable(true);
        chAct.setOnClickListener(v -> startStop());
        chActIv = Ui.icon(c, R.drawable.ic_play, WHITE, 38);
        chAct.addView(chActIv, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));
        chBtns.addView(chAct, Ui.margins(new LayoutParams(dp(78), dp(78)), dp(10), 0, 0, 0));
        ar.addView(chBtns, Ui.margins(new LayoutParams(-2, -2), dp(16), 0, 0, 0));
        acBox.addView(ar, new LayoutParams(-1, -2));
        st.addView(acBox, new LayoutParams(-1, -2));
        dcBox = Ui.row(c);
        dcBox.setGravity(Gravity.NO_GRAVITY);
        LinearLayout p1 = statBox(c, tr("POTENZA", "POWER"));
        dcKw = (TextView) p1.getChildAt(1);
        dcBox.addView(p1, Ui.lpWeight(0, -2, 1));
        LinearLayout p2 = statBox(c, tr("TEMPO RIMANENTE", "TIME LEFT"));
        dcTime = (TextView) p2.getChildAt(1);
        dcBox.addView(p2, Ui.margins(Ui.lpWeight(0, -2, 1), dp(12), 0, 0, 0));
        st.addView(dcBox, new LayoutParams(-1, -2));
        cb.addView(st, Ui.margins(new LayoutParams(dp(690), -1), dp(14), 0, 0, 0));
        chargeBody = cb;
        body.addView(cb, new FrameLayout.LayoutParams(-1, -1));

        // ---------------- Scarica (V2L)
        LinearLayout vb = Ui.column(c);
        vb.setBackground(NewHomeView.glass(c, 30));
        vb.setPadding(dp(28), dp(18), dp(28), dp(22));
        dbar = new DischargeBar(c);
        // 21/11/2026 (utente): il limite si trascina col dito sulla barra (niente popup), 10–80 % a scatti di 10
        dbar.listener = pct -> {
            VehicleClient.State vs0 = lastV;
            if (vs0 == null || !vs0.connected) return;
            com.mg4.launcher.svc.Diag.put("v2l.limite", "trascinato a " + pct + "%");
            vehicle.setDischargeLimit(pct);
        };
        vb.addView(dbar, new LayoutParams(-1, dp(232)));
        vb.addView(new View(c), Ui.lpWeight(-1, 0, 1));
        LinearLayout vs = Ui.row(c);
        vs.setGravity(Gravity.BOTTOM);
        LinearLayout s1 = statBox(c, tr("POTENZA EROGATA", "OUTPUT POWER"));
        v2lKw = (TextView) s1.getChildAt(1);
        vs.addView(s1, new LayoutParams(dp(220), -2));
        LinearLayout s2 = statBox(c, tr("TEMPO STIMATO", "ESTIMATED TIME"));
        v2lTime = (TextView) s2.getChildAt(1);
        vs.addView(s2, Ui.margins(new LayoutParams(dp(220), -2), dp(14), 0, 0, 0));
        // 21/11/2026: tolta la pillola «Limite di scarica…» (utente: doppione della barra sopra)
        // avvia/ferma il V2L: 21/11/2026 (utente) a sinistra accanto a potenza e tempo, grande e con la scritta
        v2lAct = new FrameLayout(c);
        v2lAct.setClickable(true);
        v2lAct.setOnClickListener(v -> startStop());
        LinearLayout actRow = Ui.row(c);
        actRow.setGravity(Gravity.CENTER);
        v2lActIv = Ui.icon(c, R.drawable.ic_play, WHITE, 30);
        actRow.addView(v2lActIv, new LayoutParams(dp(30), dp(30)));
        v2lActTv = Ui.oneLine(Ui.text(c, tr("Avvia scarica", "Start discharge"), 23, WHITE, Ui.MEDIUM));
        actRow.addView(v2lActTv, Ui.margins(new LayoutParams(-2, -2), dp(12), 0, 0, 0));
        v2lAct.addView(actRow, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        vs.addView(v2lAct, Ui.margins(new LayoutParams(dp(250), -1), dp(14), 0, 0, 0));
        // 03/12/2026 (l'utente): sblocco della presa anche nella scheda V2L (prima c'era solo in Ricarica)
        v2lLock = new FrameLayout(c);
        v2lLock.setBackground(NewHomeView.pressChip(c, 0x38FFFFFF, 22, t));
        v2lLock.setClickable(true);
        v2lLock.setOnClickListener(v -> unlockSocket());
        v2lLockIv = Ui.icon(c, R.drawable.ic_lock_closed, WHITE, 40);
        v2lLock.addView(v2lLockIv, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
        v2lLock.setContentDescription(tr("Sblocca la presa", "Unlock the socket"));
        vs.addView(v2lLock, Ui.margins(new LayoutParams(dp(100), -1), dp(14), 0, 0, 0));
        vs.addView(Ui.spacer(c));
        vb.addView(vs, new LayoutParams(-1, -2));
        v2lBody = vb;
        body.addView(vb, new FrameLayout.LayoutParams(-1, -1));

        // ---------------- Consumi: tensione × corrente del pacco, calcolati qui (EnergyMonitor)
        ConsumiView ub = new ConsumiView(c, t, host.overlay());
        usageBody = ub;
        body.addView(ub, new FrameLayout.LayoutParams(-1, -1));
        // 02/12/2026 (l'utente, «Riepilogo viaggi»): Storico viaggi, al posto dei riquadri di Consumi (tasto «Viaggi»)
        ub.setOnTrips(() -> showTrips(true));
        View tb = new TripsView(c, t, () -> showTrips(false));
        tripsBody = tb;
        body.addView(tb, new FrameLayout.LayoutParams(-1, -1));
        // 05/12/2026 (l'utente): tabella del clima da remoto, aperta dal tasto «Tabella» sulla riga del clima remoto
        ub.setOnClimate(() -> showClimate(true));
        View clb = new RemoteClimateView(c, t, () -> showClimate(false));
        climateBody = clb;
        body.addView(clb, new FrameLayout.LayoutParams(-1, -1));

        // ---------------- Storico ricariche: mese per mese, costi, wallbox V2C (24/11/2026, dentro la scheda Ricarica)
        View rb = new ConsumiView(c, t, host.overlay(), true, () -> showHistory(false));
        chargesBody = rb;
        body.addView(rb, new FrameLayout.LayoutParams(-1, -1));

        // ---------------- Curva DC: ricarica rapida in corso o ultima (FastCharge)
        View kb2 = new CurvaView(c, t);
        curveBody = kb2;
        body.addView(kb2, new FrameLayout.LayoutParams(-1, -1));

        // ---------------- Batteria: salute letta dal dongle OBD (1.0.1.120)
        View bb = new BatteriaView(c, t, host);
        batteryBody = bb;
        body.addView(bb, new FrameLayout.LayoutParams(-1, -1));

        applyCarLook();
        setTab(TAB_CHARGE);
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    /** pista delle barre di carica/scarica: viola scuro al tramonto, blu notte di notte */
    static int trackColor() {
        return NewHomeView.mixArgb(0x47140A28, 0x52050C24, NewHomeView.nightMix());
    }

    private static String tr(String it, String en) {
        return L.it() ? it : en;
    }

    private static TextView caption(Context c, String s) {
        TextView tv = Ui.oneLine(Ui.text(c, s, 15, SUB, Ui.REGULAR));
        tv.setLetterSpacing(0.08f);
        return tv;
    }

    /** riquadro con didascalia e valore (potenza, tempo) */
    private LinearLayout statBox(Context c, String label) {
        LinearLayout b = Ui.column(c);
        b.setBackground(NewHomeView.chipBg(0x24FFFFFF, dp(20)));
        b.setPadding(dp(20), dp(14), dp(16), dp(14));
        b.addView(caption(c, label));
        TextView v = Ui.oneLine(Ui.text(c, "—", 32, WHITE, Ui.MEDIUM));
        b.addView(v, Ui.margins(new LayoutParams(-2, -2), 0, dp(8), 0, 0));
        return b;
    }

    // =========================================================================================
    // API per NewHomeView
    // =========================================================================================

    /** storico delle ricariche al posto dei due riquadri della scheda Ricarica (aperto / chiuso) */
    private void showHistory(boolean on) {
        history = on;
        setTab(TAB_CHARGE);
    }

    /** Storico viaggi al posto dei due riquadri di Consumi (aperto / chiuso) */
    private void showTrips(boolean on) {
        trips = on;
        setTab(TAB_USAGE);
    }

    /** Tabella del clima da remoto al posto dei riquadri di Consumi (aperta / chiusa) */
    private void showClimate(boolean on) {
        climate = on;
        setTab(TAB_USAGE);
    }

    /** 0 Ricarica, 1 Scarica (V2L), 2 Consumi, 3 Curva DC, 4 Batteria. Toccare una scheda chiude lo storico. */
    public void setTab(int tab) {
        this.tab = Math.max(0, Math.min(4, tab));
        if (this.tab != TAB_USAGE) { trips = false; climate = false; }
        for (int i = 0; i < tabTv.length; i++) {
            boolean on = i == this.tab;
            tabTv[i].setBackground(on ? Ui.round(BLUE, dp(22)) : Ui.pressable(getContext(), 0, 22, t));
            tabTv[i].setTextColor(on ? WHITE : SUB);
        }
        chargeBody.setVisibility(this.tab == TAB_CHARGE && !history ? VISIBLE : GONE);
        v2lBody.setVisibility(this.tab == TAB_V2L ? VISIBLE : GONE);
        usageBody.setVisibility(this.tab == TAB_USAGE && !trips && !climate ? VISIBLE : GONE);
        tripsBody.setVisibility(this.tab == TAB_USAGE && trips && !climate ? VISIBLE : GONE);
        climateBody.setVisibility(this.tab == TAB_USAGE && climate ? VISIBLE : GONE);
        chargesBody.setVisibility(this.tab == TAB_CHARGE && history ? VISIBLE : GONE);
        curveBody.setVisibility(this.tab == TAB_CURVE ? VISIBLE : GONE);
        batteryBody.setVisibility(this.tab == TAB_BATTERY ? VISIBLE : GONE);
        if (this.tab == TAB_BATTERY) ((BatteriaView) batteryBody).update();
        updatePause();
        refresh();
    }

    /** Schermata nascosta (altra pagina, impostazioni sopra, app in secondo piano): 3D e animazione fermi. */
    public void setPaused(boolean p) {
        paused = p;
        updatePause();
    }

    /** colore dell'auto scelto nelle impostazioni */
    public void applyCarLook() {
        car.setLook(Prefs.CAR_COLOR_VALUES[prefs.carColorIndex()], prefs.blackRoof());
        if (charger != null) charger.setBodyColor(Prefs.CAR_COLOR_VALUES[prefs.carColorIndex()]);
    }

    public void onVehicle(VehicleClient.State s) {
        if (s != null && s.connected) lastV = s;
        else lastV = null;
        refresh();
    }

    private void updatePause() {
        boolean scene = tab == TAB_CHARGE && !history;   // storico aperto: auto e animazioni ferme
        car.setPaused(paused || !scene);
        charger.setRunning(!paused && scene && charger.plugged && !charger.done);   // luci che lampeggiano
    }

    // =========================================================================================
    // Stato
    // =========================================================================================

    /** carica rapida in corrente continua */
    private static boolean isDc(VehicleClient.State s) {
        Boolean dc = com.mg4.launcher.svc.FastCharge.plugDc();   // tipo di presa dell'auto
        return dc != null ? dc : s.chargingStatus == 10;
    }

    private static boolean v2lRunning(VehicleClient.State s) {
        return s.dischargeControl == VehicleClient.CTRL_START || VehicleClient.isDischarging(s.chargingStatus);
    }

    private static boolean chargeRunning(VehicleClient.State s) {
        return s.chargeControl == VehicleClient.CTRL_START || VehicleClient.isCharging(s);
    }

    /** «28 min», «4 h 10 min» */
    private static String duration(int min) {
        if (min < 60) return min + " min";
        return (min / 60) + " h " + (min % 60) + " min";
    }

    private String clockIn(int min) {
        boolean h24 = android.text.format.DateFormat.is24HourFormat(getContext());
        return new SimpleDateFormat(h24 ? "HH:mm" : "h:mm", L.locale()).format(new Date(System.currentTimeMillis() + min * 60000L));
    }

    private int shownLimit(VehicleClient.State s) {
        if (SystemClock.uptimeMillis() < localLimitUntil && localLimit > 0) return localLimit;
        if (s != null && s.chargeLimitCode >= 1 && s.chargeLimitCode <= 7) return 30 + s.chargeLimitCode * 10;
        if (s != null && s.chargeLimit >= 40 && s.chargeLimit <= 100) return s.chargeLimit;
        return -1;
    }

    private void refresh() {
        VehicleClient.State s = lastV;
        boolean on = s != null;
        int plug = on ? VehicleClient.plugMode(s) : 0;
        // in carica anche senza cavo (wireless, stato 16): niente cavo disegnato, ma titolo e dati sì
        boolean charging = on && plug != 2 && VehicleClient.isCharging(s);
        boolean dc = on && isDc(s);
        tagTv.setVisibility(GONE);
        titleIcon.setVisibility(GONE);
        lockBtn.setVisibility(GONE);
        actBtn.setVisibility(GONE);

        // ---- dati comuni alla scheda Ricarica
        boolean mi = on && Units.miles(prefs, s.distUnit);
        boolean socOk = on && s.soc >= 0 && s.soc <= 100;
        String socStr = socOk ? (prefs.socDecimals() ? String.format(L.locale(), "%.1f", s.soc) : String.valueOf(Math.round(s.soc))) : "—";
        String kmStr = on && s.rangeKm > 0 && s.rangeKm < 2000 ? String.valueOf(Units.range(s.rangeKm, mi)) : "—";
        String unit = mi ? "mi" : "km";
        int limit = shownLimit(s);

        if (tab == TAB_CHARGE && history) {
            // storico delle ricariche aperto (24/11/2026)
            titleIcon.setVisibility(VISIBLE);
            titleIcon.setImageResource(R.drawable.ic_history);
            titleTv.setText(tr("Storico ricariche", "Charge history"));
            subTv.setText(tr("Mese per mese, con i costi e la wallbox", "Month by month, with costs and the wallbox"));
        } else if (tab == TAB_CHARGE) {
            socTv.setText(socStr);
            kmTv.setText(kmStr);
            kmUnit.setText(unit);
            bar.set(socOk ? s.soc / 100f : -1f, limit, on, socStr, kmStr, unit);
            limitLbl.setText(limit > 0 ? tr("Limite ", "Limit ") + limit + "%" : "");
            // corrente AC (anche da fermo: vale per la prossima ricarica); in DC potenza e tempo
            boolean showDc = charging && dc;
            acBox.setVisibility(showDc ? GONE : VISIBLE);
            dcBox.setVisibility(showDc ? VISIBLE : GONE);
            LinearLayout home = showDc ? dcBox : acRow;
            if (chBtns.getParent() != home) {
                if (chBtns.getParent() != null) ((android.view.ViewGroup) chBtns.getParent()).removeView(chBtns);
                LayoutParams bl = Ui.margins(new LayoutParams(-2, -2), dp(12), 0, 0, 0);
                bl.gravity = showDc ? Gravity.CENTER_VERTICAL : Gravity.BOTTOM;
                home.addView(chBtns, bl);
            }
            int cur = SystemClock.uptimeMillis() < localCurUntil && localCur > 0 ? localCur : on ? s.currentLimit : -1;
            boolean curOk = on && s.currentLimit > 0;
            for (int i = 0; i < 4; i++) {
                boolean sel = cur == i + 1;
                curTv[i].setBackground(sel ? Ui.round(BLUE, dp(18)) : Ui.pressable(getContext(), 0, 18, t));
                curTv[i].setTextColor(sel ? WHITE : SUB);
                curTv[i].setEnabled(curOk);
            }
            acBox.setAlpha(curOk ? 1f : 0.5f);
            dcKw.setText(on && s.chargeKw > 0.05f ? String.format(L.locale(), "%.1f kW", s.chargeKw) : "—");
            dcTime.setText(on && s.predictMinutes > 0 ? duration(s.predictMinutes) : "—");
            float added = EnergyMonitor.addedKwh();
            // 19/11/2026: solo col cavo collegato e con la ricarica vista tutta ad auto accesa (altrimenti è un pezzo, fuorviante)
            boolean hasAdded = on && plug == 1 && EnergyMonitor.addedValid() && added >= 0.05f;
            vaTv.setText(hasAdded ? String.format(L.locale(), "%.1f kWh", added) : "");
            planRow.setVisibility(showDc ? GONE : VISIBLE);
            sessRow.setVisibility(showDc ? VISIBLE : GONE);
            sessKwh.setText(on && EnergyMonitor.addedValid() && added >= 0.05f ? String.format(L.locale(), "%.1f kWh", added) : "—");
            addedCap.setVisibility(hasAdded ? VISIBLE : INVISIBLE);
            planChip.setText(planSummary());
            planChip.setAlpha(on ? 1f : 0.5f);
            // 21/11/2026 (utente): con la colonnina la potenza è sul suo display; 24/11: niente riquadro nemmeno con la batteria nell'auto
            // scena: colonnina DC o AC, cavo collegato, energia che scorre
            charger.setPower(charging && s.chargeKw > 0.05f ? s.chargeKw : -1f);
            charger.set(dc, plug == 1, charging && plug == 1, socOk ? s.soc / 100f : 0.6f);
            charger.setDone(on && s.chargingStatus == 2 && !charging);
            charger.nightCheck();
            // 26/11/2026 (utente): tolta la grafica «batteria nell'auto», resta sempre auto 3D + colonnina
            updatePause();

            if (!on) {
                titleTv.setText(L.s(R.string.connecting_vehicle));
                subTv.setText("");
            } else if (charging) {
                titleIcon.setVisibility(VISIBLE);
                titleIcon.setImageResource(R.drawable.ic_bolt);
                titleTv.setText(dc ? tr("Ricarica rapida", "Fast charging") : tr("Ricarica lenta", "AC charging"));
                tagTv.setText(dc ? "DC" : "AC");
                tagTv.setVisibility(VISIBLE);
                String sub = "";
                if (s.predictMinutes > 0) {
                    sub = tr("Tempo rimanente ", "Time left ") + duration(s.predictMinutes);
                    sub += limit > 0 ? tr(" · al ", " · ") + limit + tr("% alle ", "% at ") + clockIn(s.predictMinutes)
                            : tr(" · fine alle ", " · done at ") + clockIn(s.predictMinutes);
                } else if (limit > 0) sub = tr("Si ferma al ", "Stops at ") + limit + "%";
                subTv.setText(sub);
            } else if (plug == 1) {
                boolean prep = s.chargeControl == VehicleClient.CTRL_PREPARING;
                titleTv.setText(prep ? L.s(R.string.cb_preparing) : tr("Pronta a ricaricare", "Ready to charge"));
                subTv.setText(tr("Cavo collegato · la ricarica non è in corso", "Cable plugged in · not charging"));
            } else if (plug == 2) {
                titleTv.setText(tr("Adattatore V2L collegato", "V2L adapter plugged in"));
                subTv.setText(tr("Per alimentare un dispositivo vai su Scarica (V2L)", "To power a device go to Discharge (V2L)"));
            } else {
                titleTv.setText(tr("Cavo non collegato", "Not plugged in"));
                subTv.setText(tr("Collega il cavo per ricaricare", "Plug in the cable to charge"));
            }
            // pulsanti: sblocco presa e avvia/ferma
            chLockIv.setImageResource(on && s.chargeLock == 2 ? R.drawable.ic_lock_open : R.drawable.ic_lock_closed);
            chLock.setAlpha(on && s.chargeLock > 0 ? 1f : 0.5f);
            boolean running = on && plug == 1 && chargeRunning(s);
            styleAct(chAct, chActIv, running, on && plug == 1, 22);
        } else if (tab == TAB_V2L) {
            boolean plugged = on && plug == 2;
            boolean running = plugged && v2lRunning(s);
            int dl = on ? s.dischargeLimit : -1;
            dbar.set(socOk ? s.soc / 100f : -1f, dl, socStr, kmStr, unit);
            v2lKw.setText(running && s.chargeKw > 0.05f ? String.format(L.locale(), "%.1f kW", s.chargeKw) : "—");
            v2lTime.setText(running && s.dischargeMinutes > 0 ? duration(s.dischargeMinutes) : "—");
            String stop = dl > 0 ? tr(" · si ferma al ", " · stops at ") + dl + "%" : "";
            titleIcon.setVisibility(VISIBLE);
            titleIcon.setImageResource(R.drawable.ic_plug);
            if (!on) {
                titleIcon.setVisibility(GONE);
                titleTv.setText(L.s(R.string.connecting_vehicle));
                subTv.setText("");
            } else if (running) {
                titleTv.setText(tr("Scarica attiva", "Discharging"));
                subTv.setText(tr("Alimenta un dispositivo dalla presa", "Powering a device from the socket") + stop);
            } else if (plugged) {
                titleTv.setText(tr("Pronta a scaricare", "Ready to discharge"));
                subTv.setText(tr("Adattatore V2L collegato", "V2L adapter plugged in") + stop);
            } else {
                titleTv.setText(tr("Adattatore V2L non collegato", "V2L adapter not plugged in"));
                subTv.setText(tr("Collega l'adattatore alla presa di ricarica", "Plug the adapter into the charging socket"));
            }
            styleAct(v2lAct, v2lActIv, running, plugged, 22);
            v2lLockIv.setImageResource(on && s.chargeLock == 2 ? R.drawable.ic_lock_open : R.drawable.ic_lock_closed);
            v2lLock.setAlpha(on && s.chargeLock > 0 ? 1f : 0.5f);
            v2lActTv.setText(running ? tr("Ferma scarica", "Stop discharge") : tr("Avvia scarica", "Start discharge"));
            // 21/11/2026: potenza e tempo non sono mai stati visti con una scarica vera: riga di log ogni 30 s
            if (running && SystemClock.uptimeMillis() - v2lLogAt > 30_000) {
                v2lLogAt = SystemClock.uptimeMillis();
                com.mg4.launcher.svc.Diag.put("v2l.attiva", String.format(java.util.Locale.ROOT,
                        "stato %d · %.2f kW (%.1f V × %.1f A) · minuti auto %d · batteria %.1f%% · limite %d%%",
                        s.chargingStatus, s.chargeKw, s.batteryV, s.batteryA, s.dischargeMinutes, s.soc, dl));
            }
        } else if (tab == TAB_CURVE) {
            titleIcon.setVisibility(VISIBLE);
            titleIcon.setImageResource(R.drawable.ic_bolt);
            titleTv.setText(tr("Ricarica rapida", "Fast charging"));
            tagTv.setText("DC");
            tagTv.setVisibility(VISIBLE);
            subTv.setText(CurvaView.subtitle());
        } else if (tab == TAB_BATTERY) {
            titleIcon.setVisibility(VISIBLE);
            titleIcon.setImageResource(R.drawable.ic_battery_health);
            titleTv.setText(tr("Batteria", "Battery"));
            subTv.setText(BatteriaView.subtitle(getContext()));
            ((BatteriaView) batteryBody).showHeat(com.mg4.launcher.svc.EnergyMonitor.batteryHeatingCached());
        } else if (climate) {
            // Tabella del clima da remoto aperta (05/12/2026)
            titleIcon.setVisibility(VISIBLE);
            titleIcon.setImageResource(R.drawable.ic_fan);
            titleTv.setText(tr("Clima da remoto", "Remote climate"));
            subTv.setText(tr("Ogni accensione con l'auto spenta, solo kWh misurati", "Every session with the car off, measured kWh only"));
        } else if (trips) {
            // Storico viaggi aperto (02/12/2026)
            titleIcon.setVisibility(VISIBLE);
            titleIcon.setImageResource(R.drawable.ic_history);
            titleTv.setText(tr("Storico viaggi", "Trip history"));
            subTv.setText(tr("Viaggio per viaggio, con consumo e costo", "Trip by trip, with consumption and cost"));
        } else {
            titleTv.setText(tr("Consumi", "Consumption"));
            subTv.setText(tr("Come viene usata l'energia della batteria", "How the battery energy is used"));
        }
    }

    private void styleAct(FrameLayout b, ImageView iv, boolean running, boolean enabled, int radius) {
        b.setBackground(NewHomeView.pressChip(getContext(), running ? RED : enabled ? BLUE : 0x38FFFFFF, radius, t));
        iv.setImageResource(running ? R.drawable.ic_charge_stop : R.drawable.ic_play);
        iv.setColorFilter(WHITE);
        b.setAlpha(enabled || running ? 1f : 0.45f);
        b.setEnabled(enabled || running);
        b.setContentDescription(running ? L.s(R.string.cb_stop) : L.s(R.string.cb_start));
    }

    // =========================================================================================
    // Comandi (stesse conferme della home)
    // =========================================================================================

    /** Avvia/ferma la ricarica (scheda Ricarica) o il V2L (scheda Scarica), con conferma come NewHomeView. */
    private void startStop() {
        VehicleClient.State s = lastV;
        if (s == null || !s.connected) return;
        int mode = VehicleClient.plugMode(s);
        boolean v2l = tab == TAB_V2L;
        if (mode != (v2l ? 2 : 1)) return;
        boolean running = v2l ? v2lRunning(s) : s.chargeControl == VehicleClient.CTRL_START || VehicleClient.isCharging(s);
        boolean belowLimit = s.dischargeLimit > 0 && s.soc >= 0 && s.soc < s.dischargeLimit;
        if (v2l && !running && belowLimit) {
            // batteria già sotto il limite di scarica: si propone di cambiarlo nell'app Energia dell'auto
            String why = L.f(R.string.cb_v2l_low, s.dischargeLimit + "%");
            Runnable openLimit = () -> host.openEnergy("DischargeManagementFragment");
            Confirm.show(host.overlay(), t, L.s(R.string.cb_v2l_title), why,
                    L.s(R.string.btn_cancel), L.s(R.string.cb_open_energy), openLimit);
            return;
        }
        // testi della conferma: [scheda][avvia o ferma] = {titolo, messaggio}
        int[][][] texts = {
                {{R.string.cb_charge_start_title, R.string.cb_charge_start_msg},
                        {R.string.cb_charge_stop_title, R.string.cb_charge_stop_msg}},
                {{R.string.cb_v2l_start_title, R.string.cb_v2l_start_msg},
                        {R.string.cb_v2l_stop_title, R.string.cb_v2l_stop_msg}}};
        int[] chosen = texts[v2l ? 1 : 0][running ? 1 : 0];
        boolean turnOn = !running;
        Runnable command = v2l ? () -> vehicle.setDischarging(turnOn) : () -> vehicle.setCharging(turnOn);
        String button = L.s(running ? R.string.cb_stop : R.string.cb_start);
        Confirm.show(host.overlay(), t, L.s(chosen[0]), L.s(chosen[1]), L.s(R.string.btn_cancel), button, command);
    }

    private void unlockSocket() {
        VehicleClient.State s = lastV;
        String title = L.s(R.string.cb_unlock_title);
        boolean locked = s != null && s.connected && s.chargeLock > 0;
        if (locked) {
            Confirm.show(host.overlay(), t, title, L.s(R.string.cb_unlock_msg),
                    L.s(R.string.btn_cancel), L.s(R.string.cb_unlock), vehicle::unlockChargingSocket);
        } else {
            // spina non collegata o non bloccata: solo un avviso
            String[] lines = {L.s(R.string.cb_unlock_wait)};
            Confirm.notice(host.overlay(), t, title, "", lines, L.s(R.string.btn_ok), null);
        }
    }

    /** mentre si trascina la maniglia del limite */
    private void showLimit(int pct) {
        limitLbl.setText(tr("Limite ", "Limit ") + pct + "%");
    }

    /** maniglia rilasciata: limite 40..100 % = codici 1..7 */
    private void pickLimit(int pct) {
        if (pct < 40 || pct > 100) { refresh(); return; }
        VehicleClient.State s = lastV;
        if (s == null || !s.connected) { refresh(); return; }
        int code = Math.max(1, Math.min(7, (pct - 30) / 10));
        localLimit = 30 + code * 10;
        localLimitUntil = SystemClock.uptimeMillis() + 5000;
        if (code != s.chargeLimitCode) vehicle.setChargeLimitCode(code);
        refresh();
    }

    private void pickCurrent(int code) {
        VehicleClient.State s = lastV;
        if (s == null || !s.connected || s.currentLimit <= 0) return;
        localCur = code;
        localCurUntil = SystemClock.uptimeMillis() + 5000;
        if (code != s.currentLimit) vehicle.setCurrentLimit(code);
        refresh();
    }

    /** limite di scarica V2L: 10..80 % a passi del 10 %, lo stesso comando della Gestione energia dell'MG */
    private static String hhmm(int min) {
        return String.format(L.locale(), "%02d:%02d", min / 60 % 24, min % 60);
    }

    private String planSummary() {
        int ctrl = vehicle.planCtrl, st = vehicle.planStart, sp = vehicle.planStop;
        boolean on = ctrl == 1 || ctrl == 3;
        if (ctrl < 0) return tr("Ricarica programmata", "Scheduled charging");
        if (!on) return tr("Programmazione · spenta", "Schedule · off");
        String end = ctrl == 3 ? tr("fino al limite", "to the limit") : sp >= 0 ? hhmm(sp) : "--:--";
        return tr("Programmata · ", "Scheduled · ") + (st >= 0 ? hhmm(st) : "--:--") + " → " + end;
    }

    /**
     * Demo dell'emulatore (24/11/2026): scelta dello scenario (in guida, in carica a casa, colonnina rapida,
     * parcheggiata) e «Riempi lo storico». Solo con la demo: sull'auto vera la pressione lunga non c'è.
     */
    private void askDemo() {
        final com.mg4.launcher.svc.Demo demo = vehicle == null ? null : vehicle.demo();
        if (demo == null) return;
        final Context c = getContext();
        final LinearLayout box = Ui.column(c);
        final Runnable[] build = new Runnable[1];
        build[0] = () -> {
            box.removeAllViews();
            box.addView(Ui.text(c, tr("Dati finti, solo sull'emulatore: consumi e ricariche della demo stanno in file a parte.",
                    "Fake data, emulator only: demo consumption and charges are kept in separate files."), 20, t.sub, Ui.REGULAR));
            // due righe da due: con la grandezza dei comandi al massimo (×1,3) quattro in fila restavano a 8 px dal bordo
            LinearLayout r = null;
            String[] names = {tr("In guida", "Driving"), tr("Carica a casa", "Home charge"), tr("Colonnina DC", "DC charger"),
                    tr("Parcheggiata", "Parked")};
            int[] sc = {com.mg4.launcher.svc.Demo.SC_DRIVE, com.mg4.launcher.svc.Demo.SC_HOME_AC, com.mg4.launcher.svc.Demo.SC_DC,
                    com.mg4.launcher.svc.Demo.SC_PARKED};
            for (int i = 0; i < sc.length; i++) {
                if (i % 2 == 0) {
                    r = Ui.row(c);
                    box.addView(r, Ui.margins(new LayoutParams(-1, -2), 0, dp(i == 0 ? 20 : 10), 0, 0));
                }
                final int k = sc[i];
                TextView b = Confirm.chip(c, t, (i + 1) + " · " + names[i], demo.scenario() == k, v -> { demo.setScenario(k); build[0].run(); });
                b.setSingleLine(true);
                r.addView(b, Ui.margins(Ui.lpWeight(0, dp(56), 1), dp(i % 2 == 0 ? 0 : 10), 0, 0, 0));
            }
            TextView fill = Confirm.chip(c, t, tr("Riempi lo storico (un mese di ricariche finte)", "Fill the history (a month of fake charges)"),
                    false, v -> {
                        demo.fillHistory();
                        Confirm.toast(host.overlay(), t, tr("Storico della demo riempito", "Demo history filled"));
                    });
            fill.setSingleLine(true);
            box.addView(fill, Ui.margins(new LayoutParams(-2, dp(56)), 0, dp(18), 0, 0));
        };
        build[0].run();
        Confirm.panel(host.overlay(), t, tr("Demo · scenari", "Demo · scenarios"), box, tr("Chiudi", "Close"));
    }

    /** Ricarica programmata: attiva/spenta, ora di inizio e di fine, «prosegui fino al limite». */
    private void askPlan() {
        if (lastV == null || !lastV.connected) return;
        final Context c = getContext();
        final LinearLayout box = Ui.column(c);
        final Runnable[] build = new Runnable[1];
        final View[] planVeil = new View[1];
        build[0] = () -> {
            box.removeAllViews();
            final int ctrl = vehicle.planCtrl;
            final boolean on = ctrl == 1 || ctrl == 3;
            LinearLayout r1 = Ui.row(c);
            r1.addView(Ui.text(c, tr("Ricarica programmata", "Scheduled charging"), 22, t.text, Ui.MEDIUM), Ui.lpWeight(0, -2, 1));
            r1.addView(Confirm.chip(c, t, tr("Spenta", "Off"), !on, v -> { vehicle.setPlanCtrl(2); build[0].run(); }),
                    Ui.margins(Ui.lp(-2, dp(56)), 0, 0, dp(10), 0));
            r1.addView(Confirm.chip(c, t, tr("Attiva", "On"), on, v -> { vehicle.setPlanCtrl(ctrl == 3 ? 3 : 1); build[0].run(); }),
                    Ui.lp(-2, dp(56)));
            box.addView(r1);
            for (int k = 0; k < 2; k++) {
                final boolean start = k == 0;
                final int cur = start ? vehicle.planStart : vehicle.planStop;
                LinearLayout row = Ui.row(c);
                row.setAlpha(on ? 1f : 0.45f);
                row.addView(Ui.text(c, start ? tr("Inizio", "Start") : tr("Fine", "End"), 22, t.text, Ui.REGULAR), Ui.lpWeight(0, -2, 1));
                int[] steps = {-60, -15, 15, 60};
                String[] names = {"−1 h", "−15", "+15", "+1 h"};
                for (int i = 0; i < 4; i++) {
                    if (i == 2) {
                        TextView tm = Ui.text(c, cur >= 0 ? hhmm(cur) : "--:--", 34, t.text, Ui.MEDIUM);
                        tm.setGravity(Gravity.CENTER);
                        row.addView(tm, Ui.margins(Ui.lp(dp(150), -2), dp(8), 0, dp(8), 0));
                    }
                    final int d = steps[i];
                    TextView b = Confirm.chip(c, t, names[i], false, on && cur >= 0 ? v -> {
                        int other = start ? vehicle.planStop : vehicle.planStart;
                        int next = Math.floorMod(cur + d, 1440);
                        if (next == other) return;   // l'app originale rifiuta inizio = fine
                        vehicle.setPlanTime(start, next);
                        build[0].run();
                    } : null);
                    row.addView(b, Ui.margins(Ui.lp(dp(96), dp(56)), dp(i == 0 ? 0 : 8), 0, 0, 0));
                }
                box.addView(row, Ui.margins(new LayoutParams(-1, -2), 0, dp(18), 0, 0));
            }
            TextView fin = Confirm.chip(c, t, tr("Dopo l'ora di fine prosegui fino al limite di carica", "After the end time keep charging to the limit"),
                    ctrl == 3, on ? v -> { vehicle.setPlanCtrl(ctrl == 3 ? 1 : 3); build[0].run(); } : null);
            fin.setAlpha(on ? 1f : 0.45f);
            fin.setSingleLine(true);
            box.addView(fin, Ui.margins(new LayoutParams(-2, dp(56)), 0, dp(22), 0, 0));
            // 04/12/2026 (l'utente «va bene così»): le opzioni della wallbox stanno in una schermata a parte
            // il pannello della programmazione si nasconde mentre c'è quello della wallbox (prima restavano sovrapposti)
            TextView wb = Confirm.chip(c, t, tr("Wallbox e clima ›", "Wallbox and climate ›"), false, v -> {
                View veil = planVeil[0];
                if (veil != null) veil.setVisibility(View.GONE);
                askWallbox(() -> { if (veil != null) veil.setVisibility(View.VISIBLE); });
            });
            wb.setSingleLine(true);
            box.addView(wb, Ui.margins(new LayoutParams(-2, dp(56)), 0, dp(14), 0, 0));
            planChip.setText(planSummary());
        };
        build[0].run();
        planVeil[0] = Confirm.panel(host.overlay(), t, tr("Programmazione della ricarica", "Charging schedule"), box, tr("Chiudi", "Close"), null);
    }

    /**
     * Wallbox e clima: tre interruttori con una riga di spiegazione ciascuno. 03/12/2026 clima remoto a carica finita
     * (svc/GridClimate, il limite sale di un passo), 04/12/2026 col cavo in attesa (GridClimate) e cavo inserito senza
     * ricarica (svc/PlugHold). Tutti spenti all'inizio: l'utente li accende sapendo cosa fanno.
     */
    private void askWallbox(Runnable onClose) {
        final Context c = getContext();
        final LinearLayout box = Ui.column(c);
        final Runnable[] build = new Runnable[1];
        build[0] = () -> {
            box.removeAllViews();
            wallboxRow(c, box, build, tr("Cavo inserito: ricarica ferma", "Plugged in: charging paused"),
                    tr("Il cavo non avvia la ricarica: la avvii tu quando vuoi.", "Plugging in does not start charging: you start it."),
                    com.mg4.launcher.svc.PlugHold.enabled(), com.mg4.launcher.svc.PlugHold::setEnabled, 0);
            wallboxRow(c, box, build, tr("Clima remoto a carica finita", "Remote climate when charged"),
                    tr("Il limite sale del 10 % solo mentre va il clima.", "The limit goes up 10% only while the climate runs."),
                    com.mg4.launcher.svc.GridClimate.enabled(), com.mg4.launcher.svc.GridClimate::setEnabled, 26);
            wallboxRow(c, box, build, tr("Clima remoto col cavo in attesa", "Remote climate, plugged in and waiting"),
                    tr("La ricarica parte solo mentre va il clima, poi si ferma.", "Charging starts only while the climate runs, then stops."),
                    com.mg4.launcher.svc.GridClimate.waitEnabled(), com.mg4.launcher.svc.GridClimate::setWaitEnabled, 26);
        };
        build[0].run();
        Confirm.panel(host.overlay(), t, tr("Wallbox e clima", "Wallbox and climate"), box, tr("Chiudi", "Close"), onClose);
    }

    private void wallboxRow(Context c, LinearLayout box, Runnable[] build, String title, String sub, boolean on,
                            java.util.function.Consumer<Boolean> set, int gapDp) {
        LinearLayout row = Ui.row(c);
        LinearLayout txt = Ui.column(c);
        txt.addView(Ui.oneLine(Ui.text(c, title, 22, t.text, Ui.MEDIUM)));
        txt.addView(Ui.oneLine(Ui.text(c, sub, 18, t.sub, Ui.REGULAR)), Ui.margins(new LayoutParams(-1, -2), 0, dp(4), 0, 0));
        row.addView(txt, Ui.lpWeight(0, -2, 1));
        row.addView(Confirm.switchChip(c, t, tr("Spento", "Off"), !on, v -> { set.accept(false); build[0].run(); }),
                Ui.margins(Ui.lp(-2, dp(56)), dp(12), 0, dp(10), 0));
        row.addView(Confirm.switchChip(c, t, tr("Acceso", "On"), on, v -> { set.accept(true); build[0].run(); }), Ui.lp(-2, dp(56)));
        box.addView(row, Ui.margins(new LayoutParams(-1, -2), 0, dp(gapDp), 0, 0));
    }

    // =========================================================================================
    // Barra di carica con limite trascinabile (pannello a destra)
    // =========================================================================================

    static final class ChargeBar extends View {
        interface Listener {
            void moving(int pct);

            void picked(int pct);
        }

        Listener listener;
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
                stripe = new Paint(Paint.ANTI_ALIAS_FLAG), big = new Paint(Paint.ANTI_ALIAS_FLAG),
                small = new Paint(Paint.ANTI_ALIAS_FLAG), tick = new Paint(Paint.ANTI_ALIAS_FLAG),
                knob = new Paint(Paint.ANTI_ALIAS_FLAG), pill = new Paint(Paint.ANTI_ALIAS_FLAG), pillTx = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path clip = new Path();
        private float soc = -1;
        private int limit = -1, drag = -1;
        private boolean grab;
        private boolean enabled;
        private String socStr = "—", kmStr = "—", unit = "km";
        private int shaderW;

        ChargeBar(Context c) {
            super(c);
            float d = Ui.dp(c, 1);
            stripe.setStrokeWidth(18 * d);
            big.setColor(WHITE);
            big.setTypeface(Ui.MEDIUM);
            big.setTextSize(60 * d);
            small.setColor(WHITE);
            small.setTypeface(Ui.MEDIUM);
            small.setTextSize(24 * d);
            tick.setColor(SUB);
            tick.setTypeface(Ui.REGULAR);
            tick.setTextSize(16 * d);
            pillTx.setTypeface(Ui.MEDIUM);
            pillTx.setTextSize(20 * d);
            NewHomeView.trackView(this);
        }

        void set(float soc, int limit, boolean enabled, String socStr, String kmStr, String unit) {
            this.soc = soc;
            this.limit = limit;
            this.enabled = enabled;
            this.socStr = socStr;
            this.kmStr = kmStr;
            this.unit = unit;
            invalidate();
        }

        private float barLeft() { return 0; }

        private float barRight() { return getWidth(); }

        @Override
        protected void onDraw(Canvas c) {
            float d = Ui.dp(getContext(), 1), top = 54 * d, h = 92 * d, l = barLeft(), rr = barRight(), rad = 28 * d;
            track.setColor(trackColor());
            stripe.setColor(NewHomeView.tint(0x14FFFFFF));
            r.set(l, top, rr, top + h);
            c.drawRoundRect(r, rad, rad, track);
            if (soc > 0) {
                if (shaderW != getWidth()) {
                    shaderW = getWidth();
                    fill.setShader(new LinearGradient(l, 0, rr, 0, 0xFF0E8F57, GREEN, Shader.TileMode.CLAMP));
                }
                float x1 = l + (rr - l) * Math.min(1f, soc);
                c.save();
                clip.reset();
                clip.addRoundRect(r, rad, rad, Path.Direction.CW);
                c.clipPath(clip);
                c.clipRect(l, top, x1, top + h);
                c.drawRect(l, top, x1, top + h, fill);
                for (float x = l - h; x < x1 + h; x += 44 * d) c.drawLine(x, top + h, x + h * 0.55f, top, stripe);   // righe diagonali
                c.restore();
            }
            // autonomia e percentuale dentro la barra (come nella scheda V2L)
            float base = top + h / 2 + 20 * d, x = 30 * d;
            c.drawText(kmStr, x, base, big);
            x += big.measureText(kmStr) + 6 * d;
            c.drawText(unit, x, base, small);
            x += small.measureText(unit) + 36 * d;
            c.drawText(socStr, x, base, big);
            x += big.measureText(socStr) + 6 * d;
            c.drawText("%", x, base, small);
            for (int i = 0; i <= 5; i++) {
                String t = i == 5 ? "100 %" : String.valueOf(i * 20);
                float tx = l + (rr - l) * i / 5f, w = tick.measureText(t);
                c.drawText(t, i == 0 ? tx : i == 5 ? tx - w : tx - w / 2, top + h + 26 * d, tick);
            }
            int lim = drag > 0 ? drag : limit;
            if (lim > 0) {
                // limite: filo bianco sottile attraverso la barra e etichetta con le frecce sopra (si trascina da lì)
                float lx = l + (rr - l) * lim / 100f;
                boolean on = drag > 0;
                knob.setColor(on ? 0xB31F6BFF : 0x661F6BFF);
                r.set(lx - 6 * d, top - 8 * d, lx + 6 * d, top + h + 8 * d);
                c.drawRoundRect(r, 6 * d, 6 * d, knob);
                knob.setColor(WHITE);
                r.set(lx - 2.5f * d, top - 6 * d, lx + 2.5f * d, top + h + 6 * d);
                c.drawRoundRect(r, 2.5f * d, 2.5f * d, knob);
                String t = "‹  " + (L.it() ? "Limite " : "Limit ") + lim + "%  ›";
                float w = pillTx.measureText(t) + 34 * d, px = Math.max(0, Math.min(rr - w, lx - w / 2));
                pill.setColor(on ? BLUE : NewHomeView.tint(CHIP_ON));
                pillTx.setColor(on ? WHITE : 0xFF2A1F45);
                r.set(px, 2 * d, px + w, 40 * d);
                c.drawRoundRect(r, 19 * d, 19 * d, pill);
                c.drawText(t, px + 17 * d, 28 * d, pillTx);
            }
        }

        private int pctAt(float x) {
            float f = (x - barLeft()) / Math.max(1f, barRight() - barLeft());
            int p = Math.round(f * 10f) * 10;
            return Math.max(40, Math.min(100, p));
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!enabled) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    // si prende solo la maniglia: un tocco sulla barra non cambia il limite dell'auto
                    float kx = barLeft() + (barRight() - barLeft()) * limit / 100f;
                    grab = limit >= 40 && Math.abs(e.getX() - kx) < 70 * getResources().getDisplayMetrics().density;
                    if (grab) getParent().requestDisallowInterceptTouchEvent(true);
                    return grab;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (!grab) return false;
                    int p = pctAt(e.getX());
                    if (p != drag) {
                        drag = p;
                        invalidate();
                        if (listener != null) listener.moving(p);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (!grab) return false;
                    grab = false;
                    int p = drag >= 40 ? drag : limit;
                    drag = -1;
                    invalidate();
                    if (p != limit && p >= 40) {
                        limit = p;
                        if (listener != null) listener.picked(p);
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    grab = false;
                    drag = -1;
                    invalidate();
                    if (listener != null && limit >= 40) listener.moving(limit);   // annullato: nessun comando
                    return true;
                default:
                    return true;
            }
        }
    }

    // =========================================================================================
    // Barra della scarica V2L (arancione a righe, limite di scarica da impostare toccando)
    // =========================================================================================

    static final class DischargeBar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
                stripe = new Paint(Paint.ANTI_ALIAS_FLAG), big = new Paint(Paint.ANTI_ALIAS_FLAG),
                small = new Paint(Paint.ANTI_ALIAS_FLAG), tick = new Paint(Paint.ANTI_ALIAS_FLAG),
                knob = new Paint(Paint.ANTI_ALIAS_FLAG), pill = new Paint(Paint.ANTI_ALIAS_FLAG), pillTx = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path clip = new Path();
        private float soc = -1;
        private int limit = -1;
        private String socStr = "—", kmStr = "—", unit = "km";
        private int shaderW;
        // 21/11/2026: limite trascinato col dito (10–80 % a scatti di 10); il valore scelto resta finché l'auto lo conferma
        static final int MIN = 10, MAX = 80;
        interface Listener { void picked(int pct); }
        Listener listener;
        private boolean dragging;
        private int drag = -1, pending = -1;
        private long pendingUntil;
        private final Paint hatch = new Paint(Paint.ANTI_ALIAS_FLAG), hint = new Paint(Paint.ANTI_ALIAS_FLAG);

        DischargeBar(Context c) {
            super(c);
            float d = Ui.dp(c, 1);
            track.setColor(0x47140A28);
            stripe.setColor(0x14FFFFFF);
            stripe.setStrokeWidth(18 * d);
            big.setColor(WHITE);
            big.setTypeface(Ui.MEDIUM);
            big.setTextSize(64 * d);
            small.setColor(WHITE);
            small.setTypeface(Ui.MEDIUM);
            small.setTextSize(24 * d);
            tick.setColor(SUB);
            tick.setTypeface(Ui.REGULAR);
            tick.setTextSize(16 * d);
            pill.setColor(CHIP_ON);
            pillTx.setColor(0xFF2A1F45);
            pillTx.setTypeface(Ui.MEDIUM);
            pillTx.setTextSize(20 * d);
            hatch.setColor(0x17FFFFFF);
            hatch.setStrokeWidth(5 * d);
            hint.setColor(SUB);
            hint.setTypeface(Ui.REGULAR);
            hint.setTextSize(16 * d);
            hint.setTextAlign(Paint.Align.CENTER);
            setClickable(true);
            NewHomeView.trackView(this);
        }

        void set(float soc, int limit, String socStr, String kmStr, String unit) {
            this.soc = soc;
            if (pending > 0 && SystemClock.uptimeMillis() < pendingUntil && limit != pending) limit = pending;
            else pending = -1;
            this.limit = limit;
            this.socStr = socStr;
            this.kmStr = kmStr;
            this.unit = unit;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = Ui.dp(getContext(), 1), top = 56 * d, h = 110 * d, l = 0, rr = getWidth(), rad = 30 * d;
            track.setColor(trackColor());
            stripe.setColor(NewHomeView.tint(0x14FFFFFF));
            pill.setColor(NewHomeView.tint(CHIP_ON));
            r.set(l, top, rr, top + h);
            c.drawRoundRect(r, rad, rad, track);
            if (soc > 0) {
                if (shaderW != getWidth()) {
                    shaderW = getWidth();
                    fill.setShader(new LinearGradient(l, 0, rr * 0.62f, 0, 0xFFC8700F, 0xFFFCC85A, Shader.TileMode.CLAMP));
                }
                float x1 = l + (rr - l) * Math.min(1f, soc);
                c.save();
                clip.reset();
                clip.addRoundRect(r, rad, rad, Path.Direction.CW);
                c.clipPath(clip);
                c.clipRect(l, top, x1, top + h);
                c.drawRect(l, top, x1, top + h, fill);
                for (float x = l - h; x < x1 + h; x += 44 * d) c.drawLine(x, top + h, x + h * 0.55f, top, stripe);   // righe diagonali
                c.restore();
            }
            // autonomia e percentuale dentro la barra
            float base = top + h / 2 + 22 * d, x = 36 * d;
            c.drawText(kmStr, x, base, big);
            x += big.measureText(kmStr) + 6 * d;
            c.drawText(unit, x, base, small);
            x += small.measureText(unit) + 44 * d;
            c.drawText(socStr, x, base, big);
            x += big.measureText(socStr) + 6 * d;
            c.drawText("%", x, base, small);
            // tacche
            for (int i = 0; i <= 5; i++) {
                String s = i == 5 ? "100 %" : String.valueOf(i * 20);
                float tx = l + (rr - l) * i / 5f, w = tick.measureText(s);
                c.drawText(s, i == 0 ? tx : i == 5 ? tx - w : tx - w / 2, top + h + 26 * d, tick);
            }
            // zona oltre l'80 %: il limite non ci arriva (righe)
            float zx = l + (rr - l) * MAX / 100f;
            c.save();
            clip.reset();
            clip.addRoundRect(new RectF(l, top, rr, top + h), rad, rad, Path.Direction.CW);
            c.clipPath(clip);
            c.clipRect(zx, top, rr, top + h);
            for (float hx = zx - h; hx < rr + h; hx += 20 * d) c.drawLine(hx, top + h, hx + h, top, hatch);
            c.restore();
            // limite di scarica: asticella con pallino e etichetta sopra; si trascina col dito
            int lim = dragging ? drag : limit;
            if (lim > 0 && lim < 100) {
                float lx = l + (rr - l) * lim / 100f;
                knob.setColor(0xB31F6BFF);
                r.set(lx - 9 * d, top - 13 * d, lx + 9 * d, top + h + 13 * d);
                c.drawRoundRect(r, 9 * d, 9 * d, knob);
                knob.setColor(WHITE);
                r.set(lx - 6 * d, top - 10 * d, lx + 6 * d, top + h + 10 * d);
                c.drawRoundRect(r, 6 * d, 6 * d, knob);
                float kr = dragging ? 27 * d : 23 * d;
                if (dragging) knob.setShadowLayer(14 * d, 0, 0, 0xCCFFFFFF);
                c.drawCircle(lx, top + h / 2, kr, knob);
                knob.clearShadowLayer();
                knob.setColor(BLUE);
                c.drawCircle(lx, top + h / 2, kr - 3 * d, knob);
                String s = "‹  " + (L.it() ? "Si ferma al " : "Stops at ") + lim + "%  ›";
                float w = pillTx.measureText(s) + 30 * d, px = Math.max(0, Math.min(rr - w, lx - w / 2));
                r.set(px, 4 * d, px + w, 40 * d);
                if (dragging) pill.setShadowLayer(12 * d, 0, 0, 0xCCFFFFFF);
                c.drawRoundRect(r, 10 * d, 10 * d, pill);
                pill.clearShadowLayer();
                c.drawText(s, px + 15 * d, 29 * d, pillTx);
                if (!dragging) {
                    String hs = L.it() ? "Trascina col dito (10–80 %)" : "Drag with your finger (10–80 %)";
                    float hw = hint.measureText(hs) / 2;
                    c.drawText(hs, Math.max(hw, Math.min(rr - hw, lx)), top + h + 52 * d, hint);
                }
            }
        }

        private int pctAt(float x) {
            float f = x / Math.max(1, getWidth());
            int p = Math.round(f * 10) * 10;
            return Math.max(MIN, Math.min(MAX, p));
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (listener == null || limit <= 0) return false;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    dragging = true;
                    drag = pctAt(e.getX());
                    getParent().requestDisallowInterceptTouchEvent(true);
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (!dragging) return false;
                    int p = pctAt(e.getX());
                    if (p != drag) { drag = p; invalidate(); }
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    if (!dragging) return false;
                    dragging = false;
                    if (drag != limit) {
                        pending = drag;
                        pendingUntil = SystemClock.uptimeMillis() + 6000;
                        limit = drag;
                        listener.picked(drag);
                    }
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    invalidate();
                    return true;
                default:
                    return dragging;
            }
        }
    }

    // =========================================================================================
    // Colonnina, cavo e connettore (sopra la vista 3D), con l'energia che scorre
    // =========================================================================================

    /**
     * Disegnata nelle coordinate dei mockup (genEnergia2.py, viewBox 30 90 1090 330): la scala segue l'altezza della
     * scheda come l'auto 3D, così la colonnina resta accanto all'auto. Il cavo finisce sullo sportello di ricarica,
     * proiettato con la stessa camera della vista 3D.
     */
    static final class ChargerView extends View {
        private final Car3DView car;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path cable = new Path();
        private final RectF r = new RectF();
        private final float[] port = new float[2];
        boolean dc, plugged, flow, done;

        /** ricarica completata (stato 2 dell'auto): LED della presa bianco fisso */
        void setDone(boolean d) {
            if (d == done) return;
            done = d;
            invalidate();
        }
        private float soc = 0.6f;
        private boolean running;
        private float phase;
        private float kw = -1, speed = -1;   // potenza reale (kW) e velocità attuale del flusso, che la segue piano
        private long last;
        private float lastNm;
        private int pw = -1, ph = -1;
        private float portX = 653, portY = 209;
        // sfumature (coordinate del mockup)
        // colonnina rapida bianca con tettoia e anello viola (DC), coordinate del mockup fast_on
        private final Shader shFw = new LinearGradient(822, 0, 902, 0, new int[]{0xFFDFE3EA, 0xFFFFFFFF, 0xFFE6E9EF},
                new float[]{0f, 0.3f, 1f}, Shader.TileMode.CLAMP);
        private final Shader shFs = new LinearGradient(902, 0, 916, 0, 0xFFB7BDC8, 0xFF9AA2B0, Shader.TileMode.CLAMP);
        private final Shader shFp = new LinearGradient(0, 222, 0, 306, 0xFF2A2D35, 0xFF0D0E12, Shader.TileMode.CLAMP);
        private static final float DSP_X = 828, DSP_Y = 161, DSP_W = 68, DSP_H = 55;
        private final Shader shDsp = new LinearGradient(0, DSP_Y, 0, DSP_Y + DSP_H, 0xFF1B1E26, 0xFF07080B, Shader.TileMode.CLAMP);
        private final Shader shDspGloss = new LinearGradient(0, DSP_Y, 0, DSP_Y + 20, 0x1CFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
        private final Path dspGloss = new Path();
        private final Path canopy = new Path(), canopyArm = new Path(), sideFace = new Path(), plinthSide = new Path(), hook = new Path();
        // wallbox nera su palo argento (AC), coordinate del mockup palo_sottile
        private final Shader shPole = new LinearGradient(902, 0, 924, 0, new int[]{0xFF8A93A6, 0xFFEEF1F6, 0xFFC3C9D4, 0xFF7C8598},
                new float[]{0f, 0.35f, 0.6f, 1f}, Shader.TileMode.CLAMP);
        private final Shader shBase = new LinearGradient(890, 0, 936, 0, new int[]{0xFF8A93A6, 0xFFEEF1F6, 0xFFC3C9D4, 0xFF7C8598},
                new float[]{0f, 0.35f, 0.6f, 1f}, Shader.TileMode.CLAMP);
        private final Shader shBox = new LinearGradient(876, 132, 950, 246, new int[]{0xFF2A2D34, 0xFF0C0D11, 0xFF050608},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        private final Shader shGloss = new LinearGradient(876, 132, 950, 246, new int[]{0x38FFFFFF, 0x00FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP);
        private final Shader shPlug = new LinearGradient(0, -7, 0, 7, new int[]{0xFF5B6170, 0xFF2A2D36, 0xFF121318}, null, Shader.TileMode.CLAMP);
        private final Path flapDoor = new Path(), flapShade = new Path(), plugBody = new Path();
        private Shader shGlow, shDoor;
        private int bodyColor = 0xFFE8EAEE;

        /** colore dell'auto: lo sportello è in tinta */
        void setBodyColor(int argb) {
            if (argb == bodyColor) return;
            bodyColor = argb | 0xFF000000;
            shDoor = null;
            invalidate();
        }
        private final Path bolt = new Path(), gunHead = new Path();

        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                // nascosta o launcher in secondo piano: si ferma (riparte al prossimo aggiornamento dell'auto)
                if (!isShown() || getWindowVisibility() != VISIBLE) { running = false; return; }
                long now = SystemClock.uptimeMillis();
                float dt = last == 0 ? 0 : Math.min(0.1f, (now - last) / 1000f);
                last = now;
                // unità del mockup al secondo: più potenza, flusso più veloce (3,7 kW ≈ 70, 11 kW ≈ 105, 50 kW ≈ 185, 100 kW ≈ 250)
                float target = kw > 0.05f ? Math.max(30f, Math.min(260f, 30f + 22f * (float) Math.sqrt(kw))) : (dc ? 120f : 60f);
                speed = speed < 0 ? target : speed + (target - speed) * Math.min(1f, dt * 2f);
                phase += dt * speed;
                invalidate();
                postDelayed(this, 40);   // 25 fotogrammi al secondo bastano
            }
        };

        ChargerView(Context c, Car3DView car) {
            super(c);
            this.car = car;
            // fulmine sullo schermo della colonnina DC
            bolt.moveTo(1004, 160);
            bolt.rLineTo(-14, 22);
            bolt.rLineTo(12, 0);
            bolt.rLineTo(-4, 22);
            bolt.rLineTo(18, -27);
            bolt.rLineTo(-12, 0);
            bolt.close();
            // impugnatura del connettore DC (parte con gli angoli tondi)
            gunHead.moveTo(24, -12);
            gunHead.lineTo(42, -12);
            gunHead.arcTo(new RectF(32, -12, 52, 8), -90, 90);
            gunHead.lineTo(52, 2);
            gunHead.arcTo(new RectF(32, -8, 52, 12), 0, 90);
            gunHead.lineTo(24, 12);
            gunHead.close();
            dspGloss.moveTo(DSP_X + 3, DSP_Y + 2); dspGloss.lineTo(DSP_X + DSP_W - 3, DSP_Y + 2);
            dspGloss.lineTo(DSP_X + DSP_W - 3, DSP_Y + 12); dspGloss.lineTo(DSP_X + 3, DSP_Y + 20); dspGloss.close();
            canopy.moveTo(806, 104); canopy.lineTo(924, 104); canopy.quadTo(930, 104, 930, 110); canopy.lineTo(930, 116);
            canopy.lineTo(794, 116); canopy.lineTo(794, 110); canopy.quadTo(794, 104, 800, 104); canopy.close();
            canopyArm.moveTo(812, 116); canopyArm.lineTo(842, 116); canopyArm.lineTo(866, 156); canopyArm.lineTo(834, 156); canopyArm.close();   // braccio nero inclinato: regge la tettoia
            sideFace.moveTo(902, 156); sideFace.lineTo(916, 148); sideFace.lineTo(916, 376); sideFace.lineTo(902, 382); sideFace.close();
            plinthSide.moveTo(906, 378); plinthSide.lineTo(920, 372); plinthSide.lineTo(920, 388); plinthSide.lineTo(906, 394); plinthSide.close();
            hook.moveTo(906, 150); hook.quadTo(918, 136, 924, 146);
            // sportello aperto (verso il davanti dell'auto) e manico del connettore sottile
            flapDoor.moveTo(-26, -32); flapDoor.quadTo(-12, -36, 2, -35); flapDoor.lineTo(-10, -80); flapDoor.quadTo(-12, -86, -18, -85);
            flapDoor.quadTo(-30, -82, -40, -76); flapDoor.close();
            flapShade.moveTo(-26, -32); flapShade.lineTo(-40, -76); flapShade.lineTo(-44, -74); flapShade.lineTo(-29, -30); flapShade.close();   // spessore dello sportello
            plugBody.moveTo(14, -7);
            plugBody.lineTo(30, -7);
            plugBody.arcTo(new RectF(23, -7, 37, 7), -90, 180);
            plugBody.lineTo(14, 7);
            plugBody.close();
        }

        void set(boolean dc, boolean plugged, boolean flow, float soc) {
            boolean ch = dc != this.dc || plugged != this.plugged || flow != this.flow || Math.abs(soc - this.soc) > 0.004f;
            this.dc = dc;
            this.plugged = plugged;
            this.flow = flow;
            this.soc = soc;
            if (ch) {
                pw = -1;   // cavo da rifare
                invalidate();
            }
        }

        /** potenza reale della ricarica, in kW (≤ 0 se non nota): regola la velocità del flusso */
        void setPower(float kw) {
            this.kw = kw;
        }

        /** ridisegna se è cambiato il giorno/notte dall'ultima volta */
        void nightCheck() {
            if (Math.abs(NewHomeView.nightMix() - lastNm) > 0.03f) invalidate();
        }

        void invalidateCable() {
            pw = -1;
            invalidate();
        }

        void setRunning(boolean on) {
            if (on == running) return;
            running = on;
            removeCallbacks(tick);
            if (on) {
                last = 0;
                post(tick);
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            removeCallbacks(tick);
            running = false;
        }

        /** scala e spostamento dal mockup alla scheda */
        private float scale() { return getHeight() / 355f; }

        private float offY() { return getHeight() * 0.0345f; }

        // presa disegnata dall'utente (anello di luce + connettore + inizio del cavo), in coordinate del mockup:
        // immagine 100,3 × 97,5, centro dell'anello a (32,05; 42,5) dall'angolo, il cavo esce in basso a (58,2; 50,9)
        // dal centro dell'anello e prosegue verso il basso (pendenza 0,4).
        private static final float PIMG_W = 100.33f, PIMG_H = 97.55f, PRING_X = 32.05f, PRING_Y = 42.5f;
        private static final float PEXIT_X = 58.2f, PEXIT_Y = 50.9f;
        private final float[] tmp = new float[2];
        private boolean portOk;
        private float ringX = 611.6f, ringY = 229.8f;
        private Bitmap portBase;
        private final Bitmap[] portLit = new Bitmap[3];   // verde, blu, bianco
        private final Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Path cableBody = new Path(), cableShade = new Path();

        /** punto 3D → coordinate del mockup (false se non proiettabile) */
        private boolean proj(float x, float y, float z, float[] out, int i) {
            if (!car.project(x, y, z, port)) return false;
            float s = scale();
            out[i] = port[0] / s + 30;
            out[i + 1] = (port[1] - offY()) / s + 90;
            return true;
        }

        private void buildCable() {
            portOk = proj(PORT_X, PORT_Y, PORT_Z, tmp, 0);
            if (portOk) {
                ringX = tmp[0];
                ringY = tmp[1];
            }
            float ex = ringX + PEXIT_X, ey = ringY + PEXIT_Y;   // dove finisce il cavo del disegno della presa
            portX = ex;
            portY = ey;
            cable.reset();
            // dalla colonnina scende a terra, passa davanti alla ruota e risale fino al cavo della presa
            if (dc) {
                cable.moveTo(922, 150);
                cable.cubicTo(936, 220, 918, 330, 900, 372);
                cable.cubicTo(884, 404, 820, 403, 760, 400);
                cable.cubicTo(ex + 26, 398, ex + 6, ey + 42, ex, ey);
                taper(cable, cableBody, 7f, 14f, 0.30f, 0f);
                taper(cable, cableShade, 10f, 21f, 0.30f, 7f);
            } else {
                cable.moveTo(912 + AC_DX, 258);
                cable.cubicTo(900 + AC_DX, 330, 880 + AC_DX, 388, 840 + AC_DX * 0.5f, 390);
                cable.cubicTo(790, 392, ex + 16, ey + 40, ex, ey);
            }
            // 24/11/2026 (utente 00:42): l'energia continua sul pezzo di cavo del disegno della presa fino al connettore
            // (centro del cavo misurato sull'immagine, in coordinate del mockup dal centro dell'anello). Il disegno
            // della presa non cambia: i puntini gli passano sopra.
            flowPath.set(cable);
            flowPath.cubicTo(ringX + 55.5f, ringY + 43f, ringX + 49f, ringY + 30f, ringX + 38.3f, ringY + 15.3f);
            flowPath.lineTo(ringX + 15.3f, ringY - 2.8f);
            pw = getWidth();
            ph = getHeight();
        }

        /** cavo per l'energia che scorre: quello disegnato più il pezzo dentro il disegno della presa, fino al connettore */
        private final Path flowPath = new Path();

        /** energia che scorre fino al connettore, disegnata dopo la presa così le passa sopra (DC viola, AC blu) */
        private void drawFlow(Canvas c) {
            if (!flow) return;
            p.setStrokeCap(Paint.Cap.ROUND);
            if (dc) {
                float ph = 48 - (phase % 48);
                p.setPathEffect(new DashPathEffect(new float[]{2, 46}, ph));
                stroke(0x4DD07BFF, 11);
                c.drawPath(flowPath, p);
                stroke(0xF2D07BFF, 6);
                c.drawPath(flowPath, p);
                stroke(0xFFF6E9FF, 3);
                c.drawPath(flowPath, p);
            } else {
                float ph = 54 - (phase % 54);
                p.setPathEffect(new DashPathEffect(new float[]{2, 52}, ph));
                stroke(0x4D5B9BFF, 9);
                c.drawPath(flowPath, p);
                stroke(0xE65B9BFF, 4);
                c.drawPath(flowPath, p);
                stroke(0xFFE6F0FF, 2);
                c.drawPath(flowPath, p);
            }
            p.setPathEffect(null);
        }

        /**
         * Cavo pieno che si allarga piano: sottile come il cavo della presa all'attacco (fine del percorso), largo
         * {@code wFar} dopo la frazione {@code frac} della lunghezza. {@code dy}: spostamento in basso (ombra).
         */
        private static void taper(Path src, Path dst, float wNear, float wFar, float frac, float dy) {
            dst.reset();
            android.graphics.PathMeasure pm = new android.graphics.PathMeasure(src, false);
            float len = pm.getLength();
            if (len <= 0) return;
            int n = 160;
            float[] lx = new float[n + 1], ly = new float[n + 1], rx = new float[n + 1], ry = new float[n + 1];
            float[] pos = new float[2], tan = new float[2];
            for (int i = 0; i <= n; i++) {
                float d = len * i / n;
                pm.getPosTan(d, pos, tan);
                float t = Math.min(1f, (len - d) / (len * frac));
                t = t * t * (3 - 2 * t);
                float w = (wNear + (wFar - wNear) * t) / 2f;
                float nx = -tan[1], ny = tan[0];
                lx[i] = pos[0] + nx * w; ly[i] = pos[1] + ny * w + dy;
                rx[i] = pos[0] - nx * w; ry[i] = pos[1] - ny * w + dy;
            }
            dst.moveTo(lx[0], ly[0]);
            for (int i = 1; i <= n; i++) dst.lineTo(lx[i], ly[i]);
            for (int i = n; i >= 0; i--) dst.lineTo(rx[i], ry[i]);
            dst.close();
        }

        /**
         * La presa come l'ha disegnata l'utente, con l'anello nel colore dello stato: verde che lampeggia in carica,
         * blu che lampeggia se collegata ma non avviata o in pausa, bianco fisso a ricarica completata.
         */
        private void drawUserPort(Canvas c) {
            if (portBase == null) {
                android.content.res.Resources res = getResources();
                portBase = BitmapFactory.decodeResource(res, R.drawable.porta_base);
                portLit[0] = BitmapFactory.decodeResource(res, R.drawable.porta_verde);
                portLit[1] = BitmapFactory.decodeResource(res, R.drawable.porta_blu);
                portLit[2] = BitmapFactory.decodeResource(res, R.drawable.porta_bianco);
            }
            if (portBase == null) return;
            r.set(ringX - PRING_X, ringY - PRING_Y, ringX - PRING_X + PIMG_W, ringY - PRING_Y + PIMG_H);
            bp.setAlpha(255);
            c.drawBitmap(portBase, null, r, bp);
            stateColor();
            Bitmap lit = portLit[done ? 2 : flow ? 0 : 1];
            if (lit == null) return;
            bp.setAlpha(Math.round(255 * Math.max(0f, Math.min(1f, lightK))));
            c.drawBitmap(lit, null, r, bp);
            bp.setAlpha(255);
        }

        private void fill(int color) {
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
        }

        private void fill(Shader sh) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            p.setShader(sh);
        }

        private void stroke(int color, float w) {
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(w);
            p.setColor(color);
        }

        private void rr(Canvas c, float x, float y, float w, float h, float rad) {
            r.set(x, y, x + w, y + h);
            c.drawRoundRect(r, rad, rad, p);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (getWidth() <= 0 || getHeight() <= 0) return;
            if (pw != getWidth() || ph != getHeight()) buildCable();
            float s = scale();
            c.save();
            c.translate(-30 * s, offY() - 90 * s);
            c.scale(s, s);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setPathEffect(null);
            // di notte la colonnina non deve abbagliare: si scurisce e vira verso il blu come il resto della schermata
            float nm = NewHomeView.nightMix();
            lastNm = nm;
            boolean dim = nm > 0.02f;
            // 26/11/2026 (snellire): il velo notturno va sul pennello della colonnina, non più su un livello grande
            // quanto la vista (saveLayer a ogni fotogramma). Scurire i colori è lineare: il risultato è lo stesso.
            // Il filtro si rifà solo quando cambia la miscela giorno/notte.
            if (dim) {
                if (nightCf == null || nightCfNm != nm) {
                    nightCm.setScale(1f - 0.45f * nm, 1f - 0.38f * nm, 1f - 0.22f * nm, 1f);
                    nightCf = new android.graphics.ColorMatrixColorFilter(nightCm);
                    nightCfNm = nm;
                }
                p.setColorFilter(nightCf);
            }
            if (dc) drawDc(c);
            else drawAc(c);
            p.setColorFilter(null);
            drawLights(c);   // fuori dal velo notturno: LED e anello restano pieni e spiccano
            drawPower(c);
            if (plugged) {
                drawCable(c);
                drawUserPort(c);
                drawFlow(c);
            }
            p.setShader(null);
            p.setPathEffect(null);
            c.restore();
        }

        /** colonnina rapida bianca con tettoia: l'anello viola lampeggia mentre carica, fisso se collegata, spento se no */
        private void drawDc(Canvas c) {
            fill(0x611E0A32);
            r.set(866 - 74, 396 - 9, 866 + 74, 396 + 9);
            c.drawOval(r, p);
            fill(0xFF17181E);
            c.drawPath(canopyArm, p);
            stroke(0x14FFFFFF, 2);
            c.drawLine(841, 118, 864, 155, p);
            fill(0xFF17181E);
            c.drawPath(canopy, p);
            fill(shFs);
            c.drawPath(sideFace, p);
            fill(shFw);
            rr(c, 822, 156, 80, 226, 3);
            stroke(0x1F000000, 1);
            rr(c, 822, 156, 80, 226, 3);
            fill(0xFF111216);
            c.drawRect(818, 378, 906, 394, p);
            fill(0xFF08090B);
            c.drawPath(plinthSide, p);
            // 22/11/2026 (utente): display grande nella parte alta del pannello per la potenza di ricarica
            fill(0xFFB9BFCA);
            rr(c, DSP_X - 1.5f, DSP_Y - 1.5f, DSP_W + 3, DSP_H + 3, 7.5f);
            fill(shDsp);
            rr(c, DSP_X, DSP_Y, DSP_W, DSP_H, 6);
            fill(shDspGloss);
            c.drawPath(dspGloss, p);
            fill(shFp);
            rr(c, 848, 222, 26, 84, 6);
            fill(0xFF3A3F4D);
            rr(c, 853, 232, 16, 12, 2);
            rr(c, 853, 252, 16, 12, 2);
            fill(0xFF0B0C10);
            rr(c, 852, 276, 18, 22, 4);
            stroke(0xFF3A3F4D, 1);
            rr(c, 852, 276, 18, 22, 4);
            fill(0xFFF6F7F9);
            rr(c, 830, 236, 12, 18, 1);
            stroke(0x40000000, 0.8f);
            rr(c, 830, 236, 12, 18, 1);
            p.setStrokeCap(Paint.Cap.ROUND);
            stroke(0xFF1A1B1F, 14);
            c.drawPath(hook, p);
        }

        /**
         * 24/11/2026 (utente 00:53, «sistema tutto»): la wallbox AC (palo, scatola, LED e scritte) un po' più a sinistra.
         * La scheda vera è larga 1168 px per 453 di altezza e taglia il mockup a x ≈ 945: la scatola arrivava a 950.
         */
        private static final float AC_DX = -14;

        /** wallbox nera lucida su palo argento, con la barra LED blu (pulsa mentre carica) */
        private void drawAc(Canvas c) {
            c.save();
            c.translate(AC_DX, 0);
            fill(0x591E0A32);
            r.set(913 - 44, 393 - 8, 913 + 44, 393 + 8);
            c.drawOval(r, p);
            fill(shBase);
            rr(c, 890, 384, 46, 9, 3);
            fill(shPole);
            rr(c, 902, 150, 22, 238, 4);
            fill(0x26000000);
            rr(c, 868, 140, 82, 118, 14);
            fill(0xFF3A3D45);
            rr(c, 872, 132, 78, 118, 13);
            fill(shBox);
            rr(c, 876, 132, 74, 114, 12);
            fill(shGloss);
            rr(c, 876, 132, 74, 114, 12);
            fill(0xFF15171C);
            rr(c, 906, 246, 12, 12, 2);
            c.restore();
        }

        private void drawCable(Canvas c) {
            if (!dc) { drawCableAc(c); return; }
            // cavo DC: grosso e scuro, sottile all'attacco della presa, con impulsi viola come l'anello della colonnina
            fill(0x381E0A32);
            c.drawPath(cableShade, p);
            fill(0xFF0E0F13);   // 24/11/2026: nero come il connettore della presa
            c.drawPath(cableBody, p);
            // l'energia che scorre è in drawFlow (dopo la presa)
        }

        /**
         * Colore delle luci della colonnina per lo stato della ricarica (LED della wallbox, display della colonnina
         * rapida): verde che lampeggia in carica, blu che lampeggia se collegata ma non avviata o in pausa, bianco
         * fisso a ricarica completata. Restituisce il colore RGB; in {@link #lightK} l'intensità del momento.
         */
        private int stateColor() {
            if (done) { lightK = 1f; return 0xF4F7FF; }
            double t = SystemClock.uptimeMillis() * (2 * Math.PI / 1100.0);
            lightK = (float) (0.55 + 0.45 * Math.sin(t));
            return flow ? 0x2FD27A : 0x3D8BFF;
        }

        private float lightK = 1f;
        private final android.graphics.ColorMatrix nightCm = new android.graphics.ColorMatrix();
        private android.graphics.ColorMatrixColorFilter nightCf;
        private float nightCfNm = -1f;

        /** luci della colonnina: anello viola della tettoia (DC), display (DC) o LED (AC) nel colore dello stato */
        private void drawLights(Canvas c) {
            if (dc) {
                // anello viola della tettoia: lampeggia mentre carica, tenue se collegata, quasi spento senza cavo
                double tt = SystemClock.uptimeMillis() * (2 * Math.PI / 1400.0);
                float w = (float) (0.5 + 0.5 * Math.sin(tt));
                float k = !plugged ? 0f : flow ? 0.25f + 0.75f * w : 0.35f;
                int col = 0xD07BFF, core = 0xFBEFFF;
                fill(a(0x22, k) | col); rr(c, 772, 96, 180, 34, 17);
                fill(a(0x3A, k) | col); rr(c, 782, 101, 160, 24, 12);
                fill(a(0x70, k) | col); rr(c, 789, 106, 146, 14, 7);
                fill((plugged ? a(0xFF, Math.max(0.35f, k)) : 0x66000000) | col); rr(c, 794, 110, 136, 8, 4);
                fill((plugged ? a(0xFF, Math.max(0.3f, k)) : 0x44000000) | core); rr(c, 798, 112, 128, 3.5f, 1.75f);
                if (!plugged) return;
                int sc = stateColor();
                float sk = lightK;
                fill(a(0x40, sk) | sc); rr(c, 844, 218, 34, 92, 9);
                fill(a(0xFF, Math.max(0.35f, sk)) | sc); rr(c, 853, 232, 16, 12, 2);
                fill(a(0xD9, Math.max(0.3f, sk)) | sc); rr(c, 853, 252, 16, 12, 2);
                fill(a(0xD9, Math.max(0.3f, sk)) | 0xFFFFFF); rr(c, 856, 236, 10, 3, 1.5f);
            } else {
                int col = plugged ? stateColor() : 0x4D8BFF;
                float k = plugged ? lightK : 0f;
                c.save();
                c.translate(AC_DX, 0);   // come la wallbox (drawAc)
                fill(a(0x26, k) | col); rr(c, 882, 156, 62, 31, 15);
                fill(a(0x45, k) | col); rr(c, 889, 161, 48, 21, 10);
                fill(a(0x80, k) | col); rr(c, 894, 164, 38, 15, 7);
                fill((plugged ? a(0xFF, Math.max(0.35f, k)) : 0x55000000) | col); rr(c, 898, 167, 30, 9, 3);
                fill((plugged ? a(0xFF, Math.max(0.3f, k)) : 0x44000000) | 0xFFFFFF); rr(c, 901, 169, 24, 4, 2);
                c.restore();
            }
        }

        private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);

        /**
         * 21/11/2026 (utente): la potenza di ricarica sul display della colonnina mentre carica, sotto la barra LED
         * (AC: valore grande e «kW» sotto, 24/11/2026) o sul display grande nella parte alta del pannello (DC, solo valore e «kW», 22/11/2026).
         * Coordinate del disegno (viewBox 1090 × 330).
         */
        private void drawPower(Canvas c) {
            if (!plugged || !flow || kw <= 0.05f) return;
            String v = String.format(L.locale(), kw >= 10 ? "%.0f" : "%.1f", kw);
            if (dc) {
                // 22/11/2026 (utente): sul display della colonnina solo il valore, grande, e «kW» sotto
                float cx = DSP_X + DSP_W / 2, base = DSP_Y + 32;
                tp.setTypeface(MyCarScreen.semi(getContext()));
                float sz = 38;
                tp.setTextSize(sz);
                while (tp.measureText(v) > DSP_W - 8 && sz > 20) { sz *= 0.92f; tp.setTextSize(sz); }
                tp.setShadowLayer(6, 0, 0, 0xB06EDCFF);
                tp.setColor(0xFFE6F8FF);
                c.drawText(v, cx - tp.measureText(v) / 2, base, tp);
                tp.clearShadowLayer();
                tp.setTypeface(MyCarScreen.medium(getContext()));
                tp.setTextSize(14);
                tp.setColor(0xFF8FD9FF);
                c.drawText("kW", cx - tp.measureText("kW") / 2, base + 17, tp);
                return;
            }
            // 24/11/2026 (utente 00:37): solo le scritte più grandi, la wallbox resta com'è. Il valore da solo sulla prima
            // riga (come sul display della colonnina DC) e «kW» sotto, il più grandi possibile dentro il display
            // (x 882–944, y 189–244; la wallbox ora si vede intera, AC_DX).
            // La misura si calcola sul valore più largo («8,8»), così non cambia da un valore all'altro.
            float f = acTextScale(), cx = (AC_TXT_LEFT + AC_TXT_RIGHT) / 2 + AC_DX;
            float sv = 24 * f, su = 11 * AC_SUB_K;
            tp.setTypeface(MyCarScreen.semi(getContext()));
            tp.setTextSize(sv);
            String wide = String.format(L.locale(), "%.1f", 8.8f);
            tp.getTextBounds(wide, 0, wide.length(), tb);   // con la virgola, che scende sotto la riga
            float upV = -tb.top, downV = tb.bottom;
            tp.setTypeface(MyCarScreen.medium(getContext()));
            tp.setTextSize(su);
            tp.getTextBounds("kW", 0, 2, tb);
            float capU = tb.height(), gap = AC_GAP;
            float top = AC_TXT_TOP + (AC_TXT_BOTTOM - AC_TXT_TOP - (upV + downV + gap + capU)) / 2;
            float base = top + upV;
            tp.setShadowLayer(4 * f, 0, 0, 0xCC6EDCFF);
            tp.setColor(0xFF6EDCFF);
            tp.setTypeface(MyCarScreen.semi(getContext()));
            tp.setTextSize(sv);
            c.drawText(v, cx - tp.measureText(v) / 2, base, tp);
            tp.clearShadowLayer();
            tp.setTypeface(MyCarScreen.medium(getContext()));
            tp.setTextSize(su);
            // 24/11/2026 (utente 01:31): niente «AC» («non serve»), solo «kW» centrato sotto il valore
            tp.setColor(0xFF6EDCFF);
            c.drawText("kW", cx - tp.measureText("kW") / 2, base + downV + gap + capU, tp);
        }

        // spazio delle scritte nel display della wallbox AC (coordinate del mockup prima dello spostamento AC_DX), sotto
        // la barra LED, con un margine dai bordi della scatola (876–950); «kW» 1,5 volte più grande di prima (11 → 16,5)
        private static final float AC_TXT_LEFT = 882, AC_TXT_RIGHT = 944, AC_TXT_TOP = 189, AC_TXT_BOTTOM = 244;
        private static final float AC_SUB_K = 1.5f, AC_GAP = 6;
        private final Rect tb = new Rect();
        private float acScale = -1;

        /** quanto ingrandire il valore della wallbox AC rispetto a prima (24 punti): il massimo che entra, al più 2,5 volte */
        private float acTextScale() {
            if (acScale > 0) return acScale;
            tp.setTypeface(MyCarScreen.medium(getContext()));
            tp.setTextSize(11 * AC_SUB_K);
            tp.getTextBounds("kW", 0, 2, tb);
            float capU = tb.height();
            float f = 2.5f;
            for (; f > 1f; f -= 0.05f) {
                tp.setTypeface(MyCarScreen.semi(getContext()));
                tp.setTextSize(24 * f);
                String wide = String.format(L.locale(), "%.1f", 8.8f);
                float w = tp.measureText(wide);
                tp.getTextBounds(wide, 0, wide.length(), tb);   // altezza con la virgola
                if (w <= AC_TXT_RIGHT - AC_TXT_LEFT && tb.height() + AC_GAP + capU <= AC_TXT_BOTTOM - AC_TXT_TOP) break;
            }
            acScale = Math.max(1f, f);
            return acScale;
        }

        private static int a(int alpha, float k) {
            return Math.max(0, Math.min(255, Math.round(alpha * k))) << 24;
        }

        /** cavo AC: nero sottile, con riflesso e punti di luce blu che scorrono verso l'auto */
        private void drawCableAc(Canvas c) {
            p.setStrokeCap(Paint.Cap.ROUND);
            stroke(0x381E0A32, 10);
            c.save();
            c.translate(0, 6);
            c.drawPath(cable, p);
            c.restore();
            // 24/11/2026 (utente 00:53): cavo nero uniforme come il connettore della presa (niente riflesso chiaro)
            stroke(0xFF0E0F13, 7);
            c.drawPath(cable, p);
            // l'energia che scorre è in drawFlow (dopo la presa)
        }
    }
}
