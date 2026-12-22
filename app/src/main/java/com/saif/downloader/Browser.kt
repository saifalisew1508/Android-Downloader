package com.saif.downloader

import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import android.webkit.WebResourceResponse
import android.text.format.Formatter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import org.json.JSONTokener

private data class Tab(val id:Int,val url:String)

class BrowserSession(private val context:Context,private val settings:AppSettings) {
    fun floatingEnabled()=settings.flag("floating",true)
    fun parallelChecks()=settings.choice("parallel","3").toIntOrNull()?.coerceIn(1,4)?:3
    private val restored=if(settings.restoreTabs)settings.values("tabs").filter{validatedUrl(it)!=null}.take(20)else emptyList()
    private var nextId=maxOf(1,restored.size)
    private val views=mutableMapOf<Int,WebView>()
    private var tabs by mutableStateOf(if(restored.isEmpty())listOf(Tab(0,""))else restored.mapIndexed{index,url->Tab(index,url)})
    fun persistTabs(){if(settings.restoreTabs)settings.save("tabs",listOf(url)+tabs.filter{it.id!=current}.map{it.url})}
    fun clearSites(){
        detectedDownload=null
        android.webkit.WebStorage.getInstance().deleteAllData()
        views.values.forEach{(it.parent as? ViewGroup)?.removeView(it);it.clearCache(true);it.clearHistory();it.destroy()}
        views.clear();observed.clear();playback.clear();probes.clear();generations.clear();cosmeticApplied.clear()
        tabs=listOf(Tab(nextId++,""));current=tabs.first().id
        settings.save("history",emptyList());settings.save("searches",emptyList());persistTabs()
        CookieManager.getInstance().removeAllCookies(null);CookieManager.getInstance().flush()
    }
    private var current by mutableIntStateOf(0)
    val count get()=tabs.size
    val url get()=tabs.first { it.id==current }.url
    val activeId get()=current
    var desktop by mutableStateOf(false)
        private set
    var detectedDownload by mutableStateOf<MediaLinkResult?>(null)
    private var closed=false
    private val observed=ConcurrentHashMap<Int,MutableSet<String>>()
    private val playback=mutableMapOf<Int,LinkedHashMap<String,MediaLinkResult>>()
    private val generations=mutableMapOf<Int,Int>()
    private val probes=mutableMapOf<Int,PageProbeCache>()
    private val cosmeticApplied=mutableMapOf<Int,String>()
    private fun applyCosmetic(view:WebView,id:Int){
        val host=AdBlock.host(view.url.orEmpty())
        val stamp=AdBlock.revision().toString()+":"+host+":"+settings.adBlock+":"+settings.cosmeticAds+":"+settings.values("ad_exceptions")+":"+FilterProfile.entries.map{settings.filterEnabled(it)}
        if(cosmeticApplied[id]==stamp)return
        cosmeticApplied[id]=stamp
        val css=AdBlock.cosmeticCss(host,settings)
        val quoted=org.json.JSONObject.quote(css)
        view.evaluateJavascript("""
            (()=>{const id='downloader-cosmetic-style';let s=document.getElementById(id);
              if(!s){s=document.createElement('style');s.id=id;(document.head||document.documentElement).appendChild(s);}
              s.textContent=$quoted;})()
        """.trimIndent(),null)
    }
    fun pageToken()=activeId to (generations[activeId]?:0)
    fun cachedProbe(token:Pair<Int,Int>,source:MediaLinkResult)=if(token==pageToken())probes[token.first]?.get(source)else null
    fun rememberProbe(token:Pair<Int,Int>,source:MediaLinkResult,result:MediaLinkResult){
        if(token==pageToken())probes.getOrPut(token.first){PageProbeCache()}.put(source,result)
    }
    fun clearProbes(){probes[current]?.clear()}
    private var visibleVideoTab:Int?=null
    fun mediaCount():Int=if(visibleVideoTab!=current)0 else playback[current]?.size?.takeIf{it>0}?:observed[current]?.let{set->synchronized(set){set.count{isVideoRequest(it)}}}?:0
    fun adAllowed():Boolean=settings.values("ad_exceptions").contains(AdBlock.host(url))
    fun toggleSiteAds(){val host=AdBlock.host(url);if(host.isBlank())return;val list=settings.values("ad_exceptions");settings.save("ad_exceptions",if(host in list)list-host else list+host);reload()}

    init {CookieManager.getInstance().setAcceptCookie(settings.cookies)}

    fun getView():WebView = views.getOrPut(current) {
        val id=current
        val requests=java.util.Collections.synchronizedSet(linkedSetOf<String>())
        val topHost=java.util.concurrent.atomic.AtomicReference("")
        observed[id]=requests
        WebView(context).apply {
            this.settings.javaScriptEnabled=true
            this.settings.domStorageEnabled=true
            this.settings.allowFileAccess=false
            this.settings.allowContentAccess=false
            this.settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            isFocusable=true
            isFocusableInTouchMode=true
            setOnTouchListener{v,event->
                if(event.actionMasked==android.view.MotionEvent.ACTION_DOWN&&!v.hasFocus())v.requestFocus()
                false
            }
            this.settings.setSupportMultipleWindows(false)
            this.settings.safeBrowsingEnabled=true
            this.settings.userAgentString=if(desktop) desktopAgent else WebSettings.getDefaultUserAgent(context)
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean {
                    if(request.url.scheme in listOf("https","http"))return false
                    if(this@BrowserSession.settings.externalApps&&request.isForMainFrame&&request.hasGesture()&&request.url.scheme in listOf("mailto","tel","sms","geo","market"))
                        runCatching{context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,request.url))}
                    return true
                }
                override fun onPageStarted(view:WebView,url:String,favicon:Bitmap?){
                    requests.clear()
                    cosmeticApplied.remove(id)
                    playback.remove(id);probes.remove(id);generations[id]=(generations[id]?:0)+1
                    topHost.set(AdBlock.host(url))
                }
                override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse? {
                    val link=request.url.toString()
                    if(!request.isForMainFrame&&AdBlock.blocked(link,topHost.get(),this@BrowserSession.settings))return AdBlock.response()
                    val accept=request.requestHeaders.entries.firstOrNull{it.key.equals("Accept",true)}?.value.orEmpty()
                    val range=request.requestHeaders.keys.any{it.equals("Range",true)}
                    val likely=isVideoRequest(link)||accept.contains("video/",true)||accept.contains("audio/",true)||
                        (range&&mediaSuffix(link) !in setOf("jpg","jpeg","png","webp","gif","js","css","woff","woff2","ts","m4s","aac"))
                    if(!request.isForMainFrame&&request.method=="GET"&&likely&&validatedUrl(link)!=null)synchronized(requests){
                        requests.remove(link);requests.add(link)
                    }
                    return null
                }
                override fun onPageFinished(view:WebView,url:String){
                    if(closed || !tabs.any {it.id==id}) return
                    cosmeticApplied.remove(id);applyCosmetic(view,id)
                    tabs=tabs.map {if(it.id==id) it.copy(url=if(url=="about:blank") "" else url) else it}
                    if(this@BrowserSession.settings.recordVisit(url))
                        this@BrowserSession.settings.save("history",listOf(url)+this@BrowserSession.settings.values("history"))
                    persistTabs()
                }
            }
            setDownloadListener { link,agent,disposition,mime,length ->
                if(validatedUrl(link)!=null)detectedDownload=MediaLinkResult(link,mediaFormat(link,mime),
                    title=attachmentName(link,disposition,mime),mime=mime,bytes=length.takeIf{it>0},
                    request=MediaRequestContext(publicOrigin(this.url),agent))
                else android.widget.Toast.makeText(context,"Unsupported download link",1).show()
            }
            this@BrowserSession.url.takeIf{it.isNotBlank()}?.let{loadUrl(it)}
        }
    }

    private val desktopAgent="Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    fun navigate(input:String) {
        val s=input.trim()
        if(s.isEmpty()) return
        val target=validatedUrl(s) ?: (if(!s.contains(' ') && s.contains('.')) validatedUrl("https://"+s) else null)
            ?: settings.searchUrl(settings.defaultEngine(),s)
        val view=getView()
        if(settings.searchHistory&&target==settings.searchUrl(settings.defaultEngine(),s))settings.save("searches",listOf(s)+settings.values("searches"))
        tabs=tabs.map {if(it.id==current) it.copy(url=target) else it}
        persistTabs()
        view.loadUrl(target)
    }
    fun home() {
        tabs=tabs.map {if(it.id==current) it.copy(url="") else it}
        views[current]?.loadUrl("about:blank");persistTabs()
    }
    fun back():Boolean = views[current]?.let { if(it.canGoBack()){it.goBack();true}else false } ?: false
    fun forward(){views[current]?.let {if(it.canGoForward())it.goForward()}}
    fun reload(){views[current]?.reload()}
    fun newTab(){val id=nextId++;tabs=tabs+Tab(id,"");current=id;persistTabs()}
    fun select(id:Int){if(tabs.any {it.id==id}){current=id;persistTabs()}}
    fun entries():List<Pair<Int,String>> = tabs.map {it.id to it.url}
    fun remove(id:Int){
        if(tabs.size==1){home();return}
        observed.remove(id);cosmeticApplied.remove(id);playback.remove(id);probes.remove(id);generations.remove(id)
        views.remove(id)?.let { (it.parent as? ViewGroup)?.removeView(it);it.destroy() }
        tabs=tabs.filter {it.id!=id}
        if(current==id)current=tabs.last().id
        persistTabs()
    }
    fun toggleDesktop(){
        desktop=!desktop
        views.values.forEach {it.settings.userAgentString=if(desktop)desktopAgent else WebSettings.getDefaultUserAgent(context)}
        reload()
    }
    fun bookmark(){if(validatedUrl(url)!=null)settings.save("bookmarks",listOf(url)+settings.values("bookmarks"))}
    fun saved(key:String)=settings.values(key)
    fun clear(key:String)=settings.save(key,emptyList())
    // Poll the currentSrc of the actual player; keep each played quality until navigation.
    fun capturePlayback(onResult:()->Unit={}){
        val active=views[current]?:return onResult()
        applyCosmetic(active,current)
        val tab=current
        val generation=generations[tab]?:0
        val request=MediaRequestContext(publicOrigin(active.url),active.settings.userAgentString)
        active.evaluateJavascript("""
            (() => {
              const picks=[];
              let visible=false;
              const scan=(doc,depth)=>{
                if(depth>3)return;
                const meta=k=>doc.querySelector('meta[property="'+k+'"],meta[name="'+k+'"]')?.content||'';
                doc.querySelectorAll('video,audio').forEach(e=>{
                  if(e.readyState<1||e.mediaKeys)return;
                  const src=e.currentSrc;
                  if(e.tagName==='VIDEO'&&!e.ended&&!e.srcObject&&src&&!e.closest('[data-ad-slot],[data-ad-client],.video-ad,.ad-container')){
                    const box=e.getBoundingClientRect();
                    const viewport=doc.defaultView;
                    const area=Math.max(0,Math.min(box.right,viewport.innerWidth)-Math.max(box.left,0))*
                      Math.max(0,Math.min(box.bottom,viewport.innerHeight)-Math.max(box.top,0));
                    if(area>18000&&viewport.getComputedStyle(e).visibility!=='hidden')visible=true;
                  }
                  if(!src||!/^https?:/i.test(src))return;
                  const r=e.getBoundingClientRect();
                  const area=Math.max(0,r.width)*Math.max(0,r.height);
                  const active=!e.paused||e.currentTime>0;
                  
                  const poster=e.poster||'';
                  let frame='';
                  if(e.tagName==='VIDEO'&&e.readyState>=2&&e.videoWidth&&e.videoHeight){
                    try{
                      if(!e.__downloaderFrame||e.__downloaderFrame.src!==src){
                        const c=doc.createElement('canvas');c.width=160;c.height=Math.max(1,Math.round(160*e.videoHeight/e.videoWidth));
                        if(c.height<=320){c.getContext('2d').drawImage(e,0,0,c.width,c.height);
                          e.__downloaderFrame={src,frame:c.toDataURL('image/jpeg',0.65)};}
                      }
                      frame=e.__downloaderFrame?.frame||'';
                    }catch(x){e.__downloaderFrame={src,frame:''};}
                  }
                  let thumbnail='';try{thumbnail=poster?new URL(poster,doc.baseURI).href:'';}catch(x){}
                  picks.push({url:src,title:e.getAttribute('title')||meta('og:title')||doc.title||'',
                    thumbnail,frame,ogImage:meta('og:image'),duration:Number.isFinite(e.duration)?e.duration:null,
                    width:e.videoWidth||null,height:e.videoHeight||null,kind:e.tagName==='VIDEO'?'Video':'Audio',
                    score:(e.tagName==='VIDEO'?1000000000:0)+(Number.isFinite(e.duration)&&e.duration>=60?200000000:0)+(active?10000000:0)+Math.min(area,1000000)+(Number.isFinite(e.duration)?Math.min(e.duration,100000)*10:0)});
                });
                doc.querySelectorAll('iframe').forEach(frame=>{try{if(frame.contentDocument)scan(frame.contentDocument,depth+1);}catch(x){}});
              };
              scan(document,0);
              picks.sort((a,b)=>b.score-a.score);
              const top=picks[0];
              if(top&&!top.thumbnail&&!top.frame&&top.ogImage&&top.duration>=60){
                try{top.thumbnail=new URL(top.ogImage,document.baseURI).href;}catch(x){}
              }
              return JSON.stringify({visible,picks});
            })()
        """.trimIndent()){result->
            if(closed||current!=tab||(generations[tab]?:0)!=generation){onResult();return@evaluateJavascript}
            runCatching {
                val snapshot=JSONObject(JSONTokener(result).nextValue() as String)
                visibleVideoTab=if(snapshot.optBoolean("visible"))tab else null
                val arr=snapshot.getJSONArray("picks")
                val history=playback.getOrPut(tab){linkedMapOf()}
                for(i in 0 until arr.length()){
                    val obj=arr.getJSONObject(i)
                    val link=validatedUrl(obj.optString("url"))?:continue
                    if(AdBlock.blocked(link,AdBlock.host(active.url.orEmpty()),settings))continue
                    val kind=mediaFormat(link).takeIf{it in listOf("Video","Audio","HLS","DASH")}?:obj.optString("kind","Video")
                    val entry=MediaLinkResult(link,kind,title=obj.optString("title").take(250),thumbnail=validatedUrl(obj.optString("thumbnail")),thumbnailFrame=obj.optString("frame").takeIf{it.startsWith("data:image/jpeg;base64,")&&it.length<80000},
                        duration=obj.optDouble("duration").takeIf{it.isFinite()&&it>0},width=obj.optInt("width").takeIf{it>0},
                        height=normalizedHeight(obj.optInt("height").takeIf{it>0}),playback=true,request=request)
                    // Never replace known dimensions with transient unknown metadata during a quality switch.
                    val old=history[link]
                    history[link]=entry.copy(duration=entry.duration?:old?.duration,height=entry.height?:old?.height,width=entry.width?:old?.width,thumbnail=entry.thumbnail?:old?.thumbnail,thumbnailFrame=entry.thumbnailFrame?:old?.thumbnailFrame)

                }
            }
            onResult()
        }
    }
    fun detect(onResult:(List<MediaLinkResult>)->Unit){
        val active=views[current]?:return onResult(emptyList())
        val tab=current
        val gen=generations[tab]?:0
        capturePlayback {
            if(closed||tab!=current||gen!=(generations[tab]?:0)){onResult(emptyList());return@capturePlayback}
            val request=MediaRequestContext(publicOrigin(active.url),active.settings.userAgentString)
            val primary=playback[tab]?.values?.toList().orEmpty().reversed()
            val pageTitle=active.title.orEmpty().take(160).takeIf{it.isNotBlank()&&!it.startsWith("http",true)}
            val candidates=linkedMapOf<String,MediaLinkResult>()
            primary.filterNot{AdBlock.blocked(it.url,AdBlock.host(active.url.orEmpty()),settings)}.forEach{candidates[it.url]=it}
            val requests=observed[tab]
            if(requests!=null)synchronized(requests){
                requests.toList().asReversed().filterNot{AdBlock.blocked(it,AdBlock.host(active.url.orEmpty()),settings)}.sortedBy{if(mediaFormat(it) in listOf("HLS","DASH"))0 else if(isVideoRequest(it))1 else 2}
                    .forEach{link->candidates.putIfAbsent(link,MediaLinkResult(link,mediaFormat(link),title=pageTitle?.takeIf{mediaFormat(link) in listOf("HLS","DASH")&&primary.size<=1}?:mediaFileTitle(link),request=request))}
            }
            onResult(candidates.values.toList())
        }
    }
    fun close(){closed=true;views.values.forEach{(it.parent as? ViewGroup)?.removeView(it);it.destroy()};views.clear();observed.clear();playback.clear();probes.clear();generations.clear()}
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserPanel(browser:BrowserSession,onDownloads:()->Unit,onDownload:(String)->Unit,onStream:(String,String,MediaRequestContext)->Unit,onSettings:()->Unit,onVerifiedDownload:(MediaLinkResult)->Unit) {
    var address by remember(browser.activeId,browser.url){mutableStateOf(browser.url)}
    var menu by remember {mutableStateOf(false)}
    var dialog by remember {mutableStateOf("")}
    var candidates by remember {mutableStateOf(emptyList<MediaLinkResult>())}
    var detecting by remember {mutableStateOf(false)}
    var lastToken by remember {mutableStateOf<Pair<Int,Int>?>(null)}
    var preview by remember {mutableStateOf<MediaLinkResult?>(null)}
    val clipboard=LocalClipboardManager.current
    val focus=androidx.compose.ui.platform.LocalFocusManager.current
    val url=browser.url
    var mediaCount by remember(url,browser.activeId) {mutableIntStateOf(0)}
    val scope=rememberCoroutineScope()
    LaunchedEffect(url,browser.activeId){while(true){if(url.isNotBlank())browser.capturePlayback{mediaCount=browser.mediaCount()};delay(1100)}}
    fun detect(force:Boolean=false){
        if(detecting)return
        if(force)browser.clearProbes()
        detecting=true;dialog="Media"
        val token=browser.pageToken()
        if(lastToken!=token){candidates=emptyList();lastToken=token}
        browser.detect{raw->scope.launch {
            try{
                val limit=Semaphore(browser.parallelChecks())
                suspend fun verify(items:List<MediaLinkResult>)=coroutineScope{
                    items.map{item->
                        val cached=browser.cachedProbe(token,item)
                        async {
                            if(item.progressivePlayer())return@async item.copy(playerFile=true)
                            val result=cached?:withContext(Dispatchers.IO){limit.withPermit{MediaProbe.enrich(item)}}
                            if(cached==null)browser.rememberProbe(token,item,result)
                            result
                        }
                    }.map{it.await()}
                }
                val checked=mutableListOf<MediaLinkResult>()
                for(group in raw.chunked(browser.parallelChecks())){
                    if(token!=browser.pageToken()||dialog!="Media")break
                    checked+=verify(group).filter{it.verified||it.playback}
                    if(token==browser.pageToken())candidates=groupSources(checked)
                }
                if(token==browser.pageToken()){
                    candidates=groupSources(checked).distinctBy{Triple(it.finalUrl?:it.url,it.width,it.height)}
                        .sortedWith(compareByDescending<MediaLinkResult>{it.playback}
                            .thenByDescending{it.duration?:0.0}.thenByDescending{it.verified})
                }
            }finally{detecting=false}
        }}
    }
    BackHandler(url.isNotEmpty()){if(!browser.back())browser.home()}
    Column(Modifier.fillMaxSize()) {
        Surface(color=MaterialTheme.colorScheme.surfaceContainer,contentColor=MaterialTheme.colorScheme.onSurface) {
            Row(Modifier.fillMaxWidth().height(58.dp).padding(horizontal=5.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                IconButton(onClick={browser.home()},modifier=Modifier.size(36.dp).semantics{contentDescription="Home"}){Text("⌂",style=MaterialTheme.typography.headlineSmall)}
                GlassPanel(Modifier.weight(1f).height(42.dp),16){
                    Row(Modifier.fillMaxSize().padding(start=10.dp,end=2.dp),verticalAlignment=Alignment.CenterVertically){
                        BasicTextField(value=address,onValueChange={address=it},modifier=Modifier.weight(1f),singleLine=true,
                            textStyle=MaterialTheme.typography.bodyMedium.copy(color=MaterialTheme.colorScheme.onSurface),
                            cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(imeAction=androidx.compose.ui.text.input.ImeAction.Go),
                            keyboardActions=androidx.compose.foundation.text.KeyboardActions(onGo={focus.clearFocus();browser.navigate(address)}),
                            decorationBox={inner->Box{if(address.isBlank())Text("Search or enter URL",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant);inner()}})
                        TextButton(onClick={if(address==url&&url.isNotBlank())browser.reload()else {focus.clearFocus();browser.navigate(address)}},modifier=Modifier.width(36.dp),contentPadding=PaddingValues(0.dp)){Text(if(address==url&&url.isNotBlank())"↻"else "Go")}
                    }
                }
                IconButton(onClick={browser.newTab()},modifier=Modifier.size(34.dp).semantics{contentDescription="New tab"}){Text("+",style=MaterialTheme.typography.headlineSmall)}
                IconButton(onClick={dialog="Tabs"},modifier=Modifier.size(34.dp).semantics{contentDescription="Tabs"}){Text("${browser.count}",style=MaterialTheme.typography.titleMedium)}
                Box {
                    IconButton(onClick={menu=true},modifier=Modifier.size(32.dp).semantics{contentDescription="Browser menu"}){Text("⋮",style=MaterialTheme.typography.headlineSmall)}
                    DropdownMenu(menu,{menu=false}) {
                        DropdownMenuItem(text={Text("Back")},onClick={browser.back();menu=false})
                        DropdownMenuItem(text={Text("Forward")},onClick={browser.forward();menu=false})
                        DropdownMenuItem(text={Text("Paste address")},onClick={address=clipboard.getText()?.text.orEmpty();menu=false})
                        DropdownMenuItem(text={Text("Copy link")},onClick={clipboard.setText(androidx.compose.ui.text.AnnotatedString(url));menu=false})
                        DropdownMenuItem(text={Text("Add bookmark")},onClick={browser.bookmark();menu=false})
                        DropdownMenuItem(text={Text("Bookmarks")},onClick={dialog="Bookmarks";menu=false})
                        DropdownMenuItem(text={Text("History")},onClick={dialog="History";menu=false})
                        DropdownMenuItem(text={Text(if(browser.desktop)"Mobile site" else "Desktop site")},onClick={browser.toggleDesktop();menu=false})
                        if(url.isNotBlank())DropdownMenuItem(text={Text(if(browser.adAllowed())"Block ads on this site"else "Allow ads on this site")},onClick={browser.toggleSiteAds();menu=false})
                        DropdownMenuItem(text={Text("Downloads")},onClick={menu=false;onDownloads()})
                        DropdownMenuItem(text={Text("Settings")},onClick={menu=false;onSettings()})
                    }
                }
            }
        }
        if(url.isBlank()) {
            Box(Modifier.weight(1f).fillMaxWidth()){
                Column(Modifier.align(Alignment.Center).padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Text("Explore",color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.headlineLarge)
                    Text("Search or enter a web address",color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(browser.saved("bookmarks").isNotEmpty())OutlinedButton(onClick={dialog="Bookmarks"}){Text("Bookmarks")}
                    if(validatedUrl(address)!=null)Button(onClick={onDownload(address)}){Text("Download entered link")}
                }
            }
        } else {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                key(browser.activeId) {
                    AndroidView(factory={browser.getView().also{v->(v.parent as? ViewGroup)?.removeView(v)}},modifier=Modifier.fillMaxSize())
                }
                var fractionX by rememberSaveable{mutableFloatStateOf(0.96f)}
                var fractionY by rememberSaveable{mutableFloatStateOf(0.88f)}
                val density=LocalDensity.current
                val maxX=with(density){(maxWidth-60.dp).coerceAtLeast(0.dp).toPx()}
                val maxY=with(density){(maxHeight-60.dp).coerceAtLeast(0.dp).toPx()}
                if(browser.floatingEnabled() && mediaCount>0)Box(Modifier.offset{IntOffset((fractionX*maxX).roundToInt(),(fractionY*maxY).roundToInt())}
                    .size(60.dp).pointerInput(maxX,maxY){
                        detectDragGestures{change,amount->
                            change.consume()
                            if(maxX>0)fractionX=(fractionX+amount.x/maxX).coerceIn(0f,1f)
                            if(maxY>0)fractionY=(fractionY+amount.y/maxY).coerceIn(0f,1f)
                        }
                    }){
                    FloatingActionButton(onClick={detect()},modifier=Modifier.size(56.dp).semantics{contentDescription="Find media"},
                        shape=RoundedCornerShape(30.dp),containerColor=MaterialTheme.colorScheme.primary,contentColor=MaterialTheme.colorScheme.onPrimary){
                        Text(if(detecting)"…" else "↓",style=MaterialTheme.typography.headlineMedium)
                    }
                    if(mediaCount>0) Badge(Modifier.align(Alignment.TopEnd)){Text(mediaCount.coerceAtMost(99).toString())}
                }
            }
        }
    }
    browser.detectedDownload?.let{file->
        AlertDialog(onDismissRequest={browser.detectedDownload=null},title={Text("Download file?")},text={Text(file.title+"\n"+AppSettings(androidx.compose.ui.platform.LocalContext.current).destinationLabel())},
            confirmButton={TextButton(onClick={browser.detectedDownload=null;onVerifiedDownload(file)}){Text("Download")}},
            dismissButton={TextButton(onClick={browser.detectedDownload=null}){Text("Cancel")}})
    }
    if(dialog.isNotEmpty()) {
        ModalBottomSheet(onDismissRequest={dialog=""},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=MaterialTheme.colorScheme.surface,contentColor=MaterialTheme.colorScheme.onSurface) {
            Column(Modifier.fillMaxWidth().heightIn(max=620.dp).padding(horizontal=14.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(dialog,style=MaterialTheme.typography.headlineSmall)
                when(dialog) {
                    "Tabs" -> {
                        Button(onClick={browser.newTab();dialog=""}){Text("New tab")}
                        LazyColumn {
                            items(browser.entries()){(id,link)->
                                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                    Text(link.ifBlank{"New tab"},Modifier.weight(1f).clickable{browser.select(id);dialog=""}.padding(12.dp),maxLines=2,overflow=TextOverflow.Ellipsis)
                                    TextButton(onClick={browser.remove(id)}){Text("Close")}
                                }
                            }
                        }
                    }
                    "Media" -> {
                        if(detecting){LinearProgressIndicator(Modifier.fillMaxWidth());Text("Checking new media sources…",style=MaterialTheme.typography.bodySmall)}
                        else if(candidates.isEmpty()) Text("No verified media found. Play the video or switch quality, then scan again.")
                        else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("Player · ${candidates.count{it.playerFile}}   Verified · ${candidates.count{it.verified}}",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall);TextButton(onClick={detect(true)}){Text("Rescan")}}
                        LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            items(candidates,key={it.url+":"+it.height}){item->
                                MediaResultCard(item,onDownload={dialog="";onVerifiedDownload(it)},onPreview={preview=it},onStream={link,title,request->dialog="";onStream(link,title,request)})
                            }
                        }
                    }
                    else -> {
                        val key=dialog.lowercase()
                        val list=browser.saved(key)
                        if(list.isEmpty())Text("Nothing saved yet.")
                        else LazyColumn {items(list){entry->Text(entry,Modifier.fillMaxWidth().clickable{browser.navigate(entry);dialog=""}.padding(12.dp),maxLines=2,overflow=TextOverflow.Ellipsis)}}
                    }
                }
            }
        }
    }
    preview?.let { MediaPreview(it) { preview=null } }
}

@Composable
internal fun MediaResultCard(item:MediaLinkResult,onDownload:(MediaLinkResult)->Unit,onPreview:(MediaLinkResult)->Unit,onStream:(String,String,MediaRequestContext)->Unit) {
    val context=LocalContext.current
    var overrideName by remember(item.url,item.height){mutableStateOf("")}
    val enriched=if(overrideName.isBlank())item else item.copy(title=overrideName)
    var editingTitle by remember(item.url){mutableStateOf(false)}
    if(editingTitle){
        var draft by remember(item.url){mutableStateOf(enriched.title)}
        AlertDialog(onDismissRequest={editingTitle=false},title={Text("Video title")},text={
            OutlinedTextField(draft,{draft=it.take(160)},label={Text("Name for this download")},maxLines=4)
        },confirmButton={TextButton(onClick={overrideName=draft.trim();editingTitle=false},enabled=draft.isNotBlank()){Text("Save")}},
            dismissButton={TextButton(onClick={editingTitle=false}){Text("Cancel")}})
    }
    var selected by remember(enriched.url){mutableStateOf<MediaVariant?>(null)}
    val quality=selected?.takeIf{it in enriched.variants}?:enriched.variants.firstOrNull()
    val variantSize=quality?.bandwidth?.let{rate->enriched.duration?.takeIf{!enriched.live}?.let{(rate*it/8).toLong()}}
    val format=displayMediaFormat(enriched)
    var showLink by remember(enriched.url){mutableStateOf(false)}
    val sourceLink=quality?.url?:enriched.url
    if(showLink){
        AlertDialog(onDismissRequest={showLink=false},title={Text("Media link")},text={
            Column{
                Text("This URL may include a private access token. Only copy it to a trusted destination.",style=MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
                LazyColumn(Modifier.heightIn(max=220.dp)){item{Text(sourceLink,style=MaterialTheme.typography.bodyMedium)}}
            }
        },dismissButton={TextButton(onClick={showLink=false}){Text("Cancel")}},confirmButton={
            TextButton(onClick={
                val clip=android.content.ClipData.newPlainText("Media link",sourceLink)
                clip.description.extras=android.os.PersistableBundle().apply{putBoolean("android.content.extra.IS_SENSITIVE",true)}
                context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
                showLink=false
            }){Text("Copy")}
        })
    }
    GlassPanel(Modifier.fillMaxWidth(),18){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                val frame=remember(enriched.thumbnailFrame){runCatching{enriched.thumbnailFrame?.substringAfter(",")?.let{android.util.Base64.decode(it,android.util.Base64.DEFAULT)}?.let{BitmapFactory.decodeByteArray(it,0,it.size)}}.getOrNull()}
                var posterFailed by remember(enriched.thumbnail){mutableStateOf(false)}
                if(frame!=null) androidx.compose.foundation.Image(bitmap=frame.asImageBitmap(),contentDescription="Media thumbnail",modifier=Modifier.width(106.dp).height(72.dp).clip(RoundedCornerShape(12.dp)),contentScale=ContentScale.Crop)
                else if(enriched.thumbnail!=null&&!posterFailed) AsyncImage(model=remember(enriched.thumbnail,enriched.request){
                    coil.request.ImageRequest.Builder(context).data(enriched.thumbnail).size(384,256).apply{
                        enriched.request.headers().forEach{(name,value)->addHeader(name,value)}
                    }.build()
                },contentDescription="Media thumbnail",onError={posterFailed=true},
                    modifier=Modifier.width(106.dp).height(72.dp).clip(RoundedCornerShape(12.dp)),contentScale=ContentScale.Crop)
                else Surface(Modifier.width(94.dp).height(68.dp),shape=RoundedCornerShape(12.dp),
                    color=MaterialTheme.colorScheme.primary.copy(alpha=0.15f)){
                    Box(contentAlignment=Alignment.Center){Text(if(enriched.kind=="Audio")"♫" else "▶",style=MaterialTheme.typography.headlineMedium)}
                }
                Column(Modifier.weight(1f)) {
                    Row(Modifier.fillMaxWidth().clickable{editingTitle=true},verticalAlignment=Alignment.CenterVertically){
                        Text(enriched.title.ifBlank{Uri.parse(enriched.url).lastPathSegment?:enriched.kind},Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,maxLines=3,overflow=TextOverflow.Ellipsis)
                        Text(" ✎",color=MaterialTheme.colorScheme.primary)
                    }
                    Text(listOfNotNull(format,enriched.height?.let{"${it}p"},
                        if(enriched.live)"Live" else enriched.duration?.let{formatDuration(it)}).joinToString(" · "),
                        style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                    Text(if(enriched.playback)"Player source" else "Network source",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Text(quality?.resolution?:quality?.label?.takeIf{it.endsWith("p")}?:if(enriched.height!=null&&enriched.width!=null)"${enriched.width} × ${enriched.height}" else if(enriched.height!=null)"${enriched.height}p" else "Resolution unknown",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text(when{
                    variantSize!=null -> "≈ "+Formatter.formatShortFileSize(context,variantSize)
                    quality!=null -> "Size at transfer"
                    enriched.bytes!=null -> Formatter.formatShortFileSize(context,enriched.bytes!!)
                    enriched.estimatedBytes!=null -> "≈ "+Formatter.formatShortFileSize(context,enriched.estimatedBytes!!)
                    enriched.duration!=null && enriched.height!=null && enriched.kind=="Video" && !enriched.live -> {
                        val h=enriched.height!!
                        val bitrate=when{h>=2160->16000;h>=1440->8000;h>=1080->4000;h>=720->2200;h>=480->1100;else->600}
                        "≈ "+Formatter.formatShortFileSize(context,(enriched.duration!!*bitrate*125).toLong())+" (estimate)"
                    }
                    else -> "Size at transfer"
                },style=MaterialTheme.typography.bodySmall)
            }
            if(enriched.variants.isNotEmpty()){
                Text("Available qualities",style=MaterialTheme.typography.labelMedium)
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    items(enriched.variants.distinct()){quality->
                        Surface(onClick={selected=quality},shape=RoundedCornerShape(12.dp),color=if((selected?:enriched.variants.firstOrNull())==quality)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant){
                            Column(Modifier.padding(horizontal=12.dp,vertical=8.dp)){
                                Text(quality.label,style=MaterialTheme.typography.labelLarge)
                                if(quality.bandwidth!=null) {
                                    Text("${quality.bandwidth/1000} kbps",style=MaterialTheme.typography.bodySmall)
                                    enriched.duration?.let { seconds -> Text("≈ "+Formatter.formatShortFileSize(context,(seconds*quality.bandwidth/8).toLong()),style=MaterialTheme.typography.bodySmall) }
                                }
                            }
                        }
                    }
                }
            }
            Text(sourceLink.substringBefore("?").substringBefore("#"),Modifier.fillMaxWidth().clickable{showLink=true}.padding(vertical=8.dp),maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(enriched.verified && !enriched.isProtected && enriched.mime?.startsWith("text/html")!=true && enriched.kind in listOf("Video","Audio","HLS","DASH")) {
                OutlinedButton(onClick={onPreview(if(enriched.kind=="HLS"&&quality?.url!=null&&quality.audioUrl==null)enriched.copy(url=quality.url) else enriched.copy(url=enriched.transferUrl()))},modifier=Modifier.fillMaxWidth()){Text("Preview media")}
            }
            when {
                enriched.playerFile&&!enriched.isProtected&&!enriched.live -> {
                    Button(onClick={onDownload(enriched)},modifier=Modifier.fillMaxWidth().glassMotion().height(50.dp)){
                        Text("Download video"+(enriched.height?.let{" · "+it+"p"}?:""))
                    }
                    Text("File checked when the transfer starts",style=MaterialTheme.typography.bodySmall)
                }
                !enriched.verified -> {
                    Text("Unavailable: "+(enriched.failure?:"Media response could not be verified"),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
                }
                enriched.isProtected -> Text("Protected or encrypted stream · not downloadable.",style=MaterialTheme.typography.bodySmall)
                enriched.kind=="DASH" -> Text("DASH merging is not yet supported.",style=MaterialTheme.typography.bodySmall)
                enriched.kind=="HLS" && enriched.live -> Text("Live stream saving is not supported.",style=MaterialTheme.typography.bodySmall)
                quality?.audioMissing==true -> Text("Missing audio playlist for this quality. Choose another quality.")
                enriched.kind=="HLS" || enriched.request.directPair -> {
                    val paired=quality?.audioUrl!=null || enriched.request.directPair
                    Button(onClick={
                        val request=if(enriched.request.directPair)enriched.request else enriched.request.copy(audioTrack=quality?.audioUrl)
                        onStream(quality?.url?:enriched.transferUrl(),enriched.title.ifBlank{"Video"}+(quality?.label?.let{" "+it}?:""),request)
                    },modifier=Modifier.fillMaxWidth()){
                        Text("Download "+(quality?.label?:"video")+if(paired)" · MP4 with audio" else "")
                    }
                }
                enriched.mime?.startsWith("text/html")==true -> Text("This link points to a webpage, not a media file.",style=MaterialTheme.typography.bodySmall)
                else -> Button(onClick={onDownload(enriched)},modifier=Modifier.fillMaxWidth()){Text("Download file")}
            }
        }
    }
}
