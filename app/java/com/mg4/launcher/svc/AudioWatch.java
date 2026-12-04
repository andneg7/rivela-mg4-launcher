package com.mg4.launcher.svc;

import android.content.Context;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.SystemClock;

import java.util.List;

/**
 * Chat D, 27/11/2026: solo diagnosi, non cambia niente. Nel log del 27/11 (17:18–17:24) la radio online e l'USB
 * erano mute mentre per il launcher suonavano (flusso, titoli, sorgente 14/6, volume 12–14/32); la radio FM si
 * sentiva e dopo un passaggio dall'FM l'USB tornava. Per trovare chi chiude l'audio di Android si scrive nel log:
 * <ul>
 *   <li>{@code audio.uscita}: musica attiva, multimedia muto, volume e modo di Android, sorgente dell'auto e le app
 *       che hanno un lettore aperto (pacchetto, uso, stato). Si scrive solo quando cambia.</li>
 *   <li>{@code audio.fuoco}: chi tiene il fuoco audio (dal dump del servizio «audio», permesso DUMP), letto quando
 *       cambia {@code audio.uscita}, al massimo ogni 5 s.</li>
 * </ul>
 * Chiamato dal thread del media ({@link MediaClient#poll}); nessun ricevitore o listener da togliere.
 */
final class AudioWatch {
    private static String lastSig = "";
    private static long focusAt;
    private static boolean configError;

    private AudioWatch() { }

    static void check(Context ctx, int carSource, boolean webWanted) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("musica ").append(am.isMusicActive() ? "attiva" : "ferma");
        sb.append(" · multimedia ").append(am.isStreamMute(AudioManager.STREAM_MUSIC) ? "MUTO" : "non muto");
        sb.append(" ").append(am.getStreamVolume(AudioManager.STREAM_MUSIC)).append('/')
                .append(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        sb.append(" · modo ").append(am.getMode());
        sb.append(" · sorgente auto ").append(carSource);
        if (webWanted) sb.append(" · radio online accesa");
        sb.append(" · lettori: ").append(players(ctx, am));
        String sig = sb.toString();
        if (sig.equals(lastSig)) return;
        lastSig = sig;
        Diag.put("audio.uscita", sig);
        long now = SystemClock.elapsedRealtime();
        if (now - focusAt >= 5000) {
            focusAt = now;
            Diag.put("audio.fuoco", focusStack());
        }
    }

    /** app con un lettore aperto: «pacchetto uso stato», un lettore per voce */
    private static String players(Context ctx, AudioManager am) {
        List<AudioPlaybackConfiguration> list;
        try {
            list = am.getActivePlaybackConfigurations();
        } catch (Throwable e) {
            if (!configError) { configError = true; Diag.error("audio.uscita", "lettori: " + e); }
            return "?";
        }
        if (list == null || list.isEmpty()) return "nessuno";
        StringBuilder sb = new StringBuilder();
        for (AudioPlaybackConfiguration c : list) {
            if (sb.length() > 0) sb.append(", ");
            int uid = hiddenInt(c, "getClientUid");
            String pkg = uid >= 0 ? ctx.getPackageManager().getNameForUid(uid) : null;
            sb.append(pkg != null ? pkg : "uid " + uid);
            sb.append(' ').append(usage(c.getAudioAttributes() == null ? -1 : c.getAudioAttributes().getUsage()));
            sb.append(' ').append(state(hiddenInt(c, "getPlayerState")));
        }
        return sb.toString();
    }

    /** metodi di sistema (@SystemApi) di AudioPlaybackConfiguration; -1 se non si leggono */
    private static int hiddenInt(Object o, String method) {
        try {
            return (Integer) o.getClass().getMethod(method).invoke(o);
        } catch (Throwable e) {
            if (!configError) { configError = true; Diag.error("audio.uscita", method + ": " + e); }
            return -1;
        }
    }

    private static String usage(int u) {
        switch (u) {
            case 1: return "media";
            case 2: return "chiamata";
            case 4: return "allarme";
            case 5: return "notifica";
            case 6: return "suoneria";
            case 12: return "navigatore";
            case 13: return "suono di sistema";
            case 16: return "assistente";
            default: return "uso " + u;
        }
    }

    private static String state(int s) {
        switch (s) {
            case 1: return "pronto";
            case 2: return "suona";
            case 3: return "in pausa";
            case 4: return "fermo";
            case 0: return "chiuso";
            default: return "stato " + s;
        }
    }

    /** prime voci della pila del fuoco audio dal dump del servizio «audio» */
    private static String focusStack() {
        String text = dump("audio");
        if (text == null) return "non leggibile";
        int i = text.indexOf("Audio Focus stack entries");
        if (i < 0) return "sezione non trovata";
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String raw : text.substring(i).split("\n")) {
            String l = raw.trim();
            if (!l.contains("pack:")) {
                if (n > 0 && l.isEmpty()) break;   // fine della sezione
                continue;
            }
            if (sb.length() > 0) sb.append(" | ");
            sb.append(field(l, "pack:")).append(' ').append(field(l, "gain:")).append(" perdita ").append(field(l, "loss:"));
            String u = field(l, "usage=");
            if (!u.isEmpty()) sb.append(' ').append(u);
            if (++n >= 5) break;
        }
        return n == 0 ? "pila vuota" : sb.toString();
    }

    /** valore dopo la chiave (es. «pack: com.x» → «com.x»), fino al primo spazio */
    private static String field(String l, String key) {
        int a = l.indexOf(key);
        if (a < 0) return "";
        a += key.length();
        while (a < l.length() && l.charAt(a) == ' ') a++;
        int b = l.indexOf(' ', a);
        return l.substring(a, b < 0 ? l.length() : b).replace(",", "");
    }

    /** testo del dump di un servizio di sistema (permesso DUMP), null se non si può */
    private static String dump(String service) {
        android.os.ParcelFileDescriptor[] pipe = null;
        try {
            Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, service);
            if (!(b instanceof android.os.IBinder)) return null;
            pipe = android.os.ParcelFileDescriptor.createPipe();
            ((android.os.IBinder) b).dumpAsync(pipe[1].getFileDescriptor(), new String[0]);
            pipe[1].close();
            pipe[1] = null;
            StringBuilder sb = new StringBuilder();
            try (java.io.InputStream in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe[0])) {
                pipe[0] = null;
                byte[] buf = new byte[8192];
                int n;
                long until = SystemClock.elapsedRealtime() + 2000;
                while ((n = in.read(buf)) > 0) {
                    sb.append(new String(buf, 0, n, "UTF-8"));
                    if (sb.length() > 300_000 || SystemClock.elapsedRealtime() > until) break;
                }
            }
            String t = sb.toString();
            if (t.contains("Permission Denial")) { Diag.error("audio.fuoco", "permesso DUMP negato"); return null; }
            return t;
        } catch (Throwable e) {
            Diag.error("audio.fuoco", e.toString());
            return null;
        } finally {
            if (pipe != null) for (android.os.ParcelFileDescriptor p : pipe) {
                if (p != null) try { p.close(); } catch (Exception e) { Diag.error("audio.fuoco", "chiusura: " + e); }
            }
        }
    }
}
