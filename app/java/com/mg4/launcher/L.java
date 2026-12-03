package com.mg4.launcher;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;

import java.util.Locale;

/**
 * Testi del launcher nella lingua giusta (riscritto da capo il 19/11/2026).
 * <p>La lingua è quella scelta nelle impostazioni oppure, con «auto», quella dell'auto se il launcher la conosce
 * (altrimenti l'inglese). I testi stanno in {@code res/values*}/strings.xml, generati da {@code tools/i18n.py}.
 */
public final class L {
    public static final String AUTO = "auto";
    /** lingue disponibili (codice e nome scritto nella lingua stessa): solo italiano e inglese */
    public static final String[] CODES = {"it", "en"};
    public static final String[] NAMES = {"Italiano", "English"};
    private static final String FALLBACK = "en";

    private static volatile Resources texts;
    private static volatile Locale current = Locale.ITALY;
    /** lingua scelta + lingua dell'auto con cui sono stati preparati i testi */
    private static String preparedFor = "";

    private L() {}

    private static Locale carLocale() {
        LocaleList all = Resources.getSystem().getConfiguration().getLocales();
        return all.size() > 0 ? all.get(0) : Locale.getDefault();
    }

    private static boolean known(String code) {
        for (String k : CODES) if (k.equals(code)) return true;
        return false;
    }

    /** lingua da usare per una scelta delle impostazioni: una lingua non più disponibile vale come «auto» */
    public static String resolve(String pref) {
        if (pref != null && !AUTO.equals(pref) && known(pref)) return pref;
        String car = carLocale().getLanguage();
        return known(car) ? car : FALLBACK;
    }

    /** nome della lingua da mostrare; un codice sconosciuto resta com'è */
    public static String nameOf(String code) {
        int i = java.util.Arrays.asList(CODES).indexOf(code);
        return i < 0 ? code : NAMES[i];
    }

    /** prepara i testi; true se la lingua è cambiata rispetto all'ultima volta */
    public static synchronized boolean init(Context c, String pref) {
        String code = resolve(pref);
        String key = code + "|" + carLocale().toLanguageTag();
        if (texts != null && key.equals(preparedFor)) return false;
        preparedFor = key;
        Locale target = "it".equals(code) ? Locale.ITALY : "en".equals(code) ? Locale.UK : new Locale(code);
        Context app = c.getApplicationContext();
        Configuration cfg = new Configuration(app.getResources().getConfiguration());
        cfg.setLocale(target);
        texts = app.createConfigurationContext(cfg).getResources();
        current = target;
        return true;
    }

    /** true con l'italiano (per i testi scritti nel codice nelle due lingue) */
    public static boolean it() {
        return "it".equals(current.getLanguage());
    }

    public static Locale locale() {
        return current;
    }

    public static String s(int id) {
        Resources r = texts;
        return r != null ? r.getString(id) : "";
    }

    public static String f(int id, Object... args) {
        return String.format(current, s(id), args);
    }
}
