# Pacchetto delle sole 8 viste di «La tua MG4» (CarViewsView) per un colore, partendo dal pacchetto del nero con gli
# stessi cerchi (1_1.zip, 1_1_17.zip o 1_1_xp.zip). 23/11/2026 (chat B).
# Uso: python3 pacchetto8.py <pacchetto del nero.zip> <cartella 8 viste> <uscita.zip>
#   8 viste: vNN.png (yaw -38, -90, -142, 180, 142, 90, 38, 0, giro=1, 1600x800, pitch 11, fov 32, tz -480) con
#   .plate.json / .plateR.json, rese con i parametri del colore di jobs.json (home_<colore>_<tetto>) e dei cerchi.
# Dal pacchetto del nero si prendono le luci delle 8 viste (l_<luce>_vNN.webp e i loro punti in meta.json) e il
# ritaglio comune: la sagoma è la stessa per tutti i colori (si controlla che stia dentro il ritaglio).
# Le 72 viste del vecchio giro (CarTurnView) non si mettono: l'app non le usa più dalla 1.0.2.11.
# Stessa chiusura delle fessure di viste8.py / giro.py, WebP qualità 85.
import sys, os, json, io, zipfile
import numpy as np
from PIL import Image
from scipy import ndimage

REF, V8, OUT = sys.argv[1], sys.argv[2], sys.argv[3]
Q, YAW8 = 85, [-38, -90, -142, 180, 142, 90, 38, 0]

def chiudi(a):
    lab, n = ndimage.label(a[..., 3] < 255)
    bord = set(np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]])))
    sz = ndimage.sum(np.ones_like(lab), lab, range(1, n + 1))
    m = np.isin(lab, [i + 1 for i in range(n) if (i + 1) not in bord and sz[i] <= 1500])
    m = ndimage.binary_dilation(m) & (a[..., 3] < 255)
    a[m] = [12, 12, 14, 255]
    return a

def jl(p):
    return json.load(open(p)) if os.path.exists(p) else None

src = zipfile.ZipFile(REF)
rm = json.loads(src.read('meta.json'))
crop = [int(x) for x in rm['viste']['crop']]
meta = {'versione': rm['versione'], 'viste': {'yaw': YAW8, 'crop': crop, 'plate': [], 'plateR': []},
        'lights': {k: v for k, v in rm['lights'].items() if '_v' in k}}
z = zipfile.ZipFile(OUT + '.tmp', 'w', zipfile.ZIP_STORED)
for k in range(8):
    a = chiudi(np.array(Image.open(os.path.join(V8, 'v%02d.png' % k)).convert('RGBA')))
    ys, xs = np.nonzero(a[..., 3] > 8)
    if xs.min() < crop[0] or ys.min() < crop[1] or xs.max() + 1 > crop[2] or ys.max() + 1 > crop[3]:
        sys.exit('vista %d fuori dal ritaglio del nero: %s' % (k, (xs.min(), ys.min(), xs.max() + 1, ys.max() + 1)))
    b = io.BytesIO(); Image.fromarray(a).crop(crop).save(b, 'WEBP', quality=Q, method=6); z.writestr('v%02d.webp' % k, b.getvalue())
    meta['viste']['plate'].append(jl(os.path.join(V8, 'v%02d.png.plate.json' % k)))
    meta['viste']['plateR'].append(jl(os.path.join(V8, 'v%02d.png.plateR.json' % k)))
for n in src.namelist():
    if n.startswith('l_') and '_v' in n: z.writestr(n, src.read(n))
z.writestr('meta.json', json.dumps(meta, separators=(',', ':')))
z.close()
os.replace(OUT + '.tmp', OUT)
print('ok', OUT, os.path.getsize(OUT) // 1024, 'KB')
