"""Renders the car for the internal build's car screen (Cycles, no display needed; about an hour on 4 cores).

    pip install bpy            # Blender as a Python module, Python 3.13
    python render.py kona.glb out/          # out/hi: resting views and layers, out/path: the camera's flight
    python pack.py out/ ../../app/src/internal/assets/kona/

kona.glb is "2019 Hyundai Kona EV" by tonielpro520 on Sketchfab (CC BY 4.0). It isn't in this repository.
For the Tiago: python tiago.py tata_tiago.glb tiago-ev.glb, then the same with tiago-ev.glb and ../../app/src/internal/assets/tiago/
"""
import bpy, math, os, sys, time
from mathutils import Matrix, Vector
def setup(glb, samples):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=glb)
    s=bpy.context.scene; s.render.engine='CYCLES'; s.cycles.device='CPU'; s.cycles.samples=samples; s.cycles.use_adaptive_sampling=True; s.cycles.adaptive_threshold=.03
    s.cycles.use_denoising=True; s.cycles.denoiser='OPENIMAGEDENOISE'; s.render.film_transparent=True; s.render.use_persistent_data=True
    s.cycles.max_bounces=5; s.view_settings.view_transform='Standard'; s.render.image_settings.file_format='PNG'; s.render.image_settings.color_mode='RGBA'
    ob=[o for o in s.objects if o.type=='MESH']
    lo=Vector((1e9,)*3); hi=-lo
    for o in ob:
        for c in o.bound_box:
            w=o.matrix_world@Vector(c); lo=Vector(map(min,lo,w)); hi=Vector(map(max,hi,w))
    return s,ob,lo,hi
K=4.18; UP=.1903*K
TIAGO=any('tiago' in a for a in sys.argv) # shorter: its pack is smaller and its port is behind its fuel flap, on the left
def lin(h): 
    return tuple(((c/255)/12.92 if c/255<=.04045 else ((c/255+.055)/1.055)**2.4) for c in ((h>>16)&255,(h>>8)&255,h&255))+(1,)
def mat(name,col,rough=.5,metal=0,coat=0,alpha=1,emit=0):
    m=bpy.data.materials.new(name); m.use_nodes=True; b=m.node_tree.nodes['Principled BSDF']
    b.inputs['Base Color'].default_value=lin(col); b.inputs['Roughness'].default_value=rough; b.inputs['Metallic'].default_value=metal
    b.inputs['Coat Weight'].default_value=coat; b.inputs['Coat Roughness'].default_value=.18; b.inputs['Alpha'].default_value=alpha
    if emit: b.inputs['Emission Color'].default_value=lin(col); b.inputs['Emission Strength'].default_value=emit
    return m
def grey_doors(kind,silver):
    """The Kona's doors' paint is in a picture, blue: keep its shading, drop its colour."""
    d=kind['Doors'].data.materials[0]; nt=d.node_tree; b=next(n for n in nt.nodes if n.type=='BSDF_PRINCIPLED'); l=b.inputs['Base Color'].links[0]
    src=l.from_socket; sep=nt.nodes.new('ShaderNodeSeparateColor'); nt.links.new(src,sep.inputs[0])
    sub=nt.nodes.new('ShaderNodeMath'); sub.operation='SUBTRACT'; nt.links.new(sep.outputs['Blue'],sub.inputs[0]); nt.links.new(sep.outputs['Red'],sub.inputs[1])
    gt=nt.nodes.new('ShaderNodeMath'); gt.operation='GREATER_THAN'; gt.inputs[1].default_value=.04; nt.links.new(sub.outputs[0],gt.inputs[0])
    mix=nt.nodes.new('ShaderNodeMix'); mix.data_type='RGBA'; bw=nt.nodes.new('ShaderNodeRGBToBW'); nt.links.new(src,bw.inputs[0])
    nt.links.new(gt.outputs[0],mix.inputs['Factor']); nt.links.new(bw.outputs[0],mix.inputs['A']); mix.inputs['B'].default_value=lin(silver); nt.links.new(mix.outputs['Result'],b.inputs['Base Color'])
    for k,v in (('Roughness',.42),('Metallic',.35),('Coat Weight',.25)):
        for x in list(b.inputs[k].links): nt.links.remove(x)
        b.inputs[k].default_value=v
def build(glb, samples):
    s,ob,lo,hi=setup(glb, samples); root=bpy.data.objects.new('root',None); s.collection.objects.link(root)
    for o in [o for o in s.objects if o.parent is None and o is not root]: o.parent=root
    root.scale=(K,)*3; root.location=(0,0,UP); bpy.context.view_layer.update()
    kind={}
    for o in ob: kind[o.data.materials[0].name.split('EV_')[-1]]=o
    paint=dict(rough=.42,metal=.35,coat=.25); silver=0x5a8b98 if TIAGO else 0xa3a7ac; mirror=0x141517 if TIAGO else silver
    new={'CeramicBlue':mat('paint',silver,**paint),'Mirrors':mat('paint2',mirror,**paint),'Roof':mat('roof',0x141517,**paint),'lambert2':mat('paint3',0x9da1a6,**paint),
     'Windows':mat('glass',0x08090b,rough=.16,coat=.3),'BlackTrims':mat('trim',0x1a1b1d,rough=.6),'Tires':mat('tyre',0x111213,rough=.85),
     'Rims1':mat('rim',0xb4b8bc,rough=.4,metal=.5),'Rims2':mat('rim2',0x3a3d41,rough=.5,metal=.3),'ChromeBadges':mat('badge',0xc6cace,rough=.3,metal=.7),
     'Chrome2':mat('chr',0xc6cace,rough=.28,metal=.8),'FrontSkid':mat('skid',0x9a9ea3,rough=.45,metal=.4),
     'Tailights_Glass':mat('tail',0x7d0a12,rough=.25,coat=.4,emit=.12),'HeadLightsGlass':mat('head',0xffffff,rough=.05,alpha=.18,coat=.6),
     'EVLine':mat('evline',0x1fb6e8,rough=.35,emit=.55),'Drl':mat('drl',0xf2f5f7,rough=.3,emit=.35),'Grille':mat('grille',0x3b3e42,rough=.4,metal=.4)}
    for n,m in new.items():
        if n not in kind: continue
        for i in range(len(kind[n].data.materials)): kind[n].data.materials[i]=m
    if not TIAGO: grey_doors(kind,silver)
    for n,o in kind.items():
        if 'Plate' in n: o.hide_render=True
    # the boot-lid script of the model's home market goes, the logo stays
    if not TIAGO:
     o=kind['ChromeBadges']; me=o.data; M=o.matrix_world; import bmesh; bm=bmesh.new(); bm.from_mesh(me)
     bmesh.ops.delete(bm,geom=[f for f in bm.faces if (lambda c:c.y>1.4 and abs(c.x)>.2)(M@f.calc_center_median())],context='FACES'); bm.to_mesh(me); bm.free()
    # soft, even studio
    w=bpy.data.worlds.new('w'); s.world=w; w.use_nodes=True; w.node_tree.nodes['Background'].inputs[0].default_value=(.93,.96,1,1); w.node_tree.nodes['Background'].inputs[1].default_value=.5
    def area(loc,size,power,to=(0,0,.6)):
        a=bpy.data.lights.new('a','AREA'); a.shape='RECTANGLE'; a.size,a.size_y=size; a.energy=power; q=bpy.data.objects.new('a',a); q.location=loc; q.rotation_euler=(Vector(to)-Vector(loc)).to_track_quat('-Z','Y').to_euler(); s.collection.objects.link(q)
    area((0,0,6.5),(5,8),330); area((-6,-4,4),(4,5),190); area((5,6,4),(4,5),150)
    bpy.ops.mesh.primitive_plane_add(size=40); f=bpy.context.object; f.is_shadow_catcher=True; f.name='floor'
    cd=bpy.data.cameras.new('c'); cam=bpy.data.objects.new('c',cd); s.collection.objects.link(cam); s.camera=cam; cd.angle=math.radians(26); cd.sensor_fit='HORIZONTAL'
    return s,kind,root,cam
# front 0 .. behind 64 .. top 92
POSE={'front':(40,17,11.2,(.0,0,.62)),'behind':(180,21,10.0,(0,0,.72)),'top':(180,89.5,14.6,(0,0,.4))}
def L(a,b,t): return a+(b-a)*t
def look(cam,f):
    if f<=64: a,b,t=POSE['front'],POSE['behind'],f/64
    else: a,b,t=POSE['behind'],POSE['top'],(f-64)/28
    az,el,d=(L(a[i],b[i],t) for i in range(3)); c=Vector([L(a[3][i],b[3][i],t) for i in range(3)]); az=math.radians(az); el=math.radians(el)
    v=Vector((math.sin(az)*math.cos(el),-math.cos(az)*math.cos(el),math.sin(el))); cam.location=c+v*d
    z=v; up=Vector((-math.sin(az)*math.sin(el),math.cos(az)*math.sin(el),math.cos(el))); x=up.cross(z); cam.matrix_world=Matrix((( *x,0),(*up,0),(*z,0),(0,0,0,1))).transposed(); cam.matrix_world.translation=c+v*d
def shot(s,path,w,h): s.render.resolution_x=w; s.render.resolution_y=h; s.render.resolution_percentage=100; s.render.filepath=path; t=time.time(); bpy.ops.render.render(write_still=True); print('SHOT',path,round(time.time()-t,1),flush=True)

# ---- extra layers
def ghost(kind):
    m=bpy.data.materials.new('ghost'); m.use_nodes=True; nt=m.node_tree; nt.nodes.clear(); o=nt.nodes.new('ShaderNodeOutputMaterial'); mx=nt.nodes.new('ShaderNodeMixShader'); tr=nt.nodes.new('ShaderNodeBsdfTransparent'); df=nt.nodes.new('ShaderNodeBsdfPrincipled'); df.inputs['Base Color'].default_value=lin(0xb9bec4); df.inputs['Roughness'].default_value=.4
    lw=nt.nodes.new('ShaderNodeLayerWeight'); lw.inputs[0].default_value=.35; r=nt.nodes.new('ShaderNodeMapRange'); r.inputs['To Min'].default_value=.03; r.inputs['To Max'].default_value=.6; nt.links.new(lw.outputs['Facing'],r.inputs['Value']); nt.links.new(r.outputs[0],mx.inputs[0]); nt.links.new(tr.outputs[0],mx.inputs[1]); nt.links.new(df.outputs[0],mx.inputs[2]); nt.links.new(mx.outputs[0],o.inputs[0])
    for n,k in kind.items():
        if n in('Interior','Seats','Misc1','Interior1_','Brakes'): k.hide_render=True
        elif n not in ('Tires','Rims1','Rims2'):
            for i in range(len(k.data.materials)): k.data.materials[i]=m
SX,SY,DY,CZ=(.86,.74,.2,.28) if TIAGO else (1,1,0,.31) # how much narrower, shorter and further back the pack is
CELL=[((c-2.5)*.225*SX,-((r-7)*.152-.02)*SY+DY,CZ) for r in range(15) for c in range(6)] # rear first
def pack():
    out=[]; ms={}
    for on in (0,1):
        m=mat('cell%d'%on,0x1fa463 if on else 0x8b9096,rough=.45,emit=.35 if on else 0); g=[]
        for x,y,z in CELL:
            bpy.ops.mesh.primitive_cube_add(size=1,location=(x,y,z)); q=bpy.context.object; q.scale=(.2*SX,.128*SY,.14); b=q.modifiers.new('b','BEVEL'); b.width=.012; b.segments=3; q.data.materials.append(m); g.append(q)
        bpy.ops.mesh.primitive_cube_add(size=1,location=(0,.02*SY+DY,CZ-.095)); t=bpy.context.object; t.scale=(1.46*SX,2.42*SY,.05); t.data.materials.append(mat('tray%d'%on,0x5c6167,rough=.5,metal=.3)); g.append(t); out.append(g)
    return out
CAB=[(.31,-2.02,.74),(.33,-2.2,.73),(.3,-2.42,.5),(.12,-2.62,.12),(-.25,-2.85,.025),(-1.1,-3.2,.025),(-2.2,-3.35,.025),(-3.4,-3.3,.025),(-4.6,-3.1,.025)]
if TIAGO: CAB=[(.77,1.365,.84),(.96,1.365,.83),(1.13,1.36,.6),(1.2,1.25,.18),(1.3,1.0,.025),(1.4,.2,.025),(1.25,-1.6,.025),(.3,-2.9,.025),(-1.1,-3.25,.025),(-2.6,-3.3,.025),(-4.6,-3.1,.025)]
def cable(s):
    cu=bpy.data.curves.new('cab','CURVE'); cu.dimensions='3D'; cu.bevel_depth=.026; cu.bevel_resolution=6; cu.resolution_u=24; sp=cu.splines.new('NURBS'); sp.points.add(len(CAB)-1); sp.use_endpoint_u=True; sp.order_u=4
    for p,c in zip(sp.points,CAB): p.co=(*c,1)
    o=bpy.data.objects.new('cab',cu); cu.materials.append(mat('cabm',0x2a2d31,rough=.55)); s.collection.objects.link(o)
    bpy.ops.mesh.primitive_cylinder_add(radius=.062,depth=.24,location=(.84,1.365,.84) if TIAGO else (.31,-2.1,.74),rotation=(0,math.pi/2,0) if TIAGO else (math.pi/2,0,0)); g=bpy.context.object; b=g.modifiers.new('b','BEVEL'); b.width=.02; b.segments=4; g.data.materials.append(mat('gun',0x1d1f22,rough=.4))
    for p in g.data.polygons: p.use_smooth=True
    return [o,g]
def proj(s,cam,p):
    from bpy_extras.object_utils import world_to_camera_view as w
    bpy.context.view_layer.update(); v=w(s,cam,Vector(p)); return round(v.x,4),round(1-v.y,4)
def layers(s,kind,cam,out,w,h):
    import json
    body=[k for n,k in kind.items() if 'Plate' not in n]; floor=bpy.data.objects['floor']
    s.render.resolution_x=w; s.render.resolution_y=h
    look(cam,92); shot(s,out+'/top.png',w,h)
    look(cam,64); shot(s,out+'/behind.png',w,h)
    # brake lights alone
    t=kind['Tailights_Glass']; old=t.data.materials[0]; lit=mat('lit',0xff1a22,rough=.3,emit=1.6)
    for i in range(len(t.data.materials)): t.data.materials[i]=lit
    floor.hide_render=True
    for k in body: k.is_holdout=k is not t
    shot(s,out+'/brake.png',w,h)
    for k in body: k.is_holdout=False
    for i in range(len(t.data.materials)): t.data.materials[i]=old
    floor.hide_render=False
    look(cam,0); shot(s,out+'/front.png',w,h)
    for k in body: k.visible_camera=False
    shot(s,out+'/shadow.png',w,h)
    for k in body: k.visible_camera=True
    cb=cable(s)
    for k in body: k.is_holdout=True; k.visible_shadow=False
    shot(s,out+'/cable.png',w,h)
    for k in body: k.is_holdout=False; k.visible_shadow=True
    for c in cb: c.hide_render=True
    floor.hide_render=True; ghost(kind); n=s.cycles.samples; s.cycles.samples=280 if w>500 else 64; s.cycles.use_adaptive_sampling=False; s.cycles.transparent_max_bounces=32; s.cycles.max_bounces=2; shot(s,out+'/ghost.png',w,h); s.cycles.samples=n; s.cycles.max_bounces=5
    for k in body: k.hide_render=True
    ps=pack()
    for on in (0,1):
        for q in ps[1-on]: q.hide_render=True
        for q in ps[on]: q.hide_render=False
        shot(s,out+'/pack%d.png'%on,w,h)
    # points on the picture: cable, and the top face of every cell
    dg=bpy.context.evaluated_depsgraph_get(); from mathutils import geometry
    me=cb[0].copy(); cd=cb[0].data.copy(); cd.bevel_depth=0; me.data=cd; s.collection.objects.link(me); bpy.context.view_layer.update(); ev=me.evaluated_get(bpy.context.evaluated_depsgraph_get()).to_mesh()
    pts=[tuple(v.co) for v in ev.vertices]
    json.dump({'cable':[proj(s,cam,p) for p in pts[::6 if not TIAGO else max(1,len(pts)//40)]],'cells':[[proj(s,cam,(x+a*.1*SX,y+b*.064*SY,z+.07)) for a,b in((-1,1),(1,1),(1,-1),(-1,-1))] for x,y,z in CELL]},open(out+'/points.json','w'))

if __name__ == '__main__':
    glb, out = sys.argv[1], sys.argv[2]
    for d in ('hi', 'path'): os.makedirs(f'{out}/{d}', exist_ok=True)
    s,kind,root,cam=build(glb,32); layers(s,kind,cam,out+'/hi',1440,1152)
    s,kind,root,cam=build(glb,18)
    for i in range(133): look(cam,i/96*64 if i<=96 else 64+(i-96)/36*28); shot(s,f'{out}/path/{i:03d}.png',960,768)
