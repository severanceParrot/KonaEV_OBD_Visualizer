import glob,os
from concurrent.futures import ProcessPoolExecutor
from PIL import Image
D='../../../app/src/main/assets/stage-tiago/' # run here, after copying bake.js's pictures there
def go(p):
    n=os.path.basename(p)
    a={'t':.80,'y':.95}.get('y' if n.startswith('tyres') else n[0],.80)
    if n.startswith('c'): a=.66
    if n.startswith('plug'): a=.86
    b=1.0 if n.startswith('tyres') else .985
    m=Image.open(p).convert('RGBA'); W,H=m.size
    def f(y):
        t=min(1,max(0,(y/(H-1)-a)/(b-a))); return round(255*(1-t*t*(3-2*t)))
    g=Image.new('L',(1,H)); g.putdata([f(y) for y in range(H)]); g=g.resize((W,H))
    from PIL import ImageChops
    m.putalpha(ImageChops.multiply(m.getchannel('A'),g)); m.save(p,quality=80,method=4)
if __name__=='__main__':
    fs=[f for f in glob.glob(D+'*.webp') if not f.endswith('top.webp')]
    with ProcessPoolExecutor() as e: list(e.map(go,fs))
