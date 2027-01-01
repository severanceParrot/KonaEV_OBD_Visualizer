"""Where the paint is in render.py's and scene.py's pictures, white on black, so the app can recolour it. Same cameras; a minute or two.

    python mask.py kona.glb out/      # then: python masks.py
"""
import os, sys
import bpy
from render import build, look, shot, lin, TIAGO
from scene import cam_at, CHASE, XRAY, FRONT, POSE, N1, N2
glb,out=sys.argv[1:3]; only=sys.argv[3:]; os.makedirs(out,exist_ok=True)
s,kind,root,cam=build(glb,8); s.cycles.use_denoising=False; s.cycles.use_adaptive_sampling=False; s.cycles.max_bounces=0; bpy.data.objects['floor'].hide_render=True
s.world.node_tree.nodes['Background'].inputs[1].default_value=0
for o in s.objects: o.hide_render=o.hide_render or o.type=='LIGHT'
def flat(v,tex=None):
    m=bpy.data.materials.new('flat'); m.use_nodes=True; nt=m.node_tree; nt.nodes.clear(); e=nt.nodes.new('ShaderNodeEmission'); o=nt.nodes.new('ShaderNodeOutputMaterial'); nt.links.new(e.outputs[0],o.inputs[0]); e.inputs[0].default_value=(v,v,v,1)
    if tex: # the Kona's doors: their paint is the blue in the picture
        t=nt.nodes.new('ShaderNodeTexImage'); t.image=tex; sep=nt.nodes.new('ShaderNodeSeparateColor'); nt.links.new(t.outputs[0],sep.inputs[0]); a=nt.nodes.new('ShaderNodeMath'); a.operation='SUBTRACT'; nt.links.new(sep.outputs['Blue'],a.inputs[0]); nt.links.new(sep.outputs['Red'],a.inputs[1])
        g=nt.nodes.new('ShaderNodeMath'); g.operation='GREATER_THAN'; g.inputs[1].default_value=.04; nt.links.new(a.outputs[0],g.inputs[0]); nt.links.new(g.outputs[0],e.inputs[0])
    return m
door=None
if not TIAGO: door=flat(1,next(n.image for n in kind['Doors'].data.materials[0].node_tree.nodes if n.type=='TEX_IMAGE' and n.outputs[0].links and any(l.to_node.type=='SEPARATE_COLOR' for l in n.outputs[0].links)))
white,black=flat(1),flat(0); PAINT={'CeramicBlue'} if TIAGO else {'CeramicBlue','Mirrors','lambert2'}
for n,o in kind.items():
    if n=='HeadLightsGlass': o.hide_render=True
    for i in range(len(o.data.materials)): o.data.materials[i]=door if n=='Doors' and door else white if n in PAINT else black
def do(n,w,h):
    if not only or n in only: shot(s,f'{out}/{n}.png',w,h)
for n,f in (('front',0),('behind',64),('top',92)): look(cam,f); do(n,1440,1152)
for i in range(133): look(cam,i/96*64 if i<=96 else 64+(i-96)/36*28); do('f%03d'%i,960,768)
for n,p in (('chase',CHASE),('xray',XRAY)): cam_at(cam,p,p,0); do(n,1080,864)
for i in range(N1+N2+1): cam_at(cam,FRONT,CHASE,i/N1) if i<=N1 else cam_at(cam,CHASE,XRAY,(i-N1)/N2); do('s%02d'%i,960,768)
