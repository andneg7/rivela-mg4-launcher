package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 23/12/2026 (l'utente: ricariche fino al 100 % mai fatte): dice quando la percentuale della batteria è quella vera.
 * Finché la batteria non ha risposto, il servizio dell'auto dà valori di serie: 100 %, «valido», stato 0, tensione 0.
 * Il primo giro dopo l'accensione li prendeva per una ricarica fatta ad auto spenta (o chiudeva al 100 % quella aperta).
 * Qui la lettura vale solo con la tensione vera del pacco e dopo qualche secondo senza salti; se cambierebbe lo storico
 * si aspetta di più, e per un 100 % tondo ancora di più. Se l'unità si spegne prima, si ricontrolla all'avvio dopo.
 * <p>Gli avvii brevi non mandano il log: l'ultima lettura scartata resta nelle preferenze e si scrive all'avvio dopo.
 */
final class SocCheck {
    /** tensione possibile del pacco, V (come in {@link EnergyMonitor#batteryKw}) */
    private static final float V_MIN = 200f, V_MAX = 500f;
    /** attesa senza salti: normale, se nascerebbe o si chiuderebbe una ricarica, se in più la batteria segna 100 % */
    static final long WAIT_MS = 5_000L, WAIT_CHANGE_MS = 15_000L, WAIT_FULL_MS = 60_000L;
    private static final float FULL = 99.95f, MAX_STEP = 1f;
    private static final String PREFS = "controlloBatteria", K_COUNT = "scartate", K_LAST = "ultima";

    private final SharedPreferences sp;
    private boolean trusted, discardLogged;
    /** inizio delle letture senza salti (elapsedRealtime), 0 = nessuna */
    private long since;
    private float lastSoc;
    private int lastStatus;
    private long waited;

    SocCheck(Context c, boolean demo) {
        sp = c.getSharedPreferences(demo ? "demo-" + PREFS : PREFS, Context.MODE_PRIVATE);
        int n = sp.getInt(K_COUNT, 0);
        if (n > 0) Diag.put("ricariche.scartate", n + " in tutto · ultima: " + sp.getString(K_LAST, ""));
    }

    /**
     * Una lettura, a ogni giro; vero se percentuale e stato di ricarica si possono usare.
     *
     * @param volts  tensione del pacco (NaN o 0 = non ancora letta)
     * @param change questa lettura cambierebbe lo storico delle ricariche
     * @param saved  ultima % salvata, solo per il log
     */
    boolean update(long now, float soc, int status, float volts, boolean change, int saved, String boot) {
        if (!(volts >= V_MIN && volts <= V_MAX) || !(soc > 0f && soc <= 100f) || status < 0) {
            trusted = false;   // anche a metà: se il servizio riparte, tornano i valori di serie
            since = 0;
            if (change && soc > 0f && soc <= 100f) discarded(soc, status, volts, saved, boot);
            return false;
        }
        if (trusted) return true;
        if (since == 0 || status != lastStatus || Math.abs(soc - lastSoc) > MAX_STEP) since = now;
        lastSoc = soc;
        lastStatus = status;
        waited = now - since;
        trusted = waited >= (!change ? WAIT_MS : soc >= FULL ? WAIT_FULL_MS : WAIT_CHANGE_MS);
        return trusted;
    }

    /** la decisione presa all'accensione, per il log */
    void decided(float soc, float volts, int saved, String what) {
        Diag.put("ricariche.controllo", String.format(Locale.ROOT, "batteria %.1f%% confermata in %d s (%.1f V) · salvata %d%% → %s",
                soc, waited / 1000, volts, saved, what));
    }

    /** una volta per avvio: lettura senza tensione che prima avrebbe cambiato lo storico */
    private void discarded(float soc, int status, float volts, int saved, String boot) {
        if (discardLogged) return;
        discardLogged = true;
        String s = String.format(Locale.ROOT, "%s, %s: %.1f%% con tensione %.1f V, stato %d · salvata %d%% → non usata",
                new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date()), boot, soc, volts, status, saved);
        sp.edit().putInt(K_COUNT, sp.getInt(K_COUNT, 0) + 1).putString(K_LAST, s).apply();
        Diag.put("ricariche.scartata", s);
    }
}
