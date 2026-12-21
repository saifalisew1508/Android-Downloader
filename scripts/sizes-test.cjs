const fs=require("fs"),vm=require("vm"),assert=require("assert/strict");
const handlers={};
const event=key=>({addListener:cb=>handlers[key]=cb});
const browser={runtime:{onMessage:event("read")},tabs:{onRemoved:event("remove")},webRequest:{
onBeforeRedirect:event("redirect"),onErrorOccurred:event("fail"),onHeadersReceived:event("headers")}};
vm.runInNewContext(fs.readFileSync("app/src/main/assets/media-bridge/sizes.js","utf8"),{browser});
const query=(url,id=7)=>handlers.read({mediaLengths:[url]},{tab:{id}}).then(x=>x[0]);
const media=(url,statusCode,headers)=>handlers.headers({url,requestId:url,tabId:7,statusCode,
responseHeaders:Object.entries(headers).map(([name,value])=>({name,value}))});
(async()=>{
handlers.redirect({requestId:"cdn",url:"original"});
media("cdn",206,{"Content-Range":"bytes 1000-1999/8300000","Content-Length":"1000"});
assert.equal(await query("cdn"),8300000);
assert.equal(await query("original"),8300000);
assert.equal(await query("original",8),null);
media("720",200,{"Content-Length":"5000000"});
assert.equal(await query("720"),5000000);
media("partial",206,{"Content-Length":"200"});
assert.equal(await query("partial"),null);
media("encoded",200,{"Content-Encoding":"gzip","Content-Length":"800"});
assert.equal(await query("encoded"),null);
handlers.remove(7);
assert.equal(await query("cdn"),null);
console.log("Lengths, redirects, partial ranges, tab isolation, encoding and eviction passed");
})();
