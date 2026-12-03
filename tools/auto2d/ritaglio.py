from PIL import Image
import numpy as np, glob, json, os, sys
from scipy import ndimage
A=sys.argv[2] if len(sys.argv)>2 else '../../app/assets/car2d/'
oldmeta=json.load(open(A+'meta.json'))
meta={}; FE=28; Q=int(sys.argv[1]) if len(sys.argv)>1 else 90
for v,fr in (('home',(1600,800)),('energia',(1800,870))):
  oc=oldmeta[v]['crop']
  def chiudi(f):
    # fessure del modello (giunzioni tra pannelli): punti trasparenti chiusi dentro la sagoma -> linea scura, niente sfondo
    a=np.array(Image.open(f).convert('RGBA')); lab,n=ndimage.label(a[...,3]<200)
    bord=set(np.unique(np.concatenate([lab[0],lab[-1],lab[:,0],lab[:,-1]])))
    sz=ndimage.sum(np.ones_like(lab),lab,range(1,n+1))
    m=np.isin(lab,[i+1 for i in range(n) if (i+1) not in bord and sz[i]<=150])
    m=ndimage.binary_dilation(m)&(a[...,3]<255)
    a[m]=[12,12,14,255]
    return Image.fromarray(a).resize(fr,Image.LANCZOS), int(m.sum())
  ims={}
  for f in sorted(glob.glob(f'out/{v}_[0-9]_[01].png')):
    ims[f],k=chiudi(f)
  print(v,'pixel di fessure chiusi (ultima immagine):',k)
  bb=list(oc)
  for im in ims.values():
    a=np.array(im)[...,3]; ys,xs=np.nonzero(a>20)
    bb=[min(bb[0],xs.min()),min(bb[1],ys.min()),max(bb[2],xs.max()+1),max(bb[3],ys.max()+1)]
  bb=[int(x) for x in bb]
  car=np.array(Image.open(f'out/mask_{v}.png').convert('RGBA').resize(fr,Image.LANCZOS))[...,3][bb[1]:bb[3],bb[0]:bb[2]]>0
  h,w=bb[3]-bb[1],bb[2]-bb[0]
  yy,xx=np.mgrid[0:h,0:w]; d=np.minimum.reduce([xx,w-1-xx,h-1-yy,yy+FE])  # in alto non serve (sopra c'è l'auto)
  fe=np.clip(d/FE,0,1); fe=fe*fe*(3-2*fe); fe[car]=1
  for f,im in ims.items():
    a=np.array(im.crop(bb)).astype(float); a[...,3]*=fe
    Image.fromarray(a.round().astype(np.uint8)).save('final/'+os.path.basename(f)[:-4]+'.webp','WEBP',quality=Q,method=6)
  # luci: le vecchie (stessa camera, stessa geometria con assetto di serie) spostate nel nuovo ritaglio
  for f in glob.glob(A+f'luci_{v}_*.webp'):
    L=Image.open(f).convert('RGBA'); c=Image.new('RGBA',(w,h),(0,0,0,0)); c.paste(L,(oc[0]-bb[0],oc[1]-bb[1]))
    c.save('final/'+os.path.basename(f),'WEBP',lossless=True if 'turnR' in f else False,quality=Q,method=6)
  pl=[[x/2,y/2] for x,y in json.load(open(f'out/{v}_1_0.png.plate.json'))]
  meta[v]={'frame':list(fr),'crop':bb,'plate':pl}
  print(v,'crop',oc,'->',bb)
json.dump(meta,open('final/meta.json','w'))
