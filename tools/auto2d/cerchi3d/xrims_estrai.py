"""Cerchi XPOWER in 3D presi dal modello car3d-v12-xpower.bin (repository privato, cerchi veri del modello originale).

Uso: python3 xrims_estrai.py car3d-v12-xpower.bin xrims.raw [raggio_sede=261.8] [car3d-pub-v6-xpower.bin]
Il quarto file (repository privato, commit 60f2812) da' le pinze dei freni arancioni: nel modello sono legate alla
ruota k come 16*(k+5) (sterzano, non girano); si allargano con lo stesso fattore del cerchio.
Tiene per ogni ruota le parti del cerchio (faccia argento, corpo nero, logo, disco del freno), toglie il pneumatico
e allarga il cerchio attorno al centro ruota in modo che la sede della gomma (245 mm nel modello) vada al tallone della
gomma nuova di index.html (238 * 1.10 = 261,8 mm): stessa misura del cerchio di serie che si vede oggi (18").
Il file d'uscita contiene geometria del modello: come model.raw resta fuori dal repository.
Formato: 'XRIM', int gruppi; per gruppo int ruota, 5 float (colore rgba, lucido), int nV, int nI, nV*6 float, nI uint16 (+2 byte se nI dispari).
"""
import sys, zlib, struct, numpy as np

src, dst = sys.argv[1], sys.argv[2]
SEAT = float(sys.argv[3]) if len(sys.argv) > 3 else 238 * 1.10
CAL = sys.argv[4] if len(sys.argv) > 4 else None

def load(path):
  d = zlib.decompress(open(path, 'rb').read())
  o = 4; ver, ng = struct.unpack_from('<ii', d, o); o += 8
  G = []
  for i in range(ng):
      c = struct.unpack_from('<5f', d, o); o += 20
      nv, ni = struct.unpack_from('<ii', d, o); o += 8
      fl, = struct.unpack_from('<i', d, o); o += 4
      if fl & 256: o += 12
      v = np.frombuffer(d, np.float32, nv * 6, o).reshape(-1, 6).copy(); o += nv * 24
      ix = np.frombuffer(d, np.uint16, ni, o).copy(); o += ni * 2
      G.append((c, ((fl & 255) >> 4) - 1, v, ix))
  ln, = struct.unpack_from('<i', d, o); o += 4 + ln
  nd, = struct.unpack_from('<i', d, o); o += 4 + 20 * nd
  nw, = struct.unpack_from('<i', d, o); o += 4
  W = [struct.unpack_from('<4f', d, o + 16 * k) for k in range(nw)]
  return G, W

G, W = load(src)
if CAL:
    Gc, _ = load(CAL)
    G += [(c, w - 4, v, ix) for c, w, v, ix in Gc if w >= 4]   # pinze: ruota k+4 -> k

out = bytearray(b'XRIM') + struct.pack('<i', 0); n = 0
for c, w, v, ix in G:
    if w < 0: continue
    cy, cz = W[w][1], W[w][2]
    r = np.hypot(v[:, 1] - cy, v[:, 2] - cz)
    if r.min() > 200: continue                     # pneumatico (anello 245-351 mm): lo disegna index.html
    s = SEAT / 245.0
    v[:, 1] = cy + (v[:, 1] - cy) * s; v[:, 2] = cz + (v[:, 2] - cz) * s   # solo in senso radiale: larghezza invariata
    out += struct.pack('<i5fii', w, *c, len(v), len(ix)) + v.astype('<f4').tobytes() + ix.astype('<u2').tobytes()
    if len(ix) % 2: out += b'\0\0'
    n += 1
    print('ruota', w, 'colore', np.round(c[:3], 3), 'vertici', len(v), 'raggio max %.0f' % (r.max() * s))
struct.pack_into('<i', out, 4, n)
open(dst, 'wb').write(out); print('OK', dst, n, 'gruppi, scala %.4f' % s)
