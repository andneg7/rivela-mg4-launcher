package com.mg4.launcher.svc;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Handler;

import java.io.OutputStream;
import java.util.Arrays;

/**
 * Chat T, 28/11/2026: l'app «ponte» {@code com.mg4.ponte} (sorgenti in {@code ponte/}, compilata con
 * {@code ponte/build-ponte.sh}). MG4Link manda le indicazioni di navigazione con un permesso che nessuna app dichiara,
 * quindi le riceve solo un'app con uid di sistema; il launcher non lo è e non può diventarlo con un aggiornamento.
 * Il ponte è di sistema, riceve le indicazioni e le rimanda al launcher come {@link #NAV_ACTION}.
 *
 * <p>Qui: (1) se il ponte manca o è vecchio, si scarica da {@code releases/ponte/RivelaPonte.apk} del repository degli
 * aggiornamenti (lo stesso dell'OTA, quindi anche il canale dei tester) e si installa senza conferma, solo se ha il
 * nome giusto e la stessa firma del launcher; (2) ci si collega al suo servizio, che così resta vivo finché il launcher
 * c'è; (3) si ascoltano i suoi messaggi, accettati solo da un mittente con un permesso di sistema
 * ({@link #SENDER_PERMISSION}: un'app qualsiasi non può fingersi il ponte).
 *
 * <p>Tutto sul thread bg di {@link AaNav}; tutto si toglie in {@link #stop()}. Nel log: {@code ponte.*}.
 */
final class Ponte {
    static final String PKG = "com.mg4.ponte";
    private static final String SERVICE_CLS = "com.mg4.ponte.NavBridge";
    /** versione minima del ponte che il launcher vuole (= NavBridge.VERSION, VERSION_CODE di build-ponte.sh) */
    static final int VERSION = 1;
    static final String NAV_ACTION = "com.mg4.ponte.NAV";
    static final String READY_ACTION = "com.mg4.ponte.PRONTO";
    /** permesso che hanno le app di sistema e non le altre: il ponte ce l'ha, un'app qualsiasi no */
    private static final String SENDER_PERMISSION = "android.permission.INTERACT_ACROSS_USERS_FULL";
    private static final String APK_PATH = "releases/ponte/RivelaPonte.apk";
    private static final String INSTALL_ACTION = "com.mg4.launcher.PONTE_INSTALL_RESULT";
    /** già dichiarato nel manifest (signature) per AppInstall: lo riusa l'esito dell'installazione */
    private static final String PERM_RESULT = "com.mg4.launcher.permission.INSTALL_RESULT";
    /** installazione non riuscita (offline, non pubblicato…): si riprova dopo 15 minuti, al massimo 4 volte per avvio */
    private static final long RETRY_MS = 15 * 60_000;
    private static final int MAX_TRIES = 4;
    /** al primo avvio si aspetta un po': la rete e il resto del launcher prima */
    private static final long FIRST_TRY_MS = 90_000;

    interface Listener {
        /** thread bg: un'indicazione arrivata dal ponte */
        void onNav(Intent i);
    }

    private final Context app;
    private final Handler bg;
    private final Listener listener;
    private final ServiceLink link;
    private boolean running, receiverOn, linkOn;
    private int tries;
    private BroadcastReceiver installReceiver;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (!running || i == null) return;
            if (READY_ACTION.equals(i.getAction())) {
                Diag.put("ponte.pronto", "versione " + i.getIntExtra("versione", 0)
                        + (i.getBooleanExtra("ascolto", false) ? ", in ascolto di MG4Link" : ", ascolto di MG4Link NON partito"));
            } else {
                listener.onNav(i);
            }
        }
    };

    Ponte(Context c, Handler bg, Listener l) {
        app = c.getApplicationContext();
        this.bg = bg;
        listener = l;
        link = new ServiceLink(app, "ponte", ServiceLink.byComponent(PKG, SERVICE_CLS, null));
    }

    /** thread bg */
    void start() {
        running = true;
        try {
            IntentFilter f = new IntentFilter(NAV_ACTION);
            f.addAction(READY_ACTION);
            app.registerReceiver(receiver, f, SENDER_PERMISSION, bg);
            receiverOn = true;
        } catch (RuntimeException e) {
            Diag.error("ponte.ascolto", e.toString());
        }
        if (installedVersion() >= VERSION) connect();
        else bg.postDelayed(tryInstall, FIRST_TRY_MS);
    }

    /** thread bg (o chiusura dell'attività, dopo che AaNav ha fermato il thread bg) */
    void stop() {
        running = false;
        bg.removeCallbacks(tryInstall);
        if (receiverOn) {
            try {
                app.unregisterReceiver(receiver);
            } catch (IllegalArgumentException e) {
                Diag.put("ponte.ascolto", "già tolto: " + e.getMessage());
            }
            receiverOn = false;
        }
        dropInstallReceiver();
        if (linkOn) link.stop();
        linkOn = false;
    }

    private void connect() {
        if (linkOn || !running) return;
        linkOn = true;
        link.start();
    }

    /** versionCode del ponte installato, -1 se manca */
    private int installedVersion() {
        try {
            return app.getPackageManager().getPackageInfo(PKG, 0).versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
    }

    private final Runnable tryInstall = new Runnable() {
        @Override public void run() {
            if (!running) return;
            int have = installedVersion();
            if (have >= VERSION) { connect(); return; }
            String why = Firmware.notACar(app);
            if (why != null) { Diag.put("ponte.installa", "non installato: " + why); return; }
            if (!Offline.canTry()) { again("offline"); return; }
            tries++;
            try {
                com.mg4.launcher.ui.Prefs p = new com.mg4.launcher.ui.Prefs(app);
                byte[] apk;
                try {
                    apk = GitHubApi.get(GitHubApi.contents(p.updateRepo(), APK_PATH), p.githubToken(), GitHubApi.RAW, 60_000);
                } catch (GitHubApi.Refused e) {
                    again(e.code == 404 ? "non ancora pubblicato (" + APK_PATH + ")" : "HTTP " + e.code);
                    return;
                }
                String bad = check(apk);
                if (bad != null) { Diag.error("ponte.installa", bad); return; }   // file sbagliato: non si riprova
                install(apk, have);
            } catch (Exception e) {
                again(Diag.netError(e));
            }
        }
    };

    private void again(String why) {
        if (tries < MAX_TRIES) {
            Diag.put("ponte.installa", why + ": riprovo tra 15 minuti");
            bg.postDelayed(tryInstall, RETRY_MS);
        } else {
            Diag.put("ponte.installa", why + ": " + MAX_TRIES + " tentativi, riprovo al prossimo avvio");
        }
    }

    /** null se l'APK è il ponte, con versione sufficiente e la stessa firma del launcher; altrimenti il motivo */
    @SuppressWarnings("deprecation")
    private String check(byte[] apk) throws Exception {
        if (!GitHubApi.looksLikeApk(apk)) return "il file scaricato non è un APK";
        java.io.File f = new java.io.File(app.getCacheDir(), "ponte-controllo.apk");
        try {
            try (OutputStream o = new java.io.FileOutputStream(f)) { o.write(apk); }
            PackageManager pm = app.getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), PackageManager.GET_SIGNATURES);
            if (pi == null) return "APK non leggibile";
            if (!PKG.equals(pi.packageName)) return "APK di un'altra app (" + pi.packageName + ")";
            if (pi.versionCode < VERSION) return "APK vecchio (versione " + pi.versionCode + ", serve " + VERSION + ")";
            Signature[] mine = pm.getPackageInfo(app.getPackageName(), PackageManager.GET_SIGNATURES).signatures;
            if (pi.signatures == null || mine == null || !Arrays.equals(pi.signatures, mine))
                return "firma diversa da quella del launcher";
            return null;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private void install(byte[] apk, int had) throws Exception {
        PackageInstaller pi = app.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(PKG);
        p.setSize(apk.length);
        // come AppInstall: memoria interna esplicita (il firmware MG blocca l'archivio «automatico»)
        p.setInstallLocation(PackageInfo.INSTALL_LOCATION_INTERNAL_ONLY);
        // log della 1.0.3.22: senza questi flag il firmware risponde «Not allowed to install non-system apps on
        // internal storage». Stessi flag di AppInstall (che installa bene le altre app): INSTALL_REPLACE_EXISTING
        // (0x2) + INSTALL_INTERNAL (0x10), campo nascosto letto per reflection.
        try {
            java.lang.reflect.Field fl = PackageInstaller.SessionParams.class.getField("installFlags");
            fl.setInt(p, fl.getInt(p) | 0x2 | 0x10);
        } catch (Throwable t) {
            Diag.error("ponte.installa.flag", t.toString());
        }
        int id = pi.createSession(p);
        dropInstallReceiver();
        installReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                dropInstallReceiver();
                if (!running) return;
                if (st == PackageInstaller.STATUS_SUCCESS) {
                    Diag.put("ponte.installa", (had < 0 ? "installato" : "aggiornato da " + had) + ", versione " + installedVersion());
                    connect();
                } else {
                    Diag.error("ponte.installa", "stato " + st + (msg != null ? " " + msg : ""));
                }
            }
        };
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (OutputStream os = s.openWrite("base.apk", 0, apk.length)) {
                os.write(apk);
                s.fsync(os);
            }
            app.registerReceiver(installReceiver, new IntentFilter(INSTALL_ACTION), PERM_RESULT, bg);
            PendingIntent cb = PendingIntent.getBroadcast(app, id,
                    new Intent(INSTALL_ACTION).setPackage(app.getPackageName()), PendingIntent.FLAG_UPDATE_CURRENT);
            s.commit(cb.getIntentSender());
            Diag.put("ponte.installa", "installazione in corso (" + apk.length / 1024 + " KB)");
        } catch (Exception e) {
            dropInstallReceiver();
            try {
                pi.abandonSession(id);
            } catch (RuntimeException ignored) {
                // sessione già chiusa: niente da fare
            }
            throw e;
        }
    }

    private void dropInstallReceiver() {
        BroadcastReceiver r = installReceiver;
        installReceiver = null;
        if (r == null) return;
        try {
            app.unregisterReceiver(r);
        } catch (IllegalArgumentException e) {
            // già tolto (esito arrivato e chiusura insieme): niente da fare
        }
    }
}
