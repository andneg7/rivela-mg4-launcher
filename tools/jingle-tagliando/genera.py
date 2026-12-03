# Genera i jingle di prova per l'avviso del tagliando (suoni sintetizzati da zero, nessun campione preso da altri).
import sys, wave, os
import numpy as np

SR = 44100
OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)

def note(name):
    names = {'C': -9, 'C#': -8, 'D': -7, 'D#': -6, 'E': -5, 'F': -4, 'F#': -3, 'G': -2, 'G#': -1, 'A': 0, 'A#': 1, 'B': 2}
    n, o = name[:-1], int(name[-1])
    return 440.0 * 2 ** ((names[n] + 12 * (o - 4)) / 12)

def voice(f, dur, partials, attack=0.004, trem=0.0):
    """partials: lista di (rapporto, ampiezza, tempo di smorzamento in s)."""
    t = np.arange(int(SR * dur)) / SR
    y = np.zeros_like(t)
    for r, a, tau in partials:
        if f * r > SR / 2.2:
            continue
        y += a * np.sin(2 * np.pi * f * r * t) * np.exp(-t / tau)
    env = np.minimum(1.0, t / attack)
    if trem:
        y *= 1 - 0.25 * (0.5 - 0.5 * np.cos(2 * np.pi * trem * t))
    return y * env

BELL = [(1, 1.0, 0.55), (2.0, 0.35, 0.30), (2.76, 0.22, 0.18), (5.40, 0.08, 0.07)]
MARIMBA = [(1, 1.0, 0.30), (3.93, 0.25, 0.05), (9.2, 0.05, 0.02)]
GLASS = [(1, 1.0, 0.70), (2.0, 0.18, 0.35), (3.0, 0.06, 0.20)]
VIBES = [(1, 1.0, 0.90), (4.0, 0.20, 0.25), (10.0, 0.04, 0.06)]

def mix(events, total):
    y = np.zeros(int(SR * total))
    for start, f, dur, parts, gain, kw in events:
        v = voice(f, dur, parts, **kw) * gain
        i = int(SR * start)
        y[i:i + len(v)] += v[:len(y) - i]
    return y

def room(y, wet=0.18):
    # piccola eco morbida (ritardi con ritorno), per non sembrare un suono "secco" da cicalino
    out = y.copy()
    for d, g in ((0.031, 0.5), (0.047, 0.4), (0.071, 0.3), (0.113, 0.2)):
        n = int(SR * d)
        buf = np.zeros(len(y))
        for k in range(1, 5):
            if n * k < len(y):
                buf[n * k:] += y[:len(y) - n * k] * (g ** k)
        out += wet * buf
    return out

def finish(y, peak=0.7):
    y = room(y)
    fade = int(SR * 0.08)
    y[-fade:] *= np.linspace(1, 0, fade)
    return y / np.max(np.abs(y)) * peak

def save(name, y):
    pcm = (np.clip(y, -1, 1) * 32767).astype('<i2')
    with wave.open(os.path.join(OUT, name), 'wb') as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes(pcm.tobytes())

J = {}
# 1 Campanella: due note che salgono (sol, do), timbro di campanella
J['1-campanella'] = finish(mix([
    (0.00, note('G5'), 1.3, BELL, 0.8, {}),
    (0.20, note('C6'), 1.3, BELL, 1.0, {}),
], 1.6))
# 2 Arpeggio: quattro note di marimba che salgono (do, mi, sol, do) e un accordo finale leggero
J['2-arpeggio'] = finish(mix([
    (0.00, note('C5'), 0.6, MARIMBA, 0.9, {}),
    (0.11, note('E5'), 0.6, MARIMBA, 0.9, {}),
    (0.22, note('G5'), 0.6, MARIMBA, 0.9, {}),
    (0.33, note('C6'), 0.9, MARIMBA, 1.0, {}),
    (0.33, note('E6'), 0.9, MARIMBA, 0.35, {}),
], 1.3))
# 3 Vetro: tre note limpide (la, mi, do diesis), lunghe e tranquille
J['3-vetro'] = finish(mix([
    (0.00, note('A5'), 1.4, GLASS, 0.9, {}),
    (0.18, note('E6'), 1.4, GLASS, 0.8, {}),
    (0.36, note('C#6'), 1.5, GLASS, 0.9, {}),
], 1.9))
# 4 Morbido: due accordi di vibrafono con un leggero tremolo (fa-la, do-mi)
J['4-morbido'] = finish(mix([
    (0.00, note('F5'), 1.0, VIBES, 0.7, {'trem': 5.5}),
    (0.00, note('A5'), 1.0, VIBES, 0.6, {'trem': 5.5}),
    (0.28, note('C6'), 1.5, VIBES, 0.8, {'trem': 5.5}),
    (0.28, note('E6'), 1.5, VIBES, 0.6, {'trem': 5.5}),
], 1.8))

for k, y in J.items():
    save(k + '.wav', y)

# Suono di oggi, approssimato (ToneGenerator TONE_PROP_BEEP2: due bip corti a onda pura), solo per confronto
t = np.arange(int(SR * 0.4)) / SR
beep = np.zeros_like(t)
for s in (0.0, 0.135):
    m = (t >= s) & (t < s + 0.035)
    beep[m] = np.sin(2 * np.pi * 1200 * t[m])
save('0-oggi-bip-approssimato.wav', beep * 0.6)

# Tutti in fila: il bip di oggi, poi i quattro jingle, con 1,2 s di silenzio fra uno e l'altro
gap = np.zeros(int(SR * 1.2))
seq = [beep * 0.6, gap] + sum(([J[k], gap] for k in sorted(J)), [])
save('_tutti-in-fila.wav', np.concatenate(seq))
print('ok', {k: round(len(v) / SR, 2) for k, v in J.items()})
