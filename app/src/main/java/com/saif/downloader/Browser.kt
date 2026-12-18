package com.saif.downloader

import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.webkit.WebResourceResponse
import android.text.format.Formatter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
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
import org.json.JSONArray
import org.json.JSONTokener

private data class Tab(val id:Int,val url:String)

class BrowserSession(private val context:Context,private val settings:AppSettings) {
    private var nextId=1
    private val views=mutableMapOf<Int,WebView>()
    private var tabs by mutableStateOf(listOf(Tab(0,"")))
    private var current by mutableIntStateOf(0)
    val count get()=tabs.size
    val url get()=tabs.first { it.id==current }.url
    val activeId get()=current
    var desktop by mutableStateOf(false)
        private set
    var detectedDownload by mutableStateOf("")
    private var closed=false
    private val observed=ConcurrentHashMap<Int,MutableSet<String>>()
    fun mediaCount():Int=observed[current]?.let{set->synchronized(set){set.count{mediaFormat(it) in listOf("Video","Audio","HLS","DASH")}}}?:0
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
            this.settings.setSupportMultipleWindows(false)
            this.settings.safeBrowsingEnabled=true
            this.settings.userAgentString=if(desktop) desktopAgent else WebSettings.getDefaultUserAgent(context)
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean {
                    return request.url.scheme !in listOf("https","http")
                }
                override fun onPageStarted(view:WebView,url:String,favicon:Bitmap?){
                    requests.clear()
                    topHost.set(AdBlock.host(url))
                }
                override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse? {
                    val link=request.url.toString()
                    if(!request.isForMainFrame&&AdBlock.blocked(link,topHost.get(),this@BrowserSession.settings))return AdBlock.response()
                    if(request.method=="GET" && isMediaUrl(link)) synchronized(requests) {
                        if(requests.size<150)requests.add(link)
                    }
                    return null
                }
                override fun onPageFinished(view:WebView,url:String){
                    if(closed || !tabs.any {it.id==id}) return
                    tabs=tabs.map {if(it.id==id) it.copy(url=if(url=="about:blank") "" else url) else it}
                    if(this@BrowserSession.settings.historyEnabled && validatedUrl(url)!=null)
                        this@BrowserSession.settings.save("history",listOf(url)+this@BrowserSession.settings.values("history"))
                }
            }
            setDownloadListener { url,_,_,_,_ -> if(validatedUrl(url)!=null) detectedDownload=url }
        }
    }

    private val desktopAgent="Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    fun navigate(input:String) {
        val s=input.trim()
        if(s.isEmpty()) return
        val target=validatedUrl(s) ?: (if(!s.contains(' ') && s.contains('.')) validatedUrl("https://"+s) else null)
            ?: "https://www.google.com/search?q="+Uri.encode(s)
        tabs=tabs.map {if(it.id==current) it.copy(url=target) else it}
        getView().loadUrl(target)
    }
    fun home() {
        tabs=tabs.map {if(it.id==current) it.copy(url="") else it}
        views[current]?.loadUrl("about:blank")
    }
    fun back():Boolean = views[current]?.let { if(it.canGoBack()){it.goBack();true}else false } ?: false
    fun forward(){views[current]?.let {if(it.canGoForward())it.goForward()}}
    fun reload(){views[current]?.reload()}
    fun newTab(){val id=nextId++;tabs=tabs+Tab(id,"");current=id}
    fun select(id:Int){if(tabs.any {it.id==id})current=id}
    fun entries():List<Pair<Int,String>> = tabs.map {it.id to it.url}
    fun remove(id:Int){
        if(tabs.size==1){home();return}
        observed.remove(id)
        views.remove(id)?.let { (it.parent as? ViewGroup)?.removeView(it);it.destroy() }
        tabs=tabs.filter {it.id!=id}
        if(current==id)current=tabs.last().id
    }
    fun toggleDesktop(){
        desktop=!desktop
        views.values.forEach {it.settings.userAgentString=if(desktop)desktopAgent else WebSettings.getDefaultUserAgent(context)}
        reload()
    }
    fun bookmark(){if(validatedUrl(url)!=null)settings.save("bookmarks",listOf(url)+settings.values("bookmarks"))}
    fun saved(key:String)=settings.values(key)
    fun clear(key:String)=settings.save(key,emptyList())
    fun detect(onResult:(List<MediaLinkResult>)->Unit){
        val active=views[current] ?: return onResult(emptyList())
        val tab=current
        val page=active.url
        active.evaluateJavascript("""
            (() => {
              const found = new Map();
              const ext = /\.(mp4|m4v|webm|mov|mkv|avi|mp3|m4a|aac|wav|ogg|opus|flac|m3u8|mpd|jpg|jpeg|png|webp|pdf|zip)([?#]|$)/i;
              const scan=(doc,depth)=>{
                if(depth>3)return;
                const meta=k=>doc.querySelector('meta[property="'+k+'"],meta[name="'+k+'"]')?.content||'';
                const title=meta('og:title')||doc.title||'';
                const thumb=meta('og:image')||meta('twitter:image')||'';
                const abs=v=>{try{const u=new URL(v,doc.baseURI);return /^https?:$/.test(u.protocol)?u.href:'';}catch(e){return ''}};
                const add=(v,data={})=>{if(!v||found.size>=100)return;const url=abs(v);if(!url)return;
                  const old=found.get(url)||{};const merged={...old};
                  const next={url,title:data.title||title,thumbnail:abs(data.thumbnail||thumb),duration:data.duration,width:data.width,height:data.height,mime:data.mime,kind:data.kind};
                  for(const [k,value] of Object.entries(next))if(value!==undefined&&value!==null&&value!==''&&(!merged[k]||data.primary))merged[k]=value;
                  found.set(url,merged);
                };
                doc.querySelectorAll('video,audio').forEach(e=>{
                  const info={title:e.getAttribute('title')||e.getAttribute('aria-label')||title,thumbnail:e.poster||thumb,duration:Number.isFinite(e.duration)?e.duration:null,width:e.videoWidth||null,height:e.videoHeight||null,kind:e.tagName==='VIDEO'?'Video':'Audio',primary:true};
                  add(e.currentSrc||e.src,info);e.querySelectorAll('source[src]').forEach(s=>add(s.src,{...info,mime:s.type}));
                });
                ['og:video','og:video:url','og:video:secure_url','og:audio','twitter:player:stream'].forEach(k=>{const value=meta(k);if(ext.test(value))add(value,{kind:k.includes('audio')?'Audio':'Video'});});
                doc.querySelectorAll('script[type="application/ld+json"]').forEach(s=>{
                  try {
                    const walk=(v,d)=>{if(!v||d>6)return;if(Array.isArray(v)){v.slice(0,30).forEach(x=>walk(x,d+1));return;}
                      if(typeof v!=='object')return;
                      if(v['@type']==='VideoObject'&&v.contentUrl){
                        let duration=null;
                        const m=String(v.duration||'').match(/^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$/);
                        if(m)duration=Number(m[1]||0)*3600+Number(m[2]||0)*60+Number(m[3]||0);
                        add(v.contentUrl,{title:v.name,thumbnail:Array.isArray(v.thumbnailUrl)?v.thumbnailUrl[0]:v.thumbnailUrl,duration,kind:'Video',primary:true});
                      }
                      if(v['@graph'])walk(v['@graph'],d+1);if(v.video)walk(v.video,d+1);if(v.mainEntity)walk(v.mainEntity,d+1);
                    };
                    walk(JSON.parse(s.textContent),0);
                  }catch(e){}
                });
                doc.querySelectorAll('a[href]').forEach(e=>{if(ext.test(e.href))add(e.href,{title:e.textContent.trim().slice(0,160)});});
                try{doc.defaultView.performance.getEntriesByType('resource').slice(-300).forEach(e=>{if(ext.test(e.name))add(e.name);});}catch(e){}
                doc.querySelectorAll('iframe').forEach(frame=>{try{if(frame.contentDocument)scan(frame.contentDocument,depth+1);}catch(e){}});
              };
              scan(document,0);
              return JSON.stringify({title:document.title||'',items:Array.from(found.values())});
            })()
        """.trimIndent()) { result ->
            if(closed || current!=tab || active.url!=page){onResult(emptyList());return@evaluateJavascript}
            val merged=linkedMapOf<String,MediaLinkResult>()
            runCatching {
                val decoded=JSONTokener(result).nextValue() as String
                val root=org.json.JSONObject(decoded)
                val array=root.getJSONArray("items")
                for(index in 0 until array.length()){
                    val data=array.getJSONObject(index)
                    val link=validatedUrl(data.optString("url"))?:continue
                    val mime=data.optString("mime").takeIf{it.isNotBlank()}
                    val format=mediaFormat(link,mime).takeUnless{it=="Other"}?:data.optString("kind","Other")
                    merged[link]=MediaLinkResult(link,format,title=data.optString("title").take(250),
                        thumbnail=validatedUrl(data.optString("thumbnail")),
                        duration=data.optDouble("duration").takeIf{it.isFinite()&&it>0},
                        width=data.optInt("width").takeIf{it>0},height=data.optInt("height").takeIf{it>0},mime=mime)
                }
            }
            val requests=observed[tab]
            if(requests!=null)synchronized(requests){
                requests.forEach { link -> merged.putIfAbsent(link,MediaLinkResult(link,mediaFormat(link),title=active.title.orEmpty())) }
            }
            val sorted=merged.values.sortedBy{if(it.kind in listOf("Video","HLS","DASH"))0 else if(it.kind=="Audio")1 else 2}
            onResult(sorted.take(100))
        }
    }
    fun close(){closed=true;views.values.forEach{(it.parent as? ViewGroup)?.removeView(it);it.destroy()};views.clear();observed.clear()}
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserPanel(browser:BrowserSession,onDownload:(String)->Unit,onStream:(String,String)->Unit,onSettings:()->Unit) {
    var address by remember(browser.activeId,browser.url){mutableStateOf(browser.url)}
    var menu by remember {mutableStateOf(false)}
    var dialog by remember {mutableStateOf("")}
    var candidates by remember {mutableStateOf(emptyList<MediaLinkResult>())}
    var detecting by remember {mutableStateOf(false)}
    var preview by remember {mutableStateOf<MediaLinkResult?>(null)}
    val clipboard=LocalClipboardManager.current
    val focus=androidx.compose.ui.platform.LocalFocusManager.current
    val url=browser.url
    var mediaCount by remember {mutableIntStateOf(0)}
    LaunchedEffect(url,browser.activeId){while(true){mediaCount=browser.mediaCount();delay(900)}}
    fun detect(){if(!detecting){detecting=true;browser.detect{candidates=it;detecting=false;dialog="Media"}}}
    BackHandler(url.isNotEmpty()){if(!browser.back())browser.home()}
    Column(Modifier.fillMaxSize()) {
        Surface(color=MaterialTheme.colorScheme.surface.copy(alpha=0.94f),tonalElevation=2.dp) {
            Row(Modifier.fillMaxWidth().height(58.dp).padding(horizontal=5.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                IconButton(onClick={browser.home()},modifier=Modifier.size(36.dp).semantics{contentDescription="Home"}){Text("⌂",style=MaterialTheme.typography.headlineSmall)}
                GlassPanel(Modifier.weight(1f).height(42.dp),18){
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
                        DropdownMenuItem(text={Text("Settings")},onClick={menu=false;onSettings()})
                    }
                }
            }
        }
        if(url.isBlank()) {
            Box(Modifier.weight(1f).fillMaxWidth()){
                Column(Modifier.align(Alignment.Center).padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Text("Explore",color=MaterialTheme.colorScheme.onSurface,style=MaterialTheme.typography.displaySmall)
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
                Box(Modifier.offset{IntOffset((fractionX*maxX).roundToInt(),(fractionY*maxY).roundToInt())}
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
    if(browser.detectedDownload.isNotBlank()) {
        val link=browser.detectedDownload
        AlertDialog(onDismissRequest={browser.detectedDownload=""},title={Text("Download file?")},text={Text(link,maxLines=3,overflow=TextOverflow.Ellipsis)},
            confirmButton={TextButton(onClick={browser.detectedDownload="";onDownload(link)}){Text("Continue")}},
            dismissButton={TextButton(onClick={browser.detectedDownload=""}){Text("Cancel")}})
    }
    if(dialog.isNotEmpty()) {
        ModalBottomSheet(onDismissRequest={dialog=""}) {
            Column(Modifier.fillMaxWidth().heightIn(max=520.dp).padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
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
                        if(candidates.isEmpty()) Text("No media found. Play the video briefly, then scan again.")
                        else Text("${candidates.size} media sources · metadata loads as cards appear",style=MaterialTheme.typography.bodySmall)
                        LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            items(candidates,key={it.url}){item->
                                MediaResultCard(item,onDownload={dialog="";onDownload(it)},onPreview={preview=it},onStream={link,title->dialog="";onStream(link,title)})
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
private fun MediaResultCard(item:MediaLinkResult,onDownload:(String)->Unit,onPreview:(MediaLinkResult)->Unit,onStream:(String,String)->Unit) {
    val context=LocalContext.current
    val enriched by produceState(item,item.url,item){
        value=withContext(Dispatchers.IO){MediaProbe.enrich(item)}
    }
    var selected by remember(enriched.url){mutableStateOf<MediaVariant?>(null)}
    val quality=selected?:enriched.variants.firstOrNull()
    val format=mediaSuffix(enriched.url).uppercase().ifBlank{enriched.mime?.substringAfter('/')?.uppercase()?:enriched.kind}
    GlassPanel(Modifier.fillMaxWidth(),22){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                if(enriched.thumbnail!=null) AsyncImage(model=enriched.thumbnail,contentDescription="Media thumbnail",
                    modifier=Modifier.width(106.dp).height(72.dp).clip(RoundedCornerShape(12.dp)),contentScale=ContentScale.Crop)
                else Surface(Modifier.width(94.dp).height(68.dp),shape=RoundedCornerShape(12.dp),
                    color=MaterialTheme.colorScheme.primary.copy(alpha=0.15f)){
                    Box(contentAlignment=Alignment.Center){Text(if(enriched.kind=="Audio")"♫" else "▶",style=MaterialTheme.typography.headlineMedium)}
                }
                Column(Modifier.weight(1f)) {
                    Text(enriched.title.ifBlank{Uri.parse(enriched.url).lastPathSegment?:enriched.kind},style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text("${enriched.kind} · $format",style=MaterialTheme.typography.labelMedium)
                    Text(if(enriched.live)"Live stream" else "Duration: ${formatDuration(enriched.duration)}",style=MaterialTheme.typography.bodySmall)
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Text(if(enriched.height!=null)"${enriched.height}p" else "Resolution unknown",style=MaterialTheme.typography.bodySmall)
                Text(when{
                    enriched.bytes!=null -> Formatter.formatShortFileSize(context,enriched.bytes!!)
                    enriched.estimatedBytes!=null -> "≈ "+Formatter.formatShortFileSize(context,enriched.estimatedBytes!!)
                    else -> "Size unknown"
                },style=MaterialTheme.typography.bodySmall)
            }
            if(enriched.variants.isNotEmpty()){
                Text("Available qualities",style=MaterialTheme.typography.labelMedium)
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    items(enriched.variants.distinctBy{it.label}){quality->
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
            Text(enriched.url,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
            if(!enriched.isProtected && enriched.mime?.startsWith("text/html")!=true && enriched.kind in listOf("Video","Audio","HLS","DASH")) {
                OutlinedButton(onClick={onPreview(enriched)},modifier=Modifier.fillMaxWidth()){Text("Preview media")}
            }
            when {
                enriched.isProtected -> Text("Protected or encrypted stream · not downloadable.",style=MaterialTheme.typography.bodySmall)
                enriched.kind=="DASH" -> Text("DASH merging is not yet supported.",style=MaterialTheme.typography.bodySmall)
                enriched.kind=="HLS" && enriched.live -> Text("Live stream saving is not supported.",style=MaterialTheme.typography.bodySmall)
                enriched.kind=="HLS" && enriched.requiresMuxer -> Text("Separate audio/video tracks require a muxer.",style=MaterialTheme.typography.bodySmall)
                enriched.kind=="HLS" -> Button(onClick={onStream(quality?.url?:enriched.url,enriched.title.ifBlank{"Video"}+(quality?.label?.let{" "+it}?:""))},modifier=Modifier.fillMaxWidth(),enabled=enriched.verified){Text("Download "+(quality?.label?:"video"))}
                enriched.mime?.startsWith("text/html")==true -> Text("This link points to a webpage, not a media file.",style=MaterialTheme.typography.bodySmall)
                else -> Button(onClick={onDownload(enriched.url)},modifier=Modifier.fillMaxWidth()){Text("Download file")}
            }
        }
    }
}
