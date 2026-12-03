#!/usr/bin/env python3
# Genera i suoni dei tasti del launcher (sintesi pura, nessun suono di terzi).
# Uso: python3 tools/suoni-tasti/genera.py <cartella di uscita>
import sys, os, wave
import numpy as np

SR = 44100
rng = np.random.default_rng(7)  # seme fisso: stessi file a ogni esecuzione

def t(ms):
    return np.arange(int(SR * ms / 1000)) / SR

def env(n, attack_ms, decay_tau_ms):
    # attacco morbido (mezzo coseno) + decadimento esponenziale
    x = np.arange(n) / SR
    a = int(SR * attack_ms / 1000)
    e = np.exp(-x / (decay_tau_ms / 1000))
    if a > 0:
        e[:a] *= 0.5 - 0.5 * np.cos(np.pi * np.arange(a) / a)
    # coda finale a zero (5 ms) per evitare scatti
    f = min(int(SR * 0.005), n)
    e[-f:] *= np.linspace(1, 0, f)
    return e

def lowpass(x, fc):
    # filtro passa-basso a un polo
    a = np.exp(-2 * np.pi * fc / SR)
    y = np.zeros_like(x); s = 0.0
    for i, v in enumerate(x):
        s = (1 - a) * v + a * s; y[i] = s
    return y

# Serie 2 (26/11/2026, richiesta dell'utente): stile auto, molto discreti, corti e smorzati.

def bandpass(x, lo, hi):
    return lowpass(x, hi) - lowpass(x, lo)

def tic():           # tic: scatto secco e corto, come un tasto fisico smorzato
    x = t(18)
    n = bandpass(rng.standard_normal(len(x)), 1500, 5000) * env(len(x), 0.15, 1.6)
    tone = np.sin(2 * np.pi * 2900 * x) * env(len(x), 0.2, 2.5) * 0.5
    return n + tone

def tic_morbido():   # tic morbido: come il tic ma più tondo e più basso
    x = t(26)
    n = lowpass(rng.standard_normal(len(x)), 2200) * env(len(x), 0.3, 2.0) * 0.6
    tone = np.sin(2 * np.pi * 1500 * x) * env(len(x), 0.6, 4.5)
    return n + tone

def tocco():         # tocco: colpetto smorzato, come un dito su un pannello imbottito
    x = t(30)
    f = 520 * np.exp(-x / 0.02) + 300
    ph = 2 * np.pi * np.cumsum(f) / SR
    thump = np.sin(ph) * env(len(x), 0.5, 6)
    n = lowpass(rng.standard_normal(len(x)), 1200) * env(len(x), 0.2, 1.5) * 0.5
    return thump + n

def tono_breve():    # tono breve: nota pulita e corta, stile auto premium
    x = t(55)
    s = np.sin(2 * np.pi * 1180 * x) + np.sin(2 * np.pi * 2360 * x) * 0.08
    return s * env(len(x), 2.5, 12)

def tono_basso():    # tono basso: nota morbida e scura, quasi un «tum»
    x = t(60)
    s = np.sin(2 * np.pi * 740 * x) + np.sin(2 * np.pi * 1480 * x) * 0.12
    return s * env(len(x), 3, 13)

def conferma():      # conferma: due toni brevissimi vicini, che salgono appena
    x = t(70)
    a = np.sin(2 * np.pi * 990 * x) * env(len(x), 1.5, 7)
    b = np.zeros_like(x)
    k = int(SR * 0.028)
    y = np.arange(len(x) - k) / SR
    b[k:] = np.sin(2 * np.pi * 1320 * y) * env(len(y), 1.5, 9) * 0.8
    return a + b

# nel launcher (scelti dall'utente il 26/11/2026): tono breve e tono basso; gli altri restano qui per prove future
SOUNDS = [("tono_breve", tono_breve), ("tono_basso", tono_basso)]
OTHERS = [("tic", tic), ("tic_morbido", tic_morbido), ("tocco", tocco), ("conferma", conferma)]

def save(path, y, peak_db=-6.0):
    y = y / np.max(np.abs(y)) * (10 ** (peak_db / 20))
    pcm = (y * 32767).astype("<i2")
    with wave.open(path, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes(pcm.tobytes())

if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else "."
    os.makedirs(out, exist_ok=True)
    demo = []
    for name, fn in SOUNDS:
        y = fn()
        save(os.path.join(out, "tasto_%s.wav" % name), y)
        y = y / np.max(np.abs(y)) * 0.35
        # per la prova d'ascolto: ogni suono 3 volte, come tre tocchi
        for _ in range(3):
            demo += [y, np.zeros(int(SR * 0.35))]
        demo.append(np.zeros(int(SR * 0.9)))
        print(name, "%d ms" % (len(y) * 1000 // SR))
    save(os.path.join(out, "prova-tutti.wav"), np.concatenate(demo))
