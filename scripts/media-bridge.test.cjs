const assert = require("node:assert/strict");
const vm = require("node:vm");
const fs = require("node:fs");
const sent = [], resources=[];
let scan, timer, calls=0;
const listeners={};
const doc={hidden:false};
const main = {currentSrc:"https://media.test/720.mp4",readyState:2,videoWidth:1280,videoHeight:720,
  dataset:{}, closest:()=>null, paused:false, duration:90};
const players = [main, {...main, currentSrc:"https://ad.test/a.mp4",closest:()=>true}, {...main, currentSrc:"https://media.test/protected.mp4", mediaKeys:{}}];
vm.runInNewContext(fs.readFileSync("app/src/main/assets/media-bridge/media.js","utf8"), {
  URL, performance:{getEntriesByType:()=>resources}, document:Object.assign(doc,{baseURI:"https://media.test/page",querySelector:s=>s.includes("image")?{content:"/poster.jpg"}:null,
  querySelectorAll:()=>players,createElement:()=>({getContext:()=>({drawImage(){}}),toDataURL:()=>"data:image/jpeg;base64,YWJj"}),
  addEventListener(name,f){listeners[name]=f}}), setTimeout(f){calls++;timer=f}, navigator:{userAgent:"test"},setInterval:f=>{scan=f},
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

doc.hidden=true;
resources.push({name:"https://media.test/new.mp4"});
scan();
listeners.playing();
assert.equal(calls,0);
assert.equal(sent.flat().length,88);
doc.hidden=false;
listeners.visibilitychange();
listeners.playing();
listeners.loadeddata();
assert.equal(calls,1);
timer();
assert.equal(sent.flat().length,89);

// A MediaSource player can expose only a blob URL, with HLS URLs in performance entries.
main.currentSrc="blob:https://media.test/test";
main.querySelectorAll=()=>[];
doc.title="Mountain walk";
const manifest="https://cdn.test/_TPL_.av1.mp4.m3u8";
resources.push({name:manifest});
scan();
const playlist=()=>sent.flat().filter(m=>m.url===manifest).at(-1);
assert.equal(playlist().title,"Mountain walk");
assert.equal(playlist().poster,"https://media.test/poster.jpg");
assert.equal(playlist().hintSeconds,90);
assert.ok(!playlist().playback&&!playlist().height);
assert.match(playlist().frame,/^data:image/);
doc.querySelectorAll=s=>s.startsWith("script")?[{textContent:JSON.stringify({"@graph":[{"@type":"VideoObject",name:"Exact match",contentUrl:manifest,thumbnailUrl:["/cover.jpg"]}]})}]:players;
scan();
assert.equal(playlist().title,"Exact match");
assert.equal(playlist().poster,"https://media.test/cover.jpg");
assert.ok(!playlist().inferred);

// A paused secondary player must not suppress the main title. Skip a black intro.
doc.querySelectorAll=s=>s.startsWith("script")?[]:players;
players.push({...main,currentSrc:"https://media.test/clip.mp4",paused:true,duration:9});
main.currentSrc="https://media.test/634872_720p.mp4";
main.paused=true;
main.currentTime=0;
main.duration=1179;
doc.title="Lakeside trail";
doc.createElement=()=>({getContext:()=>({drawImage(){},getImageData:()=>({data:main.currentTime?[2,2,2,255,...Array(28).fill(0),180,180,180,255]:Array(36).fill(0)})}),toDataURL:()=>"data:image/jpeg;base64,YWJj"});
scan();
const latest=()=>sent.flat().filter(m=>m.url===main.currentSrc).at(-1);
assert.equal(latest().title,"Lakeside trail");
assert.equal(latest().frame,"");
main.currentTime=2;
listeners.timeupdate({target:main});
timer();
assert.match(latest().frame,/^data:image/);

// A shared post can publish the actual file independently of a blob player.
resources.length=0;
players.length=0;
doc.querySelectorAll=()=>[];
doc.querySelector=s=>s.includes('og:video:url')?{content:"https://cdn.test/post.mp4"}:null;
for(const host of ["www.instagram.com","m.facebook.com","www.tiktok.com","x.com","www.reddit.com"]){
  doc.baseURI=doc.URL="https://"+host+"/post/42";
  doc.title=host+" trip";
  scan();
  assert.equal(sent.at(-1)[0].url,"https://cdn.test/post.mp4");
  assert.equal(sent.at(-1)[0].title,doc.title);
}
const previous=sent.length;
doc.baseURI=doc.URL="https://fakex.com/post/42";
scan();
assert.equal(sent.length,previous);

players.push({...main,currentSrc:"blob:https://m.youtube.com/sample"});
doc.baseURI=doc.URL="https://m.youtube.com/shorts/abc";
const row=(file,type,height)=>({url:"https://cdn.googlevideo.com/"+file,mimeType:type+"/mp4",height});
let raw="var ytInitialPlayerResponse = "+JSON.stringify({videoDetails:{videoId:"abc",title:"Sample",lengthSeconds:"10"},
  playabilityStatus:{status:"OK"},streamingData:{formats:[row("full","video",360)],
    adaptiveFormats:[row("picture","video",720),row("sound","audio"),{...row("locked","video",1080),signatureCipher:"unavailable"}]}})+";";
doc.querySelectorAll=s=>s==="video,audio"?players:s.startsWith("script:not")?[{textContent:raw}]:[];
doc.querySelector=()=>null;
scan();
const published=sent.flat().filter(x=>x.published);
assert.equal(published.length,2);
assert.equal(published[1].audioTrack,"https://cdn.googlevideo.com/sound");
assert.ok(!published.some(x=>x.url.endsWith("locked")));
doc.baseURI=doc.URL="https://www.instagram.com/reel/cat/";
raw=JSON.stringify({items:[{code:"dog",video_versions:[{url:"https://cdn.fbcdn.net/dog.mp4"}]},
  {code:"cat",video_versions:[{url:"https://cdn.cdninstagram.com/cat.mp4"},{url:"https://unrelated.test/cat.mp4"}]}]});
scan();
assert.equal(sent.at(-1).length,1);
assert.equal(sent.at(-1)[0].url,"https://cdn.cdninstagram.com/cat.mp4");
console.log("Matched public player data, separate tracks, cipher exclusion and Instagram post isolation passed");

// A portrait video changes files in the same player. Canvas export is unavailable.
doc.baseURI=doc.URL="https://media.test/watch";
doc.querySelector=s=>s.includes("og:image")?{content:"/backup.jpg"}:null;
doc.createElement=()=>({getContext:()=>({drawImage(){throw Error("Unavailable")}})});
const portrait={...main,paused:false,duration:2174,currentSrc:"https://media.test/high.mp4",videoWidth:810,videoHeight:1440,
  poster:"/cover.jpg",querySelectorAll:()=>[{src:"https://media.test/low.mp4",getAttribute:()=>"1080p"},
    {src:"https://media.test/high.mp4",getAttribute:k=>k==="label"?"1440p 2K":null}]};
players.splice(0,players.length,portrait);
scan();
const high=sent.flat().filter(x=>x.url===portrait.currentSrc).at(-1);
assert.equal(high.frame,"");
assert.equal(high.poster,"https://media.test/cover.jpg");
assert.equal(high.backupPoster,"https://media.test/backup.jpg");
assert.equal(high.sourceQuality,1440);
portrait.currentSrc="https://media.test/low.mp4";
portrait.videoWidth=608;portrait.videoHeight=1080;portrait.poster="";
portrait.closest=s=>s.includes(".plyr")?{querySelector:()=>({style:{backgroundImage:'url("/local-cover.jpg")'}})}:null;
scan();
const low=sent.flat().filter(x=>x.url===portrait.currentSrc).at(-1);
assert.ok(low.playerGroup&&low.playerGroup===high.playerGroup);
assert.equal(low.sourceQuality,1080);
assert.equal(low.poster,"https://media.test/local-cover.jpg");
console.log("Portrait source labels, player identity and poster fallback passed");
