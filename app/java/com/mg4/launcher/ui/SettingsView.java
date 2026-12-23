package com.mg4.launcher.ui;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.CarFeatures;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.LogUploader;
import com.mg4.launcher.svc.Updater;

/**
 * Impostazioni in stile vetro (mockup imp_*.png, giorno e notte): sotto la riga di stato della home, sullo stesso
 * cielo della home (tramonto di giorno, notte di notte), pannello di vetro del menu delle sezioni a sinistra (a destra
 * con la guida a destra) e pannello di vetro della sezione dall'altra parte. Righe di vetro con titolo e spiegazione,
 * interruttori e scelte blu, pulsanti a pillola. I vetri seguono la miscela giorno/notte del passaggio graduale
 * (vedi nightMixChanged). Versione e aggiornamenti stanno solo dentro "Sistema".
 */
public final class SettingsView extends FrameLayout {

    /** Chi ospita le impostazioni (MainActivity). */
    public interface Host {
        /** servizi usati dalle pagine Sistema (aggiornamenti) e Diagnostica e log */
        Updater updater();
        LogUploader logs();

        /** 1.0.0 (punto 8): elenco delle app installate, per scegliere cosa apre il tasto 360. */
        java.util.List<com.mg4.launcher.apps.AppCatalog.App> allLaunchableApps();

        /** Un'impostazione è cambiata (rebuild: va ricostruita la home). */
        void settingsChanged(boolean rebuild);

        /** La lingua è cambiata: ricostruire tutta l'interfaccia. */
        void languageChanged();

        void openOriginalHome();

        void closeSettings();

        /** 1.0.1.124: apre Energia su una scheda (da Sistema › Dongle OBD › «Apri»). */
        void openEnergyTab(int tab);
    }

    // Sezioni: Auto, Schermo, Home e barra, Radio e media, ABRP, Sistema. "Avvio e home", "Modalità officina" e
    // "Diagnostica e log" sono sotto-pagine di Sistema. 1.0.1.112: + "ABRP" (dati in diretta ad A Better Route Planner).
    // 20/11/2026: tolta "CarPlay e Android Auto" (conteneva solo il riavvio del dongle, tolto su richiesta dell'utente);
    // al suo posto "Bluetooth", che apre la schermata Bluetooth del launcher (BtDevicesView) invece di una pagina.
    // 22/11/2026: + Wi-Fi; 24/11 chat D: + Audio. 24/11/2026 (utente): Bluetooth e Rete in una sezione sola (SEC_NET,
    // con due schede) e ABRP spostato in Sistema (sotto-pagina SUB_ABRP).
    public static final int SEC_CAR = 0, SEC_LOOK = 1, SEC_HOME = 2, SEC_LOGOS = 3, SEC_AUDIO = 4, SEC_NET = 5, SEC_SYSTEM = 6;
    /** Valori solo per openAt: Bluetooth e Rete aprono la sezione SEC_NET sulla loro scheda, ABRP la sotto-pagina di Sistema. */
    public static final int SEC_BT = 10, SEC_WIFI = 11, SEC_ABRP = 12;
    /** Vecchia sezione "Barra e pulsanti": ora fa parte di "Home e barra". */
    public static final int SEC_BAR = SEC_HOME;
    /** Vecchia sezione "Avvio e app": ora è la sotto-pagina "Avvio e home" di Sistema (vale solo per openAt). */
    public static final int SEC_LAUNCH = 9;
    private static final int SEC_COUNT = 7;
    /** scheda aperta in «Bluetooth e rete»: 0 Bluetooth, 1 Wi-Fi e rete, 2 Dati usati (resta tra le aperture) */
    private static int netTab = 1;
    /** 26/11/2026 (utente): ordine sullo schermo Wi-Fi e rete, Bluetooth, Dati usati (posizione ↔ netTab, vale nei due sensi) */
    private static final int[] NET_TAB_ORDER = {1, 0, 2};
    /** «Dove compare il popup»: posizione del tasto ↔ valore salvato (Navigazione 0, Media 2, Ogni scheda 1); è uguale nei due versi */
    private static final int[] WHERE_ORDER = {0, 2, 1};

    /** Sotto-pagine di Sistema. */
    private static final int SUB_NONE = 0, SUB_LAUNCH = 1, SUB_OFFICINA = 2, SUB_DIAG = 3, SUB_OBD = 4, SUB_GPS = 5, SUB_BAR = 6, SUB_VOCE = 7, SUB_ABRP = 8, SUB_CREDITS = 9, SUB_LAYOUTS = 10;   // SUB_BAR: «Barra in basso» dentro «Home e barra» (16/11)

    /** Sezione da mostrare alla prossima apertura (es. Sistema dal popup degli aggiornamenti). */
    public static void openAt(int s) {
        if (s == SEC_LAUNCH || s == SEC_ABRP) {
            section = SEC_SYSTEM;
            pendingSub = s == SEC_ABRP ? SUB_ABRP : SUB_LAUNCH;
            return;
        }
        if (s == SEC_BT || s == SEC_WIFI) {
            section = SEC_NET;
            netTab = s == SEC_WIFI ? 1 : 0;
            pendingSub = SUB_NONE;
            return;
        }
        section = Math.max(0, Math.min(SEC_COUNT - 1, s));
        pendingSub = SUB_NONE;
    }

    /** Chat C 23/11: Sistema › Comandi vocali (dal comando a voce «aiuto», {@code VoceGuida}). */
    public static void openVoiceGuide() {
        section = SEC_SYSTEM;
        pendingSub = SUB_VOCE;
    }

    /** 1.0.1.124: Sistema › Avanzate › Dongle OBD (dalla scheda Energia › Batteria). */
    public static void openObd() {
        section = SEC_SYSTEM;
        pendingSub = SUB_OBD;
    }

    /** Icone del menu (disegni del mockup: tratto bianco 1,7, estremi arrotondati). */
    private static final int[] SEC_ICON = {R.drawable.ic_set_auto, R.drawable.ic_set_schermo, R.drawable.ic_set_home,
            R.drawable.ic_set_radio, R.drawable.ic_set_audio, R.drawable.ic_bluetooth, R.drawable.ic_set_sis};

    /** Nome della sezione (testi della copia privata: italiano o inglese). */
    private static String secName(int s) {
        boolean it = L.it();
        switch (s) {
            case SEC_CAR: return it ? "Auto" : "Car";
            case SEC_LOOK: return it ? "Schermo" : "Display";
            case SEC_HOME: return it ? "Home e barra" : "Home and bar";
            case SEC_LOGOS: return it ? "Radio e media" : "Radio and media";
            case SEC_AUDIO: return "Audio";
            case SEC_NET: return it ? "Bluetooth e rete" : "Bluetooth and network";   // 24/11/2026: telefoni, Wi-Fi e SIM
            default: return it ? "Sistema" : "System";
        }
    }

    private static String secSub(int s) {
        boolean it = L.it();
        switch (s) {
            case SEC_CAR: return it ? "Colore, tetto, auto 3D" : "Colour, roof, 3D car";
            case SEC_LOOK: return it ? "Tema, notte, lingua" : "Theme, night, language";
            case SEC_HOME: return it ? "Unità, layout, tasti della barra" : "Units, layouts, bar buttons";
            case SEC_LOGOS: return it ? "DAB, preferiti, loghi" : "DAB, favourites, logos";
            case SEC_AUDIO: return it ? "Equalizzatore, toni, suono 3D" : "Equalizer, tones, 3D sound";
            case SEC_NET: return it ? "Telefoni, Wi-Fi, SIM e dati usati" : "Phones, Wi-Fi, SIM, data usage";
            default: return it ? "Aggiornamenti, clima, video, voce, ABRP" : "Updates, climate, video, voice, ABRP";
        }
    }

    private static String subName(int sub) {
        boolean it = L.it();
        switch (sub) {
            case SUB_LAUNCH: return it ? "Avvio e home" : "Startup and home";
            case SUB_OFFICINA: return L.s(R.string.officina_title);
            case SUB_OBD: return it ? "Dongle OBD" : "OBD dongle";
            case SUB_GPS: return "GPS";
            case SUB_ABRP: return "ABRP";   // 24/11/2026: prima sezione a sé
            case SUB_VOCE: return it ? "Comandi vocali" : "Voice commands";   // chat C 23/11
            case SUB_BAR: return it ? "Barra in basso" : "Bottom bar";
            case SUB_LAYOUTS: return it ? "Layout della home" : "Home layouts";   // 23/12/2026 (Chat N)
            case SUB_CREDITS: return it ? "Crediti" : "Credits";   // chat B 11/12: i diritti del modello 3D non stanno più sulla scheda Auto
            default: return it ? "Diagnostica e log" : "Diagnostics and logs";
        }
    }

    private static final long QUIET_CHECK_MS = 30 * 60_000L;

    // ---- misure del mockup (schermo 1920×720, px del mockup = dp) ----
    /** La riga di stato della home (alta 8 + 52) resta visibile sopra le impostazioni. */
    private static final int STATUS_DP = 60;
    private static final int TOP_DP = 68, SIDE_DP = 24, BOTTOM_DP = 10, GAP_DP = 14, MENU_W_DP = 470;

    // ---- colori del mockup: giorno (genSet.py css) e notte (ncss), miscelati come i vetri della home ----
    private static final int WHITE = 0xFFFFFFFF, BLUE = 0xFF1F6BFF, RIPPLE = 0x33FFFFFF, TG_OFF = 0x47FFFFFF;
    private static final int TXT_D = 0xFFFFFFFF, TXT_N = 0xFFE8EEFF, SUB_D = 0xD9FFFFFF, SUB_N = 0xD9E8EEFF;
    /** .rw riga, .cs scelta, .bt pulsante e .x chiudi, .bx riquadro icona del menu */
    private static final int ROW_D = 0x1FFFFFFF, ROW_N = 0x14FFFFFF, CS_D = 0x29FFFFFF, CS_N = 0x14FFFFFF;
    private static final int BT_D = 0x33FFFFFF, BT_N = 0x14FFFFFF, BX_D = 0x29FFFFFF, BX_N = 0x14FFFFFF;
    /** .mi.on voce del menu selezionata: vetro più chiaro con bordo */
    private static final int MI_D = 0x4DFFFFFF, MI_N = 0x2E78A0FF, MI_LINE_D = 0xBFFFFFFF, MI_LINE_N = 0x80A0BEFF;
    private static final int RED_D = 0xBFE63C3C, RED_N = 0xB3C8323C;
    private static final int BT_GLASS = 0, BT_BLUE = 1, BT_RED = 2;

    /** Sezione aperta: resta la stessa quando la schermata si ricostruisce (tema, lingua, dimensione…). */
    private static int section = SEC_CAR;
    /** Giorni della modalità officina proposti (1, 3 o 7): resta l'ultima scelta tra le aperture. */
    private static int officinaDays = 3;
    /** Sotto-pagina chiesta con openAt (consumata dal costruttore). */
    private static int pendingSub = SUB_NONE;
    /** Stato degli aggiornamenti, condiviso tra le aperture: ultima versione trovata, ultima frase, ultimo controllo. */
    private static String lastStatus;
    private static Updater.Release lastRelease;
    private static long lastQuietCheck;

    private final Host host;
    private final Prefs prefs;
    private final Theme t;
    /** Tema "vetro" per i popup (Confirm in stile vetro) e l'anteprima dell'auto. */
    private final Theme gt;
    /** guida a destra: menu a destra e contenuto a sinistra */
    private final boolean rhd;
    private final Handler main = new Handler(Looper.getMainLooper());

    // 1.0.1: le voci del menu stanno in un ScrollView; l'altezza di ogni voce si adatta allo spazio (tra MIN e MAX).
    // Con 6 sezioni (alte 94 come il mockup) ci stanno tutte senza scorrere.
    private static final int ITEM_MAX_DP = 94, ITEM_MIN_DP = 60, ITEM_GAP_DP = 8, ITEM_SUB_MIN_DP = 68;
    /** menu + contenuto: si nascondono mentre è aperta la schermata Bluetooth */
    private final LinearLayout panels;
    private final ScrollView menuScroll;
    private final LinearLayout menuItems;
    private final LinearLayout content;
    private int itemDp = ITEM_MAX_DP;
    private boolean revealPending = true;
    /** Sotto-pagina di Sistema aperta (SUB_NONE = la sezione stessa). */
    private int sub;

    // viste aggiornate di continuo
    private TextView updSub, logUploadSub, logSaveSub, diagText, abrpSub, sendSub;
    /** 03/12/2026 (l'utente): log della diagnostica a tutto schermo, aperto toccando il riquadro (null = chiuso) */
    private View diagFull;
    private TextView diagFullText;
    /** quante tinte giorno/notte c'erano prima di aprirlo: alla chiusura si tolgono quelle del pannello */
    private int diagFullTints;
    private View updCheckBtn, logSaveBtn;
    private TextView updInstallBtn;
    /** barra dello scaricamento sotto la frase degli aggiornamenti (29/11/2026) */
    private View updBar, updBarFill;

    public SettingsView(Context c, Theme t, Prefs prefs, Host host) {
        super(c);
        this.host = host;
        this.prefs = prefs;
        this.t = t;
        gt = Theme.glass(t);
        rhd = rightHandDrive(c, prefs);

        // nessuno sfondo pieno: onDraw ridisegna il cielo della home sotto la riga di stato;
        // cliccabile perché i tocchi non passino alla home sotto (riga di stato compresa)
        setClickable(true);
        setWillNotDraw(false);

        panels = Ui.row(c);
        panels.setGravity(Gravity.NO_GRAVITY);
        LayoutParams area = new LayoutParams(-1, -1);
        area.setMargins(dp(SIDE_DP), dp(TOP_DP), dp(SIDE_DP), dp(BOTTOM_DP));
        addView(panels, area);

        // menu delle sezioni a sinistra (a destra con la guida a destra), pannello di vetro che scorre
        menuItems = Ui.column(c);
        menuScroll = new ScrollView(c);
        menuScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        menuScroll.setVerticalScrollBarEnabled(false);
        menuScroll.addView(menuItems, new FrameLayout.LayoutParams(-1, -2));
        // misurato il pannello: altezza delle voci adattata e, la prima volta, sezione scelta portata in vista
        menuScroll.addOnLayoutChangeListener((v, l, top, r, bottom, ol, ot, or, ob) -> onMenuLaid(bottom - top));
        LinearLayout menu = glassColumn(c, 16, 18);
        menu.addView(menuScroll, Ui.lpWeight(-1, 0, 1));

        // pannello della sezione aperta dall'altra parte
        content = glassColumn(c, 30, 22);

        LinearLayout.LayoutParams menuLp = new LinearLayout.LayoutParams(dp(MENU_W_DP), -1);
        LinearLayout.LayoutParams contentLp = Ui.lpWeight(0, -1, 1);
        if (rhd) {
            menuLp.leftMargin = dp(GAP_DP);
            panels.addView(content, contentLp);
            panels.addView(menu, menuLp);
        } else {
            contentLp.leftMargin = dp(GAP_DP);
            panels.addView(menu, menuLp);
            panels.addView(content, contentLp);
        }

        watchUpdates(host.updater());

        sub = section == SEC_SYSTEM || (section == SEC_HOME && pendingSub == SUB_LAYOUTS) ? pendingSub : SUB_NONE;
        pendingSub = SUB_NONE;
        buildMenu();
        showSection(section);
    }

    /** Guida a destra: scelta dell'utente, o in automatico quello che dice l'auto. */
    private static boolean rightHandDrive(Context c, Prefs prefs) {
        boolean carSays = CarFeatures.isRightHandDrive(c);   // letto sempre: finisce anche nel log
        switch (prefs.driveSide()) {
            case Prefs.DRIVE_RIGHT: return true;
            case Prefs.DRIVE_AUTO: return carSays;
            default: return false;
        }
    }

    /** Colonna con il vetro della home e il bordo interno (dp orizzontale, dp verticale). */
    private LinearLayout glassColumn(Context c, int padH, int padV) {
        LinearLayout col = Ui.column(c);
        col.setPadding(dp(padH), dp(padV), dp(padH), dp(padV));
        col.setBackground(NewHomeView.glass(c, 30));
        return col;
    }

    /** Il menu ha preso la sua misura (h in px). */
    private void onMenuLaid(int h) {
        if (h <= 0) return;
        fitMenu();
        if (!revealPending) return;
        revealPending = false;
        menuScroll.post(this::revealSelected);
    }

    /**
     * Ascolta il controllo aggiornamenti per la pagina Sistema; se l'ultimo controllo silenzioso è vecchio di oltre
     * QUIET_CHECK_MS (o non c'è mai stato) ne parte uno.
     */
    private void watchUpdates(Updater up) {
        up.setListener((text, release, busy) -> {
            lastStatus = text;
            if (release != null) lastRelease = release;
            refreshUpdateViews(busy);
        });
        long now = SystemClock.elapsedRealtime();
        boolean due = lastQuietCheck == 0 || now - lastQuietCheck > QUIET_CHECK_MS;
        if (!due) return;
        lastQuietCheck = now;
        up.checkSilent(prefs.updateRepo(), prefs.githubToken(), release -> {
            if (release != null) lastRelease = release;
            refreshUpdateViews(up.isBusy());
        });
    }

    // =========================================================================================
    // Cielo e miscela giorno/notte
    // =========================================================================================

    /** Lo stesso cielo della home (lo sfondo del contenitore), solo sotto la riga di stato che resta visibile. */
    private boolean drawSky = true;

    /** false quando sotto c'è già la home con il solo cielo (contenuto nascosto): niente secondo cielo disegnato */
    public void setDrawSky(boolean on) {
        if (drawSky == on) return;
        drawSky = on;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas cv) {
        if (!drawSky) return;
        View p = (View) getParent();
        Drawable sky = p == null ? null : p.getBackground();
        if (sky == null) return;
        cv.save();
        cv.clipRect(0, dp(STATUS_DP), getWidth(), getHeight());
        cv.translate(-getLeft(), -getTop());
        sky.draw(cv);
        cv.restore();
    }

    /**
     * La miscela giorno/notte è cambiata (passaggio graduale al tramonto, chiamato da MainActivity.applySky dopo
     * NewHomeView.setNightMix): i due pannelli si ricolorano da soli (NewHomeView.glass), qui righe, scelte,
     * pulsanti e testi; poi si ridisegna il cielo.
     */
    public void nightMixChanged() {
        float m = NewHomeView.nightMix();
        for (Tint x : tints) x.apply(m);
        invalidate();
    }

    private static final int K_FILL = 0, K_STROKE = 1, K_TEXT = 2, K_ICON = 3;

    /** Elemento colorato secondo la miscela: colore di giorno e di notte. */
    private static final class Tint {
        final Object o;
        final int kind, day, night, w;
        final boolean menu;

        Tint(Object o, int kind, int day, int night, int w, boolean menu) {
            this.o = o;
            this.kind = kind;
            this.day = day;
            this.night = night;
            this.w = w;
            this.menu = menu;
        }

        void apply(float m) {
            int col = NewHomeView.mixArgb(day, night, m);
            switch (kind) {
                case K_FILL: ((GradientDrawable) o).setColor(col); break;
                case K_STROKE: ((GradientDrawable) o).setStroke(w, col); break;
                case K_TEXT: ((TextView) o).setTextColor(col); break;
                default: ((ImageView) o).setColorFilter(col, PorterDuff.Mode.SRC_IN); break;
            }
        }
    }

    /** Elementi colorati vivi: quelli del menu e quelli della pagina si buttano quando si ricostruiscono. */
    private final java.util.ArrayList<Tint> tints = new java.util.ArrayList<>();
    private boolean buildingMenu;

    private void tint(Object o, int kind, int day, int night, int w) {
        Tint x = new Tint(o, kind, day, night, w, buildingMenu);
        x.apply(NewHomeView.nightMix());
        tints.add(x);
    }

    private void dropTints(boolean menu) {
        for (int i = tints.size() - 1; i >= 0; i--) if (tints.get(i).menu == menu) tints.remove(i);
    }

    // =========================================================================================
    // Menu
    // =========================================================================================

    private void buildMenu() {
        Context c = getContext();
        buildingMenu = true;
        dropTints(true);
        menuItems.removeAllViews();
        for (int i = 0; i < SEC_COUNT; i++) {
            final int idx = i;
            boolean on = i == section;
            FrameLayout item = new FrameLayout(c);
            if (on) {
                // .mi.on: vetro più chiaro con bordo
                GradientDrawable g = fill(MI_D, MI_N, 24);
                tint(g, K_STROKE, MI_LINE_D, MI_LINE_N, dp(2));
                item.setBackground(press(g, 24));
            } else item.setBackground(press(null, 24));
            item.setClickable(true);
            item.setOnClickListener(v -> {
                if (section == idx && sub == SUB_NONE) return;
                section = idx;
                sub = SUB_NONE;
                buildMenu();
                showSection(idx);
            });
            LinearLayout r = Ui.row(c);
            r.setPadding(dp(18), 0, dp(18), 0);
            // .bx: riquadro dell'icona (blu sulla voce selezionata)
            int boxDp = itemDp >= ITEM_SUB_MIN_DP ? 56 : 46;
            FrameLayout box = new FrameLayout(c);
            box.setBackground(on ? Ui.round(BLUE, dp(18)) : fill(BX_D, BX_N, 18));
            box.addView(icon(SEC_ICON[i], 30, false), new LayoutParams(dp(30), dp(30), Gravity.CENTER));
            r.addView(box, Ui.lp(dp(boxDp), dp(boxDp)));
            LinearLayout tx = Ui.column(c);
            tx.addView(Ui.oneLine(text(secName(i), 25, false, Ui.MEDIUM)));
            // il sottotitolo si nasconde quando lo spazio non basta
            if (itemDp >= ITEM_SUB_MIN_DP) {
                TextView st = Ui.oneLine(text(secSub(i), 16, true, Ui.REGULAR));
                tx.addView(st, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(4), 0, 0));
            }
            r.addView(tx, Ui.margins(Ui.lpWeight(0, -2, 1), dp(18), 0, 0, 0));
            item.addView(r, new LayoutParams(-1, -1));
            item.setContentDescription(secName(i));
            menuItems.addView(item, Ui.margins(new LinearLayout.LayoutParams(-1, dp(itemDp)), 0, 0, 0, i == SEC_COUNT - 1 ? 0 : dp(ITEM_GAP_DP)));
        }
        buildingMenu = false;
    }

    /**
     * Adatta l'altezza delle voci allo spazio del menu: se le 6 sezioni ci stanno
     * tutte si vedono senza scorrere; altrimenti restano ad altezza minima e il menu scorre.
     */
    private void fitMenu() {
        // spazio per voce, in dp, tolti gli spazi fra le voci
        float spaceDp = menuScroll.getHeight() / (float) dp(1) - ITEM_GAP_DP * (SEC_COUNT - 1);
        int fitted = (int) (spaceDp / SEC_COUNT);
        if (fitted > ITEM_MAX_DP) fitted = ITEM_MAX_DP;
        if (fitted < ITEM_MIN_DP) fitted = ITEM_MIN_DP;
        if (fitted == itemDp) return;
        itemDp = fitted;
        menuScroll.post(this::rebuildMenu);   // fuori dal passaggio di layout in corso
    }

    private void rebuildMenu() {
        buildMenu();
        menuScroll.post(this::revealSelected);
    }

    /** Fa scorrere il menu quanto basta perché la sezione selezionata sia tutta visibile. */
    private void revealSelected() {
        View item = menuItems.getChildAt(section);
        if (item == null) return;
        int margin = dp(8);
        int viewTop = menuScroll.getScrollY();
        int viewBottom = viewTop + menuScroll.getHeight();
        int y = -1;
        if (item.getTop() < viewTop) y = Math.max(0, item.getTop() - margin);              // sta sopra: scende
        else if (item.getBottom() > viewBottom) y = item.getBottom() - menuScroll.getHeight() + margin;   // sta sotto
        if (y >= 0) menuScroll.scrollTo(0, y);
    }

    /** Frase sullo stato degli aggiornamenti in Sistema; fuori dai lavori in corso con l'ora dell'ultimo controllo. */
    private static String updateLine(boolean busy) {
        String line;
        if (lastStatus != null) line = lastStatus;
        else if (lastRelease == null) line = L.s(R.string.upd_unknown);
        else line = lastRelease.newer ? L.f(R.string.upd_new, lastRelease.tag) : L.s(R.string.upd_current);
        long at = Updater.checkedAt();
        if (busy || at == 0) return line;
        java.util.Date when = new java.util.Date(at);
        String hhmm = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(when);
        boolean today = android.text.format.DateUtils.isToday(at);
        return line + " · " + (today ? L.f(R.string.upd_checked_today, hhmm)
                : L.f(R.string.upd_checked_day, new java.text.SimpleDateFormat("dd/MM", java.util.Locale.ROOT).format(when), hhmm));
    }

    private void refreshUpdateViews(boolean busy) {
        if (updSub == null) return;   // pagina Sistema non aperta
        updSub.setText(updateLine(busy));
        updSub.setVisibility(VISIBLE);
        // un tasto solo: «Installa <versione>» se c'è una versione nuova con l'APK, altrimenti «Cerca ora»
        boolean installable = lastRelease != null && lastRelease.newer && lastRelease.apkUrl != null;
        if (installable) updInstallBtn.setText(L.f(R.string.btn_install, lastRelease.tag));
        View shown = installable ? updInstallBtn : updCheckBtn;
        updInstallBtn.setVisibility(installable ? VISIBLE : GONE);
        updCheckBtn.setVisibility(installable ? GONE : VISIBLE);
        shown.setAlpha(busy ? 0.45f : 1f);
        shown.setEnabled(!busy);
        int pct = host.updater().percent();
        updBar.setVisibility(pct >= 0 ? VISIBLE : GONE);
        updBarFill.setScaleX(Math.max(0, Math.min(100, pct)) / 100f);
    }

    /** Le viste aggiornate di continuo appartengono alla pagina che si sta chiudendo. */
    private void forgetLiveViews() {
        updSub = null;
        updBar = null;
        updBarFill = null;
        logUploadSub = null;
        sendSub = null;
        logSaveSub = null;
        diagText = null;
        abrpSub = null;
        diagFullText = null;
    }

    // =========================================================================================
    // Contenuto delle sezioni
    // =========================================================================================

    private void showSection(int s) {
        Context c = getContext();
        closeDiagFull();
        dropTints(false);
        content.removeAllViews();
        forgetLiveViews();
        stopGps();
        // chat D 24/11: il servizio audio resta solo dentro la pagina Audio
        boolean stillAudio = s == SEC_AUDIO && sub == SUB_NONE;
        if (!stillAudio) {
            com.mg4.launcher.svc.CarSound.stop();
            audioAsked = false;
        }

        // .ph: titolo + chiudi tondo (nelle sotto-pagine di Sistema anche "indietro")
        LinearLayout head = Ui.row(c);
        if (sub != SUB_NONE) {
            head.addView(roundButton(R.drawable.ic_chev_left, L.s(R.string.btn_back), v -> {
                sub = SUB_NONE;
                showSection(section);
            }), Ui.margins(Ui.lp(dp(72), dp(72)), 0, 0, dp(18), 0));
        }
        head.addView(Ui.oneLine(text(sub != SUB_NONE ? subName(sub) : secName(s), 34, false, Ui.MEDIUM)), Ui.lpWeight(0, -2, 1));
        head.addView(roundButton(R.drawable.ic_close, L.s(R.string.close), v -> host.closeSettings()), Ui.lp(dp(72), dp(72)));
        content.addView(head, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, 0, 0, dp(8)));

        if (sub == SUB_DIAG) {
            buildDiag(c);
            refreshTick.run();
            return;
        }

        // chat D 24/11/2026: Audio in tre schede, senza scorrimento
        if (sub == SUB_NONE && s == SEC_AUDIO) {
            buildAudio(c, head);
            refreshTick.run();
            return;
        }

        // 24/11/2026 (utente): Bluetooth e Rete in una sezione, due schede nella riga del titolo (come Audio)
        if (sub == SUB_NONE && s == SEC_NET) {
            head.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
            // 26/11/2026 (utente): terza scheda «Dati usati» (DataUsagePage)
            head.addView(seg(new String[]{L.it() ? "Wi-Fi e rete" : "Wi-Fi and network", "Bluetooth", L.s(R.string.data_tab)}, NET_TAB_ORDER[netTab], -1, i -> {
                if (NET_TAB_ORDER[i] == netTab) return;
                netTab = NET_TAB_ORDER[i];
                showSection(SEC_NET);
            }), head.getChildCount() - 1, Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(28), 0, 0, 0));
            head.addView(new View(c), head.getChildCount() - 1, Ui.lpWeight(0, 1, 1));
            // 22/11/2026: Bluetooth dentro il pannello di destra, come il Wi-Fi (prima a schermo intero)
            if (netTab == 0) {
                content.addView(btSection(c), Ui.lpWeight(-1, 0, 1));
                refreshTick.run();
                return;
            }
            if (netTab == 2) {
                DataUsagePage.Kit kit = new DataUsagePage.Kit() {
                    @Override public Drawable card() { return fill(ROW_D, ROW_N, 24); }
                    @Override public TextView text(String s, float size, boolean sub, Typeface tf) { return SettingsView.this.text(s, size, sub, tf); }
                    @Override public View seg(String[] names, int sel, java.util.function.IntConsumer l) { return SettingsView.this.seg(names, sel, -1, l::accept); }
                    @Override public TextView button(String s, View.OnClickListener l) { return SettingsView.this.button(s, BT_GLASS, l); }
                };
                content.addView(new DataUsagePage(c, kit, prefs, () -> {
                    if (section == SEC_NET && netTab == 2 && sub == SUB_NONE && isAttachedToWindow()) showSection(SEC_NET);
                }), Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(8), 0, 0));
                refreshTick.run();
                return;
            }
        }

        LinearLayout col = Ui.column(c);
        content.addView(scrollingPage(c, col), Ui.lpWeight(-1, 0, 1));

        if (sub == SUB_LAUNCH) buildLaunch(c, col);
        else if (sub == SUB_OFFICINA) buildOfficina(c, col);
        else if (sub == SUB_OBD) buildObd(c, col);
        else if (sub == SUB_GPS) buildGps(c, col);
        else if (sub == SUB_ABRP) buildAbrp(c, col);
        else if (sub == SUB_CREDITS) buildCredits(c, col);
        else if (sub == SUB_BAR) buildBarPage(c, col);
        else if (sub == SUB_LAYOUTS) buildLayouts(c, head, col);
        else if (sub == SUB_VOCE) com.mg4.launcher.svc.VoceGuida.build(L.it(), new com.mg4.launcher.svc.VoceGuida.Pagina() {   // chat C 23/11
            @Override public void titolo(String t) { addLabel(col, t, true); }
            @Override public void riga(String t, String s) { addRow(col, row(t, s, spacer0(c))); }
        });
        else switch (s) {
            case SEC_CAR: buildCar(c, col); break;
            case SEC_LOOK: buildLook(c, col); break;
            case SEC_HOME: buildHome(c, col); break;
            case SEC_LOGOS: buildLogos(c, col); break;
            case SEC_NET: buildWifi(c, col); break;   // scheda «Wi-Fi e rete» (Bluetooth sopra)
            default: buildSystem(c, col); break;
        }
        refreshTick.run();
    }

    /** "Auto": colore, tetto, auto in home e targa a sinistra; cerchi e anteprima dell'auto a destra.
     *  26/11/2026 (l'utente): tutta la pagina sta nello schermo senza scorrere (area utile 518 px sotto il titolo). */
    private void buildCar(Context c, LinearLayout col) {
        boolean it = L.it();
        LinearLayout two = Ui.row(c);
        two.setGravity(Gravity.TOP);
        LinearLayout left = Ui.column(c), right = Ui.column(c);
        right.setPadding(0, dp(14), 0, 0);
        two.addView(left, new LinearLayout.LayoutParams(dp(640), -2));
        two.addView(right, Ui.margins(Ui.lpWeight(0, -2, 1), dp(40), 0, 0, 0));
        col.addView(two, new LinearLayout.LayoutParams(-1, -2));

        // il colore vale per l'auto della home, della 360 e della schermata Energia
        addLabel(left, it ? "COLORE CARROZZERIA · Home, 360 ed Energia" : "BODY COLOUR · Home, 360 and Energy", false);
        LinearLayout sw = Ui.row(c);
        int sel = prefs.carColorIndex();
        for (int i = 0; i < Prefs.CAR_COLORS.length; i++) {
            if (Prefs.CAR_COLORS[i].equals("Piccadilly Blue")) continue;   // il blu non si sceglie più (l'indice resta)
            final int idx = i;
            // riquadro 78 = cerchio 64 + anello del selezionato (3 + 4 di distacco): tra i cerchi restano 16.
            // 26/11/2026: la riga è alta 78 (prima 64 con margini -7): la colonna di sinistra tagliava l'anello sopra e sotto
            sw.addView(swatch(Prefs.CAR_COLOR_VALUES[i], i == sel, Prefs.CAR_COLORS[i], v -> {
                prefs.setCarColorIndex(idx);
                host.settingsChanged(false);
                showSection(section);
            }), Ui.margins(Ui.lp(dp(78), dp(78)), i == 0 ? 0 : dp(2), 0, 0, 0));
        }
        left.addView(sw, new LinearLayout.LayoutParams(-2, -2));
        // 07/12/2026 (l'utente): nome del colore scelto sotto i cerchi (nomi in Prefs.CAR_COLORS)
        left.addView(text(Prefs.CAR_COLORS[sel], 22, false, Ui.MEDIUM), Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(7), dp(2), 0, dp(4)));

        // 26/11/2026: tetto nero sotto i colori (prima a destra, sotto «Carrozzeria»), per stare senza scorrere
        // 16/11: col nero (Black Pearl, indice 1) il tetto è già in tinta: interruttore grigio, spento e non toccabile.
        // Il valore salvato (prefs.blackRoof) non si cambia: tornando a un altro colore resta com'era.
        boolean blackBody = sel == 1;
        // 29/11/2026 (l'utente): l'X-Power (cerchi X-Power o Hunter Green) ha sempre il tetto nero: interruttore acceso e
        // non toccabile (svc/CarRims.roofFor); anche qui il valore salvato non si cambia
        boolean xpBody = !blackBody && com.mg4.launcher.svc.CarRims.styleFor(c, sel) == com.mg4.launcher.svc.CarRims.XPOWER;
        Toggle roofTg = toggle(blackBody ? false : xpBody || prefs.blackRoof(), on -> {
            prefs.setBlackRoof(on);
            host.settingsChanged(false);
            showSection(section);
        });
        if (blackBody || xpBody) roofTg.setEnabled(false);
        LinearLayout roofRow = row(L.s(R.string.set_black_roof),
                blackBody ? (it ? "Col nero il tetto è in tinta" : "With black paint the roof matches the body")
                        : xpBody ? (it ? "Sull'X-Power il tetto è sempre nero" : "The X-Power always has a black roof") : "",
                roofTg);
        // 7 invece di 14: i 7 sotto il cerchio (spazio dell'anello) sono già nella riga dei colori
        left.addView(roofRow, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(7), 0, dp(8)));

        // 1.0.1.109: auto in 2D (immagine dal modello 3D); targa scritta sull'auto
        // 20/12/2026 (l'utente): scelta tra le auto rifatte con Blender (72 viste) e le classiche (8 viste), sulla stessa riga
        // del titolo (la colonna sinistra ha 28 px liberi: 14 + 44 + 8 = 66 al posto dei 44 del solo titolo)
        LinearLayout styleHead = Ui.row(c);
        styleHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView styleTitle = text((it ? "Auto in home" : "Car on home").toUpperCase(L.locale()), 15, true, Ui.MEDIUM);
        styleTitle.setLetterSpacing(1.4f / 15f);
        styleHead.addView(styleTitle, Ui.lpWeight(0, -2, 1));
        styleHead.addView(carStyleChoice(c));
        left.addView(styleHead, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(14), 0, dp(8)));
        addRow(left, row(it ? "Mostra l'auto" : "Show the car",
                it ? "Spenta: icona semplice" : "Off: simple icon",
                toggle(prefs.car3dHome(), on -> {
                    prefs.setCar3dHome(on);
                    host.settingsChanged(false);
                })));
        // 26/11/2026: tolto l'interruttore «Luci e frecce» (l'utente): luci e frecce sull'auto sempre attive
        // 22/12/2026 (l'utente): targhe dei paesi UE (PlateArt): a sinistra il paese, a destra il numero. Sottotitolo corto
        // perché con due pulsanti resti su una riga (la colonna non ha posto per una riga più alta)
        final String plateNow = prefs.plate();
        final int plateCountry = PlateArt.index(prefs.plateCountry());
        LinearLayout plateCtl = Ui.row(c);
        plateCtl.setGravity(Gravity.CENTER_VERTICAL);
        plateCtl.addView(button(PlateArt.code(plateCountry) + "  ›", BT_GLASS, v ->
                Confirm.pick(this, gt, it ? "Paese della targa" : "Number plate country", null, PlateArt.names(it), plateCountry,
                        L.s(R.string.btn_cancel), i -> {
                            prefs.setPlateCountry(PlateArt.code(i));
                            host.settingsChanged(false);
                            showSection(section);
                        })));
        plateCtl.addView(button((plateNow.isEmpty() ? (it ? "nessuna" : "none") : plateNow) + "  ›", BT_GLASS, v ->
                        Confirm.input(this, gt, it ? "Targa" : "Number plate",
                                (it ? "Per esempio " : "For example ") + PlateArt.sample(plateCountry)
                                        + (it ? ". Vuoto: targa senza numero." : ". Empty: plate without number."),
                                plateNow, PlateArt.sample(plateCountry), L.s(R.string.btn_cancel), L.s(R.string.btn_ok), txt -> {
                                    prefs.setPlate(PlateArt.clean(txt));
                                    host.settingsChanged(false);
                                    showSection(section);
                                })), Ui.margins(Ui.lp(-2, dp(62)), dp(10), 0, 0, 0));
        addRow(left, row(it ? "Targa" : "Number plate", it ? "Sull'auto in tutto il launcher" : "On the car everywhere", plateCtl));
        // 26/11/2026: tolta la sezione Energia › «Batteria nell'auto» (l'utente: non piace; la vista la toglie la chat E)

        // 1.0.1.124: il dongle OBD è passato in Sistema › Avanzate › Dongle OBD

        // 22/11/2026 (chat B, utente): cerchi dell'auto disegnata, Luxury/Trophy 18″ di serie, X-Power o Luxury MY22 17″ (svc/CarRims)
        // L'XPOWER Hunter Green c'è solo sull'X-Power: con quel colore i cerchi sono sempre X-Power e la scelta non si
        // mostra; il valore salvato non cambia (utente 22/11/2026)
        if (sel == com.mg4.launcher.svc.CarRims.XPOWER_ONLY_COLOR) addRow(right, row(L.s(R.string.set_trim_title),
                it ? "L'Hunter Green è solo dell'X-Power" : "Hunter Green comes only on the X-Power",
                Ui.text(c, "X-Power", 22, 0xD9FFFFFF, Ui.MEDIUM)));
        else {
            // tre scelte: non stanno accanto al titolo nella colonna destra (~650 px), vanno sotto.
            // 07/12/2026 (l'utente): «Allestimento» al posto di «Ruote»; la misura dei cerchi è in grigio accanto al titolo
            LinearLayout rims = Ui.column(c);
            rims.setPadding(dp(22), dp(13), dp(22), dp(16));
            rims.setBackground(fill(ROW_D, ROW_N, 22));
            int trim = com.mg4.launcher.svc.CarRims.style(c);
            LinearLayout trimHead = Ui.row(c);
            trimHead.setGravity(Gravity.BOTTOM);
            trimHead.addView(text(L.s(R.string.set_trim_title), 23, false, Ui.MEDIUM));
            trimHead.addView(text(L.s(trim == com.mg4.launcher.svc.CarRims.XPOWER ? R.string.set_trim_18xp
                    : trim == com.mg4.launcher.svc.CarRims.LUX17 ? R.string.set_trim_17 : R.string.set_trim_18), 16, true, Ui.REGULAR),
                    Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(14), 0, 0, dp(2)));
            rims.addView(trimHead, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, 0, 0, dp(12)));
            rims.addView(seg(com.mg4.launcher.svc.CarRims.NAMES, com.mg4.launcher.svc.CarRims.style(c), -1, i -> {
                com.mg4.launcher.svc.CarRims.setStyle(c, i);
                host.settingsChanged(false);
                showSection(section);
            }), new LinearLayout.LayoutParams(-2, -2));
            addRow(right, rims);
        }
        // anteprima: la stessa auto della home con colore, tetto e targa scelti
        Car3DView car = new Car3DView(c, 1);
        car.setLook(Prefs.CAR_COLOR_VALUES[sel], prefs.blackRoof());
        // 26/11/2026: 300 invece di 380, così la colonna (14 + cerchi 152 + 16 + 300 = 482) sta nei 518 px senza scorrere
        // 11/12/2026 (l'utente): badge «MG4» (immagine con sfondo trasparente) in basso a destra, sotto l'auto: l'anteprima passa
        // da 300 a 284 e il badge (31) sta sotto, così la colonna è 14 + 152 + 16 + 284 + 2 + 31 = 499 px su 518 (19 liberi)
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(284));
        lp.topMargin = dp(16);
        right.addView(car, lp);
        android.widget.ImageView badge = new android.widget.ImageView(c);
        badge.setImageResource(R.drawable.mg4_badge);
        badge.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(140), dp(31));
        bl.gravity = Gravity.END;   // 11/12/2026: il 3° argomento del costruttore è il peso, non la gravità: il logo finiva a sinistra
        // 11/12/2026 (l'utente, «all'angolo dx»): a filo del bordo destro della colonna (come la scheda Allestimento), senza il
        // rientro di 12, e 10 più in basso: finisce a 14 + 152 + 16 + 284 + 12 + 31 = 509 su 518 (9 liberi, più i 22 del pannello)
        bl.topMargin = dp(12);
        bl.rightMargin = 0;
        right.addView(badge, bl);
    }

    // =========================================================================================
    // Sistema › Avanzate › Dongle OBD e GPS (1.0.1.124)
    // =========================================================================================

    /** Crediti (chat B 11/12, l'utente): il credito del modello 3D tolto dalla scheda Auto della home. */
    private void buildCredits(Context c, LinearLayout col) {
        boolean it = L.it();
        addRow(col, row(it ? "Modello 3D dell'auto" : "Car 3D model",
                "3D © MattDoesBlender · CC BY-NC-SA 4.0 · «2025 MG MG4 glb mgmotorcommx» (Sketchfab)", spacer0(c)));
    }

    /** Dongle OBD: scelta e prova, ultima lettura della batteria, quando si legge. */
    private void buildObd(Context c, LinearLayout col) {
        boolean it = L.it();
        addRow(col, obdRow(c, it));
        Context app = c.getApplicationContext();
        // 11/12/2026 (l'utente, Chat E): ponte OBD, il dongle lo tiene il telefono e il telefono resta collegato all'auto
        addRow(col, row(it ? "Dongle tramite il telefono" : "Dongle through the phone",
                it ? "Il telefono tiene il dongle e resta collegato all'auto. Serve Rivela Notifiche con «Ponte OBD» acceso"
                        : "The phone holds the dongle and stays connected to the car. Needs Rivela Notifiche with «OBD bridge» on",
                toggle(com.mg4.launcher.svc.Obd.viaPhone(app), on -> {
                    com.mg4.launcher.svc.Obd.setViaPhone(app, on);
                    showSection(section);   // ridisegna «Quando legge», che cambia col ponte
                })));
        boolean bridge = com.mg4.launcher.svc.Obd.viaPhone(app);
        com.mg4.launcher.svc.Obd.Battery b = com.mg4.launcher.svc.Obd.lastBattery(app);
        String last;
        if (b == null) last = it ? "Nessuna lettura ancora" : "No reading yet";
        else {
            StringBuilder sb = new StringBuilder(BatteriaView.subtitle(app).replaceFirst("^[^·]*· ", ""));
            if (!Double.isNaN(b.soh)) sb.append(" · SoH ").append(String.format(L.locale(), "%.1f %%", b.soh));
            if (b.hasCells()) sb.append(it ? " · celle " : " · cells ").append(String.format(L.locale(), "%.3f–%.3f V", b.cellMin, b.cellMax));
            if (!Double.isNaN(b.temp)) sb.append(" · ").append(String.format(L.locale(), "%.1f °C", b.temp));
            last = sb.toString();
        }
        addRow(col, row(it ? "Ultima lettura della batteria" : "Last battery reading", last,
                button(it ? "Apri" : "Open", BT_GLASS, v -> {
                    host.closeSettings();
                    host.openEnergyTab(EnergyScreen.TAB_BATTERY);
                })));
        addRow(col, row(it ? "Quando legge" : "When it reads",
                it ? (bridge ? "Solo a mano, con «Leggi ora» in Energia › Batteria: il telefono apre il dongle e resta collegato all'auto. "
                        : "Solo a mano, con «Leggi ora» in Energia › Batteria: stacca per un momento il telefono, legge e lo ricollega. ")
                        + "Solo lettura, solo ad auto accesa: ad auto spenta il dongle non viene mai interrogato."
                        : (bridge ? "Only on request, with «Read now» in Energy › Battery: the phone opens the dongle and stays connected to the car. "
                        : "Only on request, with «Read now» in Energy › Battery: it briefly disconnects the phone, reads and reconnects it. ")
                        + "Read only, car on only: with the car off the dongle is never queried.",
                spacer0(c)));
    }

    private TextView[] gpsVals;
    private TextView gpsAlt, gpsSat, gpsAcc;
    private boolean gpsOn;

    private void stopGps() {
        gpsVals = null;
        if (gpsOn) {
            gpsOn = false;
            com.mg4.launcher.svc.GpsInfo.stop(getContext());
        }
    }

    /** riquadro grande: didascalia e valore */
    private TextView gpsTile(LinearLayout parent, String label, int marginLeft) {
        Context c = getContext();
        LinearLayout t = Ui.column(c);
        t.setBackground(fill(ROW_D, ROW_N, 22));
        t.setPadding(dp(22), dp(14), dp(22), dp(16));
        TextView cap = text(label.toUpperCase(L.locale()), 15, true, Ui.MEDIUM);
        cap.setLetterSpacing(1.4f / 15f);
        t.addView(cap);
        TextView v = Ui.oneLine(text("—", 44, false, Ui.MEDIUM));
        t.addView(v, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(4), 0, 0));
        TextView sub = Ui.oneLine(text("", 16, true, Ui.REGULAR));
        t.addView(sub);
        v.setTag(sub);
        parent.addView(t, Ui.margins(Ui.lpWeight(0, -2, 1), marginLeft, 0, 0, 0));
        return v;
    }

    /** GPS: altitudine sul livello del mare, satelliti, precisione e gli altri dati, aggiornati ogni secondo. */
    private void buildGps(Context c, LinearLayout col) {
        boolean it = L.it();
        com.mg4.launcher.svc.GpsInfo.start(c);
        gpsOn = true;
        LinearLayout top = Ui.row(c);
        gpsAlt = gpsTile(top, it ? "Altitudine" : "Altitude", 0);
        gpsSat = gpsTile(top, it ? "Satelliti in uso" : "Satellites in use", dp(8));
        gpsAcc = gpsTile(top, it ? "Precisione" : "Accuracy", dp(8));
        col.addView(top, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, 0, 0, dp(8)));
        String[][] rows = it ? new String[][]{
                {"Posizione", "Latitudine e longitudine"}, {"Velocità GPS", "Misurata dal GPS, non dal tachimetro"},
                {"Direzione", "Verso cui si muove l'auto"}, {"Altitudine di Android", "Dal GPS dell'auto: è già sul livello del mare"},
                {"Correzione del geoide", "Non serve qui: il GPS dell'auto dà già il livello del mare"},
                {"Satelliti per sistema", "In uso / visibili"}, {"Qualità del segnale", "HDOP: più è basso, meglio è (sotto 2 ottimo)"},
                {"Ultimo aggiornamento", "Dal GPS dell'auto"}}
                : new String[][]{
                {"Position", "Latitude and longitude"}, {"GPS speed", "Measured by GPS, not the speedometer"},
                {"Heading", "Direction the car is moving"}, {"Android altitude", "From the car's GPS: already above sea level"},
                {"Geoid correction", "Not needed here: the car's GPS already gives sea level"},
                {"Satellites by system", "In use / visible"}, {"Signal quality", "HDOP: lower is better (below 2 excellent)"},
                {"Last update", "From the car's GPS"}};
        gpsVals = new TextView[rows.length];
        for (int i = 0; i < rows.length; i++) {
            TextView v = Ui.oneLine(text("—", 22, false, Ui.MEDIUM));
            v.setGravity(android.view.Gravity.END);
            gpsVals[i] = v;
            LinearLayout r = row(rows[i][0], rows[i][1], v);
            v.setTag(((LinearLayout) r.getChildAt(0)).getChildAt(1));   // spiegazione della riga (per i satelliti)
            addRow(col, r);
        }
        updateGps();
    }

    private static String fmt(String f, Object... a) { return String.format(L.locale(), f, a); }

    private void updateGps() {
        if (gpsVals == null) return;
        boolean it = L.it();
        com.mg4.launcher.svc.GpsInfo.Data d = com.mg4.launcher.svc.GpsInfo.data();
        long now = System.currentTimeMillis();
        android.location.Location l = d.loc;
        boolean fresh = l != null && now - d.locAt < 10_000;
        double msl = com.mg4.launcher.svc.GpsInfo.altitudeMsl();
        gpsAlt.setText(Double.isNaN(msl) ? "—" : fmt("%.0f m", msl));
        ((TextView) gpsAlt.getTag()).setText(Double.isNaN(msl) ? (it ? "In attesa del segnale GPS" : "Waiting for GPS")
                : (it ? "Sul livello del mare" : "Above sea level"));
        gpsSat.setText(d.satUsed < 0 ? "—" : String.valueOf(d.satUsed));
        ((TextView) gpsSat.getTag()).setText(d.satVisible < 0 ? "" : fmt(it ? "su %d visibili" : "of %d visible", d.satVisible));
        float acc = fresh && l.hasAccuracy() ? l.getAccuracy() : Float.NaN;
        gpsAcc.setText(Float.isNaN(acc) ? "—" : fmt("± %.0f m", acc));
        float vacc = Float.NaN;
        if (fresh && android.os.Build.VERSION.SDK_INT >= 26 && l.hasVerticalAccuracy()) vacc = l.getVerticalAccuracyMeters();
        ((TextView) gpsAcc.getTag()).setText(Float.isNaN(vacc) ? (it ? "Orizzontale" : "Horizontal")
                : fmt(it ? "In altezza ± %.0f m" : "Vertical ± %.0f m", vacc));
        gpsVals[0].setText(l == null ? "—" : String.format(java.util.Locale.ROOT, "%.5f, %.5f", l.getLatitude(), l.getLongitude()));
        gpsVals[1].setText(fresh && l.hasSpeed() ? fmt("%.0f km/h", l.getSpeed() * 3.6) : "—");
        if (fresh && l.hasBearing() && l.hasSpeed() && l.getSpeed() > 1) {
            String[] dirs = it ? new String[]{"N", "NE", "E", "SE", "S", "SO", "O", "NO"} : new String[]{"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
            gpsVals[2].setText(fmt("%.0f° %s", l.getBearing(), dirs[Math.round(l.getBearing() / 45f) % 8]));
        } else gpsVals[2].setText(it ? "— (da fermo)" : "— (stopped)");
        gpsVals[3].setText(fresh && l.hasAltitude() ? fmt("%.0f m", l.getAltitude()) : "—");
        // 1.0.1.130: dalle NMEA se arrivano, altrimenti dal modello EGM96; dal 17/11/2026 il modello non si toglie più (vedi GpsInfo.altitudeMsl)
        gpsVals[4].setText(!Double.isNaN(d.geoid) ? fmt("%+.1f m", d.geoid)
                : !Double.isNaN(d.geoidModel) ? fmt("%+.1f m", d.geoidModel) + (it ? " (non usata)" : " (not used)") : "—");
        String[] names = {"?", "GPS", "SBAS", "GLONASS", "QZSS", "BeiDou", "Galileo", "IRNSS"};
        StringBuilder sb = new StringBuilder();
        for (int k : new int[]{1, 3, 6, 5, 4, 2, 7, 0}) {
            if (d.seenBy[k] == 0) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(names[k]).append(' ').append(d.usedBy[k]).append('/').append(d.seenBy[k]);
        }
        // in uso/visibili a destra, il dettaglio per sistema sotto il titolo (una riga lunga schiacciava il titolo)
        gpsVals[5].setText(d.satVisible < 0 ? "—" : d.satUsed + "/" + d.satVisible);
        TextView sysSub = (TextView) gpsVals[5].getTag();
        if (sysSub != null) sysSub.setText(sb.length() == 0 ? (it ? "In uso / visibili" : "In use / visible") : sb.toString());
        gpsVals[6].setText(Double.isNaN(d.hdop) ? "—" : fmt("%.1f", d.hdop));
        if (l == null) gpsVals[7].setText(it ? "Mai" : "Never");
        else {
            long age = (now - d.locAt) / 1000;
            gpsVals[7].setText(age < 3 ? (it ? "Adesso" : "Now") : age < 120 ? fmt(it ? "%d s fa" : "%d s ago", age)
                    : fmt(it ? "%d min fa" : "%d min ago", age / 60));
        }
    }

    /** Riga «Dongle OBD»: cerca e sceglie il dongle Bluetooth LE, poi la prova di collegamento (svc/Obd). */
    private LinearLayout obdRow(Context c, boolean it) {
        final Context app = c.getApplicationContext();
        String name = com.mg4.launcher.svc.Obd.deviceName(app);
        String last = com.mg4.launcher.svc.Obd.lastResult;
        String sub = name.isEmpty() ? (it ? "Prova di collegamento al dongle Bluetooth, solo ad auto accesa" : "Connection test with the Bluetooth dongle, car on only")
                : name + (last.isEmpty() ? "" : " · " + last);
        LinearLayout btns = Ui.row(c);
        final TextView find = button(it ? "Cerca" : "Search", BT_GLASS, null);
        final TextView test = button(it ? "Prova" : "Test", BT_BLUE, null);
        btns.addView(find);
        btns.addView(test, Ui.margins(new LinearLayout.LayoutParams(-2, dp(62)), dp(10), 0, 0, 0));
        final LinearLayout row = row(it ? "Dongle OBD" : "OBD dongle", sub, btns);
        final TextView subTv = (TextView) ((LinearLayout) row.getChildAt(0)).getChildAt(1);
        subTv.setVisibility(VISIBLE);
        boolean has = !name.isEmpty();
        test.setEnabled(has && !com.mg4.launcher.svc.Obd.busy());
        test.setAlpha(test.isEnabled() ? 1f : 0.5f);
        find.setOnClickListener(v -> {
            find.setEnabled(false);
            find.setText(it ? "Cerco…" : "Searching…");
            subTv.setText(it ? "Cerco i dispositivi Bluetooth vicini (8 secondi)…" : "Looking for nearby Bluetooth devices (8 s)…");
            com.mg4.launcher.svc.Obd.scan(app, (list, err) -> {
                find.setEnabled(true);
                find.setText(it ? "Cerca" : "Search");
                if (err != null || list.isEmpty()) {
                    subTv.setText(err != null ? err : (it ? "Nessun dispositivo trovato: il dongle è nella presa e l'auto è accesa?"
                            : "Nothing found: is the dongle plugged in and the car on?"));
                    return;
                }
                String[] names = new String[list.size()];
                for (int i = 0; i < names.length; i++) names[i] = list.get(i).name;
                Confirm.pick(this, gt, it ? "Scegli il dongle" : "Choose the dongle",
                        it ? "Prima quelli che sembrano dongle OBD. Se lo usi col telefono, togli prima l'abbinamento dal telefono."
                                : "OBD-looking devices first. If the phone uses it, unpair it from the phone first.",
                        names, -1, L.s(R.string.btn_cancel), i -> {
                            com.mg4.launcher.svc.Obd.setDevice(app, list.get(i).name, list.get(i).address);
                            showSection(section);
                        });
            });
        });
        test.setOnClickListener(v -> {
            test.setEnabled(false);
            test.setAlpha(0.5f);
            com.mg4.launcher.svc.Obd.test(app, (txt, done) -> {
                subTv.setText(com.mg4.launcher.svc.Obd.deviceName(app) + " · " + txt);
                if (done) {
                    test.setEnabled(true);
                    test.setAlpha(1f);
                }
            });
        });
        return row;
    }

    /** "Home e barra": unità distanza, tasto retronebbia, tasto 360 e navigatore. */
    private void buildHome(Context c, LinearLayout col) {
        boolean it = L.it();
        addLabel(col, "Home", true);
        // 23/12/2026 (l'utente, Chat N): layout salvati (widget e tasti della barra)
        addRow(col, row(it ? "Layout della home" : "Home layouts",
                it ? "Salva widget e tasti della barra come sono adesso e richiamali quando vuoi"
                        : "Save the widgets and bar buttons as they are now and bring them back whenever you want",
                button((it ? "Apri" : "Open") + "  ›", BT_GLASS, v -> {
                    sub = SUB_LAYOUTS;
                    showSection(section);
                })));
        // 1.0.0 (punto 2): unità distanza (autonomia e distanze)
        String[] distVals = {Prefs.DIST_AUTO, Prefs.DIST_KM, Prefs.DIST_MI};
        String[] distNames = {L.s(R.string.unit_auto), "km", "mi"};
        int distSel = java.util.Arrays.asList(distVals).indexOf(prefs.distUnit());
        addRow(col, row(L.s(R.string.set_dist_unit), it ? "Autonomia e chilometri" : "Range and distances",
                seg(distNames, distSel, -1, i -> {
                    prefs.setDistUnit(distVals[i]);
                    host.settingsChanged(true);
                    showSection(section);
                })));
        // 18/12/2026 (l'utente, Chat B): cosa apre il tocco sulla temperatura nella barra
        addRow(col, row(it ? "Tocco sulla temperatura" : "Tap on the temperature",
                it ? "Pannello rapido del clima sopra la barra, oppure il clima di serie a schermo intero"
                        : "Quick climate panel above the bar, or the stock climate app full screen",
                seg(it ? new String[]{"Pannello rapido", "Clima di serie"} : new String[]{"Quick panel", "Stock climate"},
                        prefs.climaQuickPanel() ? 0 : 1, -1, i -> {
                            prefs.setClimaQuickPanel(i == 0);
                            showSection(section);
                        })));
        // 24/11/2026 (utente): tasto retronebbia sempre sulla scheda dell'auto in home, tolto l'interruttore
        // 07/12/2026 (l'utente, Chat N): sottosezione Android Auto: striscia, gesto e riquadro Navigazione (solo spostati)
        addLabel(col, "Android Auto", true);
        // 02/12/2026 (l'utente, Chat T): striscia a destra (temperatura esterna, clima, ricircolo, sedili, volante) mentre MG4Link è davanti
        // 02/12/2026 sera (l'utente, Chat T): accanto all'interruttore la scelta del lato, Sinistra o Destra
        LinearLayout stripRight = Ui.row(c);
        stripRight.addView(seg(it ? new String[]{"Sinistra", "Destra"} : new String[]{"Left", "Right"},
                com.mg4.launcher.svc.AaTempStrip.left(c) ? 0 : 1, -1, i -> {
                    com.mg4.launcher.svc.AaTempStrip.setLeft(c, i == 0);
                    showSection(section);   // ridisegna la riga: la scelta evidenziata è quella nuova
                }));
        stripRight.addView(toggle(com.mg4.launcher.svc.AaTempStrip.enabled(c), on -> com.mg4.launcher.svc.AaTempStrip.setEnabled(c, on)),
                Ui.margins(new LinearLayout.LayoutParams(dp(88), dp(48)), dp(20), 0, 0, 0));
        addRow(col, row(it ? "Barra Android Auto" : "Android Auto bar",
                it ? "A sinistra o a destra: temperatura esterna, clima, ricircolo, sedili e volante, da toccare. Android Auto (MG4Link) si stringe per farle posto"
                        : "On the left or right: outside temperature, climate, recirculation, seats and wheel, all tappable. Android Auto (MG4Link) gets narrower to make room",
                stripRight));

        // 30/11/2026 (l'utente, Chat T): cosa mostra il riquadro Navigazione (MapCardView)
        addRow(col, row(it ? "Riquadro Navigazione" : "Navigation tile",
                it ? "Mappa: la mappa di Android Auto (MG4Link, «Show the map» su «Other»). Pittogrammi: frecce e distanze"
                        : "Map: the Android Auto map (MG4Link, \"Show the map\" set to \"Other\"). Icons: arrows and distances",
                seg(it ? new String[]{"Spento", "Mappa", "Pittogrammi"} : new String[]{"Off", "Map", "Icons"},
                        MapCardView.choice(c), -1, i -> {
                            MapCardView.setChoice(c, i);
                            showSection(section);   // ridisegna la riga: la scelta evidenziata è quella nuova
                        })));

        // 11/12/2026 (l'utente, Chat T, issue MG4Link #99): schermo intero di MG4Link con lo swipe a due dita (il gesto è sempre attivo)
        addRow(col, row(it ? "Schermo intero con lo swipe" : "Full screen with the swipe",
                it ? "Due dita sulla barra verso il bordo la nascondono; dal bordo verso l'interno la richiamano. Con questo interruttore portano anche Android Auto a schermo intero e viceversa (MG4Link 2.3.1-beta1 o successivo)"
                        : "Two fingers on the bar swiped to the screen edge hide it; from the edge inwards bring it back. With this switch they also switch Android Auto to full screen and back (MG4Link 2.3.1-beta1 or later)",
                toggle(com.mg4.launcher.svc.AaTempStrip.fullscreenKey(c), on -> com.mg4.launcher.svc.AaTempStrip.setFullscreenKey(c, on))));

        // 30/11/2026 (l'utente, Chat T): quadro strumenti, frecce e pagine che si cambiano col joystick
        addLabel(col, it ? "Quadro strumenti" : "Instrument cluster", true);
        addRow(col, row(it ? "Navigazione sul quadro" : "Navigation on the cluster",
                it ? "Frecce di Android Auto (MG4Link) o la sua mappa sulla scheda Navigazione. "
                        + "Attenzione: con «Mappa» la mappa passa dal riquadro della home al quadro (MG4Link la manda in un posto solo)"
                        : "Android Auto (MG4Link) arrows or its map on the Navigation tab. "
                        + "Note: with \"Map\" the map moves from the home tile to the cluster (MG4Link sends it to one place only)",
                seg(it ? new String[]{"Spento", "Frecce", "Mappa"} : new String[]{"Off", "Arrows", "Map"},
                        com.mg4.launcher.svc.ClusterWindow.navChoice(c), -1, i -> {
                            MapCardView.setClusterChoice(c, i);
                            showSection(section);
                        })));
        // 02/12/2026 (l'utente, Chat E): popup di ricarica sul quadro, acceso/spento e dove compare
        addRow(col, row(it ? "Popup ricarica sul quadro" : "Charging popup on the cluster",
                it ? "Quando parte una ricarica il quadro mostra batteria, kW, kWh ricaricati e tempo al limite; in ricarica rapida una seconda pagina con la curva (su/giù del joystick). "
                        + "Resta aperto finché la ricarica non finisce"
                        : "When charging starts the cluster shows battery, kW, kWh added and time to the limit; in fast charging a second page with the curve (joystick up/down). "
                        + "It stays open until charging ends",
                toggle(com.mg4.launcher.svc.ClusterWindow.chargeOn(c), on -> {
                    com.mg4.launcher.svc.ClusterWindow.setChargeOn(c, on);
                    showSection(section);
                })));
        if (com.mg4.launcher.svc.ClusterWindow.chargeOn(c)) {
            addRow(col, row(it ? "Dove compare il popup" : "Where the popup appears",
                    it ? "Solo sulla scheda Navigazione o solo sulla scheda Media del quadro, oppure su ogni scheda (copre il riquadro centrale finché dura la ricarica)"
                            : "Only on the cluster's Navigation tab, only on its Media tab, or on every tab (it covers the central tile while charging)",
                    seg(it ? new String[]{"Solo Navigazione", "Solo Media", "Ogni scheda"} : new String[]{"Navigation only", "Media only", "Every tab"},
                            WHERE_ORDER[com.mg4.launcher.svc.ClusterWindow.chargeWhere(c)], -1,
                            i -> {
                                com.mg4.launcher.svc.ClusterWindow.setChargeWhere(c, WHERE_ORDER[i]);
                                showSection(section);   // ridisegna: il tasto scelto si evidenzia subito
                            })));
        }

        // 16/11: barra in alto (richiesta dell'utente): altitudine GPS accanto al ricircolo
        addLabel(col, it ? "Barra in alto" : "Top bar", true);
        addRow(col, row(it ? "Altitudine GPS" : "GPS altitude",
                it ? "Metri sul livello del mare, a sinistra del ricircolo. Senza segnale GPS mostra un trattino"
                        : "Metres above sea level, left of the recirculation icon. Shows a dash without a GPS signal",
                toggle(prefs.showAltitude(), on -> {
                    prefs.setShowAltitude(on);
                    host.settingsChanged(false);
                })));
        // 07/12/2026 (l'utente, Chat T): telefono sul caricatore wireless dell'auto
        addRow(col, row(it ? "Telefono in carica" : "Phone charging",
                it ? "Icona nella riga in alto e banner quando il telefono è sul caricatore wireless; avviso se c'è un oggetto sopra. Il messaggio di serie dell'auto può comparire lo stesso"
                        : "Icon in the top row and a banner when the phone is on the wireless charger; a warning if an object is on it. The car's own message may still appear",
                toggle(prefs.showPhoneCharge(), on -> {
                    prefs.setShowPhoneCharge(on);
                    host.settingsChanged(false);
                })));
        // 30/11/2026 (l'utente, Chat T): come si vedono le icone di WhatsApp, Telegram e SMS fra altitudine e ricircolo
        addRow(col, row(it ? "Icone dei messaggi" : "Message icons",
                it ? "WhatsApp, Telegram e SMS. Serve l'app «Rivela Notifiche» sul telefono: inquadra il QR col telefono per scaricarla. "
                        + "Google Drive avvisa che non può controllare i virus: tocca «Scarica comunque»"
                        : "WhatsApp, Telegram and SMS. Needs the \"Rivela Notifiche\" app on the phone: scan the QR code with the phone to download it. "
                        + "Google Drive warns that it can't scan it for viruses: tap \"Download anyway\"",
                msgIconsRight(c, seg(it ? new String[]{"Bianche", "Colorate", "Cerchio"} : new String[]{"White", "Coloured", "Circle"},
                        com.mg4.launcher.svc.MsgProbe.iconStyle(c), -1, i -> {
                            com.mg4.launcher.svc.MsgProbe.setIconStyle(c, i);
                            host.settingsChanged(true);   // la home si ricostruisce con le icone nuove
                        }))));
        // 11/12/2026 (l'utente, Chat T): pagine del quadro e tasto centrale: un solo interruttore, acceso di serie
        addRow(col, row(it ? "Messaggi sul quadro" : "Messages on the cluster",
                it ? "Sulla scheda Navigazione, dopo frecce o mappa: i 3 messaggi più recenti, uno per pagina (tasto «due finestre» e su/giù). Il centro del joystick segna il messaggio come letto e chiude la notifica sul telefono (Rivela Notifiche v8). In MG4Control metti la Navigazione su «Nessuno»"
                        : "On the Navigation tab, after the arrows or map: the 3 latest messages, one per page (\"two windows\" key and up/down). The joystick centre marks the message as read and dismisses the notification on the phone (Rivela Notifiche v8). In MG4Control set Navigation to \"None\"",
                toggle(com.mg4.launcher.svc.ClusterWindow.pagesOn(c), on -> com.mg4.launcher.svc.ClusterWindow.setPagesOn(c, on))));

        addLabel(col, it ? "Barra in basso" : "Bottom bar", true);
        // 16/11 (Chat N): una pagina sola per la barra: tasti, ordine, app, nascosti, 360 e navigatore
        addRow(col, row(it ? "Tasti della barra" : "Bar buttons",
                it ? "Ordine, app al posto dei tasti, tasti nascosti, posti in più, 360 e navigatore"
                        : "Order, apps instead of buttons, hidden buttons, extra slots, 360 and navigation",
                button((it ? "Personalizza" : "Customise") + "  ›", BT_GLASS, v -> {
                    sub = SUB_BAR;
                    showSection(section);
                })));
    }

    /** Le opzioni dei tasti che prima stavano in «Home e barra» (tasto auto, tasto 360, navigatore): stesso codice. */
    private void buildBarOptions(Context c, LinearLayout col) {
        boolean it = L.it();
        // tasto auto della barra: tocco = Veicolo, pressione lunga = queste impostazioni (solo informativa)
        addRow(col, row(it ? "Tasto auto" : "Car button",
                it ? "Tocco: scheda Veicolo · Tieni premuto: impostazioni del launcher"
                        : "Tap: Vehicle screen · Hold: launcher settings", spacer0(c)));
        // 1.0.0 (punto 8): cosa apre il tasto 360
        String cam = prefs.cam360();
        boolean camApp = cam.startsWith(Prefs.CAM_APP);
        String appLabel = camApp ? com.mg4.launcher.ui.Cam360.label(c, cam.substring(Prefs.CAM_APP.length()))
                : it ? "Altra app" : L.s(R.string.cam360_app);
        String[] camNames = {it ? "Originale" : L.s(R.string.cam360_original), L.s(R.string.cam360_mg4), appLabel, L.s(R.string.cam360_hidden)};
        int camSel = Prefs.CAM_ORIGINAL.equals(cam) ? 0 : Prefs.CAM_MG4.equals(cam) ? 1 : camApp ? 2 : 3;
        // "Altra app" apre sempre l'elenco, anche se già selezionata
        addRow(col, row(L.s(R.string.set_cam360), "", seg(camNames, camSel, 2, i -> {
            if (i == 2) { pickCam360App(c); return; }
            prefs.setCam360(i == 0 ? Prefs.CAM_ORIGINAL : i == 1 ? Prefs.CAM_MG4 : Prefs.CAM_HIDDEN);
            host.settingsChanged(false);
            refreshBar();
        })));
        // 1.0.0 (punto 11): il navigatore che si apre dal tasto della navigazione
        String navPref = prefs.navApp();
        String[] navVals = {Prefs.NAV_AUTO, Prefs.NAV_MG, Prefs.NAV_PHONE};
        String[] navNames = it ? new String[]{"Automatico", "MG", "Telefono"}
                : new String[]{L.s(R.string.unit_auto), L.s(R.string.nav_default_mg), L.s(R.string.nav_default_phone)};
        int navSel = java.util.Arrays.asList(navVals).indexOf(navPref);
        if (navSel < 0) navSel = 0;
        addRow(col, row(it ? "Navigatore" : L.s(R.string.set_nav_default),
                it ? "Cosa apre il tasto della navigazione" : L.s(R.string.set_nav_default_sub),
                seg(navNames, navSel, -1, i -> {
                    prefs.setNavApp(navVals[i]);
                    host.settingsChanged(false);
                    refreshBar();
                })));
    }

    // =========================================================================================
    // 16/11 (Chat N): pagina «Barra in basso» — tasti nell'ordine della home, app al loro posto,
    // tasti nascosti, fino a 2 posti in più, ordine con su/giù, opzioni e ripristino.
    // Dati di sempre: Prefs.barApps (chiave=pacchetto|etichetta), barOrder (chiavi), barHidden (nuovo).
    // =========================================================================================

    /** ordine di serie dei tasti (come NewHomeView.buildBar); i posti in più in fondo */
    private static final String[] BAR_DEFAULT = {"sedileS", "volante", "ventola", "navigatore", "home", "temperatura",
            "musica", "360", "veicolo", "telefono", "androidauto", "sedileD"};
    private int barKeepY = -1;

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

    private java.util.List<String> barHiddenList() {
        java.util.List<String> l = new java.util.ArrayList<>();
        for (String k : prefs.barHidden().split(",")) if (!k.isEmpty()) l.add(k);
        return l;
    }

    /** Home e Veicolo: non si sostituiscono e non si nascondono (come NewHomeView.replaceable) */
    private static boolean barFixed(String k) {
        return k.equals("home") || k.equals("veicolo");
    }

    /** tutte le chiavi nell'ordine salvato (stessa regola di NewHomeView.ordered), 360 compreso anche se nascosto */
    private java.util.List<String> barKeysAll() {
        java.util.List<String> all = new java.util.ArrayList<>(java.util.Arrays.asList(BAR_DEFAULT));
        java.util.Map<String, String> m = barAppMap();
        for (String k : new String[]{"app1", "app2"}) if (m.containsKey(k)) all.add(k);
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String k : prefs.barOrder().split(",")) if (all.contains(k) && !out.contains(k)) out.add(k);
        for (String k : all) if (!out.contains(k)) out.add(k);
        return out;
    }

    /** chiavi dei tasti come in home: senza il 360 se in «Tasto 360» è scelto «Nascosto» */
    private java.util.List<String> barKeys(Context c) {
        java.util.List<String> out = barKeysAll();
        if (Cam360.resolve(c, prefs).kind == Cam360.HIDDEN) out.remove("360");
        return out;
    }

    private java.util.List<com.mg4.launcher.apps.AppCatalog.App> barChoices() {
        // stesso elenco della scelta dalla home (MainActivity è anche HomeHost)
        if (host instanceof HomeHost) return ((HomeHost) host).barChoices();
        return host.allLaunchableApps();
    }

    private static com.mg4.launcher.apps.AppCatalog.App findBarApp(java.util.List<com.mg4.launcher.apps.AppCatalog.App> all, String id) {
        if (id == null) return null;
        for (com.mg4.launcher.apps.AppCatalog.App a : all) if (NewHomeView.appId(a).equals(id)) return a;
        String pkg = id.contains("|") ? id.substring(0, id.indexOf('|')) : id;
        for (com.mg4.launcher.apps.AppCatalog.App a : all) if (pkg.equals(a.packageName)) return a;
        return null;
    }

    private static String barAppLabel(String id) {
        if (id == null) return "";
        int i = id.indexOf('|');
        return i >= 0 ? id.substring(i + 1) : id;
    }

    /** dopo una modifica: la home si ricostruisce (refreshNav) e la pagina si ridisegna restando dov'era */
    private void barChanged() {
        host.settingsChanged(false);
        refreshBar();
    }

    private void refreshBar() {
        View sv = content.getChildCount() > 1 ? content.getChildAt(1) : null;
        barKeepY = sv instanceof ScrollView ? ((ScrollView) sv).getScrollY() : -1;
        showSection(section);
    }

    /** simbolo del tasto di serie (o dell'app messa al suo posto), largo size dp */
    private View barGlyph(Context c, String key, com.mg4.launcher.apps.AppCatalog.App app, int size) {
        if (app != null) {
            ImageView iv = new ImageView(c);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
            if (app.iconRes != 0) {
                iv.setImageResource(app.iconRes);
                iv.setColorFilter(WHITE);
            } else if (host instanceof HomeHost) {
                HomeHost hh = (HomeHost) host;
                new Thread(() -> {
                    android.graphics.drawable.Drawable d = hh.appIcon(app);
                    iv.post(() -> iv.setImageDrawable(d));
                }, "mg4-icon").start();
            }
            return iv;
        }
        if (key.equals("temperatura") || key.equals("360")) {
            TextView tv = text(key.equals("360") ? "360" : "22°", size * 0.5f, false, Ui.MEDIUM);
            tv.setGravity(Gravity.CENTER);
            tv.setLayoutParams(new LinearLayout.LayoutParams(dp(size + 12), dp(size)));
            return tv;
        }
        int res;
        switch (key) {
            case "sedileS": case "sedileD": res = R.drawable.clima_sedile_riscaldato; break;
            case "volante": res = R.drawable.clima_volante_riscaldato; break;
            case "ventola": res = R.drawable.clima_ventola; break;
            case "navigatore": res = R.drawable.ic_bar_nav; break;
            case "home": res = R.drawable.ic_bar_home; break;
            case "musica": res = R.drawable.ic_bar_music; break;
            case "veicolo": res = R.drawable.ic_bar_car; break;
            case "telefono": res = R.drawable.ic_bar_phone; break;
            case "androidauto": res = R.drawable.ic_projection; break;
            default: res = R.drawable.ic_bar_home; break;
        }
        ImageView iv = icon(res, size, false);
        if (key.equals("sedileD")) iv.setScaleX(-1);   // il sedile del passeggero è girato come in home
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return iv;
    }

    /** pulsante tondo su/giù (freccia = ic_chev_right girata) */
    private View arrowButton(boolean up, boolean enabled, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(getContext());
        f.setBackground(press(fill(BT_D, BT_N, 20), 20));
        ImageView iv = icon(R.drawable.ic_chev_right, 30, false);
        iv.setRotation(up ? -90 : 90);
        f.addView(iv, new LayoutParams(dp(30), dp(30), Gravity.CENTER));
        f.setContentDescription(up ? (L.it() ? "Più a sinistra" : "Further left") : (L.it() ? "Più a destra" : "Further right"));
        f.setClickable(enabled);
        f.setEnabled(enabled);
        f.setAlpha(enabled ? 1f : 0.3f);
        if (enabled) f.setOnClickListener(l);
        f.setLayoutParams(Ui.margins(new LinearLayout.LayoutParams(dp(62), dp(62)), dp(10), 0, 0, 0));
        return f;
    }

    private void moveBarKey(Context c, String key, int dir) {
        java.util.List<String> shown = barKeys(c), full = barKeysAll();
        int i = shown.indexOf(key), j = i + dir;
        if (i < 0 || j < 0 || j >= shown.size()) return;
        // scambia con il vicino visibile nell'elenco completo (il 360 nascosto tiene il suo posto)
        java.util.Collections.swap(full, full.indexOf(key), full.indexOf(shown.get(j)));
        prefs.setBarOrder(android.text.TextUtils.join(",", full));
        barChanged();
    }

    /** scelta dell'app per un tasto (o per un posto in più): stesso elenco della home */
    private void pickBarAppFor(String key, String title) {
        boolean it = L.it();
        java.util.List<com.mg4.launcher.apps.AppCatalog.App> all = barChoices();
        String[] names = new String[all.size()];
        java.util.Map<String, String> m = barAppMap();
        int sel = -1;
        for (int i = 0; i < all.size(); i++) {
            names[i] = all.get(i).label;
            if (NewHomeView.appId(all.get(i)).equals(m.get(key))) sel = i;
        }
        Confirm.pick(this, gt, title, it ? "L'app prende il posto nella barra" : "The app takes the place on the bar",
                names, sel, L.s(R.string.btn_cancel), i -> {
                    java.util.Map<String, String> m2 = barAppMap();
                    m2.put(key, NewHomeView.appId(all.get(i)));
                    saveBarAppMap(m2);
                    barChanged();
                });
    }

    /** 01/12 (l'utente): tocco sull'icona di un tasto = stessa scelta di «Metti un'app» / «Cambia app»;
     *  null per Home e Veicolo, che non si sostituiscono */
    private View.OnClickListener barIconEdit(String k) {
        if (barFixed(k)) return null;
        boolean it = L.it();
        String title = NewHomeView.barName(k);
        if (k.startsWith("app")) return v -> pickBarAppFor(k, title);
        return v -> pickBarAppFor(k, (it ? "Cosa mettere al posto di «" : "What to put instead of «") + title + "»?");
    }

    /** 23/12/2026 (l'utente, Chat N): «Layout della home», schede con la miniatura; «Salva» nella riga del titolo. */
    private void buildLayouts(Context c, LinearLayout head, LinearLayout col) {
        java.util.List<com.mg4.launcher.apps.AppCatalog.App> all = barChoices();
        boolean no360 = Cam360.resolve(c, prefs).kind == Cam360.HIDDEN;
        HomeLayoutsPage page = new HomeLayoutsPage(c, new HomeLayoutsPage.Kit() {
            @Override public Drawable card(boolean selected) {
                if (!selected) return fill(ROW_D, ROW_N, 22);
                GradientDrawable g = Ui.round(ROW_D, dp(22));
                g.setStroke(dp(3), BLUE);
                return g;
            }
            @Override public Drawable ripple(Drawable content, float radiusDp) { return press(content, radiusDp); }
            @Override public Drawable dotsBg() { return fill(BT_D, BT_N, 18); }
            @Override public TextView text(String s, float size, boolean sub, Typeface tf) { return SettingsView.this.text(s, size, sub, tf); }
            @Override public View barGlyph(String key, String app, int sizeDp) {
                com.mg4.launcher.apps.AppCatalog.App a = app.isEmpty() ? null : findBarApp(all, app);
                if (a == null && (key.startsWith("app") || (key.equals("360") && no360))) return null;
                return SettingsView.this.barGlyph(c, key, a, sizeDp);
            }
            @Override public void homeChanged() {
                pendingSub = SUB_LAYOUTS;   // la home si ricostruisce e questa pagina si riapre
                host.settingsChanged(true);
            }
            @Override public void refresh() { showSection(section); }
        }, prefs, this, gt);
        col.addView(page, new LinearLayout.LayoutParams(-1, -2));
        head.addView(button(L.it() ? "Salva layout attuale" : "Save current layout", BT_BLUE, v -> page.saveCurrent()),
                head.getChildCount() - 1, Ui.margins(new LinearLayout.LayoutParams(-2, dp(62)), dp(18), 0, dp(18), 0));
    }

    private void buildBarPage(Context c, LinearLayout col) {
        boolean it = L.it();
        java.util.List<String> keys = barKeys(c);
        java.util.Map<String, String> m = barAppMap();
        java.util.List<String> hid = barHiddenList();
        java.util.List<com.mg4.launcher.apps.AppCatalog.App> all = barChoices();

        // come appare in home: i tasti visibili, larghi come in barra (ventola e temperatura doppi)
        addLabel(col, it ? "Come appare in home" : "How it looks on the home", true);
        LinearLayout prev = Ui.row(c);
        prev.setGravity(Gravity.CENTER_VERTICAL);
        prev.setPadding(dp(10), 0, dp(10), 0);
        prev.setBackground(fill(0x40000000, 0x40000000, 22));
        for (String k : keys) {
            com.mg4.launcher.apps.AppCatalog.App a = findBarApp(all, m.get(k));
            boolean extra = k.startsWith("app");
            if ((!barFixed(k) && hid.contains(k)) || (extra && a == null)) continue;
            FrameLayout cell = new FrameLayout(c);
            View g = barGlyph(c, k, a, 44);
            cell.addView(g, new LayoutParams(g.getLayoutParams().width, g.getLayoutParams().height, Gravity.CENTER));
            boolean wide = a == null && (k.equals("ventola") || k.equals("temperatura"));
            View.OnClickListener tap = barIconEdit(k);
            if (tap != null) {   // tocco sull'icona: si cambia subito il tasto
                cell.setBackground(press(null, 18));
                cell.setOnClickListener(tap);
            }
            prev.addView(cell, Ui.lpWeight(0, -1, wide ? 2 : 1));
        }
        col.addView(prev, Ui.margins(new LinearLayout.LayoutParams(-1, dp(96)), 0, 0, 0, dp(8)));

        addLabel(col, it ? "Tasti · da sinistra a destra · l'interruttore li mostra o li nasconde"
                : "Buttons · left to right · the switch shows or hides them", true);
        for (int n = 0; n < keys.size(); n++) {
            String k = keys.get(n);
            boolean extra = k.startsWith("app"), fixed = barFixed(k);
            String id = m.get(k);
            com.mg4.launcher.apps.AppCatalog.App a = findBarApp(all, id);
            boolean hidden = !fixed && hid.contains(k);
            String sub;
            if (extra) sub = a != null ? (it ? "App: " : "App: ") + a.label
                    : (it ? "App non installata: " : "App not installed: ") + barAppLabel(id);
            else if (fixed) sub = it ? "Tasto fisso: si può solo spostare" : "Fixed button: it can only be moved";
            else if (id != null) sub = (it ? "Al suo posto: " : "In its place: ") + (a != null ? a.label : barAppLabel(id)
                    + (it ? " (non installata, torna il tasto di serie)" : " (not installed, the standard button is back)"));
            else sub = it ? "Tasto di serie" : "Standard button";
            if (hidden) sub = (it ? "Nascosto · " : "Hidden · ") + sub;

            LinearLayout right = Ui.row(c);
            right.setGravity(Gravity.CENTER_VERTICAL);
            String title = NewHomeView.barName(k);
            if (extra) {
                right.addView(button(it ? "Cambia app" : "Change app", BT_GLASS, v -> pickBarAppFor(k, title)));
                right.addView(button(it ? "Togli" : "Remove", BT_GLASS, v -> {
                    java.util.Map<String, String> m2 = barAppMap();
                    m2.remove(k);
                    saveBarAppMap(m2);
                    barChanged();
                }), Ui.margins(new LinearLayout.LayoutParams(-2, dp(62)), dp(10), 0, 0, 0));
            } else if (!fixed) {
                right.addView(button(id != null ? (it ? "Cambia app" : "Change app") : (it ? "Metti un'app" : "Put an app"), BT_GLASS,
                        v -> pickBarAppFor(k, (it ? "Cosa mettere al posto di «" : "What to put instead of «") + title + "»?")));
                if (id != null) right.addView(button(it ? "Rimetti di serie" : "Restore", BT_GLASS, v -> {
                    java.util.Map<String, String> m2 = barAppMap();
                    m2.remove(k);
                    saveBarAppMap(m2);
                    barChanged();
                }), Ui.margins(new LinearLayout.LayoutParams(-2, dp(62)), dp(10), 0, 0, 0));
                Toggle tg = toggle(!hidden, on -> {
                    java.util.List<String> h = barHiddenList();
                    h.remove(k);
                    if (!on) h.add(k);
                    prefs.setBarHidden(android.text.TextUtils.join(",", h));
                    barChanged();
                });
                right.addView(tg, Ui.margins(new LinearLayout.LayoutParams(dp(88), dp(48)), dp(18), 0, dp(8), 0));
            }
            final int pos = n;
            right.addView(arrowButton(true, pos > 0, v -> moveBarKey(c, k, -1)));
            right.addView(arrowButton(false, pos < keys.size() - 1, v -> moveBarKey(c, k, +1)));

            LinearLayout r = row(title, sub, right);
            LinearLayout box = Ui.row(c);
            box.setGravity(Gravity.CENTER);
            box.setBackground(fill(BX_D, BX_N, 16));
            box.addView(barGlyph(c, k, a, 40));
            View.OnClickListener boxTap = barIconEdit(k);
            if (boxTap != null) {   // anche l'icona della riga apre la scelta
                box.setBackground(press(fill(BX_D, BX_N, 16), 16));
                box.setOnClickListener(boxTap);
            }
            r.addView(box, 0, Ui.margins(new LinearLayout.LayoutParams(dp(64), dp(60)), 0, 0, dp(16), 0));
            TextView num = text(String.valueOf(n + 1), 18, true, Ui.REGULAR);   // posizione nella barra
            num.setGravity(Gravity.CENTER);
            r.addView(num, 0, Ui.margins(new LinearLayout.LayoutParams(dp(30), -2), 0, 0, dp(10), 0));
            if (hidden) { r.getChildAt(1).setAlpha(0.5f); r.getChildAt(2).setAlpha(0.6f); }
            addRow(col, r);
        }

        // posti in più (al massimo 2)
        if (!m.containsKey("app1") || !m.containsKey("app2")) {
            String free = !m.containsKey("app1") ? "app1" : "app2";
            addRow(col, row(it ? "Aggiungi un posto per un'app" : "Add a slot for an app",
                    it ? "Fino a 2 posti in più, in fondo alla barra (poi si spostano con le frecce). I tasti si stringono un po'"
                            : "Up to 2 extra slots, at the end of the bar (then move them with the arrows). Buttons get a bit narrower",
                    button(it ? "Aggiungi" : "Add", BT_BLUE, v -> pickBarAppFor(free, it ? "App da aggiungere alla barra" : "App to add to the bar"))));
        }

        addLabel(col, it ? "Opzioni dei tasti" : "Button options", true);
        buildBarOptions(c, col);
        addRow(col, row(it ? "Ripristina la barra di serie" : "Restore the standard bar",
                it ? "Ordine di serie, tasti originali al loro posto, nessun tasto nascosto né posto in più"
                        : "Standard order, original buttons, no hidden buttons or extra slots",
                button(it ? "Ripristina" : "Restore", BT_RED, v -> Confirm.show(this, gt,
                        it ? "Ripristinare la barra di serie?" : "Restore the standard bar?",
                        it ? "Le app messe sulla barra si tolgono e tutti i tasti tornano visibili, nell'ordine di serie."
                                : "Apps on the bar are removed and all buttons are visible again, in the standard order.",
                        L.s(R.string.btn_cancel), it ? "Ripristina" : "Restore", () -> {
                            prefs.setBarApps("");
                            prefs.setBarOrder("");
                            prefs.setBarHidden("");
                            barChanged();
                        }))));

        // dopo una modifica la pagina resta dov'era
        if (barKeepY > 0) {
            final int y = barKeepY;
            col.post(() -> { if (col.getParent() instanceof ScrollView) ((ScrollView) col.getParent()).scrollTo(0, y); });
        }
        barKeepY = -1;
    }

    /** Elenco delle app installate (escluso noi) per scegliere "un'altra app" per il tasto 360. */
    private void pickCam360App(Context c) {
        java.util.List<com.mg4.launcher.apps.AppCatalog.App> apps = host.allLaunchableApps();
        // app scelta adesso (se il tasto apre già un'app): «app:<pacchetto>»
        String saved = prefs.cam360();
        String chosenPkg = saved.startsWith(Prefs.CAM_APP) ? saved.substring(Prefs.CAM_APP.length()) : null;
        String[] names = new String[apps.size()];
        int sel = -1;
        int pos = 0;
        for (com.mg4.launcher.apps.AppCatalog.App a : apps) {
            if (chosenPkg != null && chosenPkg.equals(a.packageName)) sel = pos;   // vale l'ultima uguale, come prima
            names[pos++] = a.label;
        }
        Confirm.pick(this, gt, L.s(R.string.cam360_pick_app), "", names, sel, L.s(R.string.btn_cancel), i -> {
            prefs.setCam360(Prefs.CAM_APP + apps.get(i).packageName);
            host.settingsChanged(false);
            showSection(section);
        });
    }

    // ---- radio e loghi ---------------------------------------------------------------------

    private void buildLogos(Context c, LinearLayout col) {
        boolean it = L.it();
        // radio: resta sul DAB (service following dell'auto)
        addLabel(col, "Radio", true);
        addRow(col, row(it ? "Resta sul DAB" : "Stay on DAB",
                it ? "Non passa da sola all'FM quando il DAB si perde (garage, gallerie)"
                        : "Doesn't switch to FM by itself when DAB is lost (garages, tunnels)",
                toggle(prefs.stayOnDab(), on -> {
                    prefs.setStayOnDab(on);
                    com.mg4.launcher.svc.MediaClient.stayOnDabChanged();
                })));
        addRow(col, row(it ? "Radio online solo con Wi-Fi" : "Web radio on Wi-Fi only",
                it ? "Col 4G dell'auto la radio online resta in attesa e riparte col Wi-Fi (circa 40-150 MB all'ora)"
                        : "On the car's 4G the web radio waits and resumes on Wi-Fi (about 40-150 MB per hour)",
                toggle(com.mg4.launcher.svc.WebRadio.get(c).wifiOnly(),
                        on -> com.mg4.launcher.svc.WebRadio.get(c).setWifiOnly(on))));

        // 1.0.1.125: loghi riscritti (svc/RadioLogos): logo DAB della radio, chiavetta, poi radio-browser.info
        addLabel(col, it ? "Loghi delle stazioni" : "Station logos", true);
        addRow(col, row(it ? "Loghi salvati" : "Saved logos", com.mg4.launcher.svc.RadioLogos.summary(c, it),
                button(it ? "Svuota" : "Clear", BT_GLASS, v -> Confirm.show(this, gt,
                        it ? "Svuotare i loghi salvati?" : "Clear the saved logos?",
                        it ? "Si riscaricano da soli quando servono." : "They download again by themselves when needed.",
                        L.s(R.string.btn_cancel), it ? "Svuota" : "Clear", () -> {
                            com.mg4.launcher.svc.RadioLogos.clear(c);
                            com.mg4.launcher.svc.CoverArt.clear(c);
                            showSection(section);
                        }))));
        addRow(col, row(it ? "Loghi personali su USB" : "Personal logos on USB",
                it ? "Cartella MG4Launcher/loghi della chiavetta" : "MG4Launcher/loghi folder on the USB stick",
                button((it ? "Come fare" : "How to") + "  ›", BT_GLASS, v -> Confirm.notice(this, gt,
                        it ? "Loghi personali" : "Personal logos", "", new String[]{it
                                ? "Metti le immagini PNG o JPG nella cartella MG4Launcher/loghi della chiavetta. Il nome del file è il nome della stazione in minuscolo, solo lettere e cifre: «RTL 102.5» → rtl1025.png, «Radio Deejay» → radiodeejay.png. Hanno la precedenza su quelli trovati su Internet."
                                : "Put PNG or JPG images in the MG4Launcher/loghi folder of the USB stick. The file name is the station name in lower case, letters and digits only: \u201cRTL 102.5\u201d → rtl1025.png. They take priority over online ones."},
                        L.s(R.string.btn_ok), null))));
        // 24/11/2026 (utente): barra del volume Rivela sempre attiva, tolta l'opzione (e il gruppo «Volume» rimasto vuoto)
    }

    // ---------------------------------------------------------------- Audio (chat D, 24/11/2026)

    /** true dopo la prima lettura chiesta alla pagina Audio; torna false quando si esce dalla pagina */
    private boolean audioAsked;

    /**
     * "Audio": impostazioni del suono dell'auto dal servizio SAIC ({@code svc/CarSound}), disegnate da {@link AudioPage}
     * in tre schede senza scorrimento. La prima apertura chiede i valori all'auto; ogni cambio li rilegge.
     */
    private void buildAudio(Context c, LinearLayout head) {
        boolean it = L.it();
        com.mg4.launcher.svc.CarSound.State st = com.mg4.launcher.svc.CarSound.last();
        if (!audioAsked) {
            audioAsked = true;
            com.mg4.launcher.svc.CarSound.start(c);
            com.mg4.launcher.svc.CarSound.refresh(this::audioRefresh);
        }
        // schede nella riga del titolo, prima del tasto di chiusura
        // come nel mock-up: titolo, schede subito dopo, spazio, chiudi
        head.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        head.addView(seg(AudioPage.tabNames(), AudioPage.tab, -1, i -> {
            AudioPage.tab = i;
            showSection(SEC_AUDIO);
        }), head.getChildCount() - 1, Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(28), 0, 0, 0));
        head.addView(new View(c), head.getChildCount() - 1, Ui.lpWeight(0, 1, 1));
        if (st.at == 0 || !st.error.isEmpty()) {
            LinearLayout col = Ui.column(c);
            addRow(col, st.at == 0
                    ? row(it ? "Lettura in corso" : "Reading", it ? "Leggo le impostazioni audio dell'auto…" : "Reading the car's audio settings…", spacer0(c))
                    : row(it ? "Impostazioni audio non raggiungibili" : "Audio settings unreachable", st.error,
                    button(it ? "Riprova" : "Retry", BT_GLASS, v -> com.mg4.launcher.svc.CarSound.refresh(this::audioRefresh))));
            content.addView(col, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        AudioPage.Kit kit = new AudioPage.Kit() {
            @Override public Drawable card() { return fill(ROW_D, ROW_N, 24); }
            @Override public Drawable chip(boolean on) { return press(on ? Ui.round(BLUE, dp(18)) : fill(CS_D, CS_N, 18), 18); }
            @Override public TextView text(String s, float size, boolean sub, Typeface tf) { return SettingsView.this.text(s, size, sub, tf); }
            @Override public View toggle(boolean on, java.util.function.Consumer<Boolean> l) { return SettingsView.this.toggle(on, l::accept); }
            @Override public TextView button(String s, View.OnClickListener l) { return SettingsView.this.button(s, BT_GLASS, l); }
            @Override public ImageView icon(int res, int sizeDp) { return SettingsView.this.icon(res, sizeDp, false); }
        };
        content.addView(new AudioPage(c, kit, st, rhd, this::audioRefresh), Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(8), 0, 0));
    }

    /** ridisegna la pagina Audio con i valori nuovi (la scheda aperta resta) */
    private void audioRefresh() {
        if (section != SEC_AUDIO || sub != SUB_NONE || !isAttachedToWindow()) return;
        showSection(SEC_AUDIO);
    }

    private interface OnChoice {
        void chosen(int index);
    }

    /** "Schermo": tema (Automatico / Giorno / Notte), passaggio graduale al tramonto e lingua. */
    private void buildLook(Context c, LinearLayout col) {
        boolean it = L.it();
        String[] modeVals = {Prefs.THEME_AUTO, Prefs.THEME_DAY, Prefs.THEME_NIGHT};
        String[] modeNames = {L.s(R.string.theme_auto), L.s(R.string.theme_day), L.s(R.string.theme_night)};
        addRow(col, row(it ? "Tema" : "Theme",
                it ? "Automatico segue il tramonto e il segnale luci dell'auto" : "Automatic follows sunset and the car's lights signal",
                seg(modeNames, java.util.Arrays.asList(modeVals).indexOf(prefs.themeMode()), -1, i -> {
                    if (modeVals[i].equals(prefs.themeMode())) return;
                    prefs.setThemeMode(modeVals[i]);
                    host.settingsChanged(true);
                })));
        // 24/11/2026 (utente): icone della pagina App sempre «Molto grande», tolta la scelta «Normale»
        // passaggio graduale giorno ↔ notte dello sfondo (vale con il tema Automatico)
        addRow(col, row(it ? "Passaggio graduale al tramonto" : "Gradual change at sunset",
                it ? "Dopo 1 minuto di buio scurisce in 15 minuti; di giorno torna subito" : "After 1 minute of darkness it dims over 15 minutes; back to day within seconds",
                toggle(prefs.gradualSunset(), on -> {
                    prefs.setGradualSunset(on);
                    host.settingsChanged(true);   // spento: se un passaggio è in corso si arriva subito alla fine
                })));

        // sfondo (1.0.1.101): sotto il titolo, una scheda per cielo con la versione giorno e la versione notte
        // affiancate in diagonale (giorno in alto a sinistra, notte in basso a destra) e il nome sotto
        int wsel = prefs.wallpaper();
        // 24/11/2026 (utente): sfondi personali (ui/Walls, ui/WallEditor); wraw ≥ Walls.BASE = uno personale
        int wraw = prefs.wallpaperRaw(), wcust = Walls.customId(c, wraw);
        String wname = wcust > 0 ? Walls.name(c, wcust) + (it ? " · personalizzato" : " · custom") : Prefs.wallName(wsel);
        LinearLayout wallBox = Ui.column(c);
        wallBox.setPadding(dp(22), dp(14), dp(22), dp(16));
        wallBox.setBackground(fill(ROW_D, ROW_N, 22));
        // 23/12/2026 (l'utente): rotazione. Accesa, il tocco su uno sfondo lo spunta o lo toglie dal giro
        int every = WallRotation.every(c);
        boolean turning = every != WallRotation.OFF;
        LinearLayout wallHead = Ui.row(c);
        LinearLayout wallTitle = Ui.column(c);
        wallTitle.addView(text(it ? "Sfondo" : "Wallpaper", 23, false, Ui.MEDIUM));
        TextView wallSub = text(turning ? rotationSubtitle(c, it)
                : it ? wname + " · a sinistra il giorno, a destra la notte"
                : wname + " · day on the left, night on the right", 16, true, Ui.REGULAR);
        wallTitle.addView(wallSub, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(5), 0, 0));
        wallHead.addView(wallTitle, Ui.lpWeight(0, -2, 1));
        String[] everyNames = WallRotation.names(it);
        String everyLabel = everyNames[every].substring(0, 1).toLowerCase() + everyNames[every].substring(1);
        wallHead.addView(button((it ? "Cambia: " : "Change: ") + everyLabel + "  ›", BT_GLASS, v ->
                Confirm.pick(this, gt, it ? "Cambia sfondo da solo" : "Change wallpaper automatically", "",
                        everyNames, every, L.s(R.string.btn_cancel), i -> {
                            WallRotation.setEvery(c, i);
                            rebuildKeepingScroll(v);
                        })), Ui.margins(new LinearLayout.LayoutParams(-2, dp(62)), dp(20), 0, 0, 0));
        wallBox.addView(wallHead, new LinearLayout.LayoutParams(-1, -2));
        java.util.List<Integer> chosen = WallRotation.chosen(c);
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(OVER_SCROLL_NEVER);
        LinearLayout walls = Ui.row(c);
        for (int i = 0; i < Prefs.WALL_DAY.length; i++) {
            final int k = i;
            boolean on = turning ? chosen.contains(i) : wcust == 0 && i == wsel;
            LinearLayout card = Ui.column(c);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            android.widget.FrameLayout f = new android.widget.FrameLayout(c);
            f.addView(new SplitThumb(c, Prefs.WALL_DAY[i], Prefs.WALL_NIGHT[i], dp(14)), new android.widget.FrameLayout.LayoutParams(-1, -1));
            android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
            ring.setCornerRadius(dp(17));
            ring.setStroke(dp(on ? 4 : 1), on ? 0xFFFFFFFF : 0x59FFFFFF);
            f.setForeground(ring);
            f.setPadding(dp(3), dp(3), dp(3), dp(3));
            card.addView(f, new LinearLayout.LayoutParams(dp(176), dp(100)));
            TextView nm = text(Prefs.wallName(i), 17, !on && !turning, on ? Ui.MEDIUM : Ui.REGULAR);
            nm.setGravity(Gravity.CENTER);
            card.addView(nm, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(8), 0, 0));
            card.setContentDescription(Prefs.wallName(i));
            card.setClickable(true);
            TextView check = turning ? rotationCheck(c, f, on) : null;
            card.setOnClickListener(v -> {
                if (turning) {
                    toggleRotation(c, k, f, nm, check, wallSub, it);
                    return;
                }
                if (k == prefs.wallpaperRaw()) return;
                prefs.setWallpaper(k);
                host.settingsChanged(true);
            });
            walls.addView(card, Ui.margins(new LinearLayout.LayoutParams(-2, -2), i == 0 ? 0 : dp(14), 0, 0, 0));
        }
        hs.addView(walls);
        wallBox.addView(addLabelView(it ? "Di serie" : "Built-in"), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(16), 0, 0));
        wallBox.addView(hs, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(10), 0, 0));
        // ---- personalizzabili: le schede dell'utente (tocco = usa; matita o tocco lungo = cambia) e «Nuovo sfondo»
        LinearLayout ch = Ui.row(c);
        ch.addView(addLabelView(it ? "Personalizzabili" : "Custom"));
        ch.addView(text(it ? "le tue immagini dalla cartella «sfondi» della chiavetta USB, 1920 × 720" : "your pictures from the \u201csfondi\u201d folder of the USB stick, 1920 × 720",
                15, true, Ui.REGULAR), Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(18), 0, 0, 0));
        wallBox.addView(ch, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(22), 0, 0));
        // 18/12/2026: guida agli sfondi personali (cartella, formati, misura, dove trovarli)
        wallBox.addView(text(it ? "Metti le foto (JPG, PNG o WebP, di qualsiasi peso) nella cartella «sfondi» della chiavetta e collegala all'auto. "
                + "La misura ideale è 1920 × 720: le altre si ritagliano qui. Tante immagini, per esempio «carbon fiber texture», su Unsplash, Pexels e Wallhaven."
                : "Put the pictures (JPG, PNG or WebP, any file size) in the \u201csfondi\u201d folder of the USB stick and plug it into the car. "
                + "The ideal size is 1920 × 720: others are cropped here. Plenty of images, for example \u201ccarbon fiber texture\u201d, on Unsplash, Pexels and Wallhaven.",
                15, true, Ui.REGULAR), Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(6), 0, 0));
        LinearLayout mine = Ui.row(c);
        mine.setGravity(Gravity.TOP);
        int[] ids = Walls.ids(c);
        Runnable refresh = () -> { host.settingsChanged(true); showSection(section); };
        for (int j = 0; j < ids.length; j++) {
            final int id = ids[j];
            boolean on = turning ? chosen.contains(Walls.BASE + id) : wcust == id;
            LinearLayout card = Ui.column(c);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            android.widget.FrameLayout f = new android.widget.FrameLayout(c);
            f.addView(new SplitThumb(c, Walls.thumb(Walls.file(c, id, false), 8), Walls.thumb(Walls.file(c, id, true), 8), dp(14)),
                    new android.widget.FrameLayout.LayoutParams(-1, -1));
            android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
            ring.setCornerRadius(dp(17));
            ring.setStroke(dp(on ? 4 : 1), on ? 0xFFFFFFFF : 0x59FFFFFF);
            f.setForeground(ring);
            f.setPadding(dp(3), dp(3), dp(3), dp(3));
            ImageView pen = new ImageView(c);   // matita: apre l'editor
            pen.setImageResource(R.drawable.ic_edit);
            pen.setColorFilter(0xFFFFFFFF);
            pen.setPadding(dp(7), dp(7), dp(7), dp(7));
            pen.setBackground(Ui.round(0x99000000, dp(18)));
            pen.setOnClickListener(v -> WallEditor.open(this, gt, id, refresh));
            android.widget.FrameLayout.LayoutParams pl = new android.widget.FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP | Gravity.END);
            pl.topMargin = pl.rightMargin = dp(6);
            f.addView(pen, pl);
            card.addView(f, new LinearLayout.LayoutParams(dp(176), dp(100)));
            TextView nm = text(Walls.name(c, id), 17, !on && !turning, on ? Ui.MEDIUM : Ui.REGULAR);
            nm.setGravity(Gravity.CENTER);
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(nm, Ui.margins(new LinearLayout.LayoutParams(dp(176), -2), 0, dp(8), 0, 0));
            card.setContentDescription(Walls.name(c, id));
            card.setClickable(true);
            TextView check = turning && Walls.complete(c, id) ? rotationCheck(c, f, on) : null;
            card.setOnClickListener(v -> {
                if (!Walls.complete(c, id)) { WallEditor.open(this, gt, id, refresh); return; }
                if (turning) {
                    toggleRotation(c, Walls.BASE + id, f, nm, check, wallSub, it);
                    return;
                }
                if (prefs.wallpaperRaw() == Walls.BASE + id) return;
                prefs.setWallpaper(Walls.BASE + id);
                refresh.run();
            });
            card.setOnLongClickListener(v -> { WallEditor.open(this, gt, id, refresh); return true; });
            mine.addView(card, Ui.margins(new LinearLayout.LayoutParams(-2, -2), j == 0 ? 0 : dp(14), 0, 0, 0));
        }
        if (ids.length < Walls.MAX) {
            LinearLayout add = Ui.column(c);
            add.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout box = Ui.column(c);
            box.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable dash = new android.graphics.drawable.GradientDrawable();
            dash.setCornerRadius(dp(17));
            dash.setStroke(dp(2), 0x99FFFFFF, dp(9), dp(7));
            box.setBackground(dash);
            // 24/11/2026 (utente): «+» e scritta centrati nel riquadro (prima, larghi quanto il riquadro, restavano a sinistra)
            TextView plus = text("+", 44, false, Ui.REGULAR);
            plus.setGravity(Gravity.CENTER);
            plus.setIncludeFontPadding(false);
            box.addView(plus, new LinearLayout.LayoutParams(-2, -2));
            TextView addTv = text(it ? "Nuovo sfondo" : "New wallpaper", 17, false, Ui.MEDIUM);
            addTv.setGravity(Gravity.CENTER);
            box.addView(addTv, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(2), 0, 0));
            add.addView(box, new LinearLayout.LayoutParams(dp(176), dp(100)));
            TextView sub = text(it ? "Crea" : "Create", 17, true, Ui.REGULAR);
            add.addView(sub, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(8), 0, 0));
            add.setClickable(true);
            add.setOnClickListener(v -> WallEditor.open(this, gt, 0, refresh));
            mine.addView(add, Ui.margins(new LinearLayout.LayoutParams(-2, -2), ids.length == 0 ? 0 : dp(14), 0, 0, 0));
        }
        android.widget.HorizontalScrollView hm = new android.widget.HorizontalScrollView(c);
        hm.setHorizontalScrollBarEnabled(false);
        hm.setOverScrollMode(OVER_SCROLL_NEVER);
        hm.addView(mine);
        wallBox.addView(hm, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(10), 0, 0));
        wallBox.addView(text(it ? "Tocca la matita (o tieni premuto) per rinominare, cambiare le immagini o eliminare. Fino a " + Walls.MAX + " sfondi personali."
                : "Tap the pencil (or hold) to rename, change the pictures or delete. Up to " + Walls.MAX + " custom wallpapers.", 16, true, Ui.REGULAR),
                Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(14), 0, 0));
        addRow(col, wallBox);
        if (wcust == 0 && wsel > 3) hs.post(() -> hs.scrollTo(Math.max(0, walls.getChildAt(wsel).getLeft() - dp(40)), 0));

        // lingua: pulsante con la scelta attuale, l'elenco si apre in un popup
        String cur = prefs.language();
        String[] codes = new String[L.CODES.length + 1];
        String[] names = new String[L.CODES.length + 1];
        codes[0] = L.AUTO;
        names[0] = L.s(R.string.lang_auto) + " · " + L.nameOf(L.resolve(L.AUTO));
        int langSel = L.AUTO.equals(cur) ? 0 : -1;
        for (int i = 0; i < L.CODES.length; i++) {
            codes[i + 1] = L.CODES[i];
            names[i + 1] = L.NAMES[i];
            if (L.CODES[i].equals(cur)) langSel = i + 1;
        }
        final int ls = langSel;
        addRow(col, row(it ? "Lingua" : "Language", "",
                button((ls >= 0 ? names[ls] : cur) + "  ›", BT_GLASS, v ->
                        Confirm.pick(this, gt, it ? "Lingua" : "Language", "", names, ls, L.s(R.string.btn_cancel),
                                i -> setLang(codes[i])))));
    }

    private static String rotationSubtitle(Context c, boolean it) {
        int n = WallRotation.chosen(c).size();
        return it ? "Tocca gli sfondi da far ruotare · " + n + (n == 1 ? " scelto" : " scelti")
                : "Tap the wallpapers to rotate · " + n + " selected";
    }

    /** spunta in alto a sinistra di una miniatura (a destra c'è la matita degli sfondi personali) */
    private TextView rotationCheck(Context c, android.widget.FrameLayout thumb, boolean on) {
        TextView t = Ui.text(c, "", 20, WHITE, Ui.MEDIUM);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        android.widget.FrameLayout.LayoutParams p = new android.widget.FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP | Gravity.START);
        p.topMargin = p.leftMargin = dp(6);
        thumb.addView(t, p);
        paintCheck(thumb, t, on);
        return t;
    }

    private void paintCheck(android.widget.FrameLayout thumb, TextView check, boolean on) {
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(on ? BLUE : 0x99000000);
        dot.setStroke(dp(2), 0xFFFFFFFF);
        check.setBackground(dot);
        check.setText(on ? "✓" : "");
        android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
        ring.setCornerRadius(dp(17));
        ring.setStroke(dp(on ? 4 : 1), on ? 0xFFFFFFFF : 0x59FFFFFF);
        thumb.setForeground(ring);
    }

    /** spunta o toglie uno sfondo senza ricostruire la pagina (lo scorrimento resta dov'è) */
    private void toggleRotation(Context c, int value, android.widget.FrameLayout thumb, TextView name, TextView check,
                                TextView subtitle, boolean it) {
        WallRotation.toggle(c, value);
        boolean on = WallRotation.chosen(c).contains(value);
        paintCheck(thumb, check, on);
        name.setTypeface(on ? Ui.MEDIUM : Ui.REGULAR);
        subtitle.setText(rotationSubtitle(c, it));
    }

    /** ricostruisce la pagina tornando allo stesso punto */
    private void rebuildKeepingScroll(View from) {
        android.view.ViewParent p = from.getParent();
        while (p != null && !(p instanceof ScrollView)) p = p.getParent();
        final int y = p == null ? 0 : ((ScrollView) p).getScrollY();
        showSection(section);
        for (int i = 0; i < content.getChildCount(); i++) {
            View v = content.getChildAt(i);
            if (v instanceof ScrollView) v.post(() -> v.scrollTo(0, y));
        }
    }

    /** Miniatura di uno sfondo: versione giorno e versione notte tagliate in diagonale, angoli arrotondati. */
    private static final class SplitThumb extends View {
        private final android.graphics.Bitmap day, night;
        private final float radius;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG | android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint line = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path clip = new android.graphics.Path(), nightPart = new android.graphics.Path();
        private final android.graphics.Rect src = new android.graphics.Rect();
        private final android.graphics.RectF dst = new android.graphics.RectF();

        SplitThumb(Context c, int dayRes, int nightRes, float radius) {
            this(c, thumb(c, dayRes), thumb(c, nightRes), radius);
        }

        /** 24/11/2026: anche con le immagini già pronte (sfondi personali, ui/Walls) */
        SplitThumb(Context c, android.graphics.Bitmap dayBm, android.graphics.Bitmap nightBm, float radius) {
            super(c);
            this.radius = radius;
            day = dayBm;
            night = nightBm;
            line.setColor(0xCCFFFFFF);
            line.setStrokeWidth(Math.max(1f, radius / 7f));
        }

        /** Sfondo ridotto in memoria (le immagini sono 1920×720: basta un ottavo). */
        private static final java.util.HashMap<Integer, android.graphics.Bitmap> CACHE = new java.util.HashMap<>();

        private static android.graphics.Bitmap thumb(Context c, int res) {
            android.graphics.Bitmap hit = CACHE.get(res);
            if (hit != null) return hit;
            try {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = 4;
                android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeResource(c.getResources(), res, o);
                if (bm != null) CACHE.put(res, bm);
                return bm;
            } catch (Throwable e) {
                return null;
            }
        }

        private void drawCrop(android.graphics.Canvas cv, android.graphics.Bitmap b, int w, int h) {
            if (b == null) return;
            float s = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
            int sw = Math.round(w / s), sh = Math.round(h / s);
            int sx = (b.getWidth() - sw) / 2, sy = (b.getHeight() - sh) / 2;
            src.set(sx, sy, sx + sw, sy + sh);
            dst.set(0, 0, w, h);
            cv.drawBitmap(b, src, dst, paint);
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            clip.reset();
            clip.addRoundRect(new android.graphics.RectF(0, 0, w, h), radius, radius, android.graphics.Path.Direction.CW);
            cv.save();
            cv.clipPath(clip);
            cv.drawColor(0xFF000000);
            drawCrop(cv, day, w, h);
            // la notte occupa il triangolo in basso a destra: taglio da (60% in alto) a (40% in basso)
            float top = w * 0.62f, bottom = w * 0.38f;
            nightPart.reset();
            nightPart.moveTo(top, 0);
            nightPart.lineTo(w, 0);
            nightPart.lineTo(w, h);
            nightPart.lineTo(bottom, h);
            nightPart.close();
            cv.save();
            cv.clipPath(nightPart);
            drawCrop(cv, night, w, h);
            cv.restore();
            cv.drawLine(top, 0, bottom, h, line);
            cv.restore();
        }
    }

    /** Cambia lingua solo se è davvero un'altra: il launcher riapplica la lingua e ricostruisce l'interfaccia. */
    private void setLang(String code) {
        if (!code.equals(prefs.language())) {
            prefs.setLanguage(code);
            host.languageChanged();
        }
    }

    /** Sistema › "Avvio e home": home predefinita, avvio sicuro, altri launcher, Home dopo l'accensione, home originale MG. */
    private void buildLaunch(Context c, LinearLayout col) {
        addLabel(col, "Home", true);
        // home predefinita (la modalità officina ha la sua sotto-pagina, ma qui si vede se è attiva)
        Context app = c.getApplicationContext();
        boolean officina = com.mg4.launcher.svc.HomeMode.officina(app);
        String homeSub;
        if (officina) homeSub = L.f(R.string.officina_until_sub, com.mg4.launcher.svc.HomeMode.officinaDate(app));
        else if (com.mg4.launcher.svc.HomeMode.enabled(app)) homeSub = L.s(R.string.home_default_sub);
        else homeSub = L.s(R.string.home_default_off_sub);
        addRow(col, row(L.s(R.string.home_default_title), homeSub, toggle(com.mg4.launcher.svc.HomeMode.enabled(app), on -> {
            if (on) {
                com.mg4.launcher.svc.HomeMode.setEnabled(app, true);
                showSection(section);
            } else {
                Confirm.show(this, gt, L.s(R.string.confirm_home_off_title), L.s(R.string.confirm_home_off_msg),
                        L.s(R.string.btn_cancel), L.s(R.string.btn_turn_off), () -> com.mg4.launcher.svc.HomeMode.setEnabled(app, false));
                showSection(section);   // finché non si conferma l'interruttore resta acceso
            }
        })));
        // 0.9.6: avvio sicuro (la schermata della home MG si disattiva, come fa MG4Dash) e avviso altri launcher
        if (com.mg4.launcher.svc.HomeLock.mgExists(app)) {
            String safeSub = com.mg4.launcher.svc.CrashGuard.tripped(app) ? L.s(R.string.set_safe_start_tripped)
                    : L.s(R.string.set_safe_start_sub);
            addRow(col, row(L.s(R.string.set_safe_start), safeSub, toggle(com.mg4.launcher.svc.HomeLock.option(app), on -> {
                if (on) com.mg4.launcher.svc.CrashGuard.reset(app);
                com.mg4.launcher.svc.HomeLock.setOption(app, on);
                postDelayed(() -> showSection(section), 400);
            })));
        }
        java.util.List<String> others = com.mg4.launcher.svc.HomeLock.otherLaunchers(app);
        if (!others.isEmpty()) {
            TextView warn = Ui.text(c, "⚠", 30, 0xFFFFB020, Ui.MEDIUM);
            addRow(col, row(L.s(R.string.set_other_launchers), L.f(R.string.set_other_launchers_sub, android.text.TextUtils.join(", ", others)),
                    warn));
        }

        // app originali (apri la home MG per verifiche/officina)
        addLabel(col, L.s(R.string.set_original_label), true);
        addRow(col, row(L.s(R.string.set_open_original), L.s(R.string.set_original_sub),
                button(L.s(R.string.btn_open), BT_GLASS, v -> host.openOriginalHome())));
    }

    /** Sistema › "Modalità officina": per lasciare l'auto in assistenza torna la home MG per qualche giorno. */
    private void buildOfficina(Context c, LinearLayout col) {
        Context app = c.getApplicationContext();
        boolean officina = com.mg4.launcher.svc.HomeMode.officina(app);
        LinearLayout oc = Ui.row(c);
        if (officina) {
            oc.addView(button(L.s(R.string.btn_deactivate), BT_GLASS, v -> {
                com.mg4.launcher.svc.HomeMode.end(app, "annullata");
                showSection(section);
            }));
        } else {
            int[] days = {1, 3, 7};
            String[] names = {L.s(R.string.days_1), L.s(R.string.days_3), L.s(R.string.days_7)};
            int dsel = officinaDays == 1 ? 0 : officinaDays == 7 ? 2 : 1;
            oc.addView(seg(names, dsel, -1, i -> {
                officinaDays = days[i];
                showSection(section);
            }));
            TextView act = button(L.s(R.string.btn_activate), BT_BLUE, v -> {
                String until = new java.text.SimpleDateFormat("dd/MM", java.util.Locale.ITALY)
                        .format(new java.util.Date(System.currentTimeMillis() + officinaDays * 24L * 3600_000L));
                Confirm.show(this, gt, L.s(R.string.confirm_officina_title), L.f(R.string.confirm_officina_msg, until),
                        L.s(R.string.btn_cancel), L.s(R.string.btn_activate), () -> com.mg4.launcher.svc.HomeMode.startOfficina(app, officinaDays));
            });
            oc.addView(act, Ui.margins(Ui.lp(-2, dp(62)), dp(16), 0, 0, 0));
        }
        addRow(col, row(L.s(R.string.officina_title), officina
                ? L.f(R.string.officina_until_sub, com.mg4.launcher.svc.HomeMode.officinaDate(app)) : L.s(R.string.officina_sub), oc));
    }

    // =========================================================================================
    // Bluetooth (20/11/2026, richiesta dell'utente): la schermata Bluetooth del launcher (BtDevicesView, chat D)
    // aperta dalle impostazioni, al posto dei pannelli; la freccia indietro torna alle impostazioni.
    // =========================================================================================

    /** Telefoni abbinati (BtDevicesView della chat D) dentro il pannello di destra. */
    private View btSection(Context c) {
        com.mg4.launcher.svc.Diag.put("impostazioni.bluetooth", "sezione aperta");
        return new BtDevicesView(c, gt, this, () -> { }, () -> {
            Intent pair = pairingIntent(c);
            try {
                if (pair != null) c.startActivity(pair.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                else Confirm.toast(this, gt, L.it() ? "Abbinamento dell'MG non trovato" : "MG pairing screen not found");
            } catch (Throwable e) {
                com.mg4.launcher.svc.Diag.error("impostazioni.bluetooth", e.toString());
            }
        }, true);
    }

    /** abbinamento di un telefono nuovo: Telefono dell'auto (btcall) o, se manca, le impostazioni Bluetooth di Android */
    private static Intent pairingIntent(Context c) {
        android.content.pm.PackageManager pm = c.getPackageManager();
        Intent[] candidates = {
                new Intent().setClassName("com.saicmotor.hmi.btcall", "com.saicmotor.hmi.btcall.BtCallActivity"),
                new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)};
        for (Intent i : candidates) {
            try {
                if (pm.resolveActivity(i, 0) != null) return i;
            } catch (Throwable ignored) {
                // si prova il prossimo
            }
        }
        return null;
    }

    /** pagina «Bluetooth» (si vede solo se la si apre da openAt): un pulsante per la schermata Bluetooth */

    // ---- Wi-Fi (22/11/2026) -------------------------------------------------------------------

    /** reti mostrate ora (per il tocco sulle righe) e contenitore dell'elenco */
    private LinearLayout wifiListBox;
    private TextView wifiNowSub;

    /** "Wi-Fi": a sinistra interruttore e reti disponibili, a destra le opzioni (spostate da Sistema). */
    private void buildWifi(Context c, LinearLayout col) {
        boolean it = L.it();
        LinearLayout two = Ui.row(c);
        two.setGravity(Gravity.TOP);
        LinearLayout left = Ui.column(c), right = Ui.column(c);
        two.addView(left, Ui.lpWeight(0, -2, 1.15f));
        two.addView(right, Ui.margins(Ui.lpWeight(0, -2, 1), dp(40), 0, 0, 0));
        col.addView(two, new LinearLayout.LayoutParams(-1, -2));

        final android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) c.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
        boolean wifiOn = wm != null && wm.isWifiEnabled();
        String now = com.mg4.launcher.svc.WifiList.connectedSummary(c, it);
        LinearLayout sw = row("Wi-Fi", wifiOn ? (now.isEmpty() ? (it ? "Acceso, non collegato" : "On, not connected")
                        : (it ? "Collegato a " : "Connected to ") + now) : (it ? "Spento" : "Off"),
                toggle(wifiOn, v -> {
                    try {
                        if (wm != null) wm.setWifiEnabled(v);
                    } catch (Throwable ignored) {
                    }
                    postDelayed(() -> { if (section == SEC_NET && netTab == 1 && sub == SUB_NONE) showSection(SEC_NET); }, v ? 3000 : 800);
                }));
        wifiNowSub = (TextView) ((LinearLayout) sw.getChildAt(0)).getChildAt(1);
        addRow(left, sw);

        LinearLayout hd = Ui.row(c);
        hd.setGravity(Gravity.CENTER_VERTICAL);
        TextView lb = text((it ? "Reti disponibili" : "Available networks").toUpperCase(L.locale()), 15, true, Ui.MEDIUM);
        lb.setLetterSpacing(1.4f / 15f);
        hd.addView(lb, Ui.lpWeight(0, -2, 1));
        final TextView again = button(it ? "Cerca di nuovo" : "Search again", BT_GLASS, null);
        hd.addView(again, Ui.lp(-2, dp(56)));
        left.addView(hd, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(10), 0, dp(10)));
        wifiListBox = Ui.column(c);
        left.addView(wifiListBox, new LinearLayout.LayoutParams(-1, -2));
        if (!wifiOn) {
            wifiListBox.addView(text(it ? "Accendi il Wi-Fi per vedere le reti" : "Turn on Wi-Fi to see networks", 18, true, Ui.REGULAR));
            again.setEnabled(false);
            again.setAlpha(0.4f);
        } else {
            again.setOnClickListener(v -> wifiScan(again, it));
            wifiScan(again, it);
        }

        addLabel(right, it ? "Opzioni" : "Options", true);
        // 1.0.1.104: collegamento immediato a una rete Wi-Fi salvata (hotspot del telefono, casa…)
        final TextView wq = button(it ? "Collega" : "Connect", BT_BLUE, null);
        wq.setOnClickListener(v -> {
            wq.setEnabled(false);
            com.mg4.launcher.svc.WifiQuick.connect(getContext(), (txt, done, ok) -> {
                wq.setText(txt);
                if (done) {
                    wq.setEnabled(true);
                    wq.postDelayed(() -> { if (wq.isEnabled()) wq.setText(it ? "Collega" : "Connect"); }, 6000);
                }
            });
        });
        addRow(right, row(it ? "Collega al Wi-Fi conosciuto" : "Connect to a known Wi-Fi",
                it ? "Cerca subito le reti salvate (hotspot del telefono, casa…) e si collega alla più forte"
                        : "Scans now for saved networks (phone hotspot, home…) and joins the strongest",
                wq));
        // 18/11/2026: ricerca automatica per 2 minuti dopo l'accensione (vale dal prossimo avvio)
        addRow(right, row(it ? "Ricerca Wi-Fi automatica" : "Automatic Wi-Fi search",
                it ? "Per 2 minuti dopo l’accensione cerca e collega le reti salvate"
                        : "For 2 minutes after start-up it looks for and joins saved networks",
                toggle(prefs.wifiAutoSearch(), prefs::setWifiAutoSearch)));
        addRow(right, row(it ? "Wi-Fi prima del 4G" : "Wi-Fi before 4G",
                it ? "Se il Wi-Fi ha Internet il launcher usa quello, altrimenti il 4G"
                        : "If the Wi-Fi has Internet the launcher uses it, otherwise 4G",
                toggle(prefs.wifiFirst(), on -> { prefs.setWifiFirst(on); com.mg4.launcher.svc.NetPriority.changed(); })));
        // 24/11/2026 (utente, idea 1): spostata qui da Sistema
        addLabel(right, it ? "SIM dell'auto" : "Car SIM", true);
        // 1.0.1.108: SIM della T-Box: operatore agganciato e traffico del piano dati MG
        final TextView simBtn = button(it ? "Aggiorna" : "Refresh", BT_GLASS, null);
        LinearLayout simRow = row(it ? "SIM dell'auto" : "Car SIM", simText(it), simBtn);
        final TextView simSub = (TextView) ((LinearLayout) simRow.getChildAt(0)).getChildAt(1);
        simBtn.setOnClickListener(v -> {
            simBtn.setEnabled(false);
            simBtn.setText(it ? "Chiedo al server MG…" : "Asking MG server…");
            com.mg4.launcher.svc.NetPriority.refreshPlan(getContext(), () -> {
                simBtn.setEnabled(true);
                simBtn.setText(it ? "Aggiorna" : "Refresh");
                simSub.setText(simText(it));
            });
        });
        addRow(right, simRow);
    }

    /** cerca le reti e ridisegna l'elenco (subito con l'ultima ricerca, poi con quella nuova) */
    private void wifiScan(TextView again, boolean it) {
        final LinearLayout box = wifiListBox;
        again.setEnabled(false);
        again.setText(it ? "Cerco…" : "Searching…");
        final int[] calls = {0};
        com.mg4.launcher.svc.WifiList.list(getContext(), true, nets -> {
            if (box != wifiListBox || !box.isAttachedToWindow() && calls[0] > 0) return;
            calls[0]++;
            fillWifiList(box, nets, it);
            if (calls[0] >= 2) {
                again.setEnabled(true);
                again.setText(it ? "Cerca di nuovo" : "Search again");
            }
        });
    }

    private void fillWifiList(LinearLayout box, java.util.List<com.mg4.launcher.svc.WifiList.Net> nets, boolean it) {
        Context c = getContext();
        box.removeAllViews();
        if (nets.isEmpty()) {
            box.addView(text(it ? "Nessuna rete trovata" : "No networks found", 18, true, Ui.REGULAR));
            return;
        }
        for (com.mg4.launcher.svc.WifiList.Net n : nets) {
            LinearLayout r = Ui.row(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(18), 0, dp(18), 0);
            r.setBackground(n.connected ? NewHomeView.chipBg(0x593E7BFA, dp(16), 0x9978AAFF, dp(1)) : fill(ROW_D, ROW_N, 16));
            r.addView(new SignalBars(c, n.bars), Ui.margins(Ui.lp(dp(30), dp(22)), 0, 0, dp(18), 0));
            r.addView(Ui.oneLine(text(n.ssid, 21, false, Ui.REGULAR)), Ui.lp(-2, -2));
            String tag = n.connected ? (it ? "Collegata" : "Connected") : n.saved ? (it ? "Salvata" : "Saved")
                    : n.open() ? (it ? "Aperta" : "Open") : "";
            if (!tag.isEmpty()) {
                TextView tg = Ui.text(c, tag, 14, 0xFFDFE8FF, Ui.REGULAR);
                tg.setPadding(dp(10), dp(3), dp(10), dp(3));
                tg.setBackground(Ui.round(0x29FFFFFF, dp(10)));
                r.addView(tg, Ui.margins(Ui.lp(-2, -2), dp(12), 0, 0, 0));
            }
            r.addView(new View(c), Ui.lpWeight(0, 1, 1));
            if (!n.open()) r.addView(icon(R.drawable.ic_lock_closed, 20, true), Ui.margins(Ui.lp(dp(20), dp(20)), 0, 0, dp(16), 0));
            r.addView(text(n.connected ? "✓" : "›", n.connected ? 24 : 28, !n.connected, Ui.REGULAR));
            r.setClickable(true);
            r.setOnClickListener(v -> wifiTap(n, it));
            if (n.saved) r.setOnLongClickListener(v -> { wifiForget(n, it); return true; });
            box.addView(r, Ui.margins(new LinearLayout.LayoutParams(-1, dp(58)), 0, 0, 0, dp(6)));
        }
    }

    private void wifiTap(com.mg4.launcher.svc.WifiList.Net n, boolean it) {
        if (n.connected) return;
        if ("EAP".equals(n.security)) {
            Confirm.show(this, gt, n.ssid, it ? "Le reti aziendali (con nome utente) non si collegano da qui"
                    : "Enterprise networks (with user name) can't be joined from here", null, "OK", null);
            return;
        }
        if (n.saved || n.open()) {
            wifiConnect(n, null, it);
            return;
        }
        Confirm.input(this, gt, n.ssid, it ? "Scrivi la password della rete" : "Type the network password", "",
                it ? "Password" : "Password", L.s(R.string.btn_cancel), it ? "Collega" : "Connect", true, pw -> {
                    if (pw == null || pw.length() < ("WEP".equals(n.security) ? 5 : 8)) {
                        Confirm.show(this, gt, n.ssid, it ? "Password troppo corta" : "Password too short", null, "OK", null);
                        return;
                    }
                    wifiConnect(n, pw, it);
                });
    }

    private void wifiConnect(com.mg4.launcher.svc.WifiList.Net n, String pw, boolean it) {
        if (wifiNowSub != null) wifiNowSub.setText((it ? "Collego a " : "Connecting to ") + n.ssid + "…");
        com.mg4.launcher.svc.WifiList.connect(getContext(), n, pw, it, (ok, msg) -> {
            if (section != SEC_NET || netTab != 1 || sub != SUB_NONE) return;
            showSection(SEC_NET);
            if (!ok) Confirm.show(this, gt, n.ssid, msg, null, "OK", null);
        });
    }

    private void wifiForget(com.mg4.launcher.svc.WifiList.Net n, boolean it) {
        Confirm.show(this, gt, n.ssid, it ? "Dimenticare questa rete? Per ricollegarti servirà di nuovo la password"
                        : "Forget this network? You'll need the password again to reconnect",
                L.s(R.string.btn_cancel), it ? "Dimentica" : "Forget", () -> {
                    com.mg4.launcher.svc.WifiList.forget(getContext(), n);
                    showSection(SEC_NET);
                });
    }

    /** tacche del segnale Wi-Fi (0-4) */
    private static final class SignalBars extends View {
        private final int bars;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        SignalBars(Context c, int bars) {
            super(c);
            this.bars = bars;
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            float w = getWidth(), h = getHeight(), bw = w / 6f, gap = (w - 4 * bw) / 3f, rr = bw / 2.5f;
            for (int k = 0; k < 4; k++) {
                float bh = h * (0.3f + 0.7f * k / 3f), x = k * (bw + gap);
                p.setColor(k < bars ? 0xFFFFFFFF : 0x40FFFFFF);
                cv.drawRoundRect(x, h - bh, x + bw, h, rr, rr, p);
            }
        }
    }

    /**
     * "Sistema": aggiornamenti e avanzate (sotto-pagine, disinstalla). 29/11/2026 (l'utente): la riga degli aggiornamenti
     * ha un tasto solo, «Cerca ora» di vetro oppure «Installa <versione>» blu quando c'è una versione nuova; sotto il
     * nome la frase di stato con l'ora dell'ultimo controllo e, mentre scarica, una barra che si riempie.
     */
    private void buildSystem(Context c, LinearLayout col) {
        Updater up = host.updater();
        addLabel(col, L.s(R.string.set_updates), true);
        FrameLayout btn = new FrameLayout(c);
        updInstallBtn = button("", BT_BLUE, v -> {
            if (lastRelease != null && !up.isBusy()) up.install(lastRelease, prefs.githubToken());
        });
        btn.addView(updInstallBtn, new LayoutParams(-2, dp(62), Gravity.CENTER_VERTICAL | Gravity.RIGHT));
        updCheckBtn = button(L.s(R.string.btn_check), BT_GLASS, v -> {
            if (!up.isBusy()) up.check(prefs.updateRepo(), prefs.githubToken());
        });
        btn.addView(updCheckBtn, new LayoutParams(-2, dp(62), Gravity.CENTER_VERTICAL | Gravity.RIGHT));
        LinearLayout ur = row("Rivela MG4 Launcher " + up.currentVersion(), "", btn);
        LinearLayout tx = (LinearLayout) ur.getChildAt(0);
        updSub = (TextView) tx.getChildAt(1);
        // barra: binario chiaro e riempimento blu che cresce da sinistra (scala orizzontale, niente misure da calcolare)
        FrameLayout bar = new FrameLayout(c);
        bar.setBackground(Ui.round(0x2EFFFFFF, dp(3)));
        updBarFill = new View(c);
        updBarFill.setBackground(Ui.round(BLUE, dp(3)));
        updBarFill.setPivotX(0);
        bar.addView(updBarFill, new LayoutParams(-1, -1));
        tx.addView(bar, Ui.margins(new LinearLayout.LayoutParams(-1, dp(6)), 0, dp(10), 0, 0));
        updBar = bar;
        addRow(col, ur);

        boolean it = L.it();
        // 21/11/2026 (utente): di serie gli aggiornamenti si cercano e scaricano solo in Wi-Fi (circa 12 MB)
        addRow(col, row(it ? "Aggiornamenti anche con i dati dell'auto" : "Updates also over the car's data",
                it ? "Di serie solo in Wi-Fi. Acceso: cerca e scarica anche con la SIM dell'auto (circa 12 MB a versione)"
                        : "By default Wi-Fi only. On: checks and downloads over the car's SIM too (about 12 MB per version)",
                toggle(prefs.updatesOnMobile(), prefs::setUpdatesOnMobile)));
        // 24/11/2026 (utente, idea 1): Sistema in gruppi — Aggiornamenti, Clima, Video in auto, Voce, Avanzate e
        // Disinstalla a parte. Barra del volume → Radio e media, SIM dell'auto → Bluetooth e rete, Memoria interna → Diagnostica

        // 22/11/2026: «Collega al Wi-Fi conosciuto», «Ricerca Wi-Fi automatica» e «Wi-Fi prima del 4G» sono in Impostazioni › Wi-Fi
        addLabel(col, it ? "Clima" : "Climate", true);
        addRow(col, row(it ? "Silenzio con il clima da remoto" : "Silence during remote climate",
                it ? "Se accendi clima o riscaldamento dall'app MG l'audio resta in pausa finché non usi l'auto"
                        : "When climate or heating is started from the MG app, audio stays paused until you use the car",
                toggle(prefs.remoteQuiet(), prefs::setRemoteQuiet)));
        addRow(col, row(it ? "Ricircolo con l'AUTO" : "Recirculation with AUTO",
                it ? "Accendendo l'AUTO il ricircolo resta quello che hai scelto (interno o esterno) invece di passare ad automatico"
                        : "When AUTO is switched on, recirculation stays as you set it (inside or outside) instead of going to automatic",
                toggle(prefs.keepLoopOnAuto(), prefs::setKeepLoopOnAuto)));
        addLabel(col, it ? "Video in auto" : "Video in the car", true);
        addRow(col, row(it ? "Blocca i video in marcia" : "Block videos while driving",
                it ? "Le app video installate da fuori (SmartTube, NewPipe, VLC…) si coprono e vanno in pausa quando l'auto non è in P"
                        : "Video apps installed from outside (SmartTube, NewPipe, VLC…) are covered and paused when the car is not in P",
                toggle(prefs.videoBlock(), prefs::setVideoBlock)));
        addRow(col, row(it ? "Video solo con Wi-Fi" : "Videos on Wi-Fi only",
                it ? "Senza Wi-Fi le app video (Netflix, Prime Video, SmartTube…) restano in pausa: niente video sul 4G"
                        : "Without Wi-Fi video apps (Netflix, Prime Video, SmartTube…) stay paused: no video on 4G",
                toggle(prefs.videoWifiOnly(), prefs::setVideoWifiOnly)));
        addRow(col, row(it ? "App video a schermo intero" : "Video apps full screen",
                it ? "Nasconde le barre dell'auto nelle app video installate" : "Hides the car's bars in installed video apps",
                toggle(prefs.videoFullscreen(), prefs::setVideoFullscreen)));
        // assistente vocale: parola di attivazione (svc/VoceParola)
        addLabel(col, it ? "Voce" : "Voice", true);
        addRow(col, row("Ciao MG", com.mg4.launcher.svc.VoceParola.stato(it),
                toggle(com.mg4.launcher.svc.VoceParola.on(c), on -> com.mg4.launcher.svc.VoceParola.setOn(c, on))));
        addRow(col, row(it ? "Tasto voce del volante" : "Steering wheel voice key", com.mg4.launcher.svc.VoceTasto.stato(it, com.mg4.launcher.svc.VoceTasto.modo(c)), seg(com.mg4.launcher.svc.VoceTasto.nomi(it), com.mg4.launcher.svc.VoceTasto.modo(c), -1, i -> { com.mg4.launcher.svc.VoceTasto.setModo(c, i); showSection(section); })));   // chat C 23/11 (svc/VoceTasto)
        addRow(col, subRow(SUB_VOCE, it ? "Cosa puoi dire a Rivela: clima, sedili, volume, telefono…" : "What you can say to Rivela: climate, seats, volume, phone…"));   // chat C 23/11 (svc/VoceGuida)
        // 24/11/2026 (utente): ABRP spostato qui da sezione a sé
        addLabel(col, it ? "Viaggio" : "Trip", true);
        addRow(col, subRow(SUB_ABRP, com.mg4.launcher.svc.Abrp.hasCredentials(c.getApplicationContext())
                ? (it ? "Dati in diretta ad A Better Route Planner" : "Live data to A Better Route Planner")
                : (it ? "Dati in diretta al pianificatore di viaggio (da collegare)" : "Live data to the route planner (not linked)")));
        // 26/11/2026 (chat N): impostazioni, registri e log su chiavetta USB, e ritorno (svc/UsbBackup)
        addLabel(col, L.s(R.string.backup_title), true);
        // 14/12/2026 (chat E, tester BarbyMax): dove stanno consumi, ricariche, viaggi, gomme e tagliandi
        LinearLayout whereRow = row(L.s(R.string.data_where_row), L.f(R.string.data_where_sub, "…", dataLastText(c), com.mg4.launcher.svc.DocsFile.DIR.getAbsolutePath()), spacer0(c));   // prima new View(c): senza misure prendeva tutta la riga e il testo restava a larghezza zero (riquadro vuoto)
        TextView whereSub = (TextView) ((ViewGroup) whereRow.getChildAt(0)).getChildAt(1);
        whereSub.setSingleLine(false);
        addRow(col, whereRow);
        Context whereApp = c.getApplicationContext();
        new Thread(() -> {
            long[] info = com.mg4.launcher.svc.UsbBackup.docsInfo();
            String size = info[1] < 1024 * 1024 ? Math.max(1, info[1] / 1024) + " kB"
                    : String.format(java.util.Locale.ROOT, "%.1f MB", info[1] / 1048576.0);
            String txt = L.f(R.string.data_where_sub, info[0] + (it ? " file · " : info[0] == 1 ? " file · " : " files · ") + size, dataLastText(whereApp),
                    com.mg4.launcher.svc.DocsFile.DIR.getAbsolutePath());
            main.post(() -> { if (whereSub.isAttachedToWindow()) whereSub.setText(txt); });
        }, "mg4-dati").start();
        LinearLayout bb = Ui.row(c);
        TextView bkSave = button(L.s(R.string.btn_backup_save), BT_BLUE, null);
        bb.addView(bkSave, Ui.margins(Ui.lp(-2, dp(62)), 0, 0, dp(16), 0));
        TextView bkRestore = button(L.s(R.string.btn_backup_restore), BT_GLASS, null);
        bb.addView(bkRestore);
        LinearLayout bkr = row(L.s(R.string.backup_row), L.s(R.string.backup_sub), bb);
        TextView bkSub = (TextView) ((ViewGroup) bkr.getChildAt(0)).getChildAt(1);
        bkSave.setOnClickListener(v -> backupSave(bkSave, bkRestore, bkSub));
        bkRestore.setOnClickListener(v -> backupPick(bkSave, bkRestore, bkSub));
        addRow(col, bkr);
        addLabel(col, it ? "Avanzate" : "Advanced", true);
        addRow(col, subRow(SUB_LAUNCH, it ? "Home predefinita, avvio sicuro, home originale MG"
                : "Default home, safe start, original MG home"));
        Context app = c.getApplicationContext();
        String offSub = com.mg4.launcher.svc.HomeMode.officina(app)
                ? L.f(R.string.officina_until_sub, com.mg4.launcher.svc.HomeMode.officinaDate(app))
                : it ? "Per lasciare l'auto in assistenza: torna la home MG per qualche giorno"
                : "To leave the car at the dealer: the MG home comes back for a few days";
        addRow(col, subRow(SUB_OFFICINA, offSub));
        addRow(col, subRow(SUB_DIAG, it ? "Invio log, salva su USB, memoria interna, stato dei servizi auto"
                : "Log upload, save to USB, internal storage, car services status"));
        String obdName = com.mg4.launcher.svc.Obd.deviceName(app);
        addRow(col, subRow(SUB_OBD, obdName.isEmpty() ? (it ? "Dongle Bluetooth per leggere la salute della batteria"
                : "Bluetooth dongle to read the battery health") : obdName + (it ? " · salute della batteria" : " · battery health")));
        addRow(col, subRow(SUB_GPS, it ? "Altitudine, satelliti, precisione, posizione e velocità"
                : "Altitude, satellites, accuracy, position and speed"));
        addRow(col, subRow(SUB_CREDITS, it ? "Modello 3D dell'auto e licenze" : "Car 3D model and licences"));
        // 0.8.6-beta: disinstallazione dall'auto (rimette la home MG e toglie il launcher; lo spiega la conferma).
        // 24/11/2026: in un gruppo a parte, staccato dalle sotto-pagine (non si tocca per sbaglio)
        addLabel(col, it ? "Disinstalla" : "Uninstall", true);
        ((LinearLayout.LayoutParams) col.getChildAt(col.getChildCount() - 1).getLayoutParams()).topMargin = dp(40);
        addRow(col, row(L.s(R.string.uninstall_title), "", button(L.s(R.string.btn_uninstall), BT_RED, v -> askUninstall())));

        refreshUpdateViews(up.isBusy());
    }

    /** Scritta del tasto del tester: il nome (al massimo 14 caratteri, poi «…») o «Nome del tester». */
    private String testerLabel(boolean it) {
        String n = prefs.testerName();
        if (n.isEmpty()) return (it ? "Nome del tester" : "Tester name") + "  ›";
        return (n.length() > 14 ? n.substring(0, 13).trim() + "…" : n) + "  ›";
    }

    /** Campo per scrivere il nome del tester (vuoto: nessun nome nei log). */
    private void askTesterName(boolean it) {
        Confirm.input(this, gt, it ? "Nome del tester" : "Tester name",
                it ? "Si scrive in cima a ogni log inviato, così si sa chi lo manda. Vuoto: nessun nome."
                        : "Written at the top of every log sent, so we know who sends it. Empty: no name.",
                prefs.testerName(), it ? "Nome" : "Name", L.s(R.string.btn_cancel), L.s(R.string.btn_ok), true, txt -> {
                    prefs.setTesterName(txt);
                    String n = prefs.testerName();
                    Diag.put("tester.nome", n.isEmpty() ? "(vuoto)" : n);
                    showSection(section);
                });
    }

    /** Riga con la freccia che apre una sotto-pagina di Sistema (tutta la riga si tocca). */
    private LinearLayout subRow(int which, String subText) {
        LinearLayout r = row(subName(which), subText, icon(R.drawable.ic_chev_right, 30, true));
        r.setBackground(press(r.getBackground(), 22));
        r.setClickable(true);
        r.setOnClickListener(v -> {
            sub = which;
            showSection(SEC_SYSTEM);
        });
        return r;
    }

    /** Sistema › "Diagnostica e log": invio log, salvataggio su USB e valori letti dai servizi dell'auto. */
    private void buildDiag(Context c) {
        // 24/11/2026 (utente, idea 1): spostata qui da Sistema; usura della memoria interna dichiarata dalla memoria stessa
        boolean itm = L.it();
        addLabel(content, itm ? "Unità" : "Unit", true);
        addRow(content, row(itm ? "Memoria interna" : "Internal storage", com.mg4.launcher.svc.StorageHealth.summary(itm), spacer0(c)));
        if (com.mg4.launcher.svc.AnonReport.available()) {
            // 03/12/2026 (Chat N): build pubblico, al posto dei log automatici (che lì non hanno un canale):
            // rapporti anonimi, spenti di serie, con la spiegazione di cosa si manda
            addRow(content, row(L.s(R.string.anon_title), L.s(R.string.anon_sub),
                    toggle(com.mg4.launcher.svc.AnonReport.enabled(c), on -> {
                        com.mg4.launcher.svc.AnonReport.setEnabled(c, on);
                        showSection(section);   // spento, anche l'invio automatico si spegne
                    })));
        } else {
            LinearLayout lr = row(L.s(R.string.log_upload_on), "", toggle(host.logs().enabled(), on -> host.logs().setEnabled(on)));
            if (!LogUploader.configured()) lr.getChildAt(1).setEnabled(false);
            logUploadSub = (TextView) ((ViewGroup) lr.getChildAt(0)).getChildAt(1);
            addRow(content, lr);
        }
        if (com.mg4.launcher.svc.AnonReport.available()) {
            // 04/12/2026 (Chat N, l'utente): build pubblico, «Segnala un problema» al posto di «Manda il log adesso»
            // (che lì non ha un canale); stessa riga, l'altezza della pagina non cambia
            buildProblemRow(c);
        } else {
            // invio a mano, anche con i log automatici spenti. 29/11/2026 (l'utente): prima la spunta compariva appena
            // premuto, anche se il log poi non partiva; ora il tasto aspetta la risposta di GitHub
            boolean itl = L.it();
            TextView sendBtn = button(L.s(R.string.log_send_now), BT_BLUE, null);
            sendBtn.setOnClickListener(v -> {
                sendBtn.setEnabled(false);
                sendBtn.setAlpha(0.45f);
                sendBtn.setText(L.s(R.string.log_sending));
                if (sendSub != null) sendSub.setText(L.s(R.string.log_sending_sub));
                LogUploader.sendNow((outcome, detail) -> showSendOutcome(sendBtn, outcome, detail));
            });
            // 14/12/2026 (Chat N, segnalazione di un tester «il tasto non funziona»): senza canale dei log (build senza token) il
            // tasto era spento ma identico a uno acceso, e il tocco non faceva niente; ora risponde «Non mandato» e dice perché
            // 27/11/2026 (l'utente): nome del tester accanto a «Invia adesso», nella stessa riga (la pagina non ha spazio per
            // una riga in più); facoltativo, vuoto di serie, finisce in cima a ogni log («Tester: …»)
            LinearLayout sendBtns = Ui.row(c);
            sendBtns.addView(button(testerLabel(itl), BT_GLASS, v -> askTesterName(itl)), Ui.margins(Ui.lp(-2, dp(62)), 0, 0, dp(12), 0));
            sendBtns.addView(sendBtn);
            LinearLayout sendRow = row(L.s(R.string.log_send_title), L.s(R.string.log_send_sub), sendBtns);
            sendSub = (TextView) ((ViewGroup) sendRow.getChildAt(0)).getChildAt(1);
            addRow(content, sendRow);
        }
        logSaveBtn = button(L.s(R.string.btn_save), BT_GLASS, v -> saveLog());
        LinearLayout sr = row(L.s(R.string.save_log), L.s(R.string.save_log_sub), logSaveBtn);
        logSaveSub = (TextView) ((ViewGroup) sr.getChildAt(0)).getChildAt(1);
        addRow(content, sr);
        addLabel(content, L.s(R.string.set_diag_title), true);
        // riquadro della diagnostica: testo a spaziatura fissa, riempito da refreshTick.
        // 03/12/2026 (l'utente): toccandolo si apre a tutto schermo; la selezione del testo è passata lì
        // (un testo selezionabile prende il primo tocco per sé e il tocco non aprirebbe niente)
        diagText = text("", 14, true, Typeface.MONOSPACE);
        diagText.setLineSpacing(0, 1.15f);
        int padH = dp(22), padV = dp(18);
        diagText.setPadding(padH, padV, padH, padV);
        diagText.setOnClickListener(v -> openDiagFull());
        ScrollView box = new ScrollView(c);
        box.setBackground(fill(ROW_D, ROW_N, 22));
        box.setVerticalScrollBarEnabled(false);
        box.setFillViewport(true);   // il testo occupa tutto il riquadro: si tocca anche sotto l'ultima riga
        box.addView(diagText);
        content.addView(box, Ui.lpWeight(-1, 0, 1));
    }

    /**
     * «Manda il rapporto» (build pubblico), come «Salva e invia i log diagnostici» di Rivela 360: il rapporto anonimo parte
     * subito se «Invia rapporti di diagnosi (anonimi)» è acceso; senza anteprima, senza nome, senza coda.
     */
    private void buildProblemRow(Context c) {
        TextView reportBtn = button(L.s(R.string.problem_btn), BT_BLUE, v -> sendReport((TextView) v));
        // 14/12/2026 (l'utente «come Rivela 360»): l'invio automatico (vale solo con il primo interruttore) sta nella stessa riga,
        // come la sonda notifiche nella riga «Salva»: la pagina non ha posto per una riga in più
        LinearLayout btns = Ui.row(c);
        btns.addView(Ui.oneLine(text(L.s(R.string.anon_auto_title), 17, true, Ui.REGULAR)), Ui.margins(Ui.lp(-2, -2), 0, 0, dp(12), 0));
        btns.addView(toggle(com.mg4.launcher.svc.AnonReport.autoEnabled(c), on -> {
            if (on && !com.mg4.launcher.svc.AnonReport.enabled(c)) com.mg4.launcher.svc.AnonReport.setEnabled(c, true);
            com.mg4.launcher.svc.AnonReport.setAuto(c, on);
            showSection(section);   // acceso, si accende anche il primo interruttore
        }), Ui.margins(Ui.lp(dp(88), dp(48)), 0, 0, dp(20), 0));
        btns.addView(reportBtn);
        LinearLayout r = row(L.s(R.string.problem_title), L.s(R.string.problem_sub), btns);
        sendSub = (TextView) ((ViewGroup) r.getChildAt(0)).getChildAt(1);
        addRow(content, r);
    }

    private void sendReport(TextView btn) {
        Context app = getContext().getApplicationContext();
        if (!com.mg4.launcher.svc.AnonReport.enabled(app)) {   // come Rivela 360: spento, niente parte
            if (sendSub != null) sendSub.setText(L.s(R.string.problem_off));
            return;
        }
        btn.setEnabled(false);
        btn.setAlpha(0.45f);
        btn.setText(L.s(R.string.log_sending));
        new Thread(() -> {
            int code;
            String err = "";
            try {
                code = com.mg4.launcher.svc.AnonReport.sendManual(app);
                if (code != 200 && code != 201 && code != 429) Diag.error("anon.manuale", "postino HTTP " + code);
            } catch (Exception e) {
                code = -1;
                err = Diag.netError(e);
                Diag.put("anon.manuale", "non mandato: " + err);
            }
            int result = code;
            String why = err;
            main.post(() -> showReportOutcome(btn, result, why));
        }, "mg4-rapporto-manuale").start();
    }

    private void showReportOutcome(TextView btn, int code, String err) {
        if (!btn.isAttachedToWindow()) return;   // pagina già chiusa
        btn.setAlpha(1f);
        String line;
        if (code == 200 || code == 201) {
            btn.setText(L.s(R.string.problem_sent_btn));
            line = L.f(R.string.problem_sent_at, new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(new java.util.Date()),
                    com.mg4.launcher.svc.AnonReport.code(getContext()));
        } else {
            btn.setText(L.s(R.string.log_not_sent_btn));
            line = code == 429 ? L.s(R.string.problem_limit) : L.f(R.string.problem_failed, code < 0 ? err : "HTTP " + code);
        }
        if (sendSub != null) sendSub.setText(line);
        btn.postDelayed(() -> {
            if (!btn.isAttachedToWindow()) return;
            btn.setEnabled(true);
            btn.setText(L.s(R.string.problem_btn));
        }, 5000);
    }

    /**
     * Log della diagnostica a tutto schermo (03/12/2026, l'utente): pannello di vetro grande quanto menu + contenuto,
     * titolo e tasto per tornare indietro, testo a 18 sp che scorre e si può selezionare. Si aggiorna con refreshTick;
     * si chiude col tasto, con «indietro» o cambiando pagina.
     */
    private void openDiagFull() {
        if (diagFull != null) return;
        Context c = getContext();
        diagFullTints = tints.size();
        LinearLayout col = glassColumn(c, 30, 22);
        LinearLayout head = Ui.row(c);
        head.addView(Ui.oneLine(text(L.s(R.string.set_diag_title), 34, false, Ui.MEDIUM)), Ui.lpWeight(0, -2, 1));
        head.addView(roundButton(R.drawable.ic_fullscreen_exit, L.s(R.string.close), v -> closeDiagFull()), Ui.lp(dp(72), dp(72)));
        col.addView(head, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, 0, 0, dp(8)));
        diagFullText = text("", 18, true, Typeface.MONOSPACE);
        diagFullText.setLineSpacing(0, 1.15f);
        diagFullText.setTextIsSelectable(true);
        diagFullText.setPadding(dp(24), dp(18), dp(24), dp(18));
        ScrollView box = new ScrollView(c);
        box.setBackground(fill(ROW_D, ROW_N, 22));
        box.setOverScrollMode(OVER_SCROLL_NEVER);
        box.setFillViewport(true);
        box.addView(diagFullText);
        col.addView(box, Ui.lpWeight(-1, 0, 1));
        LayoutParams area = new LayoutParams(-1, -1);
        area.setMargins(dp(SIDE_DP), dp(TOP_DP), dp(SIDE_DP), dp(BOTTOM_DP));
        addView(col, area);
        diagFull = col;
        panels.setVisibility(INVISIBLE);   // sotto il vetro non si vede la pagina
        // il fuoco resta dentro le impostazioni: «indietro» arriva a dispatchKeyEvent e chiude solo il log
        col.setFocusableInTouchMode(true);
        col.requestFocus();
        tick();
    }

    private void closeDiagFull() {
        if (diagFull == null) return;
        removeView(diagFull);
        diagFull = null;
        diagFullText = null;
        while (tints.size() > diagFullTints) tints.remove(tints.size() - 1);
        panels.setVisibility(VISIBLE);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (diagFull != null && e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_UP) closeDiagFull();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    /** Conferma e disinstallazione del launcher; se non riesce lo si dice. */
    private void askUninstall() {
        Confirm.show(this, gt, L.s(R.string.uninstall_title), L.s(R.string.uninstall_confirm),
                L.s(R.string.btn_cancel), L.s(R.string.btn_uninstall),
                () -> com.mg4.launcher.svc.SelfUninstall.run(getContext(), why -> post(() ->
                        Confirm.show(this, gt, L.s(R.string.uninstall_title), L.f(R.string.uninstall_failed, why),
                                L.s(R.string.btn_cancel), "OK", () -> { }))));
    }

    /** un salvataggio o un ripristino alla volta (anche se la pagina si riapre nel frattempo) */
    private static volatile boolean backupBusy;

    /** Tasti del salvataggio spenti mentre lavora, e testo sotto il titolo. */
    private static void backupState(View save, View restore, boolean busy) {
        for (View b : new View[]{save, restore}) {
            b.setEnabled(!busy);
            b.setAlpha(busy ? 0.5f : 1f);
        }
    }

    /** Frase sull'ultima copia su USB (data) o sul fatto che non è mai stata fatta. */
    private static String dataLastText(Context c) {
        long t = com.mg4.launcher.svc.UsbBackup.lastSaved(c);
        if (t == 0) return L.s(R.string.data_where_never);
        return L.f(R.string.data_where_last, new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.ITALY)
                .format(new java.util.Date(t)));
    }

    private static void backupText(TextView sub, String s) {
        sub.setSingleLine(false);
        sub.setText(s);
    }

    /** «Salva su USB»: copia in background, poi dice dove (cartella dalla radice della chiavetta) o perché no. */
    private void backupSave(View save, View restore, TextView sub) {
        if (backupBusy) return;
        backupBusy = true;
        backupState(save, restore, true);
        backupText(sub, L.s(R.string.backup_saving));
        Context app = getContext().getApplicationContext();
        new Thread(() -> {
            com.mg4.launcher.svc.UsbBackup.Result r;
            try {
                r = com.mg4.launcher.svc.UsbBackup.save(app);
            } catch (Throwable e) {   // nessun errore imprevisto deve lasciare i tasti spenti
                Diag.error("backup.salva", String.valueOf(e));
                r = new com.mg4.launcher.svc.UsbBackup.Result();
                r.error = e.getClass().getSimpleName();
            }
            final com.mg4.launcher.svc.UsbBackup.Result res = r;
            main.post(() -> {
                backupBusy = false;
                if (!sub.isAttachedToWindow()) return;
                backupState(save, restore, false);
                backupText(sub, backupMessage(res, false));
            });
        }, "mg4-backup").start();
    }

    /** «Ripristina»: elenco dei salvataggi sulla chiavetta, scelta, conferma, ripristino e riavvio del launcher. */
    private void backupPick(View save, View restore, TextView sub) {
        if (backupBusy) return;
        backupBusy = true;
        backupState(save, restore, true);
        Context app = getContext().getApplicationContext();
        new Thread(() -> {
            boolean stick = com.mg4.launcher.svc.UsbBackup.stickPresent();
            java.util.List<com.mg4.launcher.svc.UsbBackup.Backup> list = stick
                    ? com.mg4.launcher.svc.UsbBackup.list(app) : new java.util.ArrayList<>();
            main.post(() -> {
                backupBusy = false;
                if (!sub.isAttachedToWindow()) return;
                backupState(save, restore, false);
                if (list.isEmpty()) {
                    backupText(sub, L.s(stick ? R.string.backup_none : R.string.backup_no_stick));
                    return;
                }
                int n = Math.min(list.size(), 12);   // i 12 più recenti bastano
                java.text.SimpleDateFormat shortF = new java.text.SimpleDateFormat("dd/MM/yyyy  HH:mm", java.util.Locale.ITALY);
                String[] opts = new String[n];
                for (int i = 0; i < n; i++) opts[i] = shortF.format(new java.util.Date(list.get(i).time));
                Confirm.pick(this, gt, L.s(R.string.backup_pick_title), L.s(R.string.backup_pick_msg), opts, -1,
                        L.s(R.string.btn_cancel), i -> Confirm.show(this, gt, L.s(R.string.backup_pick_title),
                                L.f(R.string.backup_confirm, opts[i]), L.s(R.string.btn_cancel),
                                L.s(R.string.btn_backup_restore), () -> backupRestore(list.get(i), save, restore, sub)));
            });
        }, "mg4-backup").start();
    }

    private void backupRestore(com.mg4.launcher.svc.UsbBackup.Backup b, View save, View restore, TextView sub) {
        if (backupBusy) return;
        backupBusy = true;
        backupState(save, restore, true);
        backupText(sub, L.s(R.string.backup_restoring));
        Context app = getContext().getApplicationContext();
        new Thread(() -> {
            com.mg4.launcher.svc.UsbBackup.Result r;
            try {
                r = com.mg4.launcher.svc.UsbBackup.restore(app, b);
            } catch (Throwable e) {
                Diag.error("backup.ripristina", String.valueOf(e));
                r = new com.mg4.launcher.svc.UsbBackup.Result();
                r.error = e.getClass().getSimpleName();
            }
            if (r.code == com.mg4.launcher.svc.UsbBackup.OK) Diag.save(app);   // prima del riavvio, il log resta
            final com.mg4.launcher.svc.UsbBackup.Result res = r;
            main.post(() -> {
                if (res.code != com.mg4.launcher.svc.UsbBackup.OK) backupBusy = false;
                if (sub.isAttachedToWindow()) {
                    if (res.code != com.mg4.launcher.svc.UsbBackup.OK) backupState(save, restore, false);
                    backupText(sub, backupMessage(res, true));
                }
                if (res.code != com.mg4.launcher.svc.UsbBackup.OK) return;
                // riavvio: le schermate e i servizi rileggono impostazioni e registri (Android rimette la home da solo,
                // come dopo il salvavita di HangGuard). Due secondi e mezzo per leggere il messaggio.
                main.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 2500);
            });
        }, "mg4-backup").start();
    }

    /** Testo dell'esito per la riga del salvataggio. */
    private static String backupMessage(com.mg4.launcher.svc.UsbBackup.Result r, boolean restore) {
        switch (r.code) {
            case com.mg4.launcher.svc.UsbBackup.OK: {
                if (restore) return L.s(R.string.backup_restored);
                String p = r.dir.getAbsolutePath();
                // dalla radice della chiavetta: /storage/1234-ABCD/RivelaMG4-backup/... → RivelaMG4-backup/...
                if (p.startsWith("/storage/")) {
                    int cut = p.indexOf('/', "/storage/".length());
                    if (cut > 0) p = p.substring(cut + 1);
                }
                return L.f(R.string.backup_saved, p, r.prefs, r.files, (r.walls + 1) / 2);   // giorno + notte = 1 sfondo
            }
            case com.mg4.launcher.svc.UsbBackup.NO_STICK: return L.s(R.string.backup_no_stick);
            case com.mg4.launcher.svc.UsbBackup.NO_SPACE: return L.s(R.string.backup_no_space);
            case com.mg4.launcher.svc.UsbBackup.NOT_WRITABLE: return L.s(R.string.backup_not_writable);
            case com.mg4.launcher.svc.UsbBackup.BAD_BACKUP: return L.s(R.string.backup_bad);
            default: return L.f(restore ? R.string.backup_restore_failed : R.string.backup_failed,
                    r.error.isEmpty() ? "?" : r.error);
        }
    }

    /** Salva il log completo (in background) e mostra dove è finito. */
    private void saveLog() {
        setSaveBusy(true);
        if (logSaveSub != null) logSaveSub.setText(L.s(R.string.log_saving));
        Context app = getContext().getApplicationContext();
        Thread worker = new Thread(() -> {
            Diag.Saved saved = Diag.saveLog(app);
            main.post(() -> showSaved(saved));
        }, "mg4-log");
        worker.start();
    }

    /** Pulsante «Salva» spento (mezzo trasparente) mentre si salva. */
    private void setSaveBusy(boolean busy) {
        if (logSaveBtn == null) return;
        logSaveBtn.setAlpha(busy ? 0.5f : 1f);
        logSaveBtn.setEnabled(!busy);
    }

    /** Esito del salvataggio sotto il pulsante (se la pagina è ancora aperta): cartella, e su USB se c'era. */
    private void showSaved(Diag.Saved saved) {
        setSaveBusy(false);
        if (logSaveSub == null) return;
        String msg;
        if (saved.paths.isEmpty()) {
            msg = L.s(R.string.log_failed);
        } else {
            msg = L.s(saved.onUsb ? R.string.log_saved_usb : R.string.log_saved) + " " + saved.paths.get(0);
            if (!saved.onUsb) msg += "\n" + L.s(R.string.log_usb_hint);
            logSaveSub.setSingleLine(false);
        }
        logSaveSub.setText(msg);
    }

    // =========================================================================================
    // Elementi grafici in stile vetro (classi .lb .rw .tg .cs .bt .x .sw del mockup)
    // =========================================================================================

    /** dp → px (1:1 sullo schermo dell'auto, 160 dpi). */
    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    /** Vetro pieno arrotondato con colore di giorno e di notte (segue la miscela). */
    private GradientDrawable fill(int day, int night, float rDp) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(rDp));
        tint(g, K_FILL, day, night, 0);
        return g;
    }

    /** Effetto pressione chiaro sopra uno sfondo (o su niente). */
    private Drawable press(Drawable content, float rDp) {
        return new RippleDrawable(ColorStateList.valueOf(RIPPLE), content, Ui.round(WHITE, dp(rDp)));
    }

    /** Testo bianco (o bianco attenuato) che di notte prende la sfumatura azzurrina del mockup. */
    private TextView text(String s, float size, boolean sub, Typeface tf) {
        TextView tv = Ui.text(getContext(), s, size, WHITE, tf);
        if (sub) tint(tv, K_TEXT, SUB_D, SUB_N, 0);
        else tint(tv, K_TEXT, TXT_D, TXT_N, 0);
        return tv;
    }

    private ImageView icon(int res, int sizeDp, boolean sub) {
        ImageView iv = Ui.icon(getContext(), res, WHITE, sizeDp);
        if (sub) tint(iv, K_ICON, SUB_D, SUB_N, 0);
        else tint(iv, K_ICON, TXT_D, TXT_N, 0);
        return iv;
    }

    /** .lb: etichetta di gruppo, maiuscoletto spaziato. */
    // =========================================================================================
    // ABRP (1.0.1.112)
    // =========================================================================================

    /** "ABRP": interruttore, stato, account (token e chiave cifrati, mostrati mascherati), cadenze e dati inviati. */
    private void buildAbrp(Context c, LinearLayout col) {
        final boolean it = L.it();
        final Context app = c.getApplicationContext();
        boolean creds = com.mg4.launcher.svc.Abrp.hasCredentials(app);

        LinearLayout two = Ui.row(c);
        two.setGravity(Gravity.TOP);
        LinearLayout left = Ui.column(c), right = Ui.column(c);
        two.addView(left, Ui.margins(Ui.lpWeight(0, -2, 1), 0, 0, dp(8), 0));
        two.addView(right, Ui.margins(Ui.lpWeight(0, -2, 1), dp(8), 0, 0, 0));
        col.addView(two, new LinearLayout.LayoutParams(-1, -2));

        // ---- sinistra: invio e account
        addLabel(left, it ? "Invio" : "Sending", true);
        Toggle main = toggle(com.mg4.launcher.svc.Abrp.on(app), on -> {
            if (!on) {
                com.mg4.launcher.svc.Abrp.setOn(app, false);
                showSection(section);
                return;
            }
            if (!com.mg4.launcher.svc.Abrp.hasCredentials(app)) {
                Confirm.show(this, gt, it ? "Manca l'account" : "Account missing",
                        it ? "Inserisci prima il token del veicolo e la chiave API qui sotto, poi riaccendi l'invio."
                                : "Enter the vehicle token and the API key below first, then switch sending on.",
                        null, L.s(R.string.btn_ok), () -> { });
                showSection(section);
                return;
            }
            if (!com.mg4.launcher.svc.Abrp.consent(app)) {
                Confirm.show(this, gt, it ? "Dati ad ABRP" : "Data to ABRP",
                        it ? "Mentre l'invio è acceso il launcher manda ad A Better Route Planner (Iternio) i dati scelti qui: "
                                + "batteria, potenza, velocità, carica, marcia P, temperatura esterna, autonomia, odometro e, se lo lasci, "
                                + "la posizione GPS. Passano dalla connessione dati dell'auto (circa "
                                + com.mg4.launcher.svc.Abrp.kbPerDrivingHour(app) + " KB per ora di guida). Puoi spegnerlo quando vuoi."
                                : "While sending is on the launcher sends A Better Route Planner (Iternio) the data chosen here: "
                                + "battery, power, speed, charging, park, outside temperature, range, odometer and, if you keep it, "
                                + "GPS position. It uses the car's data connection (about "
                                + com.mg4.launcher.svc.Abrp.kbPerDrivingHour(app) + " KB per hour of driving). You can switch it off any time.",
                        L.s(R.string.btn_cancel), it ? "Accetto" : "I agree", () -> {
                            com.mg4.launcher.svc.Abrp.set(app, "abrpConsenso", true);
                            com.mg4.launcher.svc.Abrp.setOn(app, true);
                            if (host != null) host.settingsChanged(false);
                            showSection(section);
                        });
                showSection(section);   // finché non si accetta l'interruttore resta spento
                return;
            }
            com.mg4.launcher.svc.Abrp.setOn(app, true);
            showSection(section);
        });
        LinearLayout mainRow = row(it ? "Invio ad ABRP" : "Send to ABRP", com.mg4.launcher.svc.Abrp.statusLine(app), main);
        abrpSub = (TextView) ((LinearLayout) mainRow.getChildAt(0)).getChildAt(1);
        abrpSub.setVisibility(VISIBLE);
        addRow(left, mainRow);
        addRow(left, row(it ? "Solo per questo viaggio" : "Only for this trip",
                it ? "Si spegne da solo quando spegni l'auto (o a fine ricarica)"
                        : "Switches itself off when the car is turned off (or charging ends)",
                toggle(com.mg4.launcher.svc.Abrp.tripOnly(app), on -> com.mg4.launcher.svc.Abrp.set(app, "abrpViaggio", on))));

        addLabel(left, "Account", true);
        final String nameNow = com.mg4.launcher.svc.Abrp.name(app);
        addRow(left, row(it ? "Nome" : "Name", it ? "Solo per riconoscerlo, per esempio «MG4 nera»" : "Just a label, e.g. “Black MG4”",
                button((nameNow.isEmpty() ? (it ? "imposta" : "set") : nameNow) + "  ›", BT_GLASS, v ->
                        Confirm.input(this, gt, it ? "Nome" : "Name", it ? "Un nome per questo collegamento." : "A name for this link.",
                                nameNow, "MG4", L.s(R.string.btn_cancel), L.s(R.string.btn_ok), true, txt -> {
                                    String n = txt == null ? "" : txt.trim();
                                    if (n.length() > 30) n = n.substring(0, 30);
                                    com.mg4.launcher.svc.Abrp.set(app, "abrpNome", n);
                                    showSection(section);
                                }))));
        addRow(left, secretRow(it ? "Token del veicolo" : "Vehicle token",
                it ? "ABRP › Impostazioni › Veicolo › Dati in diretta › Generic" : "ABRP › Settings › Vehicle › Live data › Generic",
                "abrpToken"));
        addRow(left, secretRow(it ? "Chiave API" : "API key",
                it ? "Chiave di telemetria personale (gratuita) dal sito di ABRP" : "Personal telemetry key (free) from the ABRP website",
                "abrpChiave"));
        final TextView test = button(it ? "Prova" : "Test", BT_BLUE, null);
        final LinearLayout testRow = row(it ? "Prova il collegamento" : "Test the link",
                creds ? (it ? "Manda un invio di prova con i dati di adesso" : "Sends one test update with current data")
                        : (it ? "Inserisci prima token e chiave" : "Enter token and key first"), test);
        final TextView testSub = (TextView) ((LinearLayout) testRow.getChildAt(0)).getChildAt(1);
        test.setEnabled(creds);
        test.setAlpha(creds ? 1f : 0.5f);
        test.setOnClickListener(v -> {
            test.setEnabled(false);
            test.setText(it ? "Invio…" : "Sending…");
            com.mg4.launcher.svc.Abrp.test(app, (ok, msg) -> {
                test.setEnabled(true);
                test.setText(it ? "Prova" : "Test");
                testSub.setText(ok ? (it ? "ABRP ha accettato i dati ✓" : "ABRP accepted the data ✓")
                        : (it ? "Non riuscito: " : "Failed: ") + msg);
            });
        });
        addRow(left, testRow);

        // ---- destra: cadenze e dati
        addLabel(right, it ? "Ogni quanto" : "How often", true);
        int[] drive = {10, 30, 60}, charge = {30, 60, 300}, idle = {60, 900, 0};
        addRow(right, row(it ? "In marcia" : "Driving", "", seg(new String[]{"10 s", "30 s", "60 s"},
                indexOf(drive, com.mg4.launcher.svc.Abrp.driveSec(app)), -1, i -> {
                    com.mg4.launcher.svc.Abrp.set(app, "abrpMarcia", drive[i]);
                    showSection(section);
                })));
        addRow(right, row(it ? "In carica" : "Charging", "", seg(new String[]{"30 s", "60 s", "5 min"},
                indexOf(charge, com.mg4.launcher.svc.Abrp.chargeSec(app)), -1, i -> {
                    com.mg4.launcher.svc.Abrp.set(app, "abrpCarica", charge[i]);
                    showSection(section);
                })));
        addRow(right, row(it ? "Fermo" : "Parked", "", seg(new String[]{"1 min", "15 min", it ? "Mai" : "Never"},
                indexOf(idle, com.mg4.launcher.svc.Abrp.idleSec(app)), -1, i -> {
                    com.mg4.launcher.svc.Abrp.set(app, "abrpFermo", idle[i]);
                    showSection(section);
                })));
        TextView est = text((it ? "Subito anche quando metti o togli la P e quando la ricarica (o la rapida) inizia o finisce. Traffico stimato: circa "
                : "Also immediately on entering/leaving P and when (fast) charging starts or ends. Estimated traffic: about ")
                + com.mg4.launcher.svc.Abrp.kbPerDrivingHour(app) + (it ? " KB per ora di guida." : " KB per hour of driving."), 16, true, Ui.REGULAR);
        est.setLineSpacing(0, 1.1f);
        right.addView(est, Ui.margins(new LinearLayout.LayoutParams(-1, -2), dp(6), dp(2), dp(6), dp(6)));

        addLabel(right, it ? "Dati inviati" : "Data sent", true);
        String[] gn = it ? new String[]{"Batteria", "Potenza", "Velocità", "Stato di carica", "Marcia P", "Temp. esterna",
                "Autonomia", "Odometro", "Posizione GPS", "Altitudine e direzione"}
                : new String[]{"Battery", "Power", "Speed", "Charging", "Park", "Outside temp", "Range", "Odometer", "GPS position",
                "Altitude and heading"};
        final int groups = com.mg4.launcher.svc.Abrp.groups(app);
        LinearLayout chips = Ui.column(c);
        chips.setPadding(dp(5), dp(5), dp(5), dp(5));
        chips.setBackground(fill(CS_D, CS_N, 22));
        LinearLayout line = null;
        for (int i = 0; i < gn.length; i++) {
            if (i % 3 == 0) {
                line = Ui.row(c);
                chips.addView(line, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, i == 0 ? 0 : dp(4), 0, 0));
            }
            final int bit = 1 << i;
            boolean on = (groups & bit) != 0;
            TextView b = on ? Ui.text(c, gn[i], 19, WHITE, Ui.MEDIUM) : text(gn[i], 19, true, Ui.MEDIUM);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setPadding(dp(10), 0, dp(10), 0);
            b.setBackground(on ? press(Ui.round(BLUE, dp(18)), 18) : press(null, 18));
            b.setClickable(true);
            b.setOnClickListener(v -> {
                int g = com.mg4.launcher.svc.Abrp.groups(app) ^ bit;
                com.mg4.launcher.svc.Abrp.set(app, "abrpDati", g);
                if (bit == com.mg4.launcher.svc.Abrp.G_GPS && com.mg4.launcher.svc.Abrp.running()) {
                    // la posizione si chiede al GPS solo se serve
                    com.mg4.launcher.svc.Abrp.setOn(app, false);
                    com.mg4.launcher.svc.Abrp.setOn(app, true);
                }
                showSection(section);
            });
            line.addView(b, Ui.margins(Ui.lpWeight(0, dp(58), 1), i % 3 == 0 ? 0 : dp(4), 0, 0, 0));
        }
        right.addView(chips, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, 0, 0, dp(8)));
        TextView miss = text(it ? "Non disponibili sull'auto e quindi mai inviati: temperatura della batteria, stato di salute (SOH), capacità."
                : "Not available on the car, so never sent: battery temperature, state of health (SOH), capacity.", 16, true, Ui.REGULAR);
        miss.setLineSpacing(0, 1.1f);
        right.addView(miss, Ui.margins(new LinearLayout.LayoutParams(-1, -2), dp(6), 0, dp(6), dp(8)));
    }

    /** Riga di un segreto (token, chiave): mostra solo «••••••••» e le ultime 4 lettere; tocca per cambiarlo. */
    private LinearLayout secretRow(String title, String sub, String name) {
        final boolean it = L.it();
        final Context app = getContext().getApplicationContext();
        String now = com.mg4.launcher.svc.SecretStore.get(app, name);
        String shown = now.isEmpty() ? (it ? "inserisci" : "enter") : com.mg4.launcher.svc.SecretStore.masked(now);
        return row(title, sub, button(shown + "  ›", BT_GLASS, v ->
                Confirm.input(this, gt, title, sub + (it ? "\nIl valore si salva cifrato e non compare nei log. Vuoto: lo cancella."
                                : "\nThe value is stored encrypted and never logged. Empty: deletes it."),
                        "", now.isEmpty() ? "" : com.mg4.launcher.svc.SecretStore.masked(now),
                        L.s(R.string.btn_cancel), L.s(R.string.btn_ok), true, txt -> {
                            String t = txt == null ? "" : txt.trim();
                            com.mg4.launcher.svc.SecretStore.put(app, name, t);
                            if (t.isEmpty()) com.mg4.launcher.svc.Abrp.setOn(app, false);
                            else com.mg4.launcher.svc.Abrp.sync(app);
                            showSection(section);
                        })));
    }

    private static int indexOf(int[] a, int v) {
        for (int i = 0; i < a.length; i++) if (a[i] == v) return i;
        return -1;
    }

    /** titoletto in maiuscolo come addLabel, da mettere dove serve (24/11/2026) */
    private TextView addLabelView(String s) {
        TextView tv = text(s.toUpperCase(L.locale()), 15, true, Ui.MEDIUM);
        tv.setLetterSpacing(1.4f / 15f);
        return tv;
    }

    private void addLabel(LinearLayout col, String s, boolean upper) {
        TextView tv = text(upper ? s.toUpperCase(L.locale()) : s, 15, true, Ui.MEDIUM);
        tv.setLetterSpacing(1.4f / 15f);
        col.addView(tv, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(14), 0, dp(10)));
    }

    /** Pagina che scorre (senza barra né effetto a fine corsa) con dentro la colonna {@code inner}. */
    private static ScrollView scrollingPage(Context c, LinearLayout inner) {
        ScrollView page = new ScrollView(c);
        page.setOverScrollMode(OVER_SCROLL_NEVER);
        page.setVerticalScrollBarEnabled(false);
        page.addView(inner, new FrameLayout.LayoutParams(-1, -2));
        return page;
    }

    /** Vista vuota a larghezza zero, per le righe solo informative (senza misure prendeva tutta la riga). */
    private static View spacer0(Context c) {
        View empty = new View(c);
        empty.setLayoutParams(Ui.lp(0, 0));
        return empty;
    }

    /**
     * .rw: riga di vetro, titolo + spiegazione a sinistra, comando a destra. Figlio 0 = colonna dei testi
     * (titolo, spiegazione), figlio 1 = comando.
     */
    private LinearLayout row(String title, String sub, View right) {
        Context c = getContext();
        LinearLayout r = Ui.row(c);
        r.setMinimumHeight(dp(78));
        r.setPadding(dp(22), dp(3), dp(22), dp(3));
        r.setBackground(fill(ROW_D, ROW_N, 22));
        LinearLayout tx = Ui.column(c);
        tx.addView(text(title, 23, false, Ui.MEDIUM));
        TextView st = text(sub, 16, true, Ui.REGULAR);
        st.setLineSpacing(0, 1.1f);
        tx.addView(st, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(5), 0, 0));
        if (sub.isEmpty()) st.setVisibility(GONE);
        r.addView(tx, Ui.margins(Ui.lpWeight(0, -2, 1), 0, dp(10), dp(20), dp(10)));
        r.addView(right);
        return r;
    }

    /** 30/11/2026 (Chat T): a destra della riga «Icone dei messaggi» la scelta e il QR per scaricare Rivela Notifiche. */
    private LinearLayout msgIconsRight(Context c, View choice) {
        LinearLayout r = Ui.row(c);
        r.addView(choice);
        r.addView(new QrView(c, dp(4)), Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(20), dp(10), 0, dp(10)));
        return r;
    }

    private void addRow(LinearLayout col, View r) {
        col.addView(r, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, 0, 0, dp(8)));
    }

    /** .bt: pulsante a pillola di vetro, blu o rosso. */
    /** Testo della riga «SIM dell'auto»: operatore, rete, segnale, roaming e piano dati. */
    private static String simText(boolean it) {
        String op = com.mg4.launcher.svc.ConnClient.simOperator;
        int type = com.mg4.launcher.svc.ConnClient.simType, sig = com.mg4.launcher.svc.ConnClient.simSignal,
                roam = com.mg4.launcher.svc.ConnClient.simRoaming;
        StringBuilder sb = new StringBuilder();
        sb.append(it ? "Operatore: " : "Operator: ").append(op == null || op.isEmpty() ? (it ? "non noto" : "unknown") : op);
        if (type > 0) sb.append(" · ").append(type).append('G');
        else if (type == 0) sb.append(it ? " · nessuna rete" : " · no network");
        if (sig >= 0 && sig != 99) sb.append(it ? " · segnale " : " · signal ").append(sig).append("/31");
        if (roam == 1) sb.append(it ? " · in roaming" : " · roaming");
        sb.append('\n');
        long tot = com.mg4.launcher.svc.NetPriority.planTotal, used = com.mg4.launcher.svc.NetPriority.planUsed,
                left = com.mg4.launcher.svc.NetPriority.planLeft, at = com.mg4.launcher.svc.NetPriority.planAt;
        if (tot > 0 && left >= 0) {
            sb.append(it ? "Dati: " : "Data: ").append(left).append(it ? " MB rimasti su " : " MB left of ").append(tot)
                    .append(" MB (").append(Math.round(left * 100.0 / tot)).append("%)");
            if (used >= 0) sb.append(it ? " · usati " : " · used ").append(used).append(" MB");
            sb.append(it ? " · letto alle " : " · read at ")
                    .append(new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY).format(new java.util.Date(at)));
        } else {
            String e = com.mg4.launcher.svc.NetPriority.planError;
            sb.append(it ? "Dati: " : "Data: ").append(e == null || e.isEmpty() ? (it ? "non ancora letti" : "not read yet") : e);
        }
        return sb.toString();
    }

    private TextView button(String s, int kind, View.OnClickListener l) {
        TextView b = kind == BT_GLASS ? text(s, 21, false, Ui.MEDIUM) : Ui.text(getContext(), s, 21, WHITE, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setPadding(dp(26), 0, dp(26), 0);
        Drawable bg = kind == BT_BLUE ? Ui.round(BLUE, dp(20)) : kind == BT_RED ? fill(RED_D, RED_N, 20) : fill(BT_D, BT_N, 20);
        b.setBackground(press(bg, 20));
        b.setClickable(true);
        b.setOnClickListener(l);
        b.setLayoutParams(Ui.lp(-2, dp(62)));
        return b;
    }

    /** .x: pulsante tondo di vetro (chiudi, indietro). */
    private View roundButton(int res, String desc, View.OnClickListener l) {
        int side = dp(32);
        FrameLayout btn = new FrameLayout(getContext());
        btn.setContentDescription(desc);
        btn.setOnClickListener(l);   // lo rende anche cliccabile
        btn.setBackground(press(fill(BT_D, BT_N, 36), 36));
        btn.addView(icon(res, 32, false), new LayoutParams(side, side, Gravity.CENTER));
        return btn;
    }

    /**
     * .cs: scelta a pillole su vetro, la selezionata blu. Toccare quella già scelta non fa niente, tranne
     * {@code again} (es. "Altra app" del tasto 360, che riapre l'elenco); -1 = nessuna.
     */
    /** 20/12/2026: scelta compatta (alta 44) «Blender / Classiche» per lo stile dell'auto; vale per i colori che hanno
     *  entrambe le versioni (vedi CarTurnPack.hasBlender), gli altri restano com'erano. */
    private LinearLayout carStyleChoice(Context c) {
        boolean blender = prefs.carBlender();
        String[] names = {L.s(R.string.set_style_blender), L.s(R.string.set_style_classic)};
        LinearLayout r = Ui.row(c);
        r.setPadding(dp(4), dp(4), dp(4), dp(4));
        r.setBackground(fill(CS_D, CS_N, 22));
        for (int i = 0; i < 2; i++) {
            final boolean wantBlender = i == 0;
            boolean on = wantBlender == blender;
            TextView b = on ? Ui.text(c, names[i], 18, WHITE, Ui.MEDIUM) : text(names[i], 18, false, Ui.MEDIUM);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setPadding(dp(18), 0, dp(18), 0);
            b.setBackground(on ? press(Ui.round(BLUE, dp(16)), 16) : press(null, 16));
            b.setClickable(true);
            b.setOnClickListener(v -> {
                if (wantBlender == prefs.carBlender()) return;
                prefs.setCarBlender(wantBlender);
                host.settingsChanged(false);
                showSection(section);
            });
            r.addView(b, Ui.margins(new LinearLayout.LayoutParams(-2, dp(36)), i == 0 ? 0 : dp(4), 0, 0, 0));
        }
        return r;
    }

    private LinearLayout seg(String[] names, int sel, int again, OnChoice l) {
        Context c = getContext();
        LinearLayout r = Ui.row(c);
        r.setPadding(dp(5), dp(5), dp(5), dp(5));
        r.setBackground(fill(CS_D, CS_N, 22));
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            boolean on = i == sel;
            TextView b = on ? Ui.text(c, names[i], 21, WHITE, Ui.MEDIUM) : text(names[i], 21, false, Ui.MEDIUM);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setPadding(dp(24), 0, dp(24), 0);
            b.setBackground(on ? press(Ui.round(BLUE, dp(18)), 18) : press(null, 18));
            b.setClickable(true);
            b.setOnClickListener(v -> {
                if (idx != sel || idx == again) l.chosen(idx);
            });
            r.addView(b, Ui.margins(new LinearLayout.LayoutParams(-2, dp(62)), i == 0 ? 0 : dp(4), 0, 0, 0));
        }
        return r;
    }

    /** .sw: cerchio del colore con bordo tenue; il selezionato ha l'anello bianco staccato di 4. */
    private View swatch(int color, boolean selected, String desc, View.OnClickListener l) {
        View v = new View(getContext());
        GradientDrawable in = new GradientDrawable();
        in.setShape(GradientDrawable.OVAL);
        in.setColor(color);
        in.setStroke(dp(3), 0x40FFFFFF);
        LayerDrawable d;
        if (selected) {
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setColor(0);
            ring.setStroke(dp(3), WHITE);
            d = new LayerDrawable(new Drawable[]{ring, in});
            d.setLayerInset(1, dp(7), dp(7), dp(7), dp(7));
        } else {
            d = new LayerDrawable(new Drawable[]{in});
            d.setLayerInset(0, dp(7), dp(7), dp(7), dp(7));
        }
        v.setBackground(d);
        v.setContentDescription(desc);
        v.setClickable(true);
        v.setOnClickListener(l);
        return v;
    }

    private interface OnToggle {
        void changed(boolean on);
    }

    /** .tg: interruttore 88×48. */
    private Toggle toggle(boolean on, OnToggle l) {
        Toggle tg = new Toggle(getContext(), on, l);
        tg.setLayoutParams(Ui.lp(dp(88), dp(48)));
        return tg;
    }

    /** Interruttore del mockup: blu acceso, vetro spento, pallino bianco. */
    private static final class Toggle extends View {
        /** margine del pallino rispetto all'altezza (5 su 48, come nel mockup) */
        private static final float KNOB_INSET = 5f / 48f;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF track = new RectF();
        private final OnToggle listener;
        private boolean checked;

        Toggle(Context c, boolean on, OnToggle l) {
            super(c);
            checked = on;
            listener = l;
            setOnClickListener(v -> flip());   // lo rende anche cliccabile
        }

        private void flip() {
            checked = !checked;
            invalidate();
            listener.changed(checked);
        }

        /** spento: mezzo trasparente */
        @Override
        public void setEnabled(boolean enabled) {
            setAlpha(enabled ? 1f : 0.4f);
            super.setEnabled(enabled);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), radius = h / 2f;
            float knob = h * (1f - 2f * KNOB_INSET) / 2f;          // raggio del pallino
            float knobX = checked ? w - h * KNOB_INSET - knob : h * KNOB_INSET + knob;
            track.set(0, 0, w, h);
            paint.setColor(checked ? BLUE : TG_OFF);
            cv.drawRoundRect(track, radius, radius, paint);
            paint.setColor(WHITE);
            cv.drawCircle(knobX, radius, knob, paint);
        }
    }

    // =========================================================================================
    // Aggiornamento continuo (stato log e diagnostica)
    // =========================================================================================

    /**
     * Esito vero di «Manda ora» (29/11/2026): la spunta solo se GitHub ha ricevuto il log; senza rete «In coda», con un
     * errore «Non mandato» e il motivo sotto. Dopo 5 s il tasto torna «Manda ora»; la frase sotto resta.
     */
    private void showSendOutcome(TextView btn, LogUploader.Outcome outcome, String detail) {
        if (!btn.isAttachedToWindow()) return;   // pagina già chiusa
        btn.setAlpha(1f);
        String label, line;
        switch (outcome) {
            case SENT: label = L.s(R.string.log_sent_btn); line = L.f(R.string.log_sent_at, detail); break;
            case WAITING: label = L.s(R.string.log_queued_btn); line = L.s(R.string.log_queued_sub); break;
            case FAILED: label = L.s(R.string.log_not_sent_btn); line = L.f(R.string.log_not_sent_sub, detail); break;
            default: label = L.s(R.string.log_not_sent_btn); line = L.s(R.string.log_upload_nokey); break;
        }
        btn.setText(label);
        if (sendSub != null) sendSub.setText(line);
        Diag.put("log.manda", outcome + (detail.isEmpty() ? "" : " · " + detail));
        btn.postDelayed(() -> {
            if (!btn.isAttachedToWindow()) return;
            btn.setText(L.s(R.string.log_send_now));
            btn.setEnabled(true);
        }, 5000);
    }

    /** Riga di stato dei log automatici: ultimo invio, attesa della rete o motivo dell'ultimo errore. */
    private String logUploadText() {
        if (!LogUploader.configured()) return L.s(R.string.log_upload_nokey);
        if (!host.logs().enabled()) return L.s(R.string.log_upload_off);
        String sent = LogUploader.sentAt(), problem = LogUploader.problem();
        if (!problem.isEmpty()) return L.f(R.string.log_upload_error, problem);
        if (LogUploader.waiting()) return L.s(R.string.log_queued_sub);
        if (!sent.isEmpty()) return L.f(R.string.log_upload_last, sent);
        return L.s(R.string.log_upload_never);
    }

    /** true se la pagina aperta ha qualcosa da aggiornare ogni secondo. */
    private boolean hasLiveViews() {
        return diagText != null || diagFullText != null || logUploadSub != null || abrpSub != null || gpsVals != null;
    }

    private final Runnable refreshTick = this::tick;

    /** Ogni secondo, finché la vista è attaccata e c'è qualcosa da aggiornare: GPS, ABRP, diagnostica, invio log. */
    private void tick() {
        main.removeCallbacks(refreshTick);   // mai due giri in coda
        if (!hasLiveViews()) return;
        if (gpsVals != null) updateGps();
        if (abrpSub != null) abrpSub.setText(com.mg4.launcher.svc.Abrp.statusLine(getContext()));
        if (diagText != null || diagFullText != null) {
            String dump = Diag.dump();
            String shown = dump.isEmpty() ? L.s(R.string.diag_waiting) : dump;
            if (diagText != null) diagText.setText(shown);
            // a tutto schermo solo se è cambiato, così non si perde il testo selezionato
            if (diagFullText != null && !shown.contentEquals(diagFullText.getText())) diagFullText.setText(shown);
        }
        if (logUploadSub != null) {
            logUploadSub.setText(logUploadText());
            logUploadSub.setVisibility(VISIBLE);
        }
        if (isAttachedToWindow()) main.postDelayed(refreshTick, 1000);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        tick();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        // si tolgono giro di aggiornamento, ascolto degli aggiornamenti, GPS e servizio audio (chat D 24/11)
        main.removeCallbacks(refreshTick);
        host.updater().setListener(null);
        stopGps();
        com.mg4.launcher.svc.CarSound.stop();
        audioAsked = false;
    }
}
