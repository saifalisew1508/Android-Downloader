package com.saif.downloader

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.mozilla.geckoview.*
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MEDIA_EXTENSION="media-bridge@android-downloader.local"
private object GeckoHost {
    private var runtime:GeckoRuntime?=null
    fun get(context:Context):GeckoRuntime=runtime?:GeckoRuntime.create(context.applicationContext).also{runtime=it}
}

class GeckoTab(val session:GeckoSession, initial:String, val privateMode:Boolean){
    var url by mutableStateOf(initial)
    var title by mutableStateOf("")
    var back by mutableStateOf(false)
    var forward by mutableStateOf(false)
    val sources=mutableStateMapOf<String,MediaLinkResult>()
    val cache=mutableMapOf<MediaLinkResult,MediaLinkResult>()
    var generation=0
}

class GeckoBrowser(private val context:Context,private val settings:AppSettings){
    val runtime=GeckoHost.get(context)
    val controller=runtime.webExtensionController
    val tabs=mutableStateListOf<GeckoTab>()
    var selected by mutableIntStateOf(0)
    val current get()=tabs[selected]
    var bridgeStatus by mutableStateOf("Starting media detector…")
    private var extension:WebExtension?=null
    private var closed=false
    init{
        applyDns(settings.geckoDns);applyCookies()
        val urls=if(settings.restoreTabs)settings.values("gecko_tabs").filter{validatedUrl(it)!=null}.take(12)else emptyList()
        if(urls.isEmpty())newTab()else urls.forEach{newTab(it)}
        selected=0
        controller.ensureBuiltIn("resource://android/assets/media-bridge/",MEDIA_EXTENSION).accept({ext->
            if(!closed&&ext!=null){extension=ext;tabs.forEach{attachBridge(it,ext)};bridgeStatus="Media detector ready";tabs.filter{it.url.isNotBlank()}.forEach{it.session.reload()}}
        },{error->bridgeStatus="Media detector failed: "+(error?.message?:"Unknown error")})
    }
    fun applyDns(endpoint:String){
        if(endpoint.isBlank())runtime.settings.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_DISABLED)
        else{
            require(validatedUrl(endpoint)!=null&&endpoint.startsWith("https://")){"Enter an HTTPS resolver URL"}
            runtime.settings.setTrustedRecursiveResolverUri(endpoint)
            runtime.settings.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_ONLY)
        }
        settings.geckoDns=endpoint
    }
    fun applyCookies(){runtime.settings.contentBlocking.setCookieBehavior(if(settings.cookies)ContentBlocking.CookieBehavior.ACCEPT_ALL else ContentBlocking.CookieBehavior.ACCEPT_NONE)}
    fun clearCookies(){runtime.storageController.clearData(StorageController.ClearFlags.COOKIES)}
    fun clearSites(){
        runtime.storageController.clearData(StorageController.ClearFlags.SITE_DATA)
        settings.save("gecko_tabs",emptyList());settings.save("history",emptyList());settings.save("searches",emptyList())
        tabs.forEach{it.session.close()};tabs.clear();newTab()
    }
    fun persist(){if(settings.restoreTabs)settings.save("gecko_tabs",tabs.filter{!it.privateMode}.map{it.url})}
    private fun attachBridge(tab:GeckoTab,ext:WebExtension){
        tab.session.webExtensionController.setMessageDelegate(ext,object:WebExtension.MessageDelegate{
            override fun onMessage(nativeApp:String,message:Any,sender:WebExtension.MessageSender):GeckoResult<Any>?{
                if(closed||sender.session!=tab.session||message !is JSONObject)return null
                val page=validatedUrl(sender.url.orEmpty())?:return null
                if(tab.url.isBlank())return null
                val array=message.optJSONArray("media")?:return null
                for(i in 0 until minOf(array.length(),12)){
                    val item=array.optJSONObject(i)?:continue
                    val link=validatedUrl(item.optString("url"))?:continue
                    val type=if(item.optString("type")=="HLS"||mediaSuffix(link)=="m3u8")"HLS" else if(mediaSuffix(link)=="mpd")"DASH" else "Video"
                    val height=item.optInt("height").takeIf{it>0}
                    val width=item.optInt("width").takeIf{it>0}
                    val secs=item.optDouble("duration").takeIf{it.isFinite()&&it>0}
                    val poster=validatedUrl(item.optString("poster"))
                    val media=MediaLinkResult(link,type,title=item.optString("title").take(160).ifBlank{mediaFileTitle(link)},thumbnail=poster,duration=secs,width=width,height=height,playback=true,request=MediaRequestContext(publicOrigin(page),item.optString("agent").take(500)))
                    val key=link+":"+(height?:0)
                    // Replace the early no-metadata observation rather than duplicating it.
                    if(height!=null)tab.sources.remove(link+":0")
                    if(height==null&&tab.sources.values.any{it.url==link&&it.height!=null})continue
                    if(tab.sources.size>=16&&!tab.sources.containsKey(key))continue
                    if(tab.sources[key]!=media)tab.sources[key]=media
                }
                return null
            }
        },"downloader")
    }
    fun newTab(url:String="",privateMode:Boolean=false){
        if(tabs.size>=20)return
        val session=GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(privateMode).build())
        val tab=GeckoTab(session,url,privateMode)
        session.navigationDelegate=object:GeckoSession.NavigationDelegate{
            override fun onLocationChange(session:GeckoSession,url:String?,perms:MutableList<GeckoSession.PermissionDelegate.ContentPermission>,hasUserGesture:Boolean){
                val next=url?.takeUnless{it=="about:blank"}.orEmpty()
                if(tab.url!=next){tab.sources.clear();tab.cache.clear();tab.generation++}
                tab.url=next
                if(!privateMode&&settings.historyEnabled&&validatedUrl(next)!=null&&(settings.searchHistory||!next.contains("google.com/search?")))settings.save("history",listOf(next)+settings.values("history"))
                persist()
            }
            override fun onCanGoBack(session:GeckoSession,canGoBack:Boolean){tab.back=canGoBack}
            override fun onCanGoForward(session:GeckoSession,canGoForward:Boolean){tab.forward=canGoForward}
        }
        session.contentDelegate=object:GeckoSession.ContentDelegate{
            override fun onTitleChange(session:GeckoSession,title:String?){tab.title=title.orEmpty()}
        }
        tabs.add(tab);selected=tabs.lastIndex
        extension?.let{attachBridge(tab,it)}
        session.open(runtime)
        if(url.isNotBlank())session.loadUri(url)
        persist()
    }
    fun navigate(value:String){
        val input=value.trim();if(input.isEmpty())return
        val target=validatedUrl(input)?: (if(!input.contains(' ')&&input.contains('.'))validatedUrl("https://"+input)else null)?: "https://www.google.com/search?q="+Uri.encode(input)
        if(!current.privateMode&&settings.searchHistory&&target.startsWith("https://www.google.com/search?q="))settings.save("searches",listOf(input)+settings.values("searches"))
        current.sources.clear();current.cache.clear();current.generation++;current.url=target;current.session.loadUri(target);persist()
    }
    fun home(){current.sources.clear();current.cache.clear();current.generation++;current.url="";current.session.loadUri("about:blank");persist()}
    fun reload(){current.sources.clear();current.cache.clear();current.generation++;current.session.reload()}
    fun closeTab(index:Int){
        if(tabs.size==1){home();return}
        val old=tabs[index]
        // GeckoView releases its previous session when selection is updated.
        tabs.removeAt(index);selected=selected.coerceAtMost(tabs.lastIndex)
        android.os.Handler(android.os.Looper.getMainLooper()).post{old.session.close()}
        persist()
    }
    fun close(){closed=true;tabs.forEach{it.session.close()};tabs.clear();controller.setPromptDelegate(null)}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeckoBrowserPanel(browser:GeckoBrowser,settings:AppSettings,onSettings:()->Unit,onLegacy:()->Unit,onVerifiedDownload:(MediaLinkResult)->Unit,onStream:(String,String,MediaRequestContext)->Unit){
    val tab=browser.current
    LaunchedEffect(tab){browser.tabs.forEach{browser.controller.setTabActive(it.session,it==tab)}}
    val focus=LocalFocusManager.current
    var address by remember(tab,tab.url){mutableStateOf(tab.url)}
    var menu by remember{mutableStateOf(false)}
    var dialog by remember{mutableStateOf("")}
    var preview by remember{mutableStateOf<MediaLinkResult?>(null)}
    var results by remember{mutableStateOf<List<MediaLinkResult>>(emptyList())}
    var busy by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    fun find(force:Boolean=false){
        if(busy)return
        if(force)tab.cache.clear()
        dialog="Media";busy=true;results=emptyList()
        val generation=tab.generation
        val observed=tab.sources.values.toList().sortedByDescending{it.duration?:0.0}.take(12)
        scope.launch{
            try{
                val verified=observed.map{source->
                    tab.cache[source]?:withContext(Dispatchers.IO){MediaProbe.enrich(source)}.also{if(tab.generation==generation)tab.cache[source]=it}
                }
                if(tab.generation==generation)results=verified.distinctBy{Triple(it.finalUrl?:it.url,it.width,it.height)}
            }finally{busy=false}
        }
    }
    BackHandler(tab.url.isNotBlank()){if(tab.back)tab.session.goBack()else browser.home()}
    Column(Modifier.fillMaxSize()){
        Box(Modifier.weight(1f).fillMaxWidth()){
            AndroidView(factory={GeckoView(it)},modifier=Modifier.fillMaxSize(),
                update={view->if(view.session!=tab.session){view.releaseSession();view.setSession(tab.session)}},
                onRelease={it.releaseSession()})
            if(tab.url.isBlank()){
                Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
                    Column(Modifier.fillMaxSize().padding(28.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
                        Text(if(tab.privateMode)"Private browsing" else "Explore",style=MaterialTheme.typography.headlineLarge)
                        Text("Search or enter a web address")
                        Spacer(Modifier.height(18.dp))
                        OutlinedButton(onClick={dialog="Extensions"}){Text("Extensions")}
                    }
                }
            }
            if(tab.url.isNotBlank()&&tab.sources.isNotEmpty())FloatingActionButton(onClick={find()},modifier=Modifier.align(Alignment.BottomEnd).padding(16.dp).semantics{contentDescription="Find media"}){
                Text("↓ "+tab.sources.size)
            }
        }
        GlassPanel(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=4.dp),18){
            Column(Modifier.padding(horizontal=8.dp,vertical=5.dp)){
                OutlinedTextField(value=address,onValueChange={address=it},singleLine=true,modifier=Modifier.fillMaxWidth(),
                    placeholder={Text("Search or enter URL")},keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(imeAction=androidx.compose.ui.text.input.ImeAction.Go),
                    keyboardActions=androidx.compose.foundation.text.KeyboardActions(onGo={focus.clearFocus();browser.navigate(address)}),
                    trailingIcon={TextButton(onClick={focus.clearFocus();browser.navigate(address)}){Text("Go")}})
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                    IconButton(onClick={browser.home()},modifier=Modifier.semantics{contentDescription="Home"}){Text("⌂")}
                    IconButton(onClick={tab.session.goBack()},enabled=tab.back){Text("‹")}
                    IconButton(onClick={tab.session.goForward()},enabled=tab.forward){Text("›")}
                    IconButton(onClick={browser.reload()}){Text("↻")}
                    TextButton(onClick={dialog="Tabs"}){Text("▣ "+browser.tabs.size)}
                    Box{
                        IconButton(onClick={menu=true},modifier=Modifier.semantics{contentDescription="Browser menu"}){Text("⋮")}
                        DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
                            listOf("New tab","Private tab","Extensions","Secure DNS","Find media","Bookmarks","History","Settings","Legacy browser").forEach{label->
                                DropdownMenuItem(text={Text(label)},onClick={menu=false;when(label){
                                    "New tab"->browser.newTab()
                                    "Private tab"->browser.newTab(privateMode=true)
                                    "Settings"->onSettings()
                                    "Legacy browser"->onLegacy()
                                    "Find media"->find()
                                    else->dialog=label
                                }})
                            }
                        }
                    }
                }
            }
        }
    }
    if(dialog=="Extensions")GeckoExtensions(browser,onClose={dialog=""})
    if(dialog=="Secure DNS")GeckoDnsDialog(browser,settings){dialog=""}
    if(dialog=="Tabs")AlertDialog(onDismissRequest={dialog=""},title={Text("Tabs")},text={
        LazyColumn(Modifier.heightIn(max=400.dp)){
            items(browser.tabs.toList()){item->
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick={browser.selected=browser.tabs.indexOf(item);dialog=""},modifier=Modifier.weight(1f)){Text(item.title.ifBlank{item.url.ifBlank{"New tab"}})}
                    TextButton(onClick={browser.closeTab(browser.tabs.indexOf(item))}){Text("×")}
                }
            }
        }
    },confirmButton={TextButton(onClick={browser.newTab();dialog=""}){Text("New tab")}},dismissButton={TextButton(onClick={dialog=""}){Text("Close")}})
    if(dialog=="Bookmarks"||dialog=="History"){
        val key=if(dialog=="Bookmarks")"bookmarks" else "history"
        AlertDialog(onDismissRequest={dialog=""},title={Text(dialog)},text={LazyColumn(Modifier.heightIn(max=400.dp)){items(settings.values(key)){link->TextButton(onClick={browser.navigate(link);dialog=""}){Text(link)}}}},
            confirmButton={TextButton(onClick={if(key=="bookmarks"&&validatedUrl(tab.url)!=null&&!tab.privateMode)settings.save(key,listOf(tab.url)+settings.values(key));dialog=""}){Text(if(key=="bookmarks")"Bookmark page"else "Close")}})
    }
    if(dialog=="Media")ModalBottomSheet(onDismissRequest={dialog=""}){
        Column(Modifier.fillMaxWidth().padding(16.dp)){
            Text("Media",style=MaterialTheme.typography.headlineSmall)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(if(busy)"Checking media sources…"else if(results.isEmpty())browser.bridgeStatus+". Play a video first."else "${results.count{it.verified}} verified media sources",Modifier.weight(1f))
                if(!busy)TextButton(onClick={find(true)}){Text("Rescan")}
            }
            if(!busy&&results.isNotEmpty()&&results.none{it.verified}){
                Text("No downloadable source verified. Check the source status below.",style=MaterialTheme.typography.bodySmall)
            }
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.heightIn(max=480.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                items(results){item->MediaResultCard(item,{dialog="";onVerifiedDownload(it)},{preview=it;dialog=""},{url,title,request->dialog="";onStream(url,title,request)})}
            }
        }
    }
    preview?.let{MediaPreview(it){preview=null}}
}
