package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/**
 * 1.0.1.100: Aurora Store, client a codice aperto di Google Play (su F-Droid). Netflix e Prime Video non hanno uno
 * scaricamento diretto ufficiale: si prendono da Google Play attraverso Aurora, senza i servizi Google.
 * Il launcher installa Aurora da F-Droid verificando pacchetto e certificato di firma, poi apre la pagina dell'app.
 */
public final class AuroraStore {
    public static final String PKG = "com.aurora.store";
    /** Impronta SHA-256 del certificato con cui F-Droid firma Aurora Store (verificata sul file 4.8.4). */
    private static final String CERT = "5C83C7672B929955DC0A1DB89A5E6AE4389E2EAE7EC939956041694E5815F532";
    private static final int KNOWN_VERSION = 76;   // 4.8.4

    private AuroraStore() { }

    public static boolean installed(Context c) {
        try {
            c.getPackageManager().getPackageInfo(PKG, 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Apre in Aurora la pagina di un'app di Google Play. */
    public static boolean openDetails(Context c, String pkg) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg));
            i.setPackage(PKG);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            Diag.put("aurora.apri", pkg);
            return true;
        } catch (Throwable e) {
            try {
                Intent i = c.getPackageManager().getLaunchIntentForPackage(PKG);
                if (i == null) return false;
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                Diag.put("aurora.apri", "schermata principale (link non accettato: " + e + ")");
                return true;
            } catch (Throwable e2) {
                Diag.error("aurora.apri", e2.toString());
                return false;
            }
        }
    }

    public static void install(Context c, AppInstall.Listener l) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            int v = KNOWN_VERSION;
            try {
                java.net.HttpURLConnection h = (java.net.HttpURLConnection)
                        new java.net.URL("https://f-droid.org/api/v1/packages/" + PKG).openConnection();
                h.setConnectTimeout(10000);
                h.setReadTimeout(15000);
                try (java.util.Scanner sc = new java.util.Scanner(h.getInputStream(), "UTF-8").useDelimiter("\\A")) {
                    int sv = new org.json.JSONObject(sc.hasNext() ? sc.next() : "{}").optInt("suggestedVersionCode", 0);
                    if (sv > v) v = sv;
                } finally {
                    h.disconnect();
                }
            } catch (Throwable e) {
                Diag.error("aurora.versione", e.toString());
            }
            AppInstall.run(app, "https://f-droid.org/repo/" + PKG + "_" + v + ".apk", PKG, CERT, l);
        }, "mg4-aurora").start();
    }
}
