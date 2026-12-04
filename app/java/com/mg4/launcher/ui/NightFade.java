package com.mg4.launcher.ui;

import android.os.SystemClock;

/**
 * Versione privata: passaggio graduale giorno ↔ notte dello sfondo della home Nuova.
 * La miscela va da 0 (tramonto di giorno) a 1 (notte). Con il tema Automatico e l'opzione accesa, quando il segnale
 * passa da giorno a notte (o viceversa) la miscela cambia piano in 15 minuti (con 60 secondi di attesa); verso il giorno in 4 secondi (21/11/2026, prima 10: si rischiara presto dopo una galleria); altrimenti salta subito.
 * Notte subito se i fari si accendono ad auto ferma (o nei primi 10 minuti) ed è buio secondo l'orologio nella posizione dell'auto (GPS; Milano se non c'è ancora).
 * Lo stato (miscela di partenza, verso dove, ora di inizio) sta nelle preferenze, così una ricostruzione della
 * schermata o dell'attività riprende dal punto giusto.
 */
public final class NightFade {
    /** tramonto (verso la notte): lento; alba (verso il giorno): quasi subito, per la leggibilità */
    public static final long DUSK_MS = 15 * 60_000L;
    public static final long DAWN_MS = 4_000L;
    /** il segnale notte deve durare almeno così prima che il tramonto parta (gallerie brevi: nessun effetto) */
    public static final long DUSK_DELAY_MS = 60_000L;
    /** subito dopo l'accensione dell'auto il segnale giorno/notte si assesta: niente passaggio lento */
    private static final long BOOT_GRACE_MS = 3 * 60_000L;
    /** prima lettura in questo processo (avvio del launcher): se il tema è cambiato a launcher spento, salto subito */
    private static boolean first = true;

    /** salita in auto al buio: oltre questo tempo dall'accensione il segnale notte vale come in viaggio (con attesa) */
    private static final long ENTRY_MS = 10 * 60_000L;

    private NightFade() { }

    // ---- 19/11: posizione per il tramonto (GPS dell'auto; prima Milano fisso). Se non c'è ancora nessuna posizione: Milano.
    private static volatile double lat = 45.4642, lon = 9.19;
    private static volatile String posSource = "Milano (nessuna posizione)";
    private static long posAt = -1;
    private static final long POS_EVERY_MS = 10 * 60_000L;

    /** aggiorna la posizione (al massimo ogni 10 minuti): GPS dell'auto in uso, altrimenti l'ultima nota o salvata */
    static void updatePosition(android.content.Context c) {
        // 25/11/2026 (chat B): con l'orologio di sistema non ancora valido (accensione remota) si legge l'ora dall'auto
        com.mg4.launcher.svc.CarClock.start(c);
        long now = SystemClock.elapsedRealtime();
        if (posAt >= 0 && now - posAt < POS_EVERY_MS) return;
        posAt = now;
        try {
            android.location.Location l = com.mg4.launcher.svc.CarLocation.last();
            double[] ll = l != null ? new double[]{l.getLatitude(), l.getLongitude()}
                    : com.mg4.launcher.svc.Weather.location(c.getApplicationContext());
            if (ll != null && (ll[0] != 0 || ll[1] != 0)) {
                lat = ll[0];
                lon = ll[1];
                posSource = l != null ? "GPS dell'auto" : "ultima posizione nota";
            }
        } catch (Throwable e) {
            com.mg4.launcher.svc.Diag.error("tema.posizione", e.toString());
        }
    }

    /** Vero se adesso, secondo l'orologio, il sole è sotto l'orizzonte nella posizione dell'auto (o a Milano). */
    static boolean darkByClock(Prefs p, long nowMs) {
        java.util.Calendar c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        c.setTimeInMillis(nowMs);
        // orologio non ancora allineato dopo l'accensione (parte da 01/01): torna indietro rispetto all'ultima ora valida
        long lastOk = p.lastWallMs();
        String clock = "";
        if (c.get(java.util.Calendar.YEAR) < 2026 || nowMs < lastOk - 3_600_000L) {
            // 25/11/2026 (chat B, utente 19:47): all'accensione remota l'orologio resta al 01/01 anche 15 minuti;
            // si usa l'ora che l'auto manda alla radio (CarClock), se c'è; altrimenti come prima: niente notte per l'ora
            long car = com.mg4.launcher.svc.CarClock.now();
            if (car < 0) return false;
            nowMs = car;
            c.setTimeInMillis(nowMs);
            clock = " · ora dell'auto";
        } else {
            p.setLastWallMs(nowMs);
        }
        double lat = Math.toRadians(NightFade.lat), lon = NightFade.lon;
        double g = 2 * Math.PI / 365 * (c.get(java.util.Calendar.DAY_OF_YEAR) - 1);
        double eq = 229.18 * (0.000075 + 0.001868 * Math.cos(g) - 0.032077 * Math.sin(g) - 0.014615 * Math.cos(2 * g) - 0.040849 * Math.sin(2 * g));
        double dec = 0.006918 - 0.399912 * Math.cos(g) + 0.070257 * Math.sin(g) - 0.006758 * Math.cos(2 * g)
                + 0.000907 * Math.sin(2 * g) - 0.002697 * Math.cos(3 * g) + 0.00148 * Math.sin(3 * g);
        double x = Math.cos(Math.toRadians(90.833)) / (Math.cos(lat) * Math.cos(dec)) - Math.tan(lat) * Math.tan(dec);
        if (x >= 1) return true;    // sole sempre sotto l'orizzonte (non succede a Milano)
        if (x <= -1) return false;
        double ha = Math.toDegrees(Math.acos(x));
        double rise = 720 - 4 * (lon + ha) - eq, set = 720 - 4 * (lon - ha) - eq;   // minuti UTC
        double now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        int off = java.util.TimeZone.getDefault().getOffset(nowMs) / 60000;
        com.mg4.launcher.svc.Diag.put("tema.tramonto", String.format(java.util.Locale.ITALY, "alba %s · tramonto %s · %.3f, %.3f (%s)%s",
                hhmm(rise + off), hhmm(set + off), NightFade.lat, lon, posSource, clock));
        return now < rise || now > set;
    }

    /** Miscela attuale (0 giorno … 1 notte) per il tema che si applica adesso (night = tema notte). */
    public static float mix(Prefs p, boolean night) {
        int target = night ? 1 : 0;
        boolean firstRead = first;
        first = false;
        if (!Prefs.THEME_AUTO.equals(p.themeMode()) || !p.gradualSunset()) {
            if (p.fadeTo() >= 0) p.clearFade();
            return target;
        }
        long now = System.currentTimeMillis();
        int to = p.fadeTo();
        if (to < 0) {   // nessuno stato: si parte già arrivati
            p.setFade(target, target, 0L);
            return target;
        }
        float cur = at(p.fadeFrom(), to, p.fadeStart(), now);
        if (to != target) {
            boolean enter = night && (com.mg4.launcher.svc.VehicleClient.speedKmh() < 1f
                    || SystemClock.elapsedRealtime() < ENTRY_MS) && darkByClock(p, now);
            if (firstRead || SystemClock.elapsedRealtime() < BOOT_GRACE_MS || enter) {
                p.setFade(target, target, 0L);
                return target;
            }
            // cambio di segnale: si riparte dalla miscela attuale verso il nuovo tema
            p.setFade(cur, target, now);
            com.mg4.launcher.svc.Diag.put("tema.passaggio", "verso " + (night ? "notte" : "giorno") + " da "
                    + Math.round(cur * 100) + " % notte");
            return cur;
        }
        if (p.fadeStart() - now > DUSK_DELAY_MS + 1000) {   // orologio tornato indietro: si riparte da qui
            p.setFade(cur, to, now);
        }
        return cur;
    }

    /** true se un passaggio è ancora in corso (serve il controllo periodico). */
    public static boolean running(Prefs p) {
        int to = p.fadeTo();
        if (to < 0) return false;
        float cur = at(p.fadeFrom(), to, p.fadeStart(), System.currentTimeMillis());
        return Math.abs(cur - to) > 0.001f;
    }

    private static String hhmm(double minutes) {
        int m = (int) Math.round(((minutes % 1440) + 1440) % 1440);
        return String.format(java.util.Locale.ROOT, "%02d:%02d", m / 60, m % 60);
    }

    private static float at(float from, int to, long start, long now) {
        if (from < 0) return to;
        long dur = to == 1 ? DUSK_MS : DAWN_MS;
        float k = Math.max(0f, Math.min(1f, (now - start) / (float) dur));
        return from + (to - from) * k;
    }
}
