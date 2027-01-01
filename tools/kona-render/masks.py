"""Packs stage/mask.js's and mask.py's pictures as the app's paint masks: python masks.py <kona stage> <tiago stage> <kona drawn> <tiago drawn>"""
import glob, os, sys
from PIL import Image
A=os.path.dirname(os.path.abspath(__file__))+'/../../app/src/'
for src,dst in zip(sys.argv[1:],('main/assets/stage','main/assets/stage-tiago','internal/assets/kona','internal/assets/tiago')):
    d=A+dst+'/paint/'; os.makedirs(d,exist_ok=True)
    for p in glob.glob(src+'/*.png'): Image.open(p).convert('L').convert('RGB').save(d+os.path.basename(p)[:-4]+'.webp',quality=45,method=6)
for s,i in (('stage','kona'),('stage-tiago','tiago')): # the phone's view from above is the drawn screen's, cut to the car
    top=Image.open(A+f'internal/assets/{i}/top.webp'); box=top.getchannel('A').point(lambda v:255*(v>230)).getbbox()
    Image.open(A+f'internal/assets/{i}/paint/top.webp').crop(box).resize(Image.open(A+f'main/assets/{s}/above.webp').size).save(A+f'main/assets/{s}/paint/above.webp',quality=60,method=6)
