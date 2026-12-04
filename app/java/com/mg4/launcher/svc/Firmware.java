package com.mg4.launcher.svc;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.Locale;

/**
 * Su che cosa gira il launcher (riscritto da capo il 17/11/2026).
 * <ul>
 *   <li>{@link #SWI68}: l'unità per cui è fatto. Si riconosce dalle app di serie com.saicmotor.hmi.*.</li>
 *   <li>{@link #SWI69}: l'unità più nuova. Ha il fornitore di configurazione com.saicmotor.caradapter.featureprovider
 *   e servizi diversi: il launcher non tenta nessun collegamento e rimanda alla pagina del progetto.</li>
 *   <li>{@link #OTHER}: né l'una né l'altra (telefono, emulatore).</li>
 * </ul>
 * La risposta si calcola una volta sola e finisce nel log («firmware»).
 */
public final class Firmware {
    public static final int SWI68 = 0, SWI69 = 1, OTHER = 2;
    public static final String SWI69_URL = "https://github.com/andneg7/rivela-mg4-launcher";

    private static final String SWI69_PROVIDER = "com.saicmotor.caradapter.featureprovider";
    /** basta una di queste per dire SWI68 */
    private static final String[] SWI68_APPS = {"launcher", "systemsettings", "radio", "hvac", "btcall", "aroundview",
            "vehiclesettings"};
    private static final String[] PHONE_BRANDS = {"google", "oneplus", "samsung", "xiaomi", "redmi", "huawei", "oppo",
            "motorola", "sony", "nothing"};

    private static Integer kind;

    private Firmware() { }

    /** true se il launcher non è per questo dispositivo: niente collegamenti ai servizi dell'auto */
    public static boolean wrong(Context c) {
        return kind(c) != SWI68;
    }

    public static synchronized int kind(Context c) {
        if (kind != null) return kind;
        PackageManager pm = c.getPackageManager();
        boolean provider;
        try {
            provider = pm.resolveContentProvider(SWI69_PROVIDER, 0) != null;
        } catch (RuntimeException e) {
            provider = false;
        }
        StringBuilder missing = new StringBuilder();
        int present = 0;
        for (String app : SWI68_APPS) {
            if (installed(pm, "com.saicmotor.hmi." + app)) present++;
            else missing.append(missing.length() == 0 ? "" : ", ").append(app);
        }
        kind = provider ? SWI69 : present > 0 ? SWI68 : OTHER;
        String what = kind == SWI68 ? "SWI68" : kind == SWI69 ? "SWI69 (versione sbagliata)" : "non riconosciuto (nessuna app MG)";
        Diag.put("firmware", what + " · fornitore config " + (provider ? "sì" : "no") + " · app MG " + present + "/"
                + SWI68_APPS.length + (missing.length() > 0 ? " (mancano: " + missing + ")" : ""));
        return kind;
    }

    /**
     * Motivo per cui questo non è il computer di un'auto (emulatore, telefono, nessuna app MG), oppure null se lo è
     * (anche con l'altra versione del firmware). Su questi dispositivi niente log e, sull'emulatore, la demo.
     */
    public static String notACar(Context c) {
        String device = Build.MANUFACTURER + " " + Build.MODEL;
        if (emulator()) return "emulatore (" + device + ")";
        if (kind(c) == OTHER) return "firmware non riconosciuto, nessuna app MG (" + device + ")";
        String brand = low(Build.BRAND), maker = low(Build.MANUFACTURER);
        for (String b : PHONE_BRANDS) if (b.equals(brand) || b.equals(maker)) return "telefono (" + device + ")";
        return null;
    }

    /** i segni lasciati dagli emulatori di Android Studio nelle proprietà del sistema */
    private static boolean emulator() {
        String fp = low(Build.FINGERPRINT), hw = low(Build.HARDWARE), product = low(Build.PRODUCT), model = low(Build.MODEL);
        return fp.startsWith("generic") || fp.contains("emulator") || fp.contains("sdk_gphone")
                || hw.contains("goldfish") || hw.contains("ranchu")
                || product.contains("sdk") || product.contains("emulator")
                || model.startsWith("generic") || model.contains("emulator") || model.contains("android sdk built for");
    }

    private static boolean installed(PackageManager pm, String pkg) {
        try {
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return false;
        }
    }

    private static String low(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
