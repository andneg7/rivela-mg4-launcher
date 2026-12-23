package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.ChargeHistory;
import com.mg4.launcher.svc.EnergyMonitor;
import com.mg4.launcher.svc.DazeSync;
import com.mg4.launcher.svc.V2cSync;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Scheda Consumi di Energia: kWh/100 km netti (recupero tolto), distanza, energia usata e recuperata, potenza
 * istantanea e grafico, per tre periodi: dall'ultima ricarica, dall'accensione e ultimi 12 mesi.
 * I dati li calcola {@link EnergyMonitor} da tensione e corrente del pacco batteria.
 * <p>23/11/2026 (chat B, richiesta dell'utente): quarta voce «Ricariche», lo storico delle ricariche per mese solare
 * ({@link ChargeHistory}): a sinistra mese con ‹ ›, totale kWh, numero, casa/rapide, costo e prezzi; a destra l'elenco.
 */
final class ConsumiView extends LinearLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF;
    private static final int CHIP_ON = 0xFF1F6BFF, GREEN = 0xFF3BEA8F, BLUE = 0xFF6FA8FF;

    private final Theme t;
    private final FrameLayout confirmRoot;
    /** 1.0.1.128: di serie «Dall'accensione», ogni volta che la scheda si apre */
    private int period = EnergyMonitor.P_START;
    /** quarta voce: storico delle ricariche (non è un periodo di EnergyMonitor) */
    private static final int P_CHARGES = 3;
    private static final int ORANGE = 0xFFFFB347;
    /** larghezze delle colonne dell'elenco delle ricariche */
    private static final float[] COLS = {1.25f, 1f, 1.3f, 0.9f};
    private final TextView[] chip = new TextView[5];
    private final boolean chargesOnly;
    private final TextView driveTv;
    /** «Potenza adesso» (linea, riga, barra, scala): nascosta nel Trip, dove la riga Trip A / B toglie lo spazio */
    private final View[] powerViews;
    /**
     * 24/11/2026 (utente 01:15): voce «Trip» con Trip A e Trip B come sulle Tesla. Le voci in ordine: dalla ricarica,
     * dall'accensione, trip (A o B, l'ultimo scelto), 12 mesi, ricariche.
     */
    private static final int CHIP_TRIP = 2;
    private static final int[] CHIP_PERIOD = {EnergyMonitor.P_CHARGE, EnergyMonitor.P_START, -1, EnergyMonitor.P_YEAR, P_CHARGES};
    private int tripSel = EnergyMonitor.P_TRIP_A;
    private final TextView[] tripChip = new TextView[2];
    private final LinearLayout tripRow;
    /** raggio degli angoli delle pillole dei periodi (dp) */
    private static final int CHIP_RADIUS = 14;
    // voce «Ricariche»: le viste dei consumi a sinistra si nascondono e al posto del grafico c'è l'elenco
    private final List<View> consumiLeft = new ArrayList<>();
    private final LinearLayout right, chargesLeft, chargesRight, chargesList;
    private final TextView monthTv, chBigTv, chHintTv, chCountTv, chSplitTv, chCostTv, chPer100Tv, priceTv, homeTv, wbTv, listTitleTv,
            listEmptyTv, prevTv, nextTv;
    private int shownMonth = -1, builtMonth = -1, builtVersion = -1;
    private final TextView bigTv, unitTv, hintTv, kmTv, netTv, outTv, regenTv, powerTv, titleTv, emptyTv;
    private final PowerBar bar;
    private final LinearLayout splitBox;
    private final SplitBar splitBar;
    private final TextView splitDrive, splitAcc, splitCar;
    /** 01/12/2026 (l'utente): clima acceso da remoto, contato a parte e fuori dai consumi */
    private final TextView remoteTv;
    /** riga del clima da remoto: solo testo (il tasto «Tabella» è passato in «Clima remoto» nell'intestazione, 11/12/2026) */
    private final LinearLayout remoteRow;
    private final Chart chart;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            update();
            // 26/11/2026: fermo anche col launcher dietro un'altra app (isShown() non lo vede); riparte in onWindowVisibilityChanged
            if (isShown() && getWindowVisibility() == VISIBLE) postDelayed(this, 1000);
        }
    };

    /** 02/12/2026: apre lo Storico viaggi (lo dà EnergyScreen) */
    private Runnable onTrips;

    void setOnTrips(Runnable r) { onTrips = r; }

    /** 05/12/2026: apre la tabella del clima da remoto (la dà EnergyScreen) */
    private Runnable onClimate;

    void setOnClimate(Runnable r) { onClimate = r; }

    ConsumiView(Context c, Theme t, FrameLayout confirmRoot) {
        this(c, t, confirmRoot, false, null);
    }

    /**
     * 24/11/2026 (utente 12:59 e 13:05): «la sezione delle ricariche deve essere separata da quella dei consumi». La
     * stessa vista serve due posti di Energia: {@code chargesOnly} falso = scheda Consumi (quattro voci, senza
     * «Ricariche»), vero = storico delle ricariche dentro la scheda Ricarica, con «‹ Ricarica» ({@code back}) al
     * posto della riga delle voci.
     */
    ConsumiView(Context c, Theme t, FrameLayout confirmRoot, boolean chargesOnly, Runnable back) {
        super(c);
        this.t = t;
        this.confirmRoot = confirmRoot;
        this.chargesOnly = chargesOnly;
        if (chargesOnly) period = P_CHARGES;
        setOrientation(HORIZONTAL);
        boolean it = L.it();

        // ---- sinistra: periodo, valore grande, numeri, potenza
        LinearLayout left = Ui.column(c);
        left.setBackground(NewHomeView.glass(c, 30));
        left.setPadding(dp(36), dp(28), dp(36), dp(28));
        LinearLayout chips = Ui.row(c);
        String[] names = {it ? "Dalla ricarica" : "Since charge", it ? "Dall'accensione" : "This drive", "Trip", it ? "12 mesi" : "12 months",
                it ? "Ricariche" : "Charges"};
        for (int i = 0; i < 5; i++) {
            final int k = i;
            TextView tv = Ui.oneLine(Ui.text(c, names[i], 21, WHITE, Ui.REGULAR));
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(16), 0, dp(16), 0);   // 24/11/2026: di nuovo quattro voci («Ricariche» è una scheda a sé)
            tv.setClickable(true);
            tv.setOnClickListener(v -> {
                period = k == CHIP_TRIP ? tripSel : CHIP_PERIOD[k];
                if (period == P_CHARGES) shownMonth = -1;
                update();
            });
            chip[i] = tv;
            // 24/11/2026 (utente 23:32): le pillole riempiono tutta la riga; ognuna tiene la larghezza della sua scritta più
            // una parte uguale dello spazio che resta (tutte uguali «Dall'accensione» non ci stava più)
            chips.addView(tv, Ui.margins(Ui.lpWeight(-2, dp(52), 1), 0, 0, dp(i < 3 ? 8 : 0), 0));
            if (i == 4) tv.setVisibility(GONE);   // «Ricariche»: scheda a sé in Energia (24/11/2026)
        }
        left.addView(chips);
        TextView backTv = null;
        if (chargesOnly) {
            // storico delle ricariche: al posto delle voci, il tasto per tornare alla scheda Ricarica.
            // 24/11/2026 (utente 14:07, tasti in basso tagliati): sta sulla riga del mese, non su una riga a sé
            // (la scheda vera è alta 453 px e la riga in più spingeva i tre tasti sotto il bordo)
            chips.removeAllViews();
            chips.setVisibility(GONE);
            TextView bk = Ui.oneLine(Ui.text(c, it ? "‹  Ricarica" : "‹  Charging", 21, WHITE, Ui.REGULAR));
            bk.setGravity(Gravity.CENTER);
            bk.setPadding(dp(20), 0, dp(24), 0);
            bk.setBackground(NewHomeView.pressChip(c, 0x2EFFFFFF, 26, t));
            bk.setClickable(true);
            bk.setOnClickListener(v -> { if (back != null) back.run(); });
            backTv = bk;
        }
        // Trip A / Trip B: sotto le voci, solo con «Trip»
        tripRow = Ui.row(c);
        for (int k = 0; k < 2; k++) {
            final int pk = k == 0 ? EnergyMonitor.P_TRIP_A : EnergyMonitor.P_TRIP_B;
            TextView tv = Ui.oneLine(Ui.text(c, k == 0 ? "Trip A" : "Trip B", 20, WHITE, Ui.MEDIUM));
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(22), 0, dp(22), 0);
            tv.setClickable(true);
            tv.setOnClickListener(v -> { tripSel = pk; period = pk; update(); });
            tripChip[k] = tv;
            tripRow.addView(tv, Ui.margins(new LayoutParams(-2, dp(46)), 0, 0, dp(8), 0));
        }
        left.addView(tripRow, Ui.margins(new LayoutParams(-2, -2), 0, dp(14), 0, 0));

        LinearLayout big = Ui.row(c);
        big.setGravity(Gravity.BOTTOM);
        bigTv = Ui.oneLine(Ui.text(c, "—", 84, WHITE, Ui.LIGHT));
        big.addView(bigTv);
        unitTv = Ui.oneLine(Ui.text(c, "kWh/100 km", 28, SUB, Ui.REGULAR));
        big.addView(unitTv, Ui.margins(new LayoutParams(-2, -2), dp(14), 0, 0, dp(14)));
        left.addView(big, Ui.margins(new LayoutParams(-2, -2), 0, dp(10), 0, 0));
        hintTv = Ui.text(c, "", 18, DIM, Ui.REGULAR);
        left.addView(hintTv, Ui.margins(new LayoutParams(-2, -2), 0, dp(2), 0, 0));

        // 16/11/2026: i quattro numeri su una riga sola (prima due righe: la potenza in fondo non ci stava più)
        LinearLayout row1 = Ui.row(c);
        kmTv = stat(c, row1, it ? "Distanza" : "Distance");
        outTv = stat(c, row1, it ? "Consumata" : "Used");
        regenTv = stat(c, row1, it ? "Recuperata" : "Recovered");
        netTv = stat(c, row1, it ? "Netta" : "Net");
        left.addView(row1, Ui.margins(new LayoutParams(-1, -2), 0, dp(18), 0, 0));

        // consumi per utenza (stima del launcher): guida / clima / accessori / riscaldamento batteria
        splitBox = Ui.column(c);
        splitBar = new SplitBar(c);
        splitBox.addView(splitBar, new LayoutParams(-1, dp(12)));
        splitDrive = Ui.oneLine(Ui.text(c, "", 18, SUB, Ui.REGULAR));   // legenda: guida e clima
        splitAcc = Ui.oneLine(Ui.text(c, "", 18, SUB, Ui.REGULAR));     // legenda: accessori e batteria
        splitBox.addView(splitDrive, Ui.margins(new LayoutParams(-1, -2), 0, dp(8), 0, 0));
        splitBox.addView(splitAcc, Ui.margins(new LayoutParams(-1, -2), 0, dp(2), 0, 0));
        splitCar = Ui.oneLine(Ui.text(c, "", 15, DIM, Ui.REGULAR));     // confronto con il dato dell'auto
        splitBox.addView(splitCar, Ui.margins(new LayoutParams(-1, -2), 0, dp(4), 0, 0));
        splitBox.setVisibility(GONE);
        // 1.0.1.135: la divisione per utenza sta nel riquadro del grafico (a sinistra non c'era più spazio)

        // potenza adesso (16/11/2026): blocco a sé, separato da una linea, con spazio fisso sopra (prima l'etichetta
        // finiva attaccata a «Consumata» e la barra restava fuori dal riquadro)
        left.addView(Ui.spacer(c), Ui.margins(Ui.lpWeight(0, 0, 1), 0, dp(18), 0, 0));
        View line = new View(c);
        line.setBackgroundColor(0x1FFFFFFF);
        left.addView(line, new LayoutParams(-1, Math.max(1, dp(1))));
        LinearLayout pw = Ui.row(c);
        pw.setGravity(Gravity.CENTER_VERTICAL);
        pw.addView(Ui.oneLine(Ui.text(c, it ? "Potenza adesso" : "Power now", 17, DIM, Ui.REGULAR)), Ui.lpWeight(0, -2, 1));
        powerTv = Ui.oneLine(Ui.text(c, "—", 30, WHITE, Ui.MEDIUM));
        pw.addView(powerTv);
        left.addView(pw, Ui.margins(new LayoutParams(-1, -2), 0, dp(14), 0, 0));
        bar = new PowerBar(c);
        left.addView(bar, Ui.margins(new LayoutParams(-1, dp(12)), 0, dp(10), 0, 0));
        LinearLayout scale = Ui.row(c);
        TextView sl = Ui.oneLine(Ui.text(c, it ? "Recupero" : "Regen", 14, DIM, Ui.REGULAR));
        TextView sm = Ui.oneLine(Ui.text(c, "0", 14, DIM, Ui.REGULAR));
        TextView sr = Ui.oneLine(Ui.text(c, it ? "Consumo" : "Use", 14, DIM, Ui.REGULAR));
        sm.setGravity(Gravity.CENTER);
        sr.setGravity(Gravity.END);
        scale.addView(sl, Ui.lpWeight(0, -2, 1));
        scale.addView(sm, Ui.lpWeight(0, -2, 1));
        scale.addView(sr, Ui.lpWeight(0, -2, 1));
        left.addView(scale, Ui.margins(new LayoutParams(-1, -2), 0, dp(4), 0, 0));
        for (int i = 1; i < left.getChildCount(); i++) consumiLeft.add(left.getChildAt(i));
        powerViews = new View[]{line, pw, bar, scale};

        // ---- voce «Ricariche», a sinistra: mese, totale, numeri, prezzi
        chargesLeft = Ui.column(c);
        LinearLayout mrow = Ui.row(c);
        prevTv = arrow(c, "‹", v -> stepMonth(-1));
        mrow.addView(prevTv, new LayoutParams(dp(64), dp(56)));
        monthTv = Ui.oneLine(Ui.text(c, "", 28, WHITE, Ui.MEDIUM));
        monthTv.setGravity(Gravity.CENTER);
        mrow.addView(monthTv, Ui.lpWeight(0, -2, 1));
        nextTv = arrow(c, "›", v -> stepMonth(1));
        mrow.addView(nextTv, new LayoutParams(dp(64), dp(56)));
        if (backTv != null) {
            mrow.setGravity(Gravity.CENTER_VERTICAL);
            mrow.addView(backTv, 0, Ui.margins(new LayoutParams(-2, dp(52)), 0, 0, dp(16), 0));
        }
        chargesLeft.addView(mrow, Ui.margins(new LayoutParams(-1, -2), 0, backTv != null ? 0 : dp(14), 0, 0));
        LinearLayout cbig = Ui.row(c);
        cbig.setGravity(Gravity.BOTTOM);
        chBigTv = Ui.oneLine(Ui.text(c, "—", 84, WHITE, Ui.LIGHT));
        cbig.addView(chBigTv);
        cbig.addView(Ui.oneLine(Ui.text(c, it ? "kWh caricati" : "kWh charged", 28, SUB, Ui.REGULAR)),
                Ui.margins(new LayoutParams(-2, -2), dp(14), 0, 0, dp(14)));
        // 23/12/2026 (l'utente, MAXF-MG4): spesa totale del mese in evidenza a destra dei kWh (prima «Costo», piccolo nella riga sotto)
        cbig.addView(Ui.spacer(c), Ui.lpWeight(0, 0, 1));
        LinearLayout spent = Ui.column(c);
        spent.setGravity(Gravity.END);
        spent.addView(Ui.oneLine(Ui.text(c, it ? "Spesa del mese" : "Spent this month", 16, DIM, Ui.REGULAR)), new LayoutParams(-2, -2));
        chCostTv = Ui.oneLine(Ui.text(c, "—", 38, WHITE, Ui.MEDIUM));
        spent.addView(chCostTv, new LayoutParams(-2, -2));
        cbig.addView(spent, Ui.margins(new LayoutParams(-2, -2), dp(12), 0, 0, dp(14)));
        chargesLeft.addView(cbig, new LayoutParams(-1, -2));
        chHintTv = Ui.oneLine(Ui.text(c, "", 18, DIM, Ui.REGULAR));
        chargesLeft.addView(chHintTv, Ui.margins(new LayoutParams(-2, -2), 0, dp(2), 0, 0));
        LinearLayout crow = Ui.row(c);
        chCountTv = stat(c, crow, it ? "Ricariche" : "Charges");
        chSplitTv = stat(c, crow, it ? "Casa · fuori" : "Home · away");
        chPer100Tv = stat(c, crow, it ? "Ogni 100 km" : "Per 100 km");
        chargesLeft.addView(crow, Ui.margins(new LayoutParams(-1, -2), 0, dp(18), 0, 0));
        chargesLeft.addView(Ui.spacer(c), Ui.margins(Ui.lpWeight(0, 0, 1), 0, dp(18), 0, 0));
        View cline = new View(c);
        cline.setBackgroundColor(0x1FFFFFFF);
        chargesLeft.addView(cline, new LayoutParams(-1, Math.max(1, dp(1))));
        // casa (prezzo unico, posizione) e wallbox V2C: tre tasti su una riga, con lo stato scritto dentro.
        // 24/11/2026 (utente 12:50, «la voce per la wallbox non la trovo»): erano tre righe, ma la scheda vera è alta
        // 453 px e la seconda e la terza (posizione di casa e wallbox) restavano tagliate fuori sotto il bordo.
        LinearLayout brow = Ui.row(c);
        priceTv = smallButton(c, "", v -> askHomePrice());
        homeTv = smallButton(c, "", v -> askHome());
        wbTv = smallButton(c, "", v -> askWallbox());
        for (TextView b : new TextView[]{priceTv, homeTv, wbTv}) {
            b.setTextSize(18);
            b.setPadding(dp(12), 0, dp(12), 0);
            brow.addView(b, Ui.margins(Ui.lpWeight(0, dp(48), 1), 0, 0, b == wbTv ? 0 : dp(8), 0));
        }
        chargesLeft.addView(brow, Ui.margins(new LayoutParams(-1, -2), 0, dp(14), 0, 0));
        chargesLeft.setVisibility(GONE);
        left.addView(chargesLeft, new LayoutParams(-1, 0, 1f));
        addView(left, Ui.lpWeight(0, -1, 9f));

        // ---- destra: grafico
        right = Ui.column(c);
        right.setBackground(NewHomeView.glass(c, 30));
        right.setPadding(dp(36), dp(28), dp(36), dp(24));
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        titleTv = Ui.oneLine(Ui.text(c, "", 26, WHITE, Ui.MEDIUM));
        head.addView(titleTv, Ui.lpWeight(0, -2, 1));
        // 02/12/2026 (l'utente, «Riepilogo viaggi»): tasto «Viaggi» per lo Storico viaggi (TripsView, aperto da EnergyScreen)
        if (!chargesOnly) {
            // 11/12/2026 (l'utente): sezione «Clima remoto» prima di «Viaggi» (apre la tabella dei precondizionamenti)
            TextView climate = Ui.oneLine(Ui.text(c, it ? "Clima remoto" : "Remote climate", 20, WHITE, Ui.REGULAR));
            climate.setGravity(Gravity.CENTER);
            climate.setPadding(dp(22), 0, dp(22), 0);
            climate.setBackground(NewHomeView.pressChip(c, 0x2EFFFFFF, 22, t));
            climate.setClickable(true);
            climate.setOnClickListener(v -> { if (onClimate != null) onClimate.run(); });
            head.addView(climate, Ui.margins(new LayoutParams(-2, dp(44)), 0, 0, dp(10), 0));
            TextView trips = Ui.oneLine(Ui.text(c, it ? "Viaggi" : "Trips", 20, WHITE, Ui.REGULAR));
            trips.setGravity(Gravity.CENTER);
            trips.setPadding(dp(22), 0, dp(22), 0);
            trips.setBackground(NewHomeView.pressChip(c, 0x2EFFFFFF, 22, t));
            trips.setClickable(true);
            trips.setOnClickListener(v -> { if (onTrips != null) onTrips.run(); });
            head.addView(trips, Ui.margins(new LayoutParams(-2, dp(44)), 0, 0, dp(10), 0));
        }
        // 24/11/2026 (utente 12:30): «Solo guida», senza l'energia consumata con la marcia in P
        driveTv = Ui.oneLine(Ui.text(c, it ? "Solo guida" : "Driving only", 20, SUB, Ui.REGULAR));
        driveTv.setGravity(Gravity.CENTER);
        driveTv.setPadding(dp(22), 0, dp(22), 0);
        driveTv.setClickable(true);
        driveTv.setOnClickListener(v -> {
            EnergyMonitor.setDriveOnly(!EnergyMonitor.driveOnly());
            if (EnergyMonitor.driveOnly() && confirmRoot != null)
                Confirm.toast(confirmRoot, t, it ? "Solo guida: senza i consumi in P (da questa versione in poi)" : "Driving only: without consumption in P (from this version on)");
            update();
        });
        head.addView(driveTv, Ui.margins(new LayoutParams(-2, dp(44)), 0, 0, dp(10), 0));
        TextView clr = Ui.oneLine(Ui.text(c, it ? "Azzera" : "Reset", 20, SUB, Ui.REGULAR));
        clr.setGravity(Gravity.CENTER);
        clr.setPadding(dp(22), 0, dp(22), 0);
        clr.setBackground(NewHomeView.pressChip(c, 0x2EFFFFFF, 22, t));
        clr.setClickable(true);
        clr.setOnClickListener(v -> askReset());
        head.addView(clr, new LayoutParams(-2, dp(44)));
        right.addView(head);
        right.addView(splitBox, Ui.margins(new LayoutParams(-1, -2), 0, dp(16), 0, 0));
        remoteTv = Ui.oneLine(Ui.text(c, "", 16, DIM, Ui.REGULAR));
        remoteRow = Ui.row(c);
        remoteRow.setGravity(Gravity.CENTER_VERTICAL);
        remoteRow.addView(remoteTv, Ui.lpWeight(0, -2, 1));
        remoteRow.setVisibility(GONE);
        right.addView(remoteRow, Ui.margins(new LayoutParams(-1, -2), 0, dp(8), 0, 0));
        FrameLayout cf = new FrameLayout(c);
        chart = new Chart(c);
        cf.addView(chart, new FrameLayout.LayoutParams(-1, -1));
        emptyTv = Ui.text(c, "", 22, DIM, Ui.REGULAR);
        emptyTv.setGravity(Gravity.CENTER);
        cf.addView(emptyTv, new FrameLayout.LayoutParams(-1, -1));
        right.addView(cf, Ui.margins(new LayoutParams(-1, 0, 1f), 0, dp(14), 0, 0));
        addView(right, Ui.margins(Ui.lpWeight(0, -1, 13f), dp(20), 0, 0, 0));

        // ---- voce «Ricariche», a destra: elenco del mese
        chargesRight = Ui.column(c);
        chargesRight.setBackground(NewHomeView.glass(c, 30));
        chargesRight.setPadding(dp(36), dp(28), dp(36), dp(24));
        listTitleTv = Ui.oneLine(Ui.text(c, "", 26, WHITE, Ui.MEDIUM));
        chargesRight.addView(listTitleTv, new LayoutParams(-1, dp(44)));
        // intestazione delle colonne (stesse proporzioni delle righe)
        LinearLayout hdr = Ui.row(c);
        String[] hn = {it ? "Giorno e ore" : "Day and time", it ? "Batteria" : "Battery", it ? "Energia" : "Energy",
                it ? "Costo" : "Cost"};
        for (int i = 0; i < hn.length; i++) hdr.addView(Ui.oneLine(Ui.text(c, hn[i], 15, DIM, Ui.REGULAR)), Ui.lpWeight(0, -2, COLS[i]));
        chargesRight.addView(hdr, Ui.margins(new LayoutParams(-1, -2), 0, dp(8), 0, 0));
        FrameLayout lf = new FrameLayout(c);
        android.widget.ScrollView sv = new android.widget.ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(OVER_SCROLL_NEVER);
        chargesList = Ui.column(c);
        sv.addView(chargesList, new FrameLayout.LayoutParams(-1, -2));
        lf.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        listEmptyTv = Ui.text(c, "", 22, DIM, Ui.REGULAR);
        listEmptyTv.setGravity(Gravity.CENTER);
        lf.addView(listEmptyTv, new FrameLayout.LayoutParams(-1, -1));
        chargesRight.addView(lf, Ui.margins(new LayoutParams(-1, 0, 1f), 0, dp(10), 0, 0));
        chargesRight.setVisibility(GONE);
        addView(chargesRight, Ui.margins(Ui.lpWeight(0, -1, 13f), dp(20), 0, 0, 0));
        update();
    }

    private TextView stat(Context c, LinearLayout row, String label) {
        LinearLayout col = Ui.column(c);
        col.addView(Ui.oneLine(Ui.text(c, label, 16, DIM, Ui.REGULAR)));
        TextView v = Ui.oneLine(Ui.text(c, "—", 27, WHITE, Ui.MEDIUM));
        col.addView(v);
        row.addView(col, Ui.lpWeight(0, -2, 1));
        return v;
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    private static String f1(float v) { return String.format(L.locale(), "%.1f", v); }

    private void askReset() {
        if (confirmRoot == null) return;
        boolean it = L.it();
        final int pr = period;
        boolean trip = pr == EnergyMonitor.P_TRIP_A || pr == EnergyMonitor.P_TRIP_B;
        String tn = pr == EnergyMonitor.P_TRIP_A ? "Trip A" : "Trip B";
        String nm = pr == EnergyMonitor.P_CHARGE ? (it ? "dall'ultima ricarica" : "since the last charge")
                : pr == EnergyMonitor.P_START ? (it ? "dall'accensione" : "of this drive")
                : pr == EnergyMonitor.P_YEAR ? (it ? "degli ultimi 12 mesi" : "of the last 12 months") : (it ? "del " : "of ") + tn;
        Confirm.show(confirmRoot, t, trip ? (it ? "Azzerare il " + tn + "?" : "Reset " + tn + "?") : (it ? "Azzerare i consumi?" : "Reset consumption?"),
                (it ? "Si cancellano i dati " + nm + " e il loro grafico." : "This erases the data " + nm + " and its chart.")
                        + (trip ? (it ? " Ricomincia a contare da adesso; l'altro trip non cambia." : " It starts counting again from now; the other trip does not change.") : ""),
                L.s(R.string.btn_cancel), it ? "Azzera" : "Reset", () -> { EnergyMonitor.reset(pr); postDelayed(this::update, 1500); });
    }

    /** «Dal 12 nov alle 08:30 · 2 h 15 min di guida · 48 km/h di media» per il trip */
    private static String tripText(int period) {
        boolean it = L.it();
        StringBuilder b = new StringBuilder();
        long since = EnergyMonitor.tripSince(period), ms = EnergyMonitor.tripDriveMs(period);
        if (since > 0) b.append(new java.text.SimpleDateFormat(it ? "'Dal' d MMM 'alle' HH:mm" : "'Since' d MMM, HH:mm", L.locale()).format(new java.util.Date(since)));
        long min = ms / 60_000L;
        if (min >= 1) {
            if (b.length() > 0) b.append(" · ");
            b.append(min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min + " min").append(it ? " di guida" : " driving");
            float km = EnergyMonitor.totals(period).km;
            if (km >= 1f) b.append(" · ").append(Math.round(km / (ms / 3_600_000f))).append(it ? " km/h di media" : " km/h average");
        }
        return b.toString();
    }

    void update() {
        boolean it = L.it();
        boolean trip = period == EnergyMonitor.P_TRIP_A || period == EnergyMonitor.P_TRIP_B;
        for (int i = 0; i < 5; i++) {
            boolean on = i == CHIP_TRIP ? trip : CHIP_PERIOD[i] == period;
            // 24/11/2026 (utente 23:32): spigoli meno arrotondati (raggio 14 invece di 26, che era mezza altezza)
            chip[i].setBackground(on ? Ui.round(CHIP_ON, dp(CHIP_RADIUS)) : Ui.pressable(getContext(), 0x2EFFFFFF, CHIP_RADIUS, t));
            chip[i].setTextColor(on ? WHITE : SUB);
        }
        for (int k = 0; k < 2; k++) {
            boolean on = period == (k == 0 ? EnergyMonitor.P_TRIP_A : EnergyMonitor.P_TRIP_B);
            tripChip[k].setBackground(on ? Ui.round(0x332F7BFF, dp(23)) : Ui.pressable(getContext(), 0x1AFFFFFF, 23, t));
            tripChip[k].setTextColor(on ? 0xFF8FB8FF : SUB);
        }
        boolean ch = period == P_CHARGES;
        boolean dOn = EnergyMonitor.driveOnly();
        driveTv.setBackground(dOn ? Ui.round(0x332F7BFF, dp(22)) : NewHomeView.pressChip(getContext(), 0x2EFFFFFF, 22, t));
        driveTv.setTextColor(dOn ? 0xFF8FB8FF : SUB);
        for (View v : consumiLeft) v.setVisibility(ch ? GONE : VISIBLE);
        tripRow.setVisibility(trip ? VISIBLE : GONE);
        // 24/11/2026: nella scheda vera (453 px) con la riga Trip A / B la barra della potenza restava tagliata sotto
        if (!ch) for (View v : powerViews) v.setVisibility(trip ? GONE : VISIBLE);
        chargesLeft.setVisibility(ch ? VISIBLE : GONE);
        right.setVisibility(ch ? GONE : VISIBLE);
        chargesRight.setVisibility(ch ? VISIBLE : GONE);
        if (ch) { updateCharges(); return; }
        builtMonth = -1;   // all'uscita dalla voce: la prossima volta l'elenco si rifà
        EnergyMonitor.Totals tt = EnergyMonitor.totals(period);
        float p100 = tt.per100();
        bigTv.setText(Float.isNaN(p100) ? "—" : f1(p100));
        String since = "";
        long cs = EnergyMonitor.chargeSince();
        if (period == EnergyMonitor.P_CHARGE && cs > 0)   // da quando conta: non sempre è una ricarica vista (es. azzeramento)
            since = new java.text.SimpleDateFormat(it ? "'Dal' d MMM 'alle' HH:mm" : "'Since' d MMM, HH:mm", L.locale()).format(new java.util.Date(cs));
        if (trip) since = tripText(period);
        String need = Float.isNaN(p100) ? (it ? "Si calcola dopo 1 km di strada" : "Calculated after 1 km of driving") : "";
        hintTv.setText(since.isEmpty() ? need : need.isEmpty() ? since : since + " · " + need);
        kmTv.setText(String.format(L.locale(), tt.km < 100f ? "%.1f km" : "%.0f km", tt.km));
        netTv.setText(f1(tt.net()) + " kWh");
        outTv.setText(f1((float) tt.out) + " kWh");
        regenTv.setText(f1((float) tt.regen) + " kWh");
        if (tt.out < 0.05) {
            splitBox.setVisibility(GONE);
        } else {
            float tot = (float) tt.out, drv = tt.drive(), cl = (float) tt.clim, ac = (float) tt.acc, ht = (float) tt.heat;
            splitBar.set(new float[]{drv / tot, cl / tot, ac / tot, ht / tot});
            splitDrive.setText(legend(SplitBar.COLORS[0], it ? "Guida" : "Driving", drv, tot, true)
                    .append(legend(SplitBar.COLORS[1], it ? "Clima" : "Climate", cl, tot, false)));
            android.text.SpannableStringBuilder l2 = legend(SplitBar.COLORS[2], it ? "Accessori" : "Accessories", ac, tot, true);
            if (ht >= 0.05f) l2.append(legend(SplitBar.COLORS[3], it ? "Risc. batteria" : "Battery heating", ht, tot, false));
            splitAcc.setText(l2);
            float share = EnergyMonitor.accShare(period);
            splitCar.setText(Float.isNaN(share) ? (it ? "Stima del launcher" : "Launcher estimate")
                    : (it ? "Stima del launcher · secondo l'auto clima e accessori " : "Launcher estimate · car says climate & accessories ")
                    + Math.round(share * 100f) + "%");
            splitBox.setVisibility(VISIBLE);
        }
        showRemote(it);
        float pk = EnergyMonitor.powerKw();
        if (Float.isNaN(pk)) {
            powerTv.setText("—");
            powerTv.setTextColor(WHITE);
        } else {
            // colore come la barra: verde recupero, blu consumo (bianco quasi a zero)
            powerTv.setText(pk < -0.05f ? "− " + f1(-pk) + " kW" : f1(Math.max(0f, pk)) + " kW");
            powerTv.setTextColor(pk < -0.05f ? GREEN : pk > 0.05f ? BLUE : WHITE);
        }
        bar.set(pk);
        titleTv.setText(period == EnergyMonitor.P_YEAR ? (it ? "Consumo per mese" : "Consumption by month")
                : (it ? "Consumo per chilometro" : "Consumption per km")
                // 24/11/2026: un trip lungo ha più km di quanti ne tiene il grafico (gli ultimi 120)
                + (trip && tt.km > EnergyMonitor.CURVE_KM ? (it ? " · ultimi " : " · last ") + EnergyMonitor.CURVE_KM + " km" : ""));
        float[] pts = EnergyMonitor.curve(period);
        chart.set(pts, period == EnergyMonitor.P_YEAR ? EnergyMonitor.monthLabels() : null, p100, period == EnergyMonitor.P_YEAR);
        chart.setAlt(EnergyMonitor.altitudes(period));   // 16/11/2026: profilo dell'altitudine (non per i 12 mesi)
        boolean any = false;
        for (float v : pts) if (!Float.isNaN(v)) any = true;
        emptyTv.setText(any ? "" : EnergyMonitor.source().isEmpty()
                ? (it ? "L'auto non fornisce ancora tensione e corrente della batteria: il grafico resta vuoto." : "The car does not give battery voltage and current yet: the chart stays empty.")
                : (it ? "Il grafico si riempie mentre guidi." : "The chart fills as you drive."));
    }

    // ---- voce «Ricariche»

    private TextView arrow(Context c, String s, OnClickListener l) {
        TextView a = Ui.oneLine(Ui.text(c, s, 44, WHITE, Ui.MEDIUM));
        a.setGravity(Gravity.CENTER);
        a.setBackground(Ui.pressable(c, 0x2EFFFFFF, 28, t));
        a.setClickable(true);
        a.setOnClickListener(l);
        return a;
    }

    /** mese più vecchio da mostrare: quello della prima ricarica (o il mese attuale) */
    private int firstMonth(int now) {
        List<ChargeHistory.Entry> all = ChargeHistory.all();
        return all.isEmpty() ? now : Math.min(now, all.get(all.size() - 1).month());
    }

    private void stepMonth(int d) {
        int now = ChargeHistory.monthOf(System.currentTimeMillis());
        shownMonth = Math.max(firstMonth(now), Math.min(now, (shownMonth < 0 ? now : shownMonth) + d));
        update();
    }

    private String monthName(int ym, boolean withYear) {
        java.util.Calendar k = java.util.Calendar.getInstance();
        k.clear();
        k.set(ym / 12, ym % 12, 1);
        String m = new java.text.SimpleDateFormat(withYear ? "LLLL yyyy" : "LLLL", L.locale()).format(k.getTime());
        return m.isEmpty() ? m : Character.toUpperCase(m.charAt(0)) + m.substring(1);
    }

    private static String euro(float v) {
        return Float.isNaN(v) ? "—" : String.format(L.locale(), "%.2f €", v);
    }

    private static String price(float p) {
        return p > 0f ? String.format(L.locale(), "%.2f €", p) : "—";
    }

    private void updateCharges() {
        boolean it = L.it();
        int now = ChargeHistory.monthOf(System.currentTimeMillis());
        if (shownMonth < 0 || shownMonth > now) shownMonth = now;
        int first = firstMonth(now);
        prevTv.setAlpha(shownMonth > first ? 1f : 0.25f);
        prevTv.setEnabled(shownMonth > first);
        nextTv.setAlpha(shownMonth < now ? 1f : 0.25f);
        nextTv.setEnabled(shownMonth < now);
        monthTv.setText(monthName(shownMonth, true));
        List<ChargeHistory.Entry> list = ChargeHistory.month(shownMonth);
        float kwh = 0f, cost = 0f, pct = 0f;
        int home = 0, fast = 0;
        int known = 0;
        int pctN = 0;
        for (ChargeHistory.Entry e : list) {
            kwh += e.billedKwh();
            if (!Float.isNaN(e.socFrom) && !Float.isNaN(e.socTo)) { pct += Math.max(0f, e.socTo - e.socFrom); pctN++; }   // dalla wallbox: % non nota
            if (e.home()) home++; else fast++;
            float c = e.cost();
            if (!Float.isNaN(c)) { cost += c; known++; }
        }
        boolean costKnown = !list.isEmpty() && known == list.size();
        chBigTv.setText(list.isEmpty() ? "0" : f1(kwh));
        chHintTv.setText(list.isEmpty() ? (it ? "Nessuna ricarica in questo mese" : "No charges this month")
                : (it ? "In media " : "On average ") + f1(kwh / list.size()) + (it ? " kWh a ricarica (" : " kWh per charge (")
                + (pctN == 0 ? "—" : String.valueOf(Math.round(pct / pctN))) + (it ? " % di batteria)" : " % of battery)"));
        chCountTv.setText(String.valueOf(list.size()));
        chSplitTv.setText(home + " · " + fast);
        // ricariche senza prezzo: il costo noto più «+ ?» (per esempio una rapida a cui manca ancora il prezzo)
        chCostTv.setText(known == 0 ? "—" : costKnown ? euro(cost) : euro(cost) + " + ?");
        float km = EnergyMonitor.monthKm(shownMonth);
        chPer100Tv.setText(costKnown && !Float.isNaN(km) && km >= 20f ? euro(cost * 100f / km) : "—");
        float ph = ChargeHistory.priceHome();
        // tasti con lo stato dentro (il dettaglio è nella finestra che aprono)
        priceTv.setText(ph <= 0f ? (it ? "Prezzo casa ?" : "Home price ?") : (it ? "Casa " : "Home ") + price(ph));
        priceTv.setTextColor(ph <= 0f ? ORANGE : SUB);
        homeTv.setText(ChargeHistory.homePos() == null ? (it ? "Posizione casa ?" : "Home location ?")
                : ChargeHistory.homeManual() ? (it ? "Casa: a mano" : "Home: by hand") : (it ? "Casa: automatica" : "Home: automatic"));
        wbTv.setText(wallboxLabel());
        wbTv.setTextColor((V2cSync.linked(getContext()) || DazeSync.linked(getContext())) && !wallboxError() ? 0xFF8FB8FF : SUB);
        // con la wallbox collegata, si legge da sola guardando le ricariche (al più ogni mezz'ora)
        if (DazeSync.linked(getContext())) DazeSync.sync(getContext(), false, () -> post(() -> { builtVersion = -1; update(); }));
        else V2cSync.sync(getContext(), false, () -> post(() -> { builtVersion = -1; update(); }));
        // elenco: si rifà solo se cambia il mese o lo storico (non a ogni secondo)
        int ver = ChargeHistory.version();
        if (builtMonth == shownMonth && builtVersion == ver) return;
        builtMonth = shownMonth;
        builtVersion = ver;
        String month = monthName(shownMonth, false);
        listTitleTv.setText(it ? "Ricariche di " + month.toLowerCase(L.locale()) : "Charges in " + month);
        chargesList.removeAllViews();
        for (int i = 0; i < list.size(); i++) chargesList.addView(chargeRow(list.get(i), i > 0), new LayoutParams(-1, -2));
        listEmptyTv.setText(list.isEmpty() ? (it ? "Nessuna ricarica in questo mese.\nLe ricariche fatte ad auto spenta si vedono alla riaccensione."
                : "No charges this month.\nCharges done with the car off show up when it is switched on again.") : "");
    }

    /** una ricarica: giorno e ore · batteria da → a · kWh e durata · costo e tipo */
    private View chargeRow(ChargeHistory.Entry e, boolean line) {
        Context c = getContext();
        boolean it = L.it();
        LinearLayout box = Ui.column(c);
        if (line) {
            View l = new View(c);
            l.setBackgroundColor(0x1FFFFFFF);
            box.addView(l, new LayoutParams(-1, Math.max(1, dp(1))));
        }
        LinearLayout r = Ui.row(c);
        r.setPadding(0, dp(12), 0, dp(12));
        java.util.Calendar a = java.util.Calendar.getInstance(), b = java.util.Calendar.getInstance();
        a.setTimeInMillis(e.start);
        b.setTimeInMillis(e.end);
        boolean sameDay = a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
                && a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR);
        java.text.SimpleDateFormat dm = new java.text.SimpleDateFormat("d MMM", L.locale()), hm = new java.text.SimpleDateFormat("HH:mm", L.locale());
        String day = sameDay ? dm.format(b.getTime()) : a.get(java.util.Calendar.MONTH) == b.get(java.util.Calendar.MONTH)
                ? a.get(java.util.Calendar.DAY_OF_MONTH) + "–" + dm.format(b.getTime()) : dm.format(a.getTime()) + " – " + dm.format(b.getTime());
        r.addView(cell(c, day, hm.format(a.getTime()) + " → " + hm.format(b.getTime()), WHITE), Ui.lpWeight(0, -2, COLS[0]));
        boolean socKnown = !Float.isNaN(e.socFrom) && !Float.isNaN(e.socTo);   // dalla wallbox sola: batteria non nota
        r.addView(cell(c, socKnown ? Math.round(e.socFrom) + " → " + Math.round(e.socTo) + " %" : "—", null, WHITE), Ui.lpWeight(0, -2, COLS[1]));
        long dur = e.durationMs();
        String how = dur >= 0 ? (dur >= 3_600_000L ? (dur / 3_600_000L) + " h " + (dur / 60_000L % 60) + " min" : (dur / 60_000L) + " min")
                : e.how == ChargeHistory.OFF ? (it ? "ad auto spenta" : "car switched off") : (it ? "vista in parte" : "partly seen");
        // 24/11/2026: misurata dalla wallbox V2C (kWh della wallbox); solo dalla wallbox se l'auto non l'ha vista
        if (e.how == ChargeHistory.WALLBOX) how = it ? "dalla wallbox" : "from the wallbox";
        else if (e.fromWallbox()) how = how + (DazeSync.linked(getContext()) ? " · Daze" : " · V2C");
        // 23/11/2026 (utente 20:36): potenza media solo per le ricariche rapide (DC), accanto alla durata
        // 23/12/2026 (l'utente): con i kWh erogati scritti a mano, al suo posto quelli entrati in batteria (insieme non ci stanno;
        // con la wallbox non si sanno)
        if (e.hasManualKwh() && !e.fromWallbox()) how = f1(e.kwh) + (it ? " in batteria · " : " in battery · ") + how;
        else if (e.dc && !Float.isNaN(e.kw)) how = how + " · " + f1(e.kw) + (it ? " kW medi" : " kW average");
        r.addView(cell(c, f1(e.billedKwh()) + " kWh", how, WHITE), Ui.lpWeight(0, -2, COLS[2]));
        // costo: casa col prezzo unico; le altre col prezzo di ciascuna, «Prezzo?» finché non è scritto
        boolean noPrice = !e.home() && Float.isNaN(e.price) && !e.hasManualCost();
        // 23/11/2026 (utente 22:56): fuori casa, se è scritto, l'operatore della colonnina al posto di «Rapida» / «Fuori casa»
        String type = e.home() ? (it ? "Casa" : "Home") : !e.operator.isEmpty() ? e.operator
                : e.dc ? (it ? "Rapida" : "Fast") : (it ? "Fuori casa" : "Away");
        // 24/11/2026: prezzo 0 fuori casa = gratis (Lidl)
        if (!e.home() && !noPrice && !e.free() && !Float.isNaN(e.price) && !e.hasManualCost())
            type += " · " + String.format(L.locale(), "%.2f", e.price) + " €/kWh";
        String top = noPrice ? (it ? "Prezzo?" : "Price?") : e.free() ? (it ? "Gratis" : "Free") : euro(e.cost());
        LinearLayout last = (LinearLayout) cell(c, top, type, noPrice ? ORANGE : WHITE);
        ((TextView) last.getChildAt(1)).setTextColor(e.home() ? BLUE : e.dc ? ORANGE : GREEN);
        // 23/11/2026 (utente 23:05): pallino col colore dell'operatore (come nella scelta, non il logo vero) accanto al nome
        if (!e.home() && !e.operator.isEmpty()) OperatorBadge.attach((TextView) last.getChildAt(1), e.operator, Ui.tp(c, 13), dp(7), false);
        r.addView(last, Ui.lpWeight(0, -2, COLS[3]));
        box.addView(r);
        // 23/11/2026 (utente): ogni ricarica si tocca per sceglierla «A casa» o «Fuori casa» e per il prezzo fuori casa
        box.setBackground(Ui.pressable(c, 0x00FFFFFF, 14, t));
        box.setClickable(true);
        box.setOnClickListener(v -> askWhere(e));
        return box;
    }

    private View cell(Context c, String top, String sub, int color) {
        LinearLayout col = Ui.column(c);
        col.addView(Ui.oneLine(Ui.text(c, top, 23, color, Ui.MEDIUM)));
        if (sub != null) col.addView(Ui.oneLine(Ui.text(c, sub, 16, DIM, Ui.REGULAR)));
        return col;
    }

    /** euro scritti a mano (virgola o punto, «€» facoltativo); vuoto = 0; -1 se non è un numero */
    private static float parseEuro(String text) {
        String s = text.trim().replace(',', '.').replace("€", "").trim();
        if (s.isEmpty()) return 0f;
        try { return Float.parseFloat(s); } catch (NumberFormatException e) { return -1f; }
    }

    /** ultimo esito della wallbox: un errore (chiave, rete, limite…) */
    private boolean wallboxError() {
        if (DazeSync.linked(getContext()) || (!V2cSync.linked(getContext()) && DazeSync.failed(getContext()))) return DazeSync.failed(getContext());
        String r = V2cSync.result(getContext());
        return r.startsWith("Errore") || r.startsWith("Chiave") || r.startsWith("V2C") || r.startsWith("Troppe") || r.startsWith("Nessuna");
    }

    /** testo del tasto: «Wallbox V2C», «V2C · 14 ✓», «V2C …» mentre legge, «V2C: errore» */
    private String wallboxLabel() {
        boolean it = L.it();
        Context c = getContext();
        if (DazeSync.linked(c)) {
            if (DazeSync.busy()) return "Daze …";
            if (wallboxError()) return it ? "Daze: errore" : "Daze: error";
            return "Daze · " + ChargeHistory.wallboxCount() + " ✓";
        }
        if (!V2cSync.linked(c)) return DazeSync.failed(c) ? (it ? "Daze: errore" : "Daze: error") : "Wallbox";
        if (V2cSync.busy()) return "V2C …";
        if (wallboxError()) return it ? "V2C: errore" : "V2C: error";
        return "V2C · " + ChargeHistory.wallboxCount() + " ✓";
    }

    /** «Wallbox V2C: 15 ricariche abbinate · oggi 08:10» o lo stato (nella finestra della wallbox) */
    private String wallboxText() {
        boolean it = L.it();
        Context c = getContext();
        if (DazeSync.linked(c)) {
            if (DazeSync.busy()) return it ? "Wallbox Daze: leggo le sessioni…" : "Daze wallbox: reading sessions…";
            long dl = DazeSync.last(c);
            if (dl <= 0) return it ? "Wallbox Daze: collegata" : "Daze wallbox: linked";
            int dn = ChargeHistory.wallboxCount();
            return (it ? "Wallbox Daze: " : "Daze wallbox: ") + (DazeSync.failed(c) ? DazeSync.result(c)
                    : dn + (it ? (dn == 1 ? " ricarica abbinata" : " ricariche abbinate") : " charges matched"))
                    + " · " + new java.text.SimpleDateFormat("d MMM HH:mm", L.locale()).format(new java.util.Date(dl));
        }
        if (!V2cSync.linked(c)) return it ? "Wallbox: non collegata" : "Wallbox: not linked";
        if (V2cSync.busy()) return it ? "Wallbox V2C: leggo le sessioni…" : "V2C wallbox: reading sessions…";
        long last = V2cSync.last(c);
        String r = V2cSync.result(c);
        if (last <= 0) return it ? "Wallbox V2C: collegata" : "V2C wallbox: linked";
        String when = new java.text.SimpleDateFormat("d MMM HH:mm", L.locale()).format(new java.util.Date(last));
        int n = ChargeHistory.wallboxCount();
        return (it ? "Wallbox V2C: " : "V2C wallbox: ") + (r.startsWith("Errore") || r.startsWith("Chiave") || r.startsWith("V2C") || r.startsWith("Troppe") || r.startsWith("Nessuna")
                ? r : n + (it ? (n == 1 ? " ricarica abbinata" : " ricariche abbinate") : " charges matched")) + " · " + when;
    }

    /**
     * 24/11/2026 (utente 09:21): collegare la wallbox V2C. Senza chiave: la si scrive (v2c.cloud › API). Con la
     * chiave: sincronizza adesso, cambia la chiave o scollega.
     */
    private void askWallbox() {
        if (confirmRoot == null) return;
        boolean it = L.it();
        Context c = getContext();
        if (DazeSync.linked(c)) { askDaze(); return; }
        if (!V2cSync.linked(c)) {
            Confirm.pick(confirmRoot, t, it ? "Quale wallbox?" : "Which wallbox?",
                    (it ? "V2C si collega con una chiave API ufficiale. Daze usa un accesso non ufficiale al suo cloud: può smettere di funzionare se Daze lo cambia."
                            : "V2C links with an official API key. Daze uses an unofficial login to its cloud: it may stop working if Daze changes it.")
                            + (DazeSync.failed(c) ? "\n" + DazeSync.result(c) : ""),
                    new String[]{"V2C", "Daze (Dazebox)"}, -1, L.s(R.string.btn_cancel), i -> {
                        if (i == 0) postDelayed(this::writeWallboxKey, 350);
                        if (i == 1) postDelayed(this::writeDazeEmail, 350);
                    });
            return;
        }
        String name = V2cSync.deviceName(c);
        String[] opt = {it ? "Sincronizza adesso" : "Sync now", it ? "Cambia la chiave" : "Change the key", it ? "Scollega la wallbox" : "Unlink the wallbox"};
        Confirm.pick(confirmRoot, t, "Wallbox V2C" + (name.isEmpty() ? "" : " · " + name),
                (it ? "Le sessioni della wallbox si abbinano da sole alle ricariche dell'auto: kWh e costo sono quelli misurati dalla wallbox. "
                        + "Le sessioni che l'auto non ha visto diventano ricariche di casa. Ultimo esito: "
                        : "Wallbox sessions are matched to the car's charges: kWh and cost come from the wallbox. "
                        + "Sessions the car did not see become home charges. Last result: ")
                        + (V2cSync.result(c).isEmpty() ? "—" : V2cSync.result(c)) + "\n" + wallboxText(),
                opt, -1, L.s(R.string.btn_cancel), i -> {
                    if (i == 0) {
                        V2cSync.sync(c, true, () -> post(() -> { builtVersion = -1; update(); }));
                        Confirm.toast(confirmRoot, t, it ? "Leggo le sessioni della wallbox…" : "Reading wallbox sessions…");
                    }
                    if (i == 1) postDelayed(this::writeWallboxKey, 350);
                    if (i == 2) postDelayed(this::askUnlink, 350);
                    update();
                });
    }

    /** wallbox Daze già collegata: sincronizza adesso, o scollega */
    private void askDaze() {
        if (confirmRoot == null) return;
        boolean it = L.it();
        Context c = getContext();
        String name = DazeSync.siteName(c);
        String[] opt = {it ? "Sincronizza adesso" : "Sync now", it ? "Scollega la wallbox" : "Unlink the wallbox"};
        Confirm.pick(confirmRoot, t, "Wallbox Daze" + (name.isEmpty() ? "" : " · " + name),
                (it ? "Accesso non ufficiale al cloud di Daze. Le sessioni si abbinano da sole alle ricariche dell'auto: kWh e costo sono quelli della wallbox. Ultimo esito: "
                        : "Unofficial access to the Daze cloud. Sessions are matched to the car's charges: kWh and cost come from the wallbox. Last result: ")
                        + (DazeSync.result(c).isEmpty() ? "—" : DazeSync.result(c)) + "\n" + wallboxText(),
                opt, -1, L.s(R.string.btn_cancel), i -> {
                    if (i == 0) {
                        DazeSync.sync(c, true, () -> post(() -> { builtVersion = -1; update(); }));
                        Confirm.toast(confirmRoot, t, it ? "Leggo le sessioni della wallbox…" : "Reading wallbox sessions…");
                    }
                    if (i == 1) postDelayed(() -> Confirm.show(confirmRoot, t, it ? "Scollegare la wallbox?" : "Unlink the wallbox?",
                            it ? "L'accesso si cancella dall'auto. Le ricariche già abbinate restano con i numeri della wallbox."
                                    : "The login is deleted from the car. Charges already matched keep the wallbox numbers.",
                            L.s(R.string.btn_cancel), it ? "Scollega" : "Unlink", () -> { DazeSync.unlink(getContext()); update(); }), 350);
                    update();
                });
    }

    /** collegare Daze, passo 1: email dell'account Daze (la stessa dell'app Daze) */
    private void writeDazeEmail() {
        if (confirmRoot == null) return;
        boolean it = L.it();
        Confirm.input(confirmRoot, t, it ? "Account Daze: email" : "Daze account: email",
                it ? "L'email con cui accedi all'app Daze. Non vale l'accesso con Google. Resta solo sull'auto."
                        : "The email you use in the Daze app. Google sign-in does not work. It stays on the car only.",
                "", "email", L.s(R.string.btn_cancel), it ? "Avanti" : "Next", true, mail -> {
                    if (mail == null || !mail.contains("@")) { Confirm.toast(confirmRoot, t, it ? "Email non valida" : "Invalid email"); return; }
                    postDelayed(() -> writeDazePassword(mail.trim()), 350);
                });
    }

    /** passo 2: la password serve una volta sola e non si salva (si tiene solo il token di accesso) */
    private void writeDazePassword(String mail) {
        if (confirmRoot == null) return;
        boolean it = L.it();
        Context c = getContext();
        Confirm.input(confirmRoot, t, it ? "Account Daze: password" : "Daze account: password",
                it ? "Serve una volta sola e non viene salvata: sull'auto resta solo il token di accesso. Si vede mentre la scrivi."
                        : "Used once and not saved: only the access token stays on the car. It is visible while you type.",
                "", "password", L.s(R.string.btn_cancel), it ? "Collega" : "Link", true, pass -> {
                    if (pass == null || pass.isEmpty()) { Confirm.toast(confirmRoot, t, it ? "Password vuota" : "Empty password"); return; }
                    DazeSync.login(c, mail, pass, () -> post(() -> { builtVersion = -1; update(); }));
                    Confirm.toast(confirmRoot, t, it ? "Accedo a Daze e leggo le sessioni…" : "Signing in to Daze and reading sessions…");
                    update();
                });
    }

    private void writeWallboxKey() {
        if (confirmRoot == null) return;
        boolean it = L.it();
        Context c = getContext();
        Confirm.input(confirmRoot, t, it ? "Chiave della wallbox V2C" : "V2C wallbox key",
                it ? "Su v2c.cloud (dal computer o dal telefono), menu «API»: crea la chiave e scrivila qui. Resta solo sull'auto."
                        : "On v2c.cloud (computer or phone), «API» menu: create the key and type it here. It stays on the car only.",
                "", it ? "Chiave API" : "API key", L.s(R.string.btn_cancel), it ? "Collega" : "Link", text -> {
                    if (text == null || text.trim().length() < 8) { Confirm.toast(confirmRoot, t, it ? "Chiave troppo corta" : "Key too short"); return; }
                    V2cSync.setKey(c, text);
                    V2cSync.sync(c, true, () -> post(() -> { builtVersion = -1; update(); }));
                    Confirm.toast(confirmRoot, t, it ? "Wallbox collegata: leggo le sessioni…" : "Wallbox linked: reading sessions…");
                    update();
                });
    }

    private void askUnlink() {
        if (confirmRoot == null) return;
        boolean it = L.it();
        Confirm.show(confirmRoot, t, it ? "Scollegare la wallbox?" : "Unlink the wallbox?",
                it ? "La chiave si cancella dall'auto. Le ricariche già abbinate restano con i numeri della wallbox."
                        : "The key is deleted from the car. Charges already matched keep the wallbox numbers.",
                L.s(R.string.btn_cancel), it ? "Scollega" : "Unlink", () -> { V2cSync.setKey(getContext(), ""); update(); });
    }

    /** prezzo al kWh di casa, uguale per tutte le ricariche di casa */
    private void askHomePrice() {
        if (confirmRoot == null) return;
        boolean it = L.it();
        float cur = ChargeHistory.priceHome();
        Confirm.input(confirmRoot, t, it ? "Prezzo della ricarica a casa" : "Home charging price",
                it ? "Euro al kWh, per esempio 0,25. Vale per tutte le ricariche a casa." : "Euro per kWh, for example 0.25. Used for all home charges.",
                cur > 0f ? String.format(L.locale(), "%.2f", cur) : "", "0,25", L.s(R.string.btn_cancel), it ? "Salva" : "Save", text -> {
                    float v = parseEuro(text);
                    if (v < 0f || v > 5f) { Confirm.toast(confirmRoot, t, it ? "Prezzo non valido" : "Invalid price"); return; }
                    ChargeHistory.setHomePrice(v);
                    update();
                });
    }

    private TextView smallButton(Context c, String text, OnClickListener l) {
        TextView b = Ui.oneLine(Ui.text(c, text, 20, SUB, Ui.REGULAR));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(22), 0, dp(22), 0);
        b.setBackground(NewHomeView.pressChip(c, 0x2EFFFFFF, 22, t));
        b.setClickable(true);
        b.setOnClickListener(l);
        return b;
    }

    /** posizione di casa: quella attuale dell'auto («Casa qui») o in automatico */
    private void askHome() {
        if (confirmRoot == null) return;
        boolean it = L.it();
        String[] opt = {it ? "Casa qui (dove è adesso l'auto)" : "Home is here (where the car is now)",
                it ? "In automatico" : "Automatic"};
        Confirm.pick(confirmRoot, t, it ? "Posizione di casa" : "Home location",
                it ? "In automatico la casa è il posto con più ricariche lente. Le ricariche lente entro " + ChargeHistory.HOME_RADIUS_M
                        + " m da casa sono di casa, le altre fuori casa." : "Automatically, home is the place with the most slow charges. Slow charges within "
                        + ChargeHistory.HOME_RADIUS_M + " m of home are home charges, the others are away.",
                opt, ChargeHistory.homeManual() ? 0 : 1, L.s(R.string.btn_cancel), i -> {
                    if (i == 0 && !ChargeHistory.setHomeHere())
                        Confirm.toast(confirmRoot, t, it ? "Posizione dell'auto non disponibile" : "Car location not available");
                    if (i == 1) ChargeHistory.setHomeAuto();
                    update();
                });
    }

    /**
     * Una ricarica: «A casa» o «Fuori casa» (con il suo prezzo), di nuovo in automatico, l'operatore della colonnina e il
     * luogo GPS (utente 23/11 22:56). Nel testo: dove è adesso, operatore e luogo salvato.
     */
    private void askWhere(ChargeHistory.Entry e) {
        if (confirmRoot == null) return;
        boolean it = L.it();
        String when = new java.text.SimpleDateFormat(it ? "d MMMM 'alle' HH:mm" : "d MMMM, HH:mm", L.locale()).format(new java.util.Date(e.start));
        String[] opt = {it ? "A casa" : "At home", it ? "Fuori casa: prezzo…" : "Away: price…", it ? "In automatico" : "Automatic",
                e.operator.isEmpty() ? (it ? "Operatore della colonnina…" : "Charging operator…") : (it ? "Operatore: " : "Operator: ") + e.operator,
                e.hasPos() ? (it ? "Luogo: salva di nuovo qui" : "Place: save here again") : (it ? "Luogo: salva la posizione di adesso" : "Place: save the current location"),
                e.hasManualCost() ? (it ? "Costo totale: " : "Total cost: ") + euro(e.manualCost) : (it ? "Costo totale (€)…" : "Total cost (€)…"),
                e.hasManualKwh() ? (it ? "kWh erogati: " : "kWh delivered: ") + f1(e.manualKwh) : (it ? "kWh erogati dalla colonnina…" : "kWh delivered by the charger…")};
        int sel = e.where == ChargeHistory.AT_HOME ? 0 : e.where == ChargeHistory.AWAY ? 1 : 2;
        Confirm.pick(confirmRoot, t, it ? "Ricarica del " + when : "Charge of " + when,
                (it ? "Adesso è " : "Now it is ") + (e.home() ? (it ? "a casa" : "at home") : (it ? "fuori casa" : "away"))
                        + (e.where == ChargeHistory.AUTO ? (it ? " (in automatico)." : " (automatic).") : (it ? " (scelto a mano)." : " (set by hand)."))
                        + (e.dc ? (it ? " Le rapide sono sempre fuori casa, se non scegli tu." : " Fast charges are always away unless you choose.") : "")
                        + "\n" + placeText(e),
                opt, sel, L.s(R.string.btn_cancel), i -> {
                    if (i == 0) ChargeHistory.setWhere(e.start, ChargeHistory.AT_HOME);
                    if (i == 2) ChargeHistory.setWhere(e.start, ChargeHistory.AUTO);
                    if (i == 1) {
                        ChargeHistory.setWhere(e.start, ChargeHistory.AWAY);
                        postDelayed(() -> askChargePrice(e), 350);
                    }
                    if (i == 3) postDelayed(() -> askOperator(e), 350);
                    if (i == 5) postDelayed(() -> askTotalCost(e), 350);
                    if (i == 6) postDelayed(() -> askDeliveredKwh(e), 350);
                    if (i == 4) {
                        if (ChargeHistory.setPosHere(e.start)) Confirm.toast(confirmRoot, t, it ? "Luogo della ricarica salvato" : "Charge place saved");
                        else Confirm.toast(confirmRoot, t, it ? "Posizione dell'auto non disponibile" : "Car location not available");
                    }
                    update();
                }, it ? "Elimina ricarica" : "Delete charge", () -> postDelayed(() -> askDelete(e), 350));
    }

    /** conferma prima di eliminare una ricarica (l'utente, 23/12/2026) */
    private void askDelete(ChargeHistory.Entry e) {
        if (confirmRoot == null) return;
        boolean it = L.it();
        String when = new java.text.SimpleDateFormat(it ? "d MMMM 'alle' HH:mm" : "d MMMM, HH:mm", L.locale()).format(new java.util.Date(e.start));
        String what = f1(e.billedKwh()) + " kWh" + (Float.isNaN(e.cost()) ? "" : ", " + euro(e.cost()));
        Confirm.show(confirmRoot, t, it ? "Eliminare questa ricarica?" : "Delete this charge?",
                (it ? "Ricarica del " + when + ", " + what + ". Sparisce dall'elenco e dai totali del mese e non si può recuperare."
                        : "Charge of " + when + ", " + what + ". It is removed from the list and from the monthly totals and cannot be restored."),
                L.s(R.string.btn_cancel), it ? "Elimina" : "Delete", () -> {
                    ChargeHistory.delete(e.start);
                    update();
                });
    }

    /** «Luogo GPS: 45,72200, 8,69100 · a 12,4 km da casa» oppure «non salvato» */
    private static String placeText(ChargeHistory.Entry e) {
        boolean it = L.it();
        if (!e.hasPos()) return it ? "Luogo GPS: non salvato." : "GPS place: not saved.";
        String s = (it ? "Luogo GPS: " : "GPS place: ") + String.format(L.locale(), "%.5f, %.5f", e.lat, e.lon);
        double[] h = ChargeHistory.homePos();
        if (h != null) {
            double m = ChargeHistory.distanceM(e.lat, e.lon, h[0], h[1]);
            s += m <= ChargeHistory.HOME_RADIUS_M ? (it ? " · a casa" : " · at home")
                    : " · " + (m < 10_000 ? String.format(L.locale(), "%.1f", m / 1000) : String.valueOf(Math.round(m / 1000)))
                    + (it ? " km da casa" : " km from home");
        }
        return s + ".";
    }

    /**
     * Operatori di ricarica da scegliere senza scriverli (utente 23/11 23:01): prima gli italiani, poi le reti europee,
     * in ordine alfabetico. Lista controllata il 23/11/2026; uno che manca si scrive a mano.
     */
    private static final String[] OPERATORS_IT = {
            "A2A E-Moving", "Atlante", "Be Charge (Plenitude)", "Duferco", "Enel X Way", "Ewiva", "Free To X",
            "Hera", "Ionity", "Iren", "Lidl", "Neogy", "Repower", "Tesla Supercharger"};   // Lidl: 24/11/2026 (utente)
    private static final String[] OPERATORS_EU = {
            "Allego", "Aral pulse", "BP pulse", "Electra", "EnBW", "E.ON Drive", "Fastned", "Iberdrola", "Powerdot",
            "Shell Recharge", "TotalEnergies", "Vattenfall InCharge", "Zunder"};

    /**
     * Operatore della colonnina: in alto quelli già usati (il più usato per primo), poi «scrivilo» e «nessuno», poi la
     * lista pronta degli operatori italiani ed europei.
     */
    private void askOperator(ChargeHistory.Entry e) {
        if (confirmRoot == null) return;
        boolean it = L.it();
        List<String> opt = new ArrayList<>();
        for (String o : ChargeHistory.operators()) if (opt.size() < 6) opt.add(o);
        int used = opt.size();
        final int write = opt.size();
        opt.add(it ? "Un altro: scrivilo…" : "Another one: type it…");
        final int none = opt.size();
        opt.add(it ? "Nessuno" : "None");
        for (String[] group : new String[][]{OPERATORS_IT, OPERATORS_EU})
            for (String o : group) {
                boolean dup = false;
                for (int i = 0; i < used; i++) dup |= opt.get(i).equalsIgnoreCase(o);
                if (!dup) opt.add(o);
            }
        int sel = -1;   // nessun operatore: niente evidenziato, così l'elenco parte dall'inizio (da quelli già usati)
        for (int i = 0; i < opt.size() && !e.operator.isEmpty(); i++)
            if (i != write && i != none && opt.get(i).equalsIgnoreCase(e.operator)) { sel = i; break; }
        Confirm.pick(confirmRoot, t, it ? "Operatore della colonnina" : "Charging operator",
                used > 0 ? (it ? "In alto quelli che hai già usato, poi gli operatori italiani ed europei." : "Your operators on top, then Italian and European operators.")
                        : (it ? "Operatori italiani ed europei. Se manca, scrivilo." : "Italian and European operators. If it is missing, type it."),
                opt.toArray(new String[0]), sel, L.s(R.string.btn_cancel), i -> {
                    if (i == write) postDelayed(() -> writeOperator(e), 350);
                    else if (i == none) ChargeHistory.setOperator(e.start, "");
                    else ChargeHistory.setOperator(e.start, opt.get(i));
                    update();
                });
        // segno di ogni operatore nella lista (solo nel foglio appena aperto, l'ultimo figlio di confirmRoot)
        java.util.Set<String> names = new java.util.HashSet<>(opt);
        names.remove(opt.get(write));
        names.remove(opt.get(none));
        if (confirmRoot.getChildCount() > 0)
            OperatorBadge.decorate(confirmRoot.getChildAt(confirmRoot.getChildCount() - 1), names, Ui.tp(getContext(), 38), dp(16));
    }

    private void writeOperator(ChargeHistory.Entry e) {
        if (confirmRoot == null) return;
        boolean it = L.it();
        String when = new java.text.SimpleDateFormat(it ? "d MMMM 'alle' HH:mm" : "d MMMM, HH:mm", L.locale()).format(new java.util.Date(e.start));
        Confirm.input(confirmRoot, t, it ? "Operatore della colonnina" : "Charging operator",
                (it ? "Ricarica del " + when + ". Per esempio Ionity, Enel X, Free To X, Tesla. Le prossime ricariche nello stesso posto lo prendono da sole."
                        : "Charge of " + when + ". For example Ionity, Enel X, Free To X, Tesla. Next charges at the same place take it automatically."),
                e.operator, "Ionity", L.s(R.string.btn_cancel), it ? "Salva" : "Save", text -> {
                    ChargeHistory.setOperator(e.start, text);
                    update();
                });
    }

    /** prezzo al kWh di una sola ricarica fuori casa (ogni gestore ha il suo); vuoto lo toglie */
    private void askChargePrice(ChargeHistory.Entry e) {
        if (confirmRoot == null) return;
        boolean it = L.it();
        String when = new java.text.SimpleDateFormat(it ? "d MMMM 'alle' HH:mm" : "d MMMM, HH:mm", L.locale()).format(new java.util.Date(e.start));
        Confirm.input(confirmRoot, t, it ? "Prezzo di questa ricarica" : "Price of this charge",
                (it ? "Ricarica del " + when + ", " + f1(e.billedKwh()) + " kWh. Euro al kWh che ti ha chiesto il gestore, per esempio 0,59. Scrivi 0 se era gratis."
                        : "Charge of " + when + ", " + f1(e.billedKwh()) + " kWh. Euro per kWh charged by the operator, for example 0.59. Type 0 if it was free."),
                Float.isNaN(e.price) ? "" : String.format(L.locale(), "%.2f", e.price), "0,59", L.s(R.string.btn_cancel),
                it ? "Salva" : "Save", text -> {
                    // 24/11/2026: vuoto toglie il prezzo, 0 vuol dire gratis
                    if (text == null || text.trim().isEmpty()) { ChargeHistory.setPrice(e.start, Float.NaN); update(); return; }
                    float v = parseEuro(text);
                    if (v < 0f || v > 5f) { Confirm.toast(confirmRoot, t, it ? "Prezzo non valido" : "Invalid price"); return; }
                    ChargeHistory.setPrice(e.start, v);
                    update();
                });
    }

    /**
     * kWh erogati dalla colonnina o dalla wallbox, scritti a mano (l'utente, 23/12/2026): valgono al posto di quelli misurati
     * nell'elenco, nel totale del mese e nel costo kWh × prezzo. Vuoto = di nuovo quelli misurati.
     */
    private void askDeliveredKwh(ChargeHistory.Entry e) {
        if (confirmRoot == null) return;
        boolean it = L.it();
        String when = new java.text.SimpleDateFormat(it ? "d MMMM 'alle' HH:mm" : "d MMMM, HH:mm", L.locale()).format(new java.util.Date(e.start));
        String measured = f1(e.kwh) + (e.fromWallbox() ? (it ? " kWh misurati dalla wallbox" : " kWh measured by the wallbox")
                : (it ? " kWh entrati in batteria" : " kWh into the battery"));
        Confirm.input(confirmRoot, t, it ? "kWh erogati in questa ricarica" : "kWh delivered in this charge",
                it ? "Ricarica del " + when + ", " + measured + ". Scrivi i kWh segnati dalla colonnina o dalla wallbox, per esempio 34,5. Vuoto = di nuovo quelli misurati."
                        : "Charge of " + when + ", " + measured + ". Type the kWh shown by the charger or wallbox, for example 34.5. Empty = back to the measured value.",
                e.hasManualKwh() ? String.format(L.locale(), "%.2f", e.manualKwh) : "", it ? "34,5" : "34.5", L.s(R.string.btn_cancel),
                it ? "Salva" : "Save", text -> {
                    if (text == null || text.trim().isEmpty()) { ChargeHistory.setManualKwh(e.start, Float.NaN); update(); return; }
                    float v = parseEuro(text.toUpperCase(java.util.Locale.ROOT).replace("KWH", ""));
                    if (!(v > 0f && v <= 200f)) { Confirm.toast(confirmRoot, t, it ? "kWh non validi" : "Invalid kWh"); return; }
                    ChargeHistory.setManualKwh(e.start, v);
                    update();
                });
    }

    /**
     * Costo totale di una ricarica scritto a mano (sconti, buoni, dispersione): vale al posto di kWh × prezzo e del costo
     * della wallbox; vuoto lo toglie e torna il calcolo. 14/12/2026 (l'utente, richiesta di un tester).
     */
    private void askTotalCost(ChargeHistory.Entry e) {
        if (confirmRoot == null) return;
        boolean it = L.it();
        String when = new java.text.SimpleDateFormat(it ? "d MMMM 'alle' HH:mm" : "d MMMM, HH:mm", L.locale()).format(new java.util.Date(e.start));
        float calc = e.hasManualCost() ? ChargeHistory.calcCost(e) : e.cost();
        Confirm.input(confirmRoot, t, it ? "Costo totale di questa ricarica" : "Total cost of this charge",
                (it ? "Ricarica del " + when + ", " + f1(e.billedKwh()) + " kWh" + (Float.isNaN(calc) ? "" : ", calcolato " + euro(calc))
                        + ". Scrivi in euro quanto hai speso davvero, per esempio 12,50. Vuoto = di nuovo il calcolo."
                        : "Charge of " + when + ", " + f1(e.billedKwh()) + " kWh" + (Float.isNaN(calc) ? "" : ", calculated " + euro(calc))
                        + ". Type in euro what you really paid, for example 12.50. Empty = back to the calculation."),
                e.hasManualCost() ? String.format(L.locale(), "%.2f", e.manualCost) : "", "12,50", L.s(R.string.btn_cancel),
                it ? "Salva" : "Save", text -> {
                    if (text == null || text.trim().isEmpty()) { ChargeHistory.setManualCost(e.start, Float.NaN); update(); return; }
                    float v = parseEuro(text);
                    if (v < 0f || v > 9999f) { Confirm.toast(confirmRoot, t, it ? "Costo non valido" : "Invalid cost"); return; }
                    ChargeHistory.setManualCost(e.start, v);
                    update();
                });
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(tick);
        post(tick);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int vis) {
        super.onWindowVisibilityChanged(vis);
        removeCallbacks(tick);
        if (vis == VISIBLE && isShown()) post(tick);
    }

    @Override protected void onVisibilityChanged(View changed, int vis) {
        super.onVisibilityChanged(changed, vis);
        removeCallbacks(tick);
        if (vis == VISIBLE && isShown()) period = chargesOnly ? P_CHARGES : EnergyMonitor.P_START;   // riapertura: di nuovo «Dall'accensione»
        if (vis == VISIBLE) post(tick);
    }

    /** «● Nome 1,2 kWh 15%» colorato, per la legenda della barra divisa */
    /**
     * 01/12/2026 (l'utente): riga del clima da remoto, sotto la divisione per utenza. Non entra nei consumi: qui si vede
     * l'ultima accensione (o quella in corso) e il totale di oggi. «≥» quando la radio era spenta per un tratto
     * (si mostra solo quello misurato, niente stime dalla %).
     */
    private void showRemote(boolean it) {
        com.mg4.launcher.svc.RemoteClimate.Session s = com.mg4.launcher.svc.RemoteClimate.last();
        if (s == null) { remoteRow.setVisibility(GONE); return; }
        boolean on = com.mg4.launcher.svc.RemoteClimate.running();
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder("● ");
        b.setSpan(new android.text.style.ForegroundColorSpan(SplitBar.COLORS[1]), 0, b.length(), 0);
        b.append(it ? "Clima da remoto, fuori dai consumi · " : "Remote climate, not in consumption · ");
        java.util.Date d = new java.util.Date(s.start);
        boolean today = android.text.format.DateUtils.isToday(s.start);
        String when = new java.text.SimpleDateFormat(today ? "HH:mm" : (it ? "d MMM HH:mm" : "d MMM, HH:mm"), L.locale()).format(d);
        String kwh = (s.partial && !on ? "≥" : "") + String.format(L.locale(), "%.2f kWh (%.1f%%)", s.kwh,
                com.mg4.launcher.svc.RemoteClimate.percent(s.kwh));
        if (on) b.append(it ? "acceso dalle " : "on since ").append(when).append(", ").append(kwh);
        else b.append(it ? (today ? "ultimo alle " : "ultimo il ") : "last ").append(when).append(", ")
                .append(String.valueOf(s.minutes())).append(" min, ").append(kwh);
        double[] day = com.mg4.launcher.svc.RemoteClimate.today();
        if (day[1] >= 2) b.append(it ? " · oggi " : " · today ").append(String.format(L.locale(), "%.2f kWh (%.1f%%)", day[0],
                com.mg4.launcher.svc.RemoteClimate.percent(day[0])));
        Same.text(remoteTv, b);
        remoteRow.setVisibility(VISIBLE);
    }

    private android.text.SpannableStringBuilder legend(int color, String name, float kwh, float tot, boolean first) {
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(first ? "" : "     ");
        int st = b.length();
        b.append("● ");
        b.setSpan(new android.text.style.ForegroundColorSpan(color), st, b.length(), 0);
        b.append(name).append(' ').append(f1(kwh)).append(" kWh · ").append(String.valueOf(Math.round(kwh * 100f / tot))).append('%');
        return b;
    }

    // ---- barra divisa per utenza: guida (blu), clima (arancio), accessori (grigio), riscaldamento batteria (viola)
    private static final class SplitBar extends View {
        static final int[] COLORS = {BLUE, 0xFFFFB45C, 0xFFB8C2CC, 0xFFB98CFF};
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float[] parts = new float[0];

        SplitBar(Context c) { super(c); }

        void set(float[] shares) { parts = shares; invalidate(); }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), r = h / 2f, gap = Ui.dp(getContext(), 3);
            p.setColor(0x26FFFFFF);
            cv.drawRoundRect(new RectF(0, 0, w, h), r, r, p);
            float x = 0f;
            for (int i = 0; i < parts.length; i++) {
                float len = w * Math.max(0f, parts[i]);
                if (len < 1f) continue;
                p.setColor(COLORS[i]);
                float a = x == 0f ? 0f : x + gap / 2f, b = Math.min(w, x + len);
                if (b - a >= 2f) cv.drawRoundRect(new RectF(a, 0, Math.max(a + h, b - gap / 2f), h), r, r, p);
                x += len;
            }
        }
    }

    // ---- barra della potenza: zero al centro, recupero a sinistra (verde), consumo a destra (blu)
    private static final class PowerBar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float kw = Float.NaN;

        PowerBar(Context c) { super(c); }

        void set(float v) { kw = v; invalidate(); }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), r = h / 2f, mid = w / 2f;
            p.setColor(0x26FFFFFF);
            cv.drawRoundRect(new RectF(0, 0, w, h), r, r, p);
            if (!Float.isNaN(kw)) {
                float frac = Math.min(1f, Math.abs(kw) / (kw < 0 ? 60f : 100f));
                float len = (w / 2f) * frac;
                p.setColor(kw < 0 ? GREEN : BLUE);
                if (kw < 0) cv.drawRoundRect(new RectF(mid - len, 0, mid, h), r, r, p);
                else cv.drawRoundRect(new RectF(mid, 0, mid + len, h), r, r, p);
            }
            p.setColor(0x99FFFFFF);
            cv.drawRect(mid - 1.5f, 0, mid + 1.5f, h, p);
        }
    }

    // ---- grafico: linea con area (un punto per chilometro) o barre (un valore al mese)
    private static final class Chart extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float[] pts = new float[0];
        private String[] labels;
        private float avg = Float.NaN;
        private boolean bars;
        private float[] alt = new float[0];

        Chart(Context c) {
            super(c);
            tp.setColor(DIM);
            tp.setTextSize(Ui.tp(c, 16));
        }

        void set(float[] points, String[] lab, float average, boolean asBars) {
            pts = points; labels = lab; avg = average; bars = asBars;
            invalidate();
        }

        void setAlt(float[] a) { alt = a == null ? new float[0] : a; invalidate(); }

        /** salita e discesa totali (m), con 4 m di tolleranza per il rumore del GPS; null se mancano quote */
        private float[] climb() {
            float up = 0, down = 0, ref = Float.NaN;
            int known = 0;
            for (float a : alt) {
                if (Float.isNaN(a)) continue;
                known++;
                if (Float.isNaN(ref)) { ref = a; continue; }
                if (a - ref >= 4f) { up += a - ref; ref = a; }
                else if (ref - a >= 4f) { down += ref - a; ref = a; }
            }
            return known >= 2 ? new float[]{up, down} : null;
        }

        /** profilo dell'altitudine dietro la curva dei consumi: area e bordo gialli (scelta dell'utente: consumi verdi, altitudine gialla), nella metà bassa, scala sua */
        private void drawAlt(Canvas cv, float left, float top, float bottom, float cw) {
            int n = Math.min(alt.length, pts.length);
            float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
            for (int i = 0; i < n; i++) if (!Float.isNaN(alt[i])) { lo = Math.min(lo, alt[i]); hi = Math.max(hi, alt[i]); }
            if (lo > hi) return;
            float range = Math.max(20f, hi - lo), mid = (hi + lo) / 2f, span = (bottom - top) * 0.55f;
            Path line = new Path(), area = new Path();
            boolean open = false;
            float lastX = left;
            for (int i = 0; i < n; i++) {
                float x = left + cw * (i + 0.5f);
                if (Float.isNaN(alt[i])) {
                    if (open) { area.lineTo(lastX, bottom); area.close(); open = false; }
                    continue;
                }
                float y = bottom - span * (0.5f + (alt[i] - mid) / range);
                if (!open) { line.moveTo(x, y); area.moveTo(x, bottom); area.lineTo(x, y); open = true; }
                else { line.lineTo(x, y); area.lineTo(x, y); }
                lastX = x;
            }
            if (open) { area.lineTo(lastX, bottom); area.close(); }
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x33FFD84A);   // giallo trasparente
            cv.drawPath(area, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dp(getContext(), 2f));
            p.setColor(0xFFFFD84A);   // giallo
            cv.drawPath(line, p);
            p.setStyle(Paint.Style.FILL);
        }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float left = Ui.dp(getContext(), 52), bottom = h - Ui.dp(getContext(), 30), top = Ui.dp(getContext(), 8);
            float max = 30f;
            for (float v : pts) if (!Float.isNaN(v)) max = Math.max(max, (float) (Math.ceil(v / 5f) * 5f));
            // linee guida
            p.setStrokeWidth(Ui.dp(getContext(), 1));
            for (int i = 0; i <= 3; i++) {
                float v = max * i / 3f, y = bottom - (bottom - top) * i / 3f;
                p.setColor(0x26FFFFFF);
                cv.drawLine(left, y, w, y, p);
                tp.setTextAlign(Paint.Align.RIGHT);
                cv.drawText(String.format(Locale.US, "%.0f", v), left - Ui.dp(getContext(), 10), y + Ui.dp(getContext(), 5), tp);
            }
            int n = pts.length;
            if (n == 0) return;
            float cw = (w - left) / Math.max(n, bars ? 12 : 30);
            if (bars) {
                for (int i = 0; i < n; i++) {
                    if (Float.isNaN(pts[i])) continue;
                    float x = left + cw * i + cw * 0.15f, bh = (bottom - top) * Math.min(1f, pts[i] / max);
                    p.setColor(BLUE);
                    cv.drawRoundRect(new RectF(x, bottom - bh, x + cw * 0.7f, bottom), 6, 6, p);
                    tp.setTextAlign(Paint.Align.CENTER);
                    if (labels != null && i < labels.length) cv.drawText(labels[i], x + cw * 0.35f, h - Ui.dp(getContext(), 6), tp);
                }
            } else {
                drawAlt(cv, left, top, bottom, cw);
                Path line = new Path(), area = new Path();
                boolean first = true;
                float lastX = left;
                for (int i = 0; i < n; i++) {
                    float x = left + cw * (i + 0.5f), y = bottom - (bottom - top) * Math.min(1f, Math.max(0f, pts[i]) / max);
                    if (first) { line.moveTo(x, y); area.moveTo(x, bottom); area.lineTo(x, y); first = false; }
                    else { line.lineTo(x, y); area.lineTo(x, y); }
                    lastX = x;
                }
                area.lineTo(lastX, bottom);
                area.close();
                p.setStyle(Paint.Style.FILL);
                p.setColor(0x333BEA8F);   // consumi in verde (scelta dell'utente, 16/11/2026)
                cv.drawPath(area, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Ui.dp(getContext(), 3));
                p.setColor(GREEN);
                cv.drawPath(line, p);
                p.setStyle(Paint.Style.FILL);
                tp.setTextAlign(Paint.Align.LEFT);
                cv.drawText(L.it() ? "km più vecchi  →  più recenti" : "older km  →  latest", left, h - Ui.dp(getContext(), 6), tp);
                float[] cl = climb();
                if (cl != null) {
                    tp.setTextAlign(Paint.Align.RIGHT);
                    cv.drawText((L.it() ? "Altitudine  ▲ " : "Altitude  ▲ ") + Math.round(cl[0]) + " m   ▼ " + Math.round(cl[1]) + " m",
                            w, h - Ui.dp(getContext(), 6), tp);
                }
            }
            if (!Float.isNaN(avg)) {
                float y = bottom - (bottom - top) * Math.min(1f, avg / max);
                p.setColor(bars ? GREEN : 0xCCFFFFFF);   // media: bianca sopra la curva verde
                p.setStrokeWidth(Ui.dp(getContext(), 2));
                p.setPathEffect(new android.graphics.DashPathEffect(new float[]{14, 10}, 0));
                cv.drawLine(left, y, w, y, p);
                p.setPathEffect(null);
            }
        }
    }
}
