package com.saif.downloader

import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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

    init {CookieManager.getInstance().setAcceptCookie(settings.cookies)}

    fun getView():WebView = views.getOrPut(current) {
        val id=current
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
        active.evaluateJavascript("""
            (() => {
              const found = new Set();
              const add = v => { try { const u=new URL(v,document.baseURI); if(/^https?:$/.test(u.protocol)) found.add(u.href); } catch(e){} };
              document.querySelectorAll('video,audio,video source,audio source').forEach(e=>{if(e.currentSrc)add(e.currentSrc);if(e.src)add(e.src);});
              document.querySelectorAll('a[href]').forEach(e=>{if(/\.(mp4|webm|mov|mkv|mp3|m4a|wav|ogg|jpg|jpeg|png|webp|pdf|zip|m3u8|mpd)([?#]|$)/i.test(e.href))add(e.href);});
              return JSON.stringify(Array.from(found).slice(0,80));
            })()
        """.trimIndent()) { result ->
            val list=runCatching {
                val decoded=JSONTokener(result).nextValue() as String
                val array=JSONArray(decoded)
                (0 until array.length()).mapNotNull { index ->
                    val u=validatedUrl(array.getString(index)) ?: return@mapNotNull null
                    val suffix=Uri.parse(u).path.orEmpty().substringAfterLast('.').lowercase()
                    MediaLinkResult(u,when(suffix){"m3u8"->"HLS";"mpd"->"DASH";else->kindOf(Uri.parse(u).lastPathSegment.orEmpty(),null).label})
                }
            }.getOrDefault(emptyList())
            onResult(list)
        }
    }
    fun close(){closed=true;views.values.forEach{(it.parent as? ViewGroup)?.removeView(it);it.destroy()};views.clear()}
}

data class MediaLinkResult(val url:String,val kind:String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserPanel(browser:BrowserSession,onDownload:(String)->Unit) {
    var address by remember(browser.activeId,browser.url){mutableStateOf(browser.url)}
    var menu by remember {mutableStateOf(false)}
    var dialog by remember {mutableStateOf("")}
    var candidates by remember {mutableStateOf(emptyList<MediaLinkResult>())}
    var detecting by remember {mutableStateOf(false)}
    val clipboard=LocalClipboardManager.current
    val url=browser.url
    BackHandler(url.isNotEmpty()){if(!browser.back())browser.home()}
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        GlassPanel(Modifier.fillMaxWidth(),26) {
            Column(Modifier.padding(8.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(address,{address=it},Modifier.weight(1f),singleLine=true,
                        shape=RoundedCornerShape(22.dp),placeholder={Text("Search or enter URL")},
                        keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(imeAction=androidx.compose.ui.text.input.ImeAction.Go),
                        keyboardActions=androidx.compose.foundation.text.KeyboardActions(onGo={browser.navigate(address)}))
                    FilledTonalButton(onClick={browser.navigate(address)},contentPadding=PaddingValues(horizontal=12.dp)){Text("Go")}
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick={browser.home()}){Text("Home")}
                    TextButton(onClick={browser.back()}){Text("‹",style=MaterialTheme.typography.titleLarge)}
                    TextButton(onClick={browser.reload()}){Text("↻",style=MaterialTheme.typography.titleLarge)}
                    TextButton(onClick={dialog="Tabs"}){Text("Tabs ${browser.count}")}
                    Box {
                        TextButton(onClick={menu=true}){Text("⋮",style=MaterialTheme.typography.titleLarge)}
                        DropdownMenu(menu,{menu=false}) {
                            DropdownMenuItem(text={Text("New tab")},onClick={browser.newTab();menu=false})
                            DropdownMenuItem(text={Text("Forward")},onClick={browser.forward();menu=false})
                            DropdownMenuItem(text={Text("Paste address")},onClick={address=clipboard.getText()?.text.orEmpty();menu=false})
                            DropdownMenuItem(text={Text("Copy link")},onClick={clipboard.setText(androidx.compose.ui.text.AnnotatedString(url));menu=false})
                            DropdownMenuItem(text={Text("Add bookmark")},onClick={browser.bookmark();menu=false})
                            DropdownMenuItem(text={Text("Bookmarks")},onClick={dialog="Bookmarks";menu=false})
                            DropdownMenuItem(text={Text("History")},onClick={dialog="History";menu=false})
                            DropdownMenuItem(text={Text(if(browser.desktop)"Mobile site" else "Desktop site")},onClick={browser.toggleDesktop();menu=false})
                        }
                    }
                }
            }
        }
        if(url.isBlank()) {
            GlassPanel(Modifier.weight(1f).fillMaxWidth(),32) {
                Column(Modifier.align(Alignment.Center).padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    Text("◎",style=MaterialTheme.typography.displayLarge)
                    Text("Explore the web",style=MaterialTheme.typography.headlineSmall)
                    Text("Open a site or enter a direct file link to find downloadable media.",style=MaterialTheme.typography.bodyMedium)
                    Button(onClick={onDownload(address)},enabled=validatedUrl(address)!=null){Text("Download entered link")}
                    if(browser.saved("bookmarks").isNotEmpty()) OutlinedButton(onClick={dialog="Bookmarks"}){Text("Open bookmarks")}
                }
            }
        } else {
            key(browser.activeId) {
                AndroidView(factory={
                    browser.getView().also {v->(v.parent as? ViewGroup)?.removeView(v)}
                },modifier=Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)))
            }
            GlassPanel(Modifier.fillMaxWidth(),30) {
                Row(Modifier.fillMaxWidth().padding(8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Button(onClick={detecting=true;browser.detect{candidates=it;detecting=false;dialog="Media"}},enabled=!detecting,modifier=Modifier.weight(1f)) {
                        Text(if(detecting)"Scanning…" else "Find media")
                    }
                    OutlinedButton(onClick={onDownload(url)}){Text("URL")}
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
                        if(candidates.isEmpty()) Text("No direct media links were found on this page.")
                        LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            items(candidates){item->
                                GlassPanel(Modifier.fillMaxWidth(),20) {
                                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                        Text(item.kind,style=MaterialTheme.typography.labelLarge)
                                        Text(Uri.parse(item.url).lastPathSegment ?: item.url,maxLines=2,overflow=TextOverflow.Ellipsis)
                                        if(item.kind in listOf("HLS","DASH")) Text("Adaptive stream detected. Stream saving is not available in this version.",style=MaterialTheme.typography.bodySmall)
                                        else Button(onClick={dialog="";onDownload(item.url)}){Text("Download")}
                                    }
                                }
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
}
