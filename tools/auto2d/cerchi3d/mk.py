import numpy as np, json
from PIL import Image
from scipy import ndimage
from skimage import measure
c=np.array(Image.open('foto_cerchio.png').convert('RGB')).astype(np.float32); V=c.max(-1); Sat=(V-c.min(-1))/np.maximum(V,1)
yy,xx=np.mgrid[0:1024,0:1024]; rr=np.hypot(xx-512,yy-512)/512
face=np.load('face.npy'); face=ndimage.binary_fill_holes(face)
lab,n=ndimage.label(~face); sz=ndimage.sum(~face,lab,range(1,n+1)); face|=np.isin(lab,[i+1 for i in range(n) if sz[i]<400])
body=ndimage.binary_closing(face,iterations=16); body=ndimage.binary_dilation(body,iterations=15)
body&=(rr<0.87)&(rr>0.28)
v=np.zeros((1024,1024,3),np.uint8); v[body]=[60,60,70]; v[face]=[220,220,220]; Image.fromarray(v).save('fb.png')
def resample(pts,step=0.008):
    out=[]
    for i in range(len(pts)):
        a=np.array(pts[i]); b=np.array(pts[(i+1)%len(pts)]); n=max(1,int(np.linalg.norm(b-a)/step))
        for t in range(n): out.append((a+(b-a)*t/n).round(4).tolist())
    return out
def area(q): return abs(sum(q[k][0]*q[k-1][1]-q[k-1][0]*q[k][1] for k in range(len(q))))/2
def shapes(mask,tol=0.8,minA=0.0002):
    sm=ndimage.gaussian_filter(np.pad(mask,1).astype(float),2.5)
    cs=measure.find_contours(sm,0.5); P=[]
    for cc in cs:
        cc=measure.approximate_polygon(cc,tol)-1
        if len(cc)<4: continue
        pts=np.array([[float((p[1]-512)/512),float(-(p[0]-512)/512)] for p in cc])
        if area(pts)<minA: continue
        P.append(pts)
    P.sort(key=lambda p:-area(p))
    inside=lambda p,q: measure.points_in_poly(p[:1],q)[0]
    outers=[]; out=[]
    for i,p in enumerate(P):
        d=sum(1 for j,q in enumerate(P) if j<i and inside(p,q))
        if d%2==0: outers.append(p); out.append({'outer':resample(p.tolist()),'holes':[]})
        else:
            best=min([k for k,q in enumerate(outers) if inside(p,q)], key=lambda k: area(outers[k]))
            out[best]['holes'].append(resample(p.tolist()))
    return out
F=shapes(face); B=shapes(body)
print([len(s['holes']) for s in F],[len(s['holes']) for s in B])
json.dump({'face':F,'body':B},open('shape.json','w'))
