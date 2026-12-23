package com.mg4.launcher.svc;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;

/**
 * Servizio di accessibilità del launcher. Android lo collega all'accensione, prima di BOOT_COMPLETED: così la home
 * MG aperta dal firmware si sostituisce prima. Cosa fa (nient'altro):
 * <ul>
 * <li>quale app passa in primo piano (TYPE_WINDOW_STATE_CHANGED) → StartGuard, PhoneKey;</li>
 * <li>tutti gli eventi anche al pannello clima del SystemUI (SysHvacPanel), se il firmware lo ha;</li>
 * <li>tocco sulla casetta del dock di sistema (TYPE_VIEW_CLICKED dalla SystemUI) → Home;</li>
 * <li>tasti del volante: registro nel log, tasto voce, joystick e tasti media (mai bloccati);</li>
 * <li>Indietro di sistema e finestre sopra le altre app per VideoGuard;</li>
 * <li>si rimette da solo nell'elenco dei servizi attivi se un'altra app lo toglie.</li>
 * </ul>
 * Nome e package ({@code .svc.BootAccessibility}) sono registrati nelle impostazioni dell'auto: non vanno cambiati.
 */
public final class BootAccessibility extends AccessibilityService {
    private static final long EXPIRY_CHECK_MS = 30 * 60_000L;
    private final Handler h = new Handler(Looper.getMainLooper());

    // ---- parte statica: il servizio visto dal resto del launcher ------------------------------------------------

    /** Il servizio collegato (null se spento o firmware sbagliato): VideoGuard lo usa per le finestre sopra le app. */
    private static volatile BootAccessibility current;

    public static android.accessibilityservice.AccessibilityService active() {
        return current;
    }

    /** Preme Indietro come il tasto di sistema; false se il servizio non c'è o il comando non parte. */
    public static boolean globalBack() {
        BootAccessibility svc = current;
        if (svc == null) return false;
        try {
            return svc.performGlobalAction(GLOBAL_ACTION_BACK);
        } catch (Throwable t) {
            return false;   // servizio appena chiuso: chi chiama ha già la sua riserva
        }
    }

    /**
     * 0.9.6: tiene d'occhio l'elenco dei servizi di accessibilità e, se un'altra app ci toglie, ci rimette
     * (al massimo 5 volte ogni 10 minuti). Una sola osservazione per processo, che vive quanto il processo.
     */
    public static synchronized void watchList(Context ctx) {
        if (ListGuard.watching) return;
        ListGuard.watching = true;
        ListGuard.observe(ctx.getApplicationContext());
    }

    /** Si scrive tra i servizi attivi (WRITE_SECURE_SETTINGS, firma platform), lasciando com'erano gli altri. */
    public static void ensureEnabled(Context c) {
        try {
            ListGuard.enable(c);
        } catch (Throwable t) {
            Diag.put("avvio.accessibilita", "errore: " + t);
        }
    }

    /** Elenco dei servizi di accessibilità nelle impostazioni protette (Settings.Secure). */
    private static final class ListGuard {
        static final long WINDOW_MS = 10 * 60_000L;
        static final int MAX_READDS = 5;
        static volatile boolean watching;
        /** istanti (elapsedRealtime) delle ultime volte che ci si è rimessi; solo dal thread principale */
        static final java.util.ArrayDeque<Long> readdTimes = new java.util.ArrayDeque<>();

        private ListGuard() {}

        static String me(Context c) {
            return new ComponentName(c, BootAccessibility.class).flattenToString();
        }

        static String list(Context c) {
            return Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        }

        static void observe(Context app) {
            try {
                android.database.ContentObserver obs = new android.database.ContentObserver(new Handler(Looper.getMainLooper())) {
                    @Override
                    public void onChange(boolean selfChange) {
                        onListChanged(app);
                    }
                };
                app.getContentResolver().registerContentObserver(
                        Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, obs);
            } catch (Throwable t) {
                Diag.put("avvio.accessibilitaTolta", "controllo non disponibile: " + t);
            }
        }

        static void onListChanged(Context app) {
            if (!StartGuard.unlocked(app) || !HomeMode.active(app)) return;
            String cur = list(app);
            // qui basta «contiene», come prima; il confronto esatto voce per voce lo fa enable()
            if (cur != null && cur.toLowerCase().contains(me(app).toLowerCase())) return;
            long now = android.os.SystemClock.elapsedRealtime();
            Long oldest;
            while ((oldest = readdTimes.peekFirst()) != null && now - oldest > WINDOW_MS) readdTimes.removeFirst();
            if (readdTimes.size() >= MAX_READDS) {
                Diag.put("avvio.accessibilitaTolta", "tolta di nuovo da un'altra app: smetto per 10 minuti");
                return;
            }
            readdTimes.addLast(now);
            Diag.put("avvio.accessibilitaTolta", "un'altra app l'aveva tolta (elenco: " + cur + "): rimessa");
            ensureEnabled(app);
        }

        static void enable(Context c) {
            android.content.ContentResolver cr = c.getContentResolver();
            String me = me(c);
            String cur = list(c);
            boolean listed = false;
            if (!TextUtils.isEmpty(cur)) {
                for (String entry : cur.split(":")) {
                    if (entry.equalsIgnoreCase(me)) {
                        listed = true;
                        break;
                    }
                }
            }
            if (listed && Settings.Secure.getInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1) {
                String state = StartGuard.a11yConnected ? "attivo" : "abilitato, in attesa di collegamento";
                Diag.put("avvio.accessibilita", state);
                return;
            }
            // si aggiunge in coda, gli altri servizi restano com'erano
            String updated = TextUtils.isEmpty(cur) ? me : cur + ":" + me;
            if (!listed) Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated);
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            Diag.put("avvio.accessibilita", "attivato ora");
        }
    }

    // ---- ciclo di vita del servizio ------------------------------------------------------------------------------

    /** i due controlli tardivi dell'avvio (StartGuard.lateCheck), in ms dall'avvio vero */
    private static final long[] LATE_CHECKS_MS = {8000, 20000};

    /** avvio vero fatto (una sola volta, a utente sbloccato) */
    private boolean started;
    /** 0.9.6: il firmware ha il pannello clima nel SystemUI */
    private boolean hvacPanel;
    /** ricevitori registrati da questo servizio (null = non registrato), tolti in onDestroy */
    private BroadcastReceiver unlockReceiver, screenOnReceiver;

    /** scadenza del modo home, ricontrollata ogni 30 minuti finché il servizio vive */
    private final Runnable expiryTick = this::checkExpiryAndRepeat;

    private void checkExpiryAndRepeat() {
        HomeMode.checkExpiry(this);
        h.postDelayed(expiryTick, EXPIRY_CHECK_MS);
    }

    /** ricevitore che fa solo {@code action} col contesto ricevuto (i due ricevitori di questo servizio) */
    private static BroadcastReceiver receiverFor(java.util.function.Consumer<Context> action) {
        return new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) { action.accept(c); }
        };
    }

    @Override
    protected void onServiceConnected() {
        if (!Firmware.wrong(this)) {
            connectedOnSwi68();
            return;
        }
        Diag.put("avvio.accessibilita", "inattivo (firmware non SWI68)");
    }

    /**
     * Servizio collegato su una SWI68. Correzione definitiva 1.0.1.144: fino allo sblocco dell'utente qui niente che legga
     * le preferenze normali; quello che le legge sta in start(), che parte subito se l'utente è già sbloccato oppure
     * all'arrivo di USER_UNLOCKED (0.8.7-beta).
     */
    private void connectedOnSwi68() {
        StartGuard.markA11y();   // per primo: ora del collegamento nei tempi d'avvio
        CrashGuard.install(this);  // il contatore dei crash prima di tutto il resto
        current = this;
        hvacPanel = SysHvacPanel.supported(this);
        if (hvacPanel) SysHvacPanel.bind(this);
        watchList(this);
        if (!StartGuard.unlocked(this)) {
            Diag.put("avvio.accessibilita", "collegato prima dello sblocco: aspetto lo sblocco");
            waitForUnlock();
        }
        // anche se lo sblocco è arrivato proprio mentre ci si registrava (start() parte una volta sola)
        if (StartGuard.unlocked(this)) start();
    }

    /** si mette in ascolto dello sblocco dell'utente; il receiver si toglie alla chiusura del servizio */
    private void waitForUnlock() {
        BroadcastReceiver onUnlock = receiverFor(c -> {
            Diag.put("avvio.accessibilita", "utente sbloccato: avvio");
            start();
        });
        IntentFilter unlocked = new IntentFilter(Intent.ACTION_USER_UNLOCKED);
        try {
            registerReceiver(onUnlock, unlocked);
        } catch (Throwable t) {
            Diag.put("avvio.accessibilitaSblocco", "attesa dello sblocco non registrata: " + t);
            return;
        }
        unlockReceiver = onUnlock;
    }

    /** Avvio vero e proprio, a utente sbloccato; le chiamate dopo la prima non fanno nulla. */
    private void start() {
        // si segna subito come avviato: una seconda chiamata (sblocco arrivato due volte) esce qui
        boolean first = !started;
        started = true;
        if (!first) return;
        StartGuard.a11yConnected = true;
        Diag.put("avvio.accessibilita", "attivo");
        // 1.0.1.144: «Ciao MG» legge le impostazioni, quindi solo qui (prima faceva crashare ogni accensione)
        VoceParola.aggiorna(this);
        HomeMode.checkExpiry(this);
        StartGuard.openWindow(this, "accensione");
        StartGuard.onForeground(this, StartGuard.topPackage(this));   // la home MG può essere già davanti
        listenScreenOn();
        WheelVolume.start(this);   // 23/12/2026: volume dal volante senza la barra MG
        UsbWatch.start(this);   // chat D 28-29/11: chiavetta USB → log e nostri lettori
        h.postDelayed(expiryTick, EXPIRY_CHECK_MS);
        // 0.9.6: avvio sicuro riconfermato a ogni accensione (HomeLock vuole un thread di lavoro)
        new Thread(() -> HomeLock.apply(this, "accensione"), "mg4-homelock").start();
        // se la home MG non compare, StartGuard apre comunque il launcher
        for (long ms : LATE_CHECKS_MS) h.postDelayed(() -> StartGuard.lateCheck(this), ms);
    }

    /** Schermo riacceso: si ricontrolla la scadenza del modo home e si riapre la finestra dell'avvio. */
    private void listenScreenOn() {
        BroadcastReceiver r = receiverFor(c -> {
            HomeMode.checkExpiry(c);
            StartGuard.openWindow(c, "risveglio schermo");
        });
        try {
            registerReceiver(r, new IntentFilter(Intent.ACTION_SCREEN_ON));
            screenOnReceiver = r;
        } catch (Throwable t) {
            Diag.put("avvio.accessibilitaSchermo", "risveglio dello schermo non registrato: " + t);
        }
    }

    private void unregister(BroadcastReceiver r) {
        if (r == null) return;
        try {
            unregisterReceiver(r);
        } catch (Throwable t) {
            Diag.put("avvio.accessibilitaChiusura", "ricevitore non tolto: " + t);
        }
    }

    /** nessun feedback da interrompere: il servizio non parla e non vibra */
    @Override
    public void onInterrupt() { }

    // ---- eventi delle finestre --------------------------------------------------------------------------------

    /** dopo che il launcher passa davanti (con la finestra dell'avvio aperta) si ricontrolla chi è davanti */
    private static final long OURS_RECHECK_MS = 5200;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        // il servizio gira nel processo del launcher: un errore non gestito qui chiuderebbe anche la home
        try {
            dispatch(e);
        } catch (Throwable t) {
            Diag.error("avvio.accessibilita", t.toString());
        }
    }

    private void dispatch(AccessibilityEvent e) {
        // 0.9.6: il pannello clima vede tutti gli eventi (anche TYPE_WINDOWS_CHANGED e anche prima dello sblocco)
        if (hvacPanel) SysHvacPanel.onEvent(this, e);
        if (e == null) return;
        if (UsbWatch.watching()) UsbWatch.onEvent(this, e);   // chat D 28-29/11: finestre dopo una chiavetta
        CharSequence from = e.getPackageName();
        if (from == null) return;
        int type = e.getEventType();
        if (type == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            dockHomeTapped(e, from);
        } else if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            windowInFront(from.toString());
        }
    }

    /** Un'app è passata in primo piano. */
    private void windowInFront(String pkg) {
        if (!started || !StartGuard.a11yConnected) return;   // firmware sbagliato o utente non ancora sbloccato
        StartGuard.onForeground(this, pkg);
        PhoneKey.onForeground(this, pkg);   // chat D 21/11: tasto cornetta del volante → nostro Telefono
        // il launcher deve restare davanti 5 s: si ricontrolla senza aspettare un altro evento
        if (pkg.equals(getPackageName()) && StartGuard.windowOpen()) {
            h.postDelayed(() -> StartGuard.onForeground(this, StartGuard.topPackage(this)), OURS_RECHECK_MS);
        }
    }

    // ---- casetta del dock di sistema (1.0.0, punto 1) ------------------------------------------------------------
    //
    // Nella SystemUI SWI68 (com.android.systemui.saicmotor.dock.DockBar.bindHomeButton) la casetta del dock apre
    // sempre com.saicmotor.hmi.launcher/.ui.MainActivity, la home MG, senza chiedere quale sia la home predefinita.
    // Con l'avvio sicuro quella home è spenta e il tocco resterebbe senza effetto. La SystemUI non si può cambiare:
    // si riconosce il tocco dal testo della voce «Home» del dock (preso dalle risorse della SystemUI, così vale in
    // tutte le lingue dell'auto) e, se poco dopo il launcher non è davanti, si preme Home col servizio.

    private static final String SYSTEMUI = "com.android.systemui";
    private static final long DOCK_HOME_WAIT_MS = 400;
    private String dockHomeText;
    private boolean dockHomeTextLooked;

    /** testo della voce Home del dock nella lingua dell'auto; cercato una volta sola, null se non c'è */
    private String dockHomeText() {
        if (!dockHomeTextLooked) {
            dockHomeTextLooked = true;
            try {
                android.content.res.Resources res = getPackageManager().getResourcesForApplication(SYSTEMUI);
                int id = res.getIdentifier("dock_home_name", "string", SYSTEMUI);
                if (id != 0) dockHomeText = res.getString(id);
                else Diag.put("home.tastoTouchTesto", "la SystemUI non ha dock_home_name");
            } catch (Throwable t) {
                // firmware senza SystemUI leggibile: la casetta resta gestita solo dalla SystemUI
                Diag.put("home.tastoTouchTesto", "testo della casetta non letto: " + t);
            }
        }
        return dockHomeText;
    }

    private void dockHomeTapped(AccessibilityEvent e, CharSequence from) {
        if (!started || !StartGuard.a11yConnected) return;
        if (!SYSTEMUI.contentEquals(from)) return;
        String label = dockHomeText();
        java.util.List<CharSequence> texts = e.getText();
        // il primo testo può essere null: TextUtils.equals lo regge (contentEquals cadeva con un NPE)
        if (label == null || texts == null || texts.isEmpty() || !TextUtils.equals(label, texts.get(0))) return;
        if (oursInFront()) return;
        h.postDelayed(() -> {
            if (oursInFront()) return;   // l'avvio diretto è arrivato da solo
            boolean ok = performGlobalAction(GLOBAL_ACTION_HOME);
            Diag.put("home.tastoTouch", "casetta del dock toccata, l'avvio diretto alla home MG non è arrivato · Home "
                    + (ok ? "premuto" : "non riuscito"));
        }, DOCK_HOME_WAIT_MS);
    }

    private boolean oursInFront() {
        return getPackageName().equals(StartGuard.topPackage(this));
    }

    // ---- tasti del volante (versione privata: si registrano nel log; nessun tasto viene bloccato) ------------------

    /** 1.0.1.11: il joystick destro dell'MG4 manda codici propri (KEYCODE_SWC_*) */
    private static final int SWC_LEFT = 299, SWC_RIGHT = 300, SWC_CENTER = 301;
    private static final int KEYS_KEPT = 10;
    /** ultimi tasti premuti, il più recente in cima (tasti.elenco); solo dal thread principale */
    private final java.util.ArrayDeque<String> recentKeys = new java.util.ArrayDeque<>();

    @Override
    protected boolean onKeyEvent(android.view.KeyEvent e) {
        try {
            routeKey(e);
        } catch (Throwable t) {
            Diag.put("tasti.errore", t.toString());
        }
        try {
            // 03/12/2026 (chat B): la stella del volante messa su «One pedal» è nostra (non prosegue); gli altri tasti sì
            if (StarKeys.onKey(this, e)) return true;
        } catch (Throwable t) {
            Diag.put("volante.onePedal.errore", t.toString());
        }
        try {
            // 23/12/2026: volume della musica dal volante, scritto da noi così la barra MG non si apre
            if (WheelVolume.onKey(this, e)) return true;
        } catch (Throwable t) {
            Diag.put("volume.volante.errore", t.toString());
        }
        try {
            // chat D 11/12: joystick tenuto premuto con la radio FM = sintonia manuale a passi di 0,1 MHz (tasto consumato)
            int code = e.getKeyCode();
            if (e.getAction() == android.view.KeyEvent.ACTION_DOWN && (code == SWC_LEFT || code == SWC_RIGHT)
                    && MediaClient.fmWheelFromAccessibility(code == SWC_RIGHT, e.getRepeatCount())) return true;
        } catch (Throwable t) {
            Diag.put("volante.sintonia.errore", t.toString());
        }
        return false;   // il tasto prosegue verso l'auto
    }

    private void routeKey(android.view.KeyEvent e) {
        int code = e.getKeyCode();
        int action = e.getAction();
        if (action == android.view.KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            noteKey(e);
            // 1.0.1.12: per il volante si agisce alla pressione: il rilascio arriva dal bus dell'auto con ritardi
            // variabili e spesso superava la soglia della pressione lunga, così il salto si perdeva
            if (code == Voce.TASTO_VOCE) {
                Voce.onVoiceKey(this);   // tasto voce del volante → nostro assistente vocale
            } else if (code == SWC_LEFT || code == SWC_RIGHT) {
                MediaClient.wheelKeyFromAccessibility(code == SWC_RIGHT, true);   // frecce: brano/stazione
            } else if (code == SWC_CENTER) {
                MediaClient.centerKeyFromAccessibility();   // chat D: play/pausa della radio online
                ClusterWindow.centerKey();   // chat T: messaggio letto sul quadro (solo con joystick sul quadro)
            }
        } else if (action == android.view.KeyEvent.ACTION_UP && isMediaSkip(code) && shortPress(e)) {
            // tasti media standard: riserva al broadcast (MediaClient evita il doppio salto)
            MediaClient.wheelKeyFromAccessibility(code == android.view.KeyEvent.KEYCODE_MEDIA_NEXT, false);
        }
    }

    private static boolean isMediaSkip(int code) {
        return code == android.view.KeyEvent.KEYCODE_MEDIA_NEXT || code == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS;
    }

    /**
     * Pressione breve vera: non annullata, non lunga e sotto la soglia di Android (circa 500 ms), più corta di quella
     * dell'auto: una pressione che per l'auto è «avanti veloce» qui non diventa mai un salto.
     */
    private static boolean shortPress(android.view.KeyEvent e) {
        return !e.isCanceled()
                && (e.getFlags() & android.view.KeyEvent.FLAG_LONG_PRESS) == 0
                && e.getEventTime() - e.getDownTime() < android.view.ViewConfiguration.getLongPressTimeout();
    }

    /** Scrive il tasto in tasti.ultimo e in tasti.elenco (per capire quali tasti del volante arrivano ad Android). */
    private void noteKey(android.view.KeyEvent e) {
        int code = e.getKeyCode();
        String what = android.view.KeyEvent.keyCodeToString(code) + " (" + code + ", scan " + e.getScanCode()
                + ", disp " + e.getDeviceId() + ", sorg 0x" + Integer.toHexString(e.getSource()) + ")";
        // formato creato a ogni tasto: così segue il fuso orario dell'auto anche se cambia
        String at = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date());
        recentKeys.addFirst(at + " " + what);
        while (recentKeys.size() > KEYS_KEPT) recentKeys.removeLast();
        Diag.put("tasti.ultimo", what);
        Diag.put("tasti.elenco", TextUtils.join("\n", recentKeys));
    }

    @Override
    public void onDestroy() {
        current = null;
        StartGuard.a11yConnected = false;
        h.removeCallbacksAndMessages(null);   // scadenza, controlli tardivi, ricontrollo dei 5 s, casetta del dock
        unregister(screenOnReceiver);
        screenOnReceiver = null;
        unregister(unlockReceiver);
        unlockReceiver = null;
        UsbWatch.stop(this);
        WheelVolume.stop();
        super.onDestroy();
    }
}
