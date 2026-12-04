package com.mg4.launcher.svc;

import android.app.Activity;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.FrameMetrics;
import android.view.Window;

import java.util.Locale;

/**
 * Misura della fluidità (solo diagnostica): Android avvisa a ogni fotogramma davvero disegnato (FrameMetrics, dal 7.0),
 * quindi non si aggiunge lavoro quando lo schermo è fermo. Ogni minuto con fotogrammi nel log:
 * fluidita.home = disegnati N · lenti (oltre 33 ms) M · peggiore X ms.
 */
public final class FrameStats {
    private static HandlerThread thread;
    private static Handler h;
    private static Window.OnFrameMetricsAvailableListener listener;
    private static Window window;
    private static int frames, slow;
    private static long worstNs, since;

    private FrameStats() { }

    public static synchronized void start(Activity a) {
        stop();
        try {
            if (thread == null) {
                thread = new HandlerThread("mg4-fotogrammi");
                thread.start();
                h = new Handler(thread.getLooper());
            }
            window = a.getWindow();
            since = SystemClock.elapsedRealtime();
            listener = (w, m, dropped) -> {
                long ns = m.getMetric(FrameMetrics.TOTAL_DURATION);
                frames++;
                if (ns > 33_000_000L) slow++;
                if (ns > worstNs) worstNs = ns;
                long now = SystemClock.elapsedRealtime();
                if (now - since >= 60_000L) flush(now);
            };
            window.addOnFrameMetricsAvailableListener(listener, h);
        } catch (Throwable e) {
            Diag.put("fluidita.home", "misura non disponibile: " + e.getClass().getSimpleName());
        }
    }

    public static synchronized void stop() {
        try {
            if (window != null && listener != null) window.removeOnFrameMetricsAvailableListener(listener);
        } catch (Throwable ignored) {
        }
        if (frames > 0) flush(SystemClock.elapsedRealtime());
        window = null;
        listener = null;
    }

    private static void flush(long now) {
        if (frames > 0) {
            Diag.put("fluidita.home", String.format(Locale.ROOT, "disegnati %d · lenti (oltre 33 ms) %d (%d %%) · peggiore %d ms · in %d s",
                    frames, slow, Math.round(slow * 100f / frames), worstNs / 1_000_000L, (now - since) / 1000));
        }
        frames = 0;
        slow = 0;
        worstNs = 0;
        since = now;
    }
}
