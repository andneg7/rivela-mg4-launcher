package com.mg4.launcher.svc;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Chat C, 23/11/2026: tasto voce del volante (KEYCODE_VOICE 287, sulle auto che ce l'hanno). Studio del firmware R67 in
 * {@code docs/studio-tasto-voce.md}.
 *
 * <p>Come nel firmware MG: <b>pressione breve</b> → assistente dell'auto (qui Rivela, al posto della voce MG di serie),
 * <b>pressione lunga</b> → assistente del telefono con Android Auto o CarPlay. La distinzione la fa il sistema dell'auto,
 * che a ogni pressione manda l'avviso {@code com.saic.keyevent.hardkey.report} (codice, giù, lunga); lo ascoltano la
 * voce MG e Android Auto, e da qui lo ascolta anche Rivela: stessa soglia, nessuna misura nostra.
 * <ul>
 *   <li>giù → se la pressione breve è di Rivela, si prende il fuoco «voce» dell'auto ({@code CarAppFocusManager} tipo 2):
 *       la voce MG di serie vede un'altra voce attiva e non parte;</li>
 *   <li>giù + lunga → il fuoco si lascia subito, Rivela non fa niente: Gemini / Siri come sempre;</li>
 *   <li>28/11: se dopo {@link #EARLY_RELEASE_MS} il tasto è ancora giù, il fuoco si lascia prima che arrivi l'avviso
 *       della pressione lunga. Android Auto di serie (AllGo) all'avviso controlla se la voce dell'auto è occupata e, se
 *       lo è, non apre Gemini («Long-Press when Native_VR ACTIVE..! NO ACTION», log di un tester 28/11 12:18): lasciandolo
 *       solo all'avviso, il fuoco era ancora nostro. MG4Link quel controllo non lo fa;</li>
 *   <li>su senza lunga → si apre Rivela; il fuoco si lascia quando Rivela ha finito di ascoltare.</li>
 * </ul>
 * Il tasto non viene mai bloccato né consumato ({@code BootAccessibility.onKeyEvent} lo lascia proseguire: l'avviso
 * dell'auto parte dopo). Se l'avviso non arriva (firmware diverso), dopo 1,5 s dal giù visto dal servizio di
 * accessibilità si apre Rivela, ma solo se nessun'altra app sta già registrando (pressione lunga ad Android Auto). Il riquadro «Voce» del pannello rapido e «Ciao MG» non passano di qui.
 *
 * <p>Nel log: {@code voce.tasto = aperto Rivela | lasciato al telefono | lasciato alla voce MG (motivo, durata)},
 * {@code voce.tasto.fuoco}, {@code voce.tasto.avviso}, {@code voce.tasto.modo}.
 */
public final class VoceTasto {
    /** pressione breve: Rivela (di serie) oppure la voce MG di serie */
    public static final int BREVE_RIVELA = 0, BREVE_MG = 1;
    private static final String PREF = "voceTastoBreve";

    static final String ACTION_HARDKEY = "com.saic.keyevent.hardkey.report";
    private static final String EXTRA_KEY = "android.intent.extra.hardkey.keycode";
    private static final String EXTRA_DOWN = "android.intent.extra.hardkey.down";
    private static final String EXTRA_LONG = "android.intent.extra.hardkey.longpress";
    /** CarAppFocusManager.APP_FOCUS_TYPE_VOICE_COMMAND / APP_FOCUS_REQUEST_SUCCEEDED */
    private static final int FOCUS_VOICE = 2, FOCUS_OK = 1;
    /** firmware senza l'avviso: dopo quanto si apre Rivela come prima */
    private static final long FALLBACK_MS = 1500;
    /**
     * tasto ancora giù dopo questo tempo → pressione lunga in arrivo: il fuoco si lascia prima dell'avviso. Nei log le
     * brevi durano 68–131 ms e l'avviso della lunga arriva a 440–499 ms dal giù.
     */
    private static final long EARLY_RELEASE_MS = 300;
    /** il fuoco si lascia quando Rivela non ascolta più (controllo ogni 0,5 s, al massimo 30 s) */
    private static final long RELEASE_POLL_MS = 500, RELEASE_MAX_MS = 30_000;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context app;
    private static BroadcastReceiver receiver;

    // stato della pressione (thread principale)
    private static boolean reportSeen, longSeen, pressing, releasedEarly;
    private static long downAt, lastReportAt;
    private static int presses;

    // fuoco «voce» dell'auto (via reflection: android.car non è nell'SDK pubblico)
    private static Object car, focusMgr, focusCb;
    private static boolean focusHeld, focusUnavailableLogged;
    private static long focusAt;

    private VoceTasto() {}

    public static int modo(Context c) {
        // prima dello sblocco le impostazioni non si leggono (crash): vale Rivela
        if (!StartGuard.unlocked(c)) return BREVE_RIVELA;
        int m = c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getInt(PREF, BREVE_RIVELA);
        return m == BREVE_MG ? BREVE_MG : BREVE_RIVELA;
    }

    public static void setModo(Context c, int m) {
        c.getApplicationContext().getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().putInt(PREF, m).apply();
        Diag.put("voce.tasto.modo", m == BREVE_MG ? "pressione breve alla voce MG di serie" : "pressione breve a Rivela");
    }

    /** Nomi delle due scelte, per le impostazioni. */
    public static String[] nomi(boolean it) {
        return it ? new String[]{"Rivela", "Voce MG"} : new String[]{"Rivela", "MG voice"};
    }

    /** Riga sotto il titolo, secondo la scelta. */
    public static String stato(boolean it, int m) {
        if (m == BREVE_MG) return it ? "Pressione breve: voce MG di serie. Pressione lunga: assistente del telefono (Android Auto o CarPlay)"
                : "Short press: MG voice. Long press: phone assistant (Android Auto or CarPlay)";
        return it ? "Pressione breve: Rivela. Pressione lunga: assistente del telefono (Android Auto o CarPlay)"
                : "Short press: Rivela. Long press: phone assistant (Android Auto or CarPlay)";
    }

    /** All'avvio del servizio di accessibilità, dopo lo sblocco (da {@link VoceParola#aggiorna}). */
    static synchronized void prepara(Context c) {
        if (receiver != null) return;
        app = c.getApplicationContext();
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent i) {
                try {
                    onHardKey(i);
                } catch (Throwable e) {
                    Diag.error("voce.tasto", Diag.trace(e));
                }
            }
        };
        try {
            // resta registrato per tutta la vita del processo, come il servizio di accessibilità che lo usa
            app.registerReceiver(receiver, new IntentFilter(ACTION_HARDKEY), null, main);
        } catch (Throwable e) {
            Diag.put("voce.tasto.avviso", "non ricevibile: " + e);
        }
        connectFocus();
    }

    /**
     * Dal servizio di accessibilità ({@link Voce#onVoiceKey}), al giù del tasto. Se l'avviso dell'auto funziona decide
     * lui; altrimenti (firmware diverso) dopo {@link #FALLBACK_MS} si apre Rivela come prima.
     */
    static void daAccessibilita(Context c, Runnable apri) {
        prepara(c);
        if (reportSeen) return;
        final long t = SystemClock.elapsedRealtime();
        main.postDelayed(() -> {
            if (lastReportAt >= t) return;   // l'avviso è arrivato: decide onHardKey
            if (modo(app) == BREVE_MG) {
                Diag.put("voce.tasto", "lasciato alla voce MG (avviso dell'auto non arrivato; impostazione «Voce MG»)");
                return;
            }
            // 24/11 (log 00:47, 1.0.2.44): l'avviso non arriva mai, e con la pressione lunga Android Auto apre il suo
            // assistente ~0,5 s dopo il giù. Se a 1,5 s un'altra app sta già registrando, la pressione era sua: Rivela
            // non parte (prima si apriva lo stesso e trovava il microfono occupato)
            String altra = otherRecording();
            if (altra != null) {
                Diag.put("voce.tasto", "lasciato al telefono (avviso dell'auto non arrivato; microfono già usato da un'altra app: " + altra + ")");
                return;
            }
            Diag.put("voce.tasto", "aperto Rivela (avviso dell'auto non arrivato: microfono libero, quindi pressione breve)");
            apri.run();
        }, FALLBACK_MS);
    }

    /**
     * Registrazioni attive di altre app (Android Auto, CarPlay, assistente MG): descrizione per il log, oppure null.
     * Il microfono di «Ciao MG» non conta (sessione {@link VoceParola#sessione}); su Android 9 il nome dell'app non si
     * legge, solo sorgente e sessione.
     */
    private static String otherRecording() {
        try {
            android.media.AudioManager am = (android.media.AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return null;
            int mine = VoceParola.sessione;
            StringBuilder sb = new StringBuilder();
            for (android.media.AudioRecordingConfiguration rc : am.getActiveRecordingConfigurations()) {
                if (mine != 0 && rc.getClientAudioSessionId() == mine) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append("sorgente ").append(rc.getClientAudioSource()).append(" sessione ").append(rc.getClientAudioSessionId());
            }
            return sb.length() == 0 ? null : sb.toString();
        } catch (Throwable e) {
            // non leggibile: si apre Rivela come prima, ma resta scritto
            Diag.put("voce.tasto.microfono", "registrazioni non leggibili: " + e);
            return null;
        }
    }

    /** thread principale */
    private static void onHardKey(Intent i) {
        if (i.getIntExtra(EXTRA_KEY, -1) != Voce.TASTO_VOCE) return;
        boolean down = i.getBooleanExtra(EXTRA_DOWN, false), lng = i.getBooleanExtra(EXTRA_LONG, false);
        long now = SystemClock.elapsedRealtime();
        if (!reportSeen) {
            reportSeen = true;
            Diag.put("voce.tasto.avviso", "ricevuto dall'auto: breve e lunga decise dal sistema");
        }
        lastReportAt = now;
        if (down && !lng) {
            if (pressing) return;   // ripetizione del giù
            pressing = true;
            longSeen = false;
            downAt = now;
            presses++;
            releasedEarly = false;
            main.removeCallbacks(releaseEarly);
            if (modo(app) == BREVE_RIVELA) {
                takeFocus();
                main.postDelayed(releaseEarly, EARLY_RELEASE_MS);
            }
            return;
        }
        if (down) {   // giù + lunga
            if (!longSeen) {
                longSeen = true;
                main.removeCallbacks(releaseEarly);
                releaseFocus("pressione lunga");
                Diag.put("voce.tasto", "lasciato al telefono (pressione lunga, " + (now - downAt) + " ms) · pressione " + presses);
            }
            return;
        }
        // su
        main.removeCallbacks(releaseEarly);
        boolean wasLong = longSeen || lng;
        long ms = pressing ? now - downAt : -1;
        pressing = false;
        longSeen = false;
        if (wasLong) return;   // già scritto alla pressione lunga
        if (modo(app) == BREVE_MG) {
            Diag.put("voce.tasto", "lasciato alla voce MG (pressione breve, " + ms + " ms; impostazione «Voce MG») · pressione " + presses);
            return;
        }
        if (releasedEarly) {
            // breve ma più lunga di EARLY_RELEASE_MS (raro): il fuoco si riprende per Rivela, ma la voce MG potrebbe
            // essere già partita
            releasedEarly = false;
            takeFocus();
        }
        Diag.put("voce.tasto", "aperto Rivela (pressione breve, " + ms + " ms) · pressione " + presses);
        Voce.ascolta(app, "tasto voce del volante");
        main.removeCallbacks(releaseWhenDone);
        main.postDelayed(releaseWhenDone, RELEASE_POLL_MS);
    }

    /** tasto ancora giù dopo EARLY_RELEASE_MS: il fuoco si lascia prima che Android Auto di serie lo controlli */
    private static final Runnable releaseEarly = new Runnable() {
        @Override
        public void run() {
            if (!pressing || longSeen || !focusHeld) return;
            releasedEarly = true;
            releaseFocus("tasto ancora premuto dopo " + EARLY_RELEASE_MS + " ms: pressione lunga in arrivo");
        }
    };

    /** il fuoco resta finché Rivela ascolta (la voce MG non deve partire nel frattempo) */
    private static final Runnable releaseWhenDone = new Runnable() {
        @Override
        public void run() {
            if (!focusHeld) return;
            if (Voce.inAscolto() && SystemClock.elapsedRealtime() - focusAt < RELEASE_MAX_MS) {
                main.postDelayed(this, RELEASE_POLL_MS);
                return;
            }
            releaseFocus("Rivela ha finito");
        }
    };

    // ------------------------------------------------------------------ fuoco «voce» dell'auto

    private static void connectFocus() {
        try {
            final Class<?> carCls = Class.forName("android.car.Car");
            ServiceConnection conn = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName n, IBinder b) {
                    try {
                        focusMgr = carCls.getMethod("getCarManager", String.class).invoke(car, "app_focus");
                        focusCb = newFocusCallback();
                        Diag.put("voce.tasto.fuoco", focusMgr != null ? "pronto" : "gestore del fuoco assente");
                    } catch (Throwable e) {
                        Diag.put("voce.tasto.fuoco", "non disponibile: " + cause(e));
                    }
                }

                @Override
                public void onServiceDisconnected(ComponentName n) {
                    focusMgr = null;
                    focusHeld = false;
                    Diag.put("voce.tasto.fuoco", "servizio dell'auto scollegato");
                }
            };
            car = carCls.getMethod("createCar", Context.class, ServiceConnection.class).invoke(null, app, conn);
            carCls.getMethod("connect").invoke(car);
        } catch (Throwable e) {
            Diag.put("voce.tasto.fuoco", "non disponibile: " + cause(e));
        }
    }

    /** {@code CarAppFocusManager.OnAppFocusOwnershipCallback}, interfaccia fuori dall'SDK: si crea con un Proxy */
    private static Object newFocusCallback() throws ClassNotFoundException {
        Class<?> cb = Class.forName("android.car.CarAppFocusManager$OnAppFocusOwnershipCallback");
        return Proxy.newProxyInstance(cb.getClassLoader(), new Class<?>[]{cb}, (proxy, m, args) -> {
            switch (m.getName()) {
                case "onAppFocusOwnershipLost":
                    focusHeld = false;
                    Diag.put("voce.tasto.fuoco", "tolto da un'altra app");
                    return null;
                case "equals":
                    return proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "VoceTasto.focus";
                default:
                    return null;   // onAppFocusOwnershipGranted e simili: niente da fare
            }
        });
    }

    private static Method method(Object o, String name) {
        for (Method m : o.getClass().getMethods()) if (m.getName().equals(name) && m.getParameterTypes().length == 2) return m;
        return null;
    }

    private static void takeFocus() {
        if (focusMgr == null || focusCb == null) {
            if (!focusUnavailableLogged) {
                focusUnavailableLogged = true;
                Diag.put("voce.tasto.fuoco", "non pronto: la voce MG potrebbe partire insieme a Rivela");
            }
            return;
        }
        try {
            Method m = method(focusMgr, "requestAppFocus");
            if (m == null) throw new NoSuchMethodException("requestAppFocus");
            Object r = m.invoke(focusMgr, FOCUS_VOICE, focusCb);
            focusHeld = r instanceof Integer && (Integer) r == FOCUS_OK;
            focusAt = SystemClock.elapsedRealtime();
            Diag.put("voce.tasto.fuoco", focusHeld ? "preso" : "rifiutato (" + r + ")");
        } catch (Throwable e) {
            Diag.put("voce.tasto.fuoco", "errore nel prenderlo: " + cause(e));
        }
    }

    private static void releaseFocus(String why) {
        main.removeCallbacks(releaseWhenDone);
        if (!focusHeld || focusMgr == null) return;
        focusHeld = false;
        try {
            Method m = method(focusMgr, "abandonAppFocus");
            if (m == null) throw new NoSuchMethodException("abandonAppFocus");
            m.invoke(focusMgr, focusCb, FOCUS_VOICE);
            Diag.put("voce.tasto.fuoco", "lasciato (" + why + ")");
        } catch (Throwable e) {
            Diag.put("voce.tasto.fuoco", "errore nel lasciarlo: " + cause(e));
        }
    }

    private static String cause(Throwable e) {
        Throwable c = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
        return c.getClass().getSimpleName() + (c.getMessage() != null ? " " + c.getMessage() : "");
    }
}
