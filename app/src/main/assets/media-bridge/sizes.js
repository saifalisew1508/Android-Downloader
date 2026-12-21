// Only observe media responses. No request bodies, credentials or disk storage.
const sizes = new Map(), redirects = new Map();
const filter = {urls:["http://*/*","https://*/*"],types:["media"]};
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
  if(!/^(identity)?$/i.test(get("content-encoding")))return;
  const bytes=Number(d.statusCode===206 ? /^bytes \d+-\d+\/(\d+)$/i.exec(get("content-range"))?.[1] : get("content-length"));
  if(!Number.isSafeInteger(bytes)||bytes<=0||d.tabId<0)return;
  for(const url of [d.url,original])if(url)sizes.set(d.tabId+" "+url,{bytes,time:Date.now()});
  trim(sizes);
},filter,["responseHeaders"]);
browser.runtime.onMessage.addListener((msg,sender)=>{
  if(!sender.tab || !Array.isArray(msg?.mediaLengths))return;
  return Promise.resolve(msg.mediaLengths.slice(0,8).map(url=>{
    const row=sizes.get(sender.tab.id+" "+url);
    return row&&Date.now()-row.time<3600000?row.bytes:null;
  }));
});
browser.tabs.onRemoved.addListener(id=>{
  for(const key of sizes.keys())if(key.startsWith(id+" "))sizes.delete(key);
});
