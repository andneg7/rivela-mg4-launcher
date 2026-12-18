package com.mg4.launcher.svc;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Chat T 28/11/2026: ultima indicazione di navigazione di MG4Link (arriva da {@link AaNav}, tramite il ponte), pronta
 * per la scheda in grande della home ({@code ui/NavCardView}).
 *
 * <p>Campi del broadcast {@code com.andrerinas.headunitrevived.NAVIGATION_UPDATE} (visti nel log del 28/11 12:25):
 * {@code next_event_type} (codici di Android Auto: 1 partenza, 2 cambio nome, 3 leggera, 4 svolta, 5 stretta,
 * 6 inversione, 7 rampa d'ingresso, 8 uscita, 9 bivio, 10 immissione, 11–13 rotonda, 14 dritto, 16–17 traghetto,
 * 19 destinazione), {@code turn_side} (1 sinistra, 2 destra, 3 non detto), {@code turn_angle} e {@code turn_number}
 * (rotonde: angolo dell'uscita dall'entrata e numero dell'uscita), {@code roundabout_direction}, {@code distance_meters},
 * {@code road}, {@code estimated_arrival} («12:22»), {@code total_distance_meters}, {@code total_time_seconds}.
 * Con la navigazione ferma arrivano -1 e testi vuoti.
 *
 * <p>Gli ascoltatori sono chiamati sul thread principale, al massimo una volta per messaggio in coda.
 */
public final class NavGuide {
    /** fotografia di un'indicazione (non cambia dopo la creazione) */
    public static final class State {
        public final int type, side, angle, exitNo, roundDir, distM, totalM;
        public final long totalS;
        public final String road, action, eta;
        /** {@link SystemClock#elapsedRealtime()} dell'arrivo */
        public final long at;

        State(Bundle b) {
            type = num(b, "next_event_type", 0);
            side = num(b, "turn_side", 3);
            angle = num(b, "turn_angle", -1);
            exitNo = num(b, "turn_number", -1);
            roundDir = num(b, "roundabout_direction", 0);
            distM = num(b, "distance_meters", -1);
            totalM = num(b, "total_distance_meters", -1);
            totalS = numL(b, "total_time_seconds", -1);
            road = text(b, "road");
            action = text(b, "action_text");
            eta = text(b, "estimated_arrival");
            at = SystemClock.elapsedRealtime();
        }

        /** indicazione vera: la navigazione è attiva e c'è una distanza alla prossima manovra */
        public boolean active() {
            return distM >= 0 && totalM >= 0;
        }
    }

    private static volatile State last;
    /** {@link SystemClock#elapsedRealtime()} dell'ultima indicazione valida di MG4Link (fonte principale) */
    private static volatile long mg4linkAt = -1;
    /** l'ultima indicazione mostrata viene dal navigatore MG di serie ({@link #updateSeries}) */
    private static volatile boolean seriesShown;
    /** per quanto tempo MG4Link ha la precedenza dopo la sua ultima indicazione valida (come la scheda: 20 s) */
    private static final long MG4LINK_FIRST_MS = 20_000;
    private static volatile boolean firstLogged;
    /** ultima indicazione con distanza (Chat T 14/12: tenuta per la scheda durante i messaggi vuoti o «Parti») */
    private static volatile State held;
    /** un messaggio senza distanza (vuoto, «Parti») non spegne la scheda per questo tempo: dai log arrivano tra due manovre, 5–7 s */
    private static final long GAP_MS = 15_000;
    /** MG4Link da fermo manda un messaggio ogni 50–60 s (distanza uguale): la scheda non si spegne prima di questo tempo */
    private static final long STALE_MS = 120_000;
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean QUEUED = new AtomicBoolean();
    private static final Runnable NOTIFY = () -> {
        QUEUED.set(false);
        for (Runnable r : LISTENERS) r.run();
    };

    private NavGuide() {}

    /** da {@link AaNav} (thread in sfondo), a ogni indicazione di MG4Link */
    static void update(Bundle b) {
        if (b == null) return;
        try {
            State s = new State(b);
            last = s;
            seriesShown = false;
            if (s.active()) {
                mg4linkAt = s.at;
                held = s;
            }
            if (!firstLogged && s.active()) {
                firstLogged = true;
                Diag.put("navscheda.dati", "prima indicazione valida: tipo " + s.type + ", lato " + s.side + ", "
                        + s.distM + " m, totale " + s.totalM + " m");
            }
            if (!LISTENERS.isEmpty() && QUEUED.compareAndSet(false, true)) MAIN.post(NOTIFY);
        } catch (RuntimeException e) {
            Diag.error("navscheda.dati", e.toString());
        }
    }

    /**
     * Chat T 01/12/2026: indicazione del navigatore MG di serie (TeleNav), letta da {@link NavClient} nel servizio SAIC
     * e già tradotta negli stessi campi di MG4Link. Vale solo se MG4Link non ha mandato indicazioni valide negli ultimi
     * 20 s: MG4Link resta la fonte principale. Con {@code b == null} il navigatore di serie ha finito la guida.
     */
    static void updateSeries(Bundle b) {
        try {
            long now = SystemClock.elapsedRealtime();
            if (mg4linkAt >= 0 && now - mg4linkAt < MG4LINK_FIRST_MS) return;
            if (b == null) {
                if (!seriesShown) return;
                seriesShown = false;
                Bundle end = new Bundle();
                end.putInt("distance_meters", -1);
                end.putInt("total_distance_meters", -1);
                last = new State(end);
                held = null;   // fine guida vera: niente tolleranza
            } else {
                State s = new State(b);
                if (!seriesShown) Diag.put("navserie.scheda", "mostrata: tipo " + s.type + " · " + s.distM + " m");
                seriesShown = true;
                last = s;
                if (s.active()) held = s;
            }
            if (!LISTENERS.isEmpty() && QUEUED.compareAndSet(false, true)) MAIN.post(NOTIFY);
        } catch (RuntimeException e) {
            Diag.error("navserie.scheda", e.toString());
        }
    }

    public static State last() {
        return last;
    }

    /**
     * Chat T 14/12/2026: l'indicazione che la scheda della home deve mostrare, o null se la guida non c'è. Dai log di
     * l'utente la scheda tornava «Nessun percorso attivo» con la guida in corso per due motivi: i messaggi vuoti o «Parti»
     * (senza distanza) tra due manovre, e le pause oltre 20 s da fermo. Qui un messaggio senza distanza non spegne la
     * scheda per {@link #GAP_MS}, e un'indicazione con distanza vale {@link #STALE_MS}.
     */
    public static State shown() {
        State s = last;
        if (s == null) return null;
        long now = SystemClock.elapsedRealtime();
        if (s.active()) return now - s.at < STALE_MS ? s : null;
        State h = held;
        if (h != null && now - s.at < GAP_MS && now - h.at < STALE_MS) return h;
        return null;
    }

    /** ascoltatore sul thread principale; va tolto con {@link #unlisten} quando la vista si chiude */
    public static void listen(Runnable r) {
        LISTENERS.addIfAbsent(r);
    }

    public static void unlisten(Runnable r) {
        LISTENERS.remove(r);
        if (LISTENERS.isEmpty()) {
            MAIN.removeCallbacks(NOTIFY);
            QUEUED.set(false);
        }
    }

    private static int num(Bundle b, String k, int def) {
        Object o = b.get(k);
        return o instanceof Number ? ((Number) o).intValue() : def;
    }

    private static long numL(Bundle b, String k, long def) {
        Object o = b.get(k);
        return o instanceof Number ? ((Number) o).longValue() : def;
    }

    private static String text(Bundle b, String k) {
        Object o = b.get(k);
        String s = o == null ? "" : String.valueOf(o).trim();
        return "—".equals(s) ? "" : s;
    }
}
