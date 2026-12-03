package com.mg4.launcher.svc;

import android.content.Context;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Assistente vocale, diagnosi: carica nel repository dei log l'audio di un comando così come l'ha sentito il microfono
 * (WAV 16 kHz mono, quello che riceve Vosk), con nel nome l'ora e il testo capito:
 * {@code SWI68/<codice installazione>/voce/<giorno>/<ora>_<testo>.wav}.
 * Serve a capire se il riconoscimento sbaglia per il microfono (volume, rumore, musica) o per il modello (utente 18/11).
 * Usa lo stesso canale e token dei log ({@link LogChannel}), senza passare da LogUploader. Un invio alla volta, su un
 * thread a bassa priorità; se manca la rete l'audio si perde (non si mette in coda: è solo diagnosi).
 */
final class VoceRegistra {
    /** spegnere quando la diagnosi è finita */
    static final boolean ATTIVA = true;

    private static volatile boolean inCorso;

    private VoceRegistra() {}

    /** {@code pcm[0..n)}: audio del comando; {@code testo}: quello che Vosk ha capito; {@code info}: misure, nel file accanto. */
    static void invia(Context c, short[] pcm, int n, String testo, String info) {
        if (!ATTIVA || n <= 0 || inCorso) return;
        final Context ctx = c.getApplicationContext();
        final byte[] wav = wav(pcm, n);
        inCorso = true;
        Thread t = new Thread(() -> {
            try {
                String repo = LogChannel.repo(), token = LogChannel.token();
                if (repo == null || token == null || token.isEmpty()) {
                    Diag.put("voce.registra", "log non configurato: audio non inviato");
                    return;
                }
                String id = ctx.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getString("log_id", "");
                if (id.isEmpty()) id = "senza-id";
                Date now = new Date();
                String giorno = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(now);
                String ora = new SimpleDateFormat("HH-mm-ss", Locale.ROOT).format(now);
                String nome = testo == null || testo.trim().isEmpty() ? "niente" : testo.trim().replaceAll("[^a-zA-Z0-9]+", "-");
                if (nome.length() > 40) nome = nome.substring(0, 40);
                String base = "SWI68/" + id + "/voce/" + giorno + "/" + ora + "_" + nome;
                put(repo, token, base + ".wav", wav);
                put(repo, token, base + ".txt", (testo + "\n" + info + "\n").getBytes(StandardCharsets.UTF_8));
                Diag.put("voce.registra", "inviato " + base + ".wav (" + wav.length / 1024 + " KB)");
            } catch (Throwable e) {
                Diag.put("voce.registra", "non inviato: " + Diag.netError(e));
            } finally {
                inCorso = false;
            }
        }, "voce-registra");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void put(String repo, String token, String path, byte[] data) throws Exception {
        String body = "{\"message\":\"voce " + path.replace("\"", "") + "\",\"content\":\""
                + Base64.encodeToString(data, Base64.NO_WRAP) + "\"}";
        int code = GitHubApi.createFile(GitHubApi.contents(repo, path), token, body.getBytes(StandardCharsets.UTF_8),
                "application/json", false);
        if (code != 200 && code != 201) throw new java.io.IOException("HTTP " + code);
    }

    /** WAV PCM 16 bit, 16 kHz, mono. */
    private static byte[] wav(short[] pcm, int n) {
        ByteArrayOutputStream b = new ByteArrayOutputStream(44 + n * 2);
        int data = n * 2;
        scrivi(b, "RIFF");
        int32(b, 36 + data);
        scrivi(b, "WAVEfmt ");
        int32(b, 16);
        int16(b, 1);
        int16(b, 1);
        int32(b, 16000);
        int32(b, 32000);
        int16(b, 2);
        int16(b, 16);
        scrivi(b, "data");
        int32(b, data);
        for (int i = 0; i < n; i++) int16(b, pcm[i]);
        return b.toByteArray();
    }

    private static void scrivi(ByteArrayOutputStream b, String s) {
        for (int i = 0; i < s.length(); i++) b.write(s.charAt(i));
    }

    private static void int32(ByteArrayOutputStream b, int v) {
        b.write(v);
        b.write(v >> 8);
        b.write(v >> 16);
        b.write(v >> 24);
    }

    private static void int16(ByteArrayOutputStream b, int v) {
        b.write(v);
        b.write(v >> 8);
    }
}
