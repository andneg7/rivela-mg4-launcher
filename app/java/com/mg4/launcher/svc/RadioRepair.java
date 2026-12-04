package com.mg4.launcher.svc;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Riparazione del servizio radio dei firmware SWI68 vecchi (R46/R59, RadioService_eh32_P), riscritta da capo il
 * 20/11/2026.
 * <p><b>Il guasto.</b> Appena parte, il servizio radio rilegge i promemoria dei programmi DAB salvati e va in crash se
 * uno ha l'ora vuota ({@code ProgramAlarm.setProgramReminder}, NullPointerException). Il promemoria resta salvato,
 * quindi il crash si ripete a ogni avvio; se il servizio muore con la sessione DAB aperta, il system_server va in crash
 * nativo chiudendola e si riavvia tutto l'infotainment.
 * <p><b>La riparazione.</b> Se il buffer dei crash contiene questo crash più recente dell'ultima riparazione, si
 * cancellano i dati del servizio radio (come {@code pm clear}), di norma solo quando il servizio è fermo. Se invece è
 * in <b>crash continuo</b> (almeno {@value #LOOP_CRASHES} crash in {@value #LOOP_WINDOW_MS} ms: muore e riparte da solo
 * e non sarà mai fermo) si cancellano subito. Al massimo {@value #MAX_PER_DAY} riparazioni al giorno.
 * Log: {@code radio.riparazione*}.
 */
public final class RadioRepair {
    public static final String PKG = "com.saicmotor.service.radio";
    static final int LOOP_CRASHES = 3;
    static final long LOOP_WINDOW_MS = 120_000;
    private static final int MAX_PER_DAY = 3;
    private static final long DAY_MS = 86_400_000L;
    private static final String PREFS = "radio_repair", K_DONE = "at", K_DAY = "day", K_COUNT = "count";

    private RadioRepair() {}

    /** quello che si legge nel buffer dei crash */
    static final class Crashes {
        /** ora dell'ultimo crash dei promemoria DAB (0 = nessuno) */
        long last;
        /** quanti negli ultimi {@link #LOOP_WINDOW_MS} ms */
        int recent;
    }

    /** legge gli ultimi 600 righi del buffer «crash» di logcat e trova i crash dei promemoria del servizio radio */
    static Crashes readCrashes() {
        Crashes found = new Crashes();
        long now = System.currentTimeMillis();
        try {
            Process logcat = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-b", "crash", "-v", "time", "-t", "600"});
            try (BufferedReader in = new BufferedReader(new InputStreamReader(logcat.getInputStream(), StandardCharsets.UTF_8))) {
                String when = null;       // ora dell'ultimo «FATAL EXCEPTION»
                boolean ofRadio = false;  // il blocco in corso è del servizio radio
                for (String line; (line = in.readLine()) != null; ) {
                    if (line.contains("FATAL EXCEPTION")) {
                        when = line.length() >= 18 ? line.substring(0, 18) : null;
                        ofRadio = false;
                    } else if (line.contains("Process: " + PKG + ",")) {
                        ofRadio = true;
                    } else if (ofRadio && when != null && line.contains("ProgramAlarm.setProgramReminder")) {
                        ofRadio = false;
                        long t = timeOf(when);
                        found.last = Math.max(found.last, t);
                        long ago = now - t;
                        if (t > 0 && ago >= -60_000 && ago <= LOOP_WINDOW_MS) found.recent++;
                    }
                }
            }
            logcat.waitFor();
        } catch (Exception e) {
            Diag.error("radio.riparazione.log", e.toString());
        }
        return found;
    }

    /** «MM-dd HH:mm:ss.SSS» di logcat in ms, nell'anno giusto (un crash di dicembre letto a gennaio è dell'anno prima) */
    private static long timeOf(String stamp) {
        try {
            Calendar now = Calendar.getInstance(), t = Calendar.getInstance();
            t.setTime(new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).parse(stamp.trim()));
            t.set(Calendar.YEAR, now.get(Calendar.YEAR));
            if (t.getTimeInMillis() > now.getTimeInMillis() + DAY_MS) t.add(Calendar.YEAR, -1);
            return t.getTimeInMillis();
        } catch (Exception e) {
            return 0;
        }
    }

    /** il servizio radio è in esecuzione (nel dubbio sì: meglio non toccarlo) */
    static boolean serviceRunning(Context c) {
        try {
            List<ActivityManager.RunningAppProcessInfo> running =
                    ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getRunningAppProcesses();
            if (running == null) return true;
            for (ActivityManager.RunningAppProcessInfo p : running) {
                String name = p.processName;
                if (name != null && (name.equals(PKG) || name.startsWith(PKG + ":"))) return true;
            }
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * Controlla e, se serve, ripara (su un thread in sottofondo, solo sui firmware vecchi).
     * @return true se il guasto c'è ed è ancora da riparare (servizio in esecuzione, troppe riparazioni oggi o
     * riparazione non riuscita)
     */
    public static boolean check(Context c) {
        Crashes crashes = readCrashes();
        SharedPreferences sp;
        try {   // memoria leggibile anche prima dello sblocco dell'utente
            sp = c.getApplicationContext().createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        } catch (Exception e) {
            Diag.error("radio.riparazione", "preferenze non disponibili: " + e);
            return false;
        }
        long repaired = sp.getLong(K_DONE, 0);
        if (crashes.last == 0) {
            Diag.put("radio.riparazione", repaired == 0 ? "nessun crash dei promemoria DAB"
                    : "riparata " + clock(repaired) + ", nessun nuovo crash");
            return false;
        }
        String crashAt = "crash promemoria DAB " + clock(crashes.last);
        if (crashes.last <= repaired) {
            Diag.put("radio.riparazione", "riparata " + clock(repaired) + " (ultimo " + crashAt + ")");
            return false;
        }
        long now = System.currentTimeMillis();
        long dayStart = sp.getLong(K_DAY, 0);
        int today = now - dayStart < DAY_MS ? sp.getInt(K_COUNT, 0) : 0;
        if (today >= MAX_PER_DAY) {
            Diag.put("radio.riparazione", crashAt + ": già " + today + " riparazioni oggi, mi fermo");
            return true;
        }
        boolean looping = crashes.recent >= LOOP_CRASHES;
        if (!looping && serviceRunning(c)) {
            Diag.put("radio.riparazione", crashAt + ": servizio radio in esecuzione, aspetto che si fermi");
            return true;
        }
        if (looping) Diag.put("radio.riparazione.crashContinuo", crashes.recent + " crash in " + LOOP_WINDOW_MS / 1000
                + " s: cancello i dati anche col servizio in esecuzione");
        String result = clearRadioData(c);
        boolean ok = result.startsWith("ok");
        if (ok) sp.edit().putLong(K_DONE, now).putLong(K_DAY, today == 0 ? now : dayStart).putInt(K_COUNT, today + 1).apply();
        Diag.put("radio.riparazione", crashAt + (looping ? " (crash continuo)" : "") + " → dati del servizio radio cancellati: " + result);
        if (!ok) Diag.error("radio.riparazione", result);
        return !ok;
    }

    /** ActivityManager.clearApplicationUserData(pacchetto, osservatore): nascosto, serve la firma platform */
    private static String clearRadioData(Context c) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            for (Method m : ActivityManager.class.getMethods()) {
                Class<?>[] args = m.getParameterTypes();
                if (!m.getName().equals("clearApplicationUserData") || args.length != 2 || args[0] != String.class) continue;
                Object answer = m.invoke(am, PKG, null);
                return Boolean.TRUE.equals(answer) ? "ok" : "rifiutata (" + answer + ")";
            }
            return "metodo non trovato";
        } catch (Throwable e) {
            Throwable why = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            return "errore: " + why;
        }
    }

    private static String clock(long t) {
        return new SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(new Date(t));
    }
}
