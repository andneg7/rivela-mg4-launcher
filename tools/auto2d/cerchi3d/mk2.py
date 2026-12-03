import numpy as np, json
from PIL import Image
from scipy import ndimage
c=np.array(Image.open('foto_cerchio.png').convert('RGB')).astype(np.float32); V=c.max(-1); Sat=(V-c.min(-1))/np.maximum(V,1)
yy,xx=np.mgrid[0:1024,0:1024]; rr=np.hypot(xx-512,yy-512)/512; th=(np.degrees(np.arctan2(-(yy-512),xx-512))%360)
m=(V>78)&(Sat<0.16)&(rr>0.24)&(rr<0.93)&~((c[...,0]-c[...,2])>10)
m=ndimage.binary_opening(m,iterations=1)
def wincenter(r0,r1,seed):
    sel=m&(rr>r0)&(rr<r1)
    h=np.bincount(th[sel].astype(int),minlength=360).astype(float)
    s=np.convolve(np.r_[h,h,h],np.ones(7)/7,'same')[360:720]
    cand=[(seed+d)%360 for d in range(-30,31)]
    low=[a for a in cand if s[a]<=s.max()*0.08]
    if not low: return None
    # center of the low run nearest the seed
    low=sorted(low,key=lambda a:((a-seed+180)%360-180))
    return low[len(low)//2]
SPOKE=282
rb=np.arange(0.24,0.94,0.02)
b1=[];b2=[]
s1,s2=SPOKE-33,SPOKE+39
for r0 in rb:
    w1=wincenter(r0,r0+0.02,s1); w2=wincenter(r0,r0+0.02,s2)
    if w1 is not None: s1=w1
    if w2 is not None: s2=w2
    b1.append(s1); b2.append(s2)
print(list(zip(np.round(rb,2),b1,b2)))
B1=np.interp(rr,rb+0.01,b1); B2=np.interp(rr,rb+0.01,b2)
rel=(th-B1)%360; span=(B2-B1)%360
sp=m&(rel<span)
lab,n=ndimage.label(sp); sz=ndimage.sum(sp,lab,range(1,n+1)); sp=np.isin(lab,[i+1 for i in range(n) if sz[i]>1500])
face=np.zeros_like(sp)
for k in range(5):
    face|=ndimage.rotate(sp.astype(np.float32),72*k,reshape=False,order=1)>0.5
face=ndimage.binary_closing(face,iterations=3); face=ndimage.binary_opening(face,iterations=2)
face&=(rr>0.24)&(rr<0.93)
np.save('face.npy',face)
v=c.copy(); v[face]=v[face]*0.3+np.array([255,0,0])*0.7
Image.fromarray(v.astype('uint8')).resize((700,700)).save('ov2.png')
