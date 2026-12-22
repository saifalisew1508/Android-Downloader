const vm=require("node:vm"),assert=require("node:assert/strict"),fs=require("node:fs");
const src=fs.readFileSync('app/src/main/assets/media-bridge/feed.js','utf8');
let players=[],timer,report;
const ctx={URL,innerWidth:400,innerHeight:800,navigator:{userAgent:'fixture'},location:new URL('https://example.org/shorts/1'),
 document:{baseURI:'https://example.org/',title:'Item',addEventListener(){},querySelectorAll:s=>s==='video'?players:[]},
 browser:{runtime:{sendNativeMessage:async(_,m)=>{report=m.windowInfo}}},setInterval:f=>timer=f,setTimeout:f=>f(),window:{}};
ctx.window.top=ctx.window;
function video(id,i=0){
 return {currentSrc:'https://cdn.example.org/'+id+'.mp4',paused:i!==0,readyState:3,closest:()=>null,getAttribute:()=>null,
 getBoundingClientRect:()=>({left:0,right:400,height:800,top:i*800,bottom:(i+1)*800})}
}
vm.runInNewContext(src,ctx);
players=Array.from({length:7},(_,i)=>video(i,i-3));timer();
assert.equal(report.media.map(x=>x.slot).join(','),'0,-1,-2,1,2');
assert.equal(report.media[0].url,players[3].currentSrc);
players=[video(4)];timer();assert.equal(report.media[1].url,video(3).currentSrc);
players=[video(5)];timer();assert.equal(report.media[2].url,video(3).currentSrc);
players=[{...video(6),mediaKeys:{}}];timer();assert(report.missing&&!report.media.some(x=>x.slot===0));
players=[{...video(7),currentSrc:'blob:https://example.org/123'}];timer();assert(report.missing);
players=[];timer();assert(!report.video);
console.log("Five player order, recycled DOM, protected media, blob and empty pages passed");
