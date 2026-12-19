(() => {
  let last = "";
  function scan() {
    const media = [];
    const title = document.querySelector('meta[property="og:title"]')?.content || document.title || "";
    const poster = document.querySelector('meta[property="og:image"]')?.content || "";
    const videos = [...document.querySelectorAll("video")].filter(v => !v.mediaKeys && v.readyState >= 1);
    for (const v of videos) {
      const item = {title, poster:v.poster || poster, duration:Number.isFinite(v.duration)?v.duration:null,
        width:v.videoWidth, height:v.videoHeight, agent:navigator.userAgent};
      if (/^https?:\/\//i.test(v.currentSrc)) media.push({...item,url:v.currentSrc});
      else if(v.currentSrc.startsWith("blob:")){
        for(const r of performance.getEntriesByType("resource").filter(r=>/\.(m3u8|mpd)(?:\?|$)/i.test(r.name)).slice(-6)){
          media.push({...item,url:r.name,type:/\.m3u8(?:\?|$)/i.test(r.name)?"HLS":"DASH"});
        }
      }
    }
    const payload = {media:media.slice(0,12)};
    const json = JSON.stringify(payload);
    if(json!==last){last=json;browser.runtime.sendNativeMessage("downloader",payload).catch(()=>{last=""});}
  }
  setInterval(scan,1200);
  document.addEventListener("loadedmetadata",scan,true);
  document.addEventListener("playing",scan,true);
  scan();
})();
