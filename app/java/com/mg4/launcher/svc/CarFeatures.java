package com.mg4.launcher.svc;

import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;

/**
 * Lato di guida dell'auto (riscritto da capo il 17/11/2026): serve alla home per mettere il guidatore dalla parte
 * giusta. Due fonti, la prima che risponde decide:
 * <ul>
 *   <li>l'impostazione di sistema {@code wheel_position} (1 sinistra, 2 destra);</li>
 *   <li>la proprietà dell'auto INFO_DRIVER_SEAT (sedile del guidatore: 1 fila 1 sinistra, 4 fila 1 destra).</li>
 * </ul>
 * La risposta si tiene solo quando è sicura: se all'avvio il servizio dell'auto non è ancora pronto si riprova
 * ({@link #knownRhd}), invece di restare su «sinistra» per sempre.
 * <p>Tolta la lettura del fornitore di configurazione per la spia dei fendinebbia: sulla SWI68 il fornitore non
 * esiste e nessuno la usava più (il riconoscimento SWI69 è in {@link Firmware}).
 */
public final class CarFeatures {
    private static final int INFO_DRIVER_SEAT = 356516106;   // VehicleProperty di Android 9
    private static final int SEAT_LEFT = 1, SEAT_RIGHT = 4;
    private static final int WHEEL_LEFT = 1, WHEEL_RIGHT = 2;
    private static final long RETRY_MS = 5000;

    private static Boolean rightHand;
    private static long triedAt = -RETRY_MS;

    private CarFeatures() { }

    /** guida a destra? false finché non si sa (è il caso dell'auto dell'utente) */
    public static synchronized boolean isRightHandDrive(Context c) {
        if (rightHand != null) return rightHand;
        int wheel;
        try {
            wheel = Settings.System.getInt(c.getContentResolver(), "wheel_position", -1);
        } catch (RuntimeException e) {
            wheel = -1;
        }
        Integer seat = null;
        boolean seatMissing = false;
        try {
            CarProps props = VehicleClient.carProps();
            if (props != null && props.ready()) {
                int v = props.getIntQuiet(INFO_DRIVER_SEAT);   // MIN_VALUE = non letta
                if (v != Integer.MIN_VALUE) seat = v;
                seatMissing = Boolean.FALSE.equals(props.available(INFO_DRIVER_SEAT));   // non c'è proprio: inutile riprovare
            }
        } catch (RuntimeException ignored) {
            // servizio dell'auto non ancora pronto: si riprova più tardi
        }
        boolean wheelKnown = wheel == WHEEL_LEFT || wheel == WHEEL_RIGHT;
        boolean seatKnown = seat != null && (seat == SEAT_LEFT || seat == SEAT_RIGHT);
        boolean right = wheel == WHEEL_RIGHT || (seat != null && seat == SEAT_RIGHT);
        Diag.put("auto.config.guida", (right ? "destra" : wheelKnown || seatKnown ? "sinistra" : "sconosciuta (sinistra)")
                + " · wheel_position " + wheel + " · sedile guida " + (seat == null ? "?" : String.valueOf(seat)));
        if (wheelKnown || seatKnown || seatMissing) rightHand = right;
        return right;
    }

    /** il lato di guida appena è sicuro, null finché non lo è (riprova al massimo ogni 5 s) */
    public static synchronized Boolean knownRhd(Context c) {
        if (rightHand != null) return rightHand;
        long now = SystemClock.uptimeMillis();
        if (now - triedAt < RETRY_MS) return null;
        triedAt = now;
        isRightHandDrive(c);
        return rightHand;
    }
}
