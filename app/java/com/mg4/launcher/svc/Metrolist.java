package com.mg4.launcher.svc;

import android.content.Context;

/**
 * 27/11/2026 (chat D, l'utente 23:44): Metrolist, lettore di YouTube Music a codice aperto (GPL, app a parte: il launcher
 * la installa e la apre, non ne contiene codice). Non è su Google Play né su F-Droid: si scarica l'APK ufficiale dalle
 * release GitHub del progetto (MetrolistGroup/Metrolist), con lo stesso controllo delle altre app: nome del pacchetto e
 * impronta SHA-256 del certificato di firma. Per gli aggiornamenti Android accetta solo la stessa firma.
 * minSdk 24, un solo APK con arm64-v8a (verificato sul file 14.0.1, versionCode 155, il 27/11/2026).
 */
public final class Metrolist {
    public static final String PKG = "com.metrolist.music";
    /** Impronta SHA-256 del certificato di firma di Metrolist (CN=Unknown, OU=Metrolist; letta con apksigner sul 14.0.1). */
    private static final String CERT = "E32C4F2EFD7EE9548FAEE22E45A60425F7728A55A610FD5E8AB9364F74B7BCC9";
    private static final String BASE = "https://github.com/MetrolistGroup/Metrolist/releases/";
    /** ultima versione pubblicata (GitHub rimanda al file della release più recente) */
    private static final String LATEST = BASE + "latest/download/Metrolist.apk";
    /** versione verificata, se l'ultima non si scarica o non passa il controllo */
    private static final String KNOWN = BASE + "download/v14.0.1/Metrolist.apk";

    private Metrolist() { }

    public static boolean installed(Context c) {
        try {
            c.getPackageManager().getPackageInfo(PKG, 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    public static void install(Context c, AppInstall.Listener l) {
        final Context app = c.getApplicationContext();
        AppInstall.run(app, LATEST, PKG, CERT, new AppInstall.Listener() {
            @Override public void progress(long done, long total) { l.progress(done, total); }

            @Override public void installing() { l.installing(); }

            @Override public void done(boolean ok, String why) {
                if (ok) {
                    l.done(true, why);
                    return;
                }
                // l'ultima non è andata (file rinominato, firma cambiata, rete): si prova la versione verificata
                Diag.put("metrolist.installa", "ultima versione non installata (" + why + "): provo la 14.0.1");
                AppInstall.run(app, KNOWN, PKG, CERT, l);
            }
        });
    }
}
