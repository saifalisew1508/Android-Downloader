// Order exposed players by visibility and visual feed position. No page navigation.
(() => {
  let last='', before=[], current='', after=[], pending=false, previousPage='';
  const web = raw => {
    if(!raw)return '';
    try {
      const u=new URL(raw,document.baseURI);
      if(/^https?:$/.test(u.protocol)&&!u.username&&!u.password&&u.href!==location.href)return u.href;
    }catch{}
    return '';
  };
  function sample(){
    const videos=[];
    const roots=[document];
    for(let i=0;i<roots.length&&i<32;i++){
      const root=roots[i];
      for(const el of root.querySelectorAll('video')) {
        if(el.closest('[data-ad-slot],[data-ad-client],.video-ad,.ad-container,ins.adsbygoogle'))continue;
        const r=el.getBoundingClientRect();
        const area=Math.max(0,Math.min(innerHeight,r.bottom)-Math.max(0,r.top))*Math.max(0,Math.min(innerWidth,r.right)-Math.max(0,r.left));
        const url=el.mediaKeys||el.srcObject?'':web(el.currentSrc||el.src||el.querySelector('source[src]')?.src||el.dataset.src);
        videos.push({el,r,area,url,playing:!el.paused&&!el.ended});
      }
      for(const host of root.querySelectorAll('video-player,shreddit-player,shreddit-post,media-player,ytd-player,[data-player]'))
        if(host.shadowRoot)roots.push(host.shadowRoot);
    }
    videos.sort((a,b)=>a.r.top-b.r.top||a.r.left-b.r.left);
    const active=videos.filter(v=>v.area||v.playing).sort((a,b)=>
      Number(b.area>0)-Number(a.area>0)||Number(b.playing)-Number(a.playing)||b.area-a.area)[0];
    const feed=/\/(shorts?|reels?|videos?|feed)(\/|$)|(^|\.)((www|m)\.)?(tiktok|fikfap|redgifs|redgis|instagram|facebook)\./i.test(location.pathname+'/' ) ||
      /(^|\.)(tiktok|fikfap|redgifs|redgis|instagram|facebook)\./i.test(location.hostname) ||
      videos.length>1&&active?.r.height>innerHeight*.53;
    const index=videos.indexOf(active);
    // A hidden, offscreen, decorative or ad player must not put a control over an article.
    const style=active && typeof getComputedStyle==='function'?getComputedStyle(active.el):null;
    const video=!!active && active.area>=Math.min(18000,innerWidth*innerHeight*.065) &&
      !active.el.mediaKeys&&!active.el.srcObject&&!active.el.ended &&
      (active.playing||active.el.readyState>=1) && (active.url||active.el.currentSrc) &&
      !(active.el.loop&&active.el.muted&&!active.el.controls&&!feed&&active.area<innerWidth*innerHeight*.4) &&
      style?.visibility!=='hidden'&&style?.display!=='none'&&style?.opacity!=='0';
    const result={page:location.href,video:!!video,feed:!!feed,media:[]};
    if(!active)return result;
    if(!feed){before=[];after=[];current='';previousPage='';}
    const info=v=>({url:v.url,title:(v.el.title||v.el.getAttribute('aria-label')||(v===active?document.title:'')||'').slice(0,160),
      poster:web(v.el.poster),agent:navigator.userAgent,playback:v.el.readyState>=1&&!!v.el.currentSrc,
      duration:Number.isFinite(v.el.duration)?v.el.duration:null,width:v.el.videoWidth,height:v.el.videoHeight});
    if(video&&Number.isFinite(active.el.duration))result.seconds=Math.round(active.el.duration*10)/10;
    const id=active.url||active.el.currentSrc||location.href;
    const here=info(active);
    if(id!==current){
      if(current&&previousPage && feed){
        if(before[0]?.url===id){before.shift();after=[previousPage,...after].slice(0,2)}
        else{before=[previousPage,...before].slice(0,2);after=after[0]?.url===id?after.slice(1):[]}
      }
      current=id;
    }
    previousPage=here;
    const seen=new Set();
    function add(item,slot){
      if(!item?.url||seen.has(item.url))return;
      seen.add(item.url);result.media.push({...item,slot});
    }
    add(here,0);
    if(feed){
      const prev=videos.slice(0,index).reverse().map(info),next=videos.slice(index+1).map(info);
      for(let i=0;i<2;i++)add(prev[i]||before[i],-1-i);
      for(let i=0;i<2;i++)add(next[i]||after[i],1+i);
    }
    result.missing=!here.url;
    return result;
  }
  if(typeof browser==='undefined'||!browser.runtime?.sendNativeMessage)return sample();
  function update(){
    pending=false;
    if(document.hidden)return;
    const result=sample();
    if(window!==window.top&&!result.video&&!last)return;
    const key=JSON.stringify(result);
    if(last===key)return;
    last=key;
    browser.runtime.sendNativeMessage('downloader',{windowInfo:result,media:result.media}).catch(()=>{last=''});
  }
  function queue(){if(!pending){pending=true;setTimeout(update,160)}}
  for(const name of ['playing','pause','ended','encrypted','loadedmetadata','emptied','scroll','visibilitychange','resize','pageshow'])document.addEventListener(name,queue,true);
  setInterval(queue,1800);queue();
})()