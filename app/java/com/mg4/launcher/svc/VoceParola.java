package com.mg4.launcher.svc;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * Assistente vocale: parola di attivazione «Ciao MG» (impostazione Sistema › «Ciao MG», di serie spenta).
 * Versione leggera: il microfono resta aperto ma per ogni pezzo da 100 ms si fa solo un conto del volume (un campione
 * su quattro). Vosk lavora solo quando arriva qualcosa che somiglia a una voce (sopra il rumore di fondo per 200 ms),
 * con una grammatica piccola: «ciao emme gi» più parole «esca» che assorbono le frasi simili («ciao Gigi», «ciao
 * Maggie»…). Prova sul PC del 14/11: 22 su 24 presi (le due mancate con molto rumore), 0 falsi su 160 frasi.
 * In pausa (microfono chiuso) a schermo spento, durante le telefonate e mentre si ascolta un comando.
 * In pausa anche con Android Auto o CarPlay in primo piano (app com.allgo.*) e mentre parte l'assistente del telefono
 * (avviso com.allgo.action.ProjectionVRStarted/Stopped), come l'assistente vocale di serie: il canale hotword da solo
 * sull'MG4 non cede il microfono (log del 15/11, 1.0.1.147: l'icona del microfono di Android Auto si chiudeva dopo 1 s).
 * Dal 01/12 in pausa per tutta la sessione del telefono collegato (MG4Link o Android Auto, avviso «sessione avviata»
 * di AaNav), anche con la sua schermata dietro: MG4Link non manda ProjectionVRStarted e Gemini restava senza microfono.
 * In pausa anche con un'app video davanti (VideoGuard: SmartTube, Netflix, Prime), e il modello di Vosk si libera
 * subito: con il modello in memoria Rivela pesa ~220–260 MB invece di ~65 e Vosk lavora sull'audio del video (fino al
 * 10 % di un core, log del 17/11, richiesta della chat D). Il tocco su «Voce» e il tasto voce restano attivi.
 * Canale: si apre con AudioSource.HOTWORD (1999, nascosto; permesso CAPTURE_AUDIO_HOTWORD della firma platform), il
 * canale degli assistenti che aspettano una parola: Android 9 lo toglie a noi quando un'altra app apre il microfono
 * (Android Auto, CarPlay, messaggi vocali…). Ce ne accorgiamo da read() con errore o da solo silenzio: si chiude e si
 * riprova dopo qualche secondo. Se HOTWORD non si apre, si usa VOICE_RECOGNITION (che invece tiene il microfono).
 * Nel log ogni minuto «voce.parola»: stato, pezzi passati a Vosk, processore usato e memoria.
 */
public final class VoceParola {
    private static final String PREF = "voceParola";
    private static final int RATE = 16000, CHUNK = RATE / 10;
    /** quanto audio si tiene prima che la voce venga riconosciuta come tale (la parola è già iniziata) */
    private static final int RING = 10;
    /** un pezzo di voce si ascolta al massimo per questo tempo */
    private static final int SEGMENTO_MS = 2000;
    /** canale hotword (MediaRecorder.AudioSource.HOTWORD, nascosto in Android 9) */
    private static final int HOTWORD = 1999;
    /** tanti pezzi di soli zeri di fila = microfono tolto da un'altra app (sul canale hotword) */
    private static final int ZERI_MAX = 30;
    /** dopo che ci hanno tolto il microfono si riprova dopo questo tempo */
    private static final long RIPROVA_MS = 4000;

    private static final String[] ESCHE = ("ciao emma emilia emanuele emiliano maggie gigi giggi gino gina gianni giulia "
            + "giorgio giovanni marco mario maria mamma amore ragazzi tutti bella bello mia mio come stai sono le e mezza nove "
            + "dieci ore che giorno oggi domani sera ci vediamo dopo grazie prego no va bene allora ma mi ti si gli ehi ok "
            + "emme gi mg gemma gemelli mega magi maggio mezzi messi mici amici amica anche ancora andiamo arriva casa chiama "
            + "chiamami dove quando quanto tempo pioggia piove strada traffico radio musica canzone volume un una il lo la i "
            + "del della di da in con per tra fra non meno poi qui fatto fare dire detto vado vai viene vieni ecco eccomi "
            + "pronto pronti senti scusa basta").split(" ");
    private static final String GRAMMATICA;

    static {
        StringBuilder sb = new StringBuilder("[\"ciao emme gi\",\"ciao emmegi\"");
        for (String e : ESCHE) sb.append(",\"").append(e).append('"');
        GRAMMATICA = sb.append(",\"[unk]\"]").toString();
    }

    private static volatile boolean attiva;
    private static volatile boolean micAperto;
    /** sessione audio del microfono di «Ciao MG» quando è aperto, altrimenti 0 (per {@link VoceTasto}: non è un'altra app) */
    static volatile int sessione;
    /** canale in uso: HOTWORD o VOICE_RECOGNITION; -1 se non ancora aperto */
    private static int canale = -1;
    /** false dopo il primo rifiuto di HOTWORD: da lì in poi solo VOICE_RECOGNITION (fino al riavvio) */
    private static boolean hotwordOk = true;
    private static int tolto;
    private static Thread thread;
    /** assistente del telefono (Android Auto/CarPlay) in corso, dall'avviso di allgo; 0 = no */
    private static volatile long vrDal;
    /** l'avviso «finito» può mancare: dopo questo tempo la pausa per l'assistente del telefono scade da sola */
    private static final long VR_MAX_MS = 90_000;
    private static android.content.BroadcastReceiver vrRicevitore;
    /** app in primo piano: si chiede al sistema al massimo ogni {@link #TOP_MS} */
    private static final long TOP_MS = 500;
    private static long topAt;
    private static boolean topProiezione, topVideo, top360;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private VoceParola() {}

    public static boolean on(Context c) {
        // prima dello sblocco le impostazioni non si leggono (crash): «Ciao MG» risulta spento
        if (!StartGuard.unlocked(c)) return false;
        return c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getBoolean(PREF, false);
    }

    /** Dall'interruttore delle impostazioni. Accendendola, prepara anche il modello se manca. */
    public static void setOn(Context c, boolean on) {
        Context ctx = c.getApplicationContext();
        ctx.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().putBoolean(PREF, on).apply();
        if (on && VoceVosk.presente()) Voce.preparaModello(ctx);
        aggiorna(ctx);
    }

    /** Riga sotto l'interruttore. */
    public static String stato(boolean it) {
        if (!VoceVosk.presente()) return it ? "Riconoscimento non incluso in questa versione" : "Recognition not included in this build";
        return it ? "Di' «Ciao MG» e poi il comando. Il microfono resta in ascolto (in pausa a schermo spento e in chiamata)"
                : "Say «Ciao MG» and then the command. The microphone keeps listening (paused with screen off and during calls)";
    }

    /** All'avvio (servizio di accessibilità) e quando cambia l'interruttore: avvia o ferma l'ascolto. */
    public static synchronized void aggiorna(Context c) {
        Context ctx = c.getApplicationContext();
        if (StartGuard.unlocked(ctx)) VoceTasto.prepara(ctx);   // chat C 23/11: tasto voce breve/lunga, anche con «Ciao MG» spento
        boolean want = on(ctx) && VoceVosk.presente();
        if (want && thread == null) {
            attiva = true;
            thread = new Thread(() -> {
                boolean errore = false;
                try {
                    giro(ctx);
                } catch (Throwable e) {
                    errore = true;
                    Diag.error("voce.parola", Diag.trace(e));
                } finally {
                    micAperto = false;
                    sessione = 0;
                    synchronized (VoceParola.class) {
                        thread = null;
                        // riacceso mentre il giro si stava fermando: riparte (prima restava spento).
                        // 1.0.1.146 (chat A): non dopo un errore, se no un giro che si rompe subito ripartirebbe senza fine
                        if (attiva && !errore) aggiorna(ctx);
                        else if (errore) attiva = false;
                    }
                }
            }, "voce-parola");
            thread.start();
            ascoltaAvvisiProiezione(ctx);
            Voce.preparaVolumi(ctx);
            Diag.put("voce.parola", "accesa");
            Diag.put("voce.parola.permesso", "CAPTURE_AUDIO_HOTWORD " + (ctx.checkSelfPermission("android.permission.CAPTURE_AUDIO_HOTWORD")
                    == android.content.pm.PackageManager.PERMISSION_GRANTED ? "concesso" : "non concesso"));
        } else if (want) {
            // spento e riacceso entro un secondo: il giro non è ancora finito, basta dirgli di continuare
            if (!attiva) Diag.put("voce.parola", "riaccesa");
            attiva = true;
        } else if (thread != null) {
            attiva = false;
            Diag.put("voce.parola", "spenta");
        }
    }

    /** Avvisi di allgo quando parte e finisce l'assistente del telefono (Siri / Google) in CarPlay o Android Auto. */
    private static void ascoltaAvvisiProiezione(Context ctx) {
        if (vrRicevitore != null) return;
        vrRicevitore = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context c, android.content.Intent i) {
                boolean start = "com.allgo.action.ProjectionVRStarted".equals(i.getAction());
                vrDal = start ? SystemClock.elapsedRealtime() : 0;
                Diag.put("voce.parola.proiezione", (start ? "assistente del telefono partito" : "assistente del telefono finito")
                        + (micAperto ? " (microfono nostro ancora aperto: lo chiudo)" : ""));
            }
        };
        android.content.IntentFilter f = new android.content.IntentFilter();
        f.addAction("com.allgo.action.ProjectionVRStarted");
        f.addAction("com.allgo.action.ProjectionVRStopped");
        try {
            ctx.registerReceiver(vrRicevitore, f);
        } catch (Throwable e) {
            Diag.put("voce.parola.proiezione", "avvisi non ricevibili: " + e);
            vrRicevitore = null;
        }
    }

    /** Pausa per Android Auto / CarPlay: app di allgo in primo piano, o assistente del telefono in corso. */
    private static String proiezione(Context ctx, long now) {
        if (vrDal != 0) {
            if (now - vrDal < VR_MAX_MS) return "assistente del telefono";
            vrDal = 0;
        }
        // 01/12 (log 20:29): con la schermata di MG4Link dietro, Gemini non apriva il microfono (AudioRecord start -38)
        // perché il canale hotword non lo cede e MG4Link non manda ProjectionVRStarted: pausa per tutta la sessione.
        if (AaNav.sessionActive()) return "telefono collegato in proiezione";
        if (now - topAt >= TOP_MS) {
            topAt = now;
            String top = StartGuard.topPackage(ctx);
            topProiezione = top != null && top.startsWith("com.allgo.");
            boolean video = VideoGuard.isVideoApp(top);
            if (video && !topVideo) Voce.liberaOra("per il video (" + top + ")");   // memoria al video
            topVideo = video;
            // Chat B 02/12/2026: Rivela 360 ha la precedenza su tutto (anche in R, perché si apre da sola):
            // microfono chiuso, nessun caricamento del modello e memoria del modello ceduta alla 360
            boolean cam = StartGuard.isCamera360(top);
            if (cam && !top360) Voce.liberaOra("per Rivela 360 (" + top + ")");
            top360 = cam;
        }
        if (top360) return "Rivela 360 in primo piano";
        return topProiezione ? "Android Auto o CarPlay in primo piano" : topVideo ? "app video in primo piano" : null;
    }

    /** Per l'ascolto dei comandi: aspetta (al massimo 600 ms) che la parola di attivazione chiuda il microfono. */
    static void aspettaMic() {
        long until = SystemClock.elapsedRealtime() + 600;
        while (micAperto && SystemClock.elapsedRealtime() < until) SystemClock.sleep(20);
    }

    // ---- il giro, su un thread suo -----------------------------------------------------------

    private static void giro(Context ctx) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT);
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        short[][] ring = new short[RING][CHUNK];
        int[] ringN = new int[RING];
        int head = 0, filled = 0, voiced = 0, zeri = 0;
        float floor = 300;
        AudioRecord rec = null;
        String pausa = null, pausaScritta = "";
        long nextFail = 0;
        // statistiche del minuto
        long minStart = SystemClock.elapsedRealtime(), cpu0 = SystemClock.currentThreadTimeMillis();
        int segmenti = 0, prese = 0, pezzi = 0;
        long voskMs = 0;

        while (attiva) {
            long now = SystemClock.elapsedRealtime();
            if (now - minStart >= 60_000) {
                long cpu = SystemClock.currentThreadTimeMillis() - cpu0;
                android.os.Debug.MemoryInfo mi = new android.os.Debug.MemoryInfo();
                android.os.Debug.getMemoryInfo(mi);
                Diag.put("voce.parola.minuto", (pausa == null ? "in ascolto" : "in pausa (" + pausa + ")")
                        + " · audio " + pezzi / 10 + " s, a Vosk " + segmenti + " pezzi (" + voskMs + " ms), «Ciao MG» " + prese
                        + " · processore " + cpu + " ms = " + String.format(java.util.Locale.ROOT, "%.1f", cpu / 600f) + " % di un core"
                        + " · rumore di fondo " + (int) floor + " · modello " + (Voce.vosk().caricato() ? "in memoria" : "libero")
                        + " · memoria di Rivela " + mi.getTotalPss() / 1024 + " MB"
                        + " · canale " + nomeCanale() + (tolto > 0 ? " · microfono ceduto " + tolto + " volte" : ""));
                minStart = now;
                cpu0 = SystemClock.currentThreadTimeMillis();
                segmenti = prese = pezzi = tolto = 0;
                voskMs = 0;
            }
            // pausa: microfono chiuso
            pausa = !pm.isInteractive() ? "schermo spento" : !PhoneCalls.current().isEmpty() ? "telefonata"
                    : Voce.micRichiesto ? "comando" : !VoceModello.pronto(ctx) ? "modello assente" : proiezione(ctx, now);
            if (pausa != null || now < nextFail) {
                if (rec != null) {
                    rec = chiudi(rec);
                    filled = voiced = zeri = 0;
                }
                String p = pausa == null ? "microfono occupato" : pausa;
                if (!p.equals(pausaScritta)) Diag.put("voce.parola", "in pausa: " + p);
                pausaScritta = p;
                SystemClock.sleep(pausa == null ? 1000 : pausa.equals("comando") ? 50 : pausa.equals("schermo spento") ? 1000 : 300);
                continue;
            }
            if (rec == null) {
                rec = apri();
                if (rec == null) {
                    nextFail = now + RIPROVA_MS;   // occupato da un'altra app: si riprova
                    continue;
                }
                if (!pausaScritta.isEmpty()) Diag.put("voce.parola", "in ascolto");
                pausaScritta = "";
            }
            short[] buf = ring[head];
            int n = rec.read(buf, 0, CHUNK);
            if (n <= 0) {   // sul canale hotword: un'altra app ha preso il microfono
                Diag.put("voce.parola", "microfono ceduto (read " + n + ", canale " + nomeCanale() + "): riprovo tra "
                        + RIPROVA_MS / 1000 + " s");
                tolto++;
                rec = chiudi(rec);
                filled = voiced = zeri = 0;
                nextFail = now + RIPROVA_MS;
                continue;
            }
            pezzi++;
            ringN[head] = n;
            head = (head + 1) % RING;
            if (filled < RING) filled++;
            // volume medio (un campione su quattro) e rumore di fondo: scende subito, sale piano
            long sum = 0;
            for (int i = 0; i < n; i += 4) sum += buf[i] < 0 ? -buf[i] : buf[i];
            float lvl = sum * 4f / n;
            // solo zeri per 3 s: il sistema ci manda silenzio perché il microfono l'ha preso un'altra app
            zeri = sum == 0 ? zeri + 1 : 0;
            if (zeri >= ZERI_MAX) {
                Diag.put("voce.parola", "solo silenzio per " + ZERI_MAX / 10 + " s (canale " + nomeCanale()
                        + "): microfono ceduto, riprovo tra " + RIPROVA_MS / 1000 + " s");
                tolto++;
                rec = chiudi(rec);
                filled = voiced = zeri = 0;
                nextFail = now + RIPROVA_MS;
                continue;
            }
            floor = lvl < floor ? lvl : floor + (lvl - floor) * 0.01f;
            if (floor < 40) floor = 40;
            voiced = lvl > floor * 3.5f && lvl > 300 ? voiced + 1 : 0;
            if (voiced < 2) continue;
            // sembra una voce: la si passa a Vosk, partendo dall'audio di poco prima
            voiced = 0;
            segmenti++;
            long c0 = SystemClock.currentThreadTimeMillis();
            String testo = segmento(ctx, rec, ring, ringN, head, filled);
            voskMs += SystemClock.currentThreadTimeMillis() - c0;
            filled = 0;
            if (testo == null) {
                // Vosk non va (modello rovinato o memoria): si riprova tra 30 s, non a ogni voce
                rec = chiudi(rec);
                nextFail = now + 30_000;
                continue;
            }
            Voce.usato();
            if (testo != null && (testo.contains("ciao emme gi") || testo.contains("ciao emmegi"))) {
                prese++;
                Diag.put("voce.parola", "«Ciao MG» sentito: «" + testo + "»");
                rec = chiudi(rec);
                Voce.micRichiesto = true;   // nessuno riapre il microfono prima del comando
                // il suono d'ascolto lo fa Voce quando il microfono del comando è aperto (uguale per tutti gli avvii)
                main.postDelayed(() -> {
                    Voce.micRichiesto = false;
                    Voce.ascolta(ctx, "Ciao MG");
                }, 180);
                SystemClock.sleep(400);
            }
        }
        if (rec != null) chiudi(rec);
    }

    /** Passa a Vosk l'audio tenuto da parte e poi quello che arriva, fino alla fine della frase. */
    private static String segmento(Context ctx, AudioRecord rec, short[][] ring, int[] ringN, int head, int filled) {
        synchronized (Voce.VOSK) {
            VoceVosk v = Voce.vosk();
            try {
                if (!v.caricato()) {
                    long t0 = SystemClock.elapsedRealtime();
                    v.carica(VoceModello.dir(ctx).getPath());
                    Diag.put("voce.parola.modello", "caricato in " + (SystemClock.elapsedRealtime() - t0) + " ms");
                }
                v.grammatica(GRAMMATICA);
                for (int i = filled; i > 0; i--) {
                    int k = (head - i + RING) % RING;
                    if (v.ascolta(ring[k], ringN[k])) {
                        String t = v.testo(false);
                        if (!t.replace("[unk]", "").trim().isEmpty()) return t;
                    }
                }
                short[] buf = ring[head];   // posto libero del giro: lo si riusa
                long end = SystemClock.elapsedRealtime() + SEGMENTO_MS;
                while (SystemClock.elapsedRealtime() < end && attiva && !Voce.micRichiesto && vrDal == 0) {
                    int n = rec.read(buf, 0, CHUNK);
                    if (n <= 0) break;
                    if (v.ascolta(buf, n)) {
                        String t = v.testo(false);
                        if (!t.replace("[unk]", "").trim().isEmpty()) return t;
                    }
                }
                return v.testo(true);
            } catch (Throwable e) {
                Diag.put("voce.parola", "errore di Vosk: " + VoceVosk.causa(e));
                return null;
            }
        }
    }

    /** Apre il microfono: prima sul canale hotword, poi (se il sistema non lo dà) su VOICE_RECOGNITION. */
    private static AudioRecord apri() {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int size = Math.max(min, RATE * 2 * 8);
        StringBuilder why = new StringBuilder();
        for (int src : hotwordOk ? new int[]{HOTWORD, MediaRecorder.AudioSource.VOICE_RECOGNITION}
                : new int[]{MediaRecorder.AudioSource.VOICE_RECOGNITION}) {
            AudioRecord r = null;
            try {
                r = new AudioRecord(src, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
                if (r.getState() != AudioRecord.STATE_INITIALIZED && size > Math.max(min, RATE * 2 * 3)) {
                    // 1.0.1.145: con 8 s lo spazio audio dell'app può non bastare (Android 9): si riprova con 3 s,
                    // e solo se non va neanche così il canale hotword si considera non disponibile
                    r.release();
                    r = new AudioRecord(src, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE * 2 * 3));
                    if (r.getState() == AudioRecord.STATE_INITIALIZED) why.append(nomeCanale(src)).append(": scorta ridotta a 3 s; ");
                }
                if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                    r.startRecording();
                    if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                        micAperto = true;
                        sessione = r.getAudioSessionId();
                        if (src != canale) Diag.put("voce.parola.canale", nomeCanale(src) + (why.length() > 0 ? " (" + why + ")" : ""));
                        canale = src;
                        return r;
                    }
                    why.append(nomeCanale(src)).append(": non parte; ");
                } else {
                    why.append(nomeCanale(src)).append(": non inizializzato; ");
                    // hotword non inizializzato = permesso o canale non disponibili: non lo si chiede più
                    if (src == HOTWORD) hotwordOk = false;
                }
            } catch (Throwable e) {
                why.append(nomeCanale(src)).append(": ").append(e.getClass().getSimpleName()).append("; ");
                if (src == HOTWORD) hotwordOk = false;
            }
            if (r != null) try { r.release(); } catch (Throwable ignored) { /* già rilasciato */ }
        }
        if (!why.toString().equals(ultimoRifiuto)) Diag.put("voce.parola", "microfono non aperto: " + why + "riprovo tra " + RIPROVA_MS / 1000 + " s");
        ultimoRifiuto = why.toString();
        return null;
    }

    private static String ultimoRifiuto = "";

    private static String nomeCanale() {
        return canale < 0 ? "nessuno" : nomeCanale(canale);
    }

    private static String nomeCanale(int src) {
        return src == HOTWORD ? "HOTWORD" : src == MediaRecorder.AudioSource.VOICE_RECOGNITION ? "VOICE_RECOGNITION" : "sorgente " + src;
    }

    private static AudioRecord chiudi(AudioRecord r) {
        try { r.stop(); } catch (Throwable ignored) { /* già fermo */ }
        try { r.release(); } catch (Throwable ignored) { /* già rilasciato */ }
        micAperto = false;
        sessione = 0;
        return null;
    }

}
