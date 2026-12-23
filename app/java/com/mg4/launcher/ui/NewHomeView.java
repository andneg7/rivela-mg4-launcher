package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.apps.IconStyler;
import com.mg4.launcher.svc.ConnClient;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.NavClient;
import com.mg4.launcher.svc.VehicleClient;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;

/**
 * Versione privata: home "Nuova" (Impostazioni › Aspetto › Disposizione home).
 * Sfondo al tramonto, schede di vetro (Batteria, Clima, Media, Auto 3D), barra in basso come l'originale MG
 * (sedili e volante ai lati; Navigazione, Musica, Auto, Telefono, CarPlay/AA, 360 al centro) e trattini di pagina.
 * Musica e Auto aprono le loro schermate al posto delle schede (la barra resta); un secondo tocco o il tasto Home
 * tornano alle schede.
 */
public final class NewHomeView extends LinearLayout implements HomeScreen {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF;
    // vetro di giorno: velo scuro al 45% (prima bianco al 20%: sugli sfondi chiari il testo bianco non si leggeva)
    private static final int GLASS = 0x73101828, GLASS_LINE = 0x52FFFFFF, CHIP = 0x2EFFFFFF, CHIP_ON = 0xF2FFFFFF;
    private static final int ACCENT = 0xFF6B4FA0, HEAT = 0xFFFF7A3D, RING = 0xFF7CF0B4, BLUE = 0xFF1F6BFF, FOG_ON = 0xFFFFB020;
    private static final String HVAC_PKG = "com.saicmotor.hmi.hvac", HVAC_CLS = "com.saicmotor.hmi.hvac.HvacActivity";

    private final Theme t;
    private final Prefs prefs;
    private final HomeHost host;
    private final VehicleClient vehicle;
    private final MediaClient media;
    private final boolean rhd;

    // stato
    private TextView clockTv, dateTv, outTv, netTv;
    /** 18/12/2026 (l'utente): flussi d'aria del clima (parabrezza, viso, piedi) fra ricircolo e data, solo quelli attivi */
    private LinearLayout flowBox;
    private final View[] flowIv = new View[5];   // vetro, viso, piedi, «Auto» (da sola) e «tutti e tre» (icona unica)
    private int flowShown = -1;
    private int flowComboRes;   // disegno oggi sull'icona unica (tre flussi o una delle tre coppie)
    private TextView altTv;   // 16/11: altitudine GPS sul livello del mare, in alto, ben staccata a sinistra del ricircolo
    private LinearLayout altBox;   // simbolo della montagna + metri
    private boolean altOn;
    private ImageView loopIv;   // 1.0.1.148: stato del ricircolo in alto, a sinistra della data
    private ImageView btIv, wifiIv;
    private ImageView wlcIv;   // chat T 07/12/2026: telefono sul caricatore wireless (stato 2 bianca, 5 arancione)
    /** icone dei messaggi fra altitudine e ricircolo (Chat T, l'utente 30/11/2026): WhatsApp, Telegram, SMS dal telefono */
    private LinearLayout msgBox;
    private final ImageView[] msgIv = new ImageView[3];
    /** riquadro con mittente e testo dei messaggi, aperto toccando un'icona (Chat T 01/12/2026, ui/MsgPanel) */
    private View msgPanel;
    private int msgPanelApp = -1;
    private final Runnable msgUpdate = this::updateMsgIcons;
    // brano corrente / fonte attiva in alto a sinistra
    private LinearLayout npBox;
    private ImageView npIcon;
    private TextView npTitle, npSub;
    private FrameLayout content;
    private HomeGrid grid;          // 28/11: griglia 8 colonne × 2 righe (HomeGrid)
    private View screen;            // schermata aperta al posto delle schede (Musica o Auto), null = schede
    private int screenKind;         // 1 musica, 2 auto
    private VehicleClient.State lastV;
    private int lastAutoAir = -1;   // per l'avviso quando cambia il volume dell'aria in AUTO
    private MediaClient.State lastM;

    // batteria
    private Ring ring;
    private TextView socTv, kmTv, statusTv, limitTv;
    private LinearLayout tripBox;   // «Viaggio» della Batteria (07/12)
    private TextView tripKwhTv, tripKmTv, tripUnitTv;
    private View batTopGap, batBottomGap;   // spazi sopra l'anello e sopra i tasti della Batteria
    /** riquadro «+x kWh» della ricarica (in corso o ultima, finché la spina è attaccata) */
    private LinearLayout kwhBox;
    private TextView kwhTv;
    private ImageView kwhIcon;
    private int kwhStyle = -1;
    private FrameLayout chargeBtn, lockBtn;
    /** riga dei tasti ricarica/presa: visibile solo con la Batteria a piena altezza */
    private LinearLayout batButtons;
    /** 28/11 (l'utente): Batteria a mezza altezza (220 × 259): parti che cambiano misura o spariscono */
    private boolean batHalf;
    private TextView batTitle, batPct;
    private FrameLayout ringBox;
    private LinearLayout batPanel;
    // clima (nella barra in basso)
    private TextView fanTv, tempTv;
    private FanIcon fanIv;
    /** tre tacche sotto la «A»: volume dell'aria in AUTO (24/11/2026, chat N) */
    private Notches autoNotches;
    private View fanMid;
    /** volume dell'aria scelto qui col tocco lungo, mostrato finché l'auto conferma */
    private int localAutoAir = -1;
    private long localAutoAirUntil;
    private View autoAirPop;
    private int localTemp = -1, localFan = -1;
    private long localFanUntil, autoUntil, offUntil;
    private long localTempUntil;
    // media (scheda)
    private TextView mSrcTv, mTitle, mSub, mPos, mDur, mBand;
    private ImageView mSrcIcon, mArt, mArtIcon, mPlay;
    private Bars.Progress mProg;
    private LinearLayout mTimes;
    private String coverKey = "";
    // auto 3D
    private Car3DView car3d;
    private FrameLayout carFrame;      // scheda Auto della home (contiene la vista 3D, se accesa)
    private View carFlat;              // al posto dell'auto 3D quando l'opzione è spenta
    /** auto 3D a schermo intero (null se non aperta) */
    private Car3DView car3dBig;
    private MyCarScreen myCarScreen;
    private HeatButton heatChip;         // chat B 05/12: interruttore del riscaldamento batteria sulla scheda Auto
    private ImageView opdBtn, lkaBtn;   // chat B 11/12: tasti tondi One pedal e mantenimento corsia (LKA) accanto al riscaldamento batteria
    private int opdShown = -2, lkaShown = -2;   // 1 acceso, 0 spento, -1 nascosto
    private boolean opdBlocked;             // One pedal non attivabile adesso (in carica, sistema, condizioni)
    private long assistHoldUntil;           // dopo un tocco non si ridisegna dalla lettura finché l'auto non ha preso il valore
    private LinearLayout stateBanner;     // chat B 14/12: banner con nome e stato dopo il tocco di uno dei tre tasti della scheda Auto
    private TextView sbName, sbState;
    private final Runnable stateBannerHide = this::hideStateBanner;
    private int heatChipShown = -2;     // ultimo stato disegnato (1 acceso, 0 spento, -1 nascosto)
    /** chat B 04/12: spia rossa ( P ) in alto a sinistra quando la marcia è in P */
    private ParkTelltale parkLamp;
    private boolean parkShown;
    private FrameLayout fogBtn;
    private FrameLayout heatBox, opdBox, lkaBox;   // chat B 12/12 (l'utente): i tre tasti della scheda Auto stanno in un tasto di vetro come il retronebbia
    /** chat B 27/11: chiave inglese del tagliando sulla scheda Auto (arancione vicino, rossa scaduto), controllo ogni minuto */
    private ImageView serviceIv;
    private com.mg4.launcher.svc.Tagliando serviceData;
    private long serviceCheckAt;
    /** 28/11 (l'utente): la chiave rossa lampeggia 10 s a ogni avvio (il launcher riparte a ogni accensione dell'auto),
     *  solo con la home davvero davanti; se la home va dietro prima della fine, riparte da capo al ritorno */
    private android.animation.ObjectAnimator serviceBlink;
    private static boolean serviceBlinked;
    private int serviceLevel = com.mg4.launcher.svc.Tagliando.LEVEL_OK;
    // barra
    private FrameLayout seatL, seatR, wheelBtn, homeBtn, musicBtn, carBtn, projBtn;
    private LinearLayout seatLDots, seatRDots, wheelDots;
    private LinearLayout dots;
    private View barView;
    // schermata media
    private MediaScreen2 mediaScreen;
    private EnergyScreen energyScreen;
    private VehicleScreen vehicleScreen;
    /**
     * 19/11: schermata Veicolo preparata una volta e riusata (prima si costruiva a ogni tocco: ~0,6 s di attesa nel
     * video di un tester). Si prepara da sola poco dopo la comparsa della home, se nessuna schermata è aperta.
     */
    private VehicleScreen vehicleReady;
    private final Runnable prepareVehicle = () -> {
        if (vehicleReady != null || !isAttachedToWindow() || screen != null) return;
        long t0 = android.os.SystemClock.uptimeMillis();
        vehicleReady = newVehicleScreen();
        com.mg4.launcher.svc.Diag.put("veicolo.preparata", "in " + (android.os.SystemClock.uptimeMillis() - t0) + " ms");
    };

    private VehicleScreen newVehicleScreen() {
        return new VehicleScreen(getContext(), t, prefs, host, vehicle);
    }
    private android.widget.PopupWindow srcPopup;

    public NewHomeView(Context c, Theme t, Prefs prefs, HomeHost host, VehicleClient vehicle, MediaClient media, NavClient nav) {
        super(c);
        this.media = media;
        this.vehicle = vehicle;
        this.host = host;
        this.prefs = prefs;
        this.t = t;
        boolean carRhd = com.mg4.launcher.svc.CarFeatures.isRightHandDrive(c);
        String side = prefs.driveSide();
        rhd = Prefs.DRIVE_RIGHT.equals(side) || (Prefs.DRIVE_AUTO.equals(side) && carRhd);
        setOrientation(VERTICAL);
        setPadding(dp(24), dp(8), dp(24), dp(10));
        applyWallpaperVeil(prefs);
        // 22/11/2026: velo scuro sfumato dietro la barra in alto, solo di giorno e solo sugli sfondi chiari
        // (sparisce con la notte insieme agli altri vetri: 6 colori dall'alto, a zero dopo ~1/5 dello schermo)
        if (dayTopVeil > 0) {
            GradientDrawable veil = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[6]);
            int top = (dayTopVeil << 24) | (GLASS & 0xFFFFFF);
            Live lv = new Live(veil, new int[]{top, 0, 0, 0, 0, 0}, new int[6], 0, 0, 0);
            lv.apply(nightMix);
            addLive(lv);
            setBackground(veil);
        }

        addView(buildStatus(c), new LayoutParams(-1, dp(52)));
        content = new FrameLayout(c);
        addView(content, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(6), 0, 0));
        grid = new HomeGrid(c);
        content.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        View tb = buildBattery(c), tm = buildMediaTile(c), tc = buildCarTile(c);
        // 1.0.1.131: riquadro Meteo (tocco = schermata Meteo), largo come Batteria
        WeatherTile tw = new WeatherTile(c);
        tw.setClickable(true);
        tw.setOnClickListener(v -> host.launch("com.mg4.launcher", "com.mg4.launcher.WeatherActivity"));
        // 28/11 (l'utente, 23:00): misure della griglia e disposizione di base Batteria 1, Meteo 1, Auto, Navigazione 2,
        // Musica 2. 23:53: nessun riquadro si allarga o si stringe da solo. 29/11 00:10: l'Auto ha due misure, scelte a
        // mano in «sposta»: 2 colonne a piena altezza (456 × 535, di serie) o a mezza (456 × 259).
        // Prima Batteria e Meteo erano 240, Musica 520, Auto 824.
        // Chat T 28/11 (l'utente): riquadro Navigazione 2 colonne con le indicazioni di MG4Link (tocco = Android Auto)
        // Chat T 29/11 (l'utente): con MG4Link 2.2.8-beta11 il riquadro mostra la mappa di Android Auto (MapCardView)
        View tn = new MapCardView(c, vehicle, () -> { if (media != null) media.openProjection(); });
        // 29/11 (l'utente, Chat B): riquadro Gomme 1×1 (220 × 259) con le 4 pressioni; tocco = «La tua MG4»
        TyresTile tg = new TyresTile(c);
        tg.setClickable(true);
        tg.setOnClickListener(v -> toggleScreen(2));
        tyresTile = tg;
        for (View v : new View[]{tw, tb, tm, tc, tn, tg}) v.setLayoutParams(new LayoutParams(0, -1));
        grid.setSpan(tb, 1, HomeGrid.FULL);
        grid.setSpan(tm, 2, HomeGrid.FULL);
        grid.setSpan(tw, 1, HomeGrid.FULL);
        applyAutoSize(tc, savedSize("auto", "2"));
        applyNavSize(tn, savedSize("navigazione", "2"));   // 29/11 (l'utente): anche la Navigazione si ridimensiona
        keys.put(tb, "batteria");
        keys.put(tm, "media");
        keys.put(tc, "auto");
        keys.put(tw, "meteo");
        keys.put(tn, "navigazione");
        keys.put(tg, "gomme");
        grid.setSpan(tg, 1, HomeGrid.HALF);
        // il riquadro Gomme è nuovo: resta nascosto finché non lo si mette con «Aggiungi riquadro» (la home di chi
        // aggiorna non cambia). Dopo la prima volta la sua cella è in tilePos e la scelta resta quella dell'utente.
        if (!("," + prefs.tilePos()).contains(",gomme:") && !java.util.Arrays.asList(prefs.tileHidden().split(",")).contains("gomme"))
            prefs.setTileHidden(prefs.tileHidden().isEmpty() ? "gomme" : prefs.tileHidden() + ",gomme");
        weatherTile = tw;
        // 28/11 (l'utente): Batteria e Meteo si possono mettere a mezza altezza (in «sposta», tasto in basso a destra)
        java.util.List<String> halves = java.util.Arrays.asList(prefs.tileHalf().split(","));
        for (View v : new View[]{tb, tw, tm}) if (halves.contains(keys.get(v))) applyTileHalf(v, true);
        // ordine salvato prima del Meteo: il nuovo riquadro va subito prima di Auto
        String to = prefs.tileOrder();
        if (to != null && !to.isEmpty() && !to.contains("meteo")) to = to.contains("auto") ? to.replace("auto", "meteo,auto") : to + ",meteo";
        // ordine di serie di prima, mai cambiato a mano: passa alla disposizione nuova
        if ("batteria,media,meteo,auto".equals(to)) to = "";
        // ordine salvato prima della Navigazione: il nuovo riquadro va subito prima della Musica
        if (to != null && !to.isEmpty() && !to.contains("navigazione")) to = to.contains("media") ? to.replace("media", "navigazione,media") : to + ",navigazione";
        for (View v : ordered(new View[]{tb, tw, tc, tn, tm, tg}, to)) grid.addView(v);
        // 1.0.1.132: riquadri removibili. Suggerimento se sono tutti nascosti (pressione lunga = «sposta» per rimetterli)
        emptyHint = Ui.text(c, tr("Nessun riquadro · tieni premuto qui e tocca «Aggiungi riquadro»",
                "No tiles · press and hold here, then tap \"Add tile\""), 22, SUB, Ui.REGULAR);
        emptyHint.setGravity(Gravity.CENTER);
        content.addView(emptyHint, 0, new FrameLayout.LayoutParams(-1, -1));
        applyHidden();
        loadPositions();   // 29/11: ogni riquadro nella sua cella (spazi vuoti ammessi)

        // trattini di pagina (home = primo acceso)
        dots = Ui.row(c);
        dots.setGravity(Gravity.CENTER);
        for (int i = 0; i < 2; i++) {
            View d = new View(c);
            dots.addView(d, Ui.margins(new LayoutParams(dp(30), dp(5)), i == 0 ? 0 : dp(8), 0, 0, 0));
        }
        setPage(0);
        addView(dots, Ui.margins(new LayoutParams(-1, dp(5)), 0, dp(10), 0, 0));
        barView = buildBar(c);
        addView(barView, Ui.margins(new LayoutParams(-1, dp(90)), 0, dp(4), 0, 0));
        markBar();
        // 1.0.1.124: pressione lunga su uno spazio vuoto = modalità «sposta» (come sugli smartphone)
        OnLongClickListener edit = v -> { startEdit(); return true; };
        setOnLongClickListener(edit);
        getChildAt(0).setOnLongClickListener(edit);   // riga in alto (fra brano e ora)
        grid.setOnLongClickListener(edit);
        dots.setOnLongClickListener(edit);
        for (int i = 0; i < grid.getChildCount(); i++) grid.getChildAt(i).setOnLongClickListener(edit);   // fondo delle schede
        barLongPress();
        updateClock();
        applyCarLook();
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private static String tr(String it, String en) {
        return L.it() ? it : en;
    }

    /** vetro di notte (come il mockup notte): blu scuro più coprente, bordo azzurrino tenue */
    private static final int GLASS_NIGHT = 0x6B0C163A, GLASS_LINE_NIGHT = 0x29A0BEFF;
    /** miscela giorno/notte attuale (0 tramonto … 1 notte, vedi NightFade) */
    private static float nightMix;
    /** 22/11/2026: vetro di giorno e velo in alto secondo lo sfondo scelto (Prefs.WALL_DAY_GLASS / WALL_DAY_TOP) */
    static int dayGlass = GLASS;
    private static int dayTopVeil = 0;

    /** Legge dallo sfondo scelto quanto scurire di giorno vetri e barra in alto (si chiama prima di costruire). */
    public static void applyWallpaperVeil(Prefs p) {
        int w = p.wallpaperRaw();   // 24/11/2026: anche gli sfondi personali (valori di mezzo, vedi Walls)
        int a = Walls.dayGlass(p, w);
        dayGlass = (a << 24) | (GLASS & 0xFFFFFF);
        dayTopVeil = Walls.dayTop(p, w);
    }
    /**
     * Sfondi vivi (vetri, chip, righe, pulsanti, tendine): al cambio della miscela si ricolorano senza ricostruire
     * niente. Ogni voce tiene i colori del giorno e della notte (riempimento, eventuale sfumatura e bordo).
     */
    private static final class Live {
        final java.lang.ref.WeakReference<GradientDrawable> g;
        int[] day, night;
        final int lineDay, lineNight, linePx;

        Live(GradientDrawable g, int[] day, int[] night, int lineDay, int lineNight, int linePx) {
            this.g = new java.lang.ref.WeakReference<>(g);
            this.day = day; this.night = night;
            this.lineDay = lineDay; this.lineNight = lineNight; this.linePx = linePx;
        }

        /** applica i colori per la miscela k; false se il disegno non esiste piu' */
        boolean apply(float k) {
            GradientDrawable d = g.get();
            if (d == null) return false;
            if (day.length == 1) d.setColor(mixArgb(day[0], night[0], k));
            else {
                int[] c = new int[day.length];
                for (int i = 0; i < c.length; i++) c[i] = mixArgb(day[i], night[i], k);
                d.setColors(c);
            }
            if (linePx > 0) d.setStroke(linePx, mixArgb(lineDay, lineNight, k));
            return true;
        }
    }

    private static final java.util.ArrayList<Live> live = new java.util.ArrayList<>();
    /** le voci morte si tolgono quando la lista raddoppia (le liste di stazioni creano molte righe) */
    private static int livePrune = 64;

    private static void addLive(Live e) {
        if (live.size() >= livePrune) {
            for (int i = live.size() - 1; i >= 0; i--) if (live.get(i).g.get() == null) live.remove(i);
            livePrune = Math.max(64, live.size() * 2);
        }
        live.add(e);
    }

    static GradientDrawable glass(Context c, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Ui.dp(c, r));
        int px = Math.max(1, Ui.dp(c, 1));
        Live e = new Live(g, new int[]{dayGlass}, new int[]{GLASS_NIGHT}, GLASS_LINE, GLASS_LINE_NIGHT, px);
        e.apply(nightMix);
        addLive(e);
        return g;
    }

    static float nightMix() {
        return nightMix;
    }

    /**
     * Versione notturna di un colore pensato per il giorno (come i mockup notte): i bianchi traslucidi di chip, righe,
     * pulsanti tondi e segmenti diventano un azzurro tenue e meno coprente; il bianco quasi pieno dei selezionati
     * un bianco azzurrino meno abbagliante (il testo scuro sopra resta leggibile). Gli altri colori restano.
     */
    static int nightOf(int day) {
        int a = day >>> 24;
        if ((day & 0xFFFFFF) != 0xFFFFFF || a == 0) return day;
        if (a >= 0xC0) return (a << 24) | 0xD8E2FF;
        return (Math.round(a * 0.62f) << 24) | 0xB4C8FF;
    }

    /** colore del giorno adattato alla miscela attuale (per disegni su Canvas: si chiama in onDraw) */
    static int tint(int day) {
        return nightMix <= 0f ? day : mixArgb(day, nightOf(day), nightMix);
    }

    /** Riquadro arrotondato che segue giorno/notte (sostituisce Ui.round per chip e pillole traslucide). */
    static GradientDrawable chipBg(int day, float radiusPx) {
        GradientDrawable g = Ui.round(tint(day), radiusPx);
        if (nightOf(day) != day) addLive(new Live(g, new int[]{day}, new int[]{nightOf(day)}, 0, 0, 0));
        return g;
    }

    /** Come chipBg ma con bordo (anche il bordo bianco traslucido diventa azzurro di notte). */
    static GradientDrawable chipBg(int day, float radiusPx, int lineDay, int linePx) {
        GradientDrawable g = Ui.round(tint(day), radiusPx);
        g.setStroke(linePx, tint(lineDay));
        addLive(new Live(g, new int[]{day}, new int[]{nightOf(day)}, lineDay, nightOf(lineDay), linePx));
        return g;
    }

    /** Come Ui.pressable (riquadro con effetto al tocco) ma che segue giorno/notte. */
    static android.graphics.drawable.Drawable pressChip(Context c, int day, float radiusDp, Theme t) {
        int r = Ui.dp(c, radiusDp);
        int ripple = t.day ? 0x22000000 : 0x33FFFFFF;
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple),
                android.graphics.Color.alpha(day) == 0 ? null : chipBg(day, r), Ui.round(0xFFFFFFFF, r));
    }

    /**
     * Registra un disegno con colori propri per giorno e notte (tendine, pannello rapido): un colore o una sfumatura,
     * bordo facoltativo (linePx 0 = nessuno). Applica subito la miscela attuale.
     */
    static GradientDrawable trackMix(GradientDrawable g, int[] day, int[] night, int lineDay, int lineNight, int linePx) {
        Live e = new Live(g, day, night, lineDay, lineNight, linePx);
        e.apply(nightMix);
        addLive(e);
        return g;
    }

    /** Cambia il colore del giorno di un disegno registrato (es. casuale/ripeti: blu se acceso, chip se spento). */
    static void setChipColor(GradientDrawable g, int day) {
        for (int i = live.size() - 1; i >= 0; i--) {
            Live e = live.get(i);
            if (e.g.get() == g) {
                e.day = new int[]{day};
                e.night = new int[]{nightOf(day)};
                e.apply(nightMix);
                return;
            }
        }
        g.setColor(tint(day));
        addLive(new Live(g, new int[]{day}, new int[]{nightOf(day)}, 0, 0, 0));
    }

    /** viste da ridisegnare al cambio della miscela (disegni su Canvas che usano tint()) */
    private static final java.util.ArrayList<java.lang.ref.WeakReference<View>> liveViews = new java.util.ArrayList<>();

    static void trackView(View v) {
        for (int i = liveViews.size() - 1; i >= 0; i--) if (liveViews.get(i).get() == null) liveViews.remove(i);
        liveViews.add(new java.lang.ref.WeakReference<>(v));
    }

    /** Imposta la miscela giorno/notte e ricolora vetri, chip e tendine già creati (chiamato al più ogni 30 s). */
    public static void setNightMix(float m) {
        m = Math.max(0f, Math.min(1f, m));
        if (Math.abs(m - nightMix) < 0.002f) return;
        nightMix = m;
        for (int i = live.size() - 1; i >= 0; i--) if (!live.get(i).apply(m)) live.remove(i);
        for (int i = liveViews.size() - 1; i >= 0; i--) {
            View v = liveViews.get(i).get();
            if (v == null) liveViews.remove(i); else v.invalidate();
        }
    }

    static int mixArgb(int a, int b, float k) {
        if (k <= 0f) return a;
        if (k >= 1f) return b;
        int r = 0;
        for (int sh = 0; sh <= 24; sh += 8) {
            int x = (a >>> sh) & 0xFF, y = (b >>> sh) & 0xFF;
            r |= (Math.round(x + (y - x) * k) & 0xFF) << sh;
        }
        return r;
    }

    private android.graphics.drawable.Drawable press(int color, float r) {
        return pressChip(getContext(), color, r, t);
    }

    private ImageView icon(int res, int color, int size) {
        ImageView iv = Ui.icon(getContext(), res, color, size);
        return iv;
    }

    // =========================================================================================
    // Riga di stato
    // =========================================================================================

    private View buildStatus(Context c) {
        FrameLayout f = new FrameLayout(c);
        // a sinistra: brano corrente (titolo e artista) o, senza brano, la fonte attiva
        npBox = Ui.row(c);
        npBox.setGravity(Gravity.CENTER_VERTICAL);
        npIcon = icon(R.drawable.ic_bar_note, WHITE, 28);
        npBox.addView(npIcon, new LayoutParams(dp(28), dp(28)));
        LinearLayout np = Ui.column(c);
        npTitle = Ui.oneLine(Ui.text(c, "", 24, WHITE, Ui.MEDIUM));
        npTitle.setIncludeFontPadding(false);
        npSub = Ui.oneLine(Ui.text(c, "", 18, SUB, Ui.REGULAR));
        npSub.setIncludeFontPadding(false);
        np.addView(npTitle);
        np.addView(npSub, Ui.margins(new LayoutParams(-2, -2), 0, dp(3), 0, 0));
        npBox.addView(np, Ui.margins(new LayoutParams(dp(560), -2), dp(12), 0, 0, 0));
        npBox.setClickable(true);
        npBox.setOnClickListener(v -> toggleScreen(1));
        npBox.setVisibility(GONE);
        f.addView(npBox, new FrameLayout.LayoutParams(dp(620), -1, Gravity.START | Gravity.CENTER_VERTICAL));
        // retronebbia (l'utente 12/12): tasto di vetro nell'angolo in alto a sinistra della home, 52 × 52 (alto come la riga), icona 30;
        // vetro uguale a quello dei widget; ambra se acceso. Il brano in corso scorre a destra di 68 px quando il tasto c'è.
        fogBtn = new FrameLayout(c);
        fogBtn.setClickable(true);
        fogBtn.setContentDescription(L.s(R.string.fog_rear));
        fogBtn.setOnClickListener(v -> {
            tapAnim(fogBtn, fogBtn.getChildAt(0));
            vehicle.toggleRearFog();
        });
        fogBtn.addView(icon(R.drawable.ic_fog_rear, WHITE, 30), new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        fogBtn.setBackground(fogBg(false));
        fogBtn.setVisibility(GONE);
        f.addView(fogBtn, new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.START | Gravity.CENTER_VERTICAL));
        // a destra: data, temperatura esterna, Bluetooth, Wi-Fi + rete, ora
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        // 1.0.1.148: stato del ricircolo a sinistra della data (richiesta dell'utente)
        // 1.0.1.151: +25 % (da 55 a 69 dp) e toccabile: cambia il ricircolo come il pulsante del clima
        // (interno → aria esterna → automatico); effetto al tocco rotondo, nessuno sfondo
        // 16/11: contorno leggermente più spesso (icone _grassetto, ripassate di 0,4; richiesta dell'utente)
        // 16/11: altitudine GPS (richiesta dell'utente): stessa misura della pagina Impostazioni › Sistema › GPS
        altBox = Ui.row(c);
        altBox.setGravity(Gravity.CENTER_VERTICAL);
        altBox.addView(icon(R.drawable.ic_altitudine, SUB, 30), Ui.margins(new LayoutParams(dp(30), dp(30)), 0, 0, dp(8), 0));
        altTv = Ui.oneLine(Ui.text(c, "", 30, SUB, Ui.REGULAR));
        altTv.setShadowLayer(dp(4), 0, dp(1.5f), 0x73000000);   // 22/11/2026: si legge anche sugli sfondi chiari
        altBox.addView(altTv);
        altBox.setVisibility(INVISIBLE);
        // 30/11/2026 (l'utente 19:49): un'icona per app con messaggi da leggere, come sul cellulare, nello spazio vuoto
        // fra l'altitudine e il ricircolo (prima solo margine di 26 + 160): ora una casella larga uguale con le icone al
        // centro, così altitudine e ricircolo non si spostano. Numeri dall'app del telefono via Bluetooth (svc/MsgProbe);
        // icone bianche come l'ora, 42 dp (l'utente 30/11 20:06: a 28 si vedevano a fatica); 3 icone = 146 px, 20 liberi per lato
        msgBox = Ui.row(c);
        msgBox.setGravity(Gravity.CENTER_VERTICAL);
        // 30/11 20:37 (l'utente): a scelta (Impostazioni › Home › Barra in alto): bianche, disegno colorato, oppure
        // cerchio pieno colorato col disegno bianco dentro (62 %: imbottitura 8 px per lato)
        int[] msgRes = {R.drawable.ic_msg_whatsapp, R.drawable.ic_msg_telegram, R.drawable.ic_msg_sms};
        String[] msgName = {"WhatsApp", "Telegram", "SMS"};
        int[] msgColor = {0xFF25D366, 0xFF2AABEE, 0xFFFF9F0A};   // verde WhatsApp, azzurro Telegram, arancio SMS
        int msgStyle = com.mg4.launcher.svc.MsgProbe.iconStyle(c);
        boolean circle = msgStyle == com.mg4.launcher.svc.MsgProbe.STYLE_CIRCLE;
        boolean colored = msgStyle == com.mg4.launcher.svc.MsgProbe.STYLE_COLORED;
        for (int i = 0; i < 3; i++) {
            msgIv[i] = icon(msgRes[i], colored ? msgColor[i] : WHITE, 42);
            if (circle) {
                android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
                dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                dot.setColor(msgColor[i]);
                msgIv[i].setBackground(dot);
                msgIv[i].setPadding(dp(8), dp(8), dp(8), dp(8));
            }
            msgIv[i].setContentDescription(msgName[i]);
            // 01/12/2026 (l'utente: «Mittente e testo»): un tocco apre gli ultimi messaggi di quell'app
            final int app = i;
            msgIv[i].setClickable(true);
            msgIv[i].setOnClickListener(v -> openMsgPanel(v, app, msgName[app], msgRes[app], msgColor[app]));
            msgIv[i].setVisibility(GONE);
            msgBox.addView(msgIv[i], Ui.margins(new LayoutParams(dp(42), dp(42)), i == 0 ? 0 : dp(10), 0, 0, 0));
        }
        msgBox.setVisibility(GONE);
        // 02/12/2026 (l'utente, mock-up «Proposta»): icone dei messaggi a sinistra del tasto foto, foto e altitudine spostati
        // a destra nello spazio che prima era vuoto (casella 186 fra altitudine e ricircolo, ora 50). Ordine: messaggi
        // (3 icone = 146), 24, foto 52, 24, altitudine, 50, ricircolo. Senza messaggi la casella è GONE e foto e
        // altitudine restano dove sono (il gruppo è allineato a destra). Caso peggiore col brano in corso (fino a x 644)
        // e data inglese più larga: vedi l'anteprima del thread «Chat T · posizione notifiche messaggi in home».
        r.addView(msgBox, Ui.margins(new LayoutParams(-2, -2), 0, 0, dp(24), 0));
        r.addView(altBox, Ui.margins(new LayoutParams(-2, -2), 0, 0, dp(MSG_ALT_GAP), 0));
        loopIv = icon(R.drawable.ic_ricircolo_mg_auto_grassetto, SUB, 69);
        loopIv.setVisibility(GONE);
        loopIv.setClickable(true);
        loopIv.setBackground(press(0x00000000, 35));
        loopIv.setContentDescription(tr("Ricircolo dell'aria", "Air recirculation"));
        loopIv.setOnClickListener(v -> {
            loopIv.animate().cancel();
            loopIv.setScaleX(0.8f);
            loopIv.setScaleY(0.8f);
            loopIv.animate().scaleX(1f).scaleY(1f).setDuration(220).start();
            vehicle.toggleRecirc();
        });
        // 1.0.1.148: staccata dalla data di circa 1 cm in più (schermo 10,25": ~79 px per cm); cresce verso sinistra
        r.addView(loopIv, Ui.margins(new LayoutParams(dp(69), dp(69)), 0, 0, dp(97), 0));
        // 18/12/2026 (l'utente): stato dei flussi del clima fra ricircolo e data, con le icone del pannello clima
        // (iso_vetro, iso_viso, iso_piedi): 32 px, 8 px fra una e l'altra, solo quelle attive (fino a 112 px).
        // Il vuoto fra ricircolo e data (97 px) li ospita; con tre icone serve 16 + 112 + 16 = 144 px (vedi setFlowGap)
        flowBox = Ui.row(c);
        flowBox.setGravity(Gravity.CENTER_VERTICAL);
        int[] flowRes = {R.drawable.iso_vetro, R.drawable.iso_viso, R.drawable.iso_piedi, R.drawable.iso_auto};
        for (int i = 0; i < 4; i++) {
            if (i < 3) {
                flowIv[i] = icon(flowRes[i], SUB, 32);
                flowIv[i].setVisibility(GONE);
                flowBox.addView(flowIv[i], new LayoutParams(dp(32), dp(32)));
            } else {
                // flusso automatico (l'utente 19/12, opzione 7): omino senza freccia + «A» scritta come nel pannello clima
                LinearLayout ab = Ui.row(c);
                ab.setGravity(Gravity.CENTER_VERTICAL);
                ab.addView(icon(flowRes[3], SUB, 32), new LayoutParams(dp(32), dp(32)));
                TextView at = Ui.oneLine(Ui.text(c, "A", 30, SUB, Ui.REGULAR));
                at.setIncludeFontPadding(false);
                ab.addView(at, Ui.margins(new LayoutParams(-2, -2), dp(-4), 0, 0, 0));
                ab.setVisibility(GONE);
                flowIv[3] = ab;
                flowBox.addView(ab, new LayoutParams(-2, dp(32)));
            }
        }
        // 19/12/2026 (l'utente): con tre flussi insieme basta una sola icona (come nel pannello clima di serie);
        // 20/12/2026: lo stesso per ogni coppia (vetro+viso, vetro+piedi, viso+piedi), disegno scelto in onVehicle
        flowComboRes = R.drawable.iso_tutti;
        flowIv[4] = icon(flowComboRes, SUB, 36);
        flowIv[4].setVisibility(GONE);
        flowBox.addView(flowIv[4], new LayoutParams(dp(36), dp(36)));
        flowBox.setVisibility(GONE);
        r.addView(flowBox, Ui.margins(new LayoutParams(-2, -2), 0, 0, dp(16), 0));
        dateTv = Ui.text(c, "", 29, SUB, Ui.REGULAR);
        dateTv.setShadowLayer(dp(4), 0, dp(1.5f), 0x73000000);   // 22/11/2026: si legge anche sugli sfondi chiari
        // l'icona si allinea al centro delle cifre della data (non al riquadro del testo, che ha spazio sopra per gli accenti)
        r.addOnLayoutChangeListener((v, l, t, rr, b, ol, ot, orr, ob) -> {
            if (dateTv.getHeight() == 0 || loopIv.getHeight() == 0) return;
            android.graphics.Rect cap = new android.graphics.Rect();
            dateTv.getPaint().getTextBounds("0", 0, 1, cap);
            float mid = dateTv.getTop() + dateTv.getBaseline() + cap.exactCenterY();
            float dy = mid - (loopIv.getTop() + loopIv.getHeight() / 2f);
            if (Math.abs(loopIv.getTranslationY() - dy) > 0.5f) loopIv.setTranslationY(dy);
            flowBox.setTranslationY(dy);   // flussi alla stessa altezza del ricircolo
        });
        r.addView(dateTv, Ui.margins(new LayoutParams(-2, -2), 0, 0, dp(110), 0));
        outTv = Ui.text(c, "", 36, SUB, Ui.REGULAR);   // 20/11: +20% (era 30), richiesta dell'utente
        outTv.setShadowLayer(dp(4), 0, dp(1.5f), 0x73000000);   // 22/11/2026: si legge anche sugli sfondi chiari
        r.addView(outTv, Ui.margins(new LayoutParams(-2, -2), 0, 0, dp(26), 0));
        // 07/12/2026 (l'utente, Chat T): telefono sul caricatore wireless, 28 px + 12 di margine (la riga scorre di 40 px)
        wlcIv = icon(R.drawable.ic_phone_charge, WHITE, 28);
        wlcIv.setVisibility(GONE);
        r.addView(wlcIv, Ui.margins(new LayoutParams(dp(28), dp(28)), 0, 0, dp(12), 0));
        btIv = icon(R.drawable.ic_bluetooth, SUB, 28);
        r.addView(btIv, Ui.margins(new LayoutParams(dp(28), dp(28)), 0, 0, dp(22), 0));
        wifiIv = icon(R.drawable.ic_wifi, SUB, 28);
        r.addView(wifiIv, Ui.margins(new LayoutParams(dp(28), dp(28)), 0, 0, dp(8), 0));
        netTv = Ui.text(c, "", 24, SUB, Ui.REGULAR);
        netTv.setShadowLayer(dp(4), 0, dp(1.5f), 0x73000000);   // 22/11/2026: si legge anche sugli sfondi chiari
        r.addView(netTv, Ui.margins(new LayoutParams(-2, -2), 0, 0, dp(18), 0));
        clockTv = Ui.text(c, "", 40, WHITE, Ui.MEDIUM);
        clockTv.setShadowLayer(dp(4), 0, dp(1.5f), 0x73000000);   // 22/11/2026: si legge anche sugli sfondi chiari
        clockTv.setIncludeFontPadding(false);
        r.addView(clockTv);
        // 21/12/2026 (l'utente): toccando l'orologio si apre «Ora e data»; il tocco vale su tutta l'altezza della riga
        clockTv.setContentDescription(tr("Ora e data", "Time and date"));
        clockTv.setOnClickListener(v -> toggleScreen(6));
        r.addOnLayoutChangeListener((v, l, top, rr, b, ol, ot, orr, ob) -> r.setTouchDelegate(new android.view.TouchDelegate(
                new android.graphics.Rect(clockTv.getLeft() - dp(16), 0, r.getWidth(), r.getHeight()), clockTv)));
        btIv.setVisibility(GONE);
        wifiIv.setVisibility(GONE);
        f.addView(r, new FrameLayout.LayoutParams(-2, -1, Gravity.END | Gravity.CENTER_VERTICAL));
        return f;
    }

    // =========================================================================================
    // Batteria
    // =========================================================================================

    /**
     * Anello della batteria (senza tacca del limite: il limite si imposta in Energia); un tocco apre Energia.
     */
    static final class Ring extends View {
        interface OnLimit {
            void preview(int pct);

            void commit(int pct);
        }

        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG), knobLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float value = -1;
        private int limit = -1;          // % (40..100), -1 = sconosciuto: niente maniglia
        private int dragLimit = -1;
        boolean dragging;
        private boolean moved;
        private float downX, downY;
        private final RectF r = new RectF();
        OnLimit onLimit;
        Runnable onTap;

        Ring(Context c) {
            super(c);
            float w = Ui.dp(c, 13);
            bg.setStyle(Paint.Style.STROKE);
            bg.setStrokeWidth(w);
            bg.setColor(0x47FFFFFF);
            fg.setStyle(Paint.Style.STROKE);
            fg.setStrokeWidth(w);
            fg.setStrokeCap(Paint.Cap.ROUND);
            fg.setColor(RING);
            knob.setColor(BLUE);
            knobLine.setStyle(Paint.Style.STROKE);
            knobLine.setStrokeWidth(Ui.dp(c, 3));
            knobLine.setColor(WHITE);
            trackView(this);
        }

        /** spessore della linea (13 a piena altezza, 10 a mezza) */
        void setStroke(float px) {
            bg.setStrokeWidth(px);
            fg.setStrokeWidth(px);
            invalidate();
        }

        void set(float v, int color) {
            value = v;
            fg.setColor(color);
            invalidate();
        }

        // pulsazione in ricarica (chat E 02/12): animatore attivo solo in ricarica e a vista, tolto alla chiusura
        private boolean pulse;
        private float pulseT = 1f;
        private android.animation.ValueAnimator pulser;

        void setPulse(boolean on) {
            if (on == pulse) return;
            pulse = on;
            syncPulse();
        }

        private void syncPulse() {
            boolean run = pulse && isAttachedToWindow() && getWindowVisibility() == VISIBLE;
            if (run && pulser == null) {
                pulser = android.animation.ValueAnimator.ofFloat(0f, 1f);
                pulser.setDuration(1800);   // 07/12 (l'utente, «si vede poco»): più veloce e più marcata (era 2800 ms, opacità 0,55..1)
                pulser.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                pulser.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                pulser.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
                pulser.addUpdateListener(a -> {
                    pulseT = (Float) a.getAnimatedValue();
                    invalidate();
                });
                pulser.start();
            } else if (!run) {
                if (pulser != null) {
                    pulser.cancel();
                    pulser = null;
                }
                pulseT = 1f;
                invalidate();
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            syncPulse();
        }

        @Override protected void onWindowVisibilityChanged(int v) {
            super.onWindowVisibilityChanged(v);
            syncPulse();
        }

        @Override protected void onDetachedFromWindow() {
            if (pulser != null) {
                pulser.cancel();
                pulser = null;
            }
            super.onDetachedFromWindow();
        }

        void setLimit(int pct) {
            if (dragging || pct == limit) return;
            limit = pct;
            invalidate();
        }

        private float cx() { return getWidth() / 2f; }

        private float cy() { return getHeight() / 2f; }

        private float radius() {
            return Math.min(getWidth(), getHeight()) / 2f - bg.getStrokeWidth() / 2 - 1;
        }

        @Override
        protected void onDraw(Canvas c) {
            float rad = radius(), x = cx(), y = cy();
            r.set(x - rad, y - rad, x + rad, y + rad);
            bg.setColor(tint(0x47FFFFFF));   // pista: azzurra di notte
            c.drawArc(r, 0, 360, false, bg);
            // in ricarica l'arco pulsa: cambia solo l'opacità (0,2..1), la misura resta quella
            fg.setAlpha(pulse ? (int) (255 * (0.2f + 0.8f * pulseT)) : 255);
            if (value > 0) c.drawArc(r, -90, 360 * Math.min(1f, value), false, fg);
            // la tacca del limite non si disegna più sull'anello (il limite si cambia in Energia)
        }

        private int pctAt(float px, float py) {
            double deg = Math.toDegrees(Math.atan2(py - cy(), px - cx())) + 90;   // 0 in alto, senso orario
            if (deg < 0) deg += 360;
            double raw = deg / 3.6;
            if (raw < 20) return 100;              // appena oltre il punto più alto: resta a 100 %
            int p = (int) Math.round(raw / 10) * 10;
            return Math.max(40, Math.min(100, p));
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            float d = (float) Math.hypot(e.getX() - cx(), e.getY() - cy());
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    moved = false;
                    // la maniglia si prende solo sul pallino (o molto vicino), e solo se il limite è noto
                    dragging = false;
                    if (dragging) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                        dragLimit = limit;      // si muove solo trascinando
                        invalidate();
                    }
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (Math.hypot(e.getX() - downX, e.getY() - downY) > Ui.dp(getContext(), 8)) moved = true;
                    if (dragging && moved) {
                        int p = pctAt(e.getX(), e.getY());
                        if (p != dragLimit) {
                            dragLimit = p;
                            if (onLimit != null) onLimit.preview(p);
                            invalidate();
                        }
                    }
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    if (dragging) {
                        dragging = false;
                        if (moved && dragLimit != limit && onLimit != null) {
                            limit = dragLimit;
                            onLimit.commit(dragLimit);
                        } else if (!moved && onTap != null) onTap.run();
                        invalidate();
                    } else if (!moved && onTap != null) {
                        playSoundEffect(android.view.SoundEffectConstants.CLICK);
                        onTap.run();
                    }
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
                    dragging = false;          // annullato: nessun comando all'auto
                    if (onLimit != null && limit >= 40) onLimit.preview(limit);
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }
    }

    private View buildBattery(Context c) {
        LinearLayout p = Ui.column(c);
        p.setBackground(glass(c, 30));
        // 28/11: scheda larga 220 (griglia): margini laterali 17 perché l'anello (186) ci stia intero (220 − 2 × 17)
        p.setPadding(dp(17), dp(18), dp(17), dp(18));
        p.setGravity(Gravity.CENTER_HORIZONTAL);
        batPanel = p;
        batTitle = centerTitle(c, tr("Batteria", "Battery"), 23);
        p.addView(batTitle, new LayoutParams(-1, -2));
        // 28/11 (l'utente): anello e testi stanno al centro dello spazio tra il titolo e i tasti
        batTopGap = new View(c);
        p.addView(batTopGap, Ui.lpWeight(-1, 0, 0));   // 07/12 (l'utente): anello più in alto, niente spazio elastico sopra
        FrameLayout rw = new FrameLayout(c);
        ring = new Ring(c);
        rw.addView(ring, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout mid = Ui.row(c);
        mid.setGravity(Gravity.CENTER);
        // 21/11/2026 (utente): percentuale più grande del 20 %, uguale ai gradi del Meteo
        socTv = Ui.text(c, "—", 74, WHITE, Ui.LIGHT);
        socTv.setIncludeFontPadding(false);
        mid.addView(socTv, new LayoutParams(-2, -2));
        TextView pct = Ui.text(c, "%", 26, SUB, Ui.REGULAR);
        pct.setIncludeFontPadding(false);
        batPct = pct;
        mid.addView(pct, Ui.margins(new LayoutParams(-2, -2), dp(4), dp(10), 0, 0));
        rw.addView(mid, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        ring.onTap = () -> openEnergy(0);
        ring.onLimit = new Ring.OnLimit() {
            @Override
            public void preview(int v) {
                limitTv.setText(tr("Limite ", "Limit ") + v + "%");
            }

            @Override
            public void commit(int v) {
                limitTv.setText(tr("Limite ", "Limit ") + v + "%");
                vehicle.setChargeLimitCode((v - 40) / 10 + 1);
            }
        };
        ringBox = rw;
        // 29/11 (l'utente): margini più stretti per dare spazio ai testi della ricarica (prima 12 sopra l'anello)
        p.addView(rw, Ui.margins(new LayoutParams(dp(186), dp(186)), 0, dp(6), 0, 0));
        limitTv = Ui.text(c, "", 16, SUB, Ui.REGULAR);   // non mostrato: il limite di carica sta solo in Energia
        kmTv = Ui.text(c, "—", 34, WHITE, Ui.MEDIUM);
        p.addView(kmTv, new LayoutParams(-2, -2));
        // 07/12 (l'utente, mockup chat-e/viaggio-batteria): kWh e km del viaggio (dall'unità accesa) sotto i km di autonomia.
        // Conto a piena altezza, caso peggiore («123,4 kWh», «1234 km»): 18 + 31 + 192 + 14 + 45 + 14 + 81 + 10 + 78 + 18 = 501 su 535 (34 liberi);
        // larghezza: due colonne da 93, «123,4» a 26 sp ≈ 80. Sparisce con la spina o in ricarica (lì il conto resta 518 su 535).
        tripBox = Ui.column(c);
        tripBox.setGravity(Gravity.CENTER_HORIZONTAL);
        tripBox.addView(Ui.text(c, tr("Viaggio", "Trip"), 16, SUB, Ui.REGULAR), new LayoutParams(-2, -2));
        LinearLayout tr2 = Ui.row(c);
        tripKwhTv = tripCol(c, tr2, "kWh");
        View div = new View(c);
        div.setBackgroundColor(0x50FFFFFF);
        tr2.addView(div, Ui.margins(new LayoutParams(Math.max(1, dp(1)), dp(38)), 0, dp(4), 0, 0));
        tripKmTv = tripCol(c, tr2, "km");
        tripUnitTv = (TextView) ((LinearLayout) tripKmTv.getParent()).getChildAt(1);
        tripBox.addView(tr2, new LayoutParams(-1, -2));
        tripBox.setVisibility(GONE);
        p.addView(tripBox, Ui.margins(new LayoutParams(-1, -2), 0, dp(14), 0, 0));
        // 29/11 (l'utente, «si legge male»): stato della ricarica a 20 sp (prima 15) su due righe:
        // «In carica» sopra, «11,0 kW · 12h 59m» sotto (a 15 sp su una riga il caso peggiore era già tagliato)
        statusTv = Ui.text(c, "", 20, SUB, Ui.REGULAR);
        statusTv.setMaxLines(2);
        statusTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        statusTv.setGravity(Gravity.CENTER);
        p.addView(statusTv, Ui.margins(new LayoutParams(-1, -2), 0, dp(2), 0, 0));
        // energia caricata: in carica (azzurro) o ultima ricarica (neutro) finché la spina è attaccata
        kwhBox = Ui.row(c);
        kwhBox.setGravity(Gravity.CENTER);   // 29/11: contenuto al centro della pillola
        // 29/11: testi più grandi, icona e margini un po' più stretti (spazio per le scritte 186 − 10 − 8 − 20 − 6 = 142)
        kwhBox.setPadding(dp(10), 0, dp(8), 0);
        kwhIcon = new ImageView(c);
        kwhIcon.setImageResource(R.drawable.ic_bolt);
        kwhBox.addView(kwhIcon, new LayoutParams(dp(20), dp(20)));
        LinearLayout kc = Ui.column(c);
        LinearLayout kr = Ui.row(c);
        kr.setGravity(Gravity.BOTTOM);
        kwhTv = Ui.text(c, "", 30, WHITE, Ui.MEDIUM);   // 29/11 (l'utente): più grande, senza «in questa ricarica»
        kwhTv.setIncludeFontPadding(false);
        kr.addView(kwhTv, new LayoutParams(-2, -2));
        TextView unit = Ui.text(c, "kWh", 18, SUB, Ui.REGULAR);
        unit.setIncludeFontPadding(false);
        kr.addView(unit, Ui.margins(new LayoutParams(-2, -2), dp(5), 0, 0, dp(2)));
        kc.addView(kr, new LayoutParams(-2, -2));
        // 29/11 (l'utente): tolte le scritte «in questa ricarica» / «ultima ricarica» sotto i kWh
        kwhBox.addView(kc, Ui.margins(new LayoutParams(-2, -2), dp(6), 0, 0, 0));
        kwhBox.setOnClickListener(v -> openEnergy(0));
        kwhBox.setVisibility(GONE);
        p.addView(kwhBox, Ui.margins(new LayoutParams(-1, dp(60)), 0, dp(10), 0, 0));
        batBottomGap = new View(c);
        p.addView(batBottomGap, Ui.lpWeight(-1, 0, 1));
        // 29/11 (l'utente): i tasti avvia/ferma ricarica e sblocco presa solo nella Batteria a piena altezza
        // (a mezza altezza restano nascosti). Conto a piena altezza, caso peggiore con il riquadro dei kWh e lo stato
        // su due righe (29/11): 18 + 31 + 192 + 45 + 55 + 70 + 88 + 18 = 517 su 535 (18 liberi);
        // larghezza 78 + 14 + 78 = 170 su 186.
        chargeBtn = squareIcon(c, R.drawable.ic_charge_start, v -> startStop());
        chargeBtn.setContentDescription(tr("Avvia o ferma la ricarica", "Start or stop charging"));
        lockBtn = squareIcon(c, R.drawable.ic_lock_open, v -> unlockSocket());
        lockBtn.setContentDescription(tr("Sblocca la presa di ricarica", "Unlock the charging socket"));
        LinearLayout r1 = Ui.row(c);
        r1.setGravity(Gravity.CENTER);
        r1.addView(chargeBtn, new LayoutParams(dp(78), dp(78)));
        r1.addView(lockBtn, Ui.margins(new LayoutParams(dp(78), dp(78)), dp(14), 0, 0, 0));
        batButtons = r1;
        p.addView(r1, Ui.margins(new LayoutParams(-1, dp(78)), 0, dp(10), 0, 0));
        return p;
    }

    /** una colonna del «Viaggio»: valore sopra, unità sotto; ritorna il testo del valore */
    private TextView tripCol(Context c, LinearLayout row, String unit) {
        LinearLayout col = Ui.column(c);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView v = Ui.oneLine(Ui.text(c, "—", 26, WHITE, Ui.MEDIUM));
        v.setIncludeFontPadding(false);
        v.setGravity(Gravity.CENTER);
        col.addView(v, new LayoutParams(-1, -2));
        col.addView(Ui.text(c, unit, 16, SUB, Ui.REGULAR), new LayoutParams(-2, -2));
        row.addView(col, Ui.lpWeight(0, -2, 1));
        return v;
    }

    /**
     * 28/11 (l'utente): Batteria a piena altezza (220 × 535) o a mezza (220 × 259). A mezza: niente titolo né riga di
     * stato, anello 170 con «100 %» a 68 sp (in proporzione con quello grande), autonomia 28 sp (in ricarica al suo
     * posto «+12,3 kWh»), al centro. Conto: 14 + 170 + 4 + 37 + 14 = 239 su 259 (20 liberi).
     */
    private void setBatteryHalf(boolean half) {
        batHalf = half;
        // 29/11 (l'utente): a mezza altezza i km stanno al centro tra il fondo dell'anello e il bordo sotto del riquadro.
        // Anello fermo dov'era (14 + 12 = 26 dall'alto, fondo a 196); i km prendono tutto lo spazio sotto
        // (196 → 259, niente padding sotto) e si centrano lì: 63 px per il testo a 28 sp (≈ 37 px), 13 liberi sopra e sotto.
        batPanel.setPadding(dp(17), dp(half ? 14 : 18), dp(17), half ? 0 : dp(18));
        LayoutParams tg = (LayoutParams) batTopGap.getLayoutParams();
        tg.height = half ? dp(12) : 0;
        tg.weight = 0;
        batTopGap.setLayoutParams(tg);
        LayoutParams bg = (LayoutParams) batBottomGap.getLayoutParams();
        bg.weight = half ? 0 : 1;
        batBottomGap.setLayoutParams(bg);
        LayoutParams kl = (LayoutParams) kmTv.getLayoutParams();
        kl.height = half ? 0 : LayoutParams.WRAP_CONTENT;
        kl.weight = half ? 1 : 0;
        if (half) kl.topMargin = 0;
        kmTv.setLayoutParams(kl);
        kmTv.setGravity(half ? Gravity.CENTER : Gravity.NO_GRAVITY);
        batTitle.setVisibility(half ? GONE : VISIBLE);
        int ringSz = dp(half ? 170 : 186);
        LayoutParams rl = (LayoutParams) ringBox.getLayoutParams();
        rl.width = ringSz;
        rl.height = ringSz;
        rl.topMargin = half ? 0 : dp(6);
        ringBox.setLayoutParams(rl);
        ring.setStroke(dp(half ? 12 : 13));
        socTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, half ? 68 : 74);
        batPct.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, half ? 24 : 26);
        ((LayoutParams) batPct.getLayoutParams()).topMargin = dp(half ? 9 : 10);
        kmTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, half ? 28 : 34);
        statusTv.setVisibility(half ? GONE : VISIBLE);
        if (half) tripBox.setVisibility(GONE);
        if (half) kwhBox.setVisibility(GONE);
        batButtons.setVisibility(half ? GONE : VISIBLE);   // tasti solo a piena altezza (l'utente, 29/11)
        if (lastV != null) onVehicle(lastV);   // testi (km o kWh) secondo la misura nuova
    }

    /** tasto quadrato di vetro con un'icona (comandi della scheda batteria, retronebbia) */
    private FrameLayout squareIcon(Context c, int res, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(press(CHIP, 20));
        f.setClickable(true);
        f.setOnClickListener(l);
        f.addView(icon(res, WHITE, 34), new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
        return f;
    }

    /** titolo della scheda centrato (Batteria, Climatizzazione) */
    private TextView centerTitle(Context c, String s, float sp) {
        TextView tv = Ui.oneLine(Ui.text(c, s, sp, WHITE, Ui.MEDIUM));
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    private TextView title(Context c, String s) {
        TextView tv = Ui.oneLine(Ui.text(c, s, 20, WHITE, Ui.MEDIUM));
        return tv;
    }

    /** Avvia/ferma ricarica (o V2L), come il pulsante della home classica, con conferma. */
    private void startStop() {
        VehicleClient.State s = lastV;
        int mode = s != null && s.connected ? VehicleClient.plugMode(s) : 0;
        if (mode == 0) return;   // auto non collegata o cavo non inserito
        if (mode == 2) confirmV2l(s);
        else confirmCharge(s);
    }

    /** ricarica: chiede conferma e poi avvia o ferma */
    private void confirmCharge(VehicleClient.State s) {
        boolean on = s.chargeControl == VehicleClient.CTRL_START;
        Confirm.show(host.overlay(), t,
                L.s(on ? R.string.cb_charge_stop_title : R.string.cb_charge_start_title),
                L.s(on ? R.string.cb_charge_stop_msg : R.string.cb_charge_start_msg),
                L.s(R.string.btn_cancel), L.s(on ? R.string.cb_stop : R.string.cb_start),
                () -> vehicle.setCharging(!on));
    }

    /** V2L: con la batteria già sotto il limite di scarica si propone la pagina Energia dell'auto invece dell'avvio */
    private void confirmV2l(VehicleClient.State s) {
        boolean on = s.dischargeControl == VehicleClient.CTRL_START || VehicleClient.isDischarging(s.chargingStatus);
        boolean belowLimit = s.dischargeLimit > 0 && s.soc >= 0 && s.soc < s.dischargeLimit;
        if (!on && belowLimit) {
            Confirm.show(host.overlay(), t, L.s(R.string.cb_v2l_title), L.f(R.string.cb_v2l_low, s.dischargeLimit + "%"),
                    L.s(R.string.btn_cancel), L.s(R.string.cb_open_energy), () -> host.openEnergy("DischargeManagementFragment"));
            return;
        }
        Confirm.show(host.overlay(), t,
                L.s(on ? R.string.cb_v2l_stop_title : R.string.cb_v2l_start_title),
                L.s(on ? R.string.cb_v2l_stop_msg : R.string.cb_v2l_start_msg),
                L.s(R.string.btn_cancel), L.s(on ? R.string.cb_stop : R.string.cb_start),
                () -> vehicle.setDischarging(!on));
    }

    /**
     * Icona ufficiale di Android Auto presa dall'auto stessa (risorse del launcher MG o icona dell'app di proiezione),
     * senza ridisegnarla. null se non c'è: resta l'icona generica.
     */
    private static android.graphics.drawable.Drawable androidAutoIcon(Context c) {
        android.graphics.drawable.Drawable orig = com.mg4.launcher.svc.AllgoIcon.get(c);
        if (orig != null) {
            com.mg4.launcher.svc.Diag.put("barra.iconaAA", "apk originale AllGo");
            return orig;
        }
        android.content.pm.PackageManager pm = c.getPackageManager();
        String found = "nessuna";
        android.graphics.drawable.Drawable d = null;
        try {
            android.content.res.Resources r = pm.getResourcesForApplication("com.saicmotor.hmi.launcher");
            for (String n : new String[]{"ic_android_auto", "icon_android_auto", "android_auto", "ic_androidauto", "icon_androidauto",
                    "androidauto", "ic_aa", "icon_aa", "img_android_auto", "launcher_android_auto", "ic_app_android_auto"}) {
                int id = r.getIdentifier(n, "drawable", "com.saicmotor.hmi.launcher");
                if (id == 0) id = r.getIdentifier(n, "mipmap", "com.saicmotor.hmi.launcher");
                if (id != 0) {
                    d = r.getDrawable(id, null);
                    found = "launcher MG: " + n;
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        if (d == null) {
            try {
                d = pm.getApplicationIcon("com.allgo.app.androidauto");
                found = "app com.allgo.app.androidauto";
            } catch (Throwable ignored) {
            }
        }
        com.mg4.launcher.svc.Diag.put("barra.iconaAA", found);
        return d;
    }

    /** sblocco della presa: solo con l'auto collegata e la presa bloccata, altrimenti un avviso di attesa */
    private void unlockSocket() {
        VehicleClient.State s = lastV;
        boolean locked = s != null && s.connected && s.chargeLock > 0;
        String title = L.s(R.string.cb_unlock_title);
        if (locked) {
            Confirm.show(host.overlay(), t, title, L.s(R.string.cb_unlock_msg), L.s(R.string.btn_cancel), L.s(R.string.cb_unlock),
                    vehicle::unlockChargingSocket);
        } else {
            Confirm.notice(host.overlay(), t, title, "", new String[]{L.s(R.string.cb_unlock_wait)}, L.s(R.string.btn_ok), null);
        }
    }

    // =========================================================================================
    // Clima
    // =========================================================================================

    /**
     * Ventola nella barra in basso (come app127): freccia, icona e livello, freccia. Le frecce cambiano il livello con
     * l'animazione al tocco; un tocco sull'icona o sul numero apre il clima a schermo intero.
     */
    private View buildFanCtl(Context c) {
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER);
        final ImageView l = barArrow(c, R.drawable.ic_chev_left);
        final ImageView rr = barArrow(c, R.drawable.ic_chev_right);
        LinearLayout mid = Ui.row(c);
        mid.setGravity(Gravity.CENTER);
        mid.setClickable(true);
        // tocco sulla ventola: clima in AUTO; 19/11/2026 (richiesta dell'utente): se è già in AUTO («A»), il tocco
        // spegne il clima. Tocco lungo (24/11/2026, richiesta dell'utente): volume dell'aria in AUTO al gradino dopo
        // (basso → medio → alto), con le tre tacche sotto la «A» e un pop-up di vetro, al posto della finestra
        mid.setOnClickListener(v -> {
            tapAnim(fanIv, fanTv);
            VehicleClient.State s = lastV;
            boolean showsA = SystemClock.uptimeMillis() < autoUntil
                    || s != null && s.hvacPower == 1 && (s.autoOn == 1 || s.fanLevel == VehicleClient.FAN_AUTO);
            if (s != null && s.connected && showsA) {
                fanTv.setText("OFF");
                Same.textSize(fanTv, 26);
                localFanUntil = 0;
                autoUntil = 0;
                offUntil = SystemClock.uptimeMillis() + 5000;   // "OFF" resta finché l'auto conferma
                com.mg4.launcher.svc.Diag.put("clima.ventola", "tocco sulla A: clima spento");
                vehicle.setHvacPower(false);
            } else if (s != null && s.connected && s.autoOn != 1) {
                fanTv.setText("A");
                localFanUntil = 0;
                autoUntil = SystemClock.uptimeMillis() + 5000;   // "A" resta finché l'auto conferma
                vehicle.toggleAuto();
            } else if (s != null && s.connected && s.hvacPower != 1) {
                // secondo controllo chat A (19/11): clima spento con AUTO ancora in memoria nell'auto. Si vede «OFF» e
                // toggleAuto spegnerebbe l'AUTO invece di accendere: si riaccende il clima, che riparte in AUTO
                fanTv.setText("A");
                localFanUntil = 0;
                autoUntil = SystemClock.uptimeMillis() + 5000;
                com.mg4.launcher.svc.Diag.put("clima.ventola", "tocco su OFF con AUTO in memoria: clima acceso");
                vehicle.setHvacPower(true);
            }
        });
        mid.setOnLongClickListener(v -> { cycleAutoAir(); return true; });
        mid.setContentDescription(tr("Clima in automatico (tieni premuto per il volume dell'aria in AUTO)", "Climate to AUTO (hold for AUTO air volume)"));
        fanMid = mid;
        // 24/11/2026 (richiesta dell'utente): il livello della ventola sta dentro l'icona, che si riempie in proporzione
        fanIv = new FanIcon(c, R.drawable.clima_ventola);
        mid.addView(fanIv, new LayoutParams(dp(44), dp(44)));   // stessa misura di prima
        LinearLayout fanCol = Ui.column(c);
        fanCol.setGravity(Gravity.CENTER_HORIZONTAL);
        fanTv = Ui.text(c, "", 44, WHITE, Ui.REGULAR);
        fanTv.setIncludeFontPadding(false);
        fanTv.setGravity(Gravity.CENTER);
        // 1.0.1.129: una riga sola («OFF» andava a capo nei 52 dp pensati per una cifra); almeno 52 dp, così le frecce
        // non si spostano tra «A», le cifre e «OFF»
        fanTv.setSingleLine(true);
        fanTv.setMinWidth(dp(52));
        fanCol.addView(fanTv, new LayoutParams(-2, -2));
        autoNotches = new Notches(c);
        autoNotches.setVisibility(GONE);
        fanCol.addView(autoNotches, Ui.margins(new LayoutParams(dp(52), dp(6)), 0, dp(6), 0, 0));
        mid.addView(fanCol, Ui.margins(new LayoutParams(-2, -2), dp(12), 0, 0, 0));
        l.setOnClickListener(v -> { tapAnim(l, fanTv); stepFan(-1); });
        rr.setOnClickListener(v -> { tapAnim(rr, fanTv); stepFan(1); });
        r.addView(l, new LayoutParams(dp(54), dp(82)));
        r.addView(mid, Ui.margins(new LayoutParams(-2, dp(82)), dp(4), 0, dp(4), 0));
        r.addView(rr, new LayoutParams(dp(54), dp(82)));
        return r;
    }

    /** Temperatura nella barra in basso: freccia, gradi, freccia (tocco sui gradi = clima a schermo intero). */
    private View buildTempCtl(Context c) {
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER);
        final ImageView l = barArrow(c, R.drawable.ic_chev_left);
        final ImageView rr = barArrow(c, R.drawable.ic_chev_right);
        tempTv = Ui.text(c, "—", 68, WHITE, Ui.REGULAR);
        tempTv.setGravity(Gravity.CENTER);
        tempTv.setIncludeFontPadding(false);
        tempTv.setClickable(true);
        // 18/12/2026 (l'utente): la temperatura apre il pannello rapido del clima (prima il clima a schermo intero)
        tempTv.setOnClickListener(v -> {
            if (prefs.climaQuickPanel()) ClimaPanel.toggle(host.overlay(), tempTv, t, vehicle, lastV);
            else openClima();   // scelta in Impostazioni › Home
        });
        // 19/12/2026 (l'utente): pressione lunga sulla temperatura = clima completo (a schermo intero)
        tempTv.setOnLongClickListener(v -> {
            ClimaPanel.close();
            openClima();
            return true;
        });
        l.setOnClickListener(v -> { tapAnim(l, tempTv); stepTemp(-1); });
        rr.setOnClickListener(v -> { tapAnim(rr, tempTv); stepTemp(1); });
        r.addView(l, new LayoutParams(dp(54), dp(82)));
        r.addView(tempTv, Ui.margins(new LayoutParams(dp(118), dp(82)), dp(2), 0, dp(2), 0));
        r.addView(rr, new LayoutParams(dp(54), dp(82)));
        return r;
    }

    /** freccia della barra: più grande del 30 % rispetto alle icone piccole, senza sfondo */
    private ImageView barArrow(Context c, int res) {
        ImageView iv = icon(res, WHITE, 46);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setPadding(dp(4), dp(18), dp(4), dp(18));
        iv.setClickable(true);
        iv.setBackground(press(0, 20));
        return iv;
    }

    /** Segmenti della ventola (uno per livello). */
    static final class SegBar extends View {
        private final Paint on = new Paint(Paint.ANTI_ALIAS_FLAG), off = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int level, max = 7;

        SegBar(Context c) {
            super(c);
            on.setColor(WHITE);
            off.setColor(0x38FFFFFF);
            trackView(this);
        }

        void set(int level, int max) {
            if (level == this.level && max == this.max) return;
            this.level = level;
            this.max = Math.max(1, max);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float gap = Ui.dp(getContext(), 6), w = (getWidth() - gap * (max - 1)) / max, rad = Ui.dp(getContext(), 9);
            off.setColor(tint(0x38FFFFFF));
            for (int i = 0; i < max; i++) {
                float x = i * (w + gap);
                r.set(x, 0, x + w, getHeight());
                c.drawRoundRect(r, rad, rad, i < level ? on : off);
            }
        }
    }

    /** freccia grande senza sfondo */
    private ImageView arrow(Context c, int res) {
        ImageView iv = icon(res, WHITE, 52);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setPadding(dp(2), dp(4), dp(2), dp(4));
        iv.setClickable(true);
        return iv;
    }

    /** si vede che la freccia è stata toccata: rimpicciolisce e torna, il valore fa un piccolo salto */
    private static void tapAnim(View arrow, View value) {
        arrow.animate().cancel();
        arrow.setScaleX(0.78f);
        arrow.setScaleY(0.78f);
        arrow.setAlpha(0.6f);
        arrow.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).start();
        value.animate().cancel();
        value.setScaleX(1.12f);
        value.setScaleY(1.12f);
        value.animate().scaleX(1f).scaleY(1f).setDuration(240).start();
    }

    private void showFan(int lvl, int max) {
        localFan = lvl;
        localFanUntil = SystemClock.uptimeMillis() + 3000;
        fanIv.setLevel(lvl, max);   // subito, senza aspettare l'auto
        fanTv.setText(String.valueOf(lvl));
        fanTv.setVisibility(VISIBLE);
        autoNotches.setVisibility(GONE);
    }

    private void stepFan(int d) {
        autoUntil = 0;
        offUntil = 0;
        VehicleClient.State s = lastV;
        if (s == null || !s.connected) return;
        int max = Math.max(1, s.fanMax);
        int cur = SystemClock.uptimeMillis() < localFanUntil && localFan > 0 ? localFan
                : (s.hvacPower == 1 && s.fanLevel > 0 && s.fanLevel <= max ? s.fanLevel : 0);
        int n = Math.max(1, Math.min(max, cur + d));
        showFan(n, max);
        vehicle.setFanLevel(n);
    }

    /**
     * Tocco lungo sulla «A» (24/11/2026, richiesta dell'utente, al posto della finestra «Volume aria in AUTO»): volume
     * dell'aria in AUTO al gradino dopo, basso → medio → alto → basso. Vale anche col clima non in AUTO (si usa alla
     * prossima accensione dell'AUTO). Il clima a schermo intero resta sul tocco della temperatura.
     */
    private void cycleAutoAir() {
        VehicleClient.State st = lastV;
        if (st == null || !st.connected) { openClima(); return; }
        int cur = SystemClock.uptimeMillis() < localAutoAirUntil && localAutoAir >= 0 ? localAutoAir
                : st.autoAir >= 0 ? st.autoAir : lastAutoAir;
        int next = cur == VehicleClient.AUTO_AIR_LOW ? VehicleClient.AUTO_AIR_MID
                : cur == VehicleClient.AUTO_AIR_MID ? VehicleClient.AUTO_AIR_HIGH : VehicleClient.AUTO_AIR_LOW;
        localAutoAir = next;
        localAutoAirUntil = SystemClock.uptimeMillis() + 5000;   // le tacche restano sul nuovo valore finché l'auto conferma
        lastAutoAir = next;   // niente secondo avviso quando l'auto lo conferma
        autoNotches.setLevel(notchCount(next));
        showAutoAirPop(next);
        com.mg4.launcher.svc.Diag.put("clima.autoAria.tocco", autoAirName(next));
        new Thread(() -> {
            if (!vehicle.setAutoAirVolume(next)) com.mg4.launcher.svc.Diag.error("clima.autoAria.tocco", "non impostato: " + autoAirName(next));
        }, "mg4-auto-aria").start();
    }

    /** tacche accese: 1 basso, 2 medio, 3 alto; 0 valore non noto */
    private static int notchCount(int v) {
        return v == VehicleClient.AUTO_AIR_LOW ? 1 : v == VehicleClient.AUTO_AIR_MID ? 2 : v == VehicleClient.AUTO_AIR_HIGH ? 3 : 0;
    }

    private String autoAirName(int v) {
        return v == VehicleClient.AUTO_AIR_LOW ? tr("Basso", "Low") : v == VehicleClient.AUTO_AIR_MID ? tr("Medio", "Medium") : tr("Alto", "High");
    }

    /** pop-up di vetro sopra la «A»: «ARIA IN AUTO», il valore e le tre tacche; sparisce da solo dopo 2,5 s */
    private void showAutoAirPop(int v) {
        FrameLayout root = host.overlay();
        if (root == null || fanMid == null) return;
        Context c = getContext();
        if (autoAirPop != null && autoAirPop.getParent() instanceof android.view.ViewGroup) {
            autoAirPop.removeCallbacks(null);
            ((android.view.ViewGroup) autoAirPop.getParent()).removeView(autoAirPop);
        }
        LinearLayout pop = Ui.column(c);
        pop.setGravity(Gravity.CENTER_HORIZONTAL);
        pop.setPadding(dp(36), dp(18), dp(36), dp(20));
        android.graphics.drawable.GradientDrawable bg = Ui.round(0xE61A1B22, dp(36));   // come gli altri avvisi
        bg.setStroke(dp(1), 0x33FFFFFF);
        pop.setBackground(bg);
        TextView head = Ui.oneLine(Ui.text(c, tr("ARIA IN AUTO", "AUTO AIR"), 18, 0xB3FFFFFF, Ui.MEDIUM));
        head.setLetterSpacing(0.14f);
        pop.addView(head, new LayoutParams(-2, -2));
        pop.addView(Ui.oneLine(Ui.text(c, autoAirName(v), 38, WHITE, Ui.MEDIUM)), Ui.margins(new LayoutParams(-2, -2), 0, dp(2), 0, 0));
        Notches big = new Notches(c);
        big.setColors(BLUE, 0x47FFFFFF);
        big.setLevel(notchCount(v));
        pop.addView(big, Ui.margins(new LayoutParams(dp(170), dp(10)), 0, dp(12), 0, 0));
        pop.setClickable(false);
        pop.setAlpha(0f);
        // sopra la «A», 120 dal fondo come gli altri avvisi
        int[] at = new int[2], ro = new int[2];
        fanMid.getLocationInWindow(at);
        root.getLocationInWindow(ro);
        pop.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
        int cx = at[0] - ro[0] + fanMid.getWidth() / 2;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        lp.leftMargin = Math.max(dp(12), cx - pop.getMeasuredWidth() / 2);
        lp.bottomMargin = dp(120);
        root.addView(pop, lp);
        autoAirPop = pop;
        pop.animate().alpha(1f).setDuration(160).start();
        pop.postDelayed(() -> pop.animate().alpha(0f).setDuration(260).withEndAction(() -> {
            if (pop.getParent() == root) root.removeView(pop);
            if (autoAirPop == pop) autoAirPop = null;
        }).start(), 2500);
    }

    /** Avviso a schermo quando cambia il volume dell'aria in AUTO (da qui, dal clima originale o dai tasti). */
    private void noteAutoAir(int v) {
        if (v < 0) return;   // clima non in AUTO o valore non letto: si ricorda l'ultimo
        if (lastAutoAir >= 0 && v != lastAutoAir) {   // cambiato dal clima di serie o dai tasti: stesso pop-up della «A»
            showAutoAirPop(v);
            com.mg4.launcher.svc.Diag.put("clima.autoAria.avviso", autoAirName(v));
        }
        lastAutoAir = v;
    }

    private void openClima() {
        if (host.canLaunch(HVAC_PKG, HVAC_CLS)) host.launch(HVAC_PKG, HVAC_CLS);
    }

    private FrameLayout roundIcon(Context c, int res, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(press(CHIP, 18));
        f.setClickable(true);
        f.setOnClickListener(l);
        f.addView(icon(res, WHITE, 28), new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        return f;
    }

    private void stepTemp(int d) {
        VehicleClient.State s = lastV;
        int cur = SystemClock.uptimeMillis() < localTempUntil && localTemp > 0 ? localTemp : (s != null ? s.acTemp : -1);
        if (cur < 17 || cur > 33) return;
        int n = Math.max(17, Math.min(33, cur + d));
        localTemp = n;
        localTempUntil = SystemClock.uptimeMillis() + 3000;
        tempTv.setText(tempLabel(n));
        vehicle.setDriverTemp(n);
    }

    private static String tempLabel(int v) {
        if (v == 17) return "LO";
        if (v == 33) return "HI";
        return v + "°";
    }

    // =========================================================================================
    // Media (scheda)
    // =========================================================================================

    private View buildMediaTile(Context c) {
        // 28/11 (l'utente): scheda a 2 colonne della griglia (456 × 535).
        // 29/11 (l'utente, «combina 2 e 3»): via le frecce di vetro alte. Per cambiare sorgente: ‹ › sottili dentro la
        // pillola (tocco ai lati = prima/dopo, centro = elenco), frecce sottili accanto alla copertina che compaiono per
        // 3 s dopo un tocco sulla scheda, e scorrimento del dito sulla copertina. Testi di nuovo larghi 412.
        FrameLayout tile = new FrameLayout(c) {
            @Override
            public boolean dispatchTouchEvent(android.view.MotionEvent e) {
                // ogni tocco sulla scheda mostra le frecce; si ricorda se erano già visibili prima di questo tocco
                if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                    srcArrowsWereShown = srcArrowsShown;
                    showSrcArrows(this);
                }
                return super.dispatchTouchEvent(e);
            }
        };
        tile.setBackground(glass(c, 30));
        LinearLayout p = Ui.column(c);
        tile.addView(p, new FrameLayout.LayoutParams(-1, -1));
        p.setPadding(dp(22), dp(16), dp(22), dp(18));
        mediaCol = p;
        int between = 0;   // 29/11: niente più frecce ai lati, i testi usano tutta la larghezza (412)
        p.setGravity(Gravity.CENTER_HORIZONTAL);

        // selettore della sorgente: pillola larga tutta la scheda, tocco al centro = elenco a tendina,
        // tocco sui lati (‹ ›, zone 88 × 64) = sorgente prima / dopo
        FrameLayout pill = new FrameLayout(c);
        pill.setBackground(press(CHIP, MEDIA_TOP_R));   // angoli concentrici con la scheda (via di mezzo tra 14 concentrico e 28 di prima)
        pill.setClickable(true);
        LinearLayout sel = Ui.row(c);
        sel.setGravity(Gravity.CENTER);
        sel.setPadding(dp(20), 0, dp(16), 0);
        mSrcIcon = icon(R.drawable.ic_radio, WHITE, 28);
        sel.addView(mSrcIcon, new LayoutParams(dp(28), dp(28)));
        mSrcTv = Ui.oneLine(Ui.text(c, tr("Media", "Media"), 22, WHITE, Ui.MEDIUM));
        sel.addView(mSrcTv, Ui.margins(new LayoutParams(-2, -2), dp(12), 0, dp(10), 0));
        ImageView chev = icon(R.drawable.ic_chev_right, SUB, 22);
        chev.setRotation(90);
        sel.addView(chev, new LayoutParams(dp(22), dp(22)));
        pill.addView(sel, new FrameLayout.LayoutParams(-1, -1));
        pill.setOnClickListener(v -> openSourceMenu(pill));
        pill.addView(pillArrow(c, false), new FrameLayout.LayoutParams(dp(88), -1, Gravity.LEFT));
        pill.addView(pillArrow(c, true), new FrameLayout.LayoutParams(dp(88), -1, Gravity.RIGHT));
        p.addView(pill, new LayoutParams(-1, dp(64)));   // pillola larga tutta la scheda
        mediaPill = pill;
        mediaPillRow = sel;
        // spazio elastico sopra il titolo: a mezza altezza senza barra (radio FM/DAB) divide lo spazio libero
        // a metà fra sopra e sotto i testi; altrimenti è alto 0 e non cambia nulla
        mTopGap = new View(c);
        p.addView(mTopGap, Ui.lpWeight(-1, 0, 0));
        // frecce a scomparsa accanto alla copertina (copertina 197 da y 90: zone 100 × 197 fra il margine e la copertina)
        srcArrowL = fadeArrow(c, false);
        srcArrowR = fadeArrow(c, true);
        tile.addView(srcArrowL, Ui.margins(new FrameLayout.LayoutParams(dp(100), dp(197), Gravity.TOP | Gravity.LEFT), dp(22), dp(90), 0, 0));
        tile.addView(srcArrowR, Ui.margins(new FrameLayout.LayoutParams(dp(100), dp(197), Gravity.TOP | Gravity.RIGHT), 0, dp(90), dp(22), 0));
        tile.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) {   // pulizia: niente timer né animazioni in sospeso
                v.removeCallbacks(hideSrcArrows);
                if (srcArrowL != null) srcArrowL.animate().cancel();
                if (srcArrowR != null) srcArrowR.animate().cancel();
                srcArrowsShown = false;
            }
        });

        FrameLayout art = new FrameLayout(c);
        GradientDrawable ab = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF7A8CFF, 0xFFF06BC8, 0xFFFFAD7A});
        ab.setShape(GradientDrawable.OVAL);
        art.setBackground(ab);
        art.setClipToOutline(true);
        art.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        art.setElevation(dp(10));
        mArtIcon = icon(R.drawable.ic_music, 0xEEFFFFFF, 80);
        art.addView(mArtIcon, new FrameLayout.LayoutParams(dp(80), dp(80), Gravity.CENTER));
        mArt = new ImageView(c);
        mArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.addView(mArt, new FrameLayout.LayoutParams(-1, -1));
        art.setClickable(true);
        art.setOnClickListener(v -> toggleScreen(1));
        art.setOnTouchListener(new View.OnTouchListener() {   // scorrimento laterale = sorgente prima / dopo
            float x0, y0;
            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN: x0 = e.getX(); y0 = e.getY(); return false;
                    case android.view.MotionEvent.ACTION_UP:
                        float dx = e.getX() - x0, dy = e.getY() - y0;
                        if (Math.abs(dx) < dp(60) || Math.abs(dx) < 1.5f * Math.abs(dy)) return false;   // tocco normale
                        v.setPressed(false);
                        v.cancelLongPress();
                        stepSource(dx < 0, "scorrimento");
                        return true;   // niente apertura del lettore
                    default: return false;
                }
            }
        });
        p.addView(art, Ui.margins(new LayoutParams(dp(197), dp(197)), 0, dp(10), 0, 0));   // chat D: da 224 a 197, più aria tra le righe
        mediaArt = art;

        mTitle = Ui.oneLine(Ui.text(c, "", 28, WHITE, Ui.MEDIUM));
        mTitle.setGravity(Gravity.CENTER);
        p.addView(mTitle, Ui.margins(new LayoutParams(-1, -2), between, dp(24), between, 0));
        // chat D: pillola FM / DAB della radio (visibile solo con la radio di serie), tra titolo e riga sotto
        mBand = Ui.text(c, "", 17, WHITE, Ui.MEDIUM);
        mBand.setGravity(Gravity.CENTER);
        mBand.setPadding(dp(13), 0, dp(13), 0);
        mBand.setBackground(chipBg(CHIP, dp(99)));
        mBand.setVisibility(GONE);
        p.addView(mBand, Ui.margins(new LayoutParams(-2, dp(29)), 0, dp(10), 0, 0));
        mSub = Ui.oneLine(Ui.text(c, "", 20, SUB, Ui.REGULAR));
        mSub.setGravity(Gravity.CENTER);
        // riga dell'artista: a mezza altezza ci entra anche la pillola FM/DAB, a sinistra del nome
        mSubRow = Ui.row(c);
        mSubRow.setGravity(Gravity.CENTER);
        mSubRow.addView(mSub, new LayoutParams(-2, -2));
        p.addView(mSubRow, Ui.margins(new LayoutParams(-1, -2), between, dp(8), between, 0));
        mProg = new Bars.Progress(c);
        mProg.setColors(0x4DFFFFFF, WHITE);
        p.addView(mProg, Ui.margins(new LayoutParams(-1, dp(6)), between, dp(14), between, 0));
        mTimes = Ui.row(c);
        mPos = Ui.text(c, "", 15, SUB, Ui.REGULAR);
        mDur = Ui.text(c, "", 15, SUB, Ui.REGULAR);
        mTimes.addView(mPos);
        mTimesGap = Ui.spacer(c);
        mTimes.addView(mTimesGap);
        mTimes.addView(mDur);
        p.addView(mTimes, Ui.margins(new LayoutParams(-1, -2), between, dp(4), between, 0));
        p.addView(new View(c), Ui.lpWeight(-1, 0, 1));

        LinearLayout ctl = Ui.row(c);
        ctl.setGravity(Gravity.CENTER);
        // tasti larghi a pillola: occupano tutta la larghezza della scheda
        ctl.addView(circle(c, R.drawable.ic_prev, false, v -> media.skip(false)), Ui.lpWeight(0, dp(68), 1f));
        FrameLayout play = circle(c, R.drawable.ic_pause, true, v -> media.playPause());
        mPlay = (ImageView) play.getChildAt(0);
        ctl.addView(play, Ui.margins(Ui.lpWeight(0, dp(84), 1.3f), dp(14), 0, dp(14), 0));
        ctl.addView(circle(c, R.drawable.ic_next, false, v -> media.skip(true)), Ui.lpWeight(0, dp(68), 1f));
        p.addView(ctl, new LayoutParams(-1, dp(84)));
        mediaCtl = ctl;
        return tile;
    }

    // 29/11 (l'utente, «2 colonne e una riga, sacrifica la copertina»): scheda Musica anche a mezza altezza (456 × 259)
    private LinearLayout mediaCol, mediaPillRow, mSubRow, mediaCtl;
    private FrameLayout mediaPill, mediaArt;
    private View mTimesGap, mTopGap;
    private boolean mediaHalf;

    /** Musica a mezza altezza: senza copertina, pillola 46, titolo 24 sp, artista 18 sp, tempi ai lati della barra,
     *  tasti 50 / 60. A piena altezza tutto torna come prima (misure di buildMediaTile). */
    private void setMediaHalf(boolean half) {
        if (mediaCol == null || half == mediaHalf) return;
        mediaHalf = half;
        mediaCol.setPadding(dp(22), dp(half ? 12 : 16), dp(22), dp(half ? 12 : 18));
        mediaPill.getLayoutParams().height = dp(half ? 46 : 64);
        LayoutParams il = (LayoutParams) mSrcIcon.getLayoutParams();
        il.width = il.height = dp(half ? 26 : 28);
        mediaArt.setVisibility(half ? GONE : VISIBLE);
        // frecce a scomparsa: a piena altezza accanto alla copertina (100 × 197 da y 90); a mezza altezza
        // (30/11, l'utente «toccando i lati del widget») sui bordi della scheda, zone 48 × 121 fra pillola e tasti
        for (View z : new View[]{srcArrowL, srcArrowR}) {
            boolean right = z == srcArrowR;
            FrameLayout.LayoutParams zl = (FrameLayout.LayoutParams) z.getLayoutParams();
            zl.width = dp(half ? 48 : 100);
            zl.height = dp(half ? 121 : 197);
            zl.topMargin = dp(half ? 62 : 90);
            zl.leftMargin = right || half ? 0 : dp(22);
            zl.rightMargin = right && !half ? dp(22) : 0;
            View ch = ((FrameLayout) z).getChildAt(0);   // freccia: a piena altezza alta 64 verso la copertina,
            FrameLayout.LayoutParams cl = (FrameLayout.LayoutParams) ch.getLayoutParams();   // a mezza alta 44 verso il bordo
            cl.height = dp(half ? 44 : 64);
            cl.gravity = Gravity.CENTER_VERTICAL | (half == right ? Gravity.RIGHT : Gravity.LEFT);
            cl.leftMargin = half ? (right ? 0 : dp(10)) : (right ? dp(16) : 0);
            cl.rightMargin = half ? (right ? dp(10) : 0) : (right ? 0 : dp(16));
            z.setLayoutParams(zl);
        }
        // a mezza altezza i testi lasciano 22 px in più per parte alle frecce (larghi 368)
        int side = dp(half ? 22 : 0);
        for (View t : new View[]{mTitle, mSubRow, mTimes}) {
            LayoutParams tl = (LayoutParams) t.getLayoutParams();
            tl.leftMargin = tl.rightMargin = side;
        }
        mTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, half ? 24 : 28);
        ((LayoutParams) mTitle.getLayoutParams()).topMargin = dp(half ? 10 : 24);
        // senza copertina il tocco sul titolo apre il lettore (come faceva la copertina)
        if (half) mTitle.setOnClickListener(v -> toggleScreen(1));
        else { mTitle.setOnClickListener(null); mTitle.setClickable(false); }
        mSub.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, half ? 18 : 20);
        ((LayoutParams) mSubRow.getLayoutParams()).topMargin = dp(half ? 2 : 8);
        // pillola FM/DAB: a mezza altezza sulla riga dell'artista, a piena altezza tra titolo e artista
        ((ViewGroup) mBand.getParent()).removeView(mBand);
        if (half) {
            mBand.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
            mBand.setPadding(dp(11), 0, dp(11), 0);
            mSubRow.addView(mBand, 0, Ui.margins(new LayoutParams(-2, dp(24)), 0, 0, dp(10), 0));
        } else {
            mBand.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17);
            mBand.setPadding(dp(13), 0, dp(13), 0);
            mediaCol.addView(mBand, mediaCol.indexOfChild(mSubRow), Ui.margins(new LayoutParams(-2, dp(29)), 0, dp(10), 0, 0));
        }
        // barra: a mezza altezza fra i due tempi, sulla stessa riga
        ((ViewGroup) mProg.getParent()).removeView(mProg);
        mTimesGap.setVisibility(half ? GONE : VISIBLE);
        if (half) {
            LayoutParams bl = Ui.margins(Ui.lpWeight(0, dp(6), 1f), dp(12), 0, dp(12), 0);
            bl.gravity = Gravity.CENTER_VERTICAL;
            mTimes.addView(mProg, 1, bl);
            ((LayoutParams) mTimes.getLayoutParams()).topMargin = dp(10);
        } else {
            mediaCol.addView(mProg, mediaCol.indexOfChild(mTimes), Ui.margins(new LayoutParams(-1, dp(6)), 0, dp(14), 0, 0));
            ((LayoutParams) mTimes.getLayoutParams()).topMargin = dp(4);
        }
        updateMediaGap();
        mediaCtl.getLayoutParams().height = dp(half ? 60 : 84);
        for (int i = 0; i < mediaCtl.getChildCount(); i++)
            mediaCtl.getChildAt(i).getLayoutParams().height = dp(i == 1 ? (half ? 60 : 84) : (half ? 50 : 68));
        mediaCol.requestLayout();
    }

    /** mezza altezza senza barra (radio FM/DAB): titolo e artista al centro fra la pillola e i tasti */
    private void updateMediaGap() {
        if (mTopGap == null) return;
        LayoutParams gl = (LayoutParams) mTopGap.getLayoutParams();
        float w = mediaHalf && mTimes.getVisibility() == GONE ? 1f : 0f;
        if (gl.weight == w) return;
        gl.weight = w;
        // con lo spazio elastico il titolo non ha margine: stesso spazio sopra il titolo e sotto l'artista
        ((LayoutParams) mTitle.getLayoutParams()).topMargin = dp(w > 0 ? 0 : mediaHalf ? 10 : 24);
        mTopGap.requestLayout();
    }

    /** angoli dei tasti nella scheda Musica: via di mezzo: concentrico sarebbe 14/12, prima 28/60 */
    private static final int MEDIA_TOP_R = 21, MEDIA_BOT_R = 20;

    FrameLayout circle(Context c, int res, boolean main, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(c);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(MEDIA_BOT_R));   // concentrico con la scheda (30 - margine in basso 18)
        g.setColor(main ? WHITE : tint(CHIP));
        if (!main) trackMix(g, new int[]{CHIP}, new int[]{nightOf(CHIP)}, 0, 0, 0);
        f.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), g, null));
        f.setClickable(true);
        f.setOnClickListener(l);
        int s = main ? 38 : 30;
        f.addView(icon(res, main ? ACCENT : WHITE, s), new FrameLayout.LayoutParams(dp(s), dp(s), Gravity.CENTER));
        return f;
    }

    /** 1.0.1.126: contenitore delle conferme e tema, per la scheda Radio online */
    FrameLayout overlayRoot() {
        return host.overlay();
    }

    Theme theme() {
        return t;
    }

    /** nome della sorgente sul tasto e nella pillola (radio, musica online e radio online tradotti) */
    static String sourceLabel(int src) {
        if (src == MediaClient.SRC_USB) return "USB";
        if (src == MediaClient.SRC_BT) return "Bluetooth";
        if (src == MediaClient.SRC_CARPLAY) return "CarPlay";
        if (src == MediaClient.SRC_AAUTO) return "Android Auto";
        if (src == MediaClient.SRC_WEB) return L.it() ? "Radio online" : "Web radio";
        if (src == MediaClient.SRC_RADIO) return L.s(R.string.src_radio);
        if (src == MediaClient.SRC_ONLINE) return L.s(R.string.src_online);
        return L.s(R.string.media_generic);
    }

    static int sourceIcon(int src) {
        // CarPlay e Android Auto: lo stesso telefono; radio e sorgenti sconosciute: la radio
        if (src == MediaClient.SRC_CARPLAY || src == MediaClient.SRC_AAUTO) return R.drawable.ic_smartphone;
        if (src == MediaClient.SRC_WEB) return R.drawable.ic_src_web;
        if (src == MediaClient.SRC_ONLINE) return R.drawable.ic_wave;
        if (src == MediaClient.SRC_BT) return R.drawable.ic_bluetooth;
        if (src == MediaClient.SRC_USB) return R.drawable.ic_usb;
        return R.drawable.ic_radio;
    }

    private View srcArrowL, srcArrowR;
    private boolean srcArrowsShown, srcArrowsWereShown;
    private final Runnable hideSrcArrows = () -> {
        srcArrowsShown = false;
        if (srcArrowL != null) srcArrowL.animate().alpha(0f).setDuration(400);
        if (srcArrowR != null) srcArrowR.animate().alpha(0f).setDuration(400);
    };

    /** mostra le frecce accanto alla copertina e le nasconde 3 s dopo l'ultimo tocco sulla scheda */
    private void showSrcArrows(View tile) {
        tile.removeCallbacks(hideSrcArrows);
        MediaClient.State m = lastM;
        if (m == null || m.sources.size() < 2) return;   // una sola sorgente: niente frecce
        srcArrowsShown = true;
        if (srcArrowL != null) srcArrowL.animate().alpha(1f).setDuration(150);
        if (srcArrowR != null) srcArrowR.animate().alpha(1f).setDuration(150);
        tile.postDelayed(hideSrcArrows, 3000);
    }

    /** passa alla sorgente successiva (next) o precedente, nell'ordine dell'elenco */
    private void stepSource(boolean next, String how) {
        MediaClient.State m = lastM;
        if (m == null || m.sources.isEmpty()) return;
        int i = m.sources.indexOf(m.source), n = m.sources.size();
        int j = i < 0 ? 0 : (i + (next ? 1 : n - 1)) % n;
        com.mg4.launcher.svc.Diag.put("media.sorgenteHome", how + (next ? " ›" : " ‹") + " " + sourceLabel(m.sources.get(j)));
        media.selectSource(m.sources.get(j));
    }

    /** zona sinistra o destra della pillola (88 × 64) con una freccia sottile grigia «‹» «›» alta 22 */
    private FrameLayout pillArrow(Context c, boolean next) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(press(0, MEDIA_TOP_R));
        f.setClickable(true);
        f.addView(new Chevron(c, !next, 3, 0xAAFFFFFF), Ui.margins(new FrameLayout.LayoutParams(dp(8 + 2 * 3), dp(22),
                Gravity.CENTER_VERTICAL | (next ? Gravity.RIGHT : Gravity.LEFT)), next ? 0 : dp(27), 0, next ? dp(27) : 0, 0));
        f.setContentDescription(next ? tr("Sorgente successiva", "Next source") : tr("Sorgente precedente", "Previous source"));
        f.setOnClickListener(v -> stepSource(next, "pillola"));
        return f;
    }

    /** freccia sottile senza vetro accanto alla copertina: invisibile a riposo, attiva solo se era già visibile */
    private FrameLayout fadeArrow(Context c, boolean next) {
        FrameLayout f = new FrameLayout(c);
        f.setAlpha(0f);
        f.setClickable(true);
        f.addView(new Chevron(c, !next, 4, 0xCCFFFFFF), Ui.margins(new FrameLayout.LayoutParams(dp(14 + 2 * 4), dp(64),
                Gravity.CENTER_VERTICAL | (next ? Gravity.LEFT : Gravity.RIGHT)), next ? dp(16) : 0, 0, next ? 0 : dp(16), 0));
        f.setContentDescription(next ? tr("Sorgente successiva", "Next source") : tr("Sorgente precedente", "Previous source"));
        f.setOnClickListener(v -> {
            if (srcArrowsWereShown) stepSource(next, "frecce");   // il primo tocco a riposo mostra soltanto le frecce
        });
        return f;
    }

    /** freccia sottile «‹» o «›» a tutta altezza della vista (linea spessa 4, punte arrotondate) */
    private static final class Chevron extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final boolean left;

        Chevron(Context c, boolean left) {
            this(c, left, 4, WHITE);
        }

        Chevron(Context c, boolean left, int strokeDp, int color) {
            super(c);
            this.left = left;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dp(c, strokeDp));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(color);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            float s = p.getStrokeWidth();   // la linea resta dentro la vista
            path.reset();
            if (left) { path.moveTo(w - s, s); path.lineTo(s, h / 2f); path.lineTo(w - s, h - s); }
            else { path.moveTo(s, s); path.lineTo(w - s, h / 2f); path.lineTo(s, h - s); }
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawPath(path, p);
        }
    }

    /** Elenco a tendina delle sorgenti. */
    void openSourceMenu(View anchor) {
        Context c = getContext();
        if (srcPopup != null && srcPopup.isShowing()) { srcPopup.dismiss(); return; }
        MediaClient.State m = lastM;
        if (m == null || m.sources.isEmpty()) return;
        LinearLayout list = Ui.column(c);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        // di notte blu scuro invece del viola del tramonto; segue la miscela anche a tendina aperta
        trackMix(bg, new int[]{0xF2584080}, new int[]{0xF2142048}, GLASS_LINE, GLASS_LINE_NIGHT, dp(1));
        list.setBackground(bg);
        list.setPadding(dp(8), dp(8), dp(8), dp(8));
        for (final int src : m.sources) {
            boolean on = src == m.source;
            LinearLayout r = Ui.row(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(18), 0, dp(28), 0);
            r.setBackground(on ? chipBg(CHIP_ON, dp(12)) : press(0, 12));
            r.setClickable(true);
            r.addView(icon(sourceIcon(src), on ? ACCENT : WHITE, 26), new LayoutParams(dp(26), dp(26)));
            r.addView(Ui.text(c, sourceLabel(src), 20, on ? ACCENT : WHITE, Ui.MEDIUM), Ui.margins(new LayoutParams(-2, -2), dp(14), 0, 0, 0));
            r.setOnClickListener(v -> {
                if (srcPopup != null) srcPopup.dismiss();
                media.selectSource(src);
            });
            list.addView(r, new LayoutParams(-2, dp(60)));
        }
        // non prende il focus: se lo prendesse il launcher perderebbe il primo piano e comparirebbe la barra MG
        srcPopup = new android.widget.PopupWindow(list, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false);
        srcPopup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        srcPopup.setOutsideTouchable(true);
        srcPopup.setElevation(dp(12));
        srcPopup.showAsDropDown(anchor, 0, dp(6));
    }

    private static String time(long ms) {
        long s = Math.max(0, ms / 1000);
        return (s / 60) + ":" + String.format(java.util.Locale.ROOT, "%02d", s % 60);
    }

    // =========================================================================================
    // Auto 3D
    // =========================================================================================

    private TextView carHint, carDragTv;

    /** Scheda Auto con le 8 viste (tocco = vista successiva, tocco lungo = Veicolo); null se non c'è il pacchetto. */
    private CarViewsView carViews;
    private String carViewsKey;
    /** pacchetti che in questa sessione non si sono potuti scaricare (es. colori senza pacchetto): non si riprova */
    private static final java.util.Set<String> carViewsFailed = new java.util.HashSet<>();

    /**
     * Accende o spegne l'auto della home: spenta, la vista non esiste. Con il pacchetto dell'auto girevole che ha le
     * 8 viste (versione 4) si usa CarViewsView; senza, l'immagine fissa di sempre (Car3DView, tocco = Veicolo) e il
     * pacchetto si scarica in sottofondo.
     */
    private void showCar3d(boolean on) {
        if (carFrame == null) return;
        Context c = getContext();
        String key = com.mg4.launcher.svc.CarTurnPack.key(prefs.carColorIndex(), prefs.blackRoof());
        java.io.File pd = com.mg4.launcher.svc.CarTurnPack.dir(c, key);
        boolean views = on && com.mg4.launcher.svc.CarTurnPack.present(c, key) && CarViewsView.hasViews(pd);
        if (on && !com.mg4.launcher.svc.CarTurnPack.ready(c, key) && !com.mg4.launcher.svc.CarTurnPack.busy(key)
                && !carViewsFailed.contains(key)) {
            com.mg4.launcher.svc.CarTurnPack.fetch(c, prefs.updateRepo(), prefs.githubToken(), key, (ok, err) -> {
                if (!ok) { carViewsFailed.add(key); return; }
                carViewsKey = null;
                post(() -> showCar3d(prefs.car3dHome()));
            });
        }
        if (carViews != null && (!views || !key.equals(carViewsKey))) {
            carFrame.removeView(carViews);
            carViews = null;
            carViewsKey = null;
        }
        if (views && carViews == null) {
            CarViewsView cv = new CarViewsView(c, pd, () -> post(() -> toggleScreen(2)));
            if (cv.isReady()) {
                if (car3d != null) {
                    carFrame.removeView(car3d);
                    car3d.setPaused(true);
                    car3d = null;
                }
                carViews = cv;
                carViewsKey = key;
                carFrame.addView(cv, 0, carAreaLp());
            }
        }
        if (on && carViews == null && car3d == null) {
            car3d = new Car3DView(c);
            car3d.setOnTap(() -> post(() -> toggleScreen(2)));
            carFrame.addView(car3d, 0, carAreaLp());
            final Car3DView v3 = car3d;
            car3d.setOnStateChanged(() -> { if (carHint != null) carHint.setText(v3.isModelMissing()
                    ? tr("Modello 3D non caricato (vedi il log).", "3D model not loaded (see the log).") : ""); });
            int col = Prefs.CAR_COLOR_VALUES[prefs.carColorIndex()];
            car3d.setLook(col, prefs.blackRoof());
        } else if (!on) {
            if (car3d != null) {
                carFrame.removeView(car3d);
                car3d.setPaused(true);
                car3d = null;
            }
            if (carViews != null) {
                carFrame.removeView(carViews);
                carViews = null;
                carViewsKey = null;
            }
            if (carHint != null) carHint.setText("");
        }
        if (carFlat != null) carFlat.setVisibility(on ? GONE : VISIBLE);
        if (carDragTv != null) {
            carDragTv.setVisibility(on && !carHalf ? VISIBLE : GONE);
            carDragTv.setText(carViews != null ? tr("tocca per girare · tieni premuto per aprire", "tap to turn · hold to open")
                    : tr("tocca per ingrandire", "tap to enlarge"));
        }
    }

    private View buildCarTile(Context c) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(glass(c, 30));
        f.setClipToOutline(true);
        f.setClipChildren(false);     // 21/12 (l'utente): la luce dei fari esce dall'area dell'auto e arriva ai bordi della scheda (la taglia il contorno)
        carFrame = f;
        // al posto dell'auto 3D (opzione spenta): icona e un tocco che apre i dettagli dell'auto
        ImageView flat = icon(R.drawable.ic_car_front, SUB, 150);
        flat.setAlpha(0.55f);
        FrameLayout flatBox = new FrameLayout(c);
        flatBox.setClickable(true);
        flatBox.setOnClickListener(v -> toggleScreen(2));
        flatBox.addView(flat, new FrameLayout.LayoutParams(dp(150), dp(150), Gravity.CENTER));
        carFlat = flatBox;
        f.addView(flatBox, carAreaLp());
        if (prefs.car3dHome()) showCar3d(true);
        else carFlat.setVisibility(VISIBLE);
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        // chat B 28/11 (l'utente): niente più titolo «Auto» sulla scheda
        head.addView(Ui.spacer(c));
        carDragTv = Ui.text(c, carViews != null ? tr("tocca per girare · tieni premuto per aprire", "tap to turn · hold to open")
                : tr("tocca per ingrandire", "tap to enlarge"), 14, SUB, Ui.REGULAR);
        carDragTv.setVisibility(!carHalf && (car3d != null || carViews != null) ? VISIBLE : GONE);
        head.addView(carDragTv);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        hl.setMargins(dp(24), dp(18), dp(24), 0);
        f.addView(head, hl);
        final TextView hint = Ui.text(c, "", 16, SUB, Ui.REGULAR);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(40), 0, dp(40), 0);
        f.addView(hint, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        carHint = hint;
        if (car3d != null) car3d.setOnStateChanged(() -> hint.setText(car3d != null && car3d.isModelMissing()
                ? tr("Modello 3D non caricato (vedi il log).", "3D model not loaded (see the log).") : ""));
        // chat B 05/12 (l'utente): tolta la pillola «In carica» (già su widget Batteria e IPK); al suo posto il tasto del riscaldamento
        // chat B 05/12 (l'utente): tasto tondo con l'icona batteria+fiamma (senza testo) in basso a sinistra; mostra e cambia l'impostazione dell'auto
        heatChip = new HeatButton(c);
        heatBox = glassKey(c, heatChip, v -> toggleBatteryHeat());
        heatBox.setVisibility(GONE);
        f.addView(heatBox, assistLp(null, 0));
        // chat B 11/12 (l'utente): One pedal e LKA a destra del riscaldamento batteria; 12/12: tutti e tre in un tasto di vetro come il retronebbia (bianco spento, ambra acceso)
        opdBtn = assistButton(c, R.drawable.ic_pedal, tr("Guida a un pedale", "One pedal"));
        opdBox = glassKey(c, opdBtn, v -> toggleOnePedal());
        f.addView(opdBox, assistLp(null, 1));
        lkaBtn = assistButton(c, R.drawable.ic_lanes, tr("Mantenimento corsia", "Lane keeping"));
        lkaBox = glassKey(c, lkaBtn, v -> toggleLka());
        f.addView(lkaBox, assistLp(null, 2));
        // chat B 14/12 (l'utente): banner sopra i tre tasti, nome della funzione e stato dopo il tocco; sparisce da solo dopo 3 s
        stateBanner = Ui.column(c);
        stateBanner.setVisibility(GONE);
        stateBanner.setPadding(dp(18), dp(10), dp(18), dp(10));
        sbName = Ui.oneLine(Ui.text(c, "", 18, SUB, Ui.MEDIUM));
        sbState = Ui.oneLine(Ui.text(c, "", 22, WHITE, Ui.MEDIUM));
        stateBanner.addView(sbName);
        stateBanner.addView(sbState);
        f.addView(stateBanner, bannerLp(null));
        // chat B 27/11 (l'utente): chiave inglese quando il tagliando è vicino (soglie nel pannello Tagliando);
        // 28/11: in basso a destra, più piccola e sobria, sopra la scritta dei diritti del 3D
        // immagini scelte dall'utente (28/11): chiavi al neon arancione e rossa, a colori pieni (niente tinta)
        serviceIv = new ImageView(c);
        serviceIv.setImageResource(R.drawable.ic_wrench_near);
        serviceIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        serviceIv.setContentDescription(tr("Tagliando vicino", "Service due soon"));
        serviceIv.setVisibility(GONE);
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM | Gravity.END);
        sl.setMargins(0, 0, dp(22), dp(36));
        f.addView(serviceIv, sl);
        // chat B 04/12 (l'utente): spia rossa ( P ) sfumata in alto a sinistra con la marcia in P (Home › «Spia P»)
        parkLamp = new ParkTelltale(c);
        parkLamp.setContentDescription(tr("Marcia in P", "In park"));
        parkLamp.setVisibility(GONE);
        parkShown = false;
        f.addView(parkLamp, parkLampLp(null));
        // chat B 11/12 (l'utente): il credito del modello 3D è in Impostazioni › Sistema › Avanzate › Crediti
        return f;
    }

    /** sfondo di vetro del tasto retronebbia: acceso = vetro ambra con bordo luminoso */
    private android.graphics.drawable.Drawable fogBg(boolean on) {
        return keyBg(on, 16);
    }

    /** vetro dei tasti (stesso colore e bordo dei widget, vedi glass()); acceso = vetro ambra con bordo luminoso */
    private android.graphics.drawable.Drawable keyBg(boolean on, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(radius));
        if (on) {
            g.setColor(0x40FFB020);
            g.setStroke(dp(2), 0xCCFFB020);
        } else trackMix(g, new int[]{dayGlass}, new int[]{GLASS_NIGHT}, GLASS_LINE, GLASS_LINE_NIGHT, dp(1));   // vetro: segue giorno/notte
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), g, null);
    }

    /**
     * Tasto di vetro della scheda Auto (12/12, l'utente: stile del retronebbia): quadrato 68 (54 a mezza altezza), la vista
     * dell'icona sta al centro (69 / 54, icona al 70 % = 48 / 38). Il tocco è del quadrato, il disegno resta alla vista.
     */
    private FrameLayout glassKey(Context c, View inner, View.OnClickListener l) {
        FrameLayout b = new FrameLayout(c);
        b.setClickable(true);
        b.setOnClickListener(l);
        b.setBackground(keyBg(false, 16));
        b.addView(inner, new FrameLayout.LayoutParams(HeatButton.sizeFor(dp(48)), HeatButton.sizeFor(dp(48)), Gravity.CENTER));
        return b;
    }

    /** acceso/spento del tasto di vetro (ambra) */
    private void keyOn(View box, boolean on) {
        if (box != null) Same.background(box, on, () -> keyBg(on, 16));
    }

    /** fa posto al retronebbia: il brano in corso parte 68 px più a destra e finisce dove finiva prima (testo 492 invece di 560) */
    private void shiftNowPlaying(boolean fog) {
        if (npBox == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) npBox.getLayoutParams();
        lp.leftMargin = fog ? dp(68) : 0;
        lp.width = dp(fog ? 552 : 620);
        npBox.setLayoutParams(lp);
        View np = npBox.getChildAt(1);
        LinearLayout.LayoutParams nl = (LinearLayout.LayoutParams) np.getLayoutParams();
        nl.width = dp(fog ? 492 : 560);
        np.setLayoutParams(nl);
    }

    // =========================================================================================
    // Barra in basso
    // =========================================================================================

    /**
     * Barra in basso come app127, a passo regolare: sedile e volante, ventola (‹ ✿ 4 ›), Navigatore, Home,
     * temperatura (‹ 21° ›), Musica, 360, Auto, Telefono, Android Auto, sedile del passeggero.
     */
    private View buildBar(Context c) {
        LinearLayout bar = Ui.row(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), 0, dp(8), 0);
        seatL = heatButton(c, R.drawable.clima_sedile_riscaldato, false, v -> {
            vehicle.pressSeatLeft();
            setHeat(seatL, seatLDots, vehicle.seatShown(true), 3);   // subito, senza aspettare la rilettura dall'auto
        });
        seatLDots = (LinearLayout) seatL.getChildAt(1);
        // 1.0.1.108: tenuto premuto spegne il sedile del tutto
        seatL.setOnLongClickListener(v -> {
            vehicle.seatOff(true);
            setHeat(seatL, seatLDots, 0, 3);
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            return true;
        });
        slotKey = "sedileS";
        slot(bar, seatL, 1, 92);
        wheelBtn = heatButton(c, R.drawable.clima_volante_riscaldato, false, v -> {
            vehicle.toggleWheelHeat();
            setHeat(wheelBtn, wheelDots, vehicle.wheelShown(), 1);
        });
        wheelDots = (LinearLayout) wheelBtn.getChildAt(1);
        slotKey = "volante";
        slot(bar, wheelBtn, 1, 92);
        slotKey = "ventola";
        slot(bar, buildFanCtl(c), 2f, -2);
        slotKey = "navigatore";
        slot(bar, barIcon(c, R.drawable.ic_bar_nav, tr("Navigazione", "Navigation"), v -> host.launchNavigator()), 1, 96);
        homeBtn = barIcon(c, R.drawable.ic_bar_home, "Home", v -> { closeScreen(); host.showHome(); });
        slotKey = "home";
        slot(bar, homeBtn, 1, 96);
        slotKey = "temperatura";
        slot(bar, buildTempCtl(c), 2f, -2);
        musicBtn = barIcon(c, R.drawable.ic_bar_music, tr("Musica", "Music"), v -> toggleScreen(1));
        slotKey = "musica";
        slot(bar, musicBtn, 1, 96);
        Cam360.Target cam = Cam360.resolve(c, prefs);
        if (cam.kind != Cam360.HIDDEN) {
            final String pkg = cam.pkg, cls = cam.cls;
            FrameLayout b360 = new FrameLayout(c);
            b360.setBackground(press(0, 24));
            b360.setClickable(true);
            b360.setContentDescription(cam.label.isEmpty() ? L.s(R.string.app_camera) : cam.label);
            b360.setOnClickListener(v -> host.launch(pkg, cls));
            LinearLayout col = Ui.column(c);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView n = Ui.text(c, "360", 25, WHITE, Ui.MEDIUM);
            n.setIncludeFontPadding(false);
            n.setGravity(Gravity.CENTER_HORIZONTAL);   // centrata sopra l'arco (la colonna è larga quanto l'arco)
            col.addView(n, new LinearLayout.LayoutParams(-1, -2));
            col.addView(icon(R.drawable.ic_bar_360arc, WHITE, 60), Ui.margins(new LayoutParams(dp(60), dp(22)), 0, dp(1), 0, 0));
            b360.addView(col, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            slotKey = "360";
            slot(bar, b360, 1, 96);
        }
        carBtn = barIcon(c, R.drawable.ic_bar_car, tr("Veicolo · tieni premuto per le impostazioni del launcher", "Vehicle · hold for launcher settings"), v -> toggleScreen(5));
        // 20/11/2026: con il pallino dell'aggiornamento la pressione lunga apre direttamente gli aggiornamenti
        carBtn.setOnLongClickListener(v -> {
            if (updateTag != null) host.openUpdate();
            else host.openSettings();
            return true;
        });
        updateBadge = null;
        applyUpdateBadge();
        slotKey = "veicolo";
        slot(bar, carBtn, 1, 96);
        // telefono nostro (Recenti, Rubrica, Tastiera); tenuto premuto apre l'app telefono dell'auto
        phoneBtn = barIcon(c, R.drawable.ic_bar_phone, L.s(R.string.app_phone), v -> toggleScreen(4));
        phoneBtn.setOnLongClickListener(v -> { host.launch("com.saicmotor.hmi.btcall", "com.saicmotor.hmi.btcall.BtCallActivity"); return true; });
        slotKey = "telefono";
        slot(bar, phoneBtn, 1, 96);
        post(() -> {   // a vista pronta (una volta sola anche se la barra si ricostruisce)
            com.mg4.launcher.svc.PhoneCalls.removeListener(callOpen);
            com.mg4.launcher.svc.PhoneCalls.addListener(callOpen);
        });
        projBtn = barIcon(c, R.drawable.ic_projection, "Android Auto", v -> media.openProjection());
        android.graphics.drawable.Drawable aa = androidAutoIcon(c);
        if (aa != null) {
            ImageView iv = (ImageView) projBtn.getChildAt(0);
            iv.clearColorFilter();
            iv.setImageDrawable(aa);
        }
        projBtn.setAlpha(0.4f);
        projBtn.setEnabled(false);   // senza telefono collegato non si tocca
        slotKey = "androidauto";
        slot(bar, projBtn, 1, 96);
        seatR = heatButton(c, R.drawable.clima_sedile_riscaldato, true, v -> {
            vehicle.pressSeatRight();
            setHeat(seatR, seatRDots, vehicle.seatShown(false), 3);
        });
        seatRDots = (LinearLayout) seatR.getChildAt(1);
        seatR.setOnLongClickListener(v -> {
            vehicle.seatOff(false);
            setHeat(seatR, seatRDots, 0, 3);
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            return true;
        });
        slotKey = "sedileD";
        slot(bar, seatR, 1, 92);
        // 16/11 (Chat N): fino a 2 posti in più per app, scelti in Impostazioni › Home e barra › Barra in basso
        java.util.Map<String, String> extra = barAppMap();
        for (String k : new String[]{"app1", "app2"}) {
            if (!extra.containsKey(k)) continue;
            slotKey = k;
            slot(bar, new View(c), 1, 96);   // segnaposto: applyBarApps ci mette l'app
        }
        applyBarApps(bar);    // 1.0.1.124: app messe al posto dei tasti
        applyBarOrder(bar);   // 1.0.1.124: ordine scelto dall'utente
        // 16/11 (Chat N): tasti nascosti (mai Home e Veicolo) e posti in più rimasti senza app (app disinstallata)
        java.util.List<String> hid = java.util.Arrays.asList(prefs.barHidden().split(","));
        for (int i = 0; i < bar.getChildCount(); i++) {
            FrameLayout f = (FrameLayout) bar.getChildAt(i);
            String k = keys.get(f);
            boolean emptyExtra = k != null && k.startsWith("app") && f.getChildCount() > 0 && f.getChildAt(0).getClass() == View.class;
            if ((replaceable(k) && hid.contains(k)) || emptyExtra) f.setVisibility(GONE);
        }
        barSig = barSignature();
        return bar;
    }

    /** posto della barra: larghezza in proporzione (weight), contenuto centrato largo w dp (-2 = il suo) */
    private void slot(LinearLayout bar, View v, float weight, int w) {
        FrameLayout f = new FrameLayout(getContext());
        f.addView(v, new FrameLayout.LayoutParams(w == -2 ? -2 : dp(w), dp(82), Gravity.CENTER));
        bar.addView(f, Ui.lpWeight(0, -1, weight));
        keys.put(f, slotKey != null ? slotKey : "x" + bar.getChildCount());
        slotKey = null;
    }

    private String slotKey;

    /** 16/11 (Chat N): impostazioni della barra al momento della costruzione; se cambiano, refreshNav la ricostruisce */
    private String barSig;

    private String barSignature() {
        return prefs.barApps() + "#" + prefs.barOrder() + "#" + prefs.barHidden() + "#" + prefs.cam360();
    }

    private void barLongPress() {
        OnLongClickListener edit = v -> { startEdit(); return true; };
        barView.setOnLongClickListener(edit);
        LinearLayout barRow = (LinearLayout) barView;
        for (int i = 0; i < barRow.getChildCount(); i++) barRow.getChildAt(i).setOnLongClickListener(edit);   // ai lati dei tasti
    }

    // ---- app al posto dei tasti della barra (1.0.1.124) ----

    private static final String[][] BAR_NAMES = {{"sedileS", "Sedile del guidatore", "Driver seat"}, {"volante", "Volante riscaldato", "Heated wheel"},
            {"ventola", "Ventola", "Fan"}, {"navigatore", "Navigatore", "Navigation"}, {"home", "Home", "Home"},
            {"temperatura", "Temperatura", "Temperature"}, {"musica", "Musica", "Music"}, {"360", "360", "360"},
            {"veicolo", "Veicolo", "Vehicle"}, {"telefono", "Telefono", "Phone"}, {"androidauto", "Android Auto", "Android Auto"},
            {"sedileD", "Sedile del passeggero", "Passenger seat"},
            {"app1", "Posto in più 1", "Extra slot 1"}, {"app2", "Posto in più 2", "Extra slot 2"}};   // 16/11: posti in più per app

    /** pubblico dal 16/11: lo usa anche Impostazioni › Home e barra › Barra in basso */
    public static String barName(String key) {
        for (String[] n : BAR_NAMES) if (n[0].equals(key)) return L.it() ? n[1] : n[2];
        return key;
    }

    private static boolean replaceable(String key) {
        return key != null && !key.equals("home") && !key.equals("veicolo");
    }

    private java.util.Map<String, String> barAppMap() {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        for (String e : prefs.barApps().split(";")) {
            int i = e.indexOf('=');
            if (i > 0) m.put(e.substring(0, i), e.substring(i + 1));
        }
        return m;
    }

    private void saveBarAppMap(java.util.Map<String, String> m) {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : m.entrySet()) {
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        prefs.setBarApps(sb.toString());
    }

    /** pubblico dal 16/11: stesso formato per le Impostazioni (pacchetto|etichetta) */
    public static String appId(com.mg4.launcher.apps.AppCatalog.App a) {
        // il nome salvato di «Attività» resta quello italiano: in inglese la tessera ora si chiama «Tasks»
        String label = a.component != null && a.component.getClassName().endsWith(".TaskManagerActivity") ? "Attività" : a.label;
        return (a.packageName == null ? "" : a.packageName) + "|" + label.replace(";", ",").replace("=", "-");
    }

    private com.mg4.launcher.apps.AppCatalog.App findApp(java.util.List<com.mg4.launcher.apps.AppCatalog.App> all, String id) {
        for (com.mg4.launcher.apps.AppCatalog.App a : all) if (appId(a).equals(id)) return a;
        String pkg = id.contains("|") ? id.substring(0, id.indexOf('|')) : id;   // etichetta cambiata: basta il pacchetto
        for (com.mg4.launcher.apps.AppCatalog.App a : all) if (pkg.equals(a.packageName)) return a;
        return null;
    }

    /** mette le app scelte al posto dei tasti (il posto resta largo come un tasto semplice) */
    private void applyBarApps(LinearLayout bar) {
        java.util.Map<String, String> m = barAppMap();
        if (m.isEmpty()) return;
        java.util.List<com.mg4.launcher.apps.AppCatalog.App> all = host.barChoices();
        for (int i = 0; i < bar.getChildCount(); i++) {
            FrameLayout f = (FrameLayout) bar.getChildAt(i);
            String key = keys.get(f);
            if (!replaceable(key) || !m.containsKey(key)) continue;
            com.mg4.launcher.apps.AppCatalog.App a = findApp(all, m.get(key));
            if (a == null) continue;   // app disinstallata: torna il tasto di serie
            f.removeAllViews();
            f.addView(appButton(a), new FrameLayout.LayoutParams(dp(96), dp(82), Gravity.CENTER));
            LayoutParams lp = (LayoutParams) f.getLayoutParams();
            lp.weight = 1;
            f.setLayoutParams(lp);
        }
    }

    /** tasto della barra con l'app: simbolo bianco come gli altri (o l'icona originale se non si isola) */
    private FrameLayout appButton(com.mg4.launcher.apps.AppCatalog.App a) {
        Context c = getContext();
        FrameLayout f = new FrameLayout(c);
        f.setBackground(press(0, 24));
        f.setClickable(true);
        f.setContentDescription(a.label);
        f.setOnClickListener(v -> host.launchApp(a));
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        f.addView(iv, new FrameLayout.LayoutParams(dp(58), dp(58), Gravity.CENTER));
        appGlyph(a, iv, true);
        return f;
    }

    /** disegno bianco dell'app (come la pagina App); bar = sulla barra, senza tessera colorata */
    private void appGlyph(com.mg4.launcher.apps.AppCatalog.App a, ImageView iv, boolean bar) {
        if (a.iconRes != 0) {
            iv.setImageResource(a.iconRes);
            iv.setColorFilter(WHITE);
            return;
        }
        new Thread(() -> {
            android.graphics.drawable.Drawable d = host.appIcon(a);
            String key = a.packageName + "/" + a.label;
            Bitmap b = IconStyler.style(key, d, 0xFFFFFFFF);
            boolean glyph = IconStyler.isGlyph(b);
            Bitmap orig = glyph ? null : IconStyler.squircled(d);
            post(() -> iv.setImageBitmap(glyph ? b : orig));
        }, "mg4-icon").start();
    }

    /** elenco delle app per il tasto toccato in modalità «sposta» */
    private void pickBarApp(String key) {
        Context c = getContext();
        FrameLayout root = host.overlay();
        java.util.List<com.mg4.launcher.apps.AppCatalog.App> all = host.barChoices();
        java.util.Map<String, String> m = barAppMap();
        FrameLayout dim = new FrameLayout(c);
        dim.setBackgroundColor(0x99000000);
        dim.setClickable(true);
        dim.setOnClickListener(v -> root.removeView(dim));
        LinearLayout card = Ui.column(c);
        card.setBackground(chipBg(0xF02A1E48, dp(30)));
        card.setPadding(dp(36), dp(28), dp(36), dp(24));
        card.setClickable(true);
        LinearLayout head = Ui.row(c);
        head.addView(Ui.oneLine(Ui.text(c, tr("Cosa mettere al posto di «", "What to put instead of «") + barName(key) + "»?", 30, WHITE, Ui.MEDIUM)),
                Ui.lpWeight(0, -2, 1));
        if (m.containsKey(key)) {
            TextView back = Ui.oneLine(Ui.text(c, tr("Rimetti «", "Restore «") + barName(key) + "»", 21, WHITE, Ui.MEDIUM));
            back.setGravity(Gravity.CENTER);
            back.setPadding(dp(24), 0, dp(24), 0);
            back.setBackground(pressChip(c, 0x33FFFFFF, 20, t));
            back.setClickable(true);
            back.setOnClickListener(v -> {
                m.remove(key);
                saveBarAppMap(m);
                root.removeView(dim);
                rebuildBar();
            });
            head.addView(back, Ui.margins(new LayoutParams(-2, dp(56)), dp(12), 0, 0, 0));
        }
        TextView cancel = Ui.oneLine(Ui.text(c, tr("Annulla", "Cancel"), 21, WHITE, Ui.MEDIUM));
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(dp(24), 0, dp(24), 0);
        cancel.setBackground(pressChip(c, 0x33FFFFFF, 20, t));
        cancel.setClickable(true);
        cancel.setOnClickListener(v -> root.removeView(dim));
        head.addView(cancel, Ui.margins(new LayoutParams(-2, dp(56)), dp(12), 0, 0, 0));
        card.addView(head, new LayoutParams(-1, -2));
        android.widget.ScrollView sv = new android.widget.ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout list = Ui.column(c);
        sv.addView(list);
        final int perRow = 8;
        LinearLayout row = null;
        String cur = m.get(key);
        for (int i = 0; i < all.size(); i++) {
            com.mg4.launcher.apps.AppCatalog.App a = all.get(i);
            if (i % perRow == 0) {
                row = Ui.row(c);
                list.addView(row, Ui.margins(new LayoutParams(-1, -2), 0, dp(14), 0, 0));
            }
            LinearLayout cell = Ui.column(c);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(0, dp(8), 0, dp(8));
            cell.setBackground(press(appId(a).equals(cur) ? 0x33FFFFFF : 0, 20));
            cell.setClickable(true);
            cell.setOnClickListener(v -> {
                m.put(key, appId(a));
                saveBarAppMap(m);
                root.removeView(dim);
                rebuildBar();
            });
            FrameLayout box = new FrameLayout(c);
            box.setBackground(new AppIcon.Tile(0xFF6B7385, 0xFF9AA3B5));
            ImageView iv = new ImageView(c);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            box.addView(iv, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
            if (a.iconRes != 0) {
                int[] col2 = AppIcon.colorsFor(c, a.iconRes);
                box.setBackground(new AppIcon.Tile(col2[0], col2[1]));
            } else {
                new Thread(() -> {
                    int[] col2 = AppIcon.fromAccent(IconStyler.accent(a.packageName + "/" + a.label, host.appIcon(a)));
                    post(() -> box.setBackground(new AppIcon.Tile(col2[0], col2[1])));
                }, "mg4-icon").start();
            }
            appGlyph(a, iv, false);
            cell.addView(box, new LayoutParams(dp(72), dp(72)));
            TextView lb = Ui.oneLine(Ui.text(c, a.label, 16, WHITE, Ui.MEDIUM));
            lb.setGravity(Gravity.CENTER);
            cell.addView(lb, Ui.margins(new LayoutParams(-1, -2), dp(4), dp(8), dp(4), 0));
            row.addView(cell, Ui.lpWeight(0, -2, 1));
        }
        if (row != null) for (int k = row.getChildCount(); k < perRow; k++) row.addView(new View(c), Ui.lpWeight(0, 1, 1));
        card.addView(sv, Ui.margins(new LayoutParams(-1, dp(470)), 0, dp(6), 0, 0));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(1500), -2, Gravity.CENTER);
        dim.addView(card, clp);
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
    }

    /** ricostruisce la barra (app scelte, ordine) restando nella modalità «sposta» se aperta */
    private void rebuildBar() {
        // 1.0.1.129: la barra può stare nel piede sotto le pagine (takeFooter), non nella home: si rimette nel suo contenitore
        ViewGroup holder = (ViewGroup) barView.getParent();
        if (holder == null) holder = this;
        int idx = holder.indexOfChild(barView);
        ViewGroup.LayoutParams lp = barView.getLayoutParams();
        holder.removeView(barView);
        // 16/11 (secondo controllo): via le chiavi dei tasti vecchi, altrimenti ogni ricostruzione (ora anche da
        // Impostazioni › Barra in basso) lasciava nella mappa i tasti tolti con tutte le loro viste
        if (barView instanceof ViewGroup) {
            ViewGroup old = (ViewGroup) barView;
            for (int i = 0; i < old.getChildCount(); i++) keys.remove(old.getChildAt(i));
        }
        barView = buildBar(getContext());
        holder.addView(barView, idx, lp);
        barLongPress();
        markBar();
        com.mg4.launcher.svc.Diag.put("home.barraApp", prefs.barApps().isEmpty() ? "nessuna" : prefs.barApps());
    }

    // =========================================================================================
    // 1.0.1.124: modalità «sposta» — tasti della barra e schede della home riordinabili
    // =========================================================================================

    private final java.util.Map<View, String> keys = new java.util.HashMap<>();
    private boolean editMode;
    private View editBar;
    private android.animation.ValueAnimator wiggle;
    private ImageView ghost;
    private View dragged;
    private LinearLayout dragRow;
    private float downX, downY, ghostX0, ghostY0;

    /** viste nell'ordine salvato (chiavi separate da virgola); quelle nuove o mancanti in fondo, nell'ordine di serie */
    private java.util.List<View> ordered(View[] all, String order) {
        java.util.List<View> out = new java.util.ArrayList<>();
        if (order != null && !order.isEmpty()) {
            for (String k : order.split(",")) {
                for (View v : all) if (k.equals(keys.get(v)) && !out.contains(v)) out.add(v);
            }
        }
        for (View v : all) if (!out.contains(v)) out.add(v);
        return out;
    }

    private String orderOf(LinearLayout row) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < row.getChildCount(); i++) {
            String k = keys.get(row.getChildAt(i));
            if (k == null) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(k);
        }
        return sb.toString();
    }

    /**
     * 28/11: larghezze e spazi li dà la griglia ({@link HomeGrid}). Prima (1.0.1.132) una scheda si allargava a
     * riempire la riga; dal 28/11 (l'utente) nessuna cambia misura da sola: si cambiano a mano in «sposta».
     */
    private void fixTileMargins() {
        grid.requestLayout();
        if (emptyHint != null) emptyHint.setVisibility(lastVisibleTile() == null ? VISIBLE : GONE);
    }

    /** misura scelta a mano per un riquadro (Prefs.tileCols, «chiave:misura» separate da virgola) */
    private String savedSize(String key, String def) {
        for (String e : prefs.tileCols().split(",")) if (e.startsWith(key + ":")) return e.substring(key.length() + 1);
        return def;
    }

    private void saveSize(String key, String val) {
        java.util.List<String> l = new java.util.ArrayList<>();
        for (String e : prefs.tileCols().split(",")) if (!e.isEmpty() && !e.startsWith(key + ":")) l.add(e);
        l.add(key + ":" + val);
        prefs.setTileCols(android.text.TextUtils.join(",", l));
    }

    /**
     * 29/11 (l'utente): misure della Navigazione: 2 colonne a piena altezza (456 × 535), 2 colonne a mezza (456 × 259),
     * 1 colonna a piena (220 × 535). 29/11 02:05: anche 3 e 4 colonne a mezza. 29/11 03:46: anche 3 colonne a piena
     * altezza (692 × 535, stesso disegno di 2 colonne, solo più largo; anteprima coordinatore/widget-fissi).
     * Il disegno di ogni misura è della Chat T (NavCardView). Si cambia tirando i bordi in «sposta».
     * 29/11 23:04 (l'utente): anche 4 colonne a piena altezza (928 × 535, stesso disegno, solo più largo).
     */
    private static final String[] NAV_SIZES = {"1", "2", "3", "4", "2h", "3h", "4h"};

    /** colonne di una misura salvata («2», «3h»…): la prima cifra, da 1 a 4 */
    private static int sizeCols(String sz) {
        int n = sz == null || sz.isEmpty() ? 2 : sz.charAt(0) - '0';
        return n >= 1 && n <= 4 ? n : 2;
    }

    private void applyNavSize(View v, String sz) {
        grid.setSpan(v, sizeCols(sz), sz.endsWith("h") ? HomeGrid.HALF : HomeGrid.FULL);
    }

    /**
     * 29/11 00:10 (l'utente): misure dell'Auto (dal 29/11 03:46 si cambiano tirando i bordi in «sposta»): 2 colonne a piena altezza (456 × 535)
     * o a mezza (456 × 259). A mezza: niente scritta «tocca per girare», retronebbia 64 più in alto.
     * 29/11 02:11 (l'utente): anche 3 e 4 colonne, piena e mezza. 29/11 02:50 (l'utente): niente caselle in più nelle
     * misure larghe: tutto come a 2 colonne (scritta, retronebbia, «In carica», chiave e diritti agli stessi posti),
     * solo l'auto più grande e centrata. Anteprima coordinatore/anteprima-auto-grande-*.png (big.py): a 3 colonne
     * piena l'area dell'auto parte 120 sotto il bordo, così l'auto resta ad almeno 8 px dal retronebbia.
     */
    private static final String[] AUTO_SIZES = {"2", "2h", "3", "3h", "4", "4h"};

    private void applyAutoSize(View v, String sz) {
        int cols = sizeCols(sz) >= 2 ? sizeCols(sz) : 2;
        boolean half = sz.endsWith("h");
        grid.setSpan(v, cols, half ? HomeGrid.HALF : HomeGrid.FULL);
        carHalf = half;
        carCols = cols;
        if (carDragTv != null) carDragTv.setVisibility(!half && (car3d != null || carViews != null) ? VISIBLE : GONE);
        if (parkLamp != null) parkLamp.setLayoutParams(parkLampLp((FrameLayout.LayoutParams) parkLamp.getLayoutParams()));
        if (heatBox != null) relayKey(heatBox, heatChip, 0);
        if (opdBox != null) relayKey(opdBox, opdBtn, 1);
        if (lkaBox != null) relayKey(lkaBox, lkaBtn, 2);
        placeKeys();
        if (stateBanner != null) stateBanner.setLayoutParams(bannerLp((FrameLayout.LayoutParams) stateBanner.getLayoutParams()));
        int[] a = carArea();
        for (View cv : new View[]{carFlat, carViews, car3d}) {
            if (cv == null || cv.getParent() != carFrame) continue;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) cv.getLayoutParams();
            lp.setMargins(a[0], a[1], a[2], a[3]);
            cv.setLayoutParams(lp);
        }
    }

    private boolean carHalf;
    private int carCols = 2;

    /**
     * Posto della spia ( P ): piena 84x64 a 24 dal bordo sinistro e 56 dall'alto (all'altezza del retronebbia); mezza
     * 50x38 (60 %, come l'altezza della scheda 258/533) nell'angolo a 16 dai bordi. La vista ha intorno lo spazio
     * dell'alone (12 a piena, 7 a mezza), tolto dai margini.
     */
    private FrameLayout.LayoutParams parkLampLp(FrameLayout.LayoutParams lp) {
        int h = dp(carHalf ? 38 : 64), w = ParkTelltale.widthFor(h), pad = ParkTelltale.padFor(h);
        if (lp == null) lp = new FrameLayout.LayoutParams(0, 0, Gravity.TOP | Gravity.START);
        lp.width = w + 2 * pad;
        lp.height = h + 2 * pad;
        lp.leftMargin = dp(carHalf ? 16 : 24) - pad;
        lp.topMargin = dp(carHalf ? 16 : 56) - pad;
        return lp;
    }

    /** vista dell'icona One pedal / LKA dentro il tasto di vetro (nascondere o mostrare il tasto, non la vista) */
    private ImageView assistButton(Context c, int res, String desc) {
        ImageView b = new ImageView(c);
        b.setImageResource(res);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setContentDescription(desc);
        return b;
    }

    /**
     * Posto del tasto di vetro n (0 riscaldamento batteria, 1 One pedal, 2 LKA), in basso a sinistra della scheda Auto:
     * piena 68 × 68 a x 24, 148, 272 (56 liberi fra l'uno e l'altro) e 18 dal fondo; mezza 54 × 54 a x 16, 106, 196
     * (36 liberi) e 16 dal fondo. La chiave del tagliando parte a x 394: restano 54 px liberi (piena), 144 (mezza).
     */
    private FrameLayout.LayoutParams assistLp(FrameLayout.LayoutParams lp, int n) {
        int box = dp(carHalf ? 54 : 68);   // 12/12 (l'utente, variante B distanziata): tasto 68 (54 a mezza)
        if (lp == null) lp = new FrameLayout.LayoutParams(0, 0);
        lp.gravity = Gravity.BOTTOM | Gravity.START;
        lp.width = lp.height = box;
        lp.leftMargin = dp(carHalf ? 16 + n * 90 : 24 + n * 124);   // distanza tra i tasti 56 (36 a mezza)
        lp.bottomMargin = dp(carHalf ? 16 : 18);
        return lp;
    }

    /**
     * 23/12 (l'utente): con l'Auto larga (3 o 4 colonne) i tasti stanno al centro, sotto l'auto, contando solo quelli che
     * si vedono; a 2 colonne restano ai posti fissi di {@link #assistLp}.
     */
    private void placeKeys() {
        View[] boxes = {heatBox, opdBox, lkaBox};
        int shown = 0, i = 0;
        for (View b : boxes) if (b != null && b.getVisibility() == VISIBLE) shown++;
        for (int n = 0; n < boxes.length; n++) {
            View b = boxes[n];
            if (b == null) continue;
            FrameLayout.LayoutParams lp = assistLp((FrameLayout.LayoutParams) b.getLayoutParams(), n);
            if (carCols > 2 && b.getVisibility() == VISIBLE) {
                lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                lp.leftMargin = dp((2 * i++ - (shown - 1)) * (carHalf ? 45 : 62));   // metà del passo tra due tasti (90 / 124)
            }
            b.setLayoutParams(lp);
        }
    }

    /** posto del banner: sopra i tasti (a sinistra, al centro con l'Auto larga); larghezza al massimo quella della scheda */
    private FrameLayout.LayoutParams bannerLp(FrameLayout.LayoutParams lp) {
        if (lp == null) lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        lp.gravity = Gravity.BOTTOM | (carCols > 2 ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        lp.leftMargin = carCols > 2 ? 0 : dp(carHalf ? 16 : 24);
        lp.bottomMargin = dp(carHalf ? 16 + 54 + 10 : 18 + 68 + 12);
        return lp;
    }

    /** mostra il banner: nome della funzione e stato dopo la pressione (on = ambra, altrimenti bianco); sparisce dopo 3 s */
    private void showStateBanner(String name, String state, boolean on) {
        if (stateBanner == null) return;
        sbName.setText(name);
        sbState.setText(state);
        sbState.setTextColor(on ? FOG_ON : WHITE);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(16));
        g.setColor(0xE6202430);
        g.setStroke(dp(on ? 2 : 1), on ? 0xCCFFB020 : 0x33FFFFFF);
        stateBanner.setBackground(g);
        stateBanner.animate().cancel();
        removeCallbacks(stateBannerHide);
        stateBanner.setAlpha(1f);
        stateBanner.setVisibility(VISIBLE);
        postDelayed(stateBannerHide, 3000);
    }

    private void hideStateBanner() {
        if (stateBanner == null) return;
        stateBanner.animate().alpha(0f).setDuration(250).withEndAction(() -> {
            if (stateBanner != null) stateBanner.setVisibility(GONE);
        }).start();
    }

    private static String onOff(boolean on) {
        return on ? tr("Attivo", "On") : tr("Disattivato", "Off");
    }

    /** ridisegna un tasto di vetro alla misura piena o mezza: vista dell'icona 69 / 54 (icona = 70 % della vista, 48 / 38) */
    private void relayKey(FrameLayout box, View inner, int n) {
        box.setLayoutParams(assistLp((FrameLayout.LayoutParams) box.getLayoutParams(), n));
        FrameLayout.LayoutParams ip = (FrameLayout.LayoutParams) inner.getLayoutParams();
        ip.width = ip.height = HeatButton.sizeFor(dp(carHalf ? 38 : 48));
        inner.setLayoutParams(ip);
        if (inner instanceof ImageView) paintAssist((ImageView) inner, inner.getTag() instanceof Integer ? (Integer) inner.getTag() : 0, inner == opdBtn && opdBlocked);
    }

    /** colore di un tasto One pedal / LKA come il retronebbia: 1 acceso (ambra, vetro ambra), 0 spento (bianco), bloccato (35 %) */
    private void paintAssist(ImageView b, int v, boolean blocked) {
        b.setTag(v);
        b.setColorFilter(v == 1 ? FOG_ON : WHITE, android.graphics.PorterDuff.Mode.SRC_IN);
        b.setAlpha(blocked ? 0.35f : 1f);
        int pad = Math.round(b.getLayoutParams().width * 0.15f);
        b.setPadding(pad, pad, pad, pad);
        keyOn(b.getParent() instanceof View ? (View) b.getParent() : null, v == 1);
    }

    /** dal rilevamento dell'auto: nascosto se l'auto non ha la funzione (-1) */
    private void showAssist(VehicleClient.State s) {
        if (opdBox == null || lkaBox == null || SystemClock.uptimeMillis() < assistHoldUntil) return;
        int opd = s.opd == 1 ? 1 : s.opd == 0 ? 0 : -1, lka = s.lka == 1 ? 1 : s.lka == 0 ? 0 : -1;
        boolean blocked = s.opdInhibit > 0;
        if (lka == 1 && s.lkaMode >= 2) getContext().getSharedPreferences("home_assist", 0).edit().putInt("lkaModo", s.lkaMode).apply();
        if (opd != opdShown || blocked != opdBlocked) {
            opdShown = opd;
            opdBlocked = blocked;
            com.mg4.launcher.svc.Diag.put("home.onePedal", opd < 0 ? "nascosto" : (opd == 1 ? "acceso" : "spento") + (blocked ? " (bloccato " + s.opdInhibit + ")" : ""));
            opdBox.setVisibility(opd < 0 ? GONE : VISIBLE);
            placeKeys();
            if (opd >= 0) paintAssist(opdBtn, opd, blocked);
        }
        if (lka != lkaShown) {
            lkaShown = lka;
            com.mg4.launcher.svc.Diag.put("home.lka", lka < 0 ? "nascosto" : lka == 1 ? "acceso (modo " + s.lkaMode + ")" : "spento");
            lkaBox.setVisibility(lka < 0 ? GONE : VISIBLE);
            placeKeys();
            if (lka >= 0) paintAssist(lkaBtn, lka, false);
        }
    }

    /** One pedal: stessi codici della scheda Guida (legge 163, scrive 164); non si attiva se l'auto lo blocca */
    private void toggleOnePedal() {
        if (opdShown < 0 || opdBlocked) {
            com.mg4.launcher.svc.Diag.put("comando.ultimo", "One pedal (scheda Auto) · non eseguito" + (opdBlocked ? " (bloccato dall'auto)" : ""));
            if (opdBlocked) showStateBanner(tr("Guida a un pedale", "One pedal"), tr("Non disponibile", "Unavailable"), false);
            return;
        }
        final int want = opdShown == 1 ? 0 : 1;
        assistHoldUntil = SystemClock.uptimeMillis() + 4000;
        opdShown = want;
        paintAssist(opdBtn, want, false);
        showStateBanner(tr("Guida a un pedale", "One pedal"), onOff(want == 1), want == 1);
        new Thread(() -> {
            boolean ok = vehicle.settingSet(164, want);
            com.mg4.launcher.svc.Diag.put("comando.ultimo", "One pedal " + (want == 1 ? "acceso" : "spento") + " (scheda Auto)" + (ok ? " · inviato" : " · NON inviato"));
            if (!ok) post(() -> { assistHoldUntil = 0; opdShown = -2; showStateBanner(tr("Guida a un pedale", "One pedal"), tr("Non riuscito", "Failed"), false); });
        }, "mg4-opd-scheda").start();
    }

    /** LKA: come «Assistenza di corsia» in Sicurezza (codice 84; spenta = 1; accesa = ultimo modo usato, di serie 3 Correzione); per spegnere la stessa conferma */
    private void toggleLka() {
        if (lkaShown < 0) return;
        if (lkaShown == 1) {
            Confirm.show(host.overlay(), t, tr("Ridurre l'assistenza di corsia?", "Reduce lane assistance?"),
                    tr("L'auto ti aiuterà meno a restare nella corsia.", "The car will help you less to stay in lane."),
                    L.s(R.string.btn_cancel), tr("Conferma", "Confirm"), () -> sendLka(1));
        } else {
            int mode = getContext().getSharedPreferences("home_assist", 0).getInt("lkaModo", 3);
            sendLka(mode == 2 || mode == 3 || mode == 5 ? mode : 3);
        }
    }

    private void sendLka(final int mode) {
        final int shown = mode == 1 ? 0 : 1;
        assistHoldUntil = SystemClock.uptimeMillis() + 4000;
        lkaShown = shown;
        paintAssist(lkaBtn, shown, false);
        showStateBanner(tr("Mantenimento corsia", "Lane keeping"), onOff(shown == 1), shown == 1);
        new Thread(() -> {
            boolean ok = vehicle.settingSet(84, mode);
            com.mg4.launcher.svc.Diag.put("comando.ultimo", "LKA modo " + mode + " (scheda Auto)" + (ok ? " · inviato" : " · NON inviato"));
            if (!ok) post(() -> { assistHoldUntil = 0; lkaShown = -2; showStateBanner(tr("Mantenimento corsia", "Lane keeping"), tr("Non riuscito", "Failed"), false); });
        }, "mg4-lka-scheda").start();
    }

    /** tasto tondo del riscaldamento batteria (v: 1 acceso, 0 spento, -1 nascosta: interruttore spento o l'auto non dà l'impostazione) */
    private void showHeatChip(int v) {
        if (heatBox == null || v == heatChipShown) return;
        heatChipShown = v;
        com.mg4.launcher.svc.Diag.put("home.risc", v < 0 ? "nascosta" : v == 1 ? "acceso" : "spento");
        if (v < 0) {
            if (heatBox.getVisibility() != GONE) { heatBox.setVisibility(GONE); placeKeys(); }
            return;
        }
        boolean on = v == 1;
        heatChip.setOn(on);
        heatChip.setContentDescription(tr("Riscaldamento batteria ", "Battery heating ") + (on ? tr("acceso", "on") : tr("spento", "off")));
        keyOn(heatBox, on);
        if (heatBox.getVisibility() != VISIBLE) { heatBox.setVisibility(VISIBLE); placeKeys(); }
    }

    /** tocco sul tasto: cambia l'impostazione dell'auto (stesso comando della scheda Batteria) */
    private void toggleBatteryHeat() {
        int cur = com.mg4.launcher.svc.EnergyMonitor.batteryHeatingCached();
        if (cur < 0) return;
        int want = cur == 1 ? 0 : 1;
        showHeatChip(want);   // subito sullo schermo; l'auto conferma alla prossima lettura
        showStateBanner(tr("Riscaldamento batteria", "Battery heating"), onOff(want == 1), want == 1);
        new Thread(() -> {
            com.mg4.launcher.svc.CarProps cp = com.mg4.launcher.svc.VehicleClient.carProps();
            boolean ok = cp != null && cp.setInt(com.mg4.launcher.svc.CarProps.BATT_HEAT, want == 1 ? 1 : 2);
            com.mg4.launcher.svc.Diag.put("comando.ultimo", "riscaldamento batteria " + (want == 1 ? "acceso" : "spento")
                    + " (scheda Auto)" + (ok ? " · inviato" : " · NON inviato"));
            if (ok) com.mg4.launcher.svc.EnergyMonitor.batteryHeatingChanged(want);
            else post(() -> {
                showHeatChip(cur);
                showStateBanner(tr("Riscaldamento batteria", "Battery heating"), tr("Non riuscito", "Failed"), false);
            });
        }, "mg4-risc-scheda").start();
    }

    /** spia ( P ): compare sfumando e ingrandendosi un po' (300 ms), sparisce sfumando (250 ms); opacità piena 72 % */
    private void showParkLamp(boolean on) {
        if (parkLamp == null || on == parkShown) return;
        parkShown = on;
        com.mg4.launcher.svc.Diag.put("home.spiaP", on ? "accesa" : "spenta");
        parkLamp.animate().cancel();
        if (on) {
            parkLamp.setAlpha(0f);
            parkLamp.setScaleX(0.8f);
            parkLamp.setScaleY(0.8f);
            parkLamp.setVisibility(VISIBLE);
            parkLamp.animate().alpha(0.72f).scaleX(1f).scaleY(1f).setDuration(300).start();
        } else {
            parkLamp.animate().alpha(0f).setDuration(250).withEndAction(() -> {
                if (parkLamp != null && !parkShown) parkLamp.setVisibility(GONE);
            }).start();
        }
    }

    /** margini dell'area dell'auto (sinistra, sopra, destra, sotto): 0 a 2 colonne e a mezza altezza */
    private int[] carArea() {
        // chat B 11/12: fascia in basso riservata ai tasti riscaldamento, One pedal e LKA (l'auto non ci passa sopra)
        if (carCols <= 2 || carHalf) return new int[]{0, 0, 0, dp(carHalf ? 78 : 94)};
        return new int[]{dp(16), dp(carCols == 3 ? 120 : 40), dp(16), dp(64)};
    }

    private FrameLayout.LayoutParams carAreaLp() {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -1);
        int[] a = carArea();
        lp.setMargins(a[0], a[1], a[2], a[3]);
        return lp;
    }

    private TextView emptyHint;

    private View tileByKey(String k) {
        for (int i = 0; i < grid.getChildCount(); i++) if (k.equals(keys.get(grid.getChildAt(i)))) return grid.getChildAt(i);
        return null;
    }

    private View lastVisibleTile() {
        for (int i = grid.getChildCount() - 1; i >= 0; i--) if (grid.getChildAt(i).getVisibility() == VISIBLE) return grid.getChildAt(i);
        return null;
    }

    private static String tileName(String k) {
        switch (k == null ? "" : k) {
            case "batteria": return tr("Batteria", "Battery");
            case "media": return tr("Musica", "Media");
            case "meteo": return tr("Meteo", "Weather");
            case "auto": return tr("Auto", "Car");
            case "navigazione": return tr("Navigazione", "Navigation");
            case "gomme": return tr("Gomme", "Tyres");
            default: return k;
        }
    }

    /** nasconde i riquadri scelti dall'utente (Prefs.tileHidden) */
    private void applyHidden() {
        java.util.List<String> h = java.util.Arrays.asList(prefs.tileHidden().split(","));
        for (int i = 0; i < grid.getChildCount(); i++) {
            View v = grid.getChildAt(i);
            v.setVisibility(h.contains(keys.get(v)) ? GONE : VISIBLE);
        }
        fixTileMargins();
    }

    private String hiddenKeys() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < grid.getChildCount(); i++) {
            View v = grid.getChildAt(i);
            if (v.getVisibility() == VISIBLE || keys.get(v) == null) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(keys.get(v));
        }
        return sb.toString();
    }

    private void setTileShown(View v, boolean show) {
        if (show) {
            // 29/11: torna nella sua cella se è libera, se no nella prima libera; se non c'è posto resta nascosto
            int[] p = grid.posOf(v), s = grid.spanOf(v);
            if (p == null || !grid.fits(v, p[0], p[1] == 1, s[0], s[1])) {
                int[] f = grid.firstFree(v, s[0], s[1]);
                if (f == null) {
                    android.widget.Toast.makeText(getContext(), tr("Non c'è posto: togli o stringi un riquadro",
                            "No room: remove or shrink a tile"), android.widget.Toast.LENGTH_LONG).show();
                    com.mg4.launcher.svc.Diag.put("home.riquadri", "niente posto per " + keys.get(v));
                    return;
                }
                grid.setPos(v, f[0], f[1] == 1);
            }
            savePositions();
        } else if (v == selTile) select(null);
        v.setVisibility(show ? VISIBLE : GONE);
        prefs.setTileHidden(hiddenKeys());
        fixTileMargins();
        post(this::markTilesForEdit);   // dopo la nuova impaginazione (le larghezze cambiano)
        com.mg4.launcher.svc.Diag.put("home.riquadri", (show ? "rimesso " : "tolto ") + keys.get(v) + " · nascosti: "
                + (prefs.tileHidden().isEmpty() ? "nessuno" : prefs.tileHidden()));
    }

    /** in «sposta»: tasto «Aggiungi riquadro» se ce ne sono di nascosti e cornice del riquadro scelto (al suo posto nuovo) */
    private void markTilesForEdit() {
        for (int i = 0; i < grid.getChildCount(); i++) grid.getChildAt(i).getOverlay().clear();   // resti dei tondi di prima
        if (addTileBtn != null) addTileBtn.setVisibility(editMode && !hiddenKeys().isEmpty() ? VISIBLE : GONE);
        if (!editMode || selTile == null || selTile.getVisibility() != VISIBLE) { select(null); return; }
        if (resizing) return;
        grid.setFrame(tileRect(selTile, new android.graphics.Rect()), "");
        grid.setMenu(tileName(keys.get(selTile)), tr("Rimuovi", "Remove"));
    }

    private TextView addTileBtn;
    private WeatherTile weatherTile;
    private TyresTile tyresTile;

    /** riquadri che si possono mettere a mezza altezza (220 × 259) */
    private static boolean resizable(String k) {
        return "batteria".equals(k) || "meteo".equals(k) || "media".equals(k);   // 29/11: anche Musica (2 colonne)
    }

    private boolean isHalf(View v) {
        return java.util.Arrays.asList(prefs.tileHalf().split(",")).contains(keys.get(v));
    }

    /** misura del riquadro nella griglia e disegno interno (piena o mezza altezza) */
    private void applyTileHalf(View v, boolean half) {
        String k = keys.get(v);
        grid.setSpan(v, "media".equals(k) ? 2 : 1, half ? HomeGrid.HALF : HomeGrid.FULL);
        if ("batteria".equals(k)) setBatteryHalf(half);
        else if ("meteo".equals(k) && weatherTile != null) weatherTile.setHalf(half);
        else if ("media".equals(k)) setMediaHalf(half);
    }

    // ---- 29/11 03:46 (l'utente, anteprime coordinatore/widget-fissi): riquadri fermi nella loro cella, misura cambiata
    // tirando i bordi della cornice ad angoli (come One UI), «Rimuovi» nel menu sotto al posto dei tondi «−» ⇕ ⤢

    /** riquadro scelto in «sposta» (cornice e menu), null = nessuno */
    private View selTile;
    /** tocco iniziato sul menu del riquadro scelto */
    private boolean menuTouch;
    /** bordi tirati (EDGE_*) e misura che si sta mostrando: colonna, metà sotto, colonne, righe */
    private boolean resizing;
    private int resizeEdges, rsCol, rsCols, rsRows, pvCol, pvCols, pvRows;
    private boolean rsBottom, pvBottom;
    /** cella dove andrà il riquadro trascinato (-1 = nessuna libera) */
    private int tgtCol = -1;
    private boolean tgtBottom;
    private static final int EDGE_L = 1, EDGE_R = 2, EDGE_T = 4, EDGE_B = 8;

    /** misure ammesse per riquadro: colonne e «h» = mezza altezza */
    private static boolean allowedSize(String k, int cols, boolean half) {
        String sz = cols + (half ? "h" : "");
        String[] ok;
        switch (k == null ? "" : k) {
            case "batteria": case "meteo": ok = new String[]{"1", "1h"}; break;
            case "auto": ok = AUTO_SIZES; break;
            case "navigazione": ok = NAV_SIZES; break;
            case "gomme": ok = new String[]{"1h"}; break;   // 29/11: una misura sola, 1 colonna a mezza altezza
            default: ok = new String[]{"2", "2h"}; break;   // Musica: 2 colonne, piena o mezza altezza (29/11)
        }
        return java.util.Arrays.asList(ok).contains(sz);
    }

    /** lati che si possono tirare: Batteria, Meteo e Musica solo in altezza, Auto e Navigazione tutti */
    private static int edgesFor(String k) {
        if (resizable(k)) return EDGE_T | EDGE_B;
        if ("auto".equals(k) || "navigazione".equals(k)) return EDGE_L | EDGE_R | EDGE_T | EDGE_B;
        return 0;
    }

    private android.graphics.Rect tileRect(View v, android.graphics.Rect out) {
        out.set(v.getLeft(), v.getTop(), v.getRight(), v.getBottom());
        return out;
    }

    /** sceglie il riquadro (cornice ad angoli e menu con il nome e «Rimuovi»); null toglie tutto */
    private void select(View v) {
        selTile = v;
        resizing = false;
        if (v != null) v.setRotation(0);   // il riquadro scelto non tremola: la cornice resta dritta
        grid.setFrame(v == null ? null : tileRect(v, new android.graphics.Rect()), "");
        grid.setMenu(v == null ? null : tileName(keys.get(v)), tr("Rimuovi", "Remove"));
    }

    /** lati della cornice sotto il dito (coordinate della griglia): fascia di 32 px per parte intorno alla linea */
    private int edgeAt(View v, float x, float y) {
        int allow = edgesFor(keys.get(v));
        if (allow == 0) return 0;
        float band = dp(32), off = dp(8);
        float l = v.getLeft() - off, r = v.getRight() + off, t = v.getTop() - off, b = v.getBottom() + off;
        if (x < l - band || x > r + band || y < t - band || y > b + band) return 0;
        int e = 0;
        if (Math.abs(x - l) <= band) e |= EDGE_L;
        else if (Math.abs(x - r) <= band) e |= EDGE_R;
        if (Math.abs(y - t) <= band) e |= EDGE_T;
        else if (Math.abs(y - b) <= band) e |= EDGE_B;
        return e & allow;
    }

    /** punto del tocco in coordinate della griglia */
    private float[] gridPoint(android.view.MotionEvent e) {
        int[] g = new int[2];
        grid.getLocationOnScreen(g);
        return new float[]{e.getRawX() - g[0], e.getRawY() - g[1]};
    }

    private void startResize(View v, int edges) {
        int[] p = grid.posOf(v), s = grid.spanOf(v);
        if (p == null) return;
        resizing = true;
        resizeEdges = edges;
        rsCol = pvCol = p[0];
        rsCols = pvCols = s[0];
        rsRows = pvRows = s[1];
        rsBottom = pvBottom = s[1] == HomeGrid.HALF && p[1] == 1;
        grid.setMenu(null, null);   // mentre si tira il bordo si vede solo la cornice
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
    }

    /** la cornice segue il dito a scatti di una colonna o di mezza altezza, solo su misure ammesse e posti liberi */
    private void moveResize(float x, float y) {
        float st = grid.step(), gap = dp(16);
        int col = rsCol, cols = rsCols;
        if ((resizeEdges & EDGE_R) != 0) {
            int right = Math.max(rsCol + 1, Math.min(HomeGrid.COLS, Math.round((x + gap / 2f) / st)));
            cols = right - rsCol;
        } else if ((resizeEdges & EDGE_L) != 0) {
            int end = rsCol + rsCols, left = Math.max(0, Math.min(end - 1, Math.round(x / st)));
            col = left;
            cols = end - left;
        }
        // altezza in mezze righe: 0 = in alto, 1 = metà, 2 = in basso
        int top = rsRows == HomeGrid.FULL || !rsBottom ? 0 : 1, bot = rsRows == HomeGrid.FULL || rsBottom ? 2 : 1;
        float mid = grid.getHeight() / 2f;
        if ((resizeEdges & EDGE_T) != 0) top = y < mid ? 0 : 1;
        if ((resizeEdges & EDGE_B) != 0) bot = y > mid ? 2 : 1;
        if (top >= bot) return;
        int rows = bot - top == 2 ? HomeGrid.FULL : HomeGrid.HALF;
        boolean bottom = rows == HomeGrid.HALF && top == 1;
        if (col == pvCol && cols == pvCols && rows == pvRows && bottom == pvBottom) return;
        if (!allowedSize(keys.get(selTile), cols, rows == HomeGrid.HALF) || !grid.fits(selTile, col, bottom, cols, rows)) return;
        pvCol = col;
        pvCols = cols;
        pvRows = rows;
        pvBottom = bottom;
        android.graphics.Rect r = new android.graphics.Rect();
        grid.cellRect(col, bottom, cols, rows, r);
        grid.setFrame(r, cols == 1 ? tr("1 colonna", "1 column") : cols + tr(" colonne", " columns"));
        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
    }

    /** dito alzato: il riquadro prende la misura e la cella della cornice */
    private void endResize() {
        if (!resizing) return;
        resizing = false;
        View v = selTile;
        if (v == null) return;
        boolean changed = pvCol != rsCol || pvCols != rsCols || pvRows != rsRows || pvBottom != rsBottom;
        if (changed) {
            String k = keys.get(v), sz = pvCols + (pvRows == HomeGrid.HALF ? "h" : "");
            if ("auto".equals(k)) { saveSize(k, sz); applyAutoSize(v, sz); }
            else if ("navigazione".equals(k)) { saveSize(k, sz); applyNavSize(v, sz); }
            else if (resizable(k)) setHalfPref(v, pvRows == HomeGrid.HALF);
            grid.setPos(v, pvCol, pvBottom);
            savePositions();
            com.mg4.launcher.svc.Diag.put("home.riquadri", k + " misura " + sz + " · colonna " + (pvCol + 1)
                    + (pvRows == HomeGrid.HALF ? (pvBottom ? " sotto" : " sopra") : ""));
        }
        grid.setFrame(null, "");
        post(this::markTilesForEdit);   // dopo la nuova impaginazione: cornice alla misura vera
    }

    /** Batteria e Meteo: piena o mezza altezza, salvato nelle preferenze */
    private void setHalfPref(View v, boolean half) {
        java.util.List<String> l = new java.util.ArrayList<>();
        for (String k : prefs.tileHalf().split(",")) if (!k.isEmpty() && !k.equals(keys.get(v))) l.add(k);
        if (half) l.add(keys.get(v));
        prefs.setTileHalf(android.text.TextUtils.join(",", l));
        applyTileHalf(v, half);
    }

    /** celle salvate («chiave:colonna:metà», metà 1 = sotto) */
    private void savePositions() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < grid.getChildCount(); i++) {
            View v = grid.getChildAt(i);
            int[] p = grid.posOf(v);
            if (p == null || keys.get(v) == null) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(keys.get(v)).append(':').append(p[0]).append(':').append(p[1]);
        }
        prefs.setTilePos(sb.toString());
    }

    /**
     * Celle dei riquadri all'avvio. Nessuna salvata (prima volta): come l'impaginazione di prima, da sinistra.
     * Riquadri senza cella (nuovi) o che si coprirebbero (misura salvata cambiata): prima cella libera.
     */
    private void loadPositions() {
        String saved = prefs.tilePos();
        if (saved.isEmpty()) {
            grid.flow();
            return;
        }
        java.util.Map<String, int[]> m = new java.util.HashMap<>();
        for (String e : saved.split(",")) {
            String[] f = e.split(":");
            if (f.length != 3) continue;
            try {
                m.put(f[0], new int[]{Integer.parseInt(f[1]), Integer.parseInt(f[2])});
            } catch (NumberFormatException ex) {
                com.mg4.launcher.svc.Diag.put("home.griglia", "cella salvata non valida: " + e);
            }
        }
        java.util.List<View> later = new java.util.ArrayList<>();
        for (int i = 0; i < grid.getChildCount(); i++) {
            View v = grid.getChildAt(i);
            int[] p = m.get(keys.get(v)), s = grid.spanOf(v);
            if (p == null) { later.add(v); continue; }
            if (v.getVisibility() != VISIBLE) { grid.setPos(v, p[0], p[1] == 1); continue; }   // nascosto: tiene il posto suo
            if (grid.fits(v, p[0], p[1] == 1, s[0], s[1])) grid.setPos(v, p[0], s[1] == HomeGrid.HALF && p[1] == 1);
            else later.add(v);
        }
        for (View v : later) {
            int[] s = grid.spanOf(v), f = grid.firstFree(v, s[0], s[1]);
            if (f != null) grid.setPos(v, f[0], f[1] == 1);
            else {
                v.setVisibility(GONE);   // nessun posto: resta nascosto, si rimette con «Aggiungi riquadro»
                prefs.setTileHidden(hiddenKeys());
            }
            com.mg4.launcher.svc.Diag.put("home.griglia", keys.get(v) + (f != null ? " messo nella colonna " + (f[0] + 1) : " senza posto: nascosto"));
        }
    }

    /** elenco dei riquadri nascosti: quello scelto torna visibile */
    private void pickHiddenTile() {
        java.util.List<View> hidden = new java.util.ArrayList<>();
        for (int i = 0; i < grid.getChildCount(); i++) if (grid.getChildAt(i).getVisibility() != VISIBLE) hidden.add(grid.getChildAt(i));
        if (hidden.isEmpty()) return;
        String[] names = new String[hidden.size()];
        for (int i = 0; i < names.length; i++) names[i] = tileName(keys.get(hidden.get(i)));
        Confirm.pick(host.overlay(), t, tr("Aggiungi un riquadro", "Add a tile"), tr("Torna al suo posto nella home", "It goes back to its place on the home"),
                names, -1, tr("Annulla", "Cancel"), i -> setTileShown(hidden.get(i), true));
    }

    private void applyBarOrder(LinearLayout bar) {
        View[] all = new View[bar.getChildCount()];
        for (int i = 0; i < all.length; i++) all[i] = bar.getChildAt(i);
        java.util.List<View> o = ordered(all, prefs.barOrder());
        bar.removeAllViews();
        for (View v : o) bar.addView(v);
    }

    public boolean editing() { return editMode; }

    private void startEdit() {
        if (editMode || screen != null) return;
        editMode = true;
        if (grid != null) grid.setEditing(true);   // 29/11 (l'utente): posti liberi della griglia visibili
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        Context c = getContext();
        // fascia in alto al posto della riga di stato: spiegazione, «Ripristina», «Fatto»
        LinearLayout b = Ui.row(c);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(dp(24), 0, dp(10), 0);
        b.setBackground(glass(c, 26));
        b.setClickable(true);
        b.addView(Ui.oneLine(Ui.text(c, tr("Trascina per spostare · tocca un widget per cambiare la misura o toglierlo · tocca un tasto della barra per metterci un'app",
                "Drag to move · tap a widget to resize or remove it · tap a bar button to put an app there"), 21, WHITE, Ui.MEDIUM)), Ui.lpWeight(0, -2, 1));
        addTileBtn = Ui.oneLine(Ui.text(c, tr("Aggiungi riquadro", "Add tile"), 21, WHITE, Ui.MEDIUM));
        addTileBtn.setGravity(Gravity.CENTER);
        addTileBtn.setPadding(dp(22), 0, dp(22), 0);
        addTileBtn.setBackground(pressChip(c, 0x33FFFFFF, 20, t));
        addTileBtn.setClickable(true);
        addTileBtn.setOnClickListener(v -> pickHiddenTile());
        b.addView(addTileBtn, Ui.margins(new LayoutParams(-2, dp(48)), 0, 0, dp(10), 0));
        TextView reset = Ui.oneLine(Ui.text(c, tr("Ripristina", "Reset"), 21, WHITE, Ui.MEDIUM));
        reset.setGravity(Gravity.CENTER);
        reset.setPadding(dp(24), 0, dp(24), 0);
        reset.setBackground(pressChip(c, 0x33FFFFFF, 20, t));
        reset.setClickable(true);
        reset.setOnClickListener(v -> resetOrder());
        b.addView(reset, new LayoutParams(-2, dp(48)));
        TextView done = Ui.oneLine(Ui.text(c, tr("Fatto", "Done"), 21, WHITE, Ui.MEDIUM));
        done.setGravity(Gravity.CENTER);
        done.setPadding(dp(30), 0, dp(30), 0);
        done.setBackground(pressChip(c, 0xFF1F6BFF, 20, t));
        done.setClickable(true);
        done.setOnClickListener(v -> stopEdit());
        b.addView(done, Ui.margins(new LayoutParams(-2, dp(48)), dp(10), 0, 0, 0));
        editBar = b;
        post(this::markTilesForEdit);   // dopo l'impaginazione (servono le larghezze dei riquadri)
        View status = getChildAt(0);
        status.setVisibility(INVISIBLE);
        // la fascia prende il posto della riga di stato (stessa altezza)
        addView(b, 0, new LayoutParams(-1, dp(52)));
        removeView(status);
        addView(status, 1, status.getLayoutParams());
        status.setVisibility(GONE);
        // tremolio leggero, come sugli smartphone
        wiggle = android.animation.ValueAnimator.ofFloat(0, (float) (2 * Math.PI));
        wiggle.setDuration(600);
        wiggle.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        wiggle.setInterpolator(new android.view.animation.LinearInterpolator());
        wiggle.addUpdateListener(a -> {
            float ph = (float) a.getAnimatedValue();
            LinearLayout bar = (LinearLayout) barView;
            for (int i = 0; i < grid.getChildCount(); i++) {
                View v = grid.getChildAt(i);
                if (v != dragged && v != selTile) v.setRotation((float) Math.sin(ph + i * 1.7) * 0.5f);
            }
            for (int i = 0; i < bar.getChildCount(); i++) {
                View v = bar.getChildAt(i);
                if (v != dragged) v.setRotation((float) Math.sin(ph + i * 1.3) * 2.2f);
            }
        });
        wiggle.start();
        com.mg4.launcher.svc.Diag.put("home.sposta", "aperta");
    }

    private void stopEdit() {
        if (!editMode) return;
        endDrag();
        editMode = false;
        if (grid != null) grid.setEditing(false);
        if (wiggle != null) wiggle.cancel();
        wiggle = null;
        LinearLayout bar = (LinearLayout) barView;
        for (int i = 0; i < grid.getChildCount(); i++) grid.getChildAt(i).setRotation(0);
        for (int i = 0; i < bar.getChildCount(); i++) bar.getChildAt(i).setRotation(0);
        select(null);
        savePositions();
        if (editBar != null) removeView(editBar);
        editBar = null;
        addTileBtn = null;
        markTilesForEdit();   // toglie i «−»
        View status = getChildAt(0);
        status.setVisibility(VISIBLE);
        prefs.setTileOrder(orderOf(grid));
        prefs.setBarOrder(orderOf(bar));
        com.mg4.launcher.svc.Diag.put("home.sposta", "salvato · schede " + orderOf(grid) + " · barra " + orderOf(bar));
    }

    private void resetOrder() {
        endDrag();
        if (!prefs.barApps().isEmpty() || !prefs.barHidden().isEmpty()) {   // anche le app sulla barra tornano tasti di serie
            prefs.setBarApps("");
            prefs.setBarHidden("");   // 16/11: e i tasti nascosti tornano visibili
            prefs.setBarOrder("");
            rebuildBar();
        }
        String[] tiles = {"batteria", "meteo", "auto", "navigazione", "media"};   // 28/11: disposizione di base nuova
        prefs.setTileHidden("gomme");   // 29/11: le Gomme non fanno parte della disposizione di base
        prefs.setTileHalf("");   // 28/11: tutti di nuovo a piena altezza
        prefs.setTileCols("");   // e Auto e Navigazione alla misura di serie
        View car = tileByKey("auto");
        if (car != null) applyAutoSize(car, "2");
        View nav = tileByKey("navigazione");
        if (nav != null) applyNavSize(nav, "2");
        for (int i = 0; i < grid.getChildCount(); i++) if (resizable(keys.get(grid.getChildAt(i)))) applyTileHalf(grid.getChildAt(i), false);
        for (int i = 0; i < grid.getChildCount(); i++)
            grid.getChildAt(i).setVisibility("gomme".equals(keys.get(grid.getChildAt(i))) ? GONE : VISIBLE);
        View[] g = new View[grid.getChildCount()];
        for (int i = 0; i < g.length; i++) g[i] = grid.getChildAt(i);
        grid.removeAllViews();
        for (View v : ordered(g, android.text.TextUtils.join(",", tiles))) grid.addView(v);
        select(null);
        grid.flow();       // 29/11: celle della disposizione di base, da sinistra
        savePositions();
        fixTileMargins();
        post(this::markTilesForEdit);
        LinearLayout bar = (LinearLayout) barView;
        View[] all = new View[bar.getChildCount()];
        for (int i = 0; i < all.length; i++) all[i] = bar.getChildAt(i);
        java.util.Arrays.sort(all, (x, y) -> Integer.compare(defaultIndex(keys.get(x)), defaultIndex(keys.get(y))));
        bar.removeAllViews();
        for (View v : all) bar.addView(v);
    }

    private static final String[] BAR_DEFAULT = {"sedileS", "volante", "ventola", "navigatore", "home", "temperatura", "musica",
            "360", "veicolo", "telefono", "androidauto", "sedileD"};

    private static int defaultIndex(String k) {
        for (int i = 0; i < BAR_DEFAULT.length; i++) if (BAR_DEFAULT[i].equals(k)) return i;
        return BAR_DEFAULT.length;
    }

    /** in modalità «sposta» la home prende tutti i tocchi: niente tasti premuti per sbaglio, solo trascinamenti */
    private boolean barTouch;

    @Override
    public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
        if (!editMode) return super.onInterceptTouchEvent(e);
        // 1.0.1.128: tocco iniziato sulla fascia (Fatto, Ripristina): tutto il gesto resta ai tasti, fino al dito alzato.
        // Prima si lasciava passare solo l'appoggio del dito e il resto lo prendeva il trascinamento: «Fatto» non scattava.
        int act = e.getActionMasked();
        if (act == android.view.MotionEvent.ACTION_DOWN) barTouch = editBar != null && hit(editBar, e);
        if (barTouch) {
            if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) barTouch = false;
            return false;
        }
        return true;
    }

    private boolean hit(View v, android.view.MotionEvent e) {
        int[] a = new int[2], me = new int[2];
        v.getLocationOnScreen(a);
        getLocationOnScreen(me);
        float x = e.getX() + me[0], y = e.getY() + me[1];
        return x >= a[0] && x < a[0] + v.getWidth() && y >= a[1] && y < a[1] + v.getHeight();
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent e) {
        if (!editMode) return super.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN: {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);   // niente cambio pagina
                downX = e.getRawX();
                downY = e.getRawY();
                float[] g = gridPoint(e);
                // 29/11: prima il menu e i bordi del riquadro scelto, poi il trascinamento
                menuTouch = grid.onMenu(g[0], g[1]);
                if (menuTouch) return true;
                int edges = selTile != null ? edgeAt(selTile, g[0], g[1]) : 0;
                if (edges != 0) { startResize(selTile, edges); return true; }
                startDrag(e);
                return true;
            }
            case android.view.MotionEvent.ACTION_MOVE:
                if (menuTouch) return true;
                if (resizing) { float[] g = gridPoint(e); moveResize(g[0], g[1]); return true; }
                moveDrag(e);
                return true;
            case android.view.MotionEvent.ACTION_UP: {
                // tocco senza trascinare su un tasto della barra = scegli l'app da metterci
                boolean tap = Math.abs(e.getRawX() - downX) < dp(14) && Math.abs(e.getRawY() - downY) < dp(14);
                if (menuTouch) {
                    menuTouch = false;
                    float[] g = gridPoint(e);
                    if (tap && selTile != null && grid.onRemove(g[0], g[1])) {
                        View rm = selTile;
                        select(null);
                        setTileShown(rm, false);   // 29/11: «Rimuovi» nel menu (prima il «−»)
                    }
                    return true;
                }
                if (resizing) { endResize(); return true; }
                View v = dragged;
                boolean onBar = dragRow == barView, onGrid = dragRow == grid;
                if (!tap && onGrid && v != null && tgtCol >= 0) dropTile(v);
                endDrag();
                if (!tap && v != null && v == selTile) post(this::markTilesForEdit);   // cornice al posto nuovo (o di prima)
                if (tap && onBar && v != null) {
                    String key = keys.get(v);
                    if (replaceable(key)) pickBarApp(key);
                } else if (tap && onGrid && v != null) {
                    select(v);                // 29/11: tocco su un riquadro = cornice e menu
                } else if (tap && v == null) {
                    select(null);             // tocco su uno spazio vuoto: niente scelto
                }
                return true;
            }
            case android.view.MotionEvent.ACTION_CANCEL:
                menuTouch = false;
                if (resizing) resizing = false;
                endDrag();
                post(this::markTilesForEdit);
                return true;
        }
        return true;
    }

    private void startDrag(android.view.MotionEvent e) {
        endDrag();
        LinearLayout bar = (LinearLayout) barView;
        View target = null;
        LinearLayout row = null;
        for (LinearLayout r : new LinearLayout[]{grid, bar}) {
            for (int i = 0; i < r.getChildCount(); i++) {
                View v = r.getChildAt(i);
                if (v.getVisibility() == VISIBLE && hit(v, e)) { target = v; row = r; }
            }
        }
        if (target == null) return;
        // la copia che segue il dito; il posto vero resta vuoto e si sposta fra gli altri
        target.setRotation(0);
        android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(Math.max(1, target.getWidth()), Math.max(1, target.getHeight()),
                android.graphics.Bitmap.Config.ARGB_8888);
        target.draw(new android.graphics.Canvas(bm));
        ghost = new ImageView(getContext());
        ghost.setImageBitmap(bm);
        int[] a = new int[2], me = new int[2];
        target.getLocationOnScreen(a);
        getLocationOnScreen(me);
        ViewGroup root = (ViewGroup) getRootView();
        int[] ro = new int[2];
        root.getLocationOnScreen(ro);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(target.getWidth(), target.getHeight());
        if (!(root instanceof FrameLayout)) { ghost = null; return; }
        root.addView(ghost, lp);
        ghostX0 = a[0] - ro[0];
        ghost.setX(ghostX0);
        ghostY0 = a[1] - ro[1];
        ghost.setY(ghostY0);
        ghost.setScaleX(1.06f);
        ghost.setScaleY(1.06f);
        ghost.setAlpha(0.92f);
        ghost.setElevation(dp(12));
        target.setAlpha(0f);
        if (row == grid) grid.invalidate();   // il suo posto si vede libero
        dragged = target;
        dragRow = row;
        downX = e.getRawX();
        downY = e.getRawY();
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
    }

    private void moveDrag(android.view.MotionEvent e) {
        if (ghost == null || dragged == null) return;
        if (dragRow == grid) { moveTile(e); return; }
        float dx = e.getRawX() - downX;
        ghost.setX(ghostX0 + dx);
        // si sposta in orizzontale; in verticale solo un accenno, partendo dal suo posto (1.0.1.131: prima ripartiva
        // dall'alto dello schermo e le icone della barra in basso «scappavano» su)
        ghost.setY(ghostY0 + (e.getRawY() - downY) * 0.15f);
        // centro della copia fra i centri degli altri: si cambia posto quando lo supera
        int[] gp = new int[2];
        ghost.getLocationOnScreen(gp);
        float cx = gp[0] + ghost.getWidth() / 2f;
        int from = dragRow.indexOfChild(dragged), to = from;
        for (int i = 0; i < dragRow.getChildCount(); i++) {
            View v = dragRow.getChildAt(i);
            if (v == dragged || v.getVisibility() != VISIBLE) continue;   // i riquadri nascosti non contano
            int[] p = new int[2];
            v.getLocationOnScreen(p);
            float c = p[0] + v.getWidth() / 2f;
            if (i < from && cx < c) { to = i; break; }
            if (i > from && cx > c) to = i;
        }
        if (to != from) {
            dragRow.removeView(dragged);
            dragRow.addView(dragged, to);
            if (dragRow == grid) fixTileMargins();
        }
    }

    /**
     * 29/11 (l'utente): il riquadro trascinato segue il dito e, alzato il dito, resta nella cella libera più vicina
     * (riquadro tratteggiato). Sopra un altro riquadro non c'è cella: torna al suo posto. Nessun altro si sposta.
     */
    private void moveTile(android.view.MotionEvent e) {
        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
        ghost.setX(ghostX0 + dx);
        ghost.setY(ghostY0 + dy);
        if (Math.abs(dx) < dp(14) && Math.abs(dy) < dp(14) && tgtCol < 0) return;   // ancora un tocco
        if (dragged == selTile) {            // la cornice e il menu tornano quando il riquadro è posato
            grid.setFrame(null, "");
            grid.setMenu(null, null);
        }
        int[] s = grid.spanOf(dragged);
        int col = Math.max(0, Math.min(HomeGrid.COLS - s[0], Math.round((dragged.getLeft() + dx) / grid.step())));
        boolean bottom = s[1] == HomeGrid.HALF && dragged.getTop() + dragged.getHeight() / 2f + dy > grid.getHeight() / 2f;
        if (col == tgtCol && bottom == tgtBottom) return;
        swapPlan = null;
        Object[] sw = grid.fits(dragged, col, bottom, s[0], s[1]) ? null : grid.swapPlan(dragged, col, bottom);
        if (sw != null) {                    // 14/12: sopra un altro riquadro i due si scambiano di posto
            swapPlan = sw;
            tgtCol = col;
            tgtBottom = bottom;
            android.graphics.Rect r = new android.graphics.Rect();
            grid.cellRect((Integer) sw[1], (Boolean) sw[2], s[0], s[1], r);
            grid.setTarget(r);
        } else if (grid.fits(dragged, col, bottom, s[0], s[1])) {
            tgtCol = col;
            tgtBottom = bottom;
            android.graphics.Rect r = new android.graphics.Rect();
            grid.cellRect(col, bottom, s[0], s[1], r);
            grid.setTarget(r);
        } else {
            tgtCol = -1;
            grid.setTarget(null);
        }
    }

    /** scambio in corso: {altro riquadro, colonna e metà di chi si trascina, colonna e metà dell'altro} o null */
    private Object[] swapPlan;

    private void dropTile(View v) {
        if (swapPlan != null) {
            View b = (View) swapPlan[0];
            grid.setPos(v, (Integer) swapPlan[1], (Boolean) swapPlan[2]);
            grid.setPos(b, (Integer) swapPlan[3], (Boolean) swapPlan[4]);
            savePositions();
            com.mg4.launcher.svc.Diag.put("home.riquadri", keys.get(v) + " scambiato con " + keys.get(b));
            swapPlan = null;
            return;
        }
        int[] p = grid.posOf(v);
        boolean same = p != null && p[0] == tgtCol && (p[1] == 1) == tgtBottom;
        grid.setPos(v, tgtCol, tgtBottom);
        savePositions();
        if (!same) com.mg4.launcher.svc.Diag.put("home.riquadri", keys.get(v) + " nella colonna " + (tgtCol + 1)
                + (grid.spanOf(v)[1] == HomeGrid.HALF ? (tgtBottom ? " sotto" : " sopra") : ""));
    }

    private void endDrag() {
        tgtCol = -1;
        swapPlan = null;
        if (grid != null) grid.setTarget(null);
        if (ghost != null && ghost.getParent() instanceof ViewGroup) ((ViewGroup) ghost.getParent()).removeView(ghost);
        ghost = null;
        if (dragged != null) dragged.setAlpha(1f);
        if (grid != null) grid.invalidate();
        dragged = null;
        dragRow = null;
    }

    // ---- pallino «aggiornamento disponibile» sull'icona dell'auto (20/11/2026, al posto del popup in alto)

    /** versione nuova trovata (null = nessuna): resta anche quando la barra si ricostruisce */
    private static String updateTag;
    private TextView updateBadge;

    /** versione più nuova pronta da installare (null per togliere il pallino) */
    public void setUpdateBadge(String tag) {
        updateTag = tag;
        applyUpdateBadge();
    }

    private void applyUpdateBadge() {
        if (carBtn == null) return;
        if (updateTag == null) {
            if (updateBadge != null) carBtn.removeView(updateBadge);
            updateBadge = null;
            carBtn.setContentDescription(tr("Veicolo · tieni premuto per le impostazioni del launcher", "Vehicle · hold for launcher settings"));
            return;
        }
        if (updateBadge == null) {
            TextView b = Ui.text(getContext(), "1", 15, WHITE, Ui.MEDIUM);
            b.setGravity(Gravity.CENTER);
            b.setIncludeFontPadding(false);
            android.graphics.drawable.GradientDrawable dot = Ui.round(0xFFFF3B30, dp(13));
            dot.setStroke(Math.max(1, dp(2)), 0xFF0B0F16);
            b.setBackground(dot);
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP | Gravity.END);
            bl.topMargin = dp(6);
            bl.rightMargin = dp(10);
            carBtn.addView(b, bl);
            updateBadge = b;
            b.setScaleX(0f);
            b.setScaleY(0f);
            b.animate().scaleX(1f).scaleY(1f).setDuration(260).start();
        }
        carBtn.setContentDescription(tr("Veicolo · aggiornamento " + updateTag + " pronto: tieni premuto per installarlo",
                "Vehicle · update " + updateTag + " ready: hold to install it"));
    }

    private FrameLayout barIcon(Context c, int res, String desc, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(press(0, 24));
        f.setClickable(true);
        f.setContentDescription(desc);
        f.setOnClickListener(l);
        int sz = res == R.drawable.ic_bar_home ? 70 : 62;
        f.addView(icon(res, WHITE, sz), new FrameLayout.LayoutParams(dp(sz), dp(sz), Gravity.CENTER));
        return f;
    }

    private FrameLayout heatButton(Context c, int res, boolean mirror, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(press(0, 20));
        f.setClickable(true);
        f.setOnClickListener(l);
        ImageView iv = icon(res, WHITE, 56);
        if (mirror) iv.setScaleX(-1f);
        f.addView(iv, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER_HORIZONTAL | Gravity.TOP) {{ topMargin = dp(8); }});
        LinearLayout dots = Ui.row(c);
        dots.setGravity(Gravity.CENTER);
        f.addView(dots, new FrameLayout.LayoutParams(-1, dp(6), Gravity.BOTTOM) {{ bottomMargin = dp(8); }});
        return f;
    }

    private void setHeat(FrameLayout b, LinearLayout dots, int level, int max) {
        if (level < 0) {
            b.setAlpha(0.35f);
            dots.removeAllViews();
            return;
        }
        b.setAlpha(1f);
        Same.tint((ImageView) b.getChildAt(0), level > 0 ? HEAT : WHITE);
        if (dots.getChildCount() != max) {
            dots.removeAllViews();
            for (int i = 0; i < max; i++) {
                View d = new View(getContext());
                dots.addView(d, Ui.margins(new LayoutParams(dp(17), dp(5)), i == 0 ? 0 : dp(4), 0, 0, 0));
            }
        }
        for (int i = 0; i < max; i++) {
            final int col = i < level ? HEAT : 0x59FFFFFF;
            Same.background(dots.getChildAt(i), col, () -> chipBg(col, dp(3)));
        }
    }

    // =========================================================================================
    // Schermate a tutto schermo (al posto delle schede, la barra resta)
    // =========================================================================================

    /** 1.0.1.125: apre una nostra schermata dalla pagina App o da un tasto della barra con un'app «Rivela». */
    /** 19/11: schermata aperta adesso (0 nessuna), per riaprirla dopo una ricostruzione della grafica */
    public int openScreenKind() {
        return screen != null ? screenKind : 0;
    }

    /** scheda della schermata aperta (solo Veicolo; -1 altrimenti) */
    public int openScreenTab() {
        return screen != null && screenKind == 5 && vehicleScreen != null ? vehicleScreen.tab() : -1;
    }

    /** riapre una schermata dopo la ricostruzione della grafica (stessa scheda per Veicolo) */
    public void reopenScreen(int kind, int tab) {
        if (screen != null || page != 0) return;
        toggleScreen(kind);
        if (kind == 5 && tab >= 0 && vehicleScreen != null) vehicleScreen.setTab(tab);
    }

    public void openScreen(String scr) {
        switch (scr) {
            case "veicolo": if (screenKind != 5) toggleScreen(5); break;
            case "energia": openEnergy(EnergyScreen.TAB_CHARGE); break;
            case "batteria": openEnergy(EnergyScreen.TAB_BATTERY); break;
            case "consumi": openEnergy(EnergyScreen.TAB_USAGE); break;
            case "telefono": if (screenKind != 4) toggleScreen(4); break;
            case "musica": if (screenKind != 1) toggleScreen(1); break;
            case "file": if (screenKind != 7) toggleScreen(7); break;
            default: break;
        }
    }

    /** 1.0.1.124: Energia su una scheda, da fuori del pacchetto ui (MainActivity). */
    public void openEnergyTab(int tab) {
        openEnergy(tab);
    }

    /** Energia (0 Ricarica, 1 Scarica V2L, 2 Consumi). */
    void openEnergy(int tab) {
        if (screenKind != 3) toggleScreen(3);
        if (energyScreen != null) energyScreen.setTab(tab);
    }

    /** Schermata radio/musica aperta sopra la home (per lo swipe dal bordo, gestito da MainActivity). */
    public boolean mediaOpen() {
        return screen != null && screenKind == 1;
    }

    /** Swipe dal bordo sinistro: chiude la schermata radio/musica e torna alla home. */
    public void closeMediaFromEdge() {
        if (mediaOpen()) closeScreen();
    }

    private void toggleScreen(int kind) {
        // 16/11: con la pagina App davanti la schermata si apriva dietro, nella home nascosta (Musica, Veicolo, Telefono
        // dalla barra «non si aprivano»): prima si torna alla home; se era già aperta resta aperta
        if (page != 0) {
            host.showHome();
            com.mg4.launcher.svc.Diag.put("home.barraDaApp", "schermata " + kind + " · torno alla home"
                    + (screen != null && screenKind == kind ? " (già aperta)" : ""));
            if (screen != null && screenKind == kind) return;
        }
        if (screen != null && screenKind == kind) { closeScreen(); return; }
        closeScreen();
        Context c = getContext();
        if (kind == 1) {
            mediaScreen = new MediaScreen2(c, t, this, media);
            screen = mediaScreen;
            if (lastM != null) mediaScreen.onMedia(lastM);
        } else if (kind == 3) {
            energyScreen = new EnergyScreen(c, t, prefs, host, vehicle);
            screen = energyScreen;
            if (lastV != null) energyScreen.onVehicle(lastV);
        } else if (kind == 5) {
            removeCallbacks(prepareVehicle);
            if (vehicleReady == null) {
                long t0 = android.os.SystemClock.uptimeMillis();
                vehicleReady = newVehicleScreen();
                com.mg4.launcher.svc.Diag.put("veicolo.apertura", "costruita al tocco in "
                        + (android.os.SystemClock.uptimeMillis() - t0) + " ms");
            } else com.mg4.launcher.svc.Diag.put("veicolo.apertura", "già pronta");
            vehicleScreen = vehicleReady;
            screen = vehicleScreen;
        } else if (kind == 4) {
            screen = new PhoneScreen(c, t);
        } else if (kind == 6) {
            screen = new ClockScreen(c, t, this::closeScreen);
        } else if (kind == 7) {
            fileScreen = new FileManagerView(c, t, media);
            screen = fileScreen;
        } else {
            // 1.0.1.147: «La tua MG4» con l'auto che si gira col dito e i dati dell'auto (MyCarScreen)
            // 19/12/2026 (l'utente): a schermo intero, senza riga di stato e barra, con lo sfondo studio di MyCarScreen;
            // titolo e dati restano dove erano (riquadro di prima: x 24, y 66), la X passa in basso a sinistra
            MyCarScreen f = new MyCarScreen(c, prefs);
            myCarScreen = f;
            // 20/12/2026 (l'utente): pressione lunga sull'auto = si chiude la scheda e si aprono Impostazioni › Auto
            f.setCarLongPress(() -> post(() -> {
                closeScreen();
                com.mg4.launcher.ui.SettingsView.openAt(com.mg4.launcher.ui.SettingsView.SEC_CAR);
                host.openSettings();
            }));
            if (lastV != null) f.onVehicle(lastV);
            TextView tt = Ui.text(c, tr("La tua MG4", "Your MG4"), 26, WHITE, MyCarScreen.semi(c));
            FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            tl.setMargins(dp(52), dp(88), 0, 0);
            f.addView(tt, tl);
            FrameLayout close = roundIcon(c, R.drawable.ic_close, v -> closeScreen());
            // 19/12: X più grande (84×84, y 604–688) e icona 40 px; entra dal lato con la colonna di sinistra
            close.getChildAt(0).setLayoutParams(new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
            FrameLayout.LayoutParams xl = new FrameLayout.LayoutParams(dp(84), dp(84), Gravity.BOTTOM | Gravity.START);
            xl.setMargins(dp(56), 0, 0, dp(32));
            f.addView(close, xl);
            f.addLeftEntry(tt);
            f.addLeftEntry(close);
            screen = f;
            setFullscreen(true);
        }
        screenKind = kind;
        content.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        grid.setVisibility(INVISIBLE);
        updatePaused();
        markBar();
    }

    /** 22/12/2026: file manager (schermata 7) */
    private FileManagerView fileScreen;

    private boolean fullscreen;
    /** margine in basso di prima dello schermo intero: 0 quando trattini e barra stanno sotto le pagine (takeFooter) */
    private int padBottom;

    /**
     * 19/12/2026 (l'utente): «La tua MG4» a schermo intero, come un'app a parte: via la riga di stato, i trattini di pagina e
     * la barra, niente margini; il riquadro dei contenuti riempie tutto lo schermo (1920 × 720). Si torna con la X, con il
     * tasto Home dell'auto (goHome) o aprendo un'altra schermata (closeScreen rimette tutto).
     */
    private void setFullscreen(boolean on) {
        if (on && !fullscreen) padBottom = getPaddingBottom();
        fullscreen = on;
        int vis = on ? GONE : VISIBLE;
        View st = getChildAt(0);                       // riga di stato
        if (st != null && st != content) st.setVisibility(vis);
        if (dots != null) dots.setVisibility(vis);
        if (barView != null) barView.setVisibility(vis);
        if (on) setPadding(0, 0, 0, 0); else setPadding(dp(24), dp(8), dp(24), padBottom);
        ViewGroup.LayoutParams lp = content.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) lp).topMargin = on ? 0 : dp(6);
            content.setLayoutParams(lp);
        }
        com.mg4.launcher.svc.Diag.put("auto.schermoIntero", on ? "aperta a schermo intero" : "chiusa, barra e riga di stato rimesse");
    }

    /** Chat D 21/11: apre la pagina Telefono (tasto cornetta del volante, vedi svc/PhoneKey); se è già aperta resta. */
    public void openPhone() {
        if (screen != null && screenKind == 4 && page == 0) return;
        toggleScreen(4);
    }

    /** Chat D 29/11: chiavetta USB con musica (svc/UsbWatch) → parte la chiavetta e si apre Musica sulla scheda USB. */
    public void openMediaUsb() {
        if (lastM == null || lastM.source != MediaClient.SRC_USB) media.selectSource(MediaClient.SRC_USB);
        if (screen != null && screenKind == 1 && page == 0) return;
        toggleScreen(1);
    }

    /** 1.0.1.124: tasto Home fisico (onNewIntent di MainActivity) = come il tasto Home della barra: chiude la schermata aperta. */
    public void goHome() {
        stopEdit();
        closeScreen();
    }

    void closeScreen() {
        if (screen == null) return;
        content.removeView(screen);
        screen = null;
        if (fullscreen) setFullscreen(false);
        mediaScreen = null;
        fileScreen = null;
        car3dBig = null;
        myCarScreen = null;
        if (energyScreen != null) energyScreen.setPaused(true);
        energyScreen = null;
        if (vehicleScreen != null) vehicleScreen.setPaused(true);
        vehicleScreen = null;
        screenKind = 0;
        grid.setVisibility(VISIBLE);
        updatePaused();
        markBar();
    }

    private void markBar() {
        boolean onHome = screenKind == 0 && page == 0;
        ImageView hi = (ImageView) homeBtn.getChildAt(0);
        if (onHome) { hi.clearColorFilter(); hi.setImageResource(R.drawable.ic_bar_home_on); }
        else { hi.setImageResource(R.drawable.ic_bar_home); hi.setColorFilter(WHITE); }
        musicBtn.setBackground(press(screenKind == 1 ? 0x47FFFFFF : 0, 24));
        if (carBtn != null) carBtn.setBackground(press(screenKind == 5 ? 0x47FFFFFF : 0, 24));
        // in chiamata il tasto telefono resta verde: da lì si torna alla chiamata (e al tasto rosso)
        boolean inCall = !com.mg4.launcher.svc.PhoneCalls.current().isEmpty();
        if (phoneBtn != null) phoneBtn.setBackground(press(inCall ? 0xA02FBF71 : screenKind == 4 ? 0x47FFFFFF : 0, 24));
    }

    private View phoneBtn;
    private int lastCallCount;
    /** Chat T 30/11/2026: schermata di prima della chiamata (0 home, 1 Musica, 3 Energia, 4 Telefono, 5 Veicolo…), -1 = nessuna da rimettere */
    private int callPrevKind = -1;
    /**
     * chiamata nuova (in uscita o in arrivo): si apre il Telefono con la scheda della chiamata.
     * Chat T 30/11/2026: se la pagina Telefono l'ha aperta la chiamata, a chiamata finita si torna alla schermata di
     * prima (home, Musica, Veicolo…). Se durante la chiamata si è passati ad altro, non si tocca niente.
     * Le app esterne (MG4Link, MG4Control…) non vengono toccate: il launcher dietro torna com'era. Log: telefono.ritorno.
     */
    private final com.mg4.launcher.svc.PhoneCalls.Listener callOpen = l -> {
        int n = l.size();
        if (n > lastCallCount && lastCallCount == 0) callPrevKind = screenKind == 4 ? -1 : screenKind;
        if (n > lastCallCount && screenKind != 4) toggleScreen(4);
        if (n == 0 && lastCallCount > 0) {
            if (callPrevKind >= 0 && screenKind == 4) {
                if (callPrevKind == 0) closeScreen();
                else toggleScreen(callPrevKind);
                com.mg4.launcher.svc.Diag.put("telefono.ritorno", "fine chiamata: rimessa la schermata " + callPrevKind);
            } else {
                com.mg4.launcher.svc.Diag.put("telefono.ritorno", "fine chiamata: lasciata la schermata " + screenKind);
            }
            callPrevKind = -1;
        }
        lastCallCount = n;
        markBar();
    };
    private boolean covered;
    private int page;

    private void updatePaused() {
        boolean hidden = covered || page != 0;
        if (car3d != null) car3d.setPaused(hidden || screen != null);
        if (energyScreen != null) energyScreen.setPaused(hidden);
        if (vehicleScreen != null) vehicleScreen.setPaused(hidden);
    }

    /** parti della home nascoste sotto le impostazioni (da rimettere visibili alla chiusura) */
    private final java.util.List<View> hiddenUnder = new java.util.ArrayList<>();

    /**
     * Impostazioni aperte sopra la home: l'auto 3D si ferma e, se si è sulla home, il contenuto (riquadri, trattini e
     * barra) si nasconde: resta solo la riga di stato e le impostazioni non devono ridisegnare il cielo sopra la home.
     * Restituisce true se la home ha nascosto il contenuto (allora il cielo sotto è già quello giusto).
     */
    public boolean setCovered(boolean c) {
        covered = c;
        updatePaused();
        for (View v : hiddenUnder) v.setVisibility(VISIBLE);
        hiddenUnder.clear();
        if (!c || page != 0) return false;
        View footer = dots != null && dots.getParent() instanceof View ? (View) dots.getParent() : null;
        for (View v : new View[]{content, footer}) {
            if (v != null && v.getVisibility() == VISIBLE) {
                v.setVisibility(INVISIBLE);
                hiddenUnder.add(v);
            }
        }
        return true;
    }

    /** Trattini di pagina: 0 home, 1 app. */
    public void setPage(int page) {
        this.page = page;
        updatePaused();
        if (homeBtn != null) markBar();
        for (int i = 0; i < dots.getChildCount(); i++) dots.getChildAt(i).setBackground(chipBg(i == page ? WHITE : 0x66FFFFFF, dp(3)));
    }

    /**
     * Toglie trattini e barra dalla home e li restituisce in un contenitore: MainActivity li mette sotto le pagine,
     * così restano fermi mentre si scorre tra home e app (come il launcher MG).
     */
    public View takeFooter() {
        removeView(dots);
        removeView(barView);
        setPadding(getPaddingLeft(), getPaddingTop(), getPaddingRight(), 0);
        // 1.0.1.129: in modalità «sposta» il piede passa i tocchi alla home, così anche i tasti della barra si trascinano
        LinearLayout f = new LinearLayout(getContext()) {
            @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
                return editMode || super.onInterceptTouchEvent(e);
            }

            @Override public boolean onTouchEvent(android.view.MotionEvent e) {
                if (!editMode) return super.onTouchEvent(e);
                int[] a = new int[2], b = new int[2];
                getLocationOnScreen(a);
                NewHomeView.this.getLocationOnScreen(b);
                android.view.MotionEvent m = android.view.MotionEvent.obtain(e);
                m.offsetLocation(a[0] - b[0], a[1] - b[1]);   // nelle coordinate della home
                boolean r = NewHomeView.this.onTouchEvent(m);
                m.recycle();
                return r;
            }
        };
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(24), 0, dp(24), dp(10));
        f.addView(dots, Ui.margins(new LayoutParams(-1, dp(5)), 0, dp(10), 0, 0));
        f.addView(barView, Ui.margins(new LayoutParams(-1, dp(90)), 0, dp(4), 0, 0));
        return f;
    }

    // =========================================================================================
    // HomeScreen
    // =========================================================================================

    /** riquadro dei kWh caricati: si vede solo con la spina di ricarica attaccata e un dato valido */
    private void showKwh(boolean plugged, boolean charging) {
        float added = com.mg4.launcher.svc.EnergyMonitor.addedKwh();
        boolean show = plugged && added >= 0.05f;
        kwhBox.setVisibility(show && !batHalf ? VISIBLE : GONE);
        if (!show) return;
        // 28/11: Batteria a mezza altezza: niente riquadro, i kWh caricati prendono il posto dei km
        if (batHalf) Same.text(kmTv, String.format(L.locale(), "+%.1f kWh", added));
        kwhTv.setText(String.format(L.locale(), "+%.1f", added));
        int style = charging ? 1 : 0;
        if (style == kwhStyle) return;
        kwhStyle = style;
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(16));
        g.setColor(charging ? 0x466EE1FF : 0x28FFFFFF);
        g.setStroke(Math.max(1, dp(1)), charging ? 0xA06EE1FF : 0x5AFFFFFF);
        kwhBox.setBackground(g);
        kwhIcon.setColorFilter(charging ? 0xFF6EE1FF : 0xDCFFFFFF);
    }

    @Override
    public void onVehicle(VehicleClient.State s) {
        if (s == null || !s.connected) {
            Same.text(statusTv, L.s(R.string.connecting_vehicle));
            return;
        }
        lastV = s;
        ClimaPanel.onVehicle(s);
        if (energyScreen != null) energyScreen.onVehicle(s);
        if (myCarScreen != null) myCarScreen.onVehicle(s);
        if (tyresTile != null) tyresTile.set(s.tireBar, s.tireTemp);
        noteAutoAir(s.autoAir);
        boolean mi = Units.miles(prefs, s.distUnit);
        boolean socOk = s.soc >= 0 && s.soc <= 100;
        Same.text(socTv, socOk ? (prefs.socDecimals() ? String.format(L.locale(), "%.1f", s.soc) : String.valueOf(Math.round(s.soc))) : "—");
        ring.set(socOk ? s.soc / 100f : -1, s.soc < 20 ? 0xFFFF8A65 : RING);
        ring.setPulse(VehicleClient.isCharging(s));   // pulsa solo in ricarica
        Same.text(kmTv, s.rangeKm > 0 && s.rangeKm < 2000 ? Units.range(s.rangeKm, mi) + (mi ? " mi" : " km") : "—");
        int plug = VehicleClient.plugMode(s);
        boolean charging = VehicleClient.isCharging(s);
        String st = "";
        if (charging) {
            // 29/11: due righe, «In carica» sopra e potenza · tempo sotto
            String kw = s.chargeKw > 0.1f ? String.format(L.locale(), "%.1f kW", s.chargeKw) : "";
            String left = s.predictMinutes > 0 ? (s.predictMinutes / 60) + "h " + (s.predictMinutes % 60) + "m" : "";
            String nums = kw + (!kw.isEmpty() && !left.isEmpty() ? " · " : "") + left;
            st = tr("In carica", "Charging") + (nums.isEmpty() ? "" : "\n" + nums);
        } else if (plug == 2) st = "V2L";
        Same.text(statusTv, st);
        // 07/12 (l'utente): kWh e km del viaggio (dall'unità accesa); spariscono con la spina o in ricarica
        boolean tripOn = !batHalf && plug == 0 && !charging;
        statusTv.setVisibility(batHalf || (st.isEmpty() && tripOn) ? GONE : VISIBLE);
        if (tripBox.getVisibility() != (tripOn ? VISIBLE : GONE)) tripBox.setVisibility(tripOn ? VISIBLE : GONE);
        LayoutParams kml = (LayoutParams) kmTv.getLayoutParams();
        int kmGap = tripOn ? dp(14) : 0;
        if (!batHalf && kml.topMargin != kmGap) { kml.topMargin = kmGap; kmTv.setLayoutParams(kml); }
        if (tripOn) {
            com.mg4.launcher.svc.EnergyMonitor.Totals tt = com.mg4.launcher.svc.EnergyMonitor.sessionTotals();
            Same.text(tripKwhTv, String.format(L.locale(), "%.1f", tt.net()));
            // 07/12 (l'utente): km con un decimale (virgola in italiano, punto in inglese); da 1000 in su senza decimale (larghezza colonna 93 px)
            double tripDist = mi ? tt.km * Units.KM_TO_MI : tt.km;
            Same.text(tripKmTv, tripDist >= 999.95 ? String.valueOf(Math.round(tripDist)) : String.format(L.locale(), "%.1f", tripDist));
            Same.text(tripUnitTv, mi ? "mi" : "km");
        }
        showKwh(plug == 1, charging);
        int lim = s.chargeLimit >= 40 && s.chargeLimit <= 100 ? s.chargeLimit : -1;
        ring.setLimit(lim);
        if (!ring.dragging) Same.text(limitTv, lim > 0 ? tr("Limite ", "Limit ") + lim + "%" : "");
        boolean v2l = plug == 2;
        boolean running = v2l ? s.dischargeControl == VehicleClient.CTRL_START || VehicleClient.isDischarging(s.chargingStatus)
                : s.chargeControl == VehicleClient.CTRL_START || charging;
        ImageView ci = (ImageView) chargeBtn.getChildAt(0);
        Same.image(ci, running ? R.drawable.ic_charge_stop : R.drawable.ic_charge_start);
        Same.tint(ci, WHITE);
        final int chargeCol = plug != 0 && running ? BLUE : CHIP;
        Same.background(chargeBtn, chargeCol, () -> press(chargeCol, 20));
        chargeBtn.setAlpha(plug == 0 ? 0.45f : 1f);
        ImageView li = (ImageView) lockBtn.getChildAt(0);
        Same.image(li, s.chargeLock == 1 ? R.drawable.ic_lock_closed : R.drawable.ic_lock_open);
        Same.tint(li, WHITE);
        lockBtn.setAlpha(s.chargeLock == 1 ? 1f : 0.6f);
        // clima (nella barra)
        boolean on = s.hvacPower == 1;
        int temp = SystemClock.uptimeMillis() < localTempUntil && localTemp > 0 ? localTemp : s.acTemp;
        Same.text(tempTv, temp >= 17 && temp <= 33 ? tempLabel(temp) : "—");
        // AUTO: dal tasto AUTO dell'auto (la ventola in automatico riporta comunque la sua velocità attuale)
        // 19/11/2026: «A» solo col clima acceso (spento dalla «A» mostra «OFF», anche se l'auto tiene AUTO in memoria)
        if (!on) offUntil = 0;
        boolean offing = SystemClock.uptimeMillis() < offUntil;
        boolean fanAuto = !offing && (on && (s.autoOn == 1 || s.fanLevel == 15) || SystemClock.uptimeMillis() < autoUntil);
        if (s.autoOn == 1) autoUntil = 0;
        // 24/11/2026 (richieste dell'utente): l'icona si riempie a torta in proporzione alla velocità; accanto il numero
        // del livello a mano (deve restare), «A» con le tre tacche del volume dell'aria, oppure «OFF»
        int fanMaxNow = Math.max(1, s.fanMax);
        boolean localNow = SystemClock.uptimeMillis() < localFanUntil && localFan > 0;
        int lvl = offing || !on ? 0 : localNow ? localFan : s.fanLevel >= 1 && s.fanLevel <= fanMaxNow ? s.fanLevel : 0;
        fanIv.setLevel(lvl, fanMaxNow);
        String fanText = offing ? "OFF" : localNow ? String.valueOf(localFan) : fanAuto ? "A"
                : on && s.fanLevel > 0 ? String.valueOf(s.fanLevel) : "OFF";   // 1.0.1.124: in maiuscolo
        Same.text(fanTv, fanText);
        Same.textSize(fanTv, fanTv.length() > 2 ? 26 : 44);
        int fanVis = fanText.isEmpty() ? GONE : VISIBLE;
        if (fanTv.getVisibility() != fanVis) fanTv.setVisibility(fanVis);
        boolean showNotches = "A".equals(fanText);
        if (showNotches) {
            int air = SystemClock.uptimeMillis() < localAutoAirUntil && localAutoAir >= 0 ? localAutoAir
                    : s.autoAir >= 0 ? s.autoAir : lastAutoAir;
            if (s.autoAir == localAutoAir) localAutoAirUntil = 0;   // l'auto ha confermato
            autoNotches.setLevel(notchCount(air));
        }
        int notchVis = showNotches ? VISIBLE : GONE;
        if (autoNotches.getVisibility() != notchVis) autoNotches.setVisibility(notchVis);
        // retronebbia in alto a sinistra della home (ambra quando è acceso)
        if (fogBtn != null) {
            boolean show = prefs.showRearFog() && s.rearFog >= 0;
            if (fogBtn.getVisibility() != (show ? VISIBLE : GONE)) {
                fogBtn.setVisibility(show ? VISIBLE : GONE);
                shiftNowPlaying(show);
            }
            boolean fon = s.rearFog == 1;
            Same.tint((ImageView) fogBtn.getChildAt(0), fon ? FOG_ON : WHITE);
            Same.background(fogBtn, fon, () -> fogBg(fon));
        }
        // barra
        setHeat(seatL, seatLDots, s.seatLeft, 3);
        setHeat(seatR, seatRDots, s.seatRight, 3);
        setHeat(wheelBtn, wheelDots, s.wheelHeat, 1);
        // temperatura esterna in alto
        Same.text(outTv, s.outsideTemp > -100 ? Math.round(s.outsideTemp) + "°" : "");
        // ricircolo: interno, aria esterna o automatico, con le stesse icone del pulsante; nascosto se l'auto non lo dice
        int loop = s.loopMode;
        if (loop >= 0 && loop <= 2) {
            Same.image(loopIv, loop == 0 ? R.drawable.ic_ricircolo_mg_interno_grassetto : loop == 1 ? R.drawable.ic_ricircolo_mg_esterno_grassetto
                    : R.drawable.ic_ricircolo_mg_auto_grassetto);
            loopIv.setVisibility(VISIBLE);
        } else loopIv.setVisibility(GONE);
        // flussi d'aria del clima (come le tessere del pannello clima): solo quelli attivi, clima acceso
        boolean[] fd = VehicleClient.directions(s.blowerMode);
        boolean fOn = s.hvacPower == 1;
        int fn = 0;
        boolean fAuto = fOn && s.autoOn == 1;   // clima in automatico: una sola icona «Auto» al posto delle tre direzioni
        int fCount = (fd[0] ? 1 : 0) + (fd[1] ? 1 : 0) + (fd[2] ? 1 : 0);
        boolean fAll = fOn && !fAuto && fCount >= 2;   // due o tre flussi insieme: una sola icona, una per ogni combinazione
        if (fAll) {
            int cr = fCount == 3 ? R.drawable.iso_tutti : !fd[0] ? R.drawable.iso_viso_piedi : !fd[1] ? R.drawable.iso_vetro_piedi : R.drawable.iso_vetro_viso;
            if (cr != flowComboRes) {
                flowComboRes = cr;
                ((ImageView) flowIv[4]).setImageResource(cr);
            }
        }
        for (int i = 0; i < 5; i++) {
            boolean a = i == 4 ? fAll : i == 3 ? fAuto : fOn && !fAuto && !fAll && fd[i];
            if (a) fn++;
            if (flowIv[i].getVisibility() != (a ? VISIBLE : GONE)) flowIv[i].setVisibility(a ? VISIBLE : GONE);
        }
        setFlowGap(fn);
        // chat B 27/11: chiave inglese del tagliando (lettura leggera, una volta al minuto)
        if (serviceIv != null && SystemClock.uptimeMillis() >= serviceCheckAt) {
            serviceCheckAt = SystemClock.uptimeMillis() + 60_000;
            if (serviceData == null) serviceData = new com.mg4.launcher.svc.Tagliando(getContext());
            int lv = serviceData.homeLevel();
            if (lv != com.mg4.launcher.svc.Tagliando.LEVEL_OK)
                Same.image(serviceIv, lv == com.mg4.launcher.svc.Tagliando.LEVEL_DUE ? R.drawable.ic_wrench_due : R.drawable.ic_wrench_near);
            int vis = lv == com.mg4.launcher.svc.Tagliando.LEVEL_OK ? GONE : VISIBLE;
            serviceLevel = lv;
            if (serviceIv.getVisibility() != vis) {
                serviceIv.setVisibility(vis);
                com.mg4.launcher.svc.Diag.put("tagliando.home", vis == VISIBLE ? (lv == com.mg4.launcher.svc.Tagliando.LEVEL_DUE ? "chiave rossa" : "chiave arancione") : "nascosta");
            }
        }
        if (serviceLevel == com.mg4.launcher.svc.Tagliando.LEVEL_DUE && !serviceBlinked && serviceBlink == null
                && winVis && serviceIv != null && serviceIv.getVisibility() == VISIBLE) startServiceBlink();
        // chat B 04/12: spia ( P ) con la marcia in P (1), se accesa in Impostazioni › Home
        showParkLamp(s.gear == 1);
        showHeatChip(com.mg4.launcher.svc.EnergyMonitor.batteryHeatingCached());
        showAssist(s);
    }

    @Override
    public void onConn(ConnClient.State s) {
        if (s == null) return;
        btIv.setVisibility(s.btOn ? VISIBLE : GONE);
        btIv.setAlpha(s.btConnected ? 1f : 0.45f);
        wifiIv.setVisibility(s.wifiConnected ? VISIBLE : GONE);
        Same.text(netTv, s.mobileType >= 2 ? s.mobileType + "G" : "");
    }

    @Override
    public void onMedia(MediaClient.State m) {
        if (m == null) return;
        lastM = m;
        Same.text(mSrcTv, sourceLabel(m.source));
        Same.image(mSrcIcon, sourceIcon(m.source));
        Same.tint(mSrcIcon, WHITE);
        Same.text(mTitle, m.title);
        String sub = m.subtitle;
        boolean band = m.source == MediaClient.SRC_RADIO && !m.radioFreq.isEmpty();
        if (band) {
            // chat D: «FM» / «DAB» nella pillola, nella riga sotto solo frequenza e descrizione
            boolean dab = m.radioBand == MediaClient.BAND_DAB;
            String fm = dab ? "" : (m.radioFreq + (m.radioUnit == null || m.radioUnit.isEmpty() ? "" : " " + m.radioUnit)).trim();
            sub = fm + (fm.isEmpty() || sub.isEmpty() ? "" : " · ") + sub;
            Same.text(mBand, dab ? "DAB" : "FM");
        }
        mBand.setVisibility(band ? VISIBLE : GONE);
        Same.text(mSub, sub);
        boolean prog = m.durationMs > 0 && m.positionMs >= 0;
        int hidden = band ? GONE : INVISIBLE;   // con la pillola lo spazio della barra serve alla pillola
        mProg.setVisibility(prog ? VISIBLE : hidden);
        mTimes.setVisibility(prog ? VISIBLE : hidden);
        updateMediaGap();
        if (prog) {
            mProg.setValue(m.positionMs / (float) m.durationMs);
            Same.text(mPos, time(m.positionMs));
            Same.text(mDur, time(m.durationMs));
        }
        Same.image(mPlay, m.playing ? R.drawable.ic_pause : R.drawable.ic_play);
        showNowPlaying(m, sub);
        projBtn.setAlpha(m.deviceType != 0 ? 1f : 0.4f);
        projBtn.setEnabled(m.deviceType != 0);
        showArt(m);
        if (mediaScreen != null) mediaScreen.onMedia(m);
    }

    /**
     * In alto a sinistra: titolo e artista del brano; senza brano la fonte attiva (nome e dettaglio, es. frequenza);
     * senza fonte niente.
     */
    private void showNowPlaying(MediaClient.State m, String radioSub) {
        boolean known = m.source == MediaClient.SRC_RADIO || m.source == MediaClient.SRC_USB || m.source == MediaClient.SRC_BT
                || m.source == MediaClient.SRC_ONLINE || m.source == MediaClient.SRC_CARPLAY || m.source == MediaClient.SRC_AAUTO
                || m.source == MediaClient.SRC_WEB;
        String title = m.title == null ? "" : m.title.trim();
        if (!known && title.isEmpty()) { npBox.setVisibility(GONE); return; }
        npBox.setVisibility(VISIBLE);
        if (m.source == MediaClient.SRC_WEB) {
            // radio online: nome della stazione e, sotto, il brano (o lo stato del collegamento)
            Same.image(npIcon, R.drawable.ic_src_web);
            Same.text(npTitle, title.isEmpty() ? sourceLabel(m.source) : title);
            String sub = m.subtitle == null ? "" : m.subtitle.trim();
            Same.text(npSub, sub.isEmpty() ? sourceLabel(m.source) : sub);
        } else if (m.source == MediaClient.SRC_RADIO) {
            Same.image(npIcon, R.drawable.ic_radio);
            Same.text(npTitle, title.isEmpty() ? sourceLabel(m.source) : title);
            String band = m.radioFreq == null || m.radioFreq.isEmpty() ? "" : m.radioBand == MediaClient.BAND_DAB ? "DAB"
                    : "FM · " + m.radioFreq + (m.radioUnit == null || m.radioUnit.isEmpty() ? "" : " " + m.radioUnit);
            Same.text(npSub, band.isEmpty() ? (title.isEmpty() ? "" : sourceLabel(m.source)) : band);
        } else if (!title.isEmpty()) {
            Same.image(npIcon, R.drawable.ic_bar_note);
            Same.text(npTitle, title);
            String sub = m.subtitle == null ? "" : m.subtitle.trim();
            Same.text(npSub, sub.isEmpty() ? sourceLabel(m.source) : sub);
        } else {
            Same.image(npIcon, sourceIcon(m.source));
            Same.text(npTitle, sourceLabel(m.source));
            Same.text(npSub, m.playing ? "" : tr("In pausa", "Paused"));
        }
        Same.tint(npIcon, WHITE);
        npSub.setVisibility(npSub.getText().length() > 0 ? VISIBLE : GONE);
    }

    /** Logo della stazione, copertina del brano USB o icona della sorgente. */
    private void showArt(MediaClient.State m) {
        if (m.source == MediaClient.SRC_RADIO) {
            coverKey = "";
            setArt(m.logo, R.drawable.ic_radio);
            return;
        }
        if (m.source == MediaClient.SRC_WEB) {
            coverKey = "";
            setArt(m.art != null ? m.art : m.logo, R.drawable.ic_src_web);   // copertina del brano, se no il logo
            return;
        }
        if (m.source != MediaClient.SRC_USB) {
            coverKey = "";
            setArt(m.art, sourceIcon(m.source));   // copertina dal telefono/app (Bluetooth, Online, CarPlay/AA) se c'e'
            return;
        }
        String key = m.usbPath + "|" + m.usbCover;
        if (key.equals(coverKey)) return;
        coverKey = key;
        setArt(null, R.drawable.ic_music);
        loadCover(m.usbPath, m.usbCover, dp(224), b -> { if (key.equals(coverKey) && b != null) setArt(b, R.drawable.ic_music); });
    }

    private Bitmap artShown;
    private int artFallback;

    private void setArt(Bitmap b, int fallback) {
        if (b == artShown && fallback == artFallback && mArt.getDrawable() != null == (b != null)) return;   // niente da cambiare
        artShown = b;
        artFallback = fallback;
        mArt.setImageBitmap(b);
        mArt.setVisibility(b != null ? VISIBLE : GONE);
        Same.image(mArtIcon, fallback);
        Same.tint(mArtIcon, 0xEEFFFFFF);
        mArtIcon.setVisibility(b != null ? GONE : VISIBLE);
    }

    interface BitmapCb {
        void got(Bitmap b);
    }

    /** Copertina USB (file del servizio, immagine nel brano, cover.jpg/folder.jpg) letta fuori dal thread principale. */
    void loadCover(String path, String cover, int want, BitmapCb cb) {
        new Thread(() -> {
            Bitmap bmp = null;
            try {
                if (cover != null && !cover.isEmpty() && new java.io.File(cover).canRead()) bmp = decode(cover, null, want);
                if (bmp == null && path != null && !path.isEmpty() && new java.io.File(path).canRead()) {
                    android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
                    try {
                        r.setDataSource(path);
                        byte[] pic = r.getEmbeddedPicture();
                        if (pic != null) bmp = decode(null, pic, want);
                    } finally {
                        r.release();
                    }
                }
                if (bmp == null && path != null && path.lastIndexOf('/') > 0) {
                    String dir = path.substring(0, path.lastIndexOf('/'));
                    for (String n : new String[]{"cover.jpg", "folder.jpg", "Cover.jpg", "Folder.jpg", "cover.png", "front.jpg"}) {
                        java.io.File f = new java.io.File(dir, n);
                        if (f.canRead()) { bmp = decode(f.getPath(), null, want); if (bmp != null) break; }
                    }
                }
            } catch (Throwable ignored) {
            }
            final Bitmap out = bmp;
            post(() -> cb.got(out));
        }, "mg4-cover-new").start();
    }

    private static Bitmap decode(String file, byte[] bytes, int want) {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        if (file != null) android.graphics.BitmapFactory.decodeFile(file, o);
        else android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        int side = Math.min(o.outWidth, o.outHeight), sample = 1;
        while (side / (sample * 2) >= want) sample *= 2;
        o = new android.graphics.BitmapFactory.Options();
        o.inSampleSize = sample;
        return file != null ? android.graphics.BitmapFactory.decodeFile(file, o) : android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
    }

    @Override
    public void onNav(NavClient.State n) {
        // la scheda navigazione non c'è: la freccia nella barra apre il navigatore
    }

    @Override
    public void applyCarLook() {
        Car3DView.setDriveOptions(prefs.car3dLights(), prefs.car3dFollow());
        int col = Prefs.CAR_COLOR_VALUES[prefs.carColorIndex()];
        showCar3d(prefs.car3dHome());
        if (car3d != null) car3d.setLook(col, prefs.blackRoof());
        if (car3dBig != null) car3dBig.setLook(col, prefs.blackRoof());
        if (myCarScreen != null) myCarScreen.applyCarLook();
        if (energyScreen != null) energyScreen.applyCarLook();
        if (vehicleReady != null) vehicleReady.applyCarLook();
    }

    /**
     * Spazio fra ricircolo e data con n icone dei flussi (32 px l'una, 8 px fra loro): 16 px per lato, ma mai meno dei
     * 97 px di prima (con 0 icone resta il vuoto di sempre, con 3 icone sono 144 px).
     */
    private void setFlowGap(int n) {
        if (flowBox == null) return;
        int key = n + (flowIv[3].getVisibility() == VISIBLE ? 10 : 0) + (flowIv[4].getVisibility() == VISIBLE ? 20 : 0);   // «Auto» e l'icona unica hanno altre larghezze
        if (key == flowShown) return;
        flowShown = key;
        // «Auto» è da sola: omino 32 + «A» circa 20 − 4 = 48 px (stima larga 52)
        int w = n == 0 ? 0 : flowIv[3].getVisibility() == VISIBLE ? 52 : flowIv[4].getVisibility() == VISIBLE ? 36 : n * 32 + (n - 1) * 8;
        flowBox.setVisibility(n == 0 ? GONE : VISIBLE);
        for (int i = 0, k = 0; i < 5; i++) {
            LayoutParams lp = (LayoutParams) flowIv[i].getLayoutParams();
            lp.leftMargin = flowIv[i].getVisibility() == VISIBLE && k++ > 0 ? dp(8) : 0;
        }
        LayoutParams lf = (LayoutParams) flowBox.getLayoutParams();
        lf.rightMargin = dp(Math.max(16, 97 - 16 - w));
        LayoutParams ll = (LayoutParams) loopIv.getLayoutParams();
        ll.rightMargin = dp(n == 0 ? 97 : 16);
        flowBox.requestLayout();
        loopIv.requestLayout();
    }

    @Override
    public void refreshNav() {
        altSync();   // 16/11: interruttore «Altitudine GPS» delle impostazioni

        // 16/11 (Chat N): Impostazioni › Home e barra › Barra in basso: la barra si aggiorna subito
        if (barView != null && barSig != null && !barSig.equals(barSignature())) rebuildBar();
    }

    // 16/11: altitudine GPS in alto. Il GPS si ascolta solo mentre la home è davanti (finestra visibile); il numero si
    // aggiorna ogni 10 s (richiesta dell'utente 17/11/2026 18:25, prima ogni 3 s).
    private final Runnable altTick = new Runnable() {
        @Override public void run() {
            if (!altOn) return;
            double m = com.mg4.launcher.svc.GpsInfo.altitudeMsl();
            // senza segnale GPS: solo il trattino (richiesta dell'utente 16/11)
            Same.text(altTv, Double.isNaN(m) ? "—" : Math.round(m) + " m");
            if (altBox.getVisibility() != VISIBLE) altBox.setVisibility(VISIBLE);
            postDelayed(this, 10_000);
        }
    };

    private boolean winVis;

    /** acceso solo se la home è attaccata e visibile e l'opzione (Impostazioni › Home e barra › Barra in alto) è accesa */
    private void altSync() {
        altitudeWatch(isAttachedToWindow() && winVis && prefs.showAltitude());
        wlcWatch(isAttachedToWindow() && winVis && prefs.showPhoneCharge());
    }

    // 07/12/2026 (Chat T): carica wireless del telefono. Proprietà auto 0x2140f445 (1 riposo, 2 in carica, 5 oggetto
    // estraneo, altro = niente). Letta ogni secondo (il banner deve coprire il Toast di serie, che dura ~3,5 s) su un thread a parte, solo con la home davanti; fermata con la vista.
    private static final int WLC_PROP = 557904965;
    private static int wlcLast = Integer.MIN_VALUE;   // ultimo valore letto, fra una visita e l'altra della home
    private boolean wlcOn;
    private java.util.concurrent.ExecutorService wlcExec;
    private final Runnable wlcTick = new Runnable() {
        @Override public void run() {
            if (!wlcOn || wlcExec == null) return;
            try {
                wlcExec.execute(() -> {
                    com.mg4.launcher.svc.CarProps cp = com.mg4.launcher.svc.VehicleClient.carProps();
                    final int v = cp == null ? Integer.MIN_VALUE : cp.getIntQuiet(WLC_PROP);
                    post(() -> wlcApply(v));
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                // il thread è già fermato insieme alla vista: niente da fare
            }
            postDelayed(this, 1_000);
        }
    };

    private void wlcWatch(boolean on) {
        if (on == wlcOn) return;
        wlcOn = on;
        removeCallbacks(wlcTick);
        if (on) {
            wlcExec = java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "mg4-wlc"));
            post(wlcTick);
        } else {
            if (wlcExec != null) wlcExec.shutdownNow();
            wlcExec = null;
            if (wlcIv != null) wlcIv.setVisibility(GONE);
            com.mg4.launcher.ui.PhoneChargeBanner.hide();
        }
    }

    /** MIN_VALUE = lettura non riuscita: lo stato mostrato non cambia */
    private void wlcApply(int v) {
        if (!wlcOn || wlcIv == null || v == Integer.MIN_VALUE) return;
        boolean changed = v != wlcLast;
        boolean first = wlcLast == Integer.MIN_VALUE;
        int before = wlcLast;
        wlcLast = v;
        if (v == 2 || v == 5) {
            wlcIv.setImageResource(v == 5 ? R.drawable.ic_phone_charge_warn : R.drawable.ic_phone_charge);
            wlcIv.setColorFilter(v == 5 ? 0xFFFFB020 : WHITE, android.graphics.PorterDuff.Mode.SRC_IN);
            wlcIv.setContentDescription(v == 5 ? tr("Oggetto sul caricatore del telefono", "Object on the phone charger")
                    : tr("Telefono in carica", "Phone charging"));
            wlcIv.setVisibility(VISIBLE);
        } else {
            wlcIv.setVisibility(GONE);
        }
        if (changed) {
            com.mg4.launcher.svc.Diag.put("wlc.stato", (first ? "" : before + " → ") + "valore " + v
                    + (v == 2 ? " · in carica" : v == 5 ? " · oggetto estraneo" : " · niente"));
            // il banner solo quando cambia davvero, non alla prima lettura (telefono già appoggiato prima dell'accensione)
            if (!first && (v == 2 || v == 5)) com.mg4.launcher.ui.PhoneChargeBanner.show(getContext(), v == 5);
        }
    }

    private void altitudeWatch(boolean on) {
        if (on == altOn) return;
        altOn = on;
        removeCallbacks(altTick);
        if (on) {
            com.mg4.launcher.svc.GpsInfo.start(getContext());
            post(altTick);
        } else {
            com.mg4.launcher.svc.GpsInfo.stop(getContext());
            if (altBox != null) altBox.setVisibility(INVISIBLE);
        }
    }

    /** lampeggio della chiave rossa: 20 mezzi lampeggi da 0,5 s = 10 s, poi resta accesa */
    private void startServiceBlink() {
        final ImageView iv = serviceIv;
        final android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(iv, View.ALPHA, 1f, 0.15f);
        a.setDuration(500);
        a.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        a.setRepeatCount(19);
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator x) { cancelled = true; }
            @Override public void onAnimationEnd(android.animation.Animator x) {
                iv.setAlpha(1f);
                if (serviceBlink == a) serviceBlink = null;
                if (!cancelled) {
                    serviceBlinked = true;   // fatto per questo avvio
                    com.mg4.launcher.svc.Diag.put("tagliando.lampeggio", "chiave rossa lampeggiata 10 s");
                }
            }
        });
        serviceBlink = a;
        a.start();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        winVis = getWindowVisibility() == VISIBLE;
        altSync();
        postDelayed(prepareVehicle, 4000);
        com.mg4.launcher.svc.MsgProbe.setListener(msgUpdate);
        updateMsgIcons();
    }

    @Override protected void onDetachedFromWindow() {
        if (parkLamp != null) parkLamp.animate().cancel();   // spia ( P ): niente animazione appesa (chat B)
        if (serviceBlink != null) {   // lampeggio della chiave del tagliando (chat B)
            serviceBlink.cancel();
            serviceBlink = null;
        }
        if (autoAirPop != null) {   // pop-up della «A»: via insieme al suo ritardo
            autoAirPop.animate().cancel();
            if (autoAirPop.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) autoAirPop.getParent()).removeView(autoAirPop);
            autoAirPop = null;
        }
        ClimaPanel.close();   // pannello rapido del clima: via con la vista
        MsgPanel.close(msgPanel);   // riquadro dei messaggi: via insieme al suo ritardo
        msgPanel = null;
        removeCallbacks(prepareVehicle);
        removeCallbacks(stateBannerHide);   // banner dei tasti scheda Auto: via con la vista
        if (stateBanner != null) stateBanner.animate().cancel();
        altitudeWatch(false);
        wlcWatch(false);   // lettore del caricatore wireless e banner: via con la vista
        com.mg4.launcher.svc.MsgProbe.setListener(null);
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        winVis = visibility == VISIBLE;
        altSync();
        if (!winVis && serviceBlink != null) serviceBlink.cancel();   // home dietro: il lampeggio riparte al ritorno
    }

    @Override
    public void updateClock() {
        if (clockTv == null) return;
        Date now = new Date();
        // 24 ore o 12 ore come nelle impostazioni dell'auto
        String pattern = android.text.format.DateFormat.is24HourFormat(getContext()) ? "HH:mm" : "h:mm";
        clockTv.setText(new SimpleDateFormat(pattern, L.locale()).format(now));
        dateTv.setText(shortDate(now));
        updateMsgIcons();   // ogni minuto: toglie le icone se il telefono non si fa sentire da 12 min
    }

    /** apre il riquadro dei messaggi sotto l'icona toccata; un secondo tocco sulla stessa lo chiude */
    private void openMsgPanel(View icon, int app, String name, int res, int color) {
        FrameLayout root = host.overlay();
        boolean same = msgPanel != null && msgPanel.getParent() != null && msgPanelApp == app;
        MsgPanel.close(msgPanel);
        msgPanel = null;
        if (root == null || same) return;
        msgPanel = MsgPanel.show(root, icon, app, name, res, color);
        msgPanelApp = app;
        com.mg4.launcher.svc.Diag.put("notifiche.riquadro", name + " · " + com.mg4.launcher.svc.MsgProbe.messages(app).length + " messaggi");
    }

    /** spazio fra altitudine e ricircolo (prima 26 + 160, con le icone dei messaggi in mezzo) */
    private static final int MSG_ALT_GAP = 50;
    /** la zona dello swipe per i messaggi va 20 px oltre le icone a sinistra e oltre l'altitudine a destra (mock-up) */
    private static final int MSG_SWIPE_PAD = 20;

    /**
     * 02/12/2026 (l'utente): vero se uno swipe dall'alto che parte da {@code x} (in px della finestra) deve aprire i
     * messaggi e non la tendina rapida: solo con almeno un'icona di messaggio in vista, e solo sopra icone, tasto foto e
     * altitudine (da 20 px prima delle icone a 20 px dopo l'altitudine). Senza messaggi la tendina resta su tutta la larghezza.
     */
    public boolean msgSwipeAt(float x) {
        if (msgBox == null || msgBox.getVisibility() != VISIBLE || !msgBox.isShown() || host.overlay() == null) return false;
        int[] a = new int[2], b = new int[2];
        msgBox.getLocationInWindow(a);
        altBox.getLocationInWindow(b);
        return x >= a[0] - dp(MSG_SWIPE_PAD) && x <= b[0] + altBox.getWidth() + dp(MSG_SWIPE_PAD);
    }

    /** swipe dall'alto sopra le icone: un riquadro con i messaggi di tutte le app, sotto le icone */
    public void openAllMessages() {
        FrameLayout root = host.overlay();
        MsgPanel.close(msgPanel);
        msgPanel = null;
        if (root == null || msgBox == null) return;
        msgPanel = MsgPanel.showAll(root, msgBox);
        msgPanelApp = -1;
        com.mg4.launcher.svc.Diag.put("notifiche.swipe", "tutti · " + MsgPanel.allCount() + " messaggi");
    }

    /** mostra un'icona per ogni app con almeno un messaggio (Chat T, 30/11/2026) */
    private void updateMsgIcons() {
        if (msgBox == null) return;
        int[] n = com.mg4.launcher.svc.MsgProbe.counts();
        boolean any = false;
        for (int i = 0; i < 3; i++) {
            boolean on = n[i] > 0;
            if ((msgIv[i].getVisibility() == VISIBLE) != on) msgIv[i].setVisibility(on ? VISIBLE : GONE);
            any |= on;
        }
        // il margine sinistro della prima icona visibile resta 0
        boolean first = true;
        for (ImageView iv : msgIv) {
            if (iv.getVisibility() != VISIBLE) continue;
            android.view.ViewGroup.MarginLayoutParams lp = (android.view.ViewGroup.MarginLayoutParams) iv.getLayoutParams();
            int want = first ? 0 : dp(10);
            if (lp.leftMargin != want) {
                lp.leftMargin = want;
                iv.setLayoutParams(lp);
            }
            first = false;
        }
        if ((msgBox.getVisibility() == VISIBLE) != any) msgBox.setVisibility(any ? VISIBLE : GONE);
    }

    /** «Gio 13 nov»: giorno della settimana con l'iniziale maiuscola, numero, mese corto (minuscolo in italiano, «Dec» in inglese) */
    private static String shortDate(java.util.Date d) {
        java.util.Locale l = com.mg4.launcher.L.locale();
        String wd = new java.text.SimpleDateFormat("EEE", l).format(d).replace(".", "");
        String mo = new java.text.SimpleDateFormat("LLL", l).format(d).replace(".", "");
        if (com.mg4.launcher.L.it()) mo = mo.toLowerCase(l);
        if (!wd.isEmpty()) wd = wd.substring(0, 1).toUpperCase(l) + wd.substring(1);
        return wd + " " + new java.text.SimpleDateFormat("d", l).format(d) + " " + mo;
    }

    @Override
    public boolean isRightHand() {
        return rhd;
    }

    @Override
    public boolean closePopup() {
        boolean any = false;
        if (srcPopup != null && srcPopup.isShowing()) { srcPopup.dismiss(); any = true; }
        if (mediaScreen != null) mediaScreen.closePopup();
        if (screen != null) { closeScreen(); any = true; }
        return any;
    }

    /** Tasto indietro: un passo alla volta (elenco A–Z o cartelle della Musica, poi la schermata intera). */
    public boolean back() {
        if (srcPopup != null && srcPopup.isShowing()) { srcPopup.dismiss(); return true; }
        if (mediaScreen != null && mediaScreen.back()) return true;
        if (fileScreen != null && fileScreen.back()) return true;
        if (fileScreen != null) { closeScreen(); return true; }
        return closePopup();
    }

    /**
     * Icona della ventola di sempre (quattro pale) che si riempie in proporzione alla velocità (24/11/2026, richieste
     * dell'utente): sotto, la sagoma piena con il foro del mozzo ({@code clima_ventola_sagoma}) in bianco, tagliata «a
     * torta»: uno spicchio attorno al mozzo che parte da ore 12 e gira in senso orario per livello/max del giro (a 1
     * poco, al massimo tutto); il mozzo resta vuoto. Sopra, l'icona bianca. Disegni senza callback: cambiare colore
     * non ridisegna in loop.
     */
    private final class FanIcon extends View {
        /** misure del disegno (riquadro 48): centro del mozzo; raggio che copre tutte le pale */
        private static final float CX = 23.76f, CY = 24.64f, R_ALL = 30f;
        private final RectF oval = new RectF();
        private final android.graphics.drawable.Drawable glyph, body;
        private final android.graphics.Path clip = new android.graphics.Path();
        private int level, max = 1;

        FanIcon(Context c, int res) {
            super(c);
            glyph = c.getResources().getDrawable(res, null).mutate();
            glyph.setTint(WHITE);
            body = c.getResources().getDrawable(R.drawable.clima_ventola_sagoma, null).mutate();
            body.setTint(WHITE);   // 24/11/2026 (utente): le pale si riempiono di bianco
        }

        void setLevel(int l, int m) {
            l = Math.max(0, l);
            m = Math.max(1, m);
            if (l == level && m == max) return;
            level = l;
            max = m;
            setContentDescription(level > 0 ? tr("Ventola ", "Fan ") + level + "/" + max : tr("Ventola spenta", "Fan off"));
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            glyph.setBounds(0, 0, w, h);
            body.setBounds(0, 0, w, h);
            if (level > 0) {
                float k = w / 48f, f = Math.min(1f, level / (float) max);
                cv.save();
                if (f < 1f) {   // spicchio da ore 12 in senso orario
                    float cx = CX * k, cy = CY * k, r = R_ALL * k;
                    oval.set(cx - r, cy - r, cx + r, cy + r);
                    clip.reset();
                    clip.moveTo(cx, cy);
                    clip.arcTo(oval, -90f, 360f * f, false);
                    clip.close();
                    cv.clipPath(clip);
                }
                body.draw(cv);
                cv.restore();
            }
            glyph.draw(cv);
        }
    }

    /** tre tacche orizzontali; {@code level} accese (0..3) */
    private static final class Notches extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private int level, on = 0xFFFFFFFF, off = 0x47FFFFFF;

        Notches(Context c) { super(c); }

        void setColors(int onColor, int offColor) { on = onColor; off = offColor; invalidate(); }

        void setLevel(int l) {
            if (l == level) return;
            level = l;
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            float h = getHeight(), gap = h * 1.1f, w = (getWidth() - 2 * gap) / 3f;
            for (int i = 0; i < 3; i++) {
                float x = i * (w + gap);
                r.set(x, 0, x + w, h);
                p.setColor(i < level ? on : off);
                cv.drawRoundRect(r, h / 2f, h / 2f, p);
            }
        }
    }
}
