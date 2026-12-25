const vm=require('node:vm'), fs=require('node:fs'), assert=require('node:assert/strict');
let handler, sent, answer=true;
const browser={
 webRequest:{onBeforeRequest:{addListener(fn,f,opts){assert.equal(opts[0],'blocking');handler=fn}}},
 runtime:{sendNativeMessage(app,payload){assert.equal(app,'velox_filter');sent=payload;return Promise.resolve(answer)}}
};
vm.runInNewContext(fs.readFileSync('app/src/main/assets/media-bridge/blocking.js','utf8'),{browser,URL,setTimeout,clearTimeout});
(async()=>{
 const d={tabId:3,url:"https://ads.example/ad.js?secret=value",documentUrl:"https://news.example/path?token=x",type:"script"};
 assert.equal((await handler(d)).cancel,true);
 assert.equal(sent.resource,"https://ads.example/ad.js");
 assert.equal(sent.page,"https://news.example");
 assert.equal((await handler({...d,type:'main_frame'})).cancel,undefined);
 assert.equal((await handler({...d,tabId:-1})).cancel,undefined);
 answer=false;
 assert.equal((await handler(d)).cancel,undefined);
 browser.runtime.sendNativeMessage=()=>Promise.reject(Error());
 assert.equal((await handler(d)).cancel,undefined);
 console.log("Ad cancellation, navigation, request privacy and unavailable bridge checks passed");
})().catch(e=>{console.error(e);process.exit(1)});
