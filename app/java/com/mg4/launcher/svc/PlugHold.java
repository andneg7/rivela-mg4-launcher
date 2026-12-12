package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.Locale;

/**
 * 04/12/2026 (l'utente): «un interruttore per non far partire la ricarica quando inserisco il connettore». Con
 * l'interruttore acceso (Energia › Programmazione della ricarica), quando il cavo viene inserito e l'auto comincia a
 * caricare, il launcher manda «ferma» una volta sola: l'auto resta collegata in pausa (stato 8) e la ricarica si
 * avvia a mano (tasto «Avvia» del launcher o app MG). Con «Col cavo in attesa» di {@link GridClimate} il clima remoto
 * prende comunque la corrente della wallbox.
 * <p>Inserimento = stato di ricarica che passa da 0 (niente cavo) a un altro. Se la radio dormiva all'inserimento, si
 * usa l'ultimo stato visto prima dello spegnimento (salvato a ogni cambio): 0 e ora cavo collegato = inserito mentre
 * la radio dormiva. Il 01/12 alle 21:46 l'inserimento ha acceso la radio e il launcher era pronto 30 s dopo (log),
 * quindi l'auto carica per circa mezzo minuto prima del «ferma».
 * <p>Dentro la finestra della ricarica programmata non si ferma niente: lì la ricarica è voluta (ed evita di
 * bloccare la partenza programmata se la radio si sveglia solo a inizio finestra).
 * <p>Gira sul thread di {@link EnergyMonitor} (una chiamata al secondo): niente thread o Handler propri.
 */
public final class PlugHold {
    /** dopo l'inserimento: per tanto si aspetta che la carica parta (l'auto riconosce il cavo anche dopo ~30 s) */
    private static final long ARM_MS = 3 * 60_000L;
    /** dopo il «ferma»: controllo dell'esito nel log */
    private static final long CHECK_MS = 30_000L;
    /** orologio valido (dal 2026) */
    private static final long VALID_WALL = 1_767_225_600_000L;

    private static SharedPreferences sp;
    private static boolean enabled;
    // solo nel thread di EnergyMonitor
    private static int lastStatus = -1;
    private static long armedAt, stopAt;

    private PlugHold() {}

    /** Da {@link EnergyMonitor#start}. */
    static synchronized void init(Context c) {
        if (sp != null) return;
        Context app = c.getApplicationContext();
        sp = app.getSharedPreferences(Demo.wanted(app) ? "demo-blocco-cavo" : "blocco-cavo", Context.MODE_PRIVATE);
        enabled = sp.getBoolean("on", false);
        lastStatus = sp.getInt("ultimo", -1);
    }

    public static synchronized boolean enabled() { return enabled; }

    public static synchronized void setEnabled(boolean on) {
        if (sp == null) return;
        enabled = on;
        sp.edit().putBoolean("on", on).apply();
        Diag.put("ricarica.bloccoInserimento", "interruttore " + (on ? "acceso" : "spento"));
    }

    /** Ogni lettura di {@link EnergyMonitor} (circa 1 s), sul suo thread. */
    static synchronized void tick(VehicleClient vc, VehicleClient.State s) {
        if (sp == null || vc == null || s == null || !s.connected || s.chargingStatus < 0) return;
        long now = android.os.SystemClock.elapsedRealtime();
        int st = s.chargingStatus;
        if (st != lastStatus) {
            if (lastStatus == 0 && st != 0) {
                armedAt = now;
                stopAt = 0;
                if (enabled) Diag.put("ricarica.bloccoInserimento", "cavo inserito (stato " + st + "): aspetto la carica");
            }
            if (st == 0) armedAt = 0;
            lastStatus = st;
            sp.edit().putInt("ultimo", st).apply();
        }
        if (stopAt != 0) {
            if (now - stopAt < CHECK_MS) return;
            stopAt = 0;
            Diag.put("ricarica.bloccoInserimento", "dopo il ferma: stato " + st + (VehicleClient.isCharging(s) ? " · ancora in carica" : " · in pausa"));
            return;
        }
        if (armedAt == 0) return;
        if (now - armedAt > ARM_MS) { armedAt = 0; return; }
        if (!enabled || !VehicleClient.isCharging(s)) return;
        armedAt = 0;   // una volta sola per inserimento: un «Avvia» dato dopo resta
        if ((vc.planCtrl == 1 || vc.planCtrl == 3) && inWindow(vc)) {
            Diag.put("ricarica.bloccoInserimento", "carica partita dentro la finestra programmata: la lascio");
            return;
        }
        Diag.put("ricarica.bloccoInserimento", "carica partita all'inserimento (stato " + st + ", batteria " + s.soc + "%, "
                + String.format(Locale.US, "%.1f kW", s.chargeKw) + "): ferma");
        vc.setCharging(false);
        stopAt = now;
    }

    private static boolean inWindow(VehicleClient vc) {
        int a = vc.planStart, b = vc.planStop;
        long wall = System.currentTimeMillis();
        if (a < 0 || b < 0 || a == b || wall < VALID_WALL) return false;
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(wall);
        int m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        return a < b ? m >= a && m < b : m >= a || m < b;
    }
}
