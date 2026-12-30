"""The living scene's extra pictures: the car from a low chase camera and from above its shoulder, whole and as glass, and the flight between them.

    python scene.py kona.glb out/          # then: python pack.py out/ ../../app/src/internal/assets/kona/ scene
"""
import bpy, math, os, sys
from render import *
CHASE=(180,12,10.5,(0,0,.75)); XRAY=(222,29,11.2,(0,0,.5)); FRONT=POSE['front']; N1,N2=44,24
def cam_at(cam,a,b,t): POSE['front'],POSE['behind']=a,b; look(cam,64*t)
def drive_unit():
    F=.3 if TIAGO else 0 # its front axle sits that much further back
    out=[]; m=mat('unit',0xaab0b7,rough=.35,metal=.6); d=mat('unit2',0x5c6167,rough=.45,metal=.4)
    def cyl(r,l,x,y,z,mt):
        bpy.ops.mesh.primitive_cylinder_add(radius=r,depth=l,location=(x,y+F,z),rotation=(0,math.pi/2,0),vertices=64); q=bpy.context.object; b=q.modifiers.new('b','BEVEL'); b.width=.015; b.segments=3; q.data.materials.append(mt); out.append(q)
        for p in q.data.polygons: p.use_smooth=len(p.vertices)==4
    cyl(.175,.36,.12,-1.27,.42,m); cyl(.185,.03,.22,-1.27,.42,d); cyl(.185,.03,.02,-1.27,.42,d); cyl(.15,.16,-.16,-1.27,.42,d); cyl(.022,1.4,0,-1.27,.36,d)
    bpy.ops.mesh.primitive_cube_add(size=1,location=(.04,-1.2+F,.70)); q=bpy.context.object; q.scale=(.46,.36,.15); b=q.modifiers.new('b','BEVEL'); b.width=.02; b.segments=3; q.data.materials.append(d); out.append(q)
    return out
if __name__=='__main__':
    glb,out,part=sys.argv[1],sys.argv[2],sys.argv[3]; os.makedirs(out+'/hi',exist_ok=True); os.makedirs(out+'/path',exist_ok=True)
    W,H=1080,864
    if part=='path':
        k,n=int(sys.argv[4]),int(sys.argv[5]); s,kind,root,cam=build(glb,18)
        for i in range(k,N1+N2+1,n):
            cam_at(cam,FRONT,CHASE,i/N1) if i<=N1 else cam_at(cam,CHASE,XRAY,(i-N1)/N2); shot(s,f'{out}/path/{i:03d}.png',960,768)
        sys.exit()
    s,kind,root,cam=build(glb,32); body=[k for n,k in kind.items() if 'Plate' not in n]; floor=bpy.data.objects['floor']
    V=(('chase',CHASE),('xray',XRAY))
    for n,p in V: cam_at(cam,p,p,0); shot(s,f'{out}/hi/{n}.png',W,H)
    def lit(t,col,name,p):
        old=[x for x in t.data.materials]; m=mat('lit',col,rough=.3,emit=1.6); cam_at(cam,p,p,0); floor.hide_render=True
        for i in range(len(old)): t.data.materials[i]=m
        for k in body: k.is_holdout=k is not t
        shot(s,f'{out}/hi/{name}.png',W,H)
        for k in body: k.is_holdout=False
        for i in range(len(old)): t.data.materials[i]=old[i]
        floor.hide_render=False
    lit(kind['Tailights_Glass'],0xff1a22,'chase-tail',CHASE); lit(kind['Tailights_Glass'],0xff1a22,'xray-tail',XRAY); lit(kind['HeadLightsGlass'],0xffffff,'front-head',FRONT)
    for k in body: k.visible_camera=False
    cam_at(cam,XRAY,XRAY,0); shot(s,out+'/hi/xray-shadow.png',W,H)
    for k in body: k.visible_camera=True
    floor.hide_render=True; ghost(kind); s.cycles.samples=220; s.cycles.use_adaptive_sampling=False; s.cycles.transparent_max_bounces=32; s.cycles.max_bounces=2
    for n,p in V: cam_at(cam,p,p,0); shot(s,f'{out}/hi/{n}-ghost.png',W,H)
    s.cycles.samples=48; s.cycles.max_bounces=5
    for k in body: k.hide_render=True
    ps=pack(); mo=drive_unit()
    for q in ps[1]:
        for i in range(len(q.data.materials)):
            if q.data.materials[i].name.startswith('cell'): q.data.materials[i]=bpy.data.materials.get('white') or mat('white',0xd8d8d8,rough=.45,emit=.35)
    for on in (0,1):
        for q in ps[1-on]: q.hide_render=True
        for q in ps[on]: q.hide_render=False
        for q in mo: q.hide_render=on==1
        for n,p in V: cam_at(cam,p,p,0); shot(s,f'{out}/hi/{n}-pack{on}.png',W,H)
