package com.mg4.launcher.svc;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Log passivo «dati.4gAttivo» (03/12/2026): ogni 60 secondi confronta il conto del 4G (stesso di «Dati usati», dalla
 * mezzanotte) con quello del giro prima. Se in quel minuto sono passati più di 256 KB scrive una riga con i byte,
 * l'app in primo piano (UsageStats) e le app che hanno consumato di più nell'intervallo. Serve a capire quale app
 * consuma il 4G (es. Prime Video, di cui non si vede quando è aperto). Nessun interruttore: solo diagnosi, nessun
 * effetto sull'auto. Un solo thread con Handler, tolto da {@link #stop()}.
 */
public final class DataWatch {
    private static final long EVERY_MS = 60_000L;
    private static final long MIN_DELTA = 256 * 1024L;
    private static final long MIN_APP = 32 * 1024L;

    private static HandlerThread thread;
    private static Handler handler;
    private static Context app;
    private static long prevFrom, prevTotal = -1;
    private static Map<String, Long> prevApps = new HashMap<>();

    private DataWatch() { }

    private static final Runnable TICK = new Runnable() {
        @Override public void run() {
            try {
                tick();
            } catch (Throwable e) {
                Diag.put("dati.4gAttivo", "errore: " + e);
            }
            Handler h = handler;
            if (h != null) h.postDelayed(this, EVERY_MS);
        }
    };

    public static synchronized void start(Context c) {
        if (thread != null) return;
        app = c.getApplicationContext();
        thread = new HandlerThread("mg4-dati4g");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.postDelayed(TICK, EVERY_MS);
    }

    public static synchronized void stop() {
        if (handler != null) handler.removeCallbacksAndMessages(null);
        if (thread != null) thread.quit();
        thread = null;
        handler = null;
        prevTotal = -1;
    }

    private static void tick() {
        long from = DataUsage.midnight(0);
        DataUsage.Result r = DataUsage.loadQuiet(app, DataUsage.NET_4G, from);
        if (r == null || !r.ok) return;
        Map<String, Long> now = new HashMap<>();
        for (DataUsage.App a : r.apps) now.put(a.name, a.bytes);
        long total = r.total();
        boolean fresh = prevTotal < 0 || prevFrom != from;   // primo giro o nuovo giorno: niente confronto
        long delta = total - prevTotal;
        Map<String, Long> before = prevApps;
        prevFrom = from;
        prevTotal = total;
        prevApps = now;
        if (fresh || delta < MIN_DELTA) return;

        StringBuilder sb = new StringBuilder();
        sb.append('+').append(mb(delta)).append(" in ").append(EVERY_MS / 1000).append(" s · primo piano: ")
                .append(foreground());
        // le 4 app che sono cresciute di più nel minuto
        for (int k = 0; k < 4; k++) {
            String best = null;
            long bestD = MIN_APP;
            for (Map.Entry<String, Long> e : now.entrySet()) {
                Long old = before.get(e.getKey());
                long d = e.getValue() - (old == null ? 0 : old);
                if (d >= bestD) {
                    bestD = d;
                    best = e.getKey();
                }
            }
            if (best == null) break;
            sb.append(k == 0 ? " · app: " : ", ").append(best).append(" +").append(mb(bestD));
            before = new HashMap<>(before);
            before.put(best, now.get(best));   // già contata: la prossima è un'altra
        }
        Diag.put("dati.4gAttivo", sb);
    }

    /** App in primo piano secondo UsageStats (ultimi 10 minuti); Android 9: MOVE_TO_FOREGROUND/BACKGROUND. */
    private static String foreground() {
        UsageStatsManager us = (UsageStatsManager) app.getSystemService(Context.USAGE_STATS_SERVICE);
        if (us == null) return "UsageStats assente";
        long now = System.currentTimeMillis();
        UsageEvents ev = us.queryEvents(now - 600_000L, now);
        if (ev == null) return "nessun dato";
        UsageEvents.Event e = new UsageEvents.Event();
        String pkg = null;
        boolean fg = false;
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e);
            int t = e.getEventType();
            if (t == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                pkg = e.getPackageName();
                fg = true;
            } else if (t == UsageEvents.Event.MOVE_TO_BACKGROUND && e.getPackageName().equals(pkg)) {
                fg = false;
            }
        }
        if (pkg == null) return "nessuna (10 min)";
        return fg ? pkg : "nessuna (ultima " + pkg + ")";
    }

    private static String mb(long bytes) {
        return String.format(Locale.ITALY, "%.1f MB", bytes / 1_048_576.0);
    }
}
