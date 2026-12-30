"""Turns the petrol Tiago into the EV, ready for render.py and scene.py: teal body, black roof, spoiler and mirrors, blue line under the grille.

    python tiago.py tata_tiago.glb tiago-ev.glb

tata_tiago.glb is "Tata Tiago" by BHP3D, model and textures by RAY GAMER X, on Sketchfab (CC BY 4.0). It isn't in this repository.
Its material names become the Kona's, so the same scripts light and paint both. Same frame too: front to -Y, 1 unit = render.py's K metres.
"""
import bpy, bmesh, sys, math
from mathutils import Matrix, Vector
src,dst=sys.argv[1:3]; LONG=3.769; K=4.18
bpy.ops.wm.read_factory_settings(use_empty=True); bpy.ops.import_scene.gltf(filepath=src)
ob=[o for o in bpy.context.scene.objects if o.type=='MESH' and not o.name.startswith('tank')] # tank = the exhaust
P=[o.matrix_world@Vector(c) for o in ob for c in o.bound_box if o.name.startswith(('chassis_primary','wheel'))]
lo=Vector(map(min,*P)); hi=Vector(map(max,*P)); k=LONG/(hi.y-lo.y); mid=(lo+hi)/2
TO=Matrix.Rotation(math.pi,4,'Z')@Matrix.Scale(k,4)@Matrix.Translation((-mid.x,-mid.y,-lo.z)) # metres, wheels on 0
def kind(o,m,lo,hi,area):
    """What a connected piece is, from its material and where it sits (metres; front is -y, left is +x)."""
    wheel=o.startswith('wheel'); side=max(abs(lo.x),abs(hi.x)); inside=min(abs(lo.x),abs(hi.x)) if lo.x*hi.x>0 else 0
    if wheel: return {'chassis.1':'Tires','stea.9':'Rims2'}.get(m,'Rims1')
    if m=='primary': return 'Roof' if lo.z>1.4 else 'Mirrors' if inside>.7 and lo.z>1.0 and hi.z<1.25 and hi.y-lo.y<.3 else 'CeramicBlue'
    if m=='glass': return 'HeadLightsGlass' if hi.y<-1 and hi.z<.95 else 'Windows'
    if m=='glass.001': return 'Tailights_Glass'
    if m=='ste.3' and area>.1*k*k: return 'EVLine'
    if o.startswith('headligh') and m in('ste.2','chassis.2'): return 'Drl'
    if 'light' in m: return 'Lamps'
    if m in('ste.3','boot.2'): return 'ChromeBadges' if side<.1 or lo.y>1.8 else 'Grille'
    if m in('chassis.1','chassis.2') and (o.startswith(('headligh','back')) or hi.y<-1.45 or lo.y>1.45 or hi.z<.45 or side>.77 and m=='chassis.1' or o.startswith(('door','boot')) and m=='chassis.1' or area>1): return 'BlackTrims'
    return 'Interior'
parts={}
for o in ob:
    m=o.data.materials[0].name; bm=bmesh.new(); bm.from_mesh(o.data); bm.transform(TO@o.matrix_world); bm.verts.ensure_lookup_table()
    # pieces that touch; corners split for shading count as touching
    key={}; par=list(range(len(bm.verts)))
    def root(i):
        while par[i]!=i: par[i]=par[par[i]]; i=par[i]
        return i
    for v in bm.verts:
        q=tuple(round(c/.0005) for c in v.co); j=key.setdefault(q,v.index); par[root(v.index)]=root(j)
    for e in bm.edges: par[root(e.verts[0].index)]=root(e.verts[1].index)
    g={}
    for f in bm.faces: g.setdefault(root(f.verts[0].index),[]).append(f)
    ix={}; names=[]
    for fs in g.values():
        vs=[v.co for f in fs for v in f.verts]; a=Vector(map(min,*vs)) if len(vs)>1 else vs[0]; b=Vector(map(max,*vs))
        n=kind(o.name,m,a,b,sum(f.calc_area() for f in fs))
        for f in fs:
            c=f.calc_center_median()
            w='Roof' if n=='CeramicBlue' and o.name.startswith('boot') and c.z>1.40 else n # the spoiler is part of the boot lid
            if w not in ix: ix[w]=len(names); names.append(w)
            f.material_index=ix[w]
    old=o.data.materials[0]; o.data.materials.clear(); bm.to_mesh(o.data); bm.free() # clearing resets which face has which
    for n in names:
        x=parts.get(n+old.name if n=='Lamps' else n)
        if x is None: x=old.copy(); x.name='EV_'+(n if n!='Lamps' else 'Lamps_'+old.name); parts[n+old.name if n=='Lamps' else n]=x
        o.data.materials.append(x)
    o.parent=None; o.matrix_world=Matrix.Diagonal((1/K,)*3+(1,))@Matrix.Translation((0,0,-.1903*K))
for o in list(bpy.context.scene.objects):
    if o not in ob: bpy.data.objects.remove(o)
bpy.ops.object.select_all(action='SELECT'); bpy.context.view_layer.objects.active=ob[0]
bpy.ops.object.join(); bpy.ops.object.transform_apply(); bpy.ops.object.mode_set(mode='EDIT'); bpy.ops.mesh.separate(type='MATERIAL'); bpy.ops.object.mode_set(mode='OBJECT')
for o in bpy.context.scene.objects: print('PART',o.data.materials[0].name,len(o.data.polygons),[round(v*K,2) for v in o.dimensions])
bpy.ops.export_scene.gltf(filepath=dst,export_format='GLB')
