package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 1.0.1.96: SmartTube come lettore di YouTube. Nella WebView del launcher il video resta nero (il componente MediaTek
 * che converte i fotogrammi per le pagine web è vietato alle app firmate platform: «avc: denied … platform_app …
 * mdp_device»); SmartTube usa un lettore nativo che manda il video direttamente al display.
 * Si installa la versione compilata da F-Droid dai sorgenti («app.smarttube.fdroid»), verificando il certificato
 * di firma di F-Droid. Se è già presente un'altra versione di SmartTube si usa quella.
 */
public final class SmartTube {
    public static final String PKG = "app.smarttube.fdroid";
    /** Impronta SHA-256 del certificato con cui F-Droid firma questa app. */
    private static final String CERT = "33791872DACCF601A31BD73D329245F80F69044F76E1A794586FB857F09DEAA8";
    private static final String API = "https://f-droid.org/api/v1/packages/" + PKG;
    private static final int KNOWN_VERSION = 2460;   // 32.70, verificata; si usa se l'elenco di F-Droid non risponde
    private static final String[] PACKAGES = {
            PKG, "org.smarttube.stable", "org.smarttube.beta", "com.teamsmart.videomanager.tv",
            "com.liskovsoft.smarttubetv.beta", "com.liskovsoft.smarttubetv",
    };

    private SmartTube() { }

    public static boolean is(String pkg) {
        if (pkg == null) return false;
        for (String p : PACKAGES) if (p.equals(pkg)) return true;
        return false;
    }

    /** Pacchetto di SmartTube installato (il primo trovato), o null. */
    public static String installed(Context c) {
        PackageManager pm = c.getPackageManager();
        for (String p : PACKAGES) {
            try {
                pm.getPackageInfo(p, 0);
                return p;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    public static boolean open(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) {
                Diag.error("smarttube.apri", "nessuna schermata di avvio in " + pkg);
                return false;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            VideoAudio.opening(pkg);   // audio in pausa appena si apre, non solo quando parte un video
            c.startActivity(i);
            Diag.put("smarttube.apri", pkg);
            return true;
        } catch (Throwable e) {
            Diag.error("smarttube.apri", e.toString());
            return false;
        }
    }

    /** Scarica da F-Droid l'ultima versione consigliata e la installa. */
    public static void install(Context c, AppInstall.Listener l) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            int v = KNOWN_VERSION;
            try {
                int s = new org.json.JSONObject(get(API)).optInt("suggestedVersionCode", 0);
                if (s > v) v = s;
            } catch (Throwable e) {
                Diag.error("smarttube.versione", e.toString());
            }
            Diag.put("smarttube.versione", String.valueOf(v));
            AppInstall.run(app, "https://f-droid.org/repo/" + PKG + "_" + v + ".apk", PKG, CERT, l);
        }, "mg4-smarttube").start();
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "MG4Launcher");
        try {
            if (c.getResponseCode() != 200) throw new Exception("risposta " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                return bo.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }
}
