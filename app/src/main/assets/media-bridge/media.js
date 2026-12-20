(() => {
  const sent = new Map();
  const frames = new WeakMap();
  function absolute(src) {
    if (!src) return "";
    try {
      const u = new URL(src, document.baseURI);
      return /^https?:$/.test(u.protocol) ? u.href : "";
    } catch { return ""; }
  }
  function frame(v) {
    if (v.readyState < 2 || !v.videoWidth || !v.videoHeight) return "";
    const key = [v.currentSrc, v.videoHeight].join("#");
    const old = frames.get(v);
    if (old?.key === key) return old.jpeg;
    let jpeg = "";
    try {
      const c = document.createElement("canvas");
      c.width = 192;
      c.height = Math.min(240, Math.max(1, Math.round(192 * v.videoHeight / v.videoWidth)));
      c.getContext("2d").drawImage(v, 0, 0, c.width, c.height);
      jpeg = c.toDataURL("image/jpeg", 0.74);
    } catch { /* An origin-restricted canvas cannot be exported. */ }
    frames.set(v, {key, jpeg});
    return jpeg;
  }
  let queued=false;
  function schedule(){
    if(queued || document.hidden)return;
    queued=true;
    setTimeout(()=>{queued=false;scan()},100);
  }
  function scan() {
    if(document.hidden)return;
    const media = [];
    const title = document.querySelector('meta[property="og:title"]')?.content || document.title || "";
    const poster = absolute(document.querySelector('meta[property="og:image"],meta[name="twitter:image"]')?.content);
    const players = [...document.querySelectorAll("video,audio")];
    const excluded = new Set();
    const byUrl = new Map();
    function add(src, details = {}) {
      const url = absolute(src);
      if (!url || excluded.has(url)) return;
      if (!byUrl.has(url) || details.playback)
        byUrl.set(url,{url,agent:navigator.userAgent,...details});
    }
    for (const v of players) {
      const children = [...(v.querySelectorAll?.("source[src]") || [])];
      if (v.mediaKeys || v.closest("[data-ad-slot],[data-ad-client],.video-ad,.ad-container,ins.adsbygoogle")) {
        for (const src of [v.currentSrc,v.src,...children.map(e=>e.src)]) excluded.add(absolute(src));
        continue;
      }
      const info = {title:(v.title || title).slice(0,160), poster:absolute(v.poster || v.dataset.poster) || poster};
      if (v.readyState >= 1) add(v.currentSrc,{...info,playback:true,frame:frame(v),
        duration:Number.isFinite(v.duration)?v.duration:null,width:v.videoWidth,height:v.videoHeight});
      add(v.src,info);
      for (const source of children) add(source.src,info);
    }
    if (!players.some(v=>v.mediaKeys)) {
      for (const r of performance.getEntriesByType("resource")) {
        if (/\.(mp4|webm|mov|mkv|m4v|mp3|m4a|ogg|opus|flv|avi|wmv|3gp|m3u8|mpd)\/?(?:[?#]|$)/i.test(r.name)
            && !/(?:^|\/)(?:init|chunk|segment|frag)[-_]?\d*\.mp4(?:[?#]|$)/i.test(r.name))
          add(r.name);
      }
    }
    for (const [url,item] of byUrl) {
      if (excluded.has(url)) continue;
      const json = JSON.stringify(item);
      if (sent.get(url) === json) continue;
      sent.set(url,json);
      media.push(item);
    }
    // Chunk native messages without discarding any additional candidates.
    for (let i=0; i<media.length; i+=8) {
      const batch=media.slice(i,i+8);
      browser.runtime.sendNativeMessage("downloader",{media:batch}).catch(()=>{
        for (const item of batch) sent.delete(item.url);
      });
    }
  }
  // Coalesce player events. Background documents catch up once when visible.
  document.addEventListener("visibilitychange",schedule);
  if(typeof PerformanceObserver!=="undefined"){
    const observer=new PerformanceObserver(entries=>{
      if(entries.getEntries().some(r=>/\.(mp4|webm|mov|mkv|m4v|mp3|m4a|ogg|opus|flv|avi|wmv|3gp|m3u8|mpd)\/?(?:[?#]|$)/i.test(r.name)))schedule();
    });
    observer.observe({entryTypes:["resource"]});
  }
  setInterval(scan,10000);
  for (const event of ["loadedmetadata","loadeddata","playing","resize"]) document.addEventListener(event,schedule,true);
  scan();
})();
