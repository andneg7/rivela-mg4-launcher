package com.mg4.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.apps.AppCatalog;
import com.mg4.launcher.apps.IconStyler;
import com.mg4.launcher.svc.AaNav;
import com.mg4.launcher.svc.Abrp;
import com.mg4.launcher.svc.BootAccessibility;
import com.mg4.launcher.svc.DataWatch;
import com.mg4.launcher.svc.BootWatcher;
import com.mg4.launcher.svc.CarFeatures;
import com.mg4.launcher.svc.CarRims;
import com.mg4.launcher.svc.ConnClient;
import com.mg4.launcher.svc.CrashGuard;
import com.mg4.launcher.svc.Demo;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.EnergyMonitor;
import com.mg4.launcher.svc.Firmware;
import com.mg4.launcher.svc.FrameStats;
import com.mg4.launcher.svc.HangGuard;
import com.mg4.launcher.svc.HomeDefault;
import com.mg4.launcher.svc.HomeLock;
import com.mg4.launcher.svc.HomeMode;
import com.mg4.launcher.svc.KeySound;
import com.mg4.launcher.svc.LogUploader;
import com.mg4.launcher.svc.AnonReport;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.NavClient;
import com.mg4.launcher.svc.NetPriority;
import com.mg4.launcher.svc.Obd;
import com.mg4.launcher.svc.PhoneCalls;
import com.mg4.launcher.svc.PhoneKey;
import com.mg4.launcher.svc.QuickControls;
import com.mg4.launcher.svc.RemoteQuiet;
import com.mg4.launcher.svc.StartGuard;
import com.mg4.launcher.svc.StorageHealth;
import com.mg4.launcher.svc.Updater;
import com.mg4.launcher.svc.VehicleClient;
import com.mg4.launcher.svc.VideoGuard;
import com.mg4.launcher.svc.VoceGuida;
import com.mg4.launcher.svc.VolumeWatcher;
import com.mg4.launcher.svc.WifiQuick;
import com.mg4.launcher.ui.AppsView;
import com.mg4.launcher.ui.Car3DView;
import com.mg4.launcher.ui.Confirm;
import com.mg4.launcher.ui.HomeHost;
import com.mg4.launcher.ui.HomeScreen;
import com.mg4.launcher.ui.NewHomeView;
import com.mg4.launcher.ui.NightFade;
import com.mg4.launcher.ui.WallRotation;
import com.mg4.launcher.ui.Pager;
import com.mg4.launcher.ui.Prefs;
import com.mg4.launcher.ui.QuickPanel;
import com.mg4.launcher.ui.ReminderPopup;
import com.mg4.launcher.ui.SafeHome;
import com.mg4.launcher.ui.SettingsView;
import com.mg4.launcher.ui.Theme;
import com.mg4.launcher.ui.Ui;
import com.mg4.launcher.ui.Walls;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * La home di Rivela (riscritta il 29/11/2026, stesso comportamento): crea l'interfaccia, collega i servizi dell'auto e
 * fa da {@link HomeHost}, {@link AppsView.Host} e {@link SettingsView.Host}.
 */
public final class MainActivity extends Activity implements HomeHost, AppsView.Host, SettingsView.Host {

    /** schermo intero: via barra di stato e dock MG (la SystemUI SAIC rispetta i flag di Android) */
    private static final int IMMERSIVE = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;

    /** tempi in ms */
    private static final long DIAG_FIRST = 15_000, DIAG_EVERY = 60_000;
    private static final long UPDATE_FIRST = 90_000, UPDATE_EVERY = 6 * 60 * 60 * 1000L;
    private static final long WIFI_GAP = 10 * 60 * 1000L;   // fra due controlli degli aggiornamenti, almeno 10 minuti
    private static final long SKY_EVERY = 30_000L;
    private static final String SEEN_LAUNCHERS = "altriLauncherVisti";

    // collegamenti con l'auto (veicolo, media, navigazione, rete), app installate, aggiornamenti e log
    private VehicleClient vehicle;
    private MediaClient media;
    private NavClient nav;
    private ConnClient conn;
    private Prefs prefs;
    private AppCatalog catalog;
    private LogUploader logs;
    /** 03/12/2026 (Chat N): rapporti anonimi, solo nel build pubblico (nel build dell'utente non fa niente) */
    private AnonReport anon;
    private Updater updater;
    private QuickControls quick;
    /** solo sull'emulatore: dati finti al posto dell'auto */
    private Demo demo;

    // viste
    private FrameLayout root;
    private Theme theme;
    private HomeScreen home;
    private Pager pager;
    /** quello che sta sotto: il Pager da solo, oppure Pager + barra fissa della home nuova */
    private View pageHost;
    private AppsView apps;
    private SettingsView settings;
    private QuickPanel quickPanel;

    // stato
    /** versione SWI68 su un altro firmware: solo l'avviso, nessun servizio */
    private boolean wrongFirmware;
    /** true fra onResume e onPause: il tasto Home arriva con il launcher già davanti */
    private boolean inFront;
    private boolean officinaAsked;
    private int lastUiMode;
    private volatile long lastUpdateCheck;
    private ConnectivityManager.NetworkCallback wifiListener;
    /** miscela giorno/notte già messa sullo sfondo (-1 = ancora nessuna) */
    private float skyMix = -1f;

    // gesti dai bordi
    private float topStartY = -1;
    private float topStartX = -1;
    private float sideStartX = -1, sideStartY;
    private boolean sideSwiped;
    private int sideClosestX = Integer.MAX_VALUE;

    // ---- avvio ---------------------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        CarRims.init(this);   // 22/11/2026: cerchi scelti (X-Power) prima di disegnare l'auto
        // finestra a 32 bit, altrimenti le sfumature dello sfondo fanno gradini
        getWindow().setFormat(PixelFormat.RGBA_8888);
        prefs = new Prefs(this);
        L.init(this, prefs.language());
        // schermo intero già al primo disegno: la finestra non cambia misura durante l'avvio
        getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE);
        // sull'emulatore parte la demo e non compare l'avviso del firmware
        boolean demoMode = Demo.wanted(this);
        if (!demoMode && Firmware.wrong(this)) {
            startWrongFirmware();
            return;
        }
        createServices();
        createWindow();
        listenToServices();
        if (demoMode) {
            startDemo();
            return;
        }
        // i servizi si collegano dopo il primo disegno: la home si vede subito, già alla misura giusta
        root.post(this::connectServices);
        startGuards();
        registerReceivers();
        root.postDelayed(saveDiag, DIAG_FIRST);
        // primo controllo degli aggiornamenti quando la radio ha finito di caricare
        root.postDelayed(autoCheck, UPDATE_FIRST);
        watchWifiForUpdates();
    }

    /** radio non SWI68: solo l'avviso e l'invio dei log, nessun collegamento con l'auto */
    private void startWrongFirmware() {
        wrongFirmware = true;
        root = new FrameLayout(this);
        setContentView(root);
        showWrongFirmware();
        logs = new LogUploader(this);
        logs.start();
        root.postDelayed(saveDiag, DIAG_FIRST);
    }

    private void createServices() {
        catalog = new AppCatalog(this);
        vehicle = new VehicleClient(this);
        EnergyMonitor.start(this);
        WifiQuick.startAuto(this);   // 18/11/2026 (chat B): 2 minuti di ricerca Wi-Fi come col tasto «Wi-Fi rapido»
        PhoneCalls.start(this);   // chiamata in corso sul vivavoce
        new Thread(StorageHealth::read, "mg4-memoria").start();   // usura della memoria interna, nel log
        VolumeWatcher.start(this);   // 21/11/2026 (chat B): volume → barra di Rivela e log
        NetPriority.start(this);   // il launcher usa il Wi-Fi prima del 4G
        DataWatch.start(this);   // 03/12/2026 (chat N): log dati.4gAttivo, solo diagnosi
        conn = new ConnClient(this);
        conn.setListener(st -> {
            if (home != null) home.onConn(st);
        });
        media = new MediaClient(this);
        RemoteQuiet.start(this, media);   // clima acceso da remoto: la radio resta zitta nell'auto vuota
        VideoGuard.start(this);   // app video installate da fuori: ferme in marcia
        Abrp.sync(this);   // 1.0.1.112: invio ad ABRP se è acceso
        Obd.startAuto(this);   // 1.0.1.120: batteria letta dal dongle OBD a ogni accensione
        nav = new NavClient(this);
        updater = new Updater(this);
        logs = new LogUploader(this);
        anon = new AnonReport(this);
        lastUiMode = getResources().getConfiguration().uiMode;
    }

    private void createWindow() {
        root = new FrameLayout(this);
        root.setOnApplyWindowInsetsListener(this::applyInsets);
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            boolean resized = r - l != or - ol || b - t != ob - ot;
            if (resized) v.requestApplyInsets();
        });
        setContentView(root);
        getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(flags -> {
            // le barre ricompaiono (per esempio dopo un popup di sistema): si tolgono di nuovo
            if ((flags & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) root.postDelayed(goFullscreenLater, 2500);
        });
        goFullscreen();
        build();
        root.postDelayed(newsCheck, 1500);   // «Novità» dopo un aggiornamento
        root.postDelayed(launchersCheck, 6000);
        root.postDelayed(anonAsk, 3000);   // build pubblico: consenso ai rapporti anonimi, una volta sola
    }

    private void listenToServices() {
        // ogni stato nuovo va alla home (se c'è già); il veicolo può anche cambiare la guida a destra/sinistra
        nav.setListener(this::toHomeNav);
        media.setListener(this::toHomeMedia);
        vehicle.setListener(s -> {
            if (home != null) home.onVehicle(s);
            rebuildIfDriveSideChanged();
            if (WallRotation.track(this, s.ignition)) rotateWallpaper();
        });
    }

    private void toHomeNav(NavClient.State s) {
        if (home == null) return;
        home.onNav(s);
    }

    private void toHomeMedia(MediaClient.State s) {
        if (home == null) return;
        home.onMedia(s);
    }

    /** con il lato di guida «automatico» l'auto lo dice solo quando il CarService è partito: se è diverso si rifà la home */
    private void rebuildIfDriveSideChanged() {
        if (home == null || !Prefs.DRIVE_AUTO.equals(prefs.driveSide())) return;
        Boolean rhd = CarFeatures.knownRhd(this);
        if (rhd == null || rhd == home.isRightHand()) return;
        boolean settingsOpen = settings != null;
        build();
        if (settingsOpen) openSettings();
    }

    private void startDemo() {
        demo = new Demo();
        vehicle.setDemo(demo);
        media.setDemo(demo);
        demo.setVehicleListener(st -> {
            if (home != null) home.onVehicle(st);
        });
        demo.setMediaListener(st -> {
            if (home != null) home.onMedia(st);
        });
        root.post(demo::start);
        IntentFilter time = new IntentFilter(Intent.ACTION_TIME_TICK);
        time.addAction(Intent.ACTION_TIME_CHANGED);
        registerReceiver(clockTick, time);
    }

    private void connectServices() {
        vehicle.start();
        conn.start();
        if (quick == null) quick = new QuickControls(this);
        root.postDelayed(quickDiagnose, 20000);
        media.start();
        AaNav.start(this);   // chat D 23/11/2026: indicazioni di Android Auto, per ora solo nel log
        com.mg4.launcher.svc.CableProbe.start(this);   // chat T 30/11/2026: prova del cavo col box di un tester, solo log
        nav.start();
        logs.start();
        anon.start();
    }

    /** accensione: servizio di accessibilità, officina scaduta, home predefinita, salvavita */
    private void startGuards() {
        Context app = getApplicationContext();
        StartGuard.markProcess();
        HomeMode.checkExpiry(app);
        HomeMode.diag(app);
        new Thread(() -> {
            BootAccessibility.ensureEnabled(app);
            HomeLock.apply(app, "avvio launcher");
        }, "mg4-home").start();
        CrashGuard.install(this);
        HangGuard.watchMain(this);   // blocchi senza crash
        BootAccessibility.watchList(this);
        // 0.9.6: dopo 10 minuti senza crash il salvavita si azzera
        root.postDelayed(crashGuardReset, 10 * 60_000L);
    }

    private void registerReceivers() {
        IntentFilter pkg = new IntentFilter();
        pkg.addAction(Intent.ACTION_PACKAGE_ADDED);
        pkg.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pkg.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pkg.addAction(Intent.ACTION_PACKAGE_REPLACED);
        pkg.addDataScheme("package");
        registerReceiver(packages, pkg);
        // all'accensione le app dell'utente si vedono solo dopo lo sblocco di Android
        registerReceiver(packages, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
        // orologio: ogni minuto e quando cambiano ora o fuso
        IntentFilter time = new IntentFilter(Intent.ACTION_TIME_TICK);
        time.addAction(Intent.ACTION_TIME_CHANGED);
        time.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(clockTick, time);
    }

    // ---- azioni a tempo (campi, così onDestroy le toglie dalla coda) -----------------------------

    private final Runnable goFullscreenLater = this::goFullscreen;
    private final Runnable newsCheck = this::showNewsIfUpdated;
    private final Runnable launchersCheck = this::warnOtherLaunchers;
    private final Runnable anonAsk = this::askAnonConsent;
    private final Runnable quickDiagnose = () -> {
        if (quick != null) quick.diagnose();
    };
    private final Runnable crashGuardReset = () -> CrashGuard.reset(getApplicationContext());

    /** diagnostica su file ogni minuto (Diag.save scrive solo se è cambiato qualcosa) */
    private final Runnable saveDiag = this::saveDiagNow;

    private void saveDiagNow() {
        Context app = this;
        new Thread(() -> Diag.save(app), "mg4-diag").start();
        root.postDelayed(saveDiag, DIAG_EVERY);
    }

    // ---- aggiornamenti: a tempo e appena c'è un Wi-Fi con Internet ---------------------------------

    /** true se si può controllare adesso: avviso acceso e niente officina */
    private boolean updateChecksAllowed() {
        return prefs.updatePopup() && !HomeMode.officina(getApplicationContext());
    }

    private void checkUpdatesQuietly() {
        lastUpdateCheck = System.currentTimeMillis();
        updater.checkQuiet(prefs.updateRepo(), prefs.githubToken(), this::showUpdateBadge);
    }

    private boolean checkedRecently() {
        return System.currentTimeMillis() - lastUpdateCheck < WIFI_GAP;
    }

    private static final long CAMERA_360_RETRY_MS = 60_000;

    /** Rivela 360 in primo piano: i lavori lunghi (controllo aggiornamenti) aspettano. Chat B 02/12/2026. */
    private boolean camera360InFront(String which) {
        String top = StartGuard.topPackage(getApplicationContext());
        if (!StartGuard.isCamera360(top)) return false;
        Diag.put("aggiornamenti.rimandato", "controllo " + which + " rimandato di 1 min: davanti " + top);
        return true;
    }

    private final Runnable autoCheck = new Runnable() {
        @Override
        public void run() {
            // Chat B 02/12/2026: con Rivela 360 davanti niente rete e niente download: si riprova tra 1 min
            if (camera360InFront("a tempo")) {
                root.postDelayed(this, CAMERA_360_RETRY_MS);
                return;
            }
            // 25/11/2026: il Wi-Fi ha appena controllato (per esempio era già acceso all'avvio): questo giro si salta
            boolean recent = checkedRecently();
            if (recent) Diag.put("aggiornamenti.wifi", "controllo appena fatto col Wi-Fi: salto quello a tempo");
            else if (updateChecksAllowed()) checkUpdatesQuietly();
            root.postDelayed(this, UPDATE_EVERY);
        }
    };

    private final Runnable wifiCheck = () -> {
        if (checkedRecently() || !updateChecksAllowed()) return;
        if (camera360InFront("Wi-Fi")) {   // Chat B 02/12/2026: si riprova tra 1 min
            root.postDelayed(this.wifiCheck, CAMERA_360_RETRY_MS);
            return;
        }
        Diag.put("aggiornamenti.wifi", "Wi-Fi con Internet: controllo subito");
        checkUpdatesQuietly();
    };

    /** 25/11/2026 (chat B): appena arriva un Wi-Fi con Internet verificato si controllano gli aggiornamenti */
    private void watchWifiForUpdates() {
        try {
            NetworkRequest wifi = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED).build();
            wifiListener = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    // arriva sul thread della rete: si passa alla home e si aspettano 5 s che la rete si assesti
                    root.removeCallbacks(wifiCheck);
                    root.postDelayed(wifiCheck, 5000);
                }
            };
            getSystemService(ConnectivityManager.class).registerNetworkCallback(wifi, wifiListener);
        } catch (Exception e) {
            wifiListener = null;
            Diag.put("aggiornamenti.wifi", "ascolto non riuscito: " + e);
        }
    }

    private void stopWatchingWifi() {
        if (wifiListener == null) return;
        try {
            getSystemService(ConnectivityManager.class).unregisterNetworkCallback(wifiListener);
        } catch (Exception e) {
            Diag.put("aggiornamenti.wifi", "ascolto non tolto: " + e);
        }
        wifiListener = null;
    }

    /**
     * Versione nuova trovata: pallino sull'icona dell'auto della home nuova (20/11/2026, richiesta dell'utente). La home
     * di riserva non ha avvisi: si aggiorna da Impostazioni › Sistema (29/11/2026, tolto il popup).
     */
    private void showUpdateBadge(Updater.Release r) {
        if (r == null || !prefs.updatePopup()) return;
        NewHomeView nh = newHome();
        if (nh == null) {
            Diag.put("aggiornamenti.avviso", "home di riserva, nessun pallino: " + r.tag);
            return;
        }
        if (!updater.isBusy()) nh.setUpdateBadge(r.tag);
        Diag.put("aggiornamenti.avviso", "pallino sull'icona dell'auto: " + r.tag);
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    // ---- avvisi -----------------------------------------------------------------------------

    /** launcher aperto con l'officina attiva: si chiede una volta se toglierla */
    private void askOfficina() {
        Context app = getApplicationContext();
        // la domanda si fa una volta per ogni periodo di officina attiva
        boolean active = HomeMode.officina(app);
        boolean askNow = active && !officinaAsked;
        officinaAsked = active;
        if (!askNow) return;
        root.post(() -> Confirm.show(root, theme, L.s(R.string.officina_active_title),
                L.f(R.string.officina_active_msg, HomeMode.officinaDate(app)),
                L.s(R.string.btn_keep), L.s(R.string.btn_deactivate), () -> {
                    HomeMode.end(app, "annullata");
                    if (settings == null) return;
                    closeSettings();
                    openSettings();
                }));
    }

    /** firmware sbagliato: solo un riquadro al centro con l'indirizzo giusto e il tasto per la home dell'auto */
    private void showWrongFirmware() {
        theme = Theme.resolve(this, prefs);
        Theme t = theme;
        if (home != null) home.closePopup();
        root.removeAllViews();
        quickPanel = null;
        topStartY = -1;
        root.setBackgroundColor(t.bg);
        boolean swi69 = Firmware.kind(this) == Firmware.SWI69;

        // riquadro centrato con angoli da 28: icona, titolo, testo e tasto per la home dell'auto
        LinearLayout card = Ui.column(this);
        card.setPadding(dp(56), dp(44), dp(56), dp(40));
        card.setBackground(Ui.round(t.panel, dp(28)));
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.addView(Ui.icon(this, R.drawable.ic_info, t.text, 56));

        TextView title = centered(L.s(swi69 ? R.string.fw_swi69_title : R.string.fw_other_title), 36, t.text, Ui.MEDIUM);
        card.addView(title, below(-2, -2, 20));

        TextView msg = centered(L.s(swi69 ? R.string.fw_swi69_msg : R.string.fw_other_msg), 21, t.sub, Ui.REGULAR);
        msg.setLineSpacing(0, 1.2f);
        card.addView(msg, below(-1, -2, 16));

        TextView address = centered(Firmware.SWI69_URL.replace("https://", ""), 22, t.text, Ui.MEDIUM);
        address.setPadding(dp(24), dp(14), dp(24), dp(14));
        address.setBackground(Ui.round(t.chip, dp(16)));
        address.setTextIsSelectable(true);
        card.addView(address, below(-2, -2, 26));

        TextView openCar = centered(L.s(R.string.fw_open_original), 20, t.panel, Ui.MEDIUM);
        openCar.setPadding(dp(30), 0, dp(30), 0);
        openCar.setBackground(Ui.pressable(this, t.text, 16, t));
        openCar.setClickable(true);
        openCar.setOnClickListener(v -> openAnyOtherHome());
        card.addView(openCar, below(-2, dp(64), 30));

        root.addView(card, new FrameLayout.LayoutParams(dp(1100), -2, Gravity.CENTER));
    }

    private TextView centered(String s, float size, int color, android.graphics.Typeface face) {
        TextView v = Ui.text(this, s, size, color, face);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    private LinearLayout.LayoutParams below(int w, int h, int gapDp) {
        return Ui.margins(new LinearLayout.LayoutParams(w, h), 0, dp(gapDp), 0, 0);
    }

    /** la home dell'auto, su qualunque firmware: la prima home installata che non è Rivela né la prima configurazione */
    private void openAnyOtherHome() {
        Intent homes = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        try {
            ComponentName other = firstOtherHome(getPackageManager().queryIntentActivities(homes, 0));
            if (other == null) return;
            startActivity(new Intent(homes).setComponent(other).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Diag.error("home originale", e.toString());
        }
    }

    private ComponentName firstOtherHome(List<ResolveInfo> homes) {
        for (ResolveInfo home : homes) {
            android.content.pm.ActivityInfo ai = home.activityInfo;
            boolean skip = ai == null || ai.packageName.equals(getPackageName()) || HomeDefault.isProvision(ai.packageName);
            if (!skip) return new ComponentName(ai.packageName, ai.name);
        }
        return null;
    }

    /**
     * Altri launcher installati (MG4Dash e simili) si contendono la home e all'accensione può partire quello sbagliato:
     * avviso una volta per ogni elenco nuovo. L'elenco c'è anche in Impostazioni › Sistema › Avvio e home.
     */
    private void warnOtherLaunchers() {
        if (isFinishing() || root == null || wrongFirmware) return;
        // l'emulatore con Google Play ha i suoi launcher: lì niente avviso
        String notCar = Firmware.notACar(this);
        if (notCar != null && notCar.startsWith("emulatore")) return;
        List<String> others = HomeLock.otherLaunchers(this);
        String names = TextUtils.join(", ", others);
        Diag.put("home.altriLauncher", others.isEmpty() ? "nessuno" : names);
        SharedPreferences sp = getSharedPreferences("mg4launcher", MODE_PRIVATE);
        if (others.isEmpty()) {
            if (sp.contains(SEEN_LAUNCHERS)) sp.edit().remove(SEEN_LAUNCHERS).apply();
            return;
        }
        if (names.equals(sp.getString(SEEN_LAUNCHERS, null))) return;   // questo elenco è già stato mostrato
        if (settings != null || quickPanel != null) {
            root.postDelayed(launchersCheck, 30_000);
            return;
        }
        boolean it = L.it();
        List<String> lines = new ArrayList<>(others);
        lines.add(it ? "Disinstallane uno, oppure disattiva nell'altro la sostituzione della home. Lo trovi anche in Impostazioni › Sistema › Avvio e home."
                : "Uninstall one, or turn off home replacement in the other one. It's also listed in Settings › System › Startup and home.");
        String why = it ? "Due launcher si contendono la home: all'accensione può partire quello sbagliato."
                : "Two launchers compete for the home screen: the wrong one may start when the car turns on.";
        Confirm.notice(root, theme, L.s(R.string.set_other_launchers), why, lines.toArray(new String[0]),
                it ? "Ho capito" : "Got it", () -> sp.edit().putString(SEEN_LAUNCHERS, names).apply());
    }

    /**
     * «Novità» una volta per versione, solo dopo un aggiornamento (non alla prima installazione) e solo se
     * assets/novita.txt ha una sezione per questa versione.
     */
    private void showNewsIfUpdated() {
        String version = updater.currentVersion();
        if (version.equals(prefs.newsShownFor())) return;
        boolean afterUpdate = false;
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            afterUpdate = info.lastUpdateTime > info.firstInstallTime + 1000;
        } catch (Exception ignored) {
            // il pacchetto di Rivela è sempre installato: non succede
        }
        prefs.setNewsShownFor(version);
        if (!afterUpdate) return;
        String[] lines = newsLines(version);
        if (lines.length == 0) return;
        boolean it = L.it();
        Confirm.notice(root, theme, (it ? "Novità della versione " : "What's new in version ") + version,
                it ? "Il launcher si è appena aggiornato." : "The launcher has just been updated.", lines,
                it ? "Ho capito" : "Got it", null);
    }

    /**
     * 03/12/2026 (Chat N, l'utente «chiedi il consenso utente all'installazione»): solo nel build pubblico, al primo avvio,
     * domanda se mandare i rapporti di diagnosi anonimi. «No» o chiusa senza rispondere: restano spenti.
     */
    private void askAnonConsent() {
        if (isFinishing() || !AnonReport.mustAsk(this)) return;
        AnonReport.markAsked(this);
        Diag.put("anon.consenso", "chiesto");
        Confirm.show(root, theme, L.s(R.string.anon_ask_title), L.s(R.string.anon_ask_msg), L.s(R.string.anon_ask_no),
                L.s(R.string.anon_ask_yes), () -> AnonReport.setBoth(this, true));   // come Rivela 360: «Sì» accende invio e invio automatico
    }

    /**
     * Righe «- …» sotto «# versione» in assets/novita.txt; vuoto se la versione non c'è. In inglese le righe «+ …» della
     * stessa sezione (23/12/2026); se mancano, quelle italiane.
     */
    private String[] newsLines(String version) {
        List<String> found = new ArrayList<>(), english = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(getAssets().open("novita.txt"), StandardCharsets.UTF_8))) {
            boolean inSection = false;
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("#")) {
                    if (inSection) break;   // inizia la versione dopo
                    inSection = line.substring(1).trim().equals(version);
                } else if (inSection && line.startsWith("-")) {
                    found.add(line.substring(1).trim());
                } else if (inSection && line.startsWith("+")) {
                    english.add(line.substring(1).trim());
                }
            }
        } catch (Exception e) {
            Diag.put("novita", "non lette: " + e.getClass().getSimpleName());
        }
        return (L.it() || english.isEmpty() ? found : english).toArray(new String[0]);
    }

    // ---- finestra ---------------------------------------------------------------------------

    /** il contenuto prende sempre tutti i 1920×720 px; se le barre ricompaiono un attimo, vanno sopra senza spostarlo */
    private WindowInsets applyInsets(View v, WindowInsets in) {
        String margins = TextUtils.join(",", new Object[]{in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom()});
        Diag.put("finestra", v.getWidth() + "×" + v.getHeight() + " · margini sistema " + margins);
        v.setPadding(0, 0, 0, 0);
        return in.consumeSystemWindowInsets();
    }

    private void goFullscreen() {
        View decor = getWindow().getDecorView();
        if (decor.getSystemUiVisibility() != IMMERSIVE) decor.setSystemUiVisibility(IMMERSIVE);
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) goFullscreen();   // le barre MG possono essere ricomparse
    }

    // ---- ciclo di vita ------------------------------------------------------------------------

    @Override
    protected void onStart() {
        super.onStart();
        if (!wrongFirmware) becameVisible();
    }

    /** Rivela di nuovo visibile: auto 3D, cielo e letture periodiche ripartono */
    private void becameVisible() {
        Car3DView.setAppVisible(true);
        // passaggio graduale giorno/notte: si riparte dal punto giusto
        if (newHome() != null && theme != null) {
            root.removeCallbacks(skyTick);
            skyTick.run();
        }
        // i servizi restano collegati: ripartono solo le letture periodiche
        setPolling(true);
    }

    /** letture periodiche dei servizi: accese con Rivela visibile, ferme con un'altra app davanti */
    private void setPolling(boolean on) {
        if (!on) {
            // ferme in ordine inverso rispetto alla ripresa
            nav.pause();
            media.pause();
            conn.pause();
            vehicle.pause();
            return;
        }
        vehicle.resume();
        conn.resume();
        // l'orologio si rimette subito all'ora giusta, senza aspettare il prossimo minuto
        HomeScreen h = home;
        if (h != null) h.updateClock();
        media.resume();
        nav.resume();
    }

    @Override
    protected void onResume() {
        super.onResume();
        HangGuard.markShown();
        inFront = true;
        FrameStats.start(this);
        if (wrongFirmware) {
            goFullscreen();
            return;
        }
        relockMgHome();
        askOfficina();
        ReminderPopup.start(root);   // chat B 27/11: promemoria (gomme, tagliando)
        goFullscreen();
        // giorno/notte cambiato mentre eravamo dietro, senza avviso: si rifà adesso
        if (theme != null && root != null && Theme.wouldBeDay(this, prefs) != theme.day) {
            Diag.put("tema.ripreso", "cambio recuperato al ritorno nel launcher");
            IconStyler.clearCache();
            build();
        }
        rotateWallpaper();
    }

    /** avvio sicuro: si torna in Rivela dopo aver aperto apposta la home MG, la sua schermata si rispegne */
    private void relockMgHome() {
        new Thread(() -> {
            Context app = getApplicationContext();
            boolean needed = HomeLock.option(app) && HomeMode.active(app) && !HomeLock.mgDisabled(app);
            if (needed) HomeLock.apply(app, "ritorno nel launcher");
        }, "mg4-homelock").start();
    }

    @Override
    protected void onPause() {
        inFront = false;
        FrameStats.stop();   // la fluidità si misura solo con la home davanti
        ReminderPopup.stop();   // chat B 27/11: promemoria solo col launcher davanti
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!wrongFirmware) becameHidden();
    }

    /** un'altra app davanti: si fermano l'auto 3D, il cielo e le letture periodiche (i servizi restano collegati) */
    private void becameHidden() {
        Car3DView.setAppVisible(false);
        root.removeCallbacks(skyTick);
        setPolling(false);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // nessuna azione a tempo deve partire su un'attività chiusa (pulizia 22/11/2026)
        for (Runnable r : new Runnable[]{saveDiag, skyTick, goFullscreenLater, newsCheck, launchersCheck, anonAsk,
                quickDiagnose, crashGuardReset, themeCheck}) {
            root.removeCallbacks(r);
        }
        logs.stop();
        if (anon != null) anon.stop();
        KeySound.release();   // chat D 26/11: suoni dei tasti
        DataWatch.stop();
        if (wrongFirmware) return;
        root.removeCallbacks(autoCheck);
        root.removeCallbacks(wifiCheck);
        stopWatchingWifi();
        if (demo != null) {
            try {
                demo.stop();   // emulatore: il giro da 1 s non continua su una home chiusa
            } catch (Exception ignored) {
                // demo già ferma
            }
        }
        vehicle.stop();
        conn.stop();
        unregisterQuietly(clockTick);
        media.stop();
        AaNav.stop();
        com.mg4.launcher.svc.CableProbe.stop();
        nav.stop();
        unregisterQuietly(packages);
    }

    private void unregisterQuietly(BroadcastReceiver r) {
        try {
            unregisterReceiver(r);
        } catch (Exception ignored) {
            // già tolto, o mai registrato se l'avvio si è fermato prima
        }
    }

    /**
     * Tasto Home (o un'apertura con richiesta): si torna sempre alla schermata principale, chiudendo impostazioni,
     * pagina App e le schermate della home (Musica, Energia, Veicolo, Telefono); con Rivela già davanti anche i popup.
     */
    @Override
    protected void onNewIntent(Intent request) {
        super.onNewIntent(request);
        if (!wrongFirmware) backToHome(request);
    }

    private void backToHome(Intent intent) {
        if (inFront) closePopups("tasto Home");
        closeSettings();
        closeApps();
        NewHomeView nh = newHome();
        if (nh != null) nh.goHome();
        String open = intent == null ? null : intent.getStringExtra(PhoneKey.EXTRA_OPEN);
        // chat D 21/11: tasto cornetta del volante → Telefono
        if (PhoneKey.OPEN_PHONE.equals(open) && nh != null) nh.openPhone();
        // chat D 29/11: chiavetta USB con musica (UsbWatch) → Media › USB
        if (com.mg4.launcher.svc.UsbWatch.OPEN_MEDIA_USB.equals(open) && nh != null) nh.openMediaUsb();
        // chat C 23/11: «aiuto» a voce → Impostazioni › Sistema › Comandi vocali
        if (VoceGuida.OPEN_GUIDE.equals(open)) {
            SettingsView.openVoiceGuide();
            openSettings();
        }
    }

    /** toglie tutto quello che sta sopra pagine e impostazioni: popup dei gruppi, conferme, avvisi */
    private void closePopups(String why) {
        int closed = 0;
        if (home != null && home.closePopup()) closed++;
        if (root != null) {
            for (int i = root.getChildCount() - 1; i >= 0; i--) {
                View child = root.getChildAt(i);
                if (child == pager || child == pageHost || child == settings) continue;
                if (child == quickPanel) quickPanel = null;
                root.removeViewAt(i);
                closed++;
            }
        }
        Diag.put("home.popupChiusi", closed + " (" + why + ")");
    }

    @Override
    public void onBackPressed() {
        if (wrongFirmware) return;
        if (Confirm.back(root)) return;   // avviso aperto (es. «Novità»): Indietro lo chiude
        if (quickPanel != null) {
            quickPanel.close();
            return;
        }
        if (settings != null) {
            closeSettings();
            return;
        }
        boolean onHomePage = pager == null || pager.page() == 0;
        if (home != null && onHomePage && closeHomeLayer()) return;   // chiusa una schermata della home
        if (pager != null && pager.page() != 0) closeApps();
        // altrimenti si resta dove si è
    }

    /** indietro dentro la home: la home nuova chiude la sua schermata aperta, quella di riserva il suo popup */
    private boolean closeHomeLayer() {
        NewHomeView nh = newHome();
        return nh != null ? nh.back() : home.closePopup();
    }

    @Override
    public void onConfigurationChanged(Configuration cfg) {
        super.onConfigurationChanged(cfg);
        boolean languageChanged = L.init(this, prefs.language());   // con «Automatica» si segue la lingua di sistema
        if (wrongFirmware) {
            if (languageChanged) showWrongFirmware();
            return;
        }
        if (languageChanged) {
            catalog.refreshLabels();
            build();
            return;
        }
        if (cfg.uiMode == lastUiMode) return;
        lastUiMode = cfg.uiMode;
        if (Prefs.THEME_AUTO.equals(prefs.themeMode())) themeCheck.run();
    }

    // ---- costruzione ------------------------------------------------------------------------

    /** la home nuova, o null se c'è quella di riserva */
    private NewHomeView newHome() {
        return home instanceof NewHomeView ? (NewHomeView) home : null;
    }

    /** rifà tutta l'interfaccia (tema, lingua, impostazioni); riapre la pagina e la schermata che erano aperte */
    private void build() {
        theme = Theme.resolve(this, prefs);
        Ui.K = prefs.uiScaleFactor();
        boolean newLayout = prefs.homeLayout() == 1;
        root.removeCallbacks(skyTick);
        if (newLayout) {
            applySky(true);
            if (NightFade.running(prefs)) root.postDelayed(skyTick, SKY_EVERY);
        } else {
            root.setBackground(Ui.screenBg(theme));
        }
        // 19/11: schermata aperta (per esempio Veicolo › Sicurezza) da riaprire dopo
        NewHomeView before = newHome();
        int openKind = before != null ? before.openScreenKind() : 0;
        int openTab = before != null ? before.openScreenTab() : -1;
        root.removeAllViews();
        int page = pager != null ? pager.page() : 0;

        pager = new Pager(this);
        home = newLayout ? tryNewHome() : null;
        if (home == null) home = new SafeHome(this, theme, this::build, this::openOriginalHome, this::openSettings);
        NewHomeView nh = newHome();
        apps = new AppsView(this, nh != null ? Theme.glass(theme) : theme, catalog, prefs, this);
        pager.addView((View) home);
        pager.addView(apps);
        // chat D 25/11: con radio o musica aperte la home non scorre verso le app
        pager.setLock(() -> {
            NewHomeView current = newHome();
            return current != null && current.mediaOpen();
        });
        if (nh != null) {
            // home nuova: trattini e barra restano fermi sotto le due pagine
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            column.addView(pager, new LinearLayout.LayoutParams(-1, 0, 1f));
            column.addView(nh.takeFooter(), new LinearLayout.LayoutParams(-1, -2));
            pageHost = column;
            pager.setListener(p -> {
                nh.setPage(p);
                if (p == 1) apps.reload();
            });
        } else {
            pageHost = pager;
            pager.setListener(p -> {
                if (p == 1) apps.reload();
            });
        }
        root.addView(pageHost, new FrameLayout.LayoutParams(-1, -1));
        settings = null;
        pager.show(page, false);
        if (openKind != 0 && page == 0 && nh != null) {
            nh.reopenScreen(openKind, openTab);
            Diag.put("tema.riapertura", "schermata " + openKind + (openTab >= 0 ? " scheda " + openTab : ""));
        }
        showLastStates(home);
        getWindow().setStatusBarColor(theme.bg);
        root.requestApplyInsets();
    }

    /** la home appena costruita mostra subito gli ultimi stati letti, senza aspettare il prossimo giro */
    private void showLastStates(HomeScreen h) {
        h.onVehicle(vehicle.last());
        h.onConn(conn.last());
        h.onMedia(media.last());
        h.onNav(nav.last());
    }

    /** 1.0.1.125: se la home nuova non si costruisce, resta la schermata di riserva e l'errore va nel log */
    private HomeScreen tryNewHome() {
        try {
            return new NewHomeView(this, theme, prefs, this, vehicle, media, nav);
        } catch (Throwable e) {
            Diag.put("home.nuova", "errore, schermata di riserva: " + Diag.trace(e));
            root.setBackground(Ui.screenBg(theme));
            return null;
        }
    }

    /**
     * 23/12/2026: rotazione degli sfondi. Solo con la home davanti e libera (niente schermate, riquadri, «sposta»
     * o impostazioni aperte), così la ricostruzione non interrompe niente; altrimenti si riprova al minuto dopo.
     */
    private void rotateWallpaper() {
        if (!inFront || root == null || theme == null || settings != null || quickPanel != null) return;
        NewHomeView nh = newHome();
        if (nh == null || root.getChildCount() != 1 || pager.page() != 0) return;
        if (nh.openScreenKind() != 0 || nh.editing()) return;
        if (WallRotation.advance(this, prefs)) build();
    }

    // ---- cielo della home nuova: tramonto di giorno, notte di notte, mescolati nel passaggio graduale ----

    /** sfondo e vetri per la miscela giorno/notte di adesso (vedi NightFade) */
    private void applySky(boolean force) {
        float mix = NightFade.mix(prefs, !theme.day);
        NewHomeView.setNightMix(mix);
        if (!force && Math.abs(mix - skyMix) < 0.002f) return;
        skyMix = mix;
        // sfondo di serie o personale (Impostazioni › Schermo › Sfondo, 24/11/2026)
        Drawable sky;
        if (mix <= 0.002f) {
            sky = Walls.day(this, prefs);
        } else if (mix >= 0.998f) {
            sky = Walls.night(this, prefs);
        } else {
            // notte sopra giorno, sempre meno trasparente; le immagini restano quelle già in memoria
            Drawable night = Walls.night(this, prefs).mutate();
            night.setAlpha(Math.round(mix * 255));
            sky = new LayerDrawable(new Drawable[]{Walls.day(this, prefs), night});
        }
        root.setBackground(sky);
        // le impostazioni aperte usano lo stesso cielo: si ridisegnano
        if (settings != null) settings.nightMixChanged();
    }

    /** nel passaggio graduale il cielo si aggiorna ogni 30 s, non a ogni fotogramma */
    private final Runnable skyTick = new Runnable() {
        @Override
        public void run() {
            if (theme == null || newHome() == null) return;
            applySky(false);
            if (NightFade.running(prefs)) root.postDelayed(this, SKY_EVERY);
        }
    };

    /**
     * 19/11: giorno/notte dell'auto. Si rifà la grafica solo quando il tema cambia davvero, cioè passata l'attesa del
     * segnale (1 minuto verso notte, 5 s verso giorno: {@link Theme#carNight}); se l'attesa è in corso si riguarda alla
     * fine. Prima ogni cambio del segnale rifaceva tutto (7 volte in 10 minuti al tramonto nel log di un tester).
     */
    private final Runnable themeCheck = new Runnable() {
        @Override
        public void run() {
            if (root == null) return;
            root.removeCallbacks(this);
            if (theme == null || !Prefs.THEME_AUTO.equals(prefs.themeMode())) return;
            if (Theme.wouldBeDay(MainActivity.this, prefs) != theme.day) {
                IconStyler.clearCache();
                build();
                return;
            }
            long wait = Theme.pendingLeftMs();
            if (wait >= 0) root.postDelayed(this, wait + 200);
        }
    };

    /** passa un minuto (TIME_TICK) o cambia l'ora */
    private final BroadcastReceiver clockTick = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            onMinute();
        }
    };

    private void onMinute() {
        HomeScreen h = home;
        if (h != null) h.updateClock();
        rotateWallpaper();
        // tramonto a fari spenti (auto ferma accesa, clima da remoto): nessun avviso, si guarda ogni minuto
        if (theme == null || root == null || !Prefs.THEME_AUTO.equals(prefs.themeMode())) return;
        if (Theme.wouldBeDay(this, prefs) == theme.day) return;
        Diag.put("tema.ripreso", "cambio per l'ora del tramonto");
        IconStyler.clearCache();
        build();
    }

    /** app installata, aggiornata o tolta: icone da rifare e pagina App da ricaricare */
    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            appsChanged();
        }
    };

    private void appsChanged() {
        IconStyler.clearCache();
        if (apps == null) return;
        apps.reload();
    }

    // ---- gesti dai bordi ----------------------------------------------------------------------

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) RemoteQuiet.userTouched();
        KeySound.onTouch(getWindow().getDecorView(), e);   // chat D 26/11: suono dei tasti
        if (sideSwipe(e)) return true;
        // 22/11/2026: la tendina si apre anche sopra le impostazioni
        if (!wrongFirmware && root != null && quickPanel == null && topSwipe(e, action)) return true;
        return super.dispatchTouchEvent(e);
    }

    /** dal bordo in alto verso il basso: pannello rapido, come nel launcher MG */
    private boolean topSwipe(MotionEvent e, int action) {
        float zone = 36 * getResources().getDisplayMetrics().density;
        if (action == MotionEvent.ACTION_DOWN) {
            topStartY = e.getY() <= zone ? e.getY() : -1;
            topStartX = e.getX();
            return false;
        }
        if (action != MotionEvent.ACTION_MOVE || topStartY < 0 || e.getY() - topStartY <= 3 * zone) return false;
        topStartY = -1;
        cancelTouchBelow(e);
        // Chat T 02/12/2026 (l'utente): sopra le icone dei messaggi, foto e altitudine, e solo se ci sono messaggi, lo swipe
        // apre i messaggi; altrimenti (e senza messaggi su tutta la larghezza) la tendina rapida come prima
        NewHomeView nh = newHome();
        if (nh != null && settings == null && nh.msgSwipeAt(topStartX)) {
            nh.openAllMessages();
            return true;
        }
        openQuickPanel();
        return true;
    }

    /**
     * Dal bordo sinistro verso destra con radio o musica aperte: si torna alla home. Qui, sulla finestra, il gesto si
     * vede prima del Pager e della schermata.
     */
    private boolean sideSwipe(MotionEvent e) {
        NewHomeView nh = newHome();
        if (nh == null) return false;
        float density = getResources().getDisplayMetrics().density;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                sideSwiped = false;
                sideStartX = -1;
                if (!nh.mediaOpen() || quickPanel != null || settings != null) return false;
                logClosestTouch(Math.round(e.getX()), density);
                if (e.getX() <= 120 * density) {
                    sideStartX = e.getX();
                    sideStartY = e.getY();
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (sideStartX < 0 || sideSwiped) return sideSwiped;
                float dx = e.getX() - sideStartX;
                float dy = Math.abs(e.getY() - sideStartY);
                if (dx <= 70 * density || dy >= dx) return false;
                sideSwiped = true;
                cancelTouchBelow(e);   // il comando sotto il dito non scatta
                Diag.put("home.swipeBordo", "chiusa la schermata radio/musica (da x " + Math.round(sideStartX) + ")");
                root.post(nh::closeMediaFromEdge);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean swiped = sideSwiped;
                if (!swiped && sideStartX >= 0 && e.getActionMasked() == MotionEvent.ACTION_UP) {
                    Diag.put("home.swipeBordoMancato", "da x " + Math.round(sideStartX)
                            + ", dx " + Math.round(e.getX() - sideStartX) + ", dy " + Math.round(Math.abs(e.getY() - sideStartY)));
                }
                sideStartX = -1;
                sideSwiped = false;
                return swiped;
            default:
                return sideSwiped;
        }
    }

    /** nel log: quanto vicino al bordo sinistro arrivano i tocchi */
    private void logClosestTouch(int x, float density) {
        if (x >= sideClosestX) return;
        sideClosestX = x;
        Diag.put("home.swipeBordoMinX", x + " px (zona " + Math.round(120 * density) + " px)");
    }

    /** manda un ACTION_CANCEL alle viste sotto il dito, così non scattano */
    private void cancelTouchBelow(MotionEvent e) {
        MotionEvent cancel = MotionEvent.obtain(e);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    private void openQuickPanel() {
        if (quick == null) quick = new QuickControls(this);
        QuickPanel[] self = new QuickPanel[1];
        self[0] = new QuickPanel(this, theme, quick, root, () -> {
            if (quickPanel == self[0]) quickPanel = null;
        });
        quickPanel = self[0];
        root.addView(quickPanel, new FrameLayout.LayoutParams(-1, -1));
        quickPanel.show();
    }

    // ---- HomeHost -----------------------------------------------------------------------------

    @Override
    public void openApps() { if (pager != null) pager.show(1, true); }

    @Override
    public void openEnergyTab(int tab) {
        NewHomeView nh = newHome();
        if (nh != null) nh.openEnergyTab(tab);
    }

    @Override
    public void showHome() {
        if (pager != null && pager.page() != 0) closeApps();
    }

    /** dal pallino sull'icona dell'auto: Impostazioni › Sistema e subito un controllo (si accende «Installa») */
    @Override
    public void openUpdate() {
        reopenSettingsAt(SettingsView.SEC_SYSTEM);
        updater.check(prefs.updateRepo(), prefs.githubToken());
    }

    private void reopenSettingsAt(int section) {
        SettingsView.openAt(section);
        closeSettings();
        openSettings();
    }

    @Override
    public void openSettings() {
        if (settings != null) return;
        settings = new SettingsView(this, theme, prefs, this);
        root.addView(settings, new FrameLayout.LayoutParams(-1, -1));
        NewHomeView nh = newHome();
        if (nh != null) settings.setDrawSky(!nh.setCovered(true));   // il cielo si disegna una volta sola
    }

    @Override
    public FrameLayout overlay() { return root; }

    @Override
    public boolean canLaunch(String pkg, String cls) { return catalog.canLaunch(pkg, cls); }

    @Override
    public void launch(String pkg, String cls) { catalog.launchComponent(pkg, cls); }

    /** ricostruisce tutta l'interfaccia (icone comprese) e riapre le impostazioni */
    private void rebuildKeepingSettings() {
        IconStyler.clearCache();
        build();
        openSettings();
    }

    private static final String VEHICLE_SETTINGS = "com.saicmotor.hmi.vehiclesettings";

    /**
     * Gestione energia dell'auto come la apre la home MG: ChargeManagementActivity con la scheda nell'extra «module».
     * Se il firmware non ha quell'attività, resolveLaunch dà l'app Impostazioni veicolo.
     */
    @Override
    public void openEnergy(String module) {
        Intent energy = catalog.resolveLaunch(VEHICLE_SETTINGS, VEHICLE_SETTINGS + ".chargemanagement.ui.ChargeManagementActivity");
        if (energy == null) return;
        energy.putExtra("module", module);
        energy.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(energy);
        } catch (Exception e) {
            Diag.error("energia " + module, e.toString());
        }
    }

    @Override
    public void launchNavigator() { launchNavigator(prefs.navApp()); }

    /** navigatore scelto: quello MG, quello del telefono (CarPlay o Android Auto) o un'app installata */
    @Override
    public void launchNavigator(String which) {
        boolean phoneLinked = media.last().deviceType != 0;
        boolean wantsPhone = Prefs.NAV_PHONE.equals(which) || (Prefs.NAV_AUTO.equals(which) && phoneLinked);
        if (wantsPhone && phoneLinked) {
            // navigazione del telefono: si apre la proiezione e si chiede la sua mappa
            media.openProjection();
            media.openRemoteNavigation();
            return;
        }
        boolean installedApp = !wantsPhone && !Prefs.NAV_AUTO.equals(which) && !Prefs.NAV_MG.equals(which);
        if (installedApp && startIfPossible(getPackageManager().getLaunchIntentForPackage(which), "navigatore.app")) return;
        if (startIfPossible(catalog.navIntent(nav.last().mapPackage), "navigatore.apri")) return;
        nav.openNavigator();
    }

    /** apre l'intent in un task nuovo; false se manca o non parte (errore nel log con la chiave data) */
    private boolean startIfPossible(Intent i, String diagKey) {
        if (i == null) return false;
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception e) {
            Diag.error(diagKey, e.toString());
            return false;
        }
    }

    @Override
    public List<AppCatalog.App> otherNavApps() {
        return catalog.otherNavApps(nav.last().mapPackage);
    }

    @Override
    public List<AppCatalog.App> barChoices() {
        String navPkg = navPackageHint();
        List<AppCatalog.App> all = new ArrayList<>(catalog.rivelaApps(navPkg));
        all.addAll(catalog.factoryApps(navPkg));
        all.addAll(catalog.userApps());
        return all;
    }

    @Override
    public Drawable appIcon(AppCatalog.App a) {
        return catalog.originalIcon(a);
    }

    @Override
    public boolean launchApp(AppCatalog.App a) {
        String screen = AppCatalog.screenOf(a);
        if (screen == null) return catalog.launch(a);
        openScreen(screen);
        return false;   // la pagina App l'ha già chiusa openScreen
    }

    /** 1.0.1.125: le tessere «Rivela» della pagina App e della barra aprono le nostre schermate */
    private void openScreen(String screen) {
        closeApps();
        if ("impostazioni".equals(screen)) {
            openSettings();
            return;
        }
        NewHomeView nh = newHome();
        if (nh != null) nh.openScreen(screen);
        Diag.put("app.schermata", screen);
    }

    @Override
    public List<AppCatalog.App> allLaunchableApps() {
        return catalog.userApps();
    }

    // ---- AppsView.Host ------------------------------------------------------------------------

    /** dalla pagina App si torna alla home (pagina 0), con l'animazione */
    @Override
    public void closeApps() {
        if (pager == null) return;
        pager.show(0, true);
    }

    @Override
    public String navPackageHint() {
        NavClient.State n = nav.last();
        return n.mapPackage;
    }

    // ---- SettingsView.Host --------------------------------------------------------------------

    @Override
    public void closeSettings() {
        View open = settings;
        if (open == null) return;
        root.removeView(open);
        settings = null;
        // la home torna scoperta: riprende a disegnare il cielo e le animazioni
        NewHomeView nh = newHome();
        if (nh != null) nh.setCovered(false);
    }

    /** Un'impostazione è cambiata: o si ricostruisce tutto (riaprendo le impostazioni) o si aggiorna solo la home. */
    @Override
    public void settingsChanged(boolean rebuild) {
        if (rebuild) rebuildKeepingSettings();
        else if (home != null) refreshHomeLook();
    }

    private void refreshHomeLook() {
        HomeScreen h = home;
        h.applyCarLook();
        h.refreshNav();
        h.onVehicle(vehicle.last());
    }

    /** lingua nuova: testi, nomi delle app e tutta l'interfaccia, restando nelle impostazioni */
    @Override
    public void languageChanged() {
        String language = prefs.language();
        L.init(this, language);
        catalog.refreshLabels();
        rebuildKeepingSettings();
    }

    @Override
    public Updater updater() { return updater; }

    @Override
    public LogUploader logs() { return logs; }

    @Override
    public void openOriginalHome() {
        try {
            HomeLock.release(this, "home MG aperta apposta");
            // aperta apposta: per un po' il controllo dell'accensione non riporta Rivela davanti
            BootWatcher.userOpenedOriginal(this);
            startActivity(new Intent(Intent.ACTION_MAIN)
                    .setComponent(new ComponentName(BootWatcher.MG_HOME, BootWatcher.MG_HOME + ".ui.MainActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Diag.error("home originale", e.toString());
        }
    }
}
