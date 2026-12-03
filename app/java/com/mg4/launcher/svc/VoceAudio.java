package com.mg4.launcher.svc;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;

/**
 * Assistente vocale: dice una risposta già registrata (app/assets/voce/<chiave>.ogg, tools/voce/genera-voce.py).
 * Nessun calcolo: un MediaPlayer per frase, liberato appena finisce. Esce come la voce del navigatore (stesso volume
 * della barra «Voce navigatore») e abbassa la musica mentre parla.
 */
final class VoceAudio {
    private static MediaPlayer mp;
    private static AudioFocusRequest focus;
    /** da fare a fine frase (es. riaprire il microfono dopo «puoi ripetere?») */
    private static Runnable dopo;
    /** suono d'inizio ascolto, registrato dall'utente (15/11 23:40), app/assets/voce/bip.ogg */
    static final String BIP = "bip";

    private VoceAudio() {}

    /** Sul thread principale. Una frase nuova interrompe quella in corso. */
    static void parla(Context ctx, String chiave) {
        parla(ctx, chiave, null);
    }

    /**
     * Come {@link #parla(Context, String)}, poi {@code poi} sul thread principale quando la frase è finita (anche se
     * non si può dire: subito). Se la frase viene interrotta da un'altra o da {@link #ferma}, {@code poi} non parte.
     */
    static void parla(Context ctx, String chiave, Runnable poi) {
        ferma(ctx);
        // voce solo in italiano; il suono d'ascolto (bip) in tutte le lingue
        if (chiave == null || (!com.mg4.launcher.L.it() && !BIP.equals(chiave))) {
            if (poi != null) poi.run();
            return;
        }
        dopo = poi;
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        AudioAttributes aa = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        try (AssetFileDescriptor fd = ctx.getAssets().openFd("voce/" + chiave + ".ogg")) {
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(aa).build();
            am.requestAudioFocus(focus);
            MediaPlayer p = new MediaPlayer();
            mp = p;
            p.setAudioAttributes(aa);
            p.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
            p.setOnCompletionListener(x -> fine(ctx));
            p.setOnErrorListener((x, w, e) -> {
                Diag.put("voce.audio", chiave + ": errore " + w + "/" + e);
                fine(ctx);
                return true;
            });
            p.prepare();
            p.start();
        } catch (java.io.FileNotFoundException e) {
            Diag.put("voce.audio", chiave + ": frase non registrata");
            fine(ctx);
        } catch (Throwable e) {
            Diag.put("voce.audio", chiave + ": " + e);
            fine(ctx);
        }
    }

    /** Frase finita (o non detta): libera il lettore e fa quello che c'era da fare dopo. */
    private static void fine(Context ctx) {
        Runnable r = dopo;
        dopo = null;
        ferma(ctx);
        if (r != null) r.run();
    }

    static void ferma(Context ctx) {
        dopo = null;
        if (mp != null) {
            try { mp.release(); } catch (Throwable ignored) { }
            mp = null;
        }
        if (focus != null) {
            ((AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE)).abandonAudioFocusRequest(focus);
            focus = null;
        }
    }
}
