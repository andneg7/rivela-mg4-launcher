#!/usr/bin/env python3
"""Prova sul PC dell'assistente vocale: frasi dette da una voce Piper -> Vosk con la grammatica di VoceComandi ->
VoceComandi.capisci (Java). Stampa cosa non torna, i tempi e la memoria.
Uso: prova.py <cartella modello Vosk> <voce Piper .onnx> <cartella classi Java> [rumore 0..1]"""
import json, os, resource, subprocess, sys, time, wave, io
import numpy as np
import vosk
from piper import PiperVoice

MODELLO, VOCE, CLASSI = sys.argv[1:4]
RUMORE = float(sys.argv[4]) if len(sys.argv) > 4 else 0.0
NOMI = ["mario rossi", "mario", "giulia bianchi", "giulia", "mamma", "paul"]
# (frase detta, comando atteso tipo:n:lato[:nome])
CASI = [
    ("accendi il clima", "1:0:0"), ("spegni il climatizzatore", "2:0:0"), ("accendi l'aria condizionata", "3:0:0"),
    ("spegni l'aria condizionata", "4:0:0"), ("clima automatico", "5:0:0"), ("temperatura a ventidue gradi", "6:22:0"),
    ("metti ventiquattro gradi", "6:24:0"), ("imposta la temperatura a diciannove", "6:19:0"), ("alza la temperatura", "7:1:0"),
    ("abbassa la temperatura", "8:1:0"), ("ho caldo", "8:2:0"), ("ho freddo", "7:2:0"), ("aumenta la ventola", "10:0:0"),
    ("abbassa la ventola", "11:0:0"), ("ventola al massimo", "9:100:0"), ("ventola a tre", "9:3:0"), ("più aria", "10:0:0"),
    ("sbrinamento parabrezza", "12:0:0"), ("spegni lo sbrinamento", "13:0:0"),
    ("accendi il sedile riscaldato", "14:3:0"), ("scalda il sedile del passeggero", "14:3:1"), ("spegni il sedile", "14:0:0"),
    ("sedile guida livello due", "14:2:0"), ("accendi i sedili", "14:3:2"), ("spegni i sedili", "14:0:2"),
    ("sedile passeggero al minimo", "14:1:1"), ("scalda il volante", "15:0:0"), ("spegni il riscaldamento del volante", "16:0:0"),
    ("alza il volume", "17:0:0"), ("abbassa il volume", "18:0:0"), ("più forte", "17:0:0"), ("più piano", "18:0:0"),
    ("muto", "19:0:0"), ("riattiva l'audio", "20:0:0"), ("rispondi", "21:0:0"), ("riaggancia", "22:0:0"),
    ("chiudi la chiamata", "22:0:0"), ("rifiuta la chiamata", "23:0:0"), ("chiama mario rossi", "24:0:0:mario rossi"),
    ("chiama giulia", "24:0:0:giulia"), ("telefona a mamma", "24:0:0:mamma"), ("richiama ultimo numero", "25:0:0"),
    ("chiudi i finestrini", "26:0:0"), ("apri il finestrino", "26:1:0"), ("annulla", "27:0:0"),
    # frasi vere dei log del 14/11 (prima rifiutate)
    ("imposta la temperatura del clima a ventuno gradi", "6:21:0"), ("imposta il clima a ventuno gradi", "6:21:0"),
    ("climatizzatore a ventuno gradi", "6:21:0"), ("fa caldo", "8:2:0"), ("accendi il volante riscaldato", "15:0:0"),
    # frasi fuori lista: non devono diventare comandi
    ("che tempo farà domani a milano", "0:0:0"), ("oggi ho mangiato una pizza buonissima", "0:0:0"),
    ("la partita è finita due a zero", "0:0:0"), ("portami alla stazione centrale", "0:0:0"),
    ("stasera andiamo al cinema con gli amici", "0:0:0"), ("ho visto un film bellissimo ieri sera", "0:0:0"),
    ("il negozio chiude alle sette", "0:0:0"), ("quanto manca all'arrivo", "0:0:0"),
]

def java(*args, inp=None):
    return subprocess.run(["java", "-cp", CLASSI, "ProvaComandi", *args], input=inp, capture_output=True, text=True,
                          encoding="utf-8").stdout

vosk.SetLogLevel(-1)
voce = PiperVoice.load(VOCE)
def parla(testo):
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        voce.synthesize_wav(testo, w)
    buf.seek(0)
    with wave.open(buf) as w:
        rate, a = w.getframerate(), np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32)
    n = int(len(a) * 16000 / rate)                       # ricampiona a 16 kHz
    a = np.interp(np.linspace(0, len(a) - 1, n), np.arange(len(a)), a) * 0.5
    a = np.concatenate([np.zeros(8000), a, np.zeros(16000)])
    if RUMORE > 0:
        a = a + np.random.default_rng(1).normal(0, RUMORE * 3000, len(a))
    return np.clip(a, -32768, 32767).astype(np.int16).tobytes()

rss = lambda: resource.getrusage(resource.RUSAGE_SELF).ru_maxrss // 1024
r0 = rss(); t = time.time(); modello = vosk.Model(MODELLO); t_mod = time.time() - t; r1 = rss()
gram = java("grammatica", *NOMI).strip()
t = time.time(); rec = vosk.KaldiRecognizer(modello, 16000, gram); t_rec = time.time() - t; r2 = rss()
rec.SetWords(True)
testi, conf, audio_s, calc_s = [], [], 0, 0
for frase, _ in CASI:
    pcm = parla(frase); audio_s += len(pcm) / 32000
    t = time.time(); fine = None
    for i in range(0, len(pcm), 3200):
        if rec.AcceptWaveform(pcm[i:i + 3200]) and fine is None:
            fine = json.loads(rec.Result())
    j = fine or json.loads(rec.FinalResult())
    calc_s += time.time() - t
    rec.Reset()
    testi.append(j.get("text", ""))
    c = [x["conf"] for x in j.get("result", [])]
    conf.append(min(c) if c else 0)
capiti = java("capisci", inp="\n".join(testi) + "\n").split("\n")
sbagli = 0
for (frase, atteso), testo, cmd, c in zip(CASI, testi, capiti, conf):
    ok = cmd == atteso
    sbagli += not ok
    print("%s  %-40s -> %-40s %-22s conf %.2f%s" % ("ok " if ok else "NO ", frase, testo, cmd, c, "" if ok else "  (atteso " + atteso + ")"))
print("\n%d casi, %d sbagliati · rumore %.2f" % (len(CASI), sbagli, RUMORE))
print("modello caricato in %.2f s (+%d MB) · grammatica di %d frasi pronta in %.2f s (+%d MB) · memoria totale %d MB"
      % (t_mod, r1 - r0, len(json.loads(gram)), t_rec, r2 - r1, rss()))
print("calcolo: %.1f s per %.1f s di audio = %.2f del tempo reale (PC)" % (calc_s, audio_s, calc_s / audio_s))
sys.exit(1 if sbagli else 0)
