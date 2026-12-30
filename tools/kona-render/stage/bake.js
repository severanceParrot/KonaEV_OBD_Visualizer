// The Tiago on the phone, the pictures Stage.kt plays. In a folder with these files, tiago-ev.glb and `npm i three@0.170 playwright`: mkdir /tmp/stage; node bake.js a; node bake.js b; then fade.py
const {chromium}=require('playwright');const http=require('http'),fs=require('fs');const what=process.argv[2],port={a:8161,b:8162}[what];
const srv=http.createServer((q,a)=>{const f=__dirname+q.url.split('?')[0];if(!fs.existsSync(f)){a.writeHead(404);return a.end()}a.writeHead(200,{'content-type':f.endsWith('js')?'text/javascript':f.endsWith('html')?'text/html':'application/octet-stream'});fs.createReadStream(f).pipe(a)}).listen(port);
(async()=>{const b=await chromium.launch({args:['--use-gl=angle','--use-angle=swiftshader','--enable-unsafe-swiftshader']});const p=await b.newPage({viewport:{width:780,height:800}});p.on('pageerror',e=>console.log(e.message));
await p.goto(`http://localhost:${port}/scene.html`);await p.waitForFunction('window.ready',null,{timeout:90000});for(const f of ['setup.js','charge.js'])await p.addScriptTag({path:f});await p.evaluate(()=>r.setSize(680,697));
const out='/tmp/stage/',z=i=>String(i).padStart(2,'0');const save=async(n,...a)=>{const u=await p.evaluate(a=>{frame2(...a);return c.toDataURL('image/webp',.72)},a);fs.writeFileSync(out+n+'.webp',Buffer.from(u.split(',')[1],'base64'))};
const go=async(n,k)=>{for(let i=1;i<=k;i++)await save(n+z(i),'home',n,i/k,{push:n==='tyres'?0:.5,noplug:n==='charge'?0:1})};
if(what==='a'){await save('turn00','home','home',0,{noplug:1});await save('plug00','home','home',0,{});await go('charge',30);for(let i=0;i<24;i++)await save('cl'+z(i),'home','charge',1,{p:i/24})}
else{await go('battery',32);for(let i=0;i<16;i++)await save('bl'+z(i),'home','battery',1,{p:i/16,noplug:1});await go('service',30);await go('tyres',36);await p.evaluate(()=>r.setSize(780,800));await save('top','home','tyres',1,{noglow:1,noplug:1})}
console.log(what,'done');await b.close();srv.close()})()
