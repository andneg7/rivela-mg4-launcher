#!/usr/bin/env python3
# Simula la parola di attivazione (stesse regole di VoceParola.java): frasi Piper con pause e rumore, conta prese e falsi.
# Uso dalla cartella con modello/ e voci/: python3 tools/voce/simula-parola.py
import io, json, wave, time, numpy as np, vosk, re, sys
from piper import PiperVoice
vosk.SetLogLevel(-1)
m = vosk.Model('modello/vosk-model-small-it-0.22')
src = open('app/java/com/mg4/launcher/svc/VoceParola.java').read()
esche = re.search(r'ESCHE = \((.*?)\)\.split', src, re.S).group(1)
esche = "".join(re.findall(r'"([^"]*)"', esche)).split(" ")
G = json.dumps(["ciao emme gi", "ciao emmegi"] + esche + ["[unk]"], ensure_ascii=False)
v = PiperVoice.load('voci/it_IT-riccardo-x_low.onnx')
def say(t):
    b = io.BytesIO()
    with wave.open(b, 'wb') as w: v.synthesize_wav(t, w)
    b.seek(0)
    with wave.open(b) as w: a = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32); r = w.getframerate()
    n = int(len(a) * 16000 / r); return np.interp(np.linspace(0, len(a) - 1, n), np.arange(len(a)), a) * 0.4
rng = np.random.default_rng(3)
frasi = ["Ciao emme gi", "Che bella giornata oggi", "Ciao Gigi come stai", "Ciao emme gi", "La radio dice che c'è traffico",
         "Ciao a tutti", "Ciao emme gi", "Domani andiamo al mare", "Ciao Maggie", "Ciao emme gi"]
parts = []
for f in frasi:
    parts += [np.zeros(int(16000 * rng.uniform(3, 8))), say(f)]
parts.append(np.zeros(16000 * 4))
a = np.concatenate(parts); a = a + rng.normal(0, 150, len(a))   # rumore dell'abitacolo
pcm = np.clip(a, -32768, 32767).astype(np.int16)
CH = 1600; RING = 10
ring = []; floor = 300; voiced = 0; i = 0; seg = 0; prese = 0; vosk_s = 0
while i + CH <= len(pcm):
    c = pcm[i:i + CH]; i += CH
    ring.append(c); ring = ring[-RING:]
    lvl = np.abs(c[::4].astype(np.int32)).mean()
    floor = lvl if lvl < floor else floor + (lvl - floor) * 0.01
    floor = max(floor, 40)
    voiced = voiced + 1 if (lvl > floor * 3.5 and lvl > 300) else 0
    if voiced < 2: continue
    voiced = 0; seg += 1
    t0 = time.time()
    r = vosk.KaldiRecognizer(m, 16000, G); txt = None
    for c2 in ring:
        if r.AcceptWaveform(c2.tobytes()):
            t = json.loads(r.Result())['text']
            if t.replace('[unk]', '').strip(): txt = t; break
    k = 0
    while txt is None and k < 20 and i + CH <= len(pcm):
        c2 = pcm[i:i + CH]; i += CH; k += 1
        if r.AcceptWaveform(c2.tobytes()):
            t = json.loads(r.Result())['text']
            if t.replace('[unk]', '').strip(): txt = t
    if txt is None: txt = json.loads(r.FinalResult())['text']
    vosk_s += time.time() - t0
    ring = []
    hit = 'ciao emme gi' in txt or 'ciao emmegi' in txt
    prese += hit
    print('%6.1f s  %-30s %s' % (i / 16000, txt, 'PRESO' if hit else ''))
print('audio %.0f s, pezzi a Vosk %d, prese %d (attese 4), tempo Vosk %.1f s' % (len(pcm) / 16000, seg, prese, vosk_s))
