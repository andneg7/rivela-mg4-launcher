#!/usr/bin/env python3
"""Taglia la coda delle risposte registrate (app/assets/voce/*.ogg): dopo l'ultima parola Chatterbox lascia a volte
1-3 s di silenzio sporco o borbottio. Trova la fine dell'ultima parola con Vosk (tempi delle parole), la allunga finché
la voce continua davvero (energia alta, al massimo 0,35 s), chiude con 80 ms di dissolvenza e 60 ms di silenzio.
Controllo: la frase tagliata deve essere capita da Vosk almeno quanto quella intera, altrimenti il file resta com'era.
Uso: python3 tools/voce/taglia-code.py <modello vosk> app/assets/voce"""
import difflib, glob, importlib.util, json, os, subprocess, sys
import numpy as np, vosk

MOD, DIR = sys.argv[1:3]
spec = importlib.util.spec_from_file_location("g", os.path.join(os.path.dirname(__file__), "genera-voce.py"))
g = importlib.util.module_from_spec(spec); spec.loader.exec_module(g)
vosk.SetLogLevel(-1)
m = vosk.Model(MOD)
SR = 24000

def leggi(f, sr):
    return np.frombuffer(subprocess.run(["ffmpeg", "-loglevel", "error", "-i", f, "-ar", str(sr), "-ac", "1", "-f", "s16le", "-"],
                                        capture_output=True, check=True).stdout, dtype=np.int16).astype(np.float32)

def ascolta(a24):
    a16 = np.interp(np.linspace(0, len(a24) - 1, int(len(a24) * 16000 / SR)), np.arange(len(a24)), a24)
    r = vosk.KaldiRecognizer(m, 16000); r.SetWords(True)
    r.AcceptWaveform(np.clip(a16, -32768, 32767).astype(np.int16).tobytes())
    return json.loads(r.FinalResult())

def sim(chiave, testo):
    return difflib.SequenceMatcher(None, g.norm(g.FRASI[chiave]), g.norm(testo)).ratio()

tot_prima = tot_dopo = 0
for f in sorted(glob.glob(os.path.join(DIR, "*.ogg"))):
    k = os.path.basename(f)[:-4]
    a = leggi(f, SR)
    j = ascolta(a)
    ws = j.get("result", [])
    s0 = sim(k, j.get("text", ""))
    tot_prima += len(a) / SR
    if not ws:
        tot_dopo += len(a) / SR; print("%-20s nessuna parola: lasciato" % k); continue
    fine = int((ws[-1]["end"] + 0.12) * SR)
    # la voce continua? finestre da 20 ms sopra il livello della frase meno 22 dB
    fr = int(0.02 * SR)
    rms = lambda x: np.sqrt((x ** 2).mean() + 1e-9)
    soglia = rms(a[:fine]) * 10 ** (-22 / 20)
    lim = min(len(a), fine + int(0.35 * SR))
    while fine + fr <= lim and rms(a[fine:fine + fr]) > soglia:
        fine += fr
    fine = min(fine, len(a))
    b = a[:fine].copy()
    n = min(int(0.08 * SR), len(b))
    b[-n:] *= np.linspace(1, 0, n)
    b = np.concatenate([b, np.zeros(int(0.06 * SR))])
    s1 = sim(k, ascolta(b).get("text", ""))
    if s1 + 0.02 < s0:
        tot_dopo += len(a) / SR; print("%-20s il taglio peggiora (%.2f → %.2f): lasciato" % (k, s0, s1)); continue
    tmp = f + ".wav"
    import wave
    with wave.open(tmp, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR); w.writeframes(np.clip(b, -32768, 32767).astype(np.int16).tobytes())
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", tmp, "-c:a", "libvorbis", "-q:a", "4", f], check=True)
    os.remove(tmp)
    tot_dopo += len(b) / SR
    print("%-20s %.2f → %.2f s  capita %.2f → %.2f" % (k, len(a) / SR, len(b) / SR, s0, s1))
print("totale %.1f → %.1f s" % (tot_prima, tot_dopo))
