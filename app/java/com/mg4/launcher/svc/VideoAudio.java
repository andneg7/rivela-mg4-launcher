package com.mg4.launcher.svc;

import android.os.SystemClock;

/**
 * Audio in pausa appena si apre un'app video (richiesta dell'utente, 20/11/2026).
 * <p>L'unità MG fa suonare una sola fonte alla volta: finché l'app video non fa partire un filmato, radio, USB,
 * Bluetooth e il resto continuavano a suonare sopra l'app. Ora, quando si apre un'app dell'elenco di
 * {@link VideoGuard} (SmartTube, YouTube, Netflix…), il launcher mette in pausa tutto quello che sta suonando
 * ({@link MediaClient#pauseForVideo}). Il telefono non si tocca.
 * <p>Si chiama dai punti in cui il launcher apre le app ({@code AppCatalog}, {@link SmartTube#open}) e, per le app
 * aperte in altri modi, da {@link VideoMeter} quando vede un'app video davanti. Una sola volta per apertura.
 * Nel log: {@code media.pausaVideo}.
 */
public final class VideoAudio {
    /** stessa app entro questo tempo = stessa apertura (il lancio e il controllo di VideoMeter arrivano insieme) */
    private static final long SAME_OPENING_MS = 15_000;
    private static String lastPkg;
    private static long lastAt;

    private VideoAudio() {}

    /** un'app sta per aprirsi o è appena davanti: se è un'app video, pausa dell'audio */
    public static void opening(String pkg) {
        if (pkg == null || !VideoGuard.isVideoApp(pkg)) return;
        long now = SystemClock.elapsedRealtime();
        synchronized (VideoAudio.class) {
            if (pkg.equals(lastPkg) && now - lastAt < SAME_OPENING_MS) return;
            lastPkg = pkg;
            lastAt = now;
        }
        MediaClient m = MediaClient.current();
        if (m == null) {
            Diag.put("media.pausaVideo", pkg + ": lettore del launcher non pronto");
            return;
        }
        m.pauseForVideo(pkg);
    }

    /** l'app video non è più davanti: la prossima apertura conta di nuovo */
    public static void closed() {
        synchronized (VideoAudio.class) {
            lastPkg = null;
        }
    }
}
