#!/usr/bin/env python3
# Presa della schermata Energia › Ricarica: connettore (la parte scura infilata nella presa) e pezzo di cavo tutti
# neri, come il cavo disegnato dal codice (richiesta dell'utente 24/11/2026 00:53).
# Lo SPORTELLO (la parte bianca/grigio chiaro aperta sopra l'anello) e l'anello NON cambiano: si toccano solo i pixel
# scuri del connettore e del cavo (correzione dell'utente 24/11 00:58: lo sportello era stato annerito per sbaglio).
# - porta_base.png: i pixel scuri del connettore e del cavo diventano neri (resta il chiaroscuro della forma).
# - porta_verde/blu/bianco.png (luce dell'anello che si accende sopra la base): connettore e cavo tolti, così la
#   luce non li colora più di grigio-verde.
# Coordinate in pixel delle immagini originali (144 × 140). Si lancia sulle immagini di prima:
#   python3 tools/presa_nera.py <cartella con le 4 immagini originali> app/res/drawable-nodpi
import sys
from PIL import Image, ImageDraw

SRC, DST = sys.argv[1], sys.argv[2]

# zona del manico del connettore (sotto lo sportello, fino all'attacco del cavo): dentro si prendono solo i pixel scuri
PLUG = [(33, 70), (64, 46), (70, 47), (76, 52), (100, 77), (103, 82), (97, 88), (88, 86), (72, 72), (70, 70)]


def mask(size):
    m = Image.new('L', size, 0)
    d = ImageDraw.Draw(m)
    d.polygon(PLUG, fill=255)
    return m


def is_cable(px, x, y):
    # cavo: dall'attacco del manico in giù, pixel scuri (o il bordino rossiccio dell'immagine)
    r, g, b, a = px
    if a < 40 or x < 84 or y < 78:
        return False
    lum = (r * 299 + g * 587 + b * 114) // 1000
    return lum < 0x80 or (r > g + 12 and r > b + 12)


DARK = 0x60   # sopra questa luminosità è sportello o anello (chiari): non si toccano


def lum_of(px):
    r, g, b, a = px
    return (r * 299 + g * 587 + b * 114) // 1000


def plug_or_cable(m, im, x, y):
    px = im.getpixel((x, y))
    return (m.getpixel((x, y)) > 0 and px[3] >= 40 and lum_of(px) < DARK) or is_cable(px, x, y)


base = Image.open(f'{SRC}/porta_base.png').convert('RGBA')
m = mask(base.size)
out = base.copy()
for y in range(base.height):
    for x in range(base.width):
        r, g, b, a = base.getpixel((x, y))
        if a == 0 or not plug_or_cable(m, base, x, y):
            continue
        lum = (r * 299 + g * 587 + b * 114) // 1000
        v = 8 + lum * 40 // 255           # nero (0x08–0x30): resta il chiaroscuro della forma
        out.putpixel((x, y), (v, v, v + 2, a))
out.save(f'{DST}/porta_base.png', optimize=True)

for n in ('porta_verde', 'porta_blu', 'porta_bianco'):
    im = Image.open(f'{SRC}/{n}.png').convert('RGBA')
    o = im.copy()
    for y in range(im.height):
        for x in range(im.width):
            if plug_or_cable(m, base, x, y):
                o.putpixel((x, y), (0, 0, 0, 0))
    o.save(f'{DST}/{n}.png', optimize=True)
print('fatto')
