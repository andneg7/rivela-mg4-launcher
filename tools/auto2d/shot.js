const {chromium}=require('playwright');
(async()=>{
  const jobs=JSON.parse(process.argv[2]);
  const b=await chromium.launch({args:['--use-gl=angle','--use-angle=swiftshader','--enable-unsafe-swiftshader','--ignore-gpu-blocklist']});
  for(const j of jobs){
    const p=await b.newPage({viewport:{width:j.w,height:j.h}});
    p.on('console',m=>{if(m.type()==='error')console.log('ERR',m.text())});
    p.on('pageerror',e=>console.log('PAGEERR',e.message));
    await p.goto('http://127.0.0.1:8765/'+(j.page||'index.html')+'?'+new URLSearchParams(j.q).toString());
    await p.waitForFunction('window.__done===true',null,{timeout:600000});
    const data=await p.evaluate(()=>document.querySelector('canvas').toDataURL('image/png'));
    require('fs').writeFileSync(j.out,Buffer.from(data.split(',')[1],'base64'));
    const pl=await p.evaluate(()=>window.__plate||null); if(pl) require('fs').writeFileSync(j.out+'.plate.json',JSON.stringify(pl));
    const wp=await p.evaluate(()=>window.__wheelPx||null); if(wp) require('fs').writeFileSync(j.out+'.wheels.json',JSON.stringify(wp));
    const pr=await p.evaluate(()=>window.__plateR||null); if(pr) require('fs').writeFileSync(j.out+'.plateR.json',JSON.stringify(pr));
    await p.close(); console.log('ok',j.out);
  }
  await b.close();
})();
