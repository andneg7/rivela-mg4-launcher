# Pacchetto dell'auto girevole («La tua MG4»), 1.0.1.147.
# Uso: python3 giro.py <cartella viste> <cartella luci> <colore>_<tetto> [uscita] [cartella 8 viste]
#   viste: gNN.png (72 viste, una ogni 5° da yaw -38, rese con giro=1, senza numero di targa) con i loro
#          gNN.png.plate.json / .plateR.json (angoli delle due targhe) e w00.png.wheels.json (ruote nella vista 0)
#          gNN.png.wheels.json (ruote di ogni vista: cartellini delle gomme sulle ruote che si vedono)
#   luci:  <head|tail|turnL|turnR>_NN.png (livelli delle luci, layer=..., stessa camera)
#   8 viste (versione 4, scheda Auto della home): vNN.png (yaw -38, -90, -142, 180, 142, 90, 38, 0, stessa camera,
#          giro=1) con .plate.json / .plateR.json e luci <head|tail|turnL|turnR>_vNN.png nella stessa cartella
# Fa: chiude le fessure del modello (come ritaglio.py), ritaglio comune, alone delle luci, WebP, meta.json, zip
# in releases/auto/<colore>_<tetto>.zip (lo scarica l'app: svc/CarTurnPack).
import sys, os, json, io, zipfile
import numpy as np
from PIL import Image, ImageFilter
from scipy import ndimage

V, LD, KEY = sys.argv[1], sys.argv[2], sys.argv[3]
OUT = sys.argv[4] if len(sys.argv) > 4 and sys.argv[4] != '-' else os.path.join(os.path.dirname(__file__), '../../releases/auto/%s.zip' % KEY)
N, STEP, YAW0, Q = 72, 5, -38, 85
# versione delle immagini: deve combaciare con CarTurnPack.VERSION (2: nero più profondo e diffusore corretto, 15/11/2026)
VERSIONE = 5   # 5: gomma nuova e cerchio +10 % nelle 8 viste (rifatte con viste8.py, 18/11/2026); 4: le 8 viste della home (campo «viste», file vNN.webp, luci l_<luce>_vNN.webp)
# 3: fanale posteriore destro acceso, ruote di ogni vista (cartellini delle gomme)
NAMES = ('head', 'tail', 'turnL', 'turnR')

def chiudi(a):
    # fessure tra i pannelli: zone trasparenti chiuse dentro la sagoma -> scuro (da dietro anche le feritoie dei fanali)
    # anche i pixel semitrasparenti chiusi dentro la sagoma (fessure larghe un pixel, che lasciavano vedere lo sfondo):
    # quelli del bordo esterno toccano lo sfondo vuoto e restano come sono
    lab, n = ndimage.label(a[..., 3] < 255)
    bord = set(np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]])))
    sz = ndimage.sum(np.ones_like(lab), lab, range(1, n + 1))
    m = np.isin(lab, [i + 1 for i in range(n) if (i + 1) not in bord and sz[i] <= 1500])
    m = ndimage.binary_dilation(m) & (a[..., 3] < 255)
    a[m] = [12, 12, 14, 255]
    return a

frames = []
for j in range(N):
    frames.append(chiudi(np.array(Image.open(os.path.join(V, 'g%02d.png' % j)).convert('RGBA'))))
bb = None
for a in frames:
    ys, xs = np.nonzero(a[..., 3] > 8)
    b = (xs.min(), ys.min(), xs.max() + 1, ys.max() + 1)
    bb = b if bb is None else (min(bb[0], b[0]), min(bb[1], b[1]), max(bb[2], b[2]), max(bb[3], b[3]))
bb = [int(x) for x in bb]
fh, fw = frames[0].shape[:2]

def glow(path):
    im = np.array(Image.open(path).convert('RGBA')).astype(np.float32) / 255
    rgb = im[..., :3] * im[..., 3:4]
    out = rgb.copy()
    for r, k in ((3, 0.9), (10, 0.55), (24, 0.3)):
        out += np.array(Image.fromarray((rgb * 255).astype('uint8')).filter(ImageFilter.GaussianBlur(r))).astype(np.float32) / 255 * k
    a = np.clip(out.max(axis=2), 0, 1)
    col = np.clip(out / np.maximum(a[..., None], 1e-4), 0, 1)
    return Image.fromarray(np.dstack([col * 255, a * 255]).round().astype('uint8'), 'RGBA')

def jl(p):
    return json.load(open(p)) if os.path.exists(p) else None

z = zipfile.ZipFile(OUT + '.tmp', 'w', zipfile.ZIP_STORED)
meta = {'versione': VERSIONE, 'frames': N, 'step': STEP, 'yaw0': YAW0, 'frame': [fw, fh], 'crop': bb, 'plate': [], 'plateR': [], 'lights': {}}
tot = 0
for j, a in enumerate(frames):
    b = io.BytesIO(); Image.fromarray(a).crop(bb).save(b, 'WEBP', quality=Q, method=6)
    z.writestr('g%02d.webp' % j, b.getvalue()); tot += b.tell()
    meta['plate'].append(jl(os.path.join(V, 'g%02d.png.plate.json' % j)))
    meta['plateR'].append(jl(os.path.join(V, 'g%02d.png.plateR.json' % j)))
    for n in NAMES:
        p = os.path.join(LD, '%s_%02d.png' % (n, j))
        if not os.path.exists(p): continue
        g = glow(p); lb = g.getbbox()
        if lb is None: continue
        b = io.BytesIO(); g.crop(lb).save(b, 'WEBP', quality=80, method=6)
        z.writestr('l_%s_%02d.webp' % (n, j), b.getvalue()); tot += b.tell()
        meta['lights']['%s_%02d' % (n, j)] = [lb[0], lb[1]]
V8 = sys.argv[5] if len(sys.argv) > 5 else None
if V8:
    YAW8 = [-38, -90, -142, 180, 142, 90, 38, 0]
    viste = [chiudi(np.array(Image.open(os.path.join(V8, 'v%02d.png' % k)).convert('RGBA'))) for k in range(8)]
    b8 = None
    for a in viste:
        ys, xs = np.nonzero(a[..., 3] > 8)
        b = (xs.min(), ys.min(), xs.max() + 1, ys.max() + 1)
        b8 = b if b8 is None else (min(b8[0], b[0]), min(b8[1], b[1]), max(b8[2], b[2]), max(b8[3], b[3]))
    b8 = [int(x) for x in b8]
    meta['viste'] = {'yaw': YAW8, 'crop': b8, 'plate': [], 'plateR': []}
    for k, a in enumerate(viste):
        b = io.BytesIO(); Image.fromarray(a).crop(b8).save(b, 'WEBP', quality=Q, method=6)
        z.writestr('v%02d.webp' % k, b.getvalue()); tot += b.tell()
        meta['viste']['plate'].append(jl(os.path.join(V8, 'v%02d.png.plate.json' % k)))
        meta['viste']['plateR'].append(jl(os.path.join(V8, 'v%02d.png.plateR.json' % k)))
        for n in NAMES:
            p = os.path.join(V8, '%s_v%02d.png' % (n, k))
            if not os.path.exists(p): continue
            g = glow(p); lb = g.getbbox()
            if lb is None: continue
            b = io.BytesIO(); g.crop(lb).save(b, 'WEBP', quality=80, method=6)
            z.writestr('l_%s_v%02d.webp' % (n, k), b.getvalue()); tot += b.tell()
            meta['lights']['%s_v%02d' % (n, k)] = [lb[0], lb[1]]
w = jl(os.path.join(V, 'w00.png.wheels.json'))
if w: meta['wheels'] = w
meta['wheelsAll'] = [jl(os.path.join(V, 'g%02d.png.wheels.json' % j)) for j in range(N)]
z.writestr('meta.json', json.dumps(meta, separators=(',', ':')))
z.close()
os.replace(OUT + '.tmp', OUT)
print(KEY, 'crop', bb, 'immagini', round(tot / 1048576, 2), 'MB ->', OUT, round(os.path.getsize(OUT) / 1048576, 2), 'MB')
