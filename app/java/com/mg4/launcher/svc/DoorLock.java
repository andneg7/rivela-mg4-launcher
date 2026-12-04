package com.mg4.launcher.svc;

/**
 * Chiusura centralizzata dal riquadro «Portiere» del menu a tendina (chat B, 17/11/2026).
 *
 * Comando: setDoorLock(1) chiude, setDoorLock(2) apre (codice 4 di IVehicleControlService); lettura col codice 3:
 * 2 chiusa, 0 aperta ({@link #LOCK_CLOSED} / {@link #LOCK_OPEN}). Verso confermato dalla prova dell'utente del 17/11 12:53.
 *
 * Solo a auto ferma: velocità letta sotto 0,5 km/h e marcia letta adesso uguale a P (1); se una delle due non si
 * legge, niente comando. Un comando per tocco, senza conferma (scelta dell'utente 17/11/2026 13:04): niente
 * ripetizioni, niente comandi in sottofondo.
 * Tutto da un thread di lavoro.
 */
public final class DoorLock {
    public static final int CMD_LOCK = 1, CMD_UNLOCK = 2;
    /** lettura della serratura (codice 3): 2 chiusa, 0 aperta (prima in DoorProbe, sonda tolta il 22/11/2026) */
    public static final int LOCK_CLOSED = 2, LOCK_OPEN = 0;

    private DoorLock() { }

    /** valore letto con la sua descrizione, per il log */
    public static String describeLock(int v) {
        return v + (v == LOCK_CLOSED ? " (chiusa)" : v == LOCK_OPEN ? " (aperta)" : " (sconosciuto)");
    }

    /** null se si può comandare, altrimenti il motivo da mostrare (italiano o inglese). */
    public static String whyNot(boolean it) {
        VehicleClient vc = VehicleClient.instance;
        if (vc == null) return it ? "Il servizio dell'auto non è collegato." : "The car service is not connected.";
        float v = VehicleClient.speedKmh();
        Integer g = vc.gearNow();
        if (Float.isNaN(v) || v >= 0.5f || g == null || g != 1)
            return it ? "Il comando funziona solo a auto ferma, con la marcia in P." : "The command works only when the car is stopped, in P.";
        return null;
    }

    /** Ricontrolla, manda un comando e scrive nel log (portiere.comando). null se mandato, altrimenti il motivo. */
    public static String send(boolean lock, boolean it) {
        String no = whyNot(it);
        if (no != null) {
            Diag.put("portiere.comando", (lock ? "chiudi" : "apri") + ": non mandato, " + no);
            return no;
        }
        VehicleClient vc = VehicleClient.instance;
        Integer before = vc.doorLockRaw();
        int cmd = lock ? CMD_LOCK : CMD_UNLOCK;
        String err = vc.setDoorLockRaw(cmd);
        Diag.put("portiere.comando", (lock ? "chiudi" : "apri") + " setDoorLock(" + cmd + ") → "
                + (err == null ? "risposta senza errori" : err) + " · serratura prima "
                + (before == null ? "non risponde" : describeLock(before)));
        if (err == null) return null;
        return it ? "L'auto non ha accettato il comando." : "The car did not accept the command.";
    }
}
