// Only observe media responses. No request bodies, credentials or disk storage.
const sizes = new Map(), redirects = new Map();
const filter = {urls:["http://*/*","https://*/*"],types:["media","xmlhttprequest"]};
const observed=new Map();
function trim(map) { while(map.size>256)map.delete(map.keys().next().value); }
browser.webRequest.onBeforeRedirect.addListener(d=>{
  if(!redirects.has(d.requestId)) redirects.set(d.requestId,d.url);
  trim(redirects);
},filter);
browser.webRequest.onErrorOccurred.addListener(d=>redirects.delete(d.requestId),filter);
browser.webRequest.onHeadersReceived.addListener(d=>{
  if(d.statusCode!==200 && d.statusCode!==206)return;
  const original=redirects.get(d.requestId);
  redirects.delete(d.requestId);
  const get=k=>d.responseHeaders?.find(h=>h.name.toLowerCase()===k)?.value||"";
  const mime=get("content-type").toLowerCase().split(";")[0].trim();
  const kind=mime==="application/dash+xml"?"DASH":mime.includes("mpegurl")?"HLS":/^video\/(mp4|webm|quicktime)$/.test(mime)?"Video":"";
  if(kind&&d.tabId>=0&&d.method==="GET"&&!/(?:^|\/)(?:init|segment|chunk|frag)[-_]?\d*\.|[?&](range|bytestart|byteend)=|\.(m4s|ts|cmfv)(?:[?#]|$)|\.googlevideo\.com\/videoplayback/i.test(d.url)){
    for(const url of [d.url,original])if(url)observed.set(d.tabId+" "+d.frameId+" "+url,{type:kind,time:Date.now()});
    trim(observed);
  }
  if(d.type==="xmlhttprequest")return;
  if(!/^(identity)?$/i.test(get("content-encoding")))return;
  const bytes=Number(d.statusCode===206 ? /^bytes \d+-\d+\/(\d+)$/i.exec(get("content-range"))?.[1] : get("content-length"));
  if(!Number.isSafeInteger(bytes)||bytes<=0||d.tabId<0)return;
  for(const url of [d.url,original])if(url)sizes.set(d.tabId+" "+url,{bytes,time:Date.now()});
  trim(sizes);
},filter,["responseHeaders"]);
browser.runtime.onMessage.addListener((msg,sender)=>{
  if(sender.tab&&Array.isArray(msg?.checkMedia)){
    const hits=[];
    for(const url of new Set(msg.checkMedia.slice(-96))){
      const row=observed.get(sender.tab.id+" "+sender.frameId+" "+url);
      if(row&&Date.now()-row.time<120000)hits.push({url,type:row.type});
    }
    return Promise.resolve(hits.slice(-8));
  }
  if(!sender.tab || !Array.isArray(msg?.mediaLengths))return;
  return Promise.resolve(msg.mediaLengths.slice(0,8).map(url=>{
    const row=sizes.get(sender.tab.id+" "+url);
    return row&&Date.now()-row.time<3600000?row.bytes:null;
  }));
});
browser.tabs.onRemoved.addListener(id=>{
  for(const key of observed.keys())if(key.startsWith(id+" "))observed.delete(key);
  for(const key of sizes.keys())if(key.startsWith(id+" "))sizes.delete(key);
});
