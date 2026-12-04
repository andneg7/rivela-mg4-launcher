package com.mg4.launcher.svc;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 1.0.1.94: blocco in marcia per le app video installate da fuori (SmartTube, NewPipe, LibreTube, YouTube, VLC,
 * Netflix…), come per lo YouTube interno del launcher.
 *
 * Con l'auto fuori da P ({@link VehicleClient#parked()} falso):
 * - l'audio di queste app va in pausa (sessioni media, anche se l'app è in sottofondo: «pausa completa»);
 * - se una di queste app è in primo piano, il launcher la copre con una finestra sopra («Video in pausa durante la
 *   guida») che prende tutti i tocchi e ha un pulsante per tornare alla home.
 * Tornati in P la copertura sparisce e riparte solo quello che era stato messo in pausa da qui.
 * Se la finestra sopra le app non si può aprire, si torna alla home del launcher (log «videoBlocco.*»).
 * Opzione: Impostazioni › Sistema › «Blocca i video in marcia» (di serie accesa).
 *
 * 1.0.1.97: SmartTube è fatta per il telecomando e senza il tasto Indietro ci si resta bloccati dentro (ricerca,
 * menu, lettore). Ad auto in P, quando SmartTube è davanti, il launcher mostra un piccolo pulsante «Indietro» sopra
 * l'app (si sposta trascinandolo, la posizione resta salvata). Il tasto viene dato dal servizio di accessibilità del
 * launcher o, se non è attivo, iniettato come tasto di sistema. Le finestre sopra le app usano il permesso di
 * sistema oppure, se non basta, il servizio di accessibilità.
 *
 * 1.0.1.100:
 * - Solo Wi-Fi (Impostazioni › Sistema › «Video solo con Wi-Fi», di serie acceso): senza Wi-Fi le app video vanno
 *   in pausa e quella davanti viene coperta («Video solo con Wi-Fi»), come in marcia. Niente video sul 4G.
 * - Schermo intero (Impostazioni › Sistema › «App video a schermo intero», di serie acceso): le app video
 *   installate vanno nella regola di sistema «policy_control» (immersive.full), così l'auto nasconde le sue barre.
 *   Si scrive solo se la regola è vuota o l'aveva scritta il launcher, per non toccare impostazioni d'altri.
 */
public final class VideoGuard {
    /** App video note: pacchetti esatti. */
    private static final String[] VIDEO_APPS = {
            // YouTube e client alternativi
            "com.google.android.youtube", "com.google.android.apps.youtube.music.video",
            "app.revanced.android.youtube", "app.rvx.android.youtube",
            "com.teamsmart.videomanager.tv", "com.liskovsoft.smarttubetv", "com.liskovsoft.smarttubetv.beta",
            "org.smarttube.stable", "org.smarttube.beta", "app.smarttube.fdroid",
            "org.schabi.newpipe", "org.polymorphicshade.newpipe", "org.polymorphicshade.tubular",
            "com.github.libretube", "com.github.libretube.debug", "free.rm.skytube.oss", "free.rm.skytube.extra",
            "com.vanced.android.youtube", "com.google.android.youtube.tv",
            // streaming e lettori video
            "com.netflix.mediaclient", "com.amazon.avod.thirdpartyclient", "com.disney.disneyplus",
            "com.dazn", "it.rainet.playrai", "it.mediaset.infinity", "com.sky.go.android", "it.sky.anywhere",
            "tv.twitch.android.app", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
            "org.videolan.vlc", "org.xbmc.kodi", "com.mxtech.videoplayer.ad", "com.mxtech.videoplayer.pro",
            "is.xyz.mpv", "com.brouken.player", "com.plexapp.android", "org.jellyfin.mobile",
            "com.dailymotion.dailymotion", "com.vimeo.android.videoapp", "com.google.android.apps.youtube.kids",
    };
    private static final long TICK_MS = 1000, RESCAN_MS = 60_000;

    private static Context app;
    private static Handler h;
    private static WindowManager wm;
    private static View cover, keys;
    private static WindowManager coverWm, keysWm;
    private static WindowManager.LayoutParams keysLp;
    private static boolean overlayFailed;
    private static final Set<String> installed = new HashSet<>();
    private static final Set<String> pausedByUs = new HashSet<>();
    private static long lastScan;
    private static boolean wasParked = true, wasWifi = true;
    private static String coverReason, lastPolicy;

    private VideoGuard() { }

    public static synchronized void start(Context c) {
        if (h != null) return;
        app = c.getApplicationContext();
        h = new Handler(Looper.getMainLooper());
        wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        h.postDelayed(VideoGuard::tick, 5000);
        AaTempStrip.start(app);   // 02/12/2026 (Chat T): temperatura esterna accanto ad Android Auto
    }

    private static boolean enabled() {
        return app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getBoolean("bloccoVideo", true);
    }

    /** Elenco delle app video conosciute: per le altre parti del launcher (es. elenco app). */
    public static boolean isVideoApp(String pkg) {
        if (pkg == null) return false;
        for (String p : VIDEO_APPS) if (p.equals(pkg)) return true;
        return false;
    }

    private static void rescan() {
        lastScan = System.currentTimeMillis();
        Set<String> now = new HashSet<>();
        PackageManager pm = app.getPackageManager();
        for (String p : VIDEO_APPS) {
            try {
                pm.getPackageInfo(p, 0);
                now.add(p);
            } catch (PackageManager.NameNotFoundException ignored) {
            } catch (Throwable ignored) {
            }
        }
        if (!now.equals(installed)) {
            installed.clear();
            installed.addAll(now);
            Diag.put("videoBlocco.app", installed.isEmpty() ? "nessuna app video installata" : String.join(", ", installed));
        }
    }

    private static void tick() {
        try {
            if (System.currentTimeMillis() - lastScan > RESCAN_MS) rescan();
            applyImmersive();
            boolean on = enabled();
            boolean parked = VehicleClient.parked();
            boolean wifiOnly = pref("videoSoloWifi");
            boolean wifi = onWifi();
            if (wifi != wasWifi) Diag.put("videoBlocco.rete", wifi ? "Wi-Fi" : "senza Wi-Fi");
            String top = installed.isEmpty() ? null : topPackage();
            boolean blocking = false;
            String reason = installed.isEmpty() ? null
                    : (on && !parked) ? "guida" : (wifiOnly && !wifi) ? "wifi" : null;
            if (reason != null) {
                pauseSessions();
                if (top != null && installed.contains(top)) {
                    showCover(top, reason);
                    blocking = true;
                } else hideCover();
            } else {
                hideCover();
                resume();
            }
            wasWifi = wifi;
            // SmartTube davanti e non coperta: pulsante Indietro
            if (!blocking && SmartTube.is(top)) {
                showKeys();
                fadeKeys(top);
            } else hideKeys();
            wasParked = parked;
        } catch (Throwable e) {
            Diag.error("videoBlocco", e.toString());
        }
        h.postDelayed(VideoGuard::tick, TICK_MS);
    }

    private static boolean pref(String k) {
        return app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getBoolean(k, true);
    }

    private static boolean onWifi() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.Network n = cm.getActiveNetwork();
            if (n == null) return false;
            android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            return nc != null && (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET));
        } catch (Throwable e) {
            return false;
        }
    }

    /** Regola di sistema per lo schermo intero delle app video (vedi testa della classe). */
    private static void applyImmersive() {
        try {
            android.content.ContentResolver cr = app.getContentResolver();
            android.content.SharedPreferences sp = app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
            String cur = android.provider.Settings.Global.getString(cr, "policy_control");
            String ours = sp.getString("policyControlNostro", null);
            boolean mine = cur == null || cur.isEmpty() || cur.equals(ours);
            String want = null;
            if (pref("videoSchermoIntero") && !installed.isEmpty()) want = "immersive.full=" + String.join(",", new java.util.TreeSet<>(installed));
            if (want != null && want.equals(cur)) return;
            if (!mine) {
                if (!String.valueOf(cur).equals(lastPolicy)) Diag.put("videoBlocco.schermoIntero", "regola già usata da altri, non la tocco: " + cur);
                lastPolicy = cur;
                return;
            }
            if (want == null && (cur == null || cur.isEmpty())) return;
            android.provider.Settings.Global.putString(cr, "policy_control", want);
            sp.edit().putString("policyControlNostro", want).apply();
            Diag.put("videoBlocco.schermoIntero", want == null ? "tolto" : want);
        } catch (Throwable e) {
            Diag.error("videoBlocco.schermoIntero", e.toString());
        }
    }

    private static String topPackage() {
        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            @SuppressWarnings("deprecation")
            List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(1);
            if (tasks == null || tasks.isEmpty() || tasks.get(0).topActivity == null) return null;
            return tasks.get(0).topActivity.getPackageName();
        } catch (Throwable e) {
            return null;
        }
    }

    private static List<MediaController> sessions() {
        MediaSessionManager msm = (MediaSessionManager) app.getSystemService(Context.MEDIA_SESSION_SERVICE);
        return msm.getActiveSessions(null);
    }

    /** In marcia: tutto quello che suona dalle app video va in pausa (si ricorda cosa, per farlo ripartire in P). */
    private static void pauseSessions() {
        try {
            for (MediaController mc : sessions()) {
                String p = mc.getPackageName();
                if (!installed.contains(p)) continue;
                PlaybackState ps = mc.getPlaybackState();
                int st = ps == null ? PlaybackState.STATE_NONE : ps.getState();
                if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) {
                    mc.getTransportControls().pause();
                    if (pausedByUs.add(p)) Diag.put("videoBlocco.pausa", p);
                }
            }
        } catch (SecurityException e) {
            Diag.error("videoBlocco.sessioni", "permesso negato: " + e.getMessage());
        } catch (Throwable e) {
            Diag.error("videoBlocco.sessioni", e.toString());
        }
    }

    /** Di nuovo in P: riparte solo ciò che è stato messo in pausa da qui. */
    private static void resume() {
        if (pausedByUs.isEmpty()) return;
        try {
            for (MediaController mc : sessions()) {
                String p = mc.getPackageName();
                if (!pausedByUs.contains(p)) continue;
                PlaybackState ps = mc.getPlaybackState();
                if (ps != null && ps.getState() == PlaybackState.STATE_PAUSED) mc.getTransportControls().play();
            }
            Diag.put("videoBlocco.ripresa", String.join(", ", pausedByUs));
        } catch (Throwable e) {
            Diag.error("videoBlocco.ripresa", e.toString());
        }
        pausedByUs.clear();
    }

    private static String label(String pkg) {
        try {
            PackageManager pm = app.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable e) {
            return pkg;
        }
    }

    private static void showCover(String pkg, String reason) {
        if (cover != null && reason.equals(coverReason)) return;
        hideCover();
        coverReason = reason;
        boolean drive = "guida".equals(reason);
        if (overlayFailed) {   // niente finestra sopra le app: si torna alla home del launcher
            goHome("senza finestra sopra le app");
            return;
        }
        boolean it = L.it();
        float d = app.getResources().getDisplayMetrics().density;
        LinearLayout b = new LinearLayout(app);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundColor(0xF50E0E12);
        b.setClickable(true);
        TextView t1 = new TextView(app);
        t1.setText(drive ? (it ? "Video in pausa durante la guida" : "Video paused while driving")
                : (it ? "Video solo con il Wi-Fi" : "Video on Wi-Fi only"));
        t1.setTextColor(0xFFFFFFFF);
        t1.setTextSize(30);
        t1.setGravity(Gravity.CENTER);
        b.addView(t1, new LinearLayout.LayoutParams(-2, -2));
        TextView t2 = new TextView(app);
        t2.setText(drive ? (it ? label(pkg) + " si sblocca da solo quando l'auto è in P."
                        : label(pkg) + " unlocks on its own when the car is in P.")
                : (it ? "Collegati a una rete Wi-Fi: " + label(pkg) + " si sblocca da solo. Sul 4G i video restano fermi."
                        : "Connect to a Wi-Fi network: " + label(pkg) + " unlocks on its own. Videos stay stopped on 4G."));
        t2.setTextColor(0xB3FFFFFF);
        t2.setTextSize(22);
        t2.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(-2, -2);
        l2.topMargin = Math.round(10 * d);
        b.addView(t2, l2);
        TextView home = new TextView(app);
        home.setText(it ? "Torna alla home" : "Back to Home");
        home.setTextColor(0xFFFFFFFF);
        home.setTextSize(22);
        home.setGravity(Gravity.CENTER);
        int pad = Math.round(36 * d);
        home.setPadding(pad, 0, pad, 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x2EFFFFFF);
        bg.setCornerRadius(30 * d);
        home.setBackground(bg);
        home.setClickable(true);
        home.setOnClickListener(v -> goHome("pulsante"));
        LinearLayout.LayoutParams l3 = new LinearLayout.LayoutParams(-2, Math.round(60 * d));
        l3.topMargin = Math.round(32 * d);
        b.addView(home, l3);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.setTitle("MG4 blocco video");
        coverWm = addOverlay(b, lp);
        if (coverWm != null) {
            cover = b;
            Diag.put("videoBlocco.copertura", "sì · " + pkg + " · " + (drive ? "guida" : "senza Wi-Fi"));
        } else {
            overlayFailed = true;
            goHome("finestra non permessa");
        }
    }

    private static void hideCover() {
        if (cover == null) return;
        try {
            coverWm.removeView(cover);
        } catch (Throwable ignored) {
        }
        cover = null;
        coverReason = null;
        Diag.put("videoBlocco.copertura", "no");
    }

    /**
     * Mette una finestra sopra le altre app: prima con il permesso di sistema (TYPE_APPLICATION_OVERLAY), poi con il
     * servizio di accessibilità del launcher (TYPE_ACCESSIBILITY_OVERLAY). Restituisce il gestore usato, o null.
     */
    private static WindowManager addOverlay(View v, WindowManager.LayoutParams lp) {
        try {
            wm.addView(v, lp);
            Diag.put("videoBlocco.finestra", "permesso di sistema");
            return wm;
        } catch (Throwable e) {
            Diag.error("videoBlocco.finestra", "permesso di sistema negato: " + e);
        }
        android.accessibilityservice.AccessibilityService a = BootAccessibility.active();
        if (a != null) {
            try {
                WindowManager w = (WindowManager) a.getSystemService(Context.WINDOW_SERVICE);
                lp.type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
                w.addView(v, lp);
                Diag.put("videoBlocco.finestra", "servizio di accessibilità");
                return w;
            } catch (Throwable e) {
                Diag.error("videoBlocco.finestra", "anche con l'accessibilità: " + e);
            }
        }
        return null;
    }

    // ---- pulsante Indietro sopra SmartTube

    private static void showKeys() {
        if (keys != null || keysFailed) return;
        final float d = app.getResources().getDisplayMetrics().density;
        final int size = Math.round(64 * d);
        final android.content.SharedPreferences sp = app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
        android.widget.ImageView iv = new android.widget.ImageView(app);
        iv.setImageResource(com.mg4.launcher.R.drawable.ic_chev_left);
        iv.setColorFilter(0xFFFFFFFF);
        int pad = Math.round(16 * d);
        iv.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xA6000000);
        bg.setStroke(Math.max(1, Math.round(1.5f * d)), 0x66FFFFFF);
        iv.setBackground(bg);
        iv.setContentDescription(L.it() ? "Indietro" : "Back");
        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,   // un tocco su SmartTube lo fa ricomparire
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        android.util.DisplayMetrics dm = app.getResources().getDisplayMetrics();
        lp.x = sp.getInt("indietroX", dm.widthPixels - size - Math.round(24 * d));
        lp.y = sp.getInt("indietroY", Math.round(24 * d));
        lp.setTitle("MG4 tasto indietro");
        final int slop = android.view.ViewConfiguration.get(app).getScaledTouchSlop();
        iv.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            boolean moved;

            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_OUTSIDE:
                        wakeKeys();
                        return false;
                    case android.view.MotionEvent.ACTION_DOWN:
                        wakeKeys();
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        moved = false;
                        v.setAlpha(0.6f);
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (!moved && Math.hypot(dx, dy) > slop * 2) moved = true;
                        if (moved && keysWm != null) {
                            android.util.DisplayMetrics m = app.getResources().getDisplayMetrics();
                            lp.x = Math.max(0, Math.min(m.widthPixels - size, startX + Math.round(dx)));
                            lp.y = Math.max(0, Math.min(m.heightPixels - size, startY + Math.round(dy)));
                            try {
                                keysWm.updateViewLayout(v, lp);
                            } catch (Throwable ignored) {
                            }
                        }
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_UP:
                        v.setAlpha(1f);
                        if (moved) sp.edit().putInt("indietroX", lp.x).putInt("indietroY", lp.y).apply();
                        else back();
                        return true;
                    case android.view.MotionEvent.ACTION_CANCEL:
                        v.setAlpha(1f);
                        return true;
                }
                return false;
            }
        });
        keysWm = addOverlay(iv, lp);
        if (keysWm != null) {
            keys = iv;
            keysLp = lp;
            keysHidden = false;
            lastKeysTouch = android.os.SystemClock.uptimeMillis();
            Diag.put("smarttube.indietro", "pulsante mostrato");
        } else {
            keysFailed = true;
            Diag.error("smarttube.indietro", "pulsante non mostrabile (nessuna finestra sopra le app)");
        }
    }

    private static boolean keysFailed;

    private static void hideKeys() {
        if (keys == null) return;
        keys.animate().cancel();
        try {
            keysWm.removeView(keys);
        } catch (Throwable ignored) {
            // la finestra può essere già stata tolta dal sistema: niente da fare
        }
        keys = null;
        keysHidden = false;
    }

    // Il pulsante sparisce mentre SmartTube fa vedere un video e nessuno tocca lo schermo da KEYS_IDLE_MS;
    // nei menu, nella ricerca e in pausa resta visibile. Nascosto non è toccabile (il tocco va a SmartTube).
    private static final long KEYS_IDLE_MS = 4000;
    private static boolean keysHidden;
    private static long lastKeysTouch;
    private static boolean sessionsFailed;

    /** Chiamato a ogni giro di tick con SmartTube davanti. */
    private static void fadeKeys(String pkg) {
        if (keys == null) return;
        boolean idle = android.os.SystemClock.uptimeMillis() - lastKeysTouch > KEYS_IDLE_MS;
        setKeysHidden(idle && isPlaying(pkg));   // video in pausa o finito: torna visibile
    }

    /** Un tocco dello schermo (sul pulsante o su SmartTube): il pulsante ricompare e il conto riparte. */
    private static void wakeKeys() {
        lastKeysTouch = android.os.SystemClock.uptimeMillis();
        setKeysHidden(false);
    }

    private static void setKeysHidden(boolean hide) {
        if (keys == null || keysLp == null || keysHidden == hide) return;
        keysHidden = hide;
        keys.animate().cancel();
        keys.animate().alpha(hide ? 0f : 1f).setDuration(hide ? 400 : 150).start();
        if (hide) keysLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else keysLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try {
            keysWm.updateViewLayout(keys, keysLp);
        } catch (Throwable e) {
            Diag.error("smarttube.indietro", "aggiornamento non riuscito: " + e);
        }
        Diag.put("smarttube.indietro", hide ? "nascosto (video)" : "visibile");
    }

    /** true se la sessione multimediale dell'app sta riproducendo (o caricando) un video. */
    private static boolean isPlaying(String pkg) {
        try {
            for (MediaController mc : sessions()) {
                if (!pkg.equals(mc.getPackageName())) continue;
                PlaybackState ps = mc.getPlaybackState();
                int st = ps == null ? PlaybackState.STATE_NONE : ps.getState();
                if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) return true;
            }
        } catch (Throwable e) {
            if (!sessionsFailed) Diag.error("smarttube.indietro", "sessioni non lette: " + e);   // una volta sola
            sessionsFailed = true;
        }
        return false;
    }

    /** Tasto Indietro per l'app davanti: servizio di accessibilità, altrimenti tasto di sistema iniettato. */
    private static void back() {
        if (BootAccessibility.globalBack()) {
            Diag.put("smarttube.indietro", "dato (accessibilità)");
            return;
        }
        new Thread(() -> {
            try {
                Class<?> im = Class.forName("android.hardware.input.InputManager");
                Object inst = im.getMethod("getInstance").invoke(null);
                java.lang.reflect.Method inj = im.getMethod("injectInputEvent", android.view.InputEvent.class, int.class);
                long t = android.os.SystemClock.uptimeMillis();
                for (int action : new int[]{android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP}) {
                    android.view.KeyEvent ev = new android.view.KeyEvent(t, t, action, android.view.KeyEvent.KEYCODE_BACK, 0, 0,
                            android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, android.view.KeyEvent.FLAG_FROM_SYSTEM,
                            android.view.InputDevice.SOURCE_KEYBOARD);
                    inj.invoke(inst, ev, 0);
                }
                Diag.put("smarttube.indietro", "dato (tasto iniettato)");
            } catch (Throwable e) {
                Diag.error("smarttube.indietro", "tasto non dato: " + e);
            }
        }, "mg4-indietro").start();
    }

    private static void goHome(String why) {
        hideCover();
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_HOME);
            i.setPackage(app.getPackageName());
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            app.startActivity(i);
            Diag.put("videoBlocco.home", why);
        } catch (Throwable e) {
            Diag.error("videoBlocco.home", e.toString());
        }
    }
}
