package com.mg4.launcher.svc;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;

import java.util.List;

/**
 * Chat D: ogni 5 s guarda se davanti c'è un'app video (SmartTube, Netflix, Prime) aperta anche da fuori dal launcher,
 * e lo dice a {@link VideoAudio} (audio in pausa all'apertura). Nel log solo {@code video.misura.app} (apertura e
 * chiusura). Le misure di memoria, processore e fotogrammi (dumpsys gfxinfo ogni minuto) sono state tolte il 26/11/2026:
 * la prova «YouTube più fluido» è finita.
 */
public final class VideoMeter {
    private static final long CHECK_MS = 5_000;

    private static Context app;
    private static Handler h;
    private static String current;
    private static long since;

    private VideoMeter() { }

    public static synchronized void start(Context c) {
        if (h != null) return;
        app = c.getApplicationContext();
        HandlerThread t = new HandlerThread("video-misura", android.os.Process.THREAD_PRIORITY_BACKGROUND);
        t.start();
        h = new Handler(t.getLooper());
        h.postDelayed(VideoMeter::tick, CHECK_MS);
    }

    private static void tick() {
        try {
            String top = topPackage();
            boolean video = top != null && VideoGuard.isVideoApp(top);
            long now = System.currentTimeMillis();
            if (video && !top.equals(current)) {
                current = top;
                since = now;
                Diag.put("video.misura.app", "davanti: " + top);
                VideoAudio.opening(top);   // app video aperta da fuori dal launcher: audio in pausa anche così
            } else if (!video && current != null) {
                Diag.put("video.misura.app", "chiusa: " + current + " dopo " + (now - since) / 1000 + " s");
                current = null;
                VideoAudio.closed();
            }
        } catch (Throwable e) {
            Diag.error("video.misura", e.toString());
        }
        h.postDelayed(VideoMeter::tick, CHECK_MS);
    }

    private static String topPackage() {
        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            @SuppressWarnings("deprecation")
            List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(1);
            if (tasks == null || tasks.isEmpty() || tasks.get(0).topActivity == null) return null;
            return tasks.get(0).topActivity.getPackageName();
        } catch (Throwable e) {
            return null;
        }
    }
}
