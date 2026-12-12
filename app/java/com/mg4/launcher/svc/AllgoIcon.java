package com.mg4.launcher.svc;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;

import java.io.File;

/**
 * 06/12/2026 (Chat N, l'utente 10:06): icona di Android Auto sempre quella dell'app AllGo originale della radio.
 * Con MG4Link installato come aggiornamento dello stesso pacchetto Android restituisce l'icona di MG4Link; l'APK
 * originale resta però in sola lettura nella partizione di sistema, e l'icona si legge da lì. Se il file non si trova
 * o non si legge, restituisce null e chi chiama tiene l'icona di prima.
 */
public final class AllgoIcon {
    private static final String PKG = "com.allgo.app.androidauto";
    /** cartelle di sistema dove può stare l'APK originale (percorso noto: /system/app/AAP_EH32) */
    private static final String[] DIRS = {"/system/app", "/system/priv-app", "/vendor/app", "/product/app", "/system/product/app"};
    private static String path;
    private static boolean searched;
    private static Drawable cached;

    private AllgoIcon() { }

    /** l'icona dell'APK originale, oppure null se non c'è */
    public static synchronized Drawable get(Context c) {
        if (cached != null) return cached;
        PackageManager pm = c.getPackageManager();
        if (!searched) {
            searched = true;
            path = find(pm);
            Diag.put("icona.allgo", path == null ? "apk originale non trovato" : path);
        }
        if (path == null) return null;
        try {
            PackageInfo pi = pm.getPackageArchiveInfo(path, 0);
            if (pi == null || pi.applicationInfo == null) return null;
            ApplicationInfo ai = pi.applicationInfo;
            ai.sourceDir = path;
            ai.publicSourceDir = path;
            Drawable d = pm.getApplicationIcon(ai);
            // l'icona di default di Android non vale: meglio quella di prima
            if (d == null || d.equals(pm.getDefaultActivityIcon())) return null;
            cached = d;
            return d;
        } catch (Throwable e) {
            Diag.put("icona.allgo.errore", String.valueOf(e));
            path = null;
            return null;
        }
    }

    /** cerca nelle cartelle di sistema (una o due livelli) l'APK del pacchetto di Android Auto */
    private static String find(PackageManager pm) {
        for (String dir : DIRS) {
            File[] top = new File(dir).listFiles();
            if (top == null) continue;
            for (File f : top) {
                if (f.isDirectory()) {
                    File[] in = f.listFiles();
                    if (in == null) continue;
                    for (File g : in) if (matches(pm, g)) return g.getAbsolutePath();
                } else if (matches(pm, f)) return f.getAbsolutePath();
            }
        }
        return null;
    }

    private static boolean matches(PackageManager pm, File f) {
        if (!f.getName().endsWith(".apk")) return false;
        PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
        return pi != null && PKG.equals(pi.packageName);
    }
}
