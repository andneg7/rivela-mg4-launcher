# Rifà solo le 8 viste della home (campo «viste», file vNN.webp e luci l_<luce>_vNN.webp) dentro un pacchetto
# dell'auto girevole già fatto, senza rifare le 72 viste del giro. 18/11/2026 (gomma nuova e cerchio +10 %).
# Uso: python3 viste8.py <pacchetto.zip> <cartella 8 viste> [versione]
#   8 viste: vNN.png (yaw -38, -90, -142, 180, 142, 90, 38, 0, giro=1) con .plate.json / .plateR.json e luci
#   <head|tail|turnL|turnR>_vNN.png nella stessa cartella (come per giro.py).
# Stesso procedimento di giro.py: fessure chiuse, ritaglio comune delle 8 viste, alone delle luci, WebP.
import sys, os, json, io, zipfile
import numpy as np
from PIL import Image, ImageFilter
from scipy import ndimage

ZIP, V8 = sys.argv[1], sys.argv[2]
VER = int(sys.argv[3]) if len(sys.argv) > 3 else None
Q, NAMES, YAW8 = 85, ('head', 'tail', 'turnL', 'turnR'), [-38, -90, -142, 180, 142, 90, 38, 0]

def chiudi(a):
    lab, n = ndimage.label(a[..., 3] < 255)
    bord = set(np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]])))
    sz = ndimage.sum(np.ones_like(lab), lab, range(1, n + 1))
    m = np.isin(lab, [i + 1 for i in range(n) if (i + 1) not in bord and sz[i] <= 1500])
    m = ndimage.binary_dilation(m) & (a[..., 3] < 255)
    a[m] = [12, 12, 14, 255]
    return a

def glow(path):
    im = np.array(Image.open(path).convert('RGBA')).astype(np.float32) / 255
    rgb = im[..., :3] * im[..., 3:4]; out = rgb.copy()
    for r, k in ((3, 0.9), (10, 0.55), (24, 0.3)):
        out += np.array(Image.fromarray((rgb * 255).astype('uint8')).filter(ImageFilter.GaussianBlur(r))).astype(np.float32) / 255 * k
    a = np.clip(out.max(axis=2), 0, 1); col = np.clip(out / np.maximum(a[..., None], 1e-4), 0, 1)
    return Image.fromarray(np.dstack([col * 255, a * 255]).round().astype('uint8'), 'RGBA')

def jl(p):
    return json.load(open(p)) if os.path.exists(p) else None

src = zipfile.ZipFile(ZIP); meta = json.loads(src.read('meta.json'))
old = lambda n: (n.startswith('v') and n.endswith('.webp')) or (n.startswith('l_') and '_v' in n)
viste = [chiudi(np.array(Image.open(os.path.join(V8, 'v%02d.png' % k)).convert('RGBA'))) for k in range(8)]
b8 = None
for a in viste:
    ys, xs = np.nonzero(a[..., 3] > 8); b = (xs.min(), ys.min(), xs.max() + 1, ys.max() + 1)
    b8 = b if b8 is None else (min(b8[0], b[0]), min(b8[1], b[1]), max(b8[2], b[2]), max(b8[3], b[3]))
b8 = [int(x) for x in b8]
z = zipfile.ZipFile(ZIP + '.tmp', 'w', zipfile.ZIP_STORED)
for n in src.namelist():
    if n != 'meta.json' and not old(n): z.writestr(n, src.read(n))
meta['lights'] = {k: v for k, v in meta['lights'].items() if '_v' not in k}
meta['viste'] = {'yaw': YAW8, 'crop': b8, 'plate': [], 'plateR': []}
for k, a in enumerate(viste):
    b = io.BytesIO(); Image.fromarray(a).crop(b8).save(b, 'WEBP', quality=Q, method=6); z.writestr('v%02d.webp' % k, b.getvalue())
    meta['viste']['plate'].append(jl(os.path.join(V8, 'v%02d.png.plate.json' % k)))
    meta['viste']['plateR'].append(jl(os.path.join(V8, 'v%02d.png.plateR.json' % k)))
    for n in NAMES:
        p = os.path.join(V8, '%s_v%02d.png' % (n, k))
        if not os.path.exists(p): continue
        g = glow(p); lb = g.getbbox()
        if lb is None: continue
        b = io.BytesIO(); g.crop(lb).save(b, 'WEBP', quality=80, method=6); z.writestr('l_%s_v%02d.webp' % (n, k), b.getvalue())
        meta['lights']['%s_v%02d' % (n, k)] = [lb[0], lb[1]]
if VER: meta['versione'] = VER
z.writestr('meta.json', json.dumps(meta, separators=(',', ':'))); z.close(); src.close()
os.replace(ZIP + '.tmp', ZIP)
print('viste', b8, 'versione', meta['versione'], round(os.path.getsize(ZIP) / 1048576, 2), 'MB')
