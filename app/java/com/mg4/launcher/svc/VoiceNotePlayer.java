package com.mg4.launcher.svc;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;

/**
 * Chat T 22/12/2026 (l'utente: «posso ascoltare i vocali via whatsapp?» · «proviamo»): fa sentire un vocale arrivato dal
 * telefono ({@link MsgProbe#voice}), letto dalla memoria senza scrivere file. Esce come le risposte dell'assistente
 * ({@link VoceAudio}): volume «Voce navigatore» e musica abbassata, strada già provata in auto che non ferma la radio.
 * Si ferma da solo se arriva una chiamata. Uno alla volta; tutto sul thread principale.
 */
public final class VoiceNotePlayer {
    private static MediaPlayer mp;
    private static AudioFocusRequest focus;
    private static AudioManager am;
    private static String current;
    private static Runnable onEnd;

    private VoiceNotePlayer() { }

    public static boolean isPlaying() {
        return mp != null;
    }

    public static boolean isPlaying(MsgProbe.Msg m) {
        return mp != null && m.voc != null && m.voc.equals(current);
    }

    /** fa partire il vocale; {@code end} è chiamato quando finisce o viene fermato. False se l'audio non c'è o non parte */
    public static boolean play(Context c, MsgProbe.Msg m, Runnable end) {
        stop();
        final byte[] audio = MsgProbe.voice(m);
        if (audio == null) return false;
        AudioAttributes aa = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        am = (AudioManager) c.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(aa)
                .setOnAudioFocusChangeListener(change -> {
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop();
                }, new Handler(Looper.getMainLooper())).build();
        MediaPlayer p = new MediaPlayer();
        mp = p;
        current = m.voc;
        try {
            if (am.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_FAILED) {   // di solito: chiamata in corso
                Diag.put("vocali.ascolto", "audio occupato (chiamata?)");
                stop();
                return false;
            }
            p.setAudioAttributes(aa);
            p.setDataSource(new Memory(audio));
            p.setOnCompletionListener(x -> stop());
            p.setOnErrorListener((x, what, extra) -> {
                Diag.error("vocali.ascolto", "errore " + what + "/" + extra);
                stop();
                return true;
            });
            p.prepare();   // dalla memoria: immediato
            p.start();
            Diag.put("vocali.ascolto", "partito, " + p.getDuration() / 1000 + " s");
        } catch (java.io.IOException | RuntimeException e) {
            Diag.error("vocali.ascolto", "non parte: " + e.getClass().getSimpleName() + " " + e.getMessage());
            stop();
            return false;
        }
        onEnd = end;
        return true;
    }

    /** ferma e libera tutto; si può chiamare anche se non suona niente */
    public static void stop() {
        MediaPlayer p = mp;
        mp = null;
        current = null;
        if (p != null) p.release();
        if (focus != null) am.abandonAudioFocusRequest(focus);
        focus = null;
        Runnable r = onEnd;
        onEnd = null;
        if (r != null) r.run();
    }

    /** il vocale in memoria, letto dal lettore di Android come se fosse un file */
    private static final class Memory extends MediaDataSource {
        private final byte[] data;

        Memory(byte[] data) {
            this.data = data;
        }

        @Override public int readAt(long position, byte[] buffer, int offset, int size) {
            if (position >= data.length) return -1;
            int n = (int) Math.min(size, data.length - position);
            System.arraycopy(data, (int) position, buffer, offset, n);
            return n;
        }

        @Override public long getSize() {
            return data.length;
        }

        @Override public void close() { }   // niente da chiudere: è memoria
    }
}
