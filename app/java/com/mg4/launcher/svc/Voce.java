package com.mg4.launcher.svc;

import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Assistente vocale nostro (al posto di MG4 Voice). Si avvia dal riquadro «Voce» del pannello rapido o dal tasto voce
 * (KEYCODE_VOICE, 287, visto da {@link BootAccessibility#onKeyEvent}; il tasto non viene bloccato).
 * Apre il microfono a 16 kHz mono, passa l'audio a Vosk con la lista chiusa di frasi di {@link VoceComandi} e fa il
 * comando capito. Risposta a schermo (la voce registrata arriva dopo).
 * Leggerezza: niente resta acceso tra un ascolto e l'altro (nessun thread, nessun microfono); il modello (~130 MB) si
 * carica al primo ascolto e si libera dopo {@link #LIBERA_MS} senza usarlo; il riconoscitore si riusa.
 * MG4 Voice, se installato, tiene il microfono per sé (start() -38): va disinstallato.
 */
public final class Voce {
    /** tasto voce del volante dell'MG4 */
    public static final int TASTO_VOCE = 287;

    private static final int RATE = 16000;
    /** pezzo di audio dato a Vosk: 100 ms */
    private static final int CHUNK = RATE / 10;
    /** ascolto massimo; senza nessuna parola si chiude prima */
    private static final int MAX_MS = 8000, VUOTO_MS = 5000;
    /** il modello si libera dopo questo tempo senza ascolti */
    private static final long LIBERA_MS = 3 * 60_000L;
    /** una chiamata chiesta a voce parte dopo questa attesa (un altro tocco su «Voce» la annulla) */
    private static final long CHIAMA_MS = 3000;
    /** passo del volume per «alza» e «abbassa» (frazione della scala) */
    private static final float PASSO_VOLUME = 0.08f;
    private static final int MAX_NOMI = 400;
    /** dopo «non ho capito, puoi ripetere?» il microfono si riapre da solo, al massimo tante volte di fila */
    private static final int RIPETI_MAX = 1;
    private static int ripetizioni;
    /**
     * durante l'ascolto la musica scende a questa frazione del volume (poi torna com'era). Zero = muta: al 30 % la
     * radio copriva ancora la voce (audio del 21/11: solo 6 dB tra voce e fondo). Le risposte e il suono d'ascolto
     * escono dal canale del navigatore, quindi si sentono lo stesso.
     */
    private static final float ABBASSA = 0f;

    private static final AtomicBoolean busy = new AtomicBoolean();
    /** chi usa il modello di Vosk lo tiene con questo lucchetto (ascolto dei comandi e parola di attivazione) */
    static final Object VOSK = new Object();
    /** un ascolto dei comandi vuole il microfono: la parola di attivazione lo lascia subito */
    static volatile boolean micRichiesto;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final VoceVosk vosk = new VoceVosk();
    private static final short[] buf = new short[CHUNK];
    /** audio dell'ultimo comando (fino a 12 s) per la diagnosi (VoceRegistra) */
    private static final short[] registro = new short[RATE * 12];
    private static boolean filtriScritti;
    private static long lastAt;
    private static Runnable chiamata;
    private static QuickControls qc;
    private static float volumePrima = -1;
    /** grammatica con i nomi dei contatti e, per ogni nome detto, i contatti che lo portano */
    private static String grammatica;
    private static String grammaticaDi;
    /** quanti numeri aveva la rubrica quando si è fatta la grammatica (il telefono la manda anche minuti dopo) */
    private static int grammaticaNumeri = -1;
    /** ultima richiesta della rubrica al telefono (elapsedRealtime), 0 = mai */
    private static long rubricaChiesta;
    private static final HashMap<String, List<PhoneBook.Entry>> nomi = new HashMap<>();
    /** risposta da dire (app/assets/voce/<chiave>.ogg), scelta da {@link #fai} */
    private static String chiave;

    private static final Runnable libera = () -> liberaOra("dopo " + LIBERA_MS / 60000 + " min senza ascolti");

    /**
     * Libera subito il modello di Vosk (~150 MB), su un thread suo. Se sta ascoltando un comando non fa niente: ci
     * ripensa il prossimo giro. Usato dopo {@link #LIBERA_MS} senza ascolti e con un'app video davanti (VoceParola).
     */
    static void liberaOra(String perche) {
        main.removeCallbacks(libera);
        Thread t = new Thread(() -> {
            if (!busy.compareAndSet(false, true)) return;   // sta ascoltando: ci ripensa il prossimo ascolto
            try {
                synchronized (VOSK) {
                    if (vosk.caricato()) {
                        vosk.libera();
                        grammatica = null;   // i nomi si rifanno al prossimo ascolto (niente clear da qui: li legge il thread principale)
                        Diag.put("voce.modello", "liberato " + perche);
                    }
                }
            } finally {
                busy.set(false);
            }
        }, "voce-libera");
        t.start();
    }

    private Voce() {}

    /** RECORD_AUDIO: l'app se lo concede da sola grazie alla firma platform (come CarProps per i permessi dell'auto). */
    public static boolean ensureMic(Context ctx) {
        final String perm = android.Manifest.permission.RECORD_AUDIO;
        if (ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) return true;
        String why = "";
        try {
            PackageManager pm = ctx.getPackageManager();
            pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                    .invoke(pm, ctx.getPackageName(), perm, android.os.Process.myUserHandle());
        } catch (Throwable e) {
            why = VoceVosk.causa(e);
        }
        boolean ok = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
        Diag.put("voce.permesso", ok ? "concesso ora" : "non concesso" + (why.isEmpty() ? "" : " (" + why + ")"));
        return ok;
    }

    /**
     * Dal servizio di accessibilità, alla pressione (DOWN, senza ripetizioni) del tasto voce. Non blocca.
     * Chat C 23/11: pressione breve e lunga le decide {@link VoceTasto} con l'avviso dell'auto (breve → Rivela, lunga →
     * assistente del telefono); da qui arriva solo il giù, che serve se l'avviso manca. Il tasto prosegue sempre.
     */
    public static void onVoiceKey(Context c) {
        final Context ctx = c.getApplicationContext();
        VoceTasto.daAccessibilita(ctx, () -> ascolta(ctx, "tasto voce del volante"));
    }

    /** Rivela sta ascoltando o elaborando un comando (per {@link VoceTasto}, che tiene il fuoco «voce» fino alla fine). */
    static boolean inAscolto() {
        return busy.get();
    }

    /** Avvia un ascolto (se non ce n'è già uno in corso). {@code origine} finisce nel log. Non blocca. */
    public static void ascolta(Context c, String origine) {
        final Context ctx = c.getApplicationContext();
        final long at = SystemClock.elapsedRealtime();
        if (chiamata != null) {   // un tocco durante l'attesa annulla la chiamata chiesta a voce
            main.removeCallbacks(chiamata);
            chiamata = null;
            Diag.put("voce.comando", "chiamata annullata dal tocco");
            avviso(ctx, t("Chiamata annullata", "Call cancelled"));
            VoceAudio.parla(ctx, "chiamata_annullata");
            return;
        }
        if (!VoceVosk.presente()) {
            avviso(ctx, t("Voce: riconoscimento non incluso in questa versione", "Voice: recognition not included in this build"));
            return;
        }
        if (!preparaModello(ctx)) return;
        if (!busy.compareAndSet(false, true)) return;
        micRichiesto = true;
        VoceAudio.ferma(ctx);   // il microfono non deve sentire la nostra voce
        main.removeCallbacks(libera);
        Diag.put("voce.avvio", origine + (lastAt == 0 ? "" : " (" + (at - lastAt) / 1000 + " s dal precedente)"));
        lastAt = at;
        if (qc == null) qc = new QuickControls(ctx);   // si collega ai volumi dell'auto mentre si ascolta
        Thread th = new Thread(() -> {
            String testo = null;
            try {
                VoceParola.aspettaMic();
                synchronized (VOSK) {
                    testo = listen(ctx, at);
                }
            } catch (Throwable e) {
                Diag.error("voce.mic", Diag.trace(e));
            } finally {
                micRichiesto = false;
                busy.set(false);
                main.postDelayed(libera, LIBERA_MS);
            }
            if (testo != null) {
                final String txt = testo;
                main.post(() -> esegui(ctx, txt));
            }
        }, "voce-mic");
        th.setPriority(Thread.MAX_PRIORITY);
        th.start();
    }

    /** Il modello è pronto? Se no lo scarica (una volta sola), con avviso a schermo e a voce, e ritorna false. */
    static boolean preparaModello(Context ctx) {
        if (!VoceModello.pronto(ctx)) {
            if (VoceModello.inCorso()) {
                avviso(ctx, t("Scarico il modello vocale: ", "Downloading the voice model: ") + Math.max(0, VoceModello.percento) + " %");
            } else {
                avviso(ctx, t("Scarico il modello vocale (48 MB, una volta sola)…", "Downloading the voice model (48 MB, once)…"));
                VoceAudio.parla(ctx, "modello_scarico");
                VoceModello.scarica(ctx, ok -> {
                    avviso(ctx, ok ? t("Voce pronta: tocca di nuovo «Voce»", "Voice ready: tap «Voice» again")
                            : t("Modello vocale non scaricato: riprova con la rete", "Voice model not downloaded: retry when online"));
                    main.post(() -> VoceAudio.parla(ctx, ok ? "modello_pronto" : "modello_ko"));
                });
            }
            return false;
        }
        return true;
    }

    /** Per la parola di attivazione: modello di Vosk condiviso (da usare dentro synchronized (VOSK)). */
    static VoceVosk vosk() {
        return vosk;
    }

    /** Il modello è stato appena usato: si libera solo dopo altri {@link #LIBERA_MS} senza usarlo. */
    static void usato() {
        main.removeCallbacks(libera);
        main.postDelayed(libera, LIBERA_MS);
    }

    /** Apre il microfono e ascolta una frase. Ritorna il testo riconosciuto ("" = niente), null se non si è potuto ascoltare. */
    private static String listen(Context ctx, long at) throws Exception {
        if (!ensureMic(ctx)) {
            avviso(ctx, t("Voce: microfono non permesso", "Voice: microphone not allowed"));
            return null;
        }
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) {
            Diag.put("voce.mic", "16 kHz mono non supportato (getMinBufferSize " + min + ")");
            avviso(ctx, t("Voce: microfono non disponibile", "Voice: microphone not available"));
            return null;
        }
        // 8 s di scorta: il microfono registra già mentre il modello si carica (in auto fino a 7 s, log del 14/11 18:32)
        int bufBytes = Math.max(min, RATE * 2 * 8);
        // sorgenti in ordine di preferenza: quella per il riconoscimento vocale è senza filtri dell'auto
        int[] sources = {MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_COMMUNICATION};
        StringBuilder tried = new StringBuilder();
        AudioRecord rec = null;
        int used = -1;
        for (int s : sources) {
            AudioRecord r = null;
            try {
                r = new AudioRecord(s, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes);
                if (r.getState() != AudioRecord.STATE_INITIALIZED && bufBytes > Math.max(min, RATE * 2 * 3)) {
                    // 1.0.1.145: con 8 s lo spazio audio dell'app può non bastare (Android 9): si riprova con 3 s
                    r.release();
                    r = new AudioRecord(s, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE * 2 * 3));
                    if (r.getState() == AudioRecord.STATE_INITIALIZED) tried.append(sourceName(s)).append(": scorta ridotta a 3 s; ");
                }
                if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                    r.startRecording();
                    if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                        rec = r;
                        used = s;
                        break;
                    }
                    tried.append(sourceName(s)).append(": non parte (microfono occupato?); ");
                } else {
                    tried.append(sourceName(s)).append(": non inizializzata; ");
                }
                r.release();
            } catch (Throwable e) {
                tried.append(sourceName(s)).append(": ").append(e.getClass().getSimpleName()).append("; ");
                if (r != null) try { r.release(); } catch (Throwable ignored) { }
            }
        }
        if (rec == null) {
            Diag.put("voce.mic", "nessuna sorgente funziona · " + tried);
            String chi = chiOccupa(ctx);
            avviso(ctx, chi == null ? t("Voce: microfono non disponibile", "Voice: microphone not available")
                    : t("Voce: microfono occupato da ", "Voice: microphone in use by ") + chi);
            return null;
        }
        avviso(ctx, t("Ti ascolto…", "Listening…"));
        // suono d'ascolto: parte a microfono aperto, così la prima parola non va persa
        main.post(() -> VoceAudio.parla(ctx, VoceAudio.BIP));
        float volPrima = abbassa();
        long micMs = SystemClock.elapsedRealtime() - at, modMs = 0, gramMs = 0, cpuMs = 0, audioMs = 0;
        String testo = "", fine = "tempo massimo";
        int peak = 0, nReg = 0;
        java.util.ArrayList<Float> livelli = new java.util.ArrayList<>(100);   // dB di ogni pezzo da 100 ms
        filtri(rec);
        try {
            long t0 = SystemClock.elapsedRealtime();
            if (!vosk.caricato()) {
                vosk.carica(VoceModello.dir(ctx).getPath());
                modMs = SystemClock.elapsedRealtime() - t0;
            }
            t0 = SystemClock.elapsedRealtime();
            vosk.grammatica(grammatica(ctx));
            gramMs = SystemClock.elapsedRealtime() - t0;
            long start = SystemClock.elapsedRealtime();
            int errors = 0;
            while (true) {
                long now = SystemClock.elapsedRealtime();
                if (now - start >= MAX_MS) break;
                int n = rec.read(buf, 0, CHUNK);
                if (n <= 0) {
                    if (++errors > 20) {
                        fine = "errore di lettura " + n;
                        break;
                    }
                    continue;
                }
                audioMs += n * 1000L / RATE;
                long sq = 0;
                for (int i = 0; i < n; i += 2) {   // un campione su due basta per volume e picco
                    int v = buf[i] < 0 ? -buf[i] : buf[i];
                    if (v > peak) peak = v;
                    sq += (long) v * v;
                }
                livelli.add((float) (10 * Math.log10(sq / (n / 2.0) / (32768.0 * 32768.0) + 1e-12)));
                int k = Math.min(n, registro.length - nReg);
                System.arraycopy(buf, 0, registro, nReg, k);
                nReg += k;
                long c0 = SystemClock.currentThreadTimeMillis();
                boolean end = vosk.ascolta(buf, n);
                cpuMs += SystemClock.currentThreadTimeMillis() - c0;
                if (end) {
                    testo = vosk.testo(false);
                    if (!testo.replace("[unk]", "").trim().isEmpty()) {
                        fine = "fine frase";
                        break;
                    }
                    testo = "";
                    if (SystemClock.elapsedRealtime() - start >= VUOTO_MS) {
                        fine = "nessuna parola";
                        break;
                    }
                }
            }
            if (testo.isEmpty() && fine.equals("tempo massimo")) testo = vosk.testo(true);
        } finally {
            rialza(volPrima);
            try { rec.stop(); } catch (Throwable ignored) { }
            rec.release();
        }
        Diag.put("voce.mic", sourceName(used) + " · microfono in " + micMs + " ms"
                + (modMs > 0 ? " · modello caricato in " + modMs + " ms" : " · modello già in memoria")
                + " · grammatica " + gramMs + " ms · audio " + audioMs + " ms, calcolo " + cpuMs + " ms"
                + " · picco " + peak + (peak == 0 ? " (solo zeri: microfono muto?)" : "")
                + " · " + fine + " dopo " + (SystemClock.elapsedRealtime() - at) + " ms"
                + (tried.length() > 0 ? " · scartate: " + tried : ""));
        Diag.put("voce.testo", testo.isEmpty() ? "(niente)" : testo);
        // livelli: fondo = pezzi più bassi, voce = pezzi più alti (dBFS: 0 = massimo)
        String liv = "";
        if (!livelli.isEmpty()) {
            java.util.Collections.sort(livelli);
            float fondo = livelli.get(livelli.size() / 5), voce = livelli.get(livelli.size() * 9 / 10);
            liv = String.format(java.util.Locale.ROOT, "voce %.0f dB, fondo %.0f dB, distacco %.0f dB, picco %.0f dB",
                    voce, fondo, voce - fondo, 20 * Math.log10(Math.max(1, peak) / 32768.0));
            Diag.put("voce.livelli", liv + (voce < -30 ? " · voce debole" : "") + (voce - fondo < 12 ? " · poco distacco dal rumore" : ""));
        }
        Diag.put("voce.parole", vosk.parole.isEmpty() ? "(nessuna)" : vosk.parole);
        VoceRegistra.invia(ctx, registro, nReg, testo, liv + "\nparole: " + vosk.parole + "\nsorgente " + sourceName(used));
        return testo;
    }

    /** Una volta: quali filtri audio di Android ha l'unità (solo letti, non accesi: prima si ascolta l'audio vero). */
    private static void filtri(AudioRecord rec) {
        if (filtriScritti) return;
        filtriScritti = true;
        StringBuilder sb = new StringBuilder();
        try {
            sb.append("guadagno automatico ").append(android.media.audiofx.AutomaticGainControl.isAvailable() ? "sì" : "no");
            sb.append(", riduzione rumore ").append(android.media.audiofx.NoiseSuppressor.isAvailable() ? "sì" : "no");
            sb.append(", cancellazione eco ").append(android.media.audiofx.AcousticEchoCanceler.isAvailable() ? "sì" : "no");
            for (android.media.audiofx.AudioEffect.Descriptor d : android.media.audiofx.AudioEffect.queryEffects())
                if ("Pre Processing".equalsIgnoreCase(d.connectMode) || d.name.toLowerCase(java.util.Locale.ROOT).matches(".*(agc|noise|echo|ns|aec).*"))
                    sb.append(" · ").append(d.name).append(" (").append(d.implementor).append(')');
        } catch (Throwable e) {
            sb.append(" · errore ").append(e);
        }
        Diag.put("voce.filtri", sb.toString());
    }

    /**
     * Grammatica di Vosk: le frasi fisse più «chiama <nome>» per i contatti del telefono collegato (solo le parole che
     * il modello conosce). Si rifà quando cambia il telefono, quando cambia la rubrica (19/12: letta ancora vuota al
     * primo comando, «chiama Piero» diventava «chiama vero» a ogni tentativo) o dopo che il modello è stato liberato.
     */
    private static String grammatica(Context ctx) {
        String tel = String.valueOf(PhoneBook.connectedPhone());
        PhoneBook.ensurePermissions(ctx);
        int numeri = PhoneBook.contactCount(ctx);
        // rubrica ancora vuota col telefono collegato: la si richiede (al massimo una volta al minuto), serve al prossimo comando
        long ora = SystemClock.elapsedRealtime();
        if (numeri == 0 && (rubricaChiesta == 0 || ora - rubricaChiesta > 60_000) && PhoneBook.phoneConnected()) {
            rubricaChiesta = ora;
            PhoneBook.sync(ctx);
        }
        // -1 = rubrica non leggibile in questo momento: si tiene la grammatica che c'è
        if (grammatica != null && tel.equals(grammaticaDi) && (numeri < 0 || numeri == grammaticaNumeri)) return grammatica;
        nomi.clear();
        List<String> detti = new ArrayList<>();
        int saltati = 0;
        try {
            for (PhoneBook.Entry e : PhoneBook.contacts(ctx)) {
                if (detti.size() >= MAX_NOMI) break;
                StringBuilder full = new StringBuilder();
                String primo = null;
                for (String p : PhoneBook.norm(e.name).split("[^a-z]+")) {
                    if (p.length() < 2 || !vosk.conosce(p)) continue;
                    if (primo == null) primo = p;
                    full.append(full.length() == 0 ? "" : " ").append(p);
                }
                if (primo == null) {
                    saltati++;
                    continue;
                }
                String intero = full.toString();
                aggiungi(detti, intero, e);
                if (!intero.equals(primo)) aggiungi(detti, primo, e);   // anche solo il nome
            }
        } catch (Throwable e) {
            Diag.put("voce.contatti", "errore: " + e);
        }
        Diag.put("voce.contatti", detti.size() + " nomi pronunciabili" + (saltati > 0 ? ", " + saltati + " contatti senza parole note" : "")
                + (numeri == 0 ? " · rubrica vuota: si rilegge al prossimo comando" : ""));
        grammaticaDi = tel;
        grammaticaNumeri = numeri;
        return grammatica = VoceComandi.grammatica(detti);
    }

    private static void aggiungi(List<String> detti, String k, PhoneBook.Entry e) {
        List<PhoneBook.Entry> l = nomi.get(k);
        if (l == null) {
            nomi.put(k, l = new ArrayList<>(2));
            detti.add(k);
        }
        l.add(e);
    }

    // ---- comandi (sul thread principale) -----------------------------------------------------

    private static void esegui(Context ctx, String testo) {
        VoceComandi.Cmd c = VoceComandi.capisci(testo);
        String r;
        chiave = null;
        try {
            r = fai(ctx, c);
        } catch (Throwable e) {
            Diag.error("voce.comando", Diag.trace(e));
            r = k("errore", t("Comando non riuscito", "Command failed"));
        }
        if (c.tipo == VoceComandi.NESSUNO)
            r = testo.replace("[unk]", "").trim().isEmpty() ? k("non_sentito", t("Non ho sentito niente", "I heard nothing"))
                    : k("non_capito", t("Non ho capito: «", "Not understood: «")) + testo.replace("[unk]", "…") + "»";
        Diag.put("voce.comando", c + " · " + r + (chiave == null ? "" : " · voce " + chiave));
        avviso(ctx, r);
        // «puoi ripetere?»: finita la domanda il microfono si riapre da solo (una volta, per non girare a vuoto)
        boolean ripeti = "non_capito".equals(chiave) && ripetizioni < RIPETI_MAX;
        ripetizioni = ripeti ? ripetizioni + 1 : 0;
        VoceAudio.parla(ctx, chiave, ripeti ? () -> main.postDelayed(() -> ascolta(ctx, "ripeti dopo «non ho capito»"), 250) : null);
    }

    /**
     * Abbassa la musica mentre si ascolta (il microfono dell'auto sente anche gli altoparlanti). Volume del gruppo
     * «multimedia» dell'auto, come la barra del pannello rapido. Ritorna il volume di prima, -1 se non toccato.
     */
    private static float abbassa() {
        float v = qc == null ? -1 : qc.volume(AudioManager.STREAM_MUSIC);
        if (v <= 0.05f) {
            Diag.put("voce.volume", v < 0 ? "non leggibile: musica non abbassata" : "già basso");
            return -1;
        }
        qc.setVolume(AudioManager.STREAM_MUSIC, v * ABBASSA);
        return v;
    }

    /** Riporta la musica al volume di prima (se nel frattempo nessuno l'ha cambiata). */
    private static void rialza(float prima) {
        if (prima < 0 || qc == null) return;
        float ora = qc.volume(AudioManager.STREAM_MUSIC);
        if (ora >= 0 && Math.abs(ora - prima * ABBASSA) > 0.1f) {
            Diag.put("voce.volume", "cambiato durante l'ascolto: lasciato " + Math.round(ora * 100) + " %");
            return;
        }
        qc.setVolume(AudioManager.STREAM_MUSIC, prima);
        Diag.put("voce.volume", (ABBASSA <= 0 ? "muto" : "abbassato al " + Math.round(ABBASSA * 100) + " %") + " durante l'ascolto, poi " + Math.round(prima * 100) + " %");
    }

    /** Collega i volumi dell'auto in anticipo (per la parola di attivazione: il primo ascolto li trova pronti). */
    static void preparaVolumi(Context ctx) {
        main.post(() -> {
            if (qc == null) qc = new QuickControls(ctx.getApplicationContext());
        });
    }

    /** Segna la risposta da dire e ritorna il testo da mostrare. */
    private static String k(String key, String testo) {
        chiave = key;
        return testo;
    }

    /** Fa il comando e ritorna la frase da mostrare (e in {@link #chiave} quella da dire). */
    private static String fai(Context ctx, VoceComandi.Cmd c) {
        final VehicleClient v = VehicleClient.instance;
        final VehicleClient.State s = v == null ? null : v.last();
        final String noAuto = t("Auto non collegata", "Car not connected");
        switch (c.tipo) {
            case VoceComandi.NESSUNO:
                return "";
            case VoceComandi.ANNULLA:
                return k("annullato", t("Annullato", "Cancelled"));
            case VoceComandi.CLIMA_ON:
            case VoceComandi.CLIMA_OFF:
                if (v == null) return k("auto_no", noAuto);
                v.setHvacPower(c.tipo == VoceComandi.CLIMA_ON);
                return c.tipo == VoceComandi.CLIMA_ON ? k("clima_on", t("Clima acceso", "Climate on")) : k("clima_off", t("Clima spento", "Climate off"));
            case VoceComandi.AC_ON:
            case VoceComandi.AC_OFF: {
                if (v == null) return k("auto_no", noAuto);
                boolean on = c.tipo == VoceComandi.AC_ON;
                if (s.acOn < 0) return k("errore", t("Stato dell'aria condizionata non letto", "A/C state not read"));   // l'interruttore invertirebbe alla cieca
                if (s.acOn != (on ? 1 : 0)) v.toggleAc();
                return on ? k("ac_on", t("Aria condizionata accesa", "A/C on")) : k("ac_off", t("Aria condizionata spenta", "A/C off"));
            }
            case VoceComandi.AUTO:
                if (v == null) return k("auto_no", noAuto);
                if (s.autoOn < 0) return k("errore", t("Stato del clima non letto", "Climate state not read"));
                if (s.autoOn != 1) v.toggleAuto();
                return k("auto", t("Clima automatico", "Automatic climate"));
            case VoceComandi.TEMP:
            case VoceComandi.TEMP_SU:
            case VoceComandi.TEMP_GIU: {
                if (v == null) return k("auto_no", noAuto);
                int g = c.n;
                if (c.tipo != VoceComandi.TEMP) {
                    if (s.acTemp < 0) return k("temp_no", t("Temperatura non letta", "Temperature not read"));
                    g = s.acTemp + (c.tipo == VoceComandi.TEMP_SU ? c.n : -c.n);
                }
                g = Math.max(VehicleClient.TEMP_MIN, Math.min(VehicleClient.TEMP_MAX, g));
                v.setDriverTemp(g);
                return k("temp_" + g, t("Temperatura ", "Temperature ")) + (g == VehicleClient.TEMP_MIN ? "LO" : g == VehicleClient.TEMP_MAX ? "HI" : g + "°");
            }
            case VoceComandi.VENT:
            case VoceComandi.VENT_SU:
            case VoceComandi.VENT_GIU: {
                if (v == null) return k("auto_no", noAuto);
                int l = c.n == VoceComandi.MASSIMO ? s.fanMax : c.n == VoceComandi.MINIMO ? s.fanMin : c.n;
                if (c.tipo != VoceComandi.VENT) {
                    // in automatico (o non letta) il livello vero non si sa: si parte da metà scala
                    int cur = s.fanLevel >= s.fanMin && s.fanLevel <= s.fanMax ? s.fanLevel : (s.fanMin + s.fanMax) / 2;
                    l = cur + (c.tipo == VoceComandi.VENT_SU ? 1 : -1);
                }
                l = Math.max(s.fanMin, Math.min(s.fanMax, l));
                v.setFanLevel(l);
                return k("vent_" + l, t("Ventola ", "Fan ")) + l;
            }
            case VoceComandi.SBRINA_ON:
            case VoceComandi.SBRINA_OFF: {
                if (v == null) return k("auto_no", noAuto);
                boolean on = c.tipo == VoceComandi.SBRINA_ON;
                if (s.defrostOn < 0) return k("errore", t("Stato dello sbrinamento non letto", "Defrost state not read"));
                if (s.defrostOn != (on ? 1 : 0)) v.toggleFrontDefrost();
                return on ? k("sbrina_on", t("Sbrinamento acceso", "Defrost on")) : k("sbrina_off", t("Sbrinamento spento", "Defrost off"));
            }
            case VoceComandi.SEDILE: {
                if (v == null) return k("auto_no", noAuto);
                boolean ok = false;
                for (int lato = 0; lato < 2; lato++) {
                    if (c.lato != VoceComandi.ENTRAMBI && c.lato != lato) continue;
                    boolean guida = lato == VoceComandi.GUIDA;
                    int cur = v.seatShown(guida);
                    if (cur < 0) continue;
                    ok = true;
                    if (c.n == 0) v.seatOff(guida);
                    else for (int i = (c.n - cur + 4) % 4; i > 0; i--) v.stepSeat(guida);   // ogni passo sale di un livello
                }
                if (!ok) return k("sedile_no", t("Sedile riscaldato non disponibile", "Heated seat not available"));
                String quale = c.lato == VoceComandi.ENTRAMBI ? t("Sedili", "Seats") : c.lato == VoceComandi.GUIDA
                        ? t("Sedile guida", "Driver seat") : t("Sedile passeggero", "Passenger seat");
                chiave = "sedile_" + (c.lato == VoceComandi.ENTRAMBI ? "e" : c.lato == VoceComandi.GUIDA ? "g" : "p") + "_" + c.n;
                return quale + (c.n == 0 ? t(": spento", ": off") : t(": livello ", ": level ") + c.n);
            }
            case VoceComandi.VOLANTE_ON:
            case VoceComandi.VOLANTE_OFF: {
                if (v == null) return k("auto_no", noAuto);
                boolean on = c.tipo == VoceComandi.VOLANTE_ON;
                int cur = v.wheelShown();
                if (cur < 0) return k("volante_no", t("Volante riscaldato non disponibile", "Heated wheel not available"));
                if ((cur > 0) != on) v.toggleWheelHeat();
                return on ? k("volante_on", t("Volante riscaldato acceso", "Heated wheel on")) : k("volante_off", t("Volante riscaldato spento", "Heated wheel off"));
            }
            case VoceComandi.VOL_SU:
            case VoceComandi.VOL_GIU:
            case VoceComandi.MUTO:
            case VoceComandi.AUDIO: {
                float now = qc == null ? -1 : qc.volume(AudioManager.STREAM_MUSIC);
                if (now < 0) return k("vol_no", t("Volume non disponibile", "Volume not available"));
                float to;
                if (c.tipo == VoceComandi.MUTO) {
                    if (now > 0) volumePrima = now;
                    to = 0;
                } else if (c.tipo == VoceComandi.AUDIO) {
                    to = volumePrima > 0 ? volumePrima : 0.3f;
                } else {
                    to = Math.max(0, Math.min(1, now + (c.tipo == VoceComandi.VOL_SU ? PASSO_VOLUME : -PASSO_VOLUME)));
                }
                qc.setVolume(AudioManager.STREAM_MUSIC, to);
                chiave = c.tipo == VoceComandi.MUTO ? "muto" : c.tipo == VoceComandi.AUDIO ? "audio" : c.tipo == VoceComandi.VOL_SU ? "vol_su" : "vol_giu";
                return c.tipo == VoceComandi.MUTO ? t("Audio muto", "Muted") : t("Volume ", "Volume ") + Math.round(to * 100) + " %";
            }
            case VoceComandi.RISPONDI:
            case VoceComandi.RIFIUTA:
            case VoceComandi.CHIUDI: {
                if (PhoneCalls.current().isEmpty()) return k("no_chiamata", t("Nessuna chiamata in corso", "No call in progress"));
                if (c.tipo == VoceComandi.RISPONDI) PhoneCalls.answer();
                else if (c.tipo == VoceComandi.RIFIUTA) PhoneCalls.reject();
                else PhoneCalls.hangup();
                chiave = c.tipo == VoceComandi.RISPONDI ? "rispondo" : c.tipo == VoceComandi.RIFIUTA ? "rifiutata" : "chiusa";
                return c.tipo == VoceComandi.RISPONDI ? t("Rispondo", "Answering") : c.tipo == VoceComandi.RIFIUTA
                        ? t("Chiamata rifiutata", "Call rejected") : t("Chiamata chiusa", "Call ended");
            }
            case VoceComandi.CHIAMA:
            case VoceComandi.RICHIAMA: {
                PhoneBook.Entry e;
                if (c.tipo == VoceComandi.RICHIAMA) {
                    List<PhoneBook.Entry> rec = PhoneBook.recents(ctx, 1);
                    if (rec.isEmpty()) return k("recenti_no", t("Nessuna chiamata recente", "No recent calls"));
                    e = rec.get(0);
                } else {
                    // il nome più lungo che corrisponde a un contatto («chiama mario rossi adesso» → «mario rossi»)
                    List<PhoneBook.Entry> l = null;
                    String[] parti = c.nome.split(" ");
                    for (int n = Math.min(parti.length, 4); n > 0 && l == null; n--)
                        l = nomi.get(android.text.TextUtils.join(" ", java.util.Arrays.copyOf(parti, n)));
                    if (l == null) return k("contatto_no", t("Contatto non trovato: ", "Contact not found: ")) + c.nome;
                    e = l.get(0);
                    String primo = e.name;
                    for (PhoneBook.Entry x : l)
                        if (!x.name.equals(primo)) return k("contatti_piu", t("Più contatti per «", "Several contacts for «")) + c.nome + t("»: di' nome e cognome", "»: say the full name");
                }
                final String numero = e.number;
                chiamata = () -> {
                    chiamata = null;
                    String err = PhoneBook.call(ctx, numero);
                    if (err != null) {
                        avviso(ctx, t("Chiamata non partita: ", "Call not started: ") + err);
                        VoceAudio.parla(ctx, "chiamata_ko");
                    }
                };
                main.postDelayed(chiamata, CHIAMA_MS);
                return k("chiamo", t("Chiamo ", "Calling ")) + e.name + t(" tra 3 secondi · tocca «Voce» per annullare", " in 3 seconds · tap «Voice» to cancel");
            }
            case VoceComandi.AIUTO:
                // chat C 23/11: pagina dei comandi (Impostazioni › Sistema › Comandi vocali); nessuna frase registrata da dire
                VoceGuida.apri(ctx);
                return t("Ecco cosa puoi dire", "Here is what you can say");
            case VoceComandi.FINESTRINI:
                // i comandi dei finestrini esistono nell'auto ma non sono ancora provati: per ora si leggono solo i valori
                Diag.put("voce.finestrini", qc == null ? "non letti" : qc.finestrini());
                return k("finestrini_no", t("Finestrini: non ancora disponibili a voce", "Windows: not available by voice yet"));
            default:
                return "";
        }
    }

    /**
     * Chi tiene il microfono quando il nostro viene rifiutato (start() -38): registrazioni attive viste da AudioManager
     * e ingressi aperti nei dump di audio_policy e audio_flinger (permesso DUMP), con i pid tradotti in nomi di processo.
     * Scrive voce.occupato* nel log; ritorna il nome dell'app che registra, se si capisce, altrimenti null.
     */
    private static String chiOccupa(Context ctx) {
        String nome = null;
        java.util.Map<Integer, String> proc = new java.util.HashMap<>();
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            for (android.app.ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses())
                proc.put(p.pid, p.processName);
        } catch (Throwable ignored) {
        }
        // 1) registrazioni attive (API 24); pacchetto e uid sono nascosti in Android 9: per riflessione
        try {
            android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            StringBuilder sb = new StringBuilder();
            for (android.media.AudioRecordingConfiguration rc : am.getActiveRecordingConfigurations()) {
                String pkg = (String) call(rc, "getClientPackageName");
                Object uid = call(rc, "getClientUid");
                sb.append(sourceName(rc.getClientAudioSource())).append(" sessione ").append(rc.getClientAudioSessionId());
                if (pkg != null) sb.append(" · ").append(pkg);
                if (uid != null) sb.append(" · uid ").append(uid);
                android.media.AudioDeviceInfo d = rc.getAudioDevice();
                if (d != null) sb.append(" · ingresso ").append(d.getType()).append(" ").append(d.getProductName());
                sb.append("; ");
                if (nome == null && pkg != null && !pkg.equals(ctx.getPackageName())) nome = pkg;
            }
            Diag.put("voce.occupato", sb.length() == 0 ? "nessuna registrazione attiva visibile" : sb.toString());
        } catch (Throwable e) {
            Diag.put("voce.occupato", "non leggibile: " + e);
        }
        // 2) dump dei servizi audio: righe che parlano di ingressi e registrazioni
        for (String svc : new String[]{"media.audio_policy", "media.audio_flinger"}) {
            String d = dumpService(svc);
            if (d == null) {
                Diag.put("voce.occupato." + svc, "dump non disponibile");
                continue;
            }
            StringBuilder sb = new StringBuilder();
            boolean in = false;
            for (String line : d.split("\n")) {
                String l = line.trim();
                String low = l.toLowerCase(java.util.Locale.ROOT);
                if (low.startsWith("input") || low.contains("inputs dump") || low.contains("audiorecord") || low.contains("record")) in = true;
                else if (low.startsWith("output") || low.contains("outputs dump") || low.startsWith("effect")) in = false;
                if (!in || l.isEmpty()) continue;
                sb.append(l);
                // pid → processo
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b(\\d{3,6})\\b").matcher(l);
                while (m.find()) {
                    String pn = proc.get(Integer.parseInt(m.group(1)));
                    if (pn != null) {
                        sb.append(" [").append(m.group(1)).append("=").append(pn).append("]");
                        if (nome == null && !pn.startsWith(ctx.getPackageName())) nome = pn;
                    }
                }
                sb.append(" | ");
                if (sb.length() > 3000) break;
            }
            Diag.put("voce.occupato." + svc, sb.length() == 0 ? "nessuna riga sugli ingressi" : sb.toString());
        }
        if (nome != null) Diag.put("voce.occupato.da", nome);
        return nome;
    }

    private static Object call(Object o, String method) {
        try {
            java.lang.reflect.Method m = o.getClass().getDeclaredMethod(method);
            m.setAccessible(true);
            return m.invoke(o);
        } catch (Throwable e) {
            return null;
        }
    }

    /** testo del dump di un servizio di sistema (permesso DUMP), null se non si può */
    private static String dumpService(String service) {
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
            String txt = sb.toString();
            return txt.contains("Permission Denial") ? null : txt;
        } catch (Throwable e) {
            return null;
        } finally {
            if (pipe != null) for (android.os.ParcelFileDescriptor p : pipe)
                if (p != null) try { p.close(); } catch (Throwable ignored) { }
        }
    }

    private static String sourceName(int s) {
        switch (s) {
            case MediaRecorder.AudioSource.VOICE_RECOGNITION: return "VOICE_RECOGNITION";
            case MediaRecorder.AudioSource.MIC: return "MIC";
            case MediaRecorder.AudioSource.VOICE_COMMUNICATION: return "VOICE_COMMUNICATION";
            default: return "sorgente " + s;
        }
    }

    private static String t(String it, String en) {
        return com.mg4.launcher.L.it() ? it : en;
    }

    private static void avviso(Context ctx, String text) {
        main.post(() -> {
            try {
                Toast.makeText(ctx, text, Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {
            }
        });
    }
}
