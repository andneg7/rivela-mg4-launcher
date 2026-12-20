package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.VehicleClient;

import java.util.ArrayList;
import java.util.List;

/**
 * Scheda «Veicolo» della home Nuova (al posto delle schede, tra la riga di stato e la barra): le impostazioni
 * dell'auto dell'app MG originale (Impostazioni veicolo, firmware R67) con la grafica del launcher, vetro scuro.
 * Quattro schede: Guida, Sicurezza, Comodità, Luci.
 * <p>
 * Ogni voce usa il servizio delle impostazioni dell'auto con gli stessi codici e gli stessi valori dell'app originale
 * (ricavati dal suo codice: per molte voci la lettura usa numeri diversi dalla scrittura). Le voci che l'auto non
 * ha o che non rispondono restano grigie. Lettura ogni 2 s mentre la scheda si vede; dopo una scelta il valore
 * scelto resta mostrato 4 s (il tempo che l'auto lo confermi) e poi vale quello letto.
 * Come l'app originale: per spegnere la frenata automatica d'emergenza serve l'auto quasi ferma (≤ 6 km/h) e
 * una conferma; per spegnere o ridurre l'assistenza di corsia una conferma.
 */
public final class VehicleScreen extends LinearLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0xA6FFFFFF, BLUE = 0xFF1F6BFF;
    /** vetro scuro neutro come i widget della home (stesso colore di NewHomeView.GLASS), bordo bianco tenue; di notte blu notte */
    private static final int GLASS_DAY = 0x73101828, GLASS_NIGHT = 0x6B0A1030, LINE_DAY = 0x38FFFFFF, LINE_NIGHT = 0x2EB4C8FF;
    private static final int CHIP = 0x1FFFFFFF;
    private static final int UNKNOWN = Integer.MIN_VALUE;
    private static final long POLL_MS = 2000, HOLD_MS = 4000;

    // codici del servizio (IVehicleSettingService, uguali in servizio e app di R67)
    private static final int G_DRIVE = 129, S_DRIVE = 130, G_POWER = 131, S_POWER = 132, G_STEER = 133, S_STEER = 134,
            G_BRAKE = 135, S_BRAKE = 136, G_REGEN = 160, S_REGEN = 161, G_PEDAL = 163, S_PEDAL = 164,
            G_SAVE = 166, S_SAVE = 167, G_HOLD = 174, S_HOLD = 175;
    private static final int G_LIMITER = 79, S_LIMITER = 80, G_SLIF = 77, S_SLIF = 78, G_LANE = 83, S_LANE = 84,
            G_LANE_SEN = 85, S_LANE_SEN = 86, G_LANE_SND = 87, S_LANE_SND = 88, G_LANE_VIB = 89, S_LANE_VIB = 90,
            G_FCW = 95, S_FCW = 96, G_AEB = 97, S_AEB = 98, G_FCW_SEN = 99, S_FCW_SEN = 100, G_BSD = 106, S_BSD = 107,
            G_LCA = 108, S_LCA = 109, G_RCTA = 110, S_RCTA = 111, G_RCW = 112, S_RCW = 113, G_DOW = 116, S_DOW = 117;
    private static final int G_DLOCK = 15, S_DLOCK = 16, G_KEY = 19, S_KEY = 20, G_NEAR = 21, S_NEAR = 22,
            G_APPROACH = 23, S_APPROACH = 24, G_LEAVE = 25, S_LEAVE = 26, G_MIRROR = 35, S_MIRROR = 36,
            G_STAR_L = 41, S_STAR_L = 42, G_STAR_R = 43, S_STAR_R = 44;
    /** 03/12/2026: indice della scelta «One pedal» dei tasti *, fatta dal launcher (svc/StarKeys), non dall'auto */
    private static final int STAR_ONE_PEDAL = 4;
    /** valore della stella nell'auto quando è su One pedal: 1, accettato dall'auto ma senza effetto (log 03/12 08:21) */
    private static final int STAR_CAR_IDLE = 1;
    private static final int G_WLC_UNLOCK = 49, S_WLC_UNLOCK = 50, G_HOME = 51, S_HOME = 52, G_BEAM = 53, S_BEAM = 54,
            G_WLC_NEAR = 154, S_WLC_NEAR = 155, G_FIND = 156, S_FIND = 157, G_FIND_SW = 176, S_FIND_SW = 177;
    private static final int MODE_CUSTOM = 7;
    /** 23/11/2026: modalità della leva del cruise (stesso servizio): 1 ACC, 2 TJA, 4 spento. Il limitatore si può scegliere
     *  solo con ACC/TJA spento (la leva è una sola; MG4 Control fa lo stesso: limitatore → ACC/TJA spento) */
    private static final int G_ACC_TJA = 81, S_ACC_TJA = 82, ACC_TJA_OFF = 4;
    private static final int[] LIMITER_VALS = {0, 2, 3};

    public static final int TAB_DRIVE = 0, TAB_SAFETY = 1, TAB_COMFORT = 2, TAB_LIGHTS = 3;

    private final Theme t;
    private final HomeHost host;
    private final VehicleClient vehicle;
    private final Prefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private static Handler work;

    private final TextView[] tabTv = new TextView[4];
    private final View[] pages = new View[4];
    private final TextView subTv;
    private int tab = TAB_DRIVE;
    private boolean paused = true;

    /** valori letti (codice di lettura → valore) e scelte appena fatte (codice di lettura → valore, scadenza) */
    private final android.util.SparseIntArray read = new android.util.SparseIntArray();
    private final android.util.SparseIntArray held = new android.util.SparseIntArray();
    private final android.util.SparseLongArray heldUntil = new android.util.SparseLongArray();
    /**
     * 19/11: ultimi valori letti, tenuti tra un'apertura e l'altra della schermata (anche dopo che la grafica si rifà).
     * Senza, la schermata compariva sbiadita (nessun valore) e un attimo dopo si accendeva: lo «sfarfallio» visto
     * nel video di un tester. Restano solo finché il launcher è aperto e la prima lettura li rinfresca subito.
     */
    private static final android.util.SparseIntArray LAST = new android.util.SparseIntArray();
    /** prima lettura dopo l'apertura: si leggono tutte le schede, così cambiando scheda i valori ci sono già */
    private boolean firstPoll = true;
    /** voci di ogni scheda (una lista per scheda), per aggiornarle e per sapere quali codici leggere */
    private final List<List<Item>> items = new ArrayList<>();

    {
        for (int i = 0; i < 4; i++) items.add(new ArrayList<>());
    }

    private Car3DView car;
    /** animazioni della modalità di guida intorno all'auto */
    private DriveModeFx fx;
    private TextView modePill;
    private Choice driveMode;
    private final List<Choice> customRows = new ArrayList<>();

    public VehicleScreen(Context c, Theme t, Prefs prefs, HomeHost host, VehicleClient vehicle) {
        super(c);
        setOrientation(VERTICAL);
        this.vehicle = vehicle;
        this.host = host;
        this.prefs = prefs;
        this.t = t;

        // ---------------- riga in alto: schede, titolo, ingranaggio (impostazioni del launcher)
        LinearLayout top = Ui.row(c);
        LinearLayout seg = Ui.row(c);
        seg.setPadding(dp(6), dp(6), dp(6), dp(6));
        seg.setBackground(glass(30));
        String[] names = {tr("Guida", "Driving"), tr("Sicurezza", "Safety"), tr("Comodità", "Comfort"), tr("Luci", "Lights")};
        int[] icons = {R.drawable.ic_steering, R.drawable.ic_lanes, R.drawable.ic_lock_closed, R.drawable.ic_sun};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            LinearLayout tb = Ui.row(c);
            tb.setGravity(Gravity.CENTER);
            tb.setPadding(dp(22), 0, dp(24), 0);
            tb.setClickable(true);
            tb.setOnClickListener(v -> setTab(k));
            tb.addView(Ui.icon(c, icons[i], WHITE, 28), Ui.margins(new LayoutParams(dp(28), dp(28)), 0, 0, dp(10), 0));
            TextView tv = Ui.oneLine(Ui.text(c, names[i], 24, WHITE, Ui.MEDIUM));
            tb.addView(tv);
            tabTv[i] = tv;
            seg.addView(tb, new LayoutParams(-2, -1));
        }
        top.addView(seg, new LayoutParams(-2, dp(76)));

        LinearLayout head = Ui.column(c);
        head.addView(Ui.oneLine(Ui.text(c, tr("Veicolo", "Vehicle"), 32, WHITE, Ui.MEDIUM)));
        subTv = Ui.oneLine(Ui.text(c, tr("Valgono subito sull'auto · con l'auto accesa", "Applied to the car right away · car switched on"), 18, SUB, Ui.REGULAR));
        head.addView(subTv, Ui.margins(new LayoutParams(-2, -2), 0, dp(4), 0, 0));
        top.addView(head, Ui.margins(Ui.lpWeight(0, -2, 1), dp(28), 0, dp(16), 0));

        FrameLayout gear = new FrameLayout(c);
        gear.setBackground(glass(24));
        gear.setClickable(true);
        gear.setContentDescription(tr("Impostazioni del launcher", "Launcher settings"));
        gear.setOnClickListener(v -> host.openSettings());
        // 30/11/2026: ingranaggio più grande (48 su 76, 14 px liberi per lato) e a tratto più spesso, come le icone delle schede
        gear.addView(Ui.icon(c, R.drawable.ic_gear_line, WHITE, 48), new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
        top.addView(gear, new LayoutParams(dp(76), dp(76)));
        addView(top, new LayoutParams(-1, dp(76)));

        FrameLayout body = new FrameLayout(c);
        addView(body, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(14), 0, 0));
        pages[TAB_DRIVE] = buildDrive(c);
        pages[TAB_SAFETY] = buildSafety(c);
        pages[TAB_COMFORT] = buildComfort(c);
        pages[TAB_LIGHTS] = buildLights(c);
        for (int i = 0; i < 4; i++) {   // se mai non ci stesse (caratteri più grandi) la pagina scorre
            android.widget.ScrollView sv = new android.widget.ScrollView(c);
            sv.setFillViewport(true);
            sv.setVerticalScrollBarEnabled(false);
            sv.setOverScrollMode(OVER_SCROLL_NEVER);
            sv.addView(pages[i], new FrameLayout.LayoutParams(-1, -1));
            body.addView(sv, new FrameLayout.LayoutParams(-1, -1));
            pages[i] = sv;
        }
        synchronized (LAST) {
            for (int i = 0; i < LAST.size(); i++) read.put(LAST.keyAt(i), LAST.valueAt(i));
        }
        setTab(TAB_DRIVE);
    }

    // =========================================================================================
    // Schede
    // =========================================================================================

    private View buildDrive(Context c) {
        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.NO_GRAVITY);
        // a sinistra l'auto 3D (si gira trascinando) con la modalità attuale
        FrameLayout carCard = new FrameLayout(c);
        carCard.setBackground(glass(30));
        carCard.setClipToOutline(true);
        car = new Car3DView(c, 1);
        car.setLook(Prefs.CAR_COLOR_VALUES[prefs.carColorIndex()], prefs.blackRoof());
        fx = new DriveModeFx(c, car);
        carCard.addView(fx.back, new FrameLayout.LayoutParams(-1, -1));
        carCard.addView(car, new FrameLayout.LayoutParams(-1, -1));
        carCard.addView(fx.front, new FrameLayout.LayoutParams(-1, -1));
        modePill = Ui.oneLine(Ui.text(c, "", 26, WHITE, Ui.MEDIUM));
        modePill.setPadding(dp(22), dp(10), dp(22), dp(10));
        modePill.setBackground(NewHomeView.chipBg(0x38FFFFFF, dp(22), 0x59FFFFFF, dp(1)));
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        pl.setMargins(dp(22), dp(22), 0, 0);
        carCard.addView(modePill, pl);
        row.addView(carCard, new LayoutParams(dp(640), -1));

        LinearLayout col = Ui.column(c);
        driveMode = new Choice(TAB_DRIVE, G_DRIVE, S_DRIVE,
                new String[]{tr("Neve", "Snow"), "Eco", tr("Normale", "Normal"), "Sport", tr("Personalizzata", "Custom")},
                new int[]{6, 2, 3, 4, 7}, new int[]{6, 2, 3, 4, 7});
        // 21/11/2026 (chat B, richiesta dell'utente): schede sfumate con l'auto al posto dei 5 tasti; stessi codici
        // Neve ghiaccio, Eco verde, Normale blu, Sport rosso, Personalizzata viola
        // 25/11/2026 (utente, foto in auto: la riga degli interruttori era tagliata e si doveva scorrere): scheda Guida
        // intera nei 460 px della pagina. Solo misure, nessuna voce tolta: schede 112→104, recupero 50→46,
        // scelte della Personalizzata 46→42, interruttori 66→58, riquadri più stretti in alto e in basso (12→9),
        // spazi tra i riquadri 10→8. Prima ~487 px (27 di troppo), ora ~425 (35 liberi; ~432 con un carattere più alto).
        col.addView(cardTight(c, tr("MODALITÀ DI GUIDA", "DRIVE MODE"), null,
                driveMode.cardsView(c, 104, new int[]{0xBFE3FF, 0x1FC56A, 0x3A7BFF, 0xFF3B3B, 0x9B6BFF})));
        Choice regen = new Choice(TAB_DRIVE, G_REGEN, S_REGEN,
                new String[]{tr("Debole", "Low"), tr("Media", "Medium"), tr("Forte", "High"), tr("Adattiva", "Adaptive")},
                new int[]{0, 1, 2, 3}, new int[]{0, 1, 2, 3});
        col.addView(cardTight(c, tr("RECUPERO DI ENERGIA", "ENERGY RECOVERY"), null, regen.view(c, 46)), gapDrive());
        // Personalizzata: potenza, sterzo e pedale del freno (attivi solo in modalità Personalizzata)
        LinearLayout cust = Ui.row(c);
        Choice power = new Choice(TAB_DRIVE, G_POWER, S_POWER, new String[]{"Eco", tr("Normale", "Normal"), "Sport"},
                new int[]{1, 2, 3}, new int[]{1, 2, 3});
        Choice steer = new Choice(TAB_DRIVE, G_STEER, S_STEER, new String[]{"Comfort", tr("Normale", "Normal"), "Sport"},
                new int[]{1, 2, 3}, new int[]{1, 2, 3});
        Choice brake = new Choice(TAB_DRIVE, G_BRAKE, S_BRAKE, new String[]{"Comfort", tr("Normale", "Normal"), "Sport"},
                new int[]{1, 0, 2}, new int[]{1, 0, 2});
        customRows.add(power);
        customRows.add(steer);
        customRows.add(brake);
        cust.addView(labeled(c, tr("Potenza", "Power"), power.view(c, 42), 4), Ui.lpWeight(0, -2, 1));
        cust.addView(labeled(c, tr("Sterzo", "Steering"), steer.view(c, 42), 4), Ui.margins(Ui.lpWeight(0, -2, 1), dp(18), 0, 0, 0));
        cust.addView(labeled(c, tr("Pedale del freno", "Brake pedal"), brake.view(c, 42), 4), Ui.margins(Ui.lpWeight(0, -2, 1), dp(18), 0, 0, 0));
        col.addView(cardTight(c, tr("PERSONALIZZATA", "CUSTOM"), tr("si usa con la modalità Personalizzata", "used with the Custom mode"), cust), gapDrive());
        LinearLayout tg = Ui.row(c);
        tg.addView(new Toggle(TAB_DRIVE, G_PEDAL, S_PEDAL, new int[]{1}, new int[]{0}, 1, 0)
                .view(c, tr("Guida a un pedale", "One pedal"), null, R.drawable.ic_pedal, true), Ui.lpWeight(0, dp(58), 1));
        tg.addView(new Toggle(TAB_DRIVE, G_HOLD, S_HOLD, new int[]{1, 2}, new int[]{0}, 1, 2)
                .view(c, "Auto Hold", null, R.drawable.ic_autohold, true), Ui.margins(Ui.lpWeight(0, dp(58), 1), dp(14), 0, 0, 0));
        tg.addView(new Toggle(TAB_DRIVE, G_SAVE, S_SAVE, new int[]{1}, new int[]{0}, 1, 0)
                .view(c, tr("Risparmio energetico", "Energy saving"), null, R.drawable.ic_bolt, true), Ui.margins(Ui.lpWeight(0, dp(58), 1), dp(14), 0, 0, 0));
        col.addView(tg, gapDrive());
        row.addView(col, Ui.margins(Ui.lpWeight(0, -1, 1), dp(18), 0, 0, 0));
        return row;
    }

    /**
     * 1.0.1.116: scheda Sicurezza ordinata per zona dell'auto (prima: interruttori a sinistra, scelte a destra).
     * Colonna 1: schema dell'auto con le zone dei sistemi accesi e «Velocità»; colonna 2: «Davanti e corsia»;
     * colonna 3: «Lati e dietro». Ogni funzione ha il tasto «i» con la spiegazione e un'illustrazione (SafetyInfo).
     * Stessi codici e stessi valori di prima verso l'auto; restano le conferme per frenata automatica e corsia.
     */
    private View buildSafety(Context c) {
        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.NO_GRAVITY);

        // ---- colonna 1: schema dell'auto + velocità
        LinearLayout c1 = Ui.column(c);
        LinearLayout mapCard = Ui.column(c);
        mapCard.setBackground(glass(26));
        mapCard.setPadding(dp(16), dp(10), dp(16), dp(8));
        SafetyInfo.Map map = new SafetyInfo.Map(c);
        mapCard.addView(map, new LayoutParams(-1, 0, 1));
        LinearLayout legend = Ui.row(c);
        legend.setGravity(Gravity.CENTER);
        legend.addView(dot(c, 0xFF4DA3FF, tr("davanti", "front")));
        legend.addView(dot(c, 0xFFFFB547, tr("lati", "sides")), Ui.margins(new LayoutParams(-2, -2), dp(16), 0, 0, 0));
        legend.addView(dot(c, 0xFFFF6B8A, tr("dietro", "rear")), Ui.margins(new LayoutParams(-2, -2), dp(16), 0, 0, 0));
        legend.addView(Ui.oneLine(Ui.text(c, tr("colorate = accese", "coloured = on"), 14, DIM, Ui.REGULAR)),
                Ui.margins(new LayoutParams(-2, -2), dp(18), 0, 0, 0));
        mapCard.addView(legend, new LayoutParams(-1, -2));
        new Item(TAB_SAFETY, G_FCW, G_BSD, G_LCA, G_RCTA, G_RCW, G_DOW) {
            @Override
            void show() {
                int rc = value(G_RCTA);
                map.set(value(G_FCW) == 2, value(G_BSD) == 0 || value(G_LCA) == 0,
                        rc == 0 || rc == 3 || value(G_RCW) == 0 || value(G_DOW) == 0);
            }
        };
        c1.addView(mapCard, new LayoutParams(-1, 0, 1));

        LinearLayout sp = Ui.column(c);
        Choice limiter = new Choice(TAB_SAFETY, G_LIMITER, S_LIMITER,
                new String[]{tr("Spento", "Off"), tr("Manuale", "Manual"), tr("Intelligente", "Intelligent")},
                new int[]{0, 2, 3}, new int[]{0, 2, 3});
        limiter.guard = (from, to, go) -> askLimiter(to);   // 23/11/2026: segnalazioni di un tester e dell'utente
        sp.addView(head(c, tr("Limitatore", "Limiter"), SafetyInfo.LIMITER, true));
        sp.addView(limiter.view(c, 50), Ui.margins(new LayoutParams(-1, -2), 0, dp(6), 0, 0));
        sp.addView(new Toggle(TAB_SAFETY, G_SLIF, S_SLIF, new int[]{1}, new int[]{0}, 1, 0).info(SafetyInfo.SPEED_WARN)
                .view(c, tr("Avviso limite", "Limit warning"), tr("Il segnale lampeggia oltre il limite dei cartelli", "Symbol flashes above the sign limit"), 0, false),
                Ui.margins(new LayoutParams(-1, dp(66)), 0, dp(10), 0, 0));
        c1.addView(card(c, tr("VELOCITÀ", "SPEED"), null, sp), gap());
        row.addView(c1, new LayoutParams(dp(520), -1));

        // ---- colonna 2: davanti e corsia
        LinearLayout c2 = Ui.column(c);
        LinearLayout fcwBox = Ui.column(c);
        GradientDrawable key = new GradientDrawable();
        key.setCornerRadius(dp(22));
        key.setColor(0x1F1F6BFF);
        key.setStroke(Math.max(1, dp(1.5f)), 0x8C78C8FF);
        fcwBox.setBackground(key);
        // 25/11/2026 (utente 08:49, «la pagina degli ADAS deve stare intera, senza scorrere»): spazi più stretti in
        // questa colonna e nella terza; le voci restano tutte (vedi il conto in STATO.md)
        fcwBox.setPadding(dp(14), dp(8), dp(14), dp(8));
        fcwBox.addView(head(c, tr("Collisione anteriore", "Forward collision"), SafetyInfo.FCW, false));
        fcwBox.addView(Ui.oneLine(Ui.text(c, tr("Avvisa e, se serve, frena da sola. La frenata si spegne solo ad auto ferma",
                "Warns and, if needed, brakes by itself. Braking can only be switched off when stopped"), 15, DIM, Ui.REGULAR)),
                Ui.margins(new LayoutParams(-2, -2), 0, 0, 0, dp(6)));
        Fcw fcw = new Fcw();
        fcwBox.addView(fcw.view(c));
        Choice fcwSen = new Choice(TAB_SAFETY, G_FCW_SEN, S_FCW_SEN,
                new String[]{tr("Bassa", "Low"), "Standard", tr("Alta", "High")}, new int[]{1, 2, 3}, new int[]{1, 2, 3});
        fcwBox.addView(labeled(c, tr("Sensibilità", "Sensitivity"), fcwSen.view(c, 46)), Ui.margins(new LayoutParams(-1, -2), 0, dp(6), 0, 0));
        LinearLayout front = Ui.column(c);
        front.addView(fcwBox, new LayoutParams(-1, -2));

        Choice lane = new Choice(TAB_SAFETY, G_LANE, S_LANE,
                new String[]{tr("Spenta", "Off"), tr("Avviso", "Warning"), tr("Correzione", "Correction"), tr("Emergenza", "Emergency")},
                new int[]{1, 2, 3, 5}, new int[]{1, 2, 3, 5});
        lane.guard = (from, to, go) -> {   // spegnere o ridurre l'assistenza: conferma, come l'app MG
            if (from >= 0 && to < from) {
                Confirm.show(host.overlay(), t, tr("Ridurre l'assistenza di corsia?", "Reduce lane assistance?"),
                        tr("L'auto ti aiuterà meno a restare nella corsia.", "The car will help you less to stay in lane."),
                        L.s(R.string.btn_cancel), tr("Conferma", "Confirm"), go);
            } else go.run();
        };
        front.addView(head(c, tr("Assistenza di corsia", "Lane assistance"), SafetyInfo.LANE, false), Ui.margins(new LayoutParams(-1, -2), dp(4), dp(8), 0, dp(4)));
        front.addView(lane.view(c, 46));
        LinearLayout lr = Ui.row(c);
        lr.setGravity(Gravity.BOTTOM);
        LinearLayout chips = Ui.row(c);
        ChipToggle snd = new ChipToggle(TAB_SAFETY, G_LANE_SND, S_LANE_SND, tr("Suono", "Sound"));
        ChipToggle vib = new ChipToggle(TAB_SAFETY, G_LANE_VIB, S_LANE_VIB, tr("Vibrazione", "Vibration"));
        // 23/11/2026 (un tester): larghe quanto la scritta (con un minimo), non più 110 e 140 dp fissi che tagliavano «Suono»
        chips.addView(snd.view(c), new LayoutParams(-2, dp(46)));
        chips.addView(vib.view(c), Ui.margins(new LayoutParams(-2, dp(46)), dp(8), 0, 0, 0));
        // la colonna prende la larghezza dei due tasti (con labeled() i tasti stavano larghi quanto la scritta
        // «Avviso con» e venivano tagliati)
        LinearLayout warn = Ui.column(c);
        warn.addView(Ui.oneLine(Ui.text(c, tr("Avviso con", "Warn with"), 16, DIM, Ui.REGULAR)), Ui.margins(new LayoutParams(-2, -2), dp(2), 0, 0, dp(6)));
        warn.addView(chips, new LayoutParams(-2, -2));
        lr.addView(warn, new LayoutParams(-2, -2));
        Choice laneSen = new Choice(TAB_SAFETY, G_LANE_SEN, S_LANE_SEN,
                new String[]{tr("Bassa", "Low"), "Standard", tr("Alta", "High")}, new int[]{1, 2, 3}, new int[]{1, 2, 3});
        lr.addView(labeled(c, tr("Sensibilità", "Sensitivity"), laneSen.view(c, 46)), Ui.margins(Ui.lpWeight(0, -2, 1), dp(16), 0, 0, 0));
        front.addView(lr, Ui.margins(new LayoutParams(-1, -2), 0, dp(6), 0, 0));
        c2.addView(card(c, tr("DAVANTI E CORSIA", "FRONT AND LANE"), null, front), new LayoutParams(-1, -1));
        row.addView(c2, Ui.margins(Ui.lpWeight(0, -1, 1), dp(16), 0, 0, 0));

        // ---- colonna 3: lati e dietro (lettura: 0 acceso, 1 spento, 2 non disponibile; scrittura: 2 acceso, 1 spento)
        LinearLayout list = Ui.column(c);
        list.addView(new Toggle(TAB_SAFETY, G_BSD, S_BSD, new int[]{0}, new int[]{1}, 2, 1).info(SafetyInfo.BSD)
                .view(c, tr("Angolo cieco", "Blind spot"), tr("Spia negli specchietti", "Light in the mirrors"), 0, false), lpSafety(false));
        list.addView(new Toggle(TAB_SAFETY, G_LCA, S_LCA, new int[]{0}, new int[]{1}, 2, 1).info(SafetyInfo.LCA)
                .view(c, tr("Cambio corsia", "Lane change assist"), tr("Avviso se arriva un'auto veloce da dietro", "Warns of fast cars from behind"), 0, false), lpSafety(true));
        list.addView(new Toggle(TAB_SAFETY, G_DOW, S_DOW, new int[]{0}, new int[]{1}, 2, 1).info(SafetyInfo.DOW)
                .view(c, tr("Apertura portiera", "Door open warning"), tr("Se arrivano auto, moto o bici", "If cars, motorbikes or bikes are coming"), 0, false), lpSafety(true));
        list.addView(new Toggle(TAB_SAFETY, G_RCW, S_RCW, new int[]{0}, new int[]{1}, 2, 1).info(SafetyInfo.RCW)
                .view(c, tr("Collisione posteriore", "Rear collision warning"), tr("Frecce che lampeggiano per chi ti segue", "Indicators flash for the car behind"), 0, false), lpSafety(true));
        // traffico posteriore: lettura 1 spento, 0 avviso, 3 allarme e frenata (2 non disponibile); scrittura 1, 2, 3
        Choice rcta = new Choice(TAB_SAFETY, G_RCTA, S_RCTA,
                new String[]{tr("Spento", "Off"), tr("Avviso", "Warning"), tr("Avviso e frenata", "Warning + braking")},
                new int[]{1, 0, 3}, new int[]{1, 2, 3});
        list.addView(head(c, tr("Traffico in retromarcia", "Rear cross traffic"), SafetyInfo.RCTA, false), Ui.margins(new LayoutParams(-1, -2), dp(4), dp(10), 0, dp(4)));
        list.addView(rcta.view(c, 46));
        row.addView(card(c, tr("LATI E DIETRO", "SIDES AND REAR"), null, list), Ui.margins(Ui.lpWeight(0, -1, 1), dp(16), 0, 0, 0));
        return row;
    }

    /** Titolo di una funzione con il tasto «i» accanto. */
    private View head(Context c, String title, int info, boolean small) {
        LinearLayout r = Ui.row(c);
        r.addView(Ui.oneLine(Ui.text(c, title, small ? 16 : 21, small ? DIM : WHITE, small ? Ui.REGULAR : Ui.MEDIUM)));
        int s = small ? 28 : 34;
        r.addView(SafetyInfo.button(c, host.overlay(), t, info, s), Ui.margins(new LayoutParams(dp(s), dp(s)), dp(10), 0, 0, 0));
        return r;
    }

    /** Pallino colorato con una parola (legenda dello schema). */
    private View dot(Context c, int col, String label) {
        LinearLayout r = Ui.row(c);
        View d = new View(c);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(col);
        d.setBackground(g);
        r.addView(d, Ui.margins(new LayoutParams(dp(10), dp(10)), 0, 0, dp(6), 0));
        r.addView(Ui.oneLine(Ui.text(c, label, 14, SUB, Ui.REGULAR)));
        return r;
    }

    private View buildComfort(Context c) {
        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.NO_GRAVITY);
        LinearLayout list = Ui.column(c);
        // lettura e scrittura 1 acceso, 0 spento (3 = l'auto non ce l'ha)
        list.addView(new Toggle(TAB_COMFORT, G_DLOCK, S_DLOCK, new int[]{1}, new int[]{0}, 1, 0).absentWhen(3)
                .view(c, tr("Chiusura automatica in marcia", "Auto lock when driving"), null, 0, false), lpItem(false));
        list.addView(new Toggle(TAB_COMFORT, G_APPROACH, S_APPROACH, new int[]{1}, new int[]{0}, 1, 0).absentWhen(3)
                .view(c, tr("Sblocca quando ci si avvicina", "Unlock when approaching"), null, 0, false), lpItem(true));
        list.addView(new Toggle(TAB_COMFORT, G_LEAVE, S_LEAVE, new int[]{1}, new int[]{0}, 1, 0).absentWhen(3)
                .view(c, tr("Blocca quando ci si allontana", "Lock when walking away"), null, 0, false), lpItem(true));
        list.addView(new Toggle(TAB_COMFORT, G_MIRROR, S_MIRROR, new int[]{1}, new int[]{0}, 1, 0)
                .view(c, tr("Specchietti: apertura/chiusura automatica", "Mirrors: automatic folding"), null, 0, false), lpItem(true));
        row.addView(card(c, tr("PORTE E SPECCHIETTI", "DOORS AND MIRRORS"), null, list), new LayoutParams(dp(640), -1));

        LinearLayout col = Ui.column(c);
        // sblocco: lettura 1 = guidatore, 0 = tutte; scrittura uguale
        Choice key = new Choice(TAB_COMFORT, G_KEY, S_KEY, new String[]{tr("Del conducente", "Driver's door"), tr("Tutte", "All doors")},
                new int[]{1, 0}, new int[]{1, 0});
        Choice near = new Choice(TAB_COMFORT, G_NEAR, S_NEAR, new String[]{tr("Del conducente", "Driver's door"), tr("Tutte", "All doors")},
                new int[]{1, 0}, new int[]{1, 0});
        LinearLayout kr = Ui.row(c);
        kr.addView(labeled(c, tr("Con la chiave", "With the key"), key.view(c, 54)), Ui.lpWeight(0, -2, 1));
        kr.addView(labeled(c, tr("Senza chiave (keyless)", "Keyless"), near.view(c, 54)), Ui.margins(Ui.lpWeight(0, -2, 1), dp(18), 0, 0, 0));
        col.addView(card(c, tr("SBLOCCO DELLE PORTE", "DOOR UNLOCKING"), null, kr));
        // tasti * del volante: lettura 2 regen (recupero), 3 modalità guida, 0 HVAC (clima), 4 360°; scrittura uguale
        // 03/12/2026: «One pedal» (quinta scelta, STAR_ONE_PEDAL) non è un valore dell'auto: il valore 1 provato in auto
        // è accettato ma non fa niente (log 08:21). La fa il launcher (svc/StarKeys): scelta salvata nel launcher, nell'auto
        // resta la funzione di prima, il tasto lo prende il servizio di accessibilità.
        String[] star = {tr("Regen", "Regen"), tr("Modalità guida", "Drive mode"), tr("HVAC", "HVAC"), tr("360°", "360°"),
                tr("One pedal", "One pedal")};
        Choice sl = new Choice(TAB_COMFORT, G_STAR_L, S_STAR_L, star, new int[]{2, 3, 0, 4}, new int[]{2, 3, 0, 4});
        Choice sr = new Choice(TAB_COMFORT, G_STAR_R, S_STAR_R, star, new int[]{2, 3, 0, 4}, new int[]{2, 3, 0, 4});
        LinearLayout sb = Ui.column(c);
        sb.addView(labeled(c, tr("Tasto «*» a sinistra", "Left «*» key"), sl.view(c, 54)));
        sb.addView(labeled(c, tr("Tasto «*» a destra", "Right «*» key"), sr.view(c, 54)), Ui.margins(new LayoutParams(-1, -2), 0, dp(10), 0, 0));
        col.addView(card(c, tr("TASTI DEL VOLANTE", "STEERING WHEEL KEYS"), null, sb), gap());
        row.addView(col, Ui.margins(Ui.lpWeight(0, -1, 1), dp(18), 0, 0, 0));
        return row;
    }

    private View buildLights(Context c) {
        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.NO_GRAVITY);
        LinearLayout list = Ui.column(c);
        list.addView(new Toggle(TAB_LIGHTS, G_BEAM, S_BEAM, new int[]{1}, new int[]{0}, 1, 0).absentWhen(3)
                .view(c, tr("Abbaglianti automatici", "Automatic high beam"), null, 0, false), lpItem(false));
        list.addView(new Toggle(TAB_LIGHTS, G_HOME, S_HOME, new int[]{1}, new int[]{0}, 1, 0)
                .view(c, tr("Seguimi a casa", "Follow me home"), tr("Fari accesi dopo lo spegnimento", "Headlights on after switching off"), 0, false), lpItem(true));
        list.addView(new Toggle(TAB_LIGHTS, G_WLC_UNLOCK, S_WLC_UNLOCK, new int[]{1}, new int[]{0}, 1, 0)
                .view(c, tr("Luce di benvenuto allo sblocco", "Welcome light on unlocking"), null, 0, false), lpItem(true));
        row.addView(card(c, tr("LUCI ESTERNE", "EXTERIOR LIGHTS"), null, list), new LayoutParams(dp(640), -1));
        LinearLayout col = Ui.column(c);
        col.addView(card(c, tr("RISPOSTA A «TROVA LA MIA AUTO»", "«FIND MY CAR» RESPONSE"), null, new FindCar().view(c)));
        row.addView(col, Ui.margins(Ui.lpWeight(0, -1, 1), dp(18), 0, 0, 0));
        return row;
    }

    // =========================================================================================
    // Pezzi
    // =========================================================================================

    private GradientDrawable glass(float r) {
        return NewHomeView.trackMix(new GradientDrawable() {{ setCornerRadius(dp(r)); }},
                new int[]{GLASS_DAY}, new int[]{GLASS_NIGHT}, LINE_DAY, LINE_NIGHT, Math.max(1, dp(1)));
    }

    private LinearLayout card(Context c, String label, String note, View content) {
        return card(c, label, note, content, 12, 8);
    }

    /** 25/11/2026: riquadro più stretto in alto e in basso, per la scheda Guida intera senza scorrere */
    private LinearLayout cardTight(Context c, String label, String note, View content) {
        return card(c, label, note, content, 9, 6);
    }

    private LinearLayout card(Context c, String label, String note, View content, int padV, int labelGap) {
        LinearLayout k = Ui.column(c);
        k.setBackground(glass(26));
        k.setPadding(dp(20), dp(padV), dp(20), dp(padV));
        LinearLayout lr = Ui.row(c);
        TextView lt = Ui.oneLine(Ui.text(c, label, 15, SUB, Ui.MEDIUM));
        lt.setLetterSpacing(0.13f);
        lr.addView(lt);
        if (note != null) lr.addView(Ui.oneLine(Ui.text(c, note, 15, DIM, Ui.REGULAR)), Ui.margins(new LayoutParams(-2, -2), dp(14), 0, 0, 0));
        k.addView(lr, Ui.margins(new LayoutParams(-1, -2), 0, 0, 0, dp(labelGap)));
        k.addView(content, new LayoutParams(-1, -2));
        return k;
    }

    private LinearLayout labeled(Context c, String label, View content) {
        return labeled(c, label, content, 6);
    }

    private LinearLayout labeled(Context c, String label, View content, int gapDp) {
        LinearLayout k = Ui.column(c);
        k.addView(Ui.oneLine(Ui.text(c, label, 16, DIM, Ui.REGULAR)), Ui.margins(new LayoutParams(-2, -2), dp(2), 0, 0, dp(gapDp)));
        k.addView(content, new LayoutParams(-1, -2));
        return k;
    }

    private LayoutParams gap() {
        return Ui.margins(new LayoutParams(-1, -2), 0, dp(10), 0, 0);
    }

    /** 25/11/2026: spazio tra i riquadri della scheda Guida (8 invece di 10) */
    private LayoutParams gapDrive() {
        return Ui.margins(new LayoutParams(-1, -2), 0, dp(8), 0, 0);
    }

    private LayoutParams lpItem(boolean gap) {
        return Ui.margins(new LayoutParams(-1, dp(66)), 0, gap ? dp(9) : 0, 0, 0);
    }

    /** 25/11/2026: come lpItem ma con 6 dp tra le voci, per far stare intera la scheda Sicurezza */
    private LayoutParams lpSafety(boolean gap) {
        return Ui.margins(new LayoutParams(-1, dp(66)), 0, gap ? dp(6) : 0, 0, 0);
    }

    /** Una voce: il codice da leggere e come mostrarla. */
    private abstract class Item {
        final int tab;
        final int[] codes;

        Item(int tab, int... codes) {
            this.tab = tab;
            this.codes = codes;
            items.get(tab).add(this);
        }

        abstract void show();
    }

    /** valore attuale di un codice: la scelta appena fatta (per qualche secondo) o quello letto */
    private int value(int getCode) {
        long until = heldUntil.get(getCode, 0);
        if (until > SystemClock.uptimeMillis()) return held.get(getCode);
        return read.get(getCode, UNKNOWN);
    }

    private int writeSeq;
    private final android.util.SparseIntArray lastSeq = new android.util.SparseIntArray();

    private void write(int getCode, int setCode, int shownValue, int writeValue) {
        held.put(getCode, shownValue);
        heldUntil.put(getCode, SystemClock.uptimeMillis() + HOLD_MS);
        showAll();
        work().post(() -> vehicle.settingSet(setCode, writeValue));
        work().postDelayed(this::pollOnce, 900);
        // verifica nel log: l'auto ha preso il valore? Riletto dopo 2,5 s, solo se nel frattempo non è stata fatta
        // un'altra scelta sulla stessa voce (altrimenti vale la verifica dell'ultima)
        final int seq = ++writeSeq;
        lastSeq.put(getCode, seq);
        work().postDelayed(() -> {
            if (lastSeq.get(getCode) != seq) return;
            int back = vehicle.settingGet(getCode);
            com.mg4.launcher.svc.Diag.put("veicolo.verifica." + setCode, "scritto " + writeValue + " · letto " + getCode
                    + " = " + (back == UNKNOWN ? "nessuna risposta" : String.valueOf(back))
                    + (back == shownValue ? " · OK" : " · NON preso (atteso " + shownValue + ")"));
        }, 2500);
    }

    // ---- limitatore (23/11/2026, chat B): l'auto lo rifiutava senza dirlo. Log di un tester (<codice auto>, 18:23: scritto 3,
    // letto 0) e dell'utente (dall'11/11, scritto 2, letto 0): i codici 79/80 sono giusti (77/78 avviso limite e 81/82
    // ACC/TJA, vicini, funzionano), ma in entrambe le auto la leva del cruise era su ACC (utente, 1) o TJA (un tester, 2).
    // Con la leva su ACC/TJA l'auto non prende il limitatore: prima si mette ACC/TJA su spento (4), con conferma.
    // Se l'auto non lo prende lo stesso, si rimette la leva com'era, la scelta torna indietro e compare un avviso.
    // Spegnendo il limitatore, la leva torna come prima (ACC o TJA).

    /** ACC/TJA com'era prima che il limitatore lo spegnesse (1 o 2), 0 se non è stato spento da Rivela */
    private static final String K_ACC_BEFORE = "limitatore_acc_prima";

    private static String accName(int v) {
        return v == 1 ? "ACC" : v == 2 ? "TJA" : v == ACC_TJA_OFF ? tr("spento", "off") : "?";
    }

    /** stato del limitatore e dei segnali collegati, per il log */
    private String limiterState() {
        VehicleClient.State st = vehicle.last();
        float kmh = VehicleClient.speedKmh();
        return "limitatore " + vehicle.settingGet(G_LIMITER) + " · ACC/TJA " + vehicle.settingGet(G_ACC_TJA)
                + " · accensione " + (st == null ? "?" : st.ignition) + " · marcia " + (st == null ? "?" : st.gear)
                + " · " + (Float.isNaN(kmh) ? "velocità ?" : Math.round(kmh) + " km/h");
    }

    private void askLimiter(int to) {
        int val = LIMITER_VALS[to];
        float kmh = VehicleClient.speedKmh();
        if (val != 0 && !(kmh <= 6f)) {   // in movimento (o velocità non nota): si sceglie da fermi
            Confirm.show(host.overlay(), t, tr("Limitatore", "Limiter"),
                    tr("Il limitatore si sceglie con l'auto ferma.", "The limiter can only be chosen with the car stopped."),
                    tr("Chiudi", "Close"), tr("Ho capito", "OK"), () -> { });
            return;
        }
        work().post(() -> {
            int acc = vehicle.settingGet(G_ACC_TJA);
            post(() -> {
                if (val != 0 && (acc == 1 || acc == 2)) {
                    Confirm.show(host.overlay(), t, tr("Usare la leva per il limitatore?", "Use the lever for the limiter?"),
                            tr("Il limitatore e il cruise adattivo usano la stessa leva, che ora è su " + accName(acc)
                                    + ". Rivela la passa al limitatore e spegne " + accName(acc)
                                    + ". Rimettendo il limitatore su «Spento», torna " + accName(acc) + ".",
                                    "The limiter and adaptive cruise share the same lever, now set to " + accName(acc)
                                    + ". Rivela moves it to the limiter and switches " + accName(acc)
                                    + " off. Setting the limiter back to «Off» restores " + accName(acc) + "."),
                            L.s(R.string.btn_cancel), tr("Usa il limitatore", "Use the limiter"), () -> setLimiter(val, acc));
                } else setLimiter(val, acc);
            });
        });
    }

    /** scrive il limitatore (spegnendo prima ACC/TJA se serve), verifica e, se l'auto non lo prende, torna indietro */
    private void setLimiter(int val, int accBefore) {
        held.put(G_LIMITER, val);
        heldUntil.put(G_LIMITER, SystemClock.uptimeMillis() + 8000);
        showAll();
        android.content.SharedPreferences sp = getContext().getSharedPreferences("veicolo", Context.MODE_PRIVATE);
        work().post(() -> {
            com.mg4.launcher.svc.Diag.put("limitatore.prima", "scelto " + val + " · " + limiterState());
            boolean accOff = val != 0 && (accBefore == 1 || accBefore == 2);
            if (accOff) {
                vehicle.settingSet(S_ACC_TJA, ACC_TJA_OFF);
                sp.edit().putInt(K_ACC_BEFORE, accBefore).apply();
                SystemClock.sleep(1000);
            }
            vehicle.settingSet(S_LIMITER, val);
            SystemClock.sleep(2500);
            int back = vehicle.settingGet(G_LIMITER);
            String after = limiterState();
            boolean ok = back == val;
            com.mg4.launcher.svc.Diag.put("limitatore.dopo", (ok ? "preso" : "NON preso") + " · " + after);
            int restore = 0;
            if (val == 0) {
                // spento: la leva torna come prima (ACC o TJA), se l'aveva spenta Rivela
                int was = sp.getInt(K_ACC_BEFORE, 0);
                if (ok && (was == 1 || was == 2) && vehicle.settingGet(G_ACC_TJA) == ACC_TJA_OFF) {
                    vehicle.settingSet(S_ACC_TJA, was);
                    restore = was;
                    com.mg4.launcher.svc.Diag.put("limitatore.leva", "rimessa " + accName(was));
                }
                if (ok) sp.edit().remove(K_ACC_BEFORE).apply();
            } else if (!ok && accOff) {
                vehicle.settingSet(S_ACC_TJA, accBefore);   // non preso: la leva com'era
                sp.edit().remove(K_ACC_BEFORE).apply();
                com.mg4.launcher.svc.Diag.put("limitatore.leva", "rimessa " + accName(accBefore) + " (limitatore non preso)");
            }
            final int restored = restore;
            post(() -> {
                heldUntil.delete(G_LIMITER);   // si mostra quello che dice l'auto
                work().post(this::pollOnce);
                if (!ok) {
                    Confirm.show(host.overlay(), t, tr("L'auto non ha preso il limitatore", "The car did not accept the limiter"),
                            tr("Il limitatore è rimasto com'era" + (accOff ? " e la leva è tornata su " + accName(accBefore) : "")
                                    + ". Prova con l'auto accesa (Ready), ferma in P. Se non va ancora, usa le impostazioni MG.",
                                    "The limiter stayed as it was" + (accOff ? " and the lever is back on " + accName(accBefore) : "")
                                    + ". Try with the car on (Ready), stopped in P. If it still fails, use the MG settings."),
                            tr("Chiudi", "Close"), tr("Ho capito", "OK"), () -> { });
                } else if (val != 0 && accOff) {
                    Confirm.toast(host.overlay(), t, tr("Limitatore attivo · " + accName(accBefore) + " spento",
                            "Limiter on · " + accName(accBefore) + " off"));
                } else if (restored != 0) {
                    Confirm.toast(host.overlay(), t, tr("Limitatore spento · leva di nuovo su " + accName(restored),
                            "Limiter off · lever back on " + accName(restored)));
                }
            });
        });
    }

    interface Guard {
        void check(int from, int to, Runnable go);
    }

    /** Scelta tra più valori (chip in riga). */
    private final class Choice extends Item {
        final String[] labels;
        final int[] readVals, writeVals;
        final int set;
        final TextView[] chips;
        Guard guard;
        boolean forceOff;

        Choice(int tab, int get, int set, String[] labels, int[] readVals, int[] writeVals) {
            super(tab, get);
            this.set = set;
            this.labels = labels;
            this.readVals = readVals;
            this.writeVals = writeVals;
            chips = new TextView[labels.length];
        }

        int index() {
            if (isStar() && com.mg4.launcher.svc.StarKeys.onePedal(getContext(), set == S_STAR_R)) return STAR_ONE_PEDAL;
            int v = value(codes[0]);
            for (int i = 0; i < readVals.length; i++) if (readVals[i] == v) return i;
            return -1;
        }

        View view(Context c, int hDp) {
            LinearLayout r = Ui.row(c);
            for (int i = 0; i < labels.length; i++) {
                final int k = i;
                TextView tv = Ui.oneLine(Ui.text(c, labels[i], 21, WHITE, Ui.MEDIUM));
                tv.setGravity(Gravity.CENTER);
                tv.setClickable(true);
                tv.setOnClickListener(v -> pick(k));
                chips[i] = tv;
                r.addView(tv, Ui.margins(Ui.lpWeight(0, dp(hDp), 1), i == 0 ? 0 : dp(10), 0, 0, 0));
            }
            return r;
        }

        boolean isStar() {
            return set == S_STAR_L || set == S_STAR_R;
        }

        /** 21/11/2026: le scelte come schede sfumate con l'auto (modalità di guida, come nell'app MG nuova) */
        DriveModeCards[] cards;

        View cardsView(Context c, int hDp, int[] colors) {
            LinearLayout r = Ui.row(c);
            cards = new DriveModeCards[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int k = i;
                DriveModeCards cv = new DriveModeCards(c, labels[i], colors[i], prefs.carColorIndex(), prefs.blackRoof());
                cv.setClickable(true);
                cv.setOnClickListener(v -> pick(k));
                cv.setContentDescription(labels[i]);
                cards[i] = cv;
                r.addView(cv, Ui.margins(Ui.lpWeight(0, dp(hDp), 1), i == 0 ? 0 : dp(2), 0, 0, 0));
            }
            return r;
        }

        void pick(int k) {
            int from = index();
            if (from == k || forceOff) return;
            if (isStar()) {   // 03/12/2026: One pedal sta nel launcher (StarKeys), le altre scelte nell'auto
                boolean right = set == S_STAR_R;
                com.mg4.launcher.svc.Diag.put("volante.stella", (right ? "destra" : "sinistra") + " → " + labels[k]
                        + (k == STAR_ONE_PEDAL ? " (nel launcher)" : " (scritto " + writeVals[k] + ")")
                        + ", prima " + (from < 0 ? "?" : labels[from]));
                if (from == STAR_ONE_PEDAL) com.mg4.launcher.svc.StarKeys.setOnePedal(getContext(), right, false);
                if (k == STAR_ONE_PEDAL) {
                    // nell'auto la stella va sul valore 1, che non fa niente (prova del 03/12 08:21): se il launcher non
                    // prendesse il tasto non parte nessuna funzione. Con 1 la stella destra arriva come 286 (log 08:22),
                    // mentre su 360° tutte e due arrivano come 17 (log 12:50): serve per distinguerle.
                    com.mg4.launcher.svc.StarKeys.setOnePedal(getContext(), right, true);
                    write(codes[0], set, STAR_CAR_IDLE, STAR_CAR_IDLE);
                    return;
                }
                if (from == STAR_ONE_PEDAL && value(codes[0]) == readVals[k]) {   // l'auto ha già quella funzione
                    showAll();
                    return;
                }
            }
            Runnable go = () -> write(codes[0], set, readVals[k], writeVals[k]);
            if (guard != null) guard.check(from, k, go);
            else go.run();
        }

        @Override
        void show() {
            int sel = index();
            boolean ok = sel >= 0 && !forceOff;
            if (cards != null) {
                for (int i = 0; i < cards.length; i++) {
                    boolean on = i == sel;
                    cards[i].setSelected2(on);
                    cards[i].setAlpha(ok || on ? 1f : 0.45f);
                    cards[i].setEnabled(ok);
                }
                return;
            }
            for (int i = 0; i < chips.length; i++) {
                boolean on = i == sel;
                chips[i].setBackground(on ? Ui.round(forceOff ? 0x661F6BFF : BLUE, dp(18)) : NewHomeView.chipBg(CHIP, dp(18)));
                chips[i].setAlpha(ok || on ? 1f : 0.45f);
                chips[i].setEnabled(ok);
            }
        }
    }

    /** Interruttore: valori letti per acceso/spento e valori da scrivere. */
    private final class Toggle extends Item {
        final int set, wOn, wOff;
        final int[] onVals, offVals;
        Switch sw;
        View row;
        /** valore letto che vuol dire «l'auto non ha questa funzione»: la voce si nasconde (come l'app MG) */
        int absent = Integer.MAX_VALUE;

        Toggle absentWhen(int v) {
            absent = v;
            return this;
        }

        /** 1.0.1.116: spiegazione (SafetyInfo) col tasto «i» accanto al titolo; -1 = nessuna */
        int info = -1;

        Toggle info(int id) {
            info = id;
            return this;
        }

        Toggle(int tab, int get, int set, int[] onVals, int[] offVals, int wOn, int wOff) {
            super(tab, get);
            this.set = set;
            this.onVals = onVals;
            this.offVals = offVals;
            this.wOn = wOn;
            this.wOff = wOff;
        }

        Boolean state() {
            int v = value(codes[0]);
            for (int x : onVals) if (x == v) return Boolean.TRUE;
            for (int x : offVals) if (x == v) return Boolean.FALSE;
            return null;
        }

        View view(Context c, String title, String sub, int icon, boolean glassBg) {
            LinearLayout r = Ui.row(c);
            r.setPadding(dp(icon != 0 ? 18 : 20), 0, dp(16), 0);
            r.setBackground(glassBg ? glass(24) : NewHomeView.chipBg(CHIP, dp(20)));
            if (icon != 0) r.addView(Ui.icon(c, icon, WHITE, 30), Ui.margins(new LayoutParams(dp(30), dp(30)), 0, 0, dp(14), 0));
            LinearLayout tx = Ui.column(c);
            if (info < 0) tx.addView(Ui.oneLine(Ui.text(c, title, 21, WHITE, Ui.MEDIUM)));
            else {
                LinearLayout tr = Ui.row(c);
                tr.addView(Ui.oneLine(Ui.text(c, title, 21, WHITE, Ui.MEDIUM)));
                tr.addView(SafetyInfo.button(c, host.overlay(), t, info, 32), Ui.margins(new LayoutParams(dp(32), dp(32)), dp(10), 0, 0, 0));
                tx.addView(tr);
            }
            if (sub != null) tx.addView(Ui.oneLine(Ui.text(c, sub, 15, DIM, Ui.REGULAR)), Ui.margins(new LayoutParams(-2, -2), 0, dp(2), 0, 0));
            r.addView(tx, Ui.lpWeight(0, -2, 1));
            sw = new Switch(c);
            r.addView(sw, Ui.margins(new LayoutParams(dp(78), dp(42)), dp(10), 0, 0, 0));
            r.setClickable(true);
            r.setOnClickListener(v -> {
                Boolean s = state();
                if (s == null) return;
                boolean on = !s;
                write(codes[0], set, on ? onVals[0] : offVals[0], on ? wOn : wOff);
            });
            row = r;
            return r;
        }

        @Override
        void show() {
            Boolean s = state();
            row.setVisibility(value(codes[0]) == absent ? GONE : VISIBLE);
            sw.set(s != null && s);
            row.setAlpha(s == null ? 0.45f : 1f);
            row.setEnabled(s != null);
        }
    }

    /** Chip che si accende e si spegne (suono e vibrazione della corsia): lettura e scrittura 2 acceso, 1 spento. */
    private final class ChipToggle extends Item {
        final int set;
        final String label;
        TextView tv;

        ChipToggle(int tab, int get, int set, String label) {
            super(tab, get);
            this.set = set;
            this.label = label;
        }

        View view(Context c) {
            tv = Ui.oneLine(Ui.text(c, label, 21, WHITE, Ui.MEDIUM));
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(18), 0, dp(18), 0);
            tv.setMinWidth(dp(96));
            tv.setClickable(true);
            tv.setOnClickListener(v -> {
                int x = value(codes[0]);
                if (x != 1 && x != 2) return;
                int n = x == 2 ? 1 : 2;
                write(codes[0], set, n, n);
            });
            return tv;
        }

        @Override
        void show() {
            int x = value(codes[0]);
            tv.setBackground(x == 2 ? Ui.round(BLUE, dp(18)) : NewHomeView.chipBg(CHIP, dp(18)));
            tv.setAlpha(x == 1 || x == 2 ? 1f : 0.45f);
        }
    }

    /**
     * Collisione anteriore: «Avviso» o «Avviso + frenata automatica (AEB)». Lettura: avviso 0 n.d., 1 spento,
     * 2 acceso; frenata 2 attiva. Per togliere la frenata: auto quasi ferma (≤ 6 km/h) e conferma, come l'app MG.
     */
    private final class Fcw extends Item {
        final TextView[] chips = new TextView[2];

        Fcw() {
            super(TAB_SAFETY, G_FCW, G_AEB);
        }

        int index() {
            int a = value(G_FCW), b = value(G_AEB);
            if (a != 2) return -1;
            return b == 2 ? 1 : 0;
        }

        View view(Context c) {
            LinearLayout r = Ui.row(c);
            String[] l = {tr("Solo avviso", "Warning only"), tr("Avviso e frenata automatica", "Warning + automatic braking")};
            for (int i = 0; i < 2; i++) {
                final int k = i;
                TextView tv = Ui.oneLine(Ui.text(c, l[i], 21, WHITE, Ui.MEDIUM));
                tv.setGravity(Gravity.CENTER);
                tv.setClickable(true);
                tv.setOnClickListener(v -> pick(k));
                chips[i] = tv;
                r.addView(tv, Ui.margins(Ui.lpWeight(0, dp(46), 1), i == 0 ? 0 : dp(10), 0, 0, 0));
            }
            return r;
        }

        void pick(int k) {
            int from = index();
            if (from < 0 || from == k) return;
            if (k == 1) {
                write(G_FCW, S_FCW, 2, 2);
                write(G_AEB, S_AEB, 2, 2);
                return;
            }
            float kmh = VehicleClient.speedKmh();
            if (!(kmh <= 6f)) {   // in movimento (o velocità non nota): come l'app MG, non si spegne
                Confirm.show(host.overlay(), t, tr("Frenata automatica", "Automatic braking"),
                        tr("La frenata automatica d'emergenza si può spegnere solo con l'auto ferma.",
                                "Automatic emergency braking can only be switched off with the car stopped."),
                        tr("Chiudi", "Close"), tr("Ho capito", "OK"), () -> { });
                return;
            }
            Confirm.show(host.overlay(), t, tr("Spegnere la frenata automatica?", "Switch automatic braking off?"),
                    tr("Resta solo l'avviso di collisione: l'auto non frenerà da sola.",
                            "Only the collision warning stays: the car won't brake by itself."),
                    L.s(R.string.btn_cancel), tr("Spegni", "Switch off"), () -> {
                        write(G_FCW, S_FCW, 2, 2);
                        write(G_AEB, S_AEB, 1, 1);
                    });
        }

        @Override
        void show() {
            int sel = index();
            for (int i = 0; i < 2; i++) {
                chips[i].setBackground(i == sel ? Ui.round(BLUE, dp(18)) : NewHomeView.chipBg(CHIP, dp(18)));
                chips[i].setAlpha(sel >= 0 ? 1f : 0.45f);
            }
        }
    }

    /** «Trova la mia auto»: interruttore (0/1) e tipo (0 lampeggio, 1 lampeggio + clacson). */
    private final class FindCar extends Item {
        final TextView[] chips = new TextView[3];

        FindCar() {
            super(TAB_LIGHTS, G_FIND_SW, G_FIND);
        }

        int index() {
            int s = value(G_FIND_SW), k = value(G_FIND);
            if (s == 0) return 0;
            if (s == 1 && (k == 0 || k == 1)) return k + 1;
            return -1;
        }

        View view(Context c) {
            LinearLayout r = Ui.row(c);
            String[] l = {"OFF", tr("Lampeggiante", "Flashing"), tr("Lampeggiante + clacson", "Flashing + horn")};
            for (int i = 0; i < 3; i++) {
                final int k = i;
                TextView tv = Ui.oneLine(Ui.text(c, l[i], 21, WHITE, Ui.MEDIUM));
                tv.setGravity(Gravity.CENTER);
                tv.setClickable(true);
                tv.setOnClickListener(v -> pick(k));
                chips[i] = tv;
                r.addView(tv, Ui.margins(Ui.lpWeight(0, dp(58), i == 2 ? 1.6f : 1), i == 0 ? 0 : dp(10), 0, 0, 0));
            }
            return r;
        }

        void pick(int k) {
            int from = index();
            if (from < 0 || from == k) return;
            if (k == 0) { write(G_FIND_SW, S_FIND_SW, 0, 0); return; }
            // come l'app MG: se è spento si accende e basta (il tipo resta quello di prima), altrimenti si cambia il tipo
            if (value(G_FIND_SW) != 1) write(G_FIND_SW, S_FIND_SW, 1, 1);
            else write(G_FIND, S_FIND, k - 1, k - 1);
        }

        @Override
        void show() {
            int sel = index();
            for (int i = 0; i < 3; i++) {
                chips[i].setBackground(i == sel ? Ui.round(BLUE, dp(18)) : NewHomeView.chipBg(CHIP, dp(18)));
                chips[i].setAlpha(sel >= 0 ? 1f : 0.45f);
            }
        }
    }

    /** Interruttore blu/vetro con il pallino bianco (come le impostazioni). */
    private static final class Switch extends View {
        private boolean on;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Switch(Context c) {
            super(c);
        }

        void set(boolean v) {
            if (v == on) return;
            on = v;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), pad = h * 5f / 42f, d = h - 2 * pad;
            r.set(0, 0, w, h);
            p.setColor(on ? BLUE : 0x4DFFFFFF);
            cv.drawRoundRect(r, h / 2, h / 2, p);
            p.setColor(WHITE);
            cv.drawCircle(on ? w - pad - d / 2 : pad + d / 2, h / 2, d / 2, p);
        }
    }

    // =========================================================================================
    // Stato
    // =========================================================================================

    public int tab() {
        return tab;
    }

    public void setTab(int k) {
        tab = Math.max(0, Math.min(3, k));
        for (int i = 0; i < 4; i++) {
            boolean on = i == tab;
            View b = (View) tabTv[i].getParent();
            b.setBackground(on ? Ui.round(BLUE, dp(21)) : Ui.pressable(getContext(), 0, 21, t));
            pages[i].setVisibility(on ? VISIBLE : GONE);
        }
        if (car != null) car.setPaused(paused || tab != TAB_DRIVE);
        if (fx != null) fx.setRunning(!paused && tab == TAB_DRIVE);
        showAll();
        pollOnce();
    }

    /** Schermata nascosta (altra pagina, impostazioni sopra, app in secondo piano): niente letture né 3D. */
    public void setPaused(boolean p) {
        if (p == paused) return;
        paused = p;
        if (car != null) car.setPaused(p || tab != TAB_DRIVE);
        if (fx != null) fx.setRunning(!p && tab == TAB_DRIVE);
        main.removeCallbacks(poll);
        if (!p) {
            firstPoll = true;
            poll.run();
        }
    }

    public void applyCarLook() {
        if (car != null) car.setLook(Prefs.CAR_COLOR_VALUES[prefs.carColorIndex()], prefs.blackRoof());
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            main.removeCallbacks(this);
            if (paused || !isAttachedToWindow()) return;
            pollOnce();
            main.postDelayed(this, POLL_MS);
        }
    };

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!paused) poll.run();
        if (fx != null) fx.setRunning(!paused && tab == TAB_DRIVE);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        main.removeCallbacks(poll);
        if (car != null) car.setPaused(true);
        if (fx != null) fx.setRunning(false);
    }

    /** legge (in un thread a parte) i valori della scheda che si vede e la ridisegna */
    private void pollOnce() {
        final int k = tab;
        final List<Integer> codes = new ArrayList<>();
        for (int j = 0; j < items.size(); j++) {
            if (j != k && !firstPoll) continue;
            for (Item it : items.get(j)) for (int cd : it.codes) if (!codes.contains(cd)) codes.add(cd);
        }
        firstPoll = false;
        work().post(() -> {
            final int[] vals = new int[codes.size()];
            for (int i = 0; i < vals.length; i++) vals[i] = vehicle.settingGet(codes.get(i));
            main.post(() -> {
                for (int i = 0; i < vals.length; i++) {
                    int cd = codes.get(i), old = read.get(cd, UNKNOWN - 1);
                    if (old != vals[i]) com.mg4.launcher.svc.Diag.put("veicolo.valore." + cd,
                            vals[i] == UNKNOWN ? "nessuna risposta" : String.valueOf(vals[i]));
                    read.put(cd, vals[i]);
                    synchronized (LAST) { LAST.put(cd, vals[i]); }
                }
                showAll();
            });
        });
    }

    private void showAll() {
        for (Item it : items.get(tab)) it.show();
        if (tab == TAB_DRIVE && driveMode != null) {
            int i = driveMode.index();
            modePill.setText(i >= 0 ? driveMode.labels[i] : tr("Modalità di guida", "Drive mode"));
            if (fx != null) fx.setMode(fxMode());
            boolean custom = value(G_DRIVE) == MODE_CUSTOM;
            for (Choice ch : customRows) {
                ch.forceOff = !custom;
                ch.show();
            }
        }
    }

    /** animazione da mostrare: la modalità letta; con Personalizzata quella della potenza scelta */
    private int fxMode() {
        switch (value(G_DRIVE)) {
            case 6: return DriveModeFx.SNOW;
            case 2: return DriveModeFx.ECO;
            case 3: return DriveModeFx.NORMAL;
            case 4: return DriveModeFx.SPORT;
            case MODE_CUSTOM: {
                int pw = value(G_POWER);
                return pw == 1 ? DriveModeFx.ECO : pw == 3 ? DriveModeFx.SPORT : DriveModeFx.NORMAL;
            }
            default: return DriveModeFx.NONE;
        }
    }

    private static synchronized Handler work() {
        if (work == null) {
            HandlerThread th = new HandlerThread("mg4-veicolo");
            th.start();
            work = new Handler(th.getLooper());
        }
        return work;
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private static String tr(String it, String en) {
        return L.it() ? it : en;
    }
}
