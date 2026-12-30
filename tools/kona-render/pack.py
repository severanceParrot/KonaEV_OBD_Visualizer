# finished renders -> the app's webp pictures: shadow haze trimmed, edges faded so no picture border shows
import os, shutil, sys
import numpy as np
from PIL import Image
from concurrent.futures import ThreadPoolExecutor
src,out=sys.argv[1]+'/',sys.argv[2]+'/'; hi,path=src+'hi/',src+'path/'
def do(src,dst,size=None,q=88,kind=''):
    im=Image.open(src).convert('RGBA')
    if size and im.size!=size: im=im.resize(size,Image.LANCZOS)
    a=np.asarray(im).astype(np.float32); al=a[...,3]/255; h,w=al.shape
    al=np.clip((al-.07)/.93,0,1) if kind not in('ghost','pack') else al
    x=np.minimum(np.arange(w),w-1-np.arange(w))/w; y=np.minimum(np.arange(h),h-1-np.arange(h))/h
    e=np.clip(x/.09,0,1)[None]*np.clip(y/.07,0,1)[:,None]; e=e*e*(3-2*e)
    solid=(a[...,:3].max(2)>12)&(al>.9)
    al=np.where(solid,al,al*e)
    if kind=='cable': al*=np.clip((np.arange(w)/w-.02)/.14,0,1)[None]
    a[...,3]=al*255; r=Image.fromarray(a.clip(0,255).astype(np.uint8))
    r.save(out+dst+'.webp',quality=q,alpha_quality=90,method=4)
if __name__=='__main__':
    P=lambda n:hi+n+'.png'
    if len(sys.argv)>3: # scene.py's
        J=[(P(n),n,None,88,k) for n,k in [(v+x,k) for v in ('chase','xray') for x,k in (('',''),('-tail','pack'),('-ghost','ghost'),('-pack0','pack'),('-pack1','pack'))]+[('front-head','pack'),('xray-shadow','')]]+[(path+'%03d.png'%i,'s%02d'%i,None,78,'') for i in range(69) if os.path.exists(path+'%03d.png'%i)]
        with ThreadPoolExecutor(4) as ex: list(ex.map(lambda j:do(*j),J)); sys.exit()
    J=[(P(n),n,None,90,k) for n,k in (('top',''),('behind',''),('front',''),('brake','pack'),('cable','cable'),('ghost','ghost'),('pack0','pack'),('pack1','pack'))]+[(P('shadow'),'shadow',(480,384),85,'')]
    J+=[(path+'%03d.png'%i,'f%03d'%i,None,80,'') for i in range(133)]
    with ThreadPoolExecutor(4) as ex: list(ex.map(lambda j:do(*j),J))
    shutil.copy(hi+'points.json',out)
