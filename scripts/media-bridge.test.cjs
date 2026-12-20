const assert = require("node:assert/strict");
const vm = require("node:vm");
const fs = require("node:fs");
const sent = [], resources=[];
let scan;
const main = {currentSrc:"https://media.test/720.mp4",readyState:2,videoWidth:1280,videoHeight:720,
  dataset:{}, closest:()=>null, paused:false, duration:90};
const players = [main, {...main, currentSrc:"https://ad.test/a.mp4",closest:()=>true}, {...main, currentSrc:"https://media.test/protected.mp4", mediaKeys:{}}];
vm.runInNewContext(fs.readFileSync("app/src/main/assets/media-bridge/media.js","utf8"), {
  URL, performance:{getEntriesByType:()=>resources}, document:{baseURI:"https://media.test/page",querySelector:s=>s.includes("image")?{content:"/poster.jpg"}:null,
  querySelectorAll:()=>players,createElement:()=>({getContext:()=>({drawImage(){}}),toDataURL:()=>"data:image/jpeg;base64,YWJj"}),
  addEventListener(){}}, navigator:{userAgent:"test"},setInterval:f=>{scan=f},
  browser:{runtime:{sendNativeMessage:async(_,p)=>sent.push(p.media)}}
});
scan();
assert.equal(sent.length,1);
assert.equal(sent[0].length,1);
assert.equal(sent[0][0].poster,"https://media.test/poster.jpg");
assert.match(sent[0][0].frame,/^data:image/);
main.currentSrc="https://media.test/1080.mp4";
main.videoHeight=1080;
scan();
assert.deepEqual(sent.map(m=>m[0].height),[720,1080]);
players.pop();
const many=Array.from({length:85},(_,i)=>({name:"https://media.test/"+i+".mp4"}));
resources.push(...many,many[0],{name:"https://media.test/segment-4.mp4"},{name:"https://ad.test/a.mp4"});
main.querySelectorAll=()=>[{src:"https://media.test/alt.webm"}];
scan();
assert.equal(sent.flat().length,88);
scan();
assert.equal(sent.flat().length,88);
