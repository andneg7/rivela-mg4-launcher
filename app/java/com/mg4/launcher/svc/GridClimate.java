package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 03/12/2026 (l'utente): clima acceso da remoto con il cavo collegato e la carica già al limite (es. 70 %). L'auto non fa
 * partire la carica per il clima e il clima pesca dalla batteria. Qui, con l'interruttore acceso (Energia ›
 * Programmazione della ricarica), il launcher alza il limite di un passo (+10 %), così l'auto riprende corrente dalla
 * wallbox; se dopo un minuto la carica non è partita manda «avvia». A fine clima rimette il limite di prima.
 * <p>Il limite di prima si salva subito (commit) nelle preferenze: se la radio si spegne a metà clima, si rimette al
 * prossimo avvio del launcher (al più tardi quando si avvia l'auto). Nel caso peggiore l'auto carica fino al limite
 * alzato (un passo sopra quello scelto).
 * <p>Stati di ricarica a limite raggiunto con cavo collegato: 2 e 5 (log 24/11–02/12, dedotto). Il log
 * {@code climaRemoto.cavo} (ogni minuto di clima remoto con il cavo) serve a verificare da dove arriva l'energia.
 * <p>04/12/2026 (l'utente, «Wallbox solo per il clima»): secondo interruttore, cavo collegato ma ricarica ferma (stato 9 =
 * in attesa della programmazione, 8 = fermata con «ferma»; log 29/11 e 03/12, dedotto). Al clima remoto il launcher
 * manda «avvia», così il clima prende corrente dalla wallbox; a fine clima «ferma» e, se c'era la programmazione, la
 * riscrive (il 03/12 dopo «ferma» la carica programmata non è partita). Se la fine cade dentro la finestra programmata
 * la carica resta. Se la radio si spegne a metà clima, «ferma» arriva al prossimo avvio del launcher.
 * <p>Gira sul thread di {@link EnergyMonitor} (una chiamata al secondo): niente thread o Handler propri.
 */
public final class GridClimate {
    /** clima remoto visto di fila per tanti secondi prima di alzare il limite (non i risvegli brevi della radio) */
    private static final int STABLE_S = 20;
    /** dopo aver alzato il limite: se entro tanto la carica non è partita, «avvia» */
    private static final long START_AFTER_MS = 60_000L;
    /** clima spento per tanto: fine del clima */
    private static final long OFF_MS = 60_000L;
    /** al più tanto con il limite alzato (il clima remoto dell'MG dura al massimo 30 min) */
    private static final long MAX_MS = 45 * 60_000L;
    /** controllo del ripristino: ogni tanto, al più tre invii */
    private static final long CHECK_MS = 30_000L;
    private static final int MAX_TRIES = 3;
    /** log del cavo durante il clima remoto: ogni tanto */
    private static final long LOG_MS = 60_000L;
    /** orologio valido (dal 2026) */
    private static final long VALID_WALL = 1_767_225_600_000L;

    private static SharedPreferences sp;
    private static boolean enabled;
    /** limite di prima (codice 1..7) da rimettere; -1 niente in sospeso */
    private static int savedCode = -1, raisedCode = -1;
    private static long raisedAt;
    // solo nel thread di EnergyMonitor
    private static int remoteSecs;
    private static boolean doneThisSession, startSent, restoring;
    private static long hvacOffSince, restoreAt, lastLog;
    private static int tries;
    // «Wallbox solo per il clima» (04/12/2026)
    private static boolean waitEnabled;
    /** stato di ricarica (8/9) quando si è mandato «avvia»; -1 niente in sospeso */
    private static int waitFrom = -1, waitPlan = -1;
    private static long waitAt;
    // solo nel thread di EnergyMonitor: 0 clima in corso, 1 «ferma» mandato, 2 programmazione riscritta
    private static int waitPhase;
    private static long waitPhaseAt;
    private static boolean waitChecked;

    private GridClimate() {}

    /** Da {@link EnergyMonitor#start}. */
    static synchronized void init(Context c) {
        if (sp != null) return;
        Context app = c.getApplicationContext();
        sp = app.getSharedPreferences(Demo.wanted(app) ? "demo-clima-rete" : "clima-rete", Context.MODE_PRIVATE);
        enabled = sp.getBoolean("on", false);
        savedCode = sp.getInt("saved", -1);
        raisedCode = sp.getInt("raised", -1);
        raisedAt = sp.getLong("at", 0L);
        waitEnabled = sp.getBoolean("attesa", false);
        waitFrom = sp.getInt("waitFrom", -1);
        waitPlan = sp.getInt("waitPlan", -1);
        waitAt = sp.getLong("waitAt", 0L);
        if (waitFrom >= 0) Diag.put("climaRemoto.attesa", "all'avvio: carica avviata per il clima alle " + hm(waitAt) + ", da fermare");
        if (savedCode >= 1) Diag.put("climaRemoto.rete", "all'avvio: limite alzato alle " + hm(raisedAt) + ", da rimettere a "
                + VehicleClient.limitPercent(savedCode) + "%");
    }

    public static synchronized boolean enabled() { return enabled; }

    /** Interruttore della UI. Spegnendolo, un limite alzato si rimette alla prossima lettura. */
    public static synchronized void setEnabled(boolean on) {
        if (sp == null) return;
        enabled = on;
        sp.edit().putBoolean("on", on).apply();
        Diag.put("climaRemoto.rete", "interruttore " + (on ? "acceso" : "spento"));
    }

    public static synchronized boolean waitEnabled() { return waitEnabled; }

    /** Interruttore «col cavo in attesa». Spegnendolo, una carica avviata per il clima si ferma alla prossima lettura. */
    public static synchronized void setWaitEnabled(boolean on) {
        if (sp == null) return;
        waitEnabled = on;
        sp.edit().putBoolean("attesa", on).apply();
        Diag.put("climaRemoto.attesa", "interruttore " + (on ? "acceso" : "spento"));
    }

    /** Ogni lettura di {@link EnergyMonitor} (circa 1 s), sul suo thread. */
    static synchronized void tick(VehicleClient vc, VehicleClient.State s) {
        if (sp == null || vc == null || s == null || !s.connected) return;
        if (s.ignition < 0 || s.hvacPower < 0 || s.chargingStatus < 0) return;   // primi secondi: non si decide
        long wall = System.currentTimeMillis();
        long now = android.os.SystemClock.elapsedRealtime();
        boolean remote = s.ignition == 0 && s.hvacPower == 1;
        remoteSecs = remote ? remoteSecs + 1 : 0;
        if (s.hvacPower == 1 || s.ignition == 2) hvacOffSince = 0;
        else if (hvacOffSince == 0) hvacOffSince = now;
        if (!remote && s.ignition == 2) doneThisSession = false;   // auto avviata: il prossimo clima remoto è nuovo

        if (remote && s.chargingStatus != 0 && now - lastLog >= LOG_MS) {
            lastLog = now;
            Diag.put("climaRemoto.cavo", "stato " + s.chargingStatus + " · " + String.format(Locale.US, "%.2f kW (%.1f V × %.1f A)",
                    s.chargeKw, s.batteryV, s.batteryA) + " · batteria " + s.soc + "% · limite " + s.chargeLimit + "%"
                    + " · avvia/ferma " + s.chargeControl + (savedCode >= 1 ? " · limite alzato dal launcher" : ""));
        }

        if (restoring) { checkRestore(vc, s, now); return; }
        if (savedCode >= 1) { watchRaised(vc, s, wall, now, remote); return; }
        if (waitFrom >= 0) { watchWait(vc, s, wall, now, remote); return; }

        if (!remote) { if (hvacOffSince != 0 && now - hvacOffSince > OFF_MS) doneThisSession = false; return; }
        if (doneThisSession || remoteSecs < STABLE_S) return;
        if (wall < VALID_WALL) return;
        boolean waiting = s.chargingStatus == 8 || s.chargingStatus == 9;
        int code = s.chargeLimitCode;
        // 05/12/2026: cavo in attesa con la batteria già al limite: «avvia» da solo non basta (l'auto non carica oltre il
        // limite), quindi si passa dal limite alzato (se l'interruttore «a carica finita» è acceso)
        boolean waitAtLimit = waiting && enabled && code >= 1 && code < 7 && s.soc >= VehicleClient.limitPercent(code);
        if (waitEnabled && waiting && !waitAtLimit && !VehicleClient.isCharging(s)) { startWait(vc, s, wall, now); return; }
        boolean atLimit = s.chargingStatus == 2 || s.chargingStatus == 5 || waitAtLimit;
        if (!enabled || !atLimit || code < 1 || code >= 7) return;
        doneThisSession = true;
        // il limite di prima va salvato prima del comando: la radio si può spegnere in ogni momento
        savedCode = code;
        raisedCode = code + 1;
        raisedAt = wall;
        boolean ok = sp.edit().putInt("saved", savedCode).putInt("raised", raisedCode).putLong("at", raisedAt).commit();
        startSent = false;
        Diag.put("climaRemoto.rete", "clima remoto a carica finita (stato " + s.chargingStatus + ", batteria " + s.soc
                + "%): limite " + VehicleClient.limitPercent(code) + "% → " + VehicleClient.limitPercent(raisedCode) + "%"
                + (ok ? "" : " · salvataggio del limite di prima NON riuscito"));
        vc.setChargeLimitCode(raisedCode);
    }

    /** Limite alzato: «avvia» se serve, fine del clima, limite cambiato a mano. */
    private static void watchRaised(VehicleClient vc, VehicleClient.State s, long wall, long now, boolean remote) {
        long age = wall >= VALID_WALL && raisedAt > 0 ? wall - raisedAt : 0;
        if (s.chargeLimitCode >= 1 && s.chargeLimitCode != raisedCode && s.chargeLimitCode != savedCode && age > 15_000L) {
            // limite cambiato dall'utente (launcher o app MG): non si tocca più
            Diag.put("climaRemoto.rete", "limite cambiato a mano a " + s.chargeLimit + "%: niente ripristino");
            clear();
            return;
        }
        String why = null;
        if (s.ignition == 2) why = "auto avviata";
        else if (s.chargingStatus == 0) why = "cavo scollegato";
        else if (!enabled) why = "interruttore spento";
        else if (hvacOffSince != 0 && now - hvacOffSince > OFF_MS) why = "clima spento";
        else if (age > MAX_MS) why = "tempo massimo";
        else if (!remote && hvacOffSince == 0 && s.ignition != 0) why = "accensione " + s.ignition;
        if (why != null) { startRestore(vc, why, now); return; }
        // un minuto dopo: se l'auto non ha ripreso la carica da sola, «avvia»
        if (!startSent && age > START_AFTER_MS && !VehicleClient.isCharging(s)) {
            startSent = true;
            Diag.put("climaRemoto.rete", "carica non partita dopo 1 min (stato " + s.chargingStatus + "): avvia");
            vc.setCharging(true);
        }
    }

    private static void startRestore(VehicleClient vc, String why, long now) {
        restoring = true;
        tries = 1;
        restoreAt = now;
        Diag.put("climaRemoto.rete", "fine (" + why + "): limite rimesso a " + VehicleClient.limitPercent(savedCode) + "%");
        vc.setChargeLimitCode(savedCode);
    }

    /** Dopo il ripristino: limite letto uguale a quello di prima; se la carica va ancora oltre il limite, «ferma». */
    private static void checkRestore(VehicleClient vc, VehicleClient.State s, long now) {
        if (now - restoreAt < CHECK_MS) return;
        restoreAt = now;
        if (s.chargeLimitCode == savedCode) {
            int pct = VehicleClient.limitPercent(savedCode);
            boolean over = VehicleClient.isCharging(s) && s.soc >= pct;
            Diag.put("climaRemoto.rete", "limite " + pct + "% confermato · stato " + s.chargingStatus + " · batteria " + s.soc + "%"
                    + (over ? " · carica ancora attiva: ferma" : ""));
            if (over) vc.setCharging(false);
            clear();
            return;
        }
        if (++tries > MAX_TRIES) {
            Diag.put("climaRemoto.rete", "limite NON rimesso dopo " + MAX_TRIES + " invii (letto " + s.chargeLimit + "%): resta da fare a mano");
            clear();
            return;
        }
        Diag.put("climaRemoto.rete", "limite letto " + s.chargeLimit + "%: invio di nuovo " + VehicleClient.limitPercent(savedCode) + "%");
        vc.setChargeLimitCode(savedCode);
    }

    /** Cavo collegato in attesa (8/9) e clima remoto: «avvia». Prima si salva (commit): la radio si può spegnere. */
    private static void startWait(VehicleClient vc, VehicleClient.State s, long wall, long now) {
        doneThisSession = true;
        waitFrom = s.chargingStatus;
        int plan = vc.planCtrl;
        waitPlan = s.chargingStatus == 9 && (plan == 1 || plan == 3) ? plan : -1;
        waitAt = wall;
        waitPhase = 0;
        waitChecked = false;
        boolean ok = sp.edit().putInt("waitFrom", waitFrom).putInt("waitPlan", waitPlan).putLong("waitAt", waitAt).commit();
        Diag.put("climaRemoto.attesa", "clima remoto col cavo in attesa (stato " + s.chargingStatus + ", batteria " + s.soc
                + "%, limite " + s.chargeLimit + "%, programmazione " + plan + "): avvia"
                + (ok ? "" : " · salvataggio NON riuscito"));
        vc.setCharging(true);
    }

    /** Carica avviata per il clima: controllo dopo 1 min, poi a fine clima «ferma» e programmazione riscritta. */
    private static void watchWait(VehicleClient vc, VehicleClient.State s, long wall, long now, boolean remote) {
        if (waitPhase == 1) {
            if (now - waitPhaseAt < 10_000L) return;
            waitPhase = 2;
            waitPhaseAt = now;
            if (waitPlan >= 1) {
                Diag.put("climaRemoto.attesa", "programmazione riscritta (stato " + waitPlan + ") · stato ricarica " + s.chargingStatus);
                vc.setPlanCtrl(waitPlan);
            }
            return;
        }
        if (waitPhase == 2) {
            if (now - waitPhaseAt < CHECK_MS) return;
            Diag.put("climaRemoto.attesa", "dopo la fine: stato " + s.chargingStatus + " · " + String.format(Locale.US, "%.2f kW", s.chargeKw)
                    + " · batteria " + s.soc + "% · programmazione " + vc.planCtrl);
            clearWait();
            return;
        }
        if (s.chargingStatus == 0) {
            Diag.put("climaRemoto.attesa", "cavo scollegato: niente da fermare");
            clearWait();
            return;
        }
        long age = wall >= VALID_WALL && waitAt > 0 ? wall - waitAt : 0;
        String why = null;
        if (s.ignition == 2) why = "auto avviata";
        else if (!waitEnabled) why = "interruttore spento";
        else if (hvacOffSince != 0 && now - hvacOffSince > OFF_MS) why = "clima spento";
        else if (age > MAX_MS) why = "tempo massimo";
        else if (!remote && hvacOffSince == 0 && s.ignition != 0) why = "accensione " + s.ignition;
        if (why == null) {
            if (!waitChecked && age > START_AFTER_MS) {
                waitChecked = true;
                Diag.put("climaRemoto.attesa", "dopo 1 min: stato " + s.chargingStatus + " · " + String.format(Locale.US,
                        "%.2f kW (%.1f V × %.1f A)", s.chargeKw, s.batteryV, s.batteryA)
                        + (VehicleClient.isCharging(s) ? " · in carica" : " · carica NON partita"));
            }
            return;
        }
        if (!VehicleClient.isCharging(s)) {
            Diag.put("climaRemoto.attesa", "fine (" + why + "): già non in carica (stato " + s.chargingStatus + ")");
            clearWait();
            return;
        }
        if (waitPlan >= 1 && inWindow(vc, wall)) {
            Diag.put("climaRemoto.attesa", "fine (" + why + ") dentro la finestra programmata: la carica resta");
            clearWait();
            return;
        }
        Diag.put("climaRemoto.attesa", "fine (" + why + "): ferma");
        vc.setCharging(false);
        waitPhase = 1;
        waitPhaseAt = now;
    }

    /** ora attuale dentro la finestra della ricarica programmata (minuti dalla mezzanotte; la fine può passare la mezzanotte) */
    private static boolean inWindow(VehicleClient vc, long wall) {
        int a = vc.planStart, b = vc.planStop;
        if (a < 0 || b < 0 || a == b || wall < VALID_WALL) return false;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(wall);
        int m = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE);
        return a < b ? m >= a && m < b : m >= a || m < b;
    }

    private static void clearWait() {
        waitFrom = waitPlan = -1;
        waitAt = 0;
        waitPhase = 0;
        waitChecked = false;
        boolean ok = sp.edit().remove("waitFrom").remove("waitPlan").remove("waitAt").commit();
        if (!ok) Diag.put("climaRemoto.attesa", "salvataggio NON riuscito alla fine");
    }

    private static void clear() {
        savedCode = raisedCode = -1;
        raisedAt = 0;
        restoring = false;
        startSent = false;
        boolean ok = sp.edit().remove("saved").remove("raised").remove("at").commit();
        if (!ok) Diag.put("climaRemoto.rete", "salvataggio NON riuscito alla fine");
    }

    private static String hm(long t) {
        return t > 0 ? new SimpleDateFormat("dd/MM HH:mm", Locale.ITALY).format(new Date(t)) : "?";
    }
}
