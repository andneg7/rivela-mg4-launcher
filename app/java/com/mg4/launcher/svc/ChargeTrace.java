package com.mg4.launcher.svc;

import android.os.SystemClock;

import java.util.Locale;

/** Traccia le transizioni osservate sul thread di EnergyMonitor. */
final class ChargeTrace {
    private static final long LOG_INTERVAL_MS = 2_000L;
    private static final long CLIMATE_WINDOW_MS = 60_000L;

    private static int chargingStatus = -1;
    private static int dischargeStatus = -1;
    private static int ignition = -1;
    private static int hvacPower = -1;
    private static int chargeControl = -1;
    private static int chargeLimit = -1;

    private static long lastClimateChangeAt = -1L;
    private static long lastChargeLogAt = -1L;
    private static long lastClimateLogAt = -LOG_INTERVAL_MS;
    private static String pendingCharge;
    private static String pendingClimate;

    private ChargeTrace() { }

    static void tick(VehicleClient.State s) {
        long now = SystemClock.elapsedRealtime();
        boolean chargingChanged = changed(chargingStatus, s.chargingStatus);
        boolean dischargeChanged = changed(dischargeStatus, s.dischargeStatus);
        boolean ignitionChanged = changed(ignition, s.ignition);
        boolean climateChanged = changed(hvacPower, s.hvacPower);
        boolean controlChanged = changed(chargeControl, s.chargeControl);
        boolean limitChanged = changed(chargeLimit, s.chargeLimit);

        if (climateChanged) lastClimateChangeAt = now;
        if (lastChargeLogAt < 0) {
            Diag.put("ricarica.stato", "inizio: stato " + value(s.chargingStatus)
                    + " · " + climate(s) + measurements(s));
            lastChargeLogAt = now;
        } else if (chargingChanged || dischargeChanged || controlChanged || limitChanged) {
            StringBuilder event = new StringBuilder();
            if (chargingChanged) {
                appendChange(event, "stato", chargingStatus, s.chargingStatus);
                long sinceClimate = now - lastClimateChangeAt;
                if (lastClimateChangeAt >= 0 && sinceClimate <= CLIMATE_WINDOW_MS) {
                    event.append(" · dopo il clima di ").append(sinceClimate / 1000).append(" s");
                }
            }
            if (dischargeChanged) appendChange(event, "V2L", dischargeStatus, s.dischargeStatus);
            if (controlChanged) appendChange(event, "avvia-ferma", chargeControl, s.chargeControl);
            if (limitChanged) appendChange(event, "limite %", chargeLimit, s.chargeLimit);
            // Una sola riga se cambiano insieme ricarica e clima.
            event.append(" · ").append(climate(s));
            if (ignitionChanged || climateChanged) event.append(remote(s));
            pendingCharge = event.append(measurements(s)).toString();
        } else if (ignitionChanged || climateChanged) {
            pendingClimate = climate(s) + remote(s) + measurements(s);
        }

        if (s.chargingStatus != -1) chargingStatus = s.chargingStatus;
        if (s.dischargeStatus != -1) dischargeStatus = s.dischargeStatus;
        if (s.ignition != -1) ignition = s.ignition;
        if (s.hvacPower != -1) hvacPower = s.hvacPower;
        if (s.chargeControl != -1) chargeControl = s.chargeControl;
        if (s.chargeLimit != -1) chargeLimit = s.chargeLimit;

        // Durante la pausa si conserva l'ultimo evento per chiave con la sua istantanea.
        if (pendingCharge != null && now - lastChargeLogAt >= LOG_INTERVAL_MS) {
            Diag.put("ricarica.stato", pendingCharge);
            lastChargeLogAt = now;
            pendingCharge = null;
        }
        if (pendingClimate != null && now - lastClimateLogAt >= LOG_INTERVAL_MS) {
            Diag.put("climaRemoto.stato", pendingClimate);
            lastClimateLogAt = now;
            pendingClimate = null;
        }
    }

    private static boolean changed(int previous, int current) {
        return previous != -1 && current != -1 && previous != current;
    }

    private static void appendChange(StringBuilder event, String label, int previous, int current) {
        if (event.length() > 0) event.append(" · ");
        event.append(label).append(' ').append(previous).append(" → ").append(current);
    }

    private static String climate(VehicleClient.State s) {
        return "accensione " + value(s.ignition) + ", clima " + value(s.hvacPower);
    }

    private static String remote(VehicleClient.State s) {
        return s.ignition == 0 && s.hvacPower == 1 ? " (remoto sì)" : " (remoto no)";
    }

    private static String measurements(VehicleClient.State s) {
        return String.format(Locale.US, " · limite %s%% · batteria %s%% · %.2f kW · %s V · %s A · avvia/ferma %s",
                value(s.chargeLimit), Float.isNaN(s.soc) || s.soc == -1 ? "?" : String.format(Locale.US, "%.1f", s.soc),
                s.chargeKw, reading(s.batteryV), reading(s.batteryA), value(s.chargeControl));
    }

    private static String value(int number) {
        return number == -1 ? "?" : Integer.toString(number);
    }

    private static String reading(float number) {
        return Float.isNaN(number) ? "?" : String.format(Locale.US, "%.1f", number);
    }
}
