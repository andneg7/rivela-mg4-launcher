package com.mg4.launcher.svc;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserManager;
import android.provider.Settings;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Avvio all'accensione (riscritto da capo il 21/11/2026): le regole comuni al servizio di accessibilità (cambi di
 * finestra) e alla riserva di {@link BootWatcher} (controllo ogni 400 ms).
 * <p><b>La finestra dell'avvio</b> si apre all'accensione o al risveglio dello schermo. Se dentro la finestra compare
 * la home MG (o un'altra home), si riapre il nostro launcher, al massimo {@value #MAX_REOPEN} volte. La finestra resta
 * aperta finché la home MG non è comparsa almeno una volta (su alcune auto arriva dopo il nostro launcher; al massimo
 * 3 minuti); poi dura fino a 60 s dall'inizio, ma almeno 30 s dopo la home MG, e si chiude quando il nostro launcher
 * resta davanti 5 s.
 * <p><b>Non interviene</b> se la home MG è stata aperta apposta da poco (in questa stessa accensione), se davanti c'è
 * un'altra app (retrocamera, CarPlay, Android Auto, chiamata, avvisi), con l'interruttore spento o in officina.
 * Log {@code avvio.*}.
 */
public final class StartGuard {
    private static final long WINDOW_MS = 60_000, AFTER_MG_MS = 30_000, WAIT_MG_MS = 180_000;
    private static final long OURS_STABLE_MS = 5000, ORIGINAL_GRACE_MS = 10 * 60_000L;
    private static final int MAX_REOPEN = 3;
    private static final String K_GRACE_UNTIL = "homeOriginaleFinoA", K_GRACE_BOOT = "homeOriginaleAvvio";
    /** app che all'accensione non si coprono */
    private static final String[] LEAVE_IN_FRONT = {"aroundview", "avm", "rvc", "camera", "btcall", "phone", "dialer", "incall",
            "carplay", "androidauto", "allgo", "telenav", "navi", "map", "waze"};

    /**
     * Rivela 360 e le altre versioni (privata «personale», demo): priorità assoluta, all'accensione non si coprono
     * mai (Chat B 02/12/2026: il controllo tardivo copriva com.mg4mod.view360 perché non contiene nessuna parola di
     * LEAVE_IN_FRONT). Elenco a parte per non toccare la riga di LEAVE_IN_FRONT prenotata dalla SWI69.
     */
    private static final String[] CAMERA_360 = {"com.mg4mod.", "view360", "rivela360"};

    /** il servizio di accessibilità è collegato: la riserva di BootWatcher non serve */
    static volatile boolean a11yConnected;

    // istanti in ms dall'accensione (-1 = non ancora), per la riga avvio.tempi
    private static long atProcess = -1, atA11y = -1, atBoot = -1, atMg = -1, atOurs = -1;
    // finestra dell'avvio
    private static long opened = -1, closesAt = -1, oursSince = -1;
    private static boolean mgSeen;
    private static int reopened;
    private static String cause = "";
    private static final Map<String, Boolean> homeKnown = new HashMap<>();

    private StartGuard() {}

    /**
     * Utente sbloccato? Prima dello sblocco le preferenze del launcher non si leggono e leggerle fa crashare il
     * processo: ogni lavoro dell'avvio aspetta lo sblocco. Questo metodo non legge preferenze.
     */
    public static boolean unlocked(Context c) {
        try {
            UserManager um = (UserManager) c.getSystemService(Context.USER_SERVICE);
            return um == null || um.isUserUnlocked();
        } catch (Throwable e) {
            return true;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
    }

    // ---- home MG aperta apposta

    /**
     * L'utente ha aperto apposta la home MG: per 10 minuti l'avvio non interviene. Si salva il tempo dall'accensione
     * e il numero dell'accensione (l'orologio dell'auto all'avvio può essere indietro di ore).
     */
    public static void userOpenedOriginal(Context c) {
        prefs(c).edit().putLong(K_GRACE_UNTIL, SystemClock.elapsedRealtime() + ORIGINAL_GRACE_MS)
                .putInt(K_GRACE_BOOT, bootCount(c)).apply();
    }

    private static int bootCount(Context c) {
        try {
            return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (Throwable e) {
            return -1;
        }
    }

    private static boolean openedOnPurpose(Context c) {
        SharedPreferences p = prefs(c);
        return p.getInt(K_GRACE_BOOT, -2) == bootCount(c) && SystemClock.elapsedRealtime() < p.getLong(K_GRACE_UNTIL, 0);
    }

    // ---- che cosa c'è davanti

    /** home MG o un'altra home (es. MG4Dash): all'accensione si trattano allo stesso modo */
    static boolean isHome(Context c, String pkg) {
        if (BootWatcher.MG_HOME.equals(pkg)) return true;
        if (pkg == null) return false;
        Boolean known = homeKnown.get(pkg);
        if (known == null) {
            known = HomeLock.isOtherHome(c, pkg);
            homeKnown.put(pkg, known);
            if (known) Diag.put("avvio.altraHome", pkg + " (trattata come la home MG)");
        }
        return known;
    }

    private static boolean leaveInFront(String pkg) {
        String p = pkg.toLowerCase(Locale.ROOT);
        if (isCamera360(p)) return true;
        for (String k : LEAVE_IN_FRONT) if (p.contains(k)) return true;
        return false;
    }

    /** app 360 dell'utente (Rivela 360 o altre versioni) */
    public static boolean isCamera360(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        for (String k : CAMERA_360) if (p.contains(k)) return true;
        return false;
    }

    /** app davanti adesso (REAL_GET_TASKS, dalla firma platform); null se non si sa */
    public static String topPackage(Context c) {
        android.content.ComponentName top = null;
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            @SuppressWarnings("deprecation")
            List<ActivityManager.RunningTaskInfo> first = am.getRunningTasks(1);
            if (first != null && first.size() > 0) top = first.get(0).topActivity;
        } catch (Throwable e) {
            // permesso o servizio mancante: app davanti non nota (succede solo fuori dall'auto)
        }
        return top == null ? null : top.getPackageName();
    }

    // ---- tempi

    public static synchronized void markProcess() {
        if (atProcess < 0) atProcess = Process.getStartElapsedRealtime();
    }

    public static synchronized void markA11y() {
        markProcess();
        if (atA11y < 0) atA11y = SystemClock.elapsedRealtime();
        logTimes();
    }

    public static synchronized void markBoot() {
        markProcess();
        if (atBoot < 0) atBoot = SystemClock.elapsedRealtime();
        logTimes();
    }

    private static String secs(long t) {
        return t < 0 ? "—" : String.format(Locale.ROOT, "%.1fs", t / 1000f);
    }

    private static void logTimes() {
        Diag.put("avvio.tempi", "processo " + secs(atProcess) + " · accessibilità " + secs(atA11y) + " · boot " + secs(atBoot)
                + " · home MG " + secs(atMg) + " · nostro launcher " + secs(atOurs));
    }

    // ---- finestra dell'avvio

    /** apre la finestra dell'avvio (accensione o risveglio dello schermo) */
    public static synchronized void openWindow(Context c, String why) {
        markProcess();
        boolean homeOn = HomeMode.active(c);
        if (!homeOn) Diag.put("avvio.homeRipresa", "no (" + HomeMode.reason(c) + ")");
        if (!homeOn || windowOpen()) return;
        opened = SystemClock.elapsedRealtime();
        closesAt = opened + WAIT_MG_MS;
        mgSeen = false;
        oursSince = -1;
        reopened = 0;
        cause = why;
        Diag.put("avvio.homeRipresa", "controllo in corso (" + why + ")");
    }

    public static synchronized boolean windowOpen() {
        return opened >= 0 && SystemClock.elapsedRealtime() < closesAt;
    }

    /** nella finestra di adesso la home MG è già comparsa (o la finestra è chiusa)? */
    public static synchronized boolean mgSeenInWindow() {
        return opened < 0 || mgSeen;
    }

    private static void closeWindow(String result) {
        Diag.put("avvio.homeRipresa", result + ", tentativi " + reopened + " (" + cause + ")");
        opened = -1;
        closesAt = -1;
        oursSince = -1;
    }

    private static boolean reopenOurs(Context c) {
        if (reopened >= MAX_REOPEN) return false;
        reopened++;
        HomeMode.openOurs(c);
        return true;
    }

    /** nuova app davanti (evento di accessibilità o controllo di riserva) */
    public static synchronized void onForeground(Context c, String pkg) {
        if (pkg == null) return;
        long now = SystemClock.elapsedRealtime();
        boolean ours = c.getPackageName().equals(pkg);
        if (BootWatcher.MG_HOME.equals(pkg) && atMg < 0) {
            atMg = now;
            Diag.put("avvio.primoPiano", pkg + " dopo " + now / 1000 + " s");
            logTimes();
        }
        if (ours && atOurs < 0) {
            atOurs = now;
            logTimes();
        }
        if (opened < 0) return;
        if (now >= closesAt) {
            closeWindow(reopened > 0 ? "sì (tempo scaduto)" : mgSeen ? "no (tempo scaduto)" : "no (home MG mai comparsa in 3 min)");
        } else if (!HomeMode.active(c)) {
            closeWindow("no (" + HomeMode.reason(c) + ")");
        } else if (isHome(c, pkg)) {
            mgAppeared(c, now);
        } else if (ours) {
            if (oursSince < 0) oursSince = now;
            if (now - oursSince < OURS_STABLE_MS) return;
            if (mgSeen) closeWindow(reopened > 0 ? "sì" : "no (già in primo piano)");
            else Diag.put("avvio.homeRipresa", "launcher davanti, in attesa della home MG (" + cause + ")");
        } else {
            oursSince = -1;   // un'altra app (retrocamera, CarPlay, chiamata…): non si tocca
        }
    }

    private static void mgAppeared(Context c, long now) {
        oursSince = -1;
        if (!mgSeen) {
            mgSeen = true;
            // da qui: 60 s dall'inizio, ma almeno 30 s per vedere se la riapertura tiene
            closesAt = Math.max(opened + WINDOW_MS, now + AFTER_MG_MS);
        }
        if (openedOnPurpose(c)) {
            closeWindow("no (home MG aperta apposta)");
            return;
        }
        if (reopenOurs(c)) Diag.put("avvio.homeRipresa", "riaperto il launcher (tentativo " + reopened + ", " + cause + ")");
    }

    /**
     * Qualche secondo dopo l'accensione la home MG non è comparsa e davanti non c'è un'app da lasciare (es. la
     * proiezione sul quadro): si apre comunque il launcher. Dal servizio di accessibilità.
     */
    public static synchronized void lateCheck(Context c) {
        if (opened < 0 || !windowOpen() || mgSeen || atOurs >= 0 && oursSince >= 0) return;
        if (!HomeMode.active(c) || openedOnPurpose(c)) return;
        String top = topPackage(c);
        if (top != null && (c.getPackageName().equals(top) || leaveInFront(top))) {
            if (isCamera360(top)) Diag.put("avvio.360", "davanti " + top + " all'accensione: lasciata (priorità alla 360)");
            Diag.put("avvio.homeAssente", "home MG non comparsa; davanti " + top + ": lasciata");
            return;
        }
        if (reopenOurs(c)) Diag.put("avvio.homeRipresa", "aperto il launcher: home MG non comparsa, davanti " + (top == null ? "nessuna app" : top));
    }
}
