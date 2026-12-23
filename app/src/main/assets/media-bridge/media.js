(() => {
  const sent = new Map();
  const frames = new WeakMap(), playersByElement=new WeakMap(), covers=new WeakMap();
  let sequence=0;
  const instance=Math.random().toString(36).slice(2);
  function group(v){
    if(!playersByElement.has(v))playersByElement.set(v,instance+"-"+(++sequence));
    return playersByElement.get(v);
  }
  function sourceQuality(v,children){
    const source=children.find(child=>absolute(child.src)===absolute(v.currentSrc));
    for(const field of ["label","size","res","data-quality","data-res","data-height"]){
      const value=source?.getAttribute?.(field);
      const match=value?.trim().match(/^(\d{3,4})p?(?:\s+(?:HD|FHD|UHD|2K|4K))?$/i);
      if(match)return Number(match[1]);
    }
    return null;
  }
  function cover(v){
    const player=v.closest?.(".video-js,.plyr,.jwplayer,.flowplayer,.mejs__container,[data-player]");
    const layer=player?.querySelector?.(".vjs-poster,.plyr__poster,.jw-preview,.fp-poster,.mejs__poster,[data-poster]");
    const image=layer?.querySelector?.("img");
    const bg=layer&&(layer.style?.backgroundImage||(
      typeof getComputedStyle==="function"&&getComputedStyle(layer).backgroundImage));
    const css=bg&&bg.match(/^url\(["']?(.+?)["']?\)$/i)?.[1];
    const old=covers.get(v);
    const url=[v.poster,v.dataset?.poster,v.dataset?.thumbnail,v.dataset?.thumb,player?.dataset?.poster,
      layer?.dataset?.poster,image?.currentSrc,image?.src,css].map(absolute).find(Boolean);
    if(url)covers.set(v,{url,page:document.baseURI,src:v.currentSrc});
    return url||(old?.page===document.baseURI&&old.src===v.currentSrc?old.url:"");
  }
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
    if (old?.key === key && (old.jpeg || old.tries>=5 || Math.abs(old.time-v.currentTime)<0.7)) return old.jpeg;
    let jpeg = "";
    try {
      const c = document.createElement("canvas");
      c.width = Math.max(1,Math.round(256*Math.min(1,v.videoWidth/v.videoHeight)));
      c.height = Math.max(1,Math.round(256*Math.min(1,v.videoHeight/v.videoWidth)));
      const ctx=c.getContext("2d",{willReadFrequently:true});
      ctx.drawImage(v,0,0,c.width,c.height);
      if(ctx.getImageData){
        const pixels=ctx.getImageData(0,0,c.width,c.height).data;
        let lo=255,hi=0;
        for(let i=0;i<pixels.length;i+=32){
          const light=(pixels[i]+2*pixels[i+1]+pixels[i+2])/4;
          lo=Math.min(light,lo);hi=Math.max(light,hi);
        }
        if(hi-lo<12 || hi<20)throw Error("Blank frame");
      }
      jpeg = c.toDataURL("image/jpeg", 0.74);
    } catch { /* An origin-restricted canvas cannot be exported. */ }
    frames.set(v, {key, jpeg,time:v.currentTime,tries:old?.key===key?old.tries+1:1});
    return jpeg;
  }
  function titleOf(...values) {
    for (const raw of values) {
      if (typeof raw !== "string") continue;
      const text=raw.replace(/\s+/g," ").trim();
      if (text && !/^(?:play(?: video)?|video(?: player)?|player|loading[.…]*|untitled|https?:\/\/.*|.*\.(?:mp4|m3u8|mpd|webm)(?:[?#].*)?)$/i.test(text))
        return text.slice(0,160);
    }
    return "";
  }
  function videoObjects(){
    const found=[];
    function visit(node,depth){
      if (!node || typeof node!=="object" || depth>5 || found.length>=24) return;
      if(Array.isArray(node)){node.slice(0,48).forEach(n=>visit(n,depth+1));return;}
      if([node["@type"]].flat().some(t=>typeof t==="string" && /(?:^|\/)VideoObject$/i.test(t))){
        const image=[node.thumbnailUrl || node.image].flat()[0];
        found.push({url:absolute(node.contentUrl),title:titleOf(node.name,node.headline),poster:absolute(image?.url||image)});
      }
      for(const key of ["@graph","mainEntity","video","itemListElement","item"])visit(node[key],depth+1);
    }
    for(const el of [...document.querySelectorAll('script[type="application/ld+json"]')].slice(0,12)){
      if(!el.textContent || el.textContent.length>350000)continue;
      try{visit(JSON.parse(el.textContent),0)}catch{}
    }
    return found;
  }
  // Only consume complete URLs explicitly published for this post. Never execute page scripts.
  let lastPost='', postRows=[], lastCheck=-Infinity;
  function publishedSources(){
    const url=new URL(document.baseURI);
    const youtube=/(^|\.)youtube\.com$/.test(url.hostname);
    const instagram=/(^|\.)instagram\.com$/.test(url.hostname);
    const post=youtube ? (url.searchParams.get('v')||url.pathname.match(/^\/(?:shorts|embed)\/([\w-]+)/)?.[1])
      : instagram && url.pathname.match(/\/(?:reel|p|tv)\/([\w-]+)/)?.[1];
    if(!post)return [];
    const time=Date.now();
    if(url.href===lastPost&&(postRows.length||time-lastCheck<5000))return postRows;
    lastPost=url.href;lastCheck=time;postRows=[];
    function safe(raw,domain){
      try{
        const link=new URL(raw);
        return link.protocol==='https:'&&!link.username&&!link.password&&domain.test(link.hostname)&&
          !link.searchParams.has('range') ? link.href:'';
      }catch{return ''}
    }
    function readPlayer(data){
      if(data?.videoDetails?.videoId!==post || data.playabilityStatus?.status!=='OK' || data.videoDetails.isLiveContent)return;
      const streams=data.streamingData;
      if(!streams||streams.drmFamilies?.length)return;
      const cdn=/(^|\.)googlevideo\.com$/;
      const direct=f=>f&&!f.signatureCipher&&!f.cipher&&!f.drmFamilies?.length&&!f.licenseInfos?.length&&safe(f.url,cdn);
      const details={title:data.videoDetails.title,duration:Number(data.videoDetails.lengthSeconds)||null};
      const playlist=safe(streams.hlsManifestUrl,cdn);
      if(playlist)postRows.push({...details,url:playlist,type:'HLS'});
      if(Array.isArray(streams.formats))for(const f of streams.formats){
        const url=direct(f);
        if(url&&/^video\/(mp4|webm)/.test(f.mimeType))postRows.push({...details,url,width:f.width,height:f.height});
      }
      const adaptive=Array.isArray(streams.adaptiveFormats)?streams.adaptiveFormats.filter(direct):[];
      const sound=adaptive.filter(f=>/^audio\/mp4/.test(f.mimeType)&&(!f.audioTrack||f.audioTrack.audioIsDefault))
        .sort((a,b)=>b.bitrate-a.bitrate)[0];
      if(sound)for(const f of adaptive.filter(f=>/^video\/mp4/.test(f.mimeType)).sort((a,b)=>b.height-a.height)){
        if(postRows.some(row=>row.height===f.height))continue;
        postRows.push({...details,url:direct(f),audioTrack:direct(sound),width:f.width,height:f.height});
      }
    }
    let budget=12000;
    function visit(node,depth){
      if(!node||typeof node!=='object'||depth>22||--budget<=0)return;
      if(youtube&&node.streamingData)readPlayer(node);
      if(instagram&&(node.code===post||node.shortcode===post)){
        const cdn=/(^|\.)(cdninstagram\.com|fbcdn\.net)$/;
        for(const f of [{url:node.video_url},...(Array.isArray(node.video_versions)?node.video_versions:[])]){
          const url=safe(f?.url,cdn);
          if(url)postRows.push({url,width:f.width,height:f.height});
        }
      }
      for(const child of Object.values(node))if(budget>0)visit(child,depth+1);
    }
    let remaining=4500000;
    for(const script of document.querySelectorAll('script:not([src])')){
      const raw=script.textContent;
      if(!raw||raw.length>remaining)continue;
      remaining-=raw.length;
      if(!raw.includes(post)||!/(streamingData|video_versions|video_url)/.test(raw))continue;
      try{
        const assignment=youtube&&raw.match(/^(?:\s*var\s+)?ytInitialPlayerResponse\s*=\s*/);
        const json=assignment?raw.slice(assignment[0].length).replace(/;\s*$/,''):raw;
        visit(JSON.parse(json),0);
      }catch{}
      if(postRows.length)break;
    }
    return postRows;
  }
  let lastPage=document.baseURI, since=0;
  let queued=false, pageInfo="", lastNetwork=0;
  function schedule(){
    if(queued || document.hidden)return;
    queued=true;
    setTimeout(()=>{queued=false;scan()},100);
  }
  function scan() {
    if(document.hidden)return;
    const media = [];
    if(lastPage!==document.baseURI){
      lastPage=document.baseURI;
      since=(performance.now?.()||0)-1500;
      sent.clear();pageInfo="";
    }
    const host=new URL(document.baseURI).hostname;
    const social=/(^|\.)(instagram\.com|facebook\.com|fb\.watch|fb\.com|tiktok\.com|x\.com|twitter\.com|reddit\.com|redd\.it)$/i.test(host);
    const objects=videoObjects();
    const unique=objects.length===1?objects[0]:null;
    const meta=k=>document.querySelector('meta[property="'+k+'"],meta[name="'+k+'"]')?.content;
    const session=navigator.mediaSession?.metadata;
    const title=titleOf(unique?.title,session?.title,meta("og:title"),meta("twitter:title"),
      document.querySelector('main h1,article h1,h1')?.textContent,document.title);
    const poster=unique?.poster||absolute(meta("og:image"))||absolute(meta("twitter:image"))||
      absolute(session?.artwork?.[0]?.src)||absolute(meta("twitter:image:src"))||
      absolute(document.querySelector('[itemprop="thumbnailUrl"]')?.content)||absolute(document.querySelector('link[rel="image_src"]')?.href);
    const players = [...document.querySelectorAll("video,audio")];
    const eligible=players.filter(v=>!v.mediaKeys&&!v.closest("[data-ad-slot],[data-ad-client],.video-ad,.ad-container,ins.adsbygoogle"));
    if(typeof window!=="undefined" && window===window.top){
      const icon=absolute(document.querySelector('link[rel~="icon"]')?.href);
      const current=JSON.stringify([document.URL,title,poster,icon]);
      if(current!==pageInfo){
        pageInfo=current;
        browser.runtime.sendNativeMessage("downloader",{pageTitle:title,pageIcon:icon,pagePoster:poster,pageUrl:document.URL}).catch(()=>{pageInfo=""});
      }
    }
    const playing=eligible.filter(v=>!v.paused&&v.readyState>=1);
    const ranked=eligible.filter(v=>v.videoWidth).sort((a,b)=>(b.duration||0)-(a.duration||0));
    const main=playing.length===1?playing[0]:eligible.length===1?eligible[0]:
      ranked.length && (ranked[0].duration||0)>2*(ranked[1]?.duration||0)?ranked[0]:null;
    function describe(v,exact){
      const primary=v===main||(!main&&v.duration>=60);
      const images=[cover(v),exact?.poster,primary?poster:"",primary?absolute(meta("og:image")):""].filter(Boolean);
      const [first="",backup=""]=[...new Set(images)];
      const local=v?.closest?.('figure')?.querySelector?.('figcaption')?.textContent;
      return {
        title:titleOf(exact?.title,v?.title,v?.getAttribute?.("data-title"),local,v===main||(!main&&v.duration>=60)?title:""),
        poster:first,backupPoster:backup
      };
    }
    const hint=main?{...describe(main,objects.find(o=>o.url&&o.url===absolute(main.currentSrc))),
      frame:frame(main),hintSeconds:Number.isFinite(main.duration)?main.duration:null}:null;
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
      const info = describe(v,objects.find(o=>o.url&&o.url===absolute(v.currentSrc||v.src)));
      if (v.readyState >= 1) add(v.currentSrc,{...info,playerGroup:group(v),sourceQuality:sourceQuality(v,children),playback:true,frame:frame(v),
        duration:Number.isFinite(v.duration)?v.duration:null,width:v.videoWidth,height:v.videoHeight});
      add(v.src,info);
      for (const source of children) add(source.src,info);
    }
    if (!players.some(v=>v.mediaKeys)) {
      for (const r of performance.getEntriesByType("resource")) {
        if (/\.(mp4|webm|mov|mkv|m4v|mp3|m4a|ogg|opus|flv|avi|wmv|3gp|m3u8|mpd)\/?(?:[?#]|$)/i.test(r.name)
            && !/(?:^|\/)(?:init|chunk|segment|frag)[-_]?\d*\.mp4(?:[?#]|$)/i.test(r.name))
        {
          if(r.startTime<since)continue;
          const exact=objects.find(o=>o.url===r.name);
          if(exact)add(r.name,{title:exact.title,poster:exact.poster});
          else if(/\.(m3u8|mpd)\/?(?:[?#]|$)/i.test(r.name)&&objects.length<=1){
            // A blob player has no HTTP currentSrc. Its playlist is a network observation.
            // Never mark it as direct playback or use display dimensions as variant resolution.
            if(hint)add(r.name,{...hint,inferred:true});
            else if(!players.length&&(unique||title||poster))
              add(r.name,{title,poster,inferred:true});
            else add(r.name);
          }else add(r.name);
        }
      }
    }
    if(eligible.length&&!players.some(v=>v.mediaKeys)){
      for(const row of publishedSources()){
        if(!byUrl.get(row.url)?.playback)byUrl.set(row.url,{title,poster,agent:navigator.userAgent,...row,published:true});
      }
      // Match only resources seen by this document. A background response can arrive
      // before the content script or lack a file extension on a MediaSource player.
      if(browser.runtime.sendMessage && main?.currentSrc?.startsWith("blob:")){
        const page=document.baseURI;
        const urls=performance.getEntriesByType("resource").filter(r=>r.startTime>=since&&
          /^(fetch|xmlhttprequest|video)$/.test(r.initiatorType)&&!byUrl.has(r.name)).slice(-96).map(r=>r.name);
        if(urls.length)browser.runtime.sendMessage({checkMedia:urls}).then(matches=>{
          if(document.hidden||page!==document.baseURI||players.some(v=>v.mediaKeys))return;
          const batch=[];
          for(const {url,type} of matches||[]){
            if(!urls.includes(url)||excluded.has(url)||sent.has(url))continue;
            const row={url,type,agent:navigator.userAgent,...hint,inferred:true};
            sent.set(url,JSON.stringify(row));batch.push(row);
          }
          if(batch.length)browser.runtime.sendNativeMessage("downloader",{media:batch}).catch(()=>{
            for(const row of batch)sent.delete(row.url);
          });
        }).catch(()=>{});
      }
    }
    // Only collect exposed media URLs, never the post or embedded player HTML.
    if(social&&!players.some(v=>v.mediaKeys)){
      const caption=titleOf(meta("og:description"),meta("twitter:description"),title);
      function video(src,name,image){
        const url=absolute(src);
        if(!url||url===document.URL||byUrl.get(url)?.playback||/\/(?:embed|player)\//i.test(url))return;
        const current=byUrl.get(url)||{};
        byUrl.set(url,{...current,url,agent:navigator.userAgent,title:name||current.title||caption,poster:current.poster||image||poster});
      }
      for(const obj of objects)video(obj.url,obj.title,obj.poster);
      for(const key of ["og:video:secure_url","og:video:url","og:video","twitter:player:stream"]){
        if(key.startsWith("og:")&&meta("og:video:type")==="text/html")continue;
        video(meta(key),caption,poster);
      }
      function photo(src,name,width,height){
        const url=absolute(src);
        if(!url||byUrl.has(url)||excluded.has(url))return;
        add(url,{type:"Image",poster:url,title:name||caption,width,height});
      }
      const photos=document.querySelectorAll('article img, [data-testid="tweetPhoto"] img, [data-e2e="photo-image"] img, [role="main"] img[data-visualcompletion="media-vc-image"], shreddit-post img');
      for(const img of photos){
        if(!img.complete||img.naturalWidth<320||img.naturalHeight<200||img.closest('[data-ad-slot],[data-ad-client],.ad-container'))continue;
        const rect=img.getBoundingClientRect();
        if(rect.width<150||rect.height<100||rect.bottom<0||rect.top>window.innerHeight)continue;
        photo(img.currentSrc||img.src,titleOf(img.alt,caption),img.naturalWidth,img.naturalHeight);
      }
      if(!players.length&&!byUrl.size&&poster&&/\/(p|photo|photos|status|comments|gallery)\b/i.test(location.pathname))
        photo(poster,caption);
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
      const publish=()=>browser.runtime.sendNativeMessage("downloader",{media:batch}).catch(()=>{
        for (const item of batch) sent.delete(item.url);
      });
      if(browser.runtime.sendMessage && batch.some(v=>v.playback)){
        browser.runtime.sendMessage({mediaLengths:batch.map(v=>v.url)}).then(lengths=>{
          batch.forEach((v,i)=>{if(lengths?.[i]>0)v.bytes=lengths[i]});
        }).catch(()=>{}).finally(publish);
      }else publish();
    }
  }
  // Coalesce player events. Background documents catch up once when visible.
  document.addEventListener("visibilitychange",schedule);
  if(typeof PerformanceObserver!=="undefined"){
    const observer=new PerformanceObserver(entries=>{
      if(Date.now()-lastNetwork>1600 && entries.getEntries().some(r=>/^(fetch|xmlhttprequest)$/.test(r.initiatorType))){
        lastNetwork=Date.now();schedule();
      }
      if(entries.getEntries().some(r=>/\.(mp4|webm|mov|mkv|m4v|mp3|m4a|ogg|opus|flv|avi|wmv|3gp|m3u8|mpd)\/?(?:[?#]|$)/i.test(r.name)))schedule();
    });
    observer.observe({entryTypes:["resource"]});
  }
  if(typeof MutationObserver!=="undefined"&&document.head){
    new MutationObserver(schedule).observe(document.head,{subtree:true,childList:true,characterData:true,attributes:true,attributeFilter:["content"]});
  }
  document.addEventListener("timeupdate",e=>{
    const f=frames.get(e.target);
    if(f&&!f.jpeg&&f.tries<5&&Math.abs(f.time-e.target.currentTime)>=0.7)schedule();
  },true);
  document.addEventListener("load",e=>{
    if(e.target?.tagName==="IMG"&&e.target.naturalWidth>=320&&/(^|\.)(instagram\.com|facebook\.com|tiktok\.com|x\.com|twitter\.com|reddit\.com)$/i.test(new URL(document.baseURI).hostname))schedule();
  },true);
  setInterval(scan,10000);
  for (const event of ["loadedmetadata","loadeddata","playing","resize","seeked","canplay"]) document.addEventListener(event,schedule,true);
  scan();
})();
