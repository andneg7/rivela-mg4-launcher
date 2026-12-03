package com.mg4.launcher.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;

/** Colori del launcher (stessi valori del mockup approvato). */
public final class Theme {
    public final boolean day;
    public final int bg, panel, text, sub, track, chip, battery, accent, onAccent, overlay, map, road, roadMinor, glow, shadow;
    /** versione privata: sfumature dall'alto (sfondo e riquadri). */
    public final int bgTop, bgBottom, panelTop, panelBottom;
    /** Variante "vetro" (Theme.glass): i popup di Confirm si disegnano in stile vetro sul cielo della home. */
    public final boolean glass;

    // Tavolozze in ordine fisso: bg, panel, text, sub, track, chip, battery, overlay, map, road, roadMinor, glow, shadow,
    // bgTop, bgBottom, panelTop, panelBottom.
    /** Giorno A2: grigio perla, niente bianco puro. */
    private static final int[] DAY_COLORS = {
            0xFFD3D7DC, 0xFFE8EAED, 0xFF111318, 0xFF4F5660, 0xFFCBD0D6,
            0xFFDCE0E5, 0xFF1E9E5A, 0xF5E8EAED, 0xFFDFE2E6, 0xFFF0F2F4,
            0xFFD3D7DC, 0xFFC9D3E0, 0x1A000000,
            0xFFE4E7EB, 0xFFAEB5BF, 0xFFF3F5F7, 0xFFD5DAE0};
    /** Notte N2: quasi nero, con la sfumatura in blu notte. */
    private static final int[] NIGHT_COLORS = {
            0xFF0A0B0D, 0xFF15171B, 0xFFF2F3F5, 0xFF9BA1A9, 0xFF262A30,
            0xFF1E2126, 0xFF34C77B, 0xEB15171B, 0xFF1A1D22, 0xFF2A2E35,
            0xFF22252B, 0xFF1F2A3A, 0x8C000000,
            0xFF152033, 0xFF05080D, 0xFF1C2737, 0xFF0F141C};

    private Theme(boolean day) {
        int[] c = day ? DAY_COLORS : NIGHT_COLORS;
        this.day = day;
        glass = false;
        int i = 0;
        bg = c[i++];
        panel = c[i++];
        text = c[i++];
        sub = c[i++];
        track = c[i++];
        chip = c[i++];
        battery = c[i++];
        overlay = c[i++];
        map = c[i++];
        road = c[i++];
        roadMinor = c[i++];
        glow = c[i++];
        shadow = c[i++];
        bgTop = c[i++];
        bgBottom = c[i++];
        panelTop = c[i++];
        panelBottom = c[i];
        // pulsanti e icone senza un colore d'accento proprio: prendono quello del testo; sopra va il colore opposto
        accent = text;
        onAccent = isLight(accent) ? 0xFF111318 : 0xFFFFFFFF;
    }

    /** Versione privata: variante "vetro" per la pagina App della home Nuova (sfondo al tramonto che si vede sotto). */
    private Theme(Theme base, boolean glass) {
        day = false;
        this.glass = glass;
        bg = 0x00000000; panel = 0x33FFFFFF; text = 0xFFFFFFFF; sub = 0xD9FFFFFF; track = 0x40FFFFFF;
        chip = 0x2EFFFFFF; battery = base.battery;
        // finestre sopra la pagina App: viola del tramonto di giorno, blu notte di notte
        overlay = NewHomeView.mixArgb(0xF0584080, 0xF0142048, NewHomeView.nightMix()); map = base.map; road = base.road;
        roadMinor = base.roadMinor; glow = 0x33FFFFFF; shadow = 0x40000000;
        bgTop = 0x00000000; bgBottom = 0x00000000;
        // di giorno velo scuro (come NewHomeView.glass), altrimenti il testo bianco non si legge sugli sfondi chiari
        panelTop = base.day ? NewHomeView.dayGlass : 0x33FFFFFF;
        panelBottom = base.day ? ((Math.max(0, (NewHomeView.dayGlass >>> 24) - 0x0D) << 24) | 0x101828) : 0x26FFFFFF;   // 22/11/2026: segue lo sfondo
        accent = 0xFFFFFFFF;
        onAccent = 0xFF6B4FA0;
    }

    public static Theme glass(Theme base) {
        return new Theme(base, true);
    }

    /** 1.0.0: ultimo tema applicato e quando è cambiato (per la diagnostica tema.stato). */
    private static Boolean lastDay;
    private static String lastChange = "—";

    // ---- 19/11: segnale giorno/notte dell'auto «stabile» (regole dell'utente, 19/11 20:13)
    /** verso notte solo se il segnale resta notte per 1 minuto (fari che vanno e vengono al tramonto, gallerie) */
    public static final long TO_NIGHT_MS = 60_000L;
    /** verso giorno quasi subito, per la leggibilità */
    public static final long TO_DAY_MS = 5_000L;
    private static Boolean stableNight, pendingNight;
    private static long pendingSince;

    // ---- 02/12/2026 (chat N): segnale che rimbalza. Log del 01/12 dopo il clima da remoto: la configurazione dell'auto
    // passava a notte e tornava a giorno ogni 5 s (244 righe di tema.segnale in mezz'ora, tema del launcher mai cambiato).
    // Si scrive solo il primo rimbalzo; gli altri si contano e finiscono in una riga di riepilogo.
    /** dopo quanto tempo senza rimbalzi la serie è finita */
    private static final long BOUNCE_QUIET_MS = 2 * 60_000L;
    /** ogni quanto si riscrive il riepilogo mentre la serie continua */
    private static final long BOUNCE_SUMMARY_MS = 10 * 60_000L;
    private static int bounces;
    private static long bounceFirst, bounceLast, bounceSummaryAt;

    /**
     * Segnale notte dell'auto dopo l'attesa: il primo valore (avvio del launcher) vale subito, i cambi solo se durano
     * {@link #TO_NIGHT_MS} verso notte o {@link #TO_DAY_MS} verso giorno. Nel log: {@code tema.segnale}, solo quando
     * qualcosa cambia davvero (inizio attesa, passaggio, primo rimbalzo, riepilogo dei rimbalzi).
     */
    static synchronized boolean carNight(Context c) {
        int ui = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        boolean raw = ui == Configuration.UI_MODE_NIGHT_YES;
        long now = android.os.SystemClock.elapsedRealtime();
        if (stableNight == null) stableNight = raw;
        if (raw == stableNight) {
            if (pendingNight != null) {
                // rimbalzo: il segnale è tornato prima della fine dell'attesa
                if (bounces == 0) {
                    bounceFirst = now;
                    bounceSummaryAt = now;
                    com.mg4.launcher.svc.Diag.put("tema.segnale", "tornato " + (raw ? "notte" : "giorno")
                            + " dopo " + (now - pendingSince) / 1000 + " s: nessun cambio");
                }
                bounces++;
                bounceLast = now;
                if (bounces > 1 && now - bounceSummaryAt >= BOUNCE_SUMMARY_MS) {
                    bounceSummaryAt = now;
                    logBounces(now, "continua");
                }
            } else if (bounces > 0 && now - bounceLast >= BOUNCE_QUIET_MS) {
                // segnale fermo da 2 minuti: la serie è finita
                if (bounces > 1) logBounces(now, "finito");
                bounces = 0;
            }
            pendingNight = null;
        } else {
            if (pendingNight == null || pendingNight != raw) {
                pendingNight = raw;
                pendingSince = now;
                // durante una serie di rimbalzi l'attesa ricomincia ogni volta: non si riscrive
                if (bounces == 0) com.mg4.launcher.svc.Diag.put("tema.segnale", "l'auto dice " + (raw ? "notte" : "giorno")
                        + ": attendo " + (raw ? TO_NIGHT_MS : TO_DAY_MS) / 1000 + " s");
            }
            if (now - pendingSince >= (raw ? TO_NIGHT_MS : TO_DAY_MS)) {
                if (bounces > 1) logBounces(now, "finito");
                bounces = 0;
                stableNight = raw;
                pendingNight = null;
                com.mg4.launcher.svc.Diag.put("tema.segnale", "passato a " + (raw ? "notte" : "giorno"));
            }
        }
        return stableNight;
    }

    /** una riga sola per tutta la serie di rimbalzi (quanti, da quanto, ogni quanto) */
    private static void logBounces(long now, String state) {
        long span = Math.max(1, now - bounceFirst);
        com.mg4.launcher.svc.Diag.put("tema.segnale", "segnale instabile (" + state + "): " + bounces
                + " rimbalzi " + (stableNight ? "notte" : "giorno") + "→" + (stableNight ? "giorno" : "notte") + " in "
                + span / 60_000 + " min " + (span / 1000) % 60 + " s, circa ogni " + span / 1000 / Math.max(1, bounces - 1)
                + " s · tema invariato");
    }

    /** ms che mancano alla fine dell'attesa in corso (-1 se nessuna attesa) */
    public static synchronized long pendingLeftMs() {
        if (pendingNight == null) return -1;
        long left = (pendingNight ? TO_NIGHT_MS : TO_DAY_MS) - (android.os.SystemClock.elapsedRealtime() - pendingSince);
        return Math.max(0, left);
    }

    /** Scelta fissa dell'utente: TRUE giorno, FALSE notte, null automatico (segue l'auto). */
    private static Boolean fixedChoice(Prefs p) {
        String mode = p.themeMode();
        if (Prefs.THEME_DAY.equals(mode)) return Boolean.TRUE;
        if (Prefs.THEME_NIGHT.equals(mode)) return Boolean.FALSE;
        return null;
    }

    /** Come è impostato il giorno/notte nel UiModeManager di sistema (solo per il log). */
    private static String systemNightMode(Context c) {
        try {
            android.app.UiModeManager um = (android.app.UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
            switch (um.getNightMode()) {
                case android.app.UiModeManager.MODE_NIGHT_YES: return "notte";
                case android.app.UiModeManager.MODE_NIGHT_NO: return "giorno";
                case android.app.UiModeManager.MODE_NIGHT_AUTO: return "auto";
                default: return String.valueOf(um.getNightMode());
            }
        } catch (Throwable e) {
            // il servizio può mancare: nel log resta il motivo al posto del valore
            return "? " + e.getClass().getSimpleName();
        }
    }

    public static Theme resolve(Context c, Prefs p) {
        NewHomeView.applyWallpaperVeil(p);   // 22/11/2026: vetro di giorno secondo lo sfondo
        NightFade.updatePosition(c);
        // segnale dell'auto (uiMode della configurazione, come per le app di serie), già filtrato dall'attesa
        boolean carSaysNight = carNight(c);
        Boolean fixed = fixedChoice(p);
        boolean day;
        String source;
        if (fixed != null) {
            day = fixed;
            source = day ? "scelta Giorno" : "scelta Notte";
        } else if (!carSaysNight && sysNight(c, false, NightFade.darkByClock(p, System.currentTimeMillis()))) {
            // l'auto passa a notte solo con i fari accesi: dopo il clima da remoto (fari spenti) restava giorno anche
            // al buio. Se il sole è già tramontato si va su notte lo stesso; di giorno (gallerie) decide ancora l'auto.
            day = false;
            source = "automatico (fari spenti, ma sole tramontato: notte per l'ora)";
        } else {
            day = !carSaysNight;
            source = "automatico (segnale dell'auto dopo l'attesa)";
            if (carSaysNight) SysNight.check(c, true, NightFade.darkByClock(p, System.currentTimeMillis()));   // 01/12: anche per il ripristino al mattino
        }
        if (lastDay == null || lastDay != day) {
            lastDay = day;
            lastChange = android.text.format.DateFormat.format("dd/MM HH:mm:ss", System.currentTimeMillis()).toString();
        }
        com.mg4.launcher.svc.Diag.put("tema.stato", source + " · letto " + (carSaysNight ? "notte" : "giorno")
                + " (UiModeManager " + systemNightMode(c) + ") · applicato " + (day ? "giorno" : "notte")
                + " · ultimo cambio " + lastChange);
        return new Theme(day);
    }

    /** Tema che si applicherebbe adesso (per ricontrollare al ritorno nel launcher). */
    public static boolean wouldBeDay(Context c, Prefs p) {
        Boolean fixed = fixedChoice(p);
        if (fixed != null) return fixed;
        NightFade.updatePosition(c);
        boolean carSaysNight = carNight(c);
        if (carSaysNight) {
            SysNight.check(c, true, NightFade.darkByClock(p, System.currentTimeMillis()));
            return false;
        }
        return !sysNight(c, false, NightFade.darkByClock(p, System.currentTimeMillis()));
    }

    /** 01/12/2026: passa il calcolo a {@link SysNight} (notte di sistema dopo il clima da remoto) e rende dark così com'è */
    private static boolean sysNight(Context c, boolean carSaysNight, boolean dark) {
        SysNight.check(c, carSaysNight, dark);
        return dark;
    }

    /** Colore chiaro (luminosità percepita oltre il 60%)? */
    private static boolean isLight(int argb) {
        int r = Color.red(argb), g = Color.green(argb), b = Color.blue(argb);
        return 299 * r + 587 * g + 114 * b > 600 * 255;
    }
}
