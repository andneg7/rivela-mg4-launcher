#!/usr/bin/env python3
"""Registra le risposte dell'assistente vocale (voce «B», scelta dall'utente il 14/11/2026) in app/assets/voce/<chiave>.ogg.

Voce: Chatterbox multilingue (Resemble AI, MIT), lingua italiana, guidato da 3 frasi vere della raccolta CC0 «paola»
(OHF-Voice/voice-datasets, it_IT-paola.zip: 4000000001-3.wav). Ogni frase viene riascoltata con Vosk (modello completo,
parlato libero): se le parole non tornano si rifà con un altro seme. Poi silenzi tagliati, volume uniforme, Ogg Vorbis
24 kHz mono (Android 9 legge Ogg Vorbis; Ogg Opus solo da Android 10).

Uso (serve molta CPU: ~25 s a frase):
  python -m venv cb && cb/bin/pip install torch torchaudio chatterbox-tts vosk "setuptools<81"   (torch CPU)
  cb/bin/python tools/voce/genera-voce.py <ref_it.wav> <modello vosk> app/assets/voce [chiave …]
Senza chiavi registra solo quelle che mancano.
"""
import difflib, json, os, re, subprocess, sys, tempfile

NUMERI = ["zero", "uno", "due", "tre", "quattro", "cinque", "sei", "sette", "otto", "nove", "dieci", "undici", "dodici",
          "tredici", "quattordici", "quindici", "sedici", "diciassette", "diciotto", "diciannove", "venti", "ventuno",
          "ventidue", "ventitré", "ventiquattro", "venticinque", "ventisei", "ventisette", "ventotto", "ventinove",
          "trenta", "trentuno", "trentadue", "trentatré"]

FRASI = {
    "annullato": "Va bene, annullato.",
    "non_capito": "Non ho capito, puoi ripetere?",
    "non_sentito": "Non ho sentito niente.",
    "auto_no": "L'auto non risponde.",
    "errore": "Non ci sono riuscita.",
    "mic_no": "Il microfono non è disponibile.",
    "clima_on": "Accendo il clima.",
    "clima_off": "Spengo il clima.",
    "ac_on": "Aria condizionata accesa.",
    "ac_off": "Aria condizionata spenta.",
    "auto": "Clima in automatico.",
    "temp_17": "Temperatura al minimo.",
    "temp_33": "Temperatura al massimo.",
    "temp_no": "Non riesco a leggere la temperatura.",
    "sbrina_on": "Sbrinamento acceso.",
    "sbrina_off": "Sbrinamento spento.",
    "sedile_no": "Il riscaldamento dei sedili non è disponibile.",
    "volante_on": "Volante riscaldato acceso.",
    "volante_off": "Volante riscaldato spento.",
    "volante_no": "Il volante riscaldato non è disponibile.",
    "vol_su": "Alzo il volume.",
    "vol_giu": "Abbasso il volume.",
    "muto": "Audio disattivato.",
    "audio": "Audio riattivato.",
    "vol_no": "Non riesco a cambiare il volume.",
    "rispondo": "Rispondo.",
    "rifiutata": "Chiamata rifiutata.",
    "chiusa": "Chiamata chiusa.",
    "no_chiamata": "Non c'è nessuna chiamata in corso.",
    "chiamo": "Avvio la chiamata.",
    "chiamata_annullata": "Chiamata annullata.",
    "chiamata_ko": "La chiamata non è partita.",
    "contatto_no": "Non trovo questo contatto.",
    "contatti_piu": "Ci sono più contatti con questo nome. Dimmi anche il cognome.",
    "recenti_no": "Non ci sono chiamate recenti.",
    "finestrini_no": "Il comando dei finestrini non è ancora disponibile.",
    "modello_scarico": "Sto preparando la voce, ci vuole un minuto.",
    "modello_pronto": "Sono pronta, tocca di nuovo voce.",
    "modello_ko": "Non riesco a preparare la voce. Controlla la rete.",
}
for g in range(18, 33):
    FRASI["temp_%d" % g] = "Temperatura a %s gradi." % NUMERI[g]
for l in range(1, 12):
    FRASI["vent_%d" % l] = "Ventola a %s." % NUMERI[l]
for k, nome in (("g", "Sedile del guidatore"), ("p", "Sedile del passeggero"), ("e", "Sedili")):
    FRASI["sedile_%s_0" % k] = nome + (" spenti." if k == "e" else " spento.")
    for l in range(1, 4):
        FRASI["sedile_%s_%d" % (k, l)] = "%s al livello %s." % (nome, NUMERI[l])


def norm(s):
    s = s.lower().replace("'", " ").replace("é", "e").replace("è", "e").replace("à", "a").replace("ù", "u").replace("ò", "o").replace("ì", "i")
    return " ".join(re.findall(r"[a-z]+", s))


def main():
    ref, vmodel, out = sys.argv[1:4]
    chiavi = sys.argv[4:] or [k for k in FRASI if not os.path.exists(os.path.join(out, k + ".ogg"))]
    os.makedirs(out, exist_ok=True)
    import torch, torchaudio, vosk
    from chatterbox.mtl_tts import ChatterboxMultilingualTTS
    vosk.SetLogLevel(-1)
    asr = vosk.Model(vmodel)
    tts = ChatterboxMultilingualTTS.from_pretrained(device="cpu")
    for n, k in enumerate(chiavi):
        testo, best = FRASI[k], None
        for seme in (7, 11, 23):
            torch.manual_seed(seme)
            w = tts.generate(testo, language_id="it", audio_prompt_path=ref, exaggeration=0.4, cfg_weight=0.5)
            tmp = tempfile.mktemp(suffix=".wav")
            torchaudio.save(tmp, w, tts.sr)
            pcm = subprocess.run(["ffmpeg", "-loglevel", "error", "-i", tmp, "-ar", "16000", "-ac", "1", "-f", "s16le", "-"],
                                 capture_output=True, check=True).stdout
            r = vosk.KaldiRecognizer(asr, 16000)
            r.AcceptWaveform(pcm)
            sentito = json.loads(r.FinalResult())["text"]
            sim = difflib.SequenceMatcher(None, norm(testo), norm(sentito)).ratio()
            if best is None or sim > best[0]:
                best = (sim, tmp, sentito, seme)
            if sim >= 0.9:
                break
        sim, tmp, sentito, seme = best
        dst = os.path.join(out, k + ".ogg")
        # silenzi tagliati all'inizio e alla fine, volume uniforme, Vorbis 24 kHz mono
        subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", tmp, "-af",
                        "silenceremove=start_periods=1:start_threshold=-45dB,areverse,"
                        "silenceremove=start_periods=1:start_threshold=-45dB,areverse,"
                        "loudnorm=I=-16:TP=-1.5:LRA=7,apad=pad_dur=0.08",
                        "-ar", "24000", "-ac", "1", "-c:a", "libvorbis", "-q:a", "3", dst], check=True)
        print("%2d/%d %-16s %.2f seme %d  «%s» → «%s»" % (n + 1, len(chiavi), k, sim, seme, testo, sentito), flush=True)


if __name__ == "__main__":
    main()
