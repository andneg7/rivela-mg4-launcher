package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.KeyEvent;

/**
 * Chat B, 03/12/2026 (l'utente: «One pedal sulle stelle»; strada scelta alle 13:49 dopo la prova del valore 1, accettato
 * dall'auto ma senza effetto). Il menu MG non ha il One pedal tra le funzioni delle stelle del volante: lo fa il
 * launcher. Il servizio di accessibilità prende il tasto della stella scelta (lo consuma, così la funzione impostata
 * nell'auto non parte) e accende o spegne il One pedal con lo stesso comando dell'interruttore «Guida a un pedale»
 * della scheda Guida (IVehicleSettingService 163 lettura, 164 scrittura; 1 acceso, 0 spento). Spegnendolo l'auto
 * rimette da sola il recupero di prima. Idea presa da MG4Control (solo come riferimento, codice scritto da zero).
 *
 * Codici delle stelle (da MG4Control): sinistra 17, destra 286 (su alcuni firmware 18). Nei log dell'utente: con le
 * stelle su 360° arriva sempre 17 (12:50, prova delle due stelle), con la destra sul valore 1 arriva anche 286 (08:22).
 * Per questo VehicleScreen, scegliendo One pedal, mette la stella dell'auto sul valore 1 (nessun effetto) e la scelta
 * vera sta nelle preferenze del launcher.
 */
public final class StarKeys {

    private static final String PREFS = "volante_stelle", KEY_LEFT = "onePedalSinistra", KEY_RIGHT = "onePedalDestra";
    public static final int STAR_LEFT = 17, STAR_RIGHT = 286, STAR_RIGHT_ALT = 18;
    /** codici del servizio impostazioni (uguali a G_PEDAL / S_PEDAL di VehicleScreen) */
    private static final int GET_ONE_PEDAL = 163, SET_ONE_PEDAL = 164;
    /** una pressione può arrivare con due codici nello stesso istante (visto nel log 03/12 08:22): un solo cambio */
    private static final long DEBOUNCE_MS = 800;
    private static final long CHECK_MS = 1500;

    private static long lastToggle;
    /** tasti consumati al DOWN: si consuma anche il loro UP (un UP senza DOWN lascerebbe il tasto a metà); thread principale */
    private static final java.util.Set<Integer> taken = new java.util.HashSet<>();

    private StarKeys() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean onePedal(Context c, boolean right) {
        return prefs(c).getBoolean(right ? KEY_RIGHT : KEY_LEFT, false);
    }

    public static void setOnePedal(Context c, boolean right, boolean on) {
        prefs(c).edit().putBoolean(right ? KEY_RIGHT : KEY_LEFT, on).apply();
        Diag.put("volante.onePedal.scelta", (right ? "destra" : "sinistra") + " " + (on ? "su One pedal" : "tolta"));
    }

    /** 0 sinistra, 1 destra, -1 non è una stella */
    private static int side(int code) {
        if (code == STAR_LEFT) return 0;
        if (code == STAR_RIGHT || code == STAR_RIGHT_ALT) return 1;
        return -1;
    }

    /**
     * Dal servizio di accessibilità (thread principale). true = il tasto è nostro e non prosegue verso l'auto.
     * Solo la stella messa su One pedal: ogni altro tasto passa com'era.
     */
    public static boolean onKey(Context c, KeyEvent e) {
        int code = e.getKeyCode();
        int s = side(code);
        if (s < 0) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() > 0) return taken.contains(code);
            if (!onePedal(c, s == 1)) {
                taken.remove(code);
                return false;
            }
            taken.add(code);
            long now = SystemClock.uptimeMillis();
            if (now - lastToggle >= DEBOUNCE_MS) {
                lastToggle = now;
                String who = (s == 1 ? "destra" : "sinistra") + " (" + code + ")";
                new Thread(() -> toggle(who), "mg4-stella").start();   // chiamate al servizio fuori dal thread principale
            } else {
                Diag.put("volante.onePedal.doppio", "pressione ignorata, " + (now - lastToggle) + " ms dalla precedente");
            }
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_UP) return taken.remove(code);
        return taken.contains(code);
    }

    private static void toggle(String who) {
        VehicleClient v = VehicleClient.instance;
        if (v == null) {
            Diag.put("volante.onePedal", "stella " + who + ": servizio dell'auto non pronto, niente cambio");
            return;
        }
        int before = v.settingGet(GET_ONE_PEDAL);
        if (before != 0 && before != 1) {
            Diag.put("volante.onePedal", "stella " + who + ": stato non leggibile (" + before + "), niente cambio");
            return;
        }
        int want = before == 1 ? 0 : 1;
        boolean sent = v.settingSet(SET_ONE_PEDAL, want);
        SystemClock.sleep(CHECK_MS);   // l'auto applica il cambio dopo un attimo (come la verifica di VehicleScreen)
        int after = v.settingGet(GET_ONE_PEDAL);
        Diag.put("volante.onePedal", "stella " + who + ": " + (before == 1 ? "acceso" : "spento") + " → scritto " + want
                + (sent ? "" : " (scrittura non riuscita)") + " · letto " + after + (after == want ? " · OK" : " · NON preso"));
    }
}
