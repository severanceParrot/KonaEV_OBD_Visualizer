// runs in the page: paint, battery pack, cable, floor, stations
(()=>{const {T,s,car,mats,rimA,rimB}=window;
const PH={};const swap=(n,o)=>{const m=mats[n];const p=new T.MeshPhysicalMaterial({color:m.color,map:m.map,transparent:m.transparent,opacity:m.opacity,side:m.side,...o});p.name=n;PH[n]=p;p.userData.u={value:0};p.onBeforeCompile=h=>{h.uniforms.uX=p.userData.u;h.fragmentShader='uniform float uX;\n'+h.fragmentShader.replace('#include <dithering_fragment>',`#include <dithering_fragment>
 float fr=pow(1.-abs(dot(normalize(vViewPosition),normal)),2.2);
 gl_FragColor=vec4(mix(gl_FragColor.rgb,vec3(.62,.92,.95),uX*.75),gl_FragColor.a*mix(1.,.035+.6*fr,uX));`)};
car.traverse(x=>{if(!x.isMesh)return;const nm=(x.material.name.match(/EV_(.*)$/)||[,x.material.name])[1];if(nm===n)x.material=p});return p};
const grey=(map,gain)=>{const i=map.image,c=document.createElement('canvas');c.width=i.width;c.height=i.height;const g=c.getContext('2d');g.drawImage(i,0,0);const d=g.getImageData(0,0,c.width,c.height),a=d.data;for(let k=0;k<a.length;k+=4){let v=(a[k]*.3+a[k+1]*.59+a[k+2]*.11);const blue=a[k+2]-a[k];v=blue>18?Math.min(255,v*gain):v;a[k]=a[k+1]=a[k+2]=v}g.putImageData(d,0,0);const t=new T.CanvasTexture(c);t.flipY=map.flipY;t.wrapS=map.wrapS;t.wrapT=map.wrapT;t.colorSpace=T.SRGBColorSpace;return t};
const paint={metalness:.72,roughness:.3,clearcoat:1,clearcoatRoughness:.06};
const TEAL=0x4d8798;swap('CeramicBlue',{...paint,color:TEAL});for(const n of ['Roof','Mirrors'])swap(n,{...paint,color:0x101113});
swap('Windows',{color:0x07090b,opacity:.9,transparent:true,roughness:.05,metalness:.2,clearcoat:1});swap('HeadLightsGlass',{color:0xffffff,opacity:.16,transparent:true,roughness:.04,clearcoat:1});
swap('Tailights_Glass',{color:0x8a0a10,opacity:.75,transparent:true,roughness:.08,emissive:0xff1020,emissiveIntensity:.35});
swap('Rims1',{color:0xb4b8bc,metalness:.9,roughness:.3});swap('Rims2',{color:0x34373b,metalness:.8,roughness:.35});swap('ChromeBadges',{color:0xc6cace,metalness:1,roughness:.15});
swap('BlackTrims',{color:0x101113,roughness:.9,specularIntensity:.3});swap('Tires',{color:0x0d0d0e,roughness:.85});swap('Grille',{color:0x3b3e42,metalness:.6,roughness:.4});
swap('EVLine',{color:0x000000,roughness:.8,specularIntensity:.1,emissive:0x0a9cff,emissiveIntensity:1.7});swap('Drl',{color:0xf2f5f7,roughness:.3,emissive:0xffffff,emissiveIntensity:.35});
for(const n in PH)if(/Roof|Mirrors|EVLine|Drl|Grille|Badges|Rims|CeramicBlue|BlackTrims|Tires/.test(n))PH[n].map=null;
car.traverse(x=>{if(x.isMesh&&/Plate/.test(x.material.name))x.visible=false});
window.PH=PH;
// floor: soft contact shadow plus coloured pool of light
const rad=(stops)=>{const c=document.createElement('canvas');c.width=c.height=256;const g=c.getContext('2d'),q=g.createRadialGradient(128,128,0,128,128,128);stops.forEach(([a,b])=>q.addColorStop(a,b));g.fillStyle=q;g.fillRect(0,0,256,256);return new T.CanvasTexture(c)};
const glow=new T.Mesh(new T.PlaneGeometry(9,11),new T.MeshBasicMaterial({map:rad([[0,'rgba(255,255,255,.55)'],[.45,'rgba(255,255,255,.2)'],[1,'rgba(255,255,255,0)']]),transparent:true,depthWrite:false}));glow.rotation.x=-Math.PI/2;glow.position.y=-.012;glow.renderOrder=-2;s.add(glow);
const sh=new T.Mesh(new T.PlaneGeometry(2.55,4.7),new T.MeshBasicMaterial({map:rad([[0,'rgba(0,0,0,.95)'],[.55,'rgba(0,0,0,.8)'],[1,'rgba(0,0,0,0)']]),transparent:true,depthWrite:false}));sh.rotation.x=-Math.PI/2;sh.position.y=-.006;sh.renderOrder=-1;s.add(sh);
// battery pack: 10 modules across the floor, each nine cells
const pack=new T.Group();const cells=[];const cg=new T.BoxGeometry(.19,.14,.118);
for(let row=0;row<15;row++)for(let col=0;col<6;col++){const m=new T.Mesh(cg,new T.MeshStandardMaterial({color:0x0b3a2a,emissive:0x2ee59d,emissiveIntensity:0,transparent:true,opacity:0,roughness:.4}));m.position.set((col-2.5)*.225,.31,(row-7)*.152-.02);cells.push(m);pack.add(m)}
const tray=new T.Mesh(new T.BoxGeometry(1.46,.05,2.42),new T.MeshStandardMaterial({color:0x9aa3aa,transparent:true,opacity:0,metalness:.8,roughness:.4}));tray.position.set(0,.215,-.02);pack.add(tray);pack.scale.set(.86,1,.74);pack.position.set(0,-.03,-.2);s.add(pack);
// cable
const P=[[.79,.84,-1.365],[.96,.83,-1.365],[1.13,.6,-1.4],[1.3,.22,-1.5],[1.55,.035,-1.6],[2.1,.03,-1.75],[2.9,.03,-1.6],[4.4,.03,-1.2]].map(p=>new T.Vector3(...p));
const curve=new T.CatmullRomCurve3(P);const pc=document.createElement('canvas');pc.width=256;pc.height=4;const pg=pc.getContext('2d'),q=pg.createLinearGradient(0,0,256,0);q.addColorStop(0,'#0c2');q.addColorStop(0,'#04140d');q.addColorStop(.6,'#04140d');q.addColorStop(.9,'#fff');q.addColorStop(1,'#04140d');pg.fillStyle=q;pg.fillRect(0,0,256,4);
const pulse=new T.CanvasTexture(pc);pulse.wrapS=T.RepeatWrapping;pulse.repeat.set(5,1);
const cable=new T.Mesh(new T.TubeGeometry(curve,220,.021,12),new T.MeshStandardMaterial({color:0x1b1f22,roughness:.4,emissive:0x2ee59d,emissiveMap:pulse,emissiveIntensity:1.5,transparent:true}));
cable.material.onBeforeCompile=h=>{h.fragmentShader=h.fragmentShader.replace('#include <dithering_fragment>','#include <dithering_fragment>\n gl_FragColor.a*=smoothstep(4.2,2.0,vW.x);').replace('void main() {','varying vec3 vW;\nvoid main() {');h.vertexShader=h.vertexShader.replace('void main() {','varying vec3 vW;\nvoid main() {\n vW=position;')};
const gun=new T.Mesh(new T.CapsuleGeometry(.055,.13,6,16),new T.MeshPhysicalMaterial({color:0x202428,roughness:.35,clearcoat:.6}));gun.rotation.z=Math.PI/2;gun.position.set(.89,.84,-1.365);
const ring=new T.Mesh(new T.TorusGeometry(.085,.012,12,40),new T.MeshBasicMaterial({color:0x5cffbf}));ring.rotation.y=Math.PI/2;ring.position.set(.805,.84,-1.365);const plug=new T.Group();plug.add(cable,gun,ring);s.add(plug);
const D=Math.PI/180;const A={
 home:{az:34,el:9,d:9.6,t:[0,.62,0],fov:26,a:[0x8fb4ff,26],b:[0xfff0dd,20],g:[0x8fa3bd,.22],x:0},
 charge:{az:27,el:7,d:5.7,t:[.18,.62,1.55],fov:26,a:[0x2ee59d,60],b:[0x2ee59d,34],g:[0x2ee59d,.5],x:0},
 battery:{az:78,el:17,d:10.6,t:[0,.6,.1],fov:26,a:[0x2ee59d,30],b:[0x39c6ff,34],g:[0x22c98b,.4],x:1},
 tyres:{az:180,el:89.6,d:12.4,t:[0,.3,0],fov:26,a:[0xff8a3d,44],b:[0xff5a2e,36],g:[0xff8a3d,.4],x:0},
 drive:{az:180,el:17,d:10.4,t:[0,.75,0],fov:26,a:[0x7fb0ff,22],b:[0x7fb0ff,22],g:[0x4c8dff,.5],x:0},
 service:{az:146,el:15,d:9.7,t:[0,.62,0],fov:26,a:[0xff8a3d,50],b:[0xffb36b,40],g:[0xff8a3d,.42],x:0}};
window.A2=A;window.cable2=curve;const L=(a,b,t)=>a+(b-a)*t,col=(a,b,t)=>new T.Color(a).lerp(new T.Color(b),t);
rimA.position.set(-3.4,2.4,-2.6);rimB.position.set(3.6,1.6,-3);
window.frame=(from,to,t,o={})=>{const a=A[from],b=A[to];const az=(L(a.az,b.az,t)+(o.az||0))*D,el=L(a.el,b.el,t)*D,d=L(a.d,b.d,t)+Math.sin(t*Math.PI)*(o.push||0);const c=a.t.map((v,i)=>L(v,b.t[i],t));
 rimA.color=col(a.a[0],b.a[0],t);rimA.intensity=L(a.a[1],b.a[1],t);rimB.color=col(a.b[0],b.b[0],t);rimB.intensity=L(a.b[1],b.b[1],t);
 glow.material.color=col(a.g[0],b.g[0],t);glow.material.opacity=L(a.g[1],b.g[1],t)*(o.noglow?0:1);sh.visible=!o.noglow;const pv=from==='doors'?0:/drive|doors|boot/.test(to)?Math.max(0,1-t*3):1;plug.visible=!o.noplug&&pv>0;cable.material.opacity=pv;gun.material.transparent=ring.material.transparent=true;gun.material.opacity=ring.material.opacity=pv;pulse.offset.x=(o.p||0);
 const x=L(a.x,b.x,t),fx=Math.max(0,Math.min(1,(x-.25)/.75));
 for(const n in PH){const m=PH[n];if(m._o===undefined)m._o=m.opacity;m.userData.u.value=/Tires|Rims/.test(n)?fx*.55:fx;m.transparent=m._o<1||fx>0;m.depthWrite=fx<.05||/Tires|Rims/.test(n)}
 car.traverse(q=>{if(q.isMesh&&!PH[q.material.name]&&!/Plate/.test(q.material.name)){q.visible=fx<.5}});
 cells.forEach((m,i)=>{const row=Math.floor(i/6);const on=Math.max(0,Math.min(1,fx*2.2-(14-row)/14*1.1));m.material.opacity=fx;m.material.emissiveIntensity=window.cellMode?window.cellMode(i):on*(.28+.5*Math.max(0,Math.sin((row/15+(o.p||0))*6.283)))});tray.material.opacity=fx*.8;pack.visible=fx>0;
 shot([c[0]+d*Math.cos(el)*Math.sin(az),c[1]+d*Math.sin(el),c[2]+d*Math.cos(el)*Math.cos(az)],c,L(a.fov,b.fov,t))};
})()
