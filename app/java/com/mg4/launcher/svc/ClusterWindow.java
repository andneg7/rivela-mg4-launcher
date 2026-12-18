package com.mg4.launcher.svc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;

import android.view.View;
import android.widget.FrameLayout;

import com.mg4.launcher.ui.ClusterNavView;
import com.mg4.launcher.ui.ClusterPageCharge;
import com.mg4.launcher.ui.ClusterPageMap;
import com.mg4.launcher.ui.ClusterPageMsg;
import com.mg4.launcher.ui.ClusterPageTest;

/**
 * Chat T 28/11/2026 (l'utente, «idea 3»): finestra del launcher nel riquadro Android del quadro strumenti, con le
 * indicazioni di MG4Link disegnate da {@link ClusterNavView}. Sotto resta la pagina MG (strada A di {@link ClusterNav}),
 * che ricompare da sola se la finestra non si può mettere.
 *
 * <p>Fatti (studio di MG4 360, {@code docs/idea-quadro-strumenti.md}, e app SAIC del quadro): il quadro per Android è lo
 * schermo n. 1, 800 × 480; l'app SAIC disegna in un quadrato di 260 px con margini 424 a sinistra e 32 in alto, centrato
 * nello spazio che resta (su 800 × 480: x 482, y 126). Pagina del quadro scelta col volante: proprietà {@link #PAGE_PROP}
 * (0 computer di bordo, 1 navigazione, 2 media, …). Codice scritto da capo (niente da MG4Control né da MG4 360).
 *
 * <p>La finestra c'è solo se la guida è aperta e la pagina del quadro è Navigazione (pagina sconosciuta: non si mette,
 * per non coprire le altre). Non si tocca e non prende il fuoco. Se lo schermo del quadro si «addormenta» e stacca la
 * finestra, la si rimette al cambio successivo. Solo dal thread principale. Log {@code quadro.finestra},
 * {@code quadro.pagina}, {@code quadro.schermi}.
 */
public final class ClusterWindow {
    static final int PAGE_PROP = 0x21407b18, PAGE_NAVI = 1, PAGE_MEDIA = 2;
    /**
     * Chat T 30/11/2026 (l'utente): pagine della finestra con il joystick destro, come i moduli di MG4Control. Col tasto
     * «due finestre» l'auto porta il joystick sul quadro (modo {@link #SWC_CLUSTER} di VehicleClient.swcNow); allora
     * sinistra/destra cambiano scheda (lo fa l'app SAIC del quadro) e su/giù, sulla scheda Navigazione, cambiano la
     * nostra pagina. Il tasto si legge dall'avviso {@link #ACTION_HARDKEY} che l'auto manda a tutte le app: solo
     * osservato, mai bloccato. Si conta al rilascio di una pressione breve, come l'app del quadro.
     */
    static final int KEY_UP = 297, KEY_DOWN = 298, SWC_CLUSTER = 1;
    private static final String ACTION_HARDKEY = "com.saic.keyevent.hardkey.report";
    private static final String EXTRA_KEY = "android.intent.extra.hardkey.keycode";
    private static final String EXTRA_DOWN = "android.intent.extra.hardkey.down";
    private static final String EXTRA_LONG = "android.intent.extra.hardkey.longpress";
    /** due rilasci più vicini di così sono la stessa pressione arrivata due volte */
    private static final long KEY_DOUBLE_MS = 100;
    private static final int SIDE = 260, OFF_X = 424, OFF_Y = 32;
    /** pagine: 0 = navigazione (frecce solo con la guida aperta, oppure la mappa), 1..TEST_PAGES = prove (l'utente 30/11: «3 schede» per provare) */
    private static final int TEST_PAGES = 3;
    /** l'utente 01/12 19:41 («Pagina Messaggi col joystick»): la pagina 1 è l'ultimo messaggio (ui/ClusterPageMsg), 2 e 3 restano di prova */
    private static final int MSG_PAGE = 1;
    /**
     * l'utente 01/12 23:31: le pagine 1, 2 e 3 sono i tre messaggi più recenti (uno per pagina, il più nuovo nella 1);
     * quelle senza messaggio dicono «Nessun messaggio». Le pagine di prova non si vedono più.
     */
    private static boolean isMsg(int page) {
        return page >= MSG_PAGE && page < MSG_PAGE + TEST_PAGES;
    }
    /**
     * l'utente 01/12 22:09 («Pagina Messaggi»): all'arrivo di un messaggio nuovo la finestra passa da sola alla pagina
     * Messaggi per {@link #MSG_POP_MS}, poi torna alla pagina di prima (se nel frattempo non si è mosso il joystick).
     */
    private static final long MSG_POP_MS = 8_000;
    /** una indicazione di navigazione più recente di così vale come guida attiva (come la scheda della home) */
    private static final long NAV_BUSY_MS = 20_000;
    /**
     * l'utente 01/12 23:33: con Android Auto davanti (MG4Link o AllGo) la pagina Messaggi non si apre da sola: i messaggi
     * li mostra già Android Auto. Pacchetto di MG4Link/AllGo come in MediaClient; si legge nel giro bg della scheda.
     */
    private static final String AA_PKG = "com.allgo.app.androidauto";
    private volatile boolean aaFront;
    /**
     * l'utente 30/11 23:32: Impostazioni › Home › Quadro strumenti. Navigazione sul quadro spenta (niente frecce, né sulla
     * pagina MG né nella finestra), frecce o (l'utente 23:37) mappa di MG4Link; pagine del joystick accese o spente. Di
     * serie frecce e pagine accese. La scelta della navigazione sta nelle preferenze del launcher ({@code mg4launcher}),
     * le stesse del riquadro della home: con la mappa sul quadro il riquadro la lascia (MapCardView ascolta la chiave).
     */
    private static final String PREFS = "quadro_pagine", KEY_PAGES = "pagine";   // «letto» e «lettoTelefono»: ignorate (11/12/2026, sempre attivi)
    public static final String LAUNCHER_PREFS = "mg4launcher", KEY_NAV = "quadroNavigazione";
    public static final int NAV_OFF = 0, NAV_ARROWS = 1, NAV_MAP = 2;

    public static int navChoice(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences(LAUNCHER_PREFS, Context.MODE_PRIVATE);
        // nella 1.0.4.7 la scelta (spento/frecce) stava in «quadro_pagine» › «navigazione»: si rilegge da lì
        int v = p.contains(KEY_NAV) ? p.getInt(KEY_NAV, NAV_ARROWS)
                : c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("navigazione", NAV_ARROWS);
        return v == NAV_OFF || v == NAV_MAP ? v : NAV_ARROWS;
    }

    public static void setNavChoice(Context c, int v) {
        c.getSharedPreferences(LAUNCHER_PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_NAV, v).apply();
        Diag.put("quadro.impostazioni", "navigazione " + (v == NAV_OFF ? "spenta" : v == NAV_MAP ? "mappa" : "frecce"));
    }

    /** l'utente 11/12/2026: pagine Messaggi del quadro (e tasto centrale «letto») acceso di serie, con interruttore */
    public static boolean pagesOn(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PAGES, true);
    }

    public static void setPagesOn(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PAGES, on).apply();
        Diag.put("quadro.impostazioni", "pagine del joystick " + (on ? "accese" : "spente"));
    }

    /**
     * Chat E 02/12/2026 (l'utente: «popup di ricarica sul quadro»): quando parte una ricarica la finestra mostra la pagina
     * Ricarica (e in DC la curva) e resta aperta finché la ricarica dura. Impostazioni › Home › Quadro strumenti:
     * acceso/spento (di serie acceso) e dove compare (solo scheda Navigazione, di serie, solo Media oppure ogni scheda).
     */
    private static final String KEY_CHARGE = "caricaPopup", KEY_CHARGE_WHERE = "caricaDove";
    public static final int CHARGE_ON_NAVI = 0, CHARGE_ON_ALL = 1, CHARGE_ON_MEDIA = 2;
    /** «in carica» deve restare vero 10 s prima di aprire (il cavo si riconosce in ritardo e lo stato oscilla 5/2/1) */
    private static final long CHARGE_OPEN_MS = 10_000;
    /** …e «non in carica» 10 s di fila per chiudere */
    private static final long CHARGE_CLOSE_MS = 10_000;
    /** riarmo per la ricarica successiva: cavo tolto da 60 s, oppure 10 min senza ricarica */
    private static final long CHARGE_REARM_UNPLUG_MS = 60_000, CHARGE_REARM_IDLE_MS = 10 * 60_000;

    public static boolean chargeOn(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_CHARGE, true);
    }

    public static void setChargeOn(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_CHARGE, on).apply();
        Diag.put("quadro.impostazioni", "popup ricarica " + (on ? "acceso" : "spento"));
    }

    public static int chargeWhere(Context c) {
        int v = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_CHARGE_WHERE, CHARGE_ON_NAVI);
        return v == CHARGE_ON_ALL || v == CHARGE_ON_MEDIA ? v : CHARGE_ON_NAVI;
    }

    public static void setChargeWhere(Context c, int v) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_CHARGE_WHERE, v).apply();
        Diag.put("quadro.impostazioni", "popup ricarica su " + (v == CHARGE_ON_ALL ? "ogni scheda" : v == CHARGE_ON_MEDIA ? "solo Media" : "solo Navigazione"));
    }

    /** dati dello stato ricarica letti dal thread bg a ogni giro */
    private static final class ChargeSnap {
        boolean charging;
        int plug;
        ClusterPageCharge.Data d = new ClusterPageCharge.Data();
    }

    /** scheda del quadro riletta ogni tanto, per mettere la finestra anche senza guida */
    private static final long TAB_EVERY_MS = 1_000;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** letture dall'auto (binder) fuori dal thread principale */
    private final Handler bg;
    private BroadcastReceiver keys;
    // tasti del joystick: solo dal thread principale
    private boolean upLong, downLong;
    private int keyLast;
    private long keyLastAt = Long.MIN_VALUE / 2;
    private int keysLogged;
    private DisplayManager dm;
    private WindowManager wm;
    /** finestra sul quadro: contiene la pagina delle frecce e quella di prova (una visibile alla volta) */
    private FrameLayout view;
    private ClusterNavView nav;
    private ClusterPageTest test;
    private ClusterPageMsg msgPage;
    private ClusterPageCharge chargePage;
    /** pagina della mappa: solo se la finestra è stata messa con la scelta «mappa» */
    private ClusterPageMap mapPage;
    /** pagina mostrata: 0 frecce, 1..TEST_PAGES prove */
    private int shown = 1;
    private volatile boolean tabPolling;
    private int displayId = -1, lastPage = Integer.MIN_VALUE;
    private boolean listening, screensLogged, failedLogged;
    private NavGuide.State last;
    /** ora del messaggio più recente già visto (-1 = non ancora letto: il primo giro non apre la pagina) */
    private long msgSeen = -1;
    /** pagina a cui tornare dopo l'apertura automatica dei messaggi; -1 = nessuna apertura in corso */
    private int msgPopReturn = -1;
    private final Runnable msgPopBack = () -> {
        if (msgPopReturn >= 0 && isMsg(shown)) {
            shown = msgPopReturn;
            showPage();
        }
        msgPopReturn = -1;
    };
    private String lastState = "";
    // popup ricarica: stato solo dal thread principale (i due volatile li legge anche il giro bg)
    private volatile boolean chargeOpen;
    private volatile int chargePageIdx;
    private ClusterPageCharge.Data chargeData = new ClusterPageCharge.Data();
    private long chgSince, idleSince;
    private boolean chgIdleSeen, chgShown;

    /** istanza attiva (tra start e stop), per il tasto centrale che arriva dal servizio di accessibilità */
    private static volatile ClusterWindow current;
    private long centerLastAt = Long.MIN_VALUE / 2;

    ClusterWindow(Context c, Handler bg) {
        app = c.getApplicationContext();
        this.bg = bg;
    }

    /** dal thread principale, con {@link ClusterNav#start}: ascolto dei tasti su/giù del joystick */
    void start() {
        if (keys != null) return;
        keys = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent i) {
                try {
                    onHardKey(i);
                } catch (RuntimeException e) {
                    Diag.error("quadro.joystick", e.toString());
                }
            }
        };
        try {
            app.registerReceiver(keys, new IntentFilter(ACTION_HARDKEY), null, main);
        } catch (RuntimeException e) {
            keys = null;
            Diag.error("quadro.joystick", "avviso dei tasti non ricevibile: " + e);
            return;
        }
        current = this;
        tabPolling = true;
        bg.post(tabPoll);
    }

    /** thread principale: su/giù al rilascio di una pressione breve */
    private void onHardKey(Intent i) {
        int code = i.getIntExtra(EXTRA_KEY, -1);
        if (code != KEY_UP && code != KEY_DOWN) return;
        boolean down = i.getBooleanExtra(EXTRA_DOWN, false), lng = i.getBooleanExtra(EXTRA_LONG, false);
        boolean up = code == KEY_UP;
        if (lng) {   // pressione lunga: il rilascio che segue non conta
            if (up) upLong = true; else downLong = true;
            return;
        }
        if (down) {
            if (up) upLong = false; else downLong = false;
            return;
        }
        if (up ? upLong : downLong) {
            if (up) upLong = false; else downLong = false;
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        boolean twice = code == keyLast && now - keyLastAt < KEY_DOUBLE_MS;
        keyLast = code;
        keyLastAt = now;
        if (twice) return;
        int step = up ? -1 : 1;
        bg.post(() -> {
            int mode = VehicleClient.swcNow();
            CarProps cp = VehicleClient.carProps();
            int tab = cp != null && cp.ready() ? cp.getIntQuiet(PAGE_PROP) : Integer.MIN_VALUE;
            main.post(() -> onStep(step, mode, tab));
        });
    }

    /**
     * l'utente 05/12: tasto centrale del joystick (KEYCODE_SWC_CENTER 301, visto da BootAccessibility, thread principale).
     * Con il joystick sul quadro, la scheda Navigazione e una pagina Messaggi a schermo, il messaggio della pagina è
     * letto: sparisce dal quadro, dall'icona e dal riquadro in home (e la notifica sul telefono si chiude). Il tasto non si blocca.
     */
    public static void centerKey() {
        ClusterWindow w = current;
        if (w == null) return;   // 11/12/2026 (l'utente): segue l'interruttore delle pagine (senza pagine non c'è messaggio)
        long now = android.os.SystemClock.uptimeMillis();
        if (now - w.centerLastAt < 350) return;   // l'auto manda a volte due DOWN per una pressione
        w.centerLastAt = now;
        w.bg.post(() -> {
            int mode = VehicleClient.swcNow();
            CarProps cp = VehicleClient.carProps();
            int tab = cp != null && cp.ready() ? cp.getIntQuiet(PAGE_PROP) : Integer.MIN_VALUE;
            w.main.post(() -> w.onCenter(mode, tab));
        });
    }

    /** thread principale: segna come letto il messaggio della pagina mostrata */
    private void onCenter(int mode, int tab) {
        if (keys == null) return;   // launcher chiuso nel frattempo
        String what;
        if (mode != SWC_CLUSTER) return;   // joystick non sul quadro: il centro è della radio o del clima
        if (tab != PAGE_NAVI) what = "scheda " + (tab == Integer.MIN_VALUE ? "non letta" : String.valueOf(tab)) + ": niente da fare";
        else if (!pagesOn(app) || view == null || !isMsg(shown) || msgPage == null) what = "nessuna pagina Messaggi a schermo";
        else {
            MsgProbe.Msg m = msgPage.message();
            if (m == null) what = "pagina senza messaggio";
            else {
                MsgProbe.dismiss(m);   // la pagina si aggiorna da sola (ascolto di MsgProbe)
                MsgProbe.dismissOnPhone(m);   // 11/12/2026 (l'utente): chiude sempre anche la notifica sul telefono
                what = "messaggio della pagina " + shown + " segnato come letto (e chiesto al telefono)";
            }
        }
        Diag.put("quadro.letto", "centro · modo " + mode + " · scheda "
                + (tab == Integer.MIN_VALUE ? "?" : String.valueOf(tab)) + " → " + what);
    }

    /** thread principale: pagina successiva (+1) o precedente (−1) se il joystick è sul quadro e la scheda è Navigazione */
    private void onStep(int step, int mode, int tab) {
        if (keys == null) return;   // launcher chiuso nel frattempo
        String what;
        if (chargeVisible() && mode == SWC_CLUSTER) {   // popup ricarica aperto: su/giù cambiano scheda (Ricarica ↔ Curva DC)
            if (chargeData.hasCurve) {
                chargePageIdx = 1 - chargePageIdx;
                showPage();
            }
            Diag.putQuiet("quadro.ricarica", "joystick → pagina " + chargePageIdx);
            return;
        }
        if (mode != SWC_CLUSTER) what = "joystick non sul quadro";
        else if (tab != PAGE_NAVI) what = tab == Integer.MIN_VALUE ? "scheda del quadro non letta" : "scheda " + tab;
        else what = turnPage(step);
        // il joystick sulla musica cambia il volume a ogni tocco: nel log solo i primi
        if (mode == SWC_CLUSTER || keysLogged++ < 5)
            Diag.put("quadro.joystick", (step > 0 ? "giù" : "su") + " · modo " + mode + " · scheda "
                    + (tab == Integer.MIN_VALUE ? "?" : String.valueOf(tab)) + " → " + what);
    }

    /** thread principale: pagina successiva o precedente, in giro (dopo l'ultima la prima) */
    private String turnPage(int step) {
        if (!pagesOn(app)) return "pagine spente nelle impostazioni";
        int first = hasNavPage() ? 0 : 1, count = TEST_PAGES + 1 - first;
        main.removeCallbacks(msgPopBack);   // joystick mosso: la pagina la sceglie l'utente, niente ritorno automatico
        msgPopReturn = -1;
        shown = first + Math.floorMod(shown - first + step, count);
        showPage();
        String name = shown == 0 ? (mapPage != null ? "mappa" : "frecce") : "messaggio " + shown;
        return "pagina " + name + (view == null ? " (finestra non messa)" : "");
    }

    /** indicazione nuova con la guida aperta; {@code page} = pagina del quadro (MIN_VALUE se non letta) */
    void update(NavGuide.State s, int page) {
        if (last == null) shown = 0;   // guida appena partita: si torna alle frecce
        last = s;
        if (page != lastPage) {
            lastPage = page;
            Diag.put("quadro.pagina", page == Integer.MIN_VALUE ? "non letta" : page + (page == PAGE_NAVI ? " (navigazione)" : page == PAGE_MEDIA ? " (media, da verificare)" : ""));
        }
        refresh(page == Integer.MIN_VALUE ? "pagina del quadro non letta" : "pagina " + page + " sul quadro");
    }

    /**
     * thread principale: finestra solo con la scheda Navigazione sul quadro (scheda sconosciuta: non si mette, per non
     * coprire le altre); dentro, la pagina scelta col joystick
     */
    private void refresh(String whyHidden) {
        boolean chg = chargeVisible();
        if (lastPage != PAGE_NAVI && !chg) {
            hide(whyHidden);
            msgSeen = Math.max(msgSeen, MsgProbe.newestTime());   // l'utente 22:11: si apre da sola solo se si è su Navi
            return;
        }
        if (!chg && !hasNavPage() && !pagesOn(app)) {   // senza la pagina della navigazione la finestra serve solo alle prove
            hide("pagine del joystick spente");
            return;
        }
        if (view != null && (mapPage != null) != wantMap()) hide("cambiata la scelta mappa/frecce");
        if (view == null || !view.isAttachedToWindow()) {
            if (view != null) hide("finestra staccata");
            attach();
        }
        showPage();
        popMessages();
    }

    /** thread principale, con la finestra sulla scheda Navigazione: messaggio nuovo → pagina Messaggi per 8 s */
    private void popMessages() {
        long newest = MsgProbe.newestTime();
        if (chargeOpen) {   // il popup di ricarica resta aperto: i messaggi nuovi non lo coprono
            if (newest > msgSeen) msgSeen = newest;
            return;
        }
        boolean fresh = msgSeen >= 0 && newest > msgSeen;
        if (newest > msgSeen) msgSeen = newest;
        if (!fresh || view == null || !pagesOn(app)) return;
        if (aaFront) {   // Android Auto davanti: niente apertura da sola (il messaggio resta nelle pagine col joystick)
            Diag.putQuiet("quadro.messaggio", "non aperta: Android Auto davanti");
            return;
        }
        // l'utente 14/12: la navigazione ha la precedenza sui messaggi. Con una guida attiva la pagina non si apre da sola
        // (il messaggio resta nelle pagine col joystick e nell'icona della home).
        NavGuide.State g = NavGuide.last();
        if (g != null && g.active() && android.os.SystemClock.elapsedRealtime() - g.at < NAV_BUSY_MS) {
            Diag.putQuiet("quadro.messaggio", "non aperta: navigazione attiva");
            return;
        }
        if (shown != MSG_PAGE) {   // sempre la pagina 1: il messaggio più nuovo
            if (!isMsg(shown)) msgPopReturn = shown;   // se si leggeva già un messaggio, si torna alle frecce di prima
            shown = MSG_PAGE;
            showPage();
        }
        main.removeCallbacks(msgPopBack);
        main.postDelayed(msgPopBack, MSG_POP_MS);   // un altro messaggio mentre è aperta: altri 8 s
        Diag.putQuiet("quadro.messaggio", "pagina Messaggi aperta da sola");
    }

    /** c'è la pagina 0: la mappa sempre, le frecce solo con la guida aperta */
    private boolean hasNavPage() {
        int n = navChoice(app);
        return n == NAV_MAP || (n == NAV_ARROWS && last != null);
    }

    /** thread principale: mostra la pagina {@link #shown} */
    private void showPage() {
        boolean navPage = hasNavPage();
        if (!pagesOn(app)) shown = 0;
        else if (shown == 0 && !navPage) shown = 1;
        if (view == null) return;
        if (chargeVisible() && chargePage != null) {   // popup ricarica sopra a tutto il resto
            nav.setVisibility(View.GONE);
            test.setVisibility(View.GONE);
            msgPage.setVisibility(View.GONE);
            chargePage.setVisibility(View.VISIBLE);
            int pages = chargeData.hasCurve ? 2 : 1;
            if (chargePageIdx >= pages) chargePageIdx = 0;
            chargePage.setData(chargeData, chargePageIdx, pages);
            return;
        }
        if (chargePage != null) chargePage.setVisibility(View.GONE);
        boolean zero = shown == 0, map = mapPage != null;
        nav.setVisibility(zero && !map ? View.VISIBLE : View.GONE);
        // la mappa resta sotto anche quando si vede una prova: così la superficie non sparisce e MG4Link continua
        boolean msg = isMsg(shown);
        test.setVisibility(zero || msg ? View.GONE : View.VISIBLE);
        msgPage.setVisibility(msg ? View.VISIBLE : View.GONE);
        int total = TEST_PAGES + (navPage ? 1 : 0), pos = navPage ? shown : shown - 1;
        if (zero) {
            if (!map) nav.show(last);
        } else if (msg) {
            msgPage.show(pos, total, shown - MSG_PAGE);
        } else {
            test.show(shown, pos, total);
        }
    }

    /** thread bg: rilettura della scheda del quadro, finché il launcher è aperto */
    private final Runnable tabPoll = new Runnable() {
        @Override public void run() {
            if (!tabPolling) return;
            CarProps cp = VehicleClient.carProps();
            int tab = cp != null && cp.ready() ? cp.getIntQuiet(PAGE_PROP) : Integer.MIN_VALUE;
            aaFront = AA_PKG.equals(StartGuard.topPackage(app));
            ChargeSnap cs = chargeSnap();
            main.post(() -> onTab(tab, cs));
            bg.postDelayed(this, TAB_EVERY_MS);
        }
    };

    /** thread principale: scheda riletta */
    private void onTab(int tab, ChargeSnap cs) {
        if (keys == null) return;   // launcher chiuso nel frattempo
        if (cs != null) onCharge(cs);
        if (tab != lastPage) {
            lastPage = tab;
            Diag.put("quadro.pagina", tab == Integer.MIN_VALUE ? "non letta" : tab + (tab == PAGE_NAVI ? " (navigazione)" : tab == PAGE_MEDIA ? " (media, da verificare)" : ""));
        }
        refresh(tab == Integer.MIN_VALUE ? "pagina del quadro non letta" : "pagina " + tab + " sul quadro");
    }

    /** guida finita o launcher chiuso */
    void hide(String why) {
        FrameLayout v = view;
        view = null;
        nav = null;
        test = null;
        msgPage = null;
        chargePage = null;
        mapPage = null;
        if (v != null && wm != null) {
            try {
                wm.removeViewImmediate(v);
            } catch (RuntimeException e) {
                Diag.error("quadro.finestra", "togliere: " + e);
            }
            state("tolta (" + why + ")");
        }
        wm = null;
        displayId = -1;
    }

    /** guida finita: via la finestra; al prossimo viaggio si riprova e si riscrive l'eventuale errore */
    void end(String why) {
        last = null;
        failedLogged = false;
        if (keys == null) hide(why);
        else refresh(why);   // sulla scheda Navigazione restano le pagine di prova
    }

    /** alla chiusura: finestra e ascoltatore degli schermi */
    void stop() {
        if (current == this) current = null;
        hide("chiusura del launcher");
        if (keys != null) {
            try {
                app.unregisterReceiver(keys);
            } catch (RuntimeException e) {
                Diag.error("quadro.joystick", "togliere l'ascolto: " + e);
            }
            keys = null;
        }
        tabPolling = false;
        chargeOpen = false;
        chgSince = idleSince = 0;
        chgIdleSeen = chgShown = false;
        bg.removeCallbacks(tabPoll);
        if (listening && dm != null) dm.unregisterDisplayListener(displays);
        listening = false;
        main.removeCallbacksAndMessages(null);
        last = null;
    }

    private void attach() {
        if (dm == null) dm = (DisplayManager) app.getSystemService(Context.DISPLAY_SERVICE);
        if (dm == null) return;
        if (!listening) {
            dm.registerDisplayListener(displays, main);
            listening = true;
        }
        Display d = clusterDisplay();
        if (d == null) {
            state("nessuno schermo del quadro visibile al launcher");
            return;
        }
        Point sz = new Point();
        d.getRealSize(sz);
        int side = Math.max(0, Math.min(SIDE, Math.min(sz.x, sz.y)));
        int x = sz.x >= OFF_X + side ? OFF_X + (sz.x - OFF_X - side) / 2 : (sz.x - side) / 2;
        int y = sz.y >= OFF_Y + side ? OFF_Y + (sz.y - OFF_Y - side) / 2 : (sz.y - side) / 2;
        Context dc = app.createDisplayContext(d);
        WindowManager w = (WindowManager) dc.getSystemService(Context.WINDOW_SERVICE);
        // prima il tipo «overlay» (permesso SYSTEM_ALERT_WINDOW), poi quello di sistema (INTERNAL_SYSTEM_WINDOW)
        @SuppressWarnings("deprecation")
        int[] types = {WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.TYPE_SYSTEM_ERROR};
        StringBuilder errors = new StringBuilder();
        boolean withMap = wantMap();
        for (int type : types) {
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(side, side, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    withMap ? PixelFormat.TRANSLUCENT : PixelFormat.OPAQUE);   // la SurfaceView della mappa fa un buco
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = x;
            lp.y = y;
            lp.setTitle("Rivela quadro");
            FrameLayout v = new FrameLayout(dc);
            ClusterNavView n = new ClusterNavView(dc);
            ClusterPageTest t = new ClusterPageTest(dc);
            ClusterPageMsg mp = new ClusterPageMsg(dc);
            mp.setVisibility(View.GONE);
            ClusterPageCharge cg = new ClusterPageCharge(dc);
            cg.setVisibility(View.GONE);
            ClusterPageMap m = withMap ? new ClusterPageMap(dc) : null;
            v.addView(n, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            if (m != null)
                v.addView(m, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            v.addView(t, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            v.addView(mp, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            v.addView(cg, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            try {
                w.addView(v, lp);
                view = v;
                nav = n;
                test = t;
                msgPage = mp;
                chargePage = cg;
                mapPage = m;
                wm = w;
                displayId = d.getDisplayId();
                failedLogged = false;
                state("messa sullo schermo " + displayId + " (" + sz.x + "×" + sz.y + ") in " + x + "," + y + ", lato " + side
                        + ", tipo " + type);
                // le misure arrivano al primo layout: si disegna l'indicazione appena c'è
                v.post(() -> {
                    if (view == v) showPage();
                });
                return;
            } catch (RuntimeException e) {
                errors.append(errors.length() == 0 ? "" : " | ").append("tipo ").append(type).append(": ").append(e);
            }
        }
        if (!failedLogged) {   // una volta per viaggio: a ogni indicazione si riprova senza riempire il log
            failedLogged = true;
            Diag.error("quadro.finestra", "non messa: " + errors);
        }
    }

    /** schermo del quadro: l'1 se c'è, altrimenti il primo schermo non principale che non sia virtuale */
    private Display clusterDisplay() {
        Display[] all;
        try {
            all = dm.getDisplays();
        } catch (RuntimeException e) {
            Diag.error("quadro.schermi", e.toString());
            return null;
        }
        if (!screensLogged) {
            screensLogged = true;
            StringBuilder b = new StringBuilder();
            Point p = new Point();
            for (Display d : all) {
                d.getRealSize(p);
                b.append(b.length() == 0 ? "" : "; ").append(d.getDisplayId()).append(" «").append(d.getName()).append("» ")
                        .append(p.x).append('×').append(p.y).append(" flag ").append(d.getFlags());
            }
            Diag.put("quadro.schermi", b.length() == 0 ? "nessuno" : b.toString());
        }
        for (Display d : all) if (d.getDisplayId() == 1) return d;
        for (Display d : all) {
            String n = String.valueOf(d.getName()).toLowerCase(java.util.Locale.ROOT);
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY && !n.contains("virtual") && !n.contains("-vd")) return d;
        }
        return null;
    }

    /** lo schermo del quadro può arrivare dopo, sparire o staccare la finestra quando si «addormenta» */
    private final DisplayManager.DisplayListener displays = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) {
            if (view == null && (lastPage == PAGE_NAVI || chargeVisible())) refresh("");
        }

        @Override public void onDisplayRemoved(int id) {
            if (id == displayId) hide("schermo " + id + " tolto");
        }

        @Override public void onDisplayChanged(int id) {
            if (id != displayId || view == null || view.isAttachedToWindow()) return;
            hide("staccata dopo un cambio dello schermo");
            if (lastPage == PAGE_NAVI || chargeVisible()) refresh("");
        }
    };

    /** la mappa sta sotto solo con la scelta «mappa» e la scheda Navigazione (col popup su altre schede non si presta il video) */
    private boolean wantMap() {
        return navChoice(app) == NAV_MAP && lastPage == PAGE_NAVI;
    }

    /** popup ricarica aperto e nel posto scelto (solo Navigazione, solo Media, oppure ogni scheda) */
    private boolean chargeVisible() {
        if (!chargeOpen) return false;
        int where = chargeWhere(app);
        return where == CHARGE_ON_ALL || lastPage == (where == CHARGE_ON_MEDIA ? PAGE_MEDIA : PAGE_NAVI);
    }

    /** thread bg: stato della ricarica dall'auto e dati del popup; null se l'auto non risponde */
    private ChargeSnap chargeSnap() {
        VehicleClient vc = VehicleClient.instance;
        VehicleClient.State st = vc == null ? null : vc.last();
        if (st == null || !st.connected) return null;
        ChargeSnap z = new ChargeSnap();
        z.charging = VehicleClient.isCharging(st);
        z.plug = VehicleClient.plugMode(st);
        ClusterPageCharge.Data d = z.d;
        Boolean plugDc = FastCharge.plugDc();   // tipo di presa dell'auto, come la schermata Energia
        d.dc = plugDc != null ? plugDc : st.chargingStatus == 10;
        d.hasCurve = d.dc;
        d.soc = st.soc >= 0 && st.soc <= 100 ? Math.round(st.soc) : -1;
        d.limit = st.chargeLimit >= 40 && st.chargeLimit <= 100 ? st.chargeLimit : -1;
        d.kw = st.chargeKw;
        d.minutes = st.predictMinutes;
        // kWh ricaricati: solo col cavo e con la ricarica vista dall'inizio (come la schermata Energia)
        d.kwh = z.plug == 1 && EnergyMonitor.addedValid() ? EnergyMonitor.addedKwh() : Float.NaN;
        if (chargeOpen && chargePageIdx == 1 && d.dc) {
            FastCharge.Session fs = FastCharge.shown();
            if (fs != null && fs.n > 0) {
                d.n = fs.n;
                d.t = fs.t;
                d.curveKw = fs.kw;
                d.curveSoc = fs.soc;
                d.peakKw = fs.kwMax;
                d.avgKw = fs.avgKw();
            }
        }
        return z;
    }

    /**
     * thread principale, ogni secondo: apre il popup quando la ricarica è stabile da {@link #CHARGE_OPEN_MS}, una volta
     * per cavo; lo chiude solo quando la ricarica finisce (non in carica da {@link #CHARGE_CLOSE_MS})
     */
    private void onCharge(ChargeSnap z) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (!chargeOn(app)) {
            if (chargeOpen) closeCharge("spento nelle impostazioni");
            return;
        }
        if (z.charging) {
            idleSince = 0;
            if (chgSince == 0) chgSince = now;
            // se la ricarica era già in corso all'avvio del launcher (nessun momento «fermo» visto) non si apre
            if (!chargeOpen && chgIdleSeen && !chgShown && now - chgSince >= CHARGE_OPEN_MS) {
                chargeOpen = true;
                chgShown = true;
                chargePageIdx = 0;
                Diag.put("quadro.ricarica", "popup aperto: " + (z.d.dc ? "DC" : "AC") + " · batteria " + z.d.soc + "% · "
                        + z.d.kw + " kW · limite " + z.d.limit + "% · minuti " + z.d.minutes);
            }
        } else {
            chgSince = 0;
            chgIdleSeen = true;
            if (idleSince == 0) idleSince = now;
            long away = now - idleSince;
            if (chargeOpen && away >= CHARGE_CLOSE_MS) closeCharge("ricarica finita (stato non in carica da " + away / 1000 + " s)");
            if ((z.plug != 1 && away >= CHARGE_REARM_UNPLUG_MS) || away >= CHARGE_REARM_IDLE_MS) chgShown = false;
        }
        if (chargeOpen) {
            // pagina della curva: i punti arrivano dal giro bg solo quando la pagina è aperta, si tengono quelli di prima
            if (z.d.n == 0 && chargeData.n > 0 && z.d.dc) {
                z.d.n = chargeData.n;
                z.d.t = chargeData.t;
                z.d.curveKw = chargeData.curveKw;
                z.d.curveSoc = chargeData.curveSoc;
                z.d.peakKw = chargeData.peakKw;
                z.d.avgKw = chargeData.avgKw;
            }
            chargeData = z.d;
            refresh("");
        }
    }

    private void closeCharge(String why) {
        chargeOpen = false;
        chargePageIdx = 0;
        Diag.put("quadro.ricarica", "popup chiuso: " + why);
        refresh("popup ricarica chiuso");
    }

    private void state(String s) {
        if (s.equals(lastState)) return;
        lastState = s;
        Diag.put("quadro.finestra", s);
    }
}
