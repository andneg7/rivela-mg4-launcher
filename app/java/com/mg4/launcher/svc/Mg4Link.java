package com.mg4.launcher.svc;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 01/12/2026 (Chat N, l'utente 23:27): MG4Link tra le app scaricabili. MG4Link (Skittle6938, AGPL-3.0, app a parte: il
 * launcher la scarica e la installa, non ne contiene codice) prende il posto di Android Auto di serie (AllGo) con lo
 * stesso pacchetto {@code com.allgo.app.androidauto}: si installa sopra l'app di sistema come aggiornamento, e per
 * tornare indietro basta «Disinstalla aggiornamenti». L'APK si prende dalle release GitHub dell'autore, mai
 * ripubblicato da noi. Il nome del file cambia a ogni versione (MG4Link_&lt;versione&gt;.apk): l'indirizzo si legge
 * dall'API delle release. Controllo prima di installare: pacchetto e impronta SHA-256 del certificato, che è la chiave
 * platform dell'unità (la stessa del launcher; verificato su 2.2.7 e 2.2.8-beta18 il 01/12/2026).
 */
public final class Mg4Link {
    public static final String PKG = "com.allgo.app.androidauto";
    private static final String CERT = "C8A2E9BCCF597C2FB6DC66BEE293FC13F2FC47EC77BC6B2B0D52C11F51192AB8";
    private static final String RELEASES = "https://api.github.com/repos/Skittle6938/MG4Link/releases?per_page=10";
    /** anche le beta (scelta dell'utente): la mappa nel riquadro c'è solo dalla 2.2.8-beta11 */
    private static final boolean WITH_BETA = true;
    /** versione verificata, se l'API di GitHub non risponde */
    private static final String KNOWN_TAG = "2.2.7";
    private static final String KNOWN = "https://github.com/Skittle6938/MG4Link/releases/download/v2.2.7/MG4Link_2.2.7.apk";

    /** ultima versione pubblicata: nome (senza «v») e indirizzo dell'APK */
    public static final class Release {
        public final String version, url;

        Release(String version, String url) {
            this.version = version;
            this.url = url;
        }
    }

    public interface ReleaseListener {
        /** sul thread principale; null se non è stato possibile leggerla */
        void got(Release r);
    }

    private Mg4Link() { }

    /** versione di MG4Link installata, oppure null se c'è Android Auto di serie (o niente) */
    public static String installedVersion(Context c) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(PKG, 0);
            ApplicationInfo ai = pi.applicationInfo;
            boolean updated = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            boolean named = String.valueOf(pm.getApplicationLabel(ai)).contains("MG4Link");
            return named || updated ? pi.versionName : null;
        } catch (PackageManager.NameNotFoundException e) {
            return null;   // niente Android Auto sull'unità: si può installare lo stesso
        } catch (Throwable e) {
            Diag.error("mg4link.versione", e.toString());
            return null;
        }
    }

    /** legge l'ultima release dal sito di GitHub, in un thread a parte */
    public static void latest(ReleaseListener l) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Release r = null;
            try {
                JSONArray a = new JSONArray(GitHubApi.text(RELEASES, null, GitHubApi.JSON));
                for (int i = 0; i < a.length() && r == null; i++) {
                    JSONObject o = a.getJSONObject(i);
                    if (o.optBoolean("draft") || (!WITH_BETA && o.optBoolean("prerelease"))) continue;
                    JSONArray as = o.optJSONArray("assets");
                    for (int j = 0; as != null && j < as.length(); j++) {
                        JSONObject f = as.getJSONObject(j);
                        if (f.optString("name").endsWith(".apk")) {
                            r = new Release(o.optString("tag_name").replaceFirst("^v", ""), f.optString("browser_download_url"));
                            break;
                        }
                    }
                }
                Diag.put("mg4link.ultima", r == null ? "nessuna release con APK" : r.version);
            } catch (Throwable e) {
                Diag.error("mg4link.ultima", Diag.netError(e));
            }
            final Release found = r;
            main.post(() -> l.got(found));
        }, "mg4-mg4link").start();
    }

    /** true se {@code installed} è uguale o più nuova di {@code offered} (es. 2.2.8-beta18 contro 2.2.7) */
    public static boolean upToDate(String installed, String offered) {
        return installed != null && offered != null && compare(installed, offered) >= 0;
    }

    /** confronto di versioni «2.2.8-beta18»: prima i numeri, a parità la stabile vale più della beta */
    static int compare(String a, String b) {
        long[] x = parts(a), y = parts(b);
        for (int i = 0; i < x.length; i++) if (x[i] != y[i]) return x[i] < y[i] ? -1 : 1;
        return 0;
    }

    private static long[] parts(String v) {
        long[] p = new long[5];
        String[] mb = v.trim().toLowerCase(java.util.Locale.ROOT).split("-", 2);
        String[] n = mb[0].split("\\.");
        for (int i = 0; i < 3 && i < n.length; i++) p[i] = num(n[i]);
        // stabile = Long.MAX_VALUE, beta N = N
        p[3] = mb.length > 1 ? num(mb[1]) : Long.MAX_VALUE;
        return p;
    }

    private static long num(String s) {
        String d = s.replaceAll("[^0-9]", "");
        if (d.isEmpty()) return 0;
        try {
            return Long.parseLong(d);
        } catch (NumberFormatException e) {
            return 0;   // numero troppo lungo: non succede con i nomi delle release, si tratta come 0
        }
    }

    /** scarica e installa sopra Android Auto di serie; se l'indirizzo manca si usa la versione verificata */
    public static void install(Context c, Release r, AppInstall.Listener l) {
        final Context app = c.getApplicationContext();
        if (r == null) {
            Diag.put("mg4link.installa", "ultima non letta: provo la " + KNOWN_TAG);
            AppInstall.run(app, KNOWN, PKG, CERT, l);
            return;
        }
        Diag.put("mg4link.installa", r.version);
        AppInstall.run(app, r.url, PKG, CERT, l);
    }
}
