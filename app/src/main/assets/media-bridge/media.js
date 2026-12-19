(() => {
  let last = "";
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
  function scan() {
    const media = [];
    const title = document.querySelector('meta[property="og:title"]')?.content || document.title || "";
    const poster = absolute(document.querySelector('meta[property="og:image"],meta[name="twitter:image"]')?.content);
    const players = [...document.querySelectorAll("video,audio")].filter(v =>
      !v.mediaKeys && v.readyState >= 1 && !v.closest("[data-ad-slot], [data-ad-client], .video-ad, .ad-container, ins.adsbygoogle"));
    players.sort((a,b) => Number(a.paused)-Number(b.paused) ||
      b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight);
    for (const v of players.slice(0, 6)) {
      const item = {title:title.slice(0,160), poster:absolute(v.poster || v.dataset.poster) || poster,
        frame:frame(v), duration:Number.isFinite(v.duration)?v.duration:null,
        width:v.videoWidth, height:v.videoHeight, agent:navigator.userAgent};
      if (/^https?:\/\//i.test(v.currentSrc)) media.push({...item,url:v.currentSrc});
      else if (v.currentSrc.startsWith("blob:") && !v.paused) {
        const manifest = performance.getEntriesByType("resource")
          .filter(r=>/\.(m3u8|mpd)(?:\?|$)/i.test(r.name)).pop();
        if (manifest) media.push({...item,url:manifest.name});
      }
    }
    const payload = {media};
    const json = JSON.stringify(payload);
    if (json !== last) {
      last = json;
      browser.runtime.sendNativeMessage("downloader",payload).catch(()=>{last=""});
    }
  }
  setInterval(scan,2500);
  for (const event of ["loadedmetadata","loadeddata","playing","resize"]) document.addEventListener(event,scan,true);
  scan();
})();
