package com.saif.downloader

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

internal fun socialPage(url:String):Boolean{
    val host=validatedUrl(url)?.let{Uri.parse(it).host?.lowercase()}?:return false
    return listOf("instagram.com","facebook.com","fb.watch","fb.com","tiktok.com","x.com","twitter.com","reddit.com","redd.it").any{
        host==it||host.endsWith("."+it)
    }&&!isVideoRequest(url)&&mediaSuffix(url) !in listOf("png","jpg","webp","jpeg")
}

private const val MEDIA_EXTENSION="media-bridge@android-downloader.local"
internal object GeckoHost {
    private var runtime:GeckoRuntime?=null
    fun get(context:Context):GeckoRuntime=runtime?:GeckoRuntime.create(context.applicationContext).also{runtime=it}
}

class GeckoTab(val session:GeckoSession, initial:String, val privateMode:Boolean){
    internal var surface by mutableStateOf(TabSurface.initial(initial,false))
    internal var openerKey:String?=null
    val previewKey=java.util.UUID.randomUUID().toString()
    var url by mutableStateOf(initial)
    var title by mutableStateOf("")
    var back by mutableStateOf(false)
    var forward by mutableStateOf(false)
    var videoPresent by mutableStateOf(false)
    var playerSeconds by mutableStateOf<Double?>(null)
    var playerPage:String?=null
    var feedMode by mutableStateOf(false)
    var missingCurrent by mutableStateOf(false)
    var slots by mutableStateOf<Map<String,Int>>(emptyMap())
    fun resetFeed(){playerSeconds=null;playerPage=null;videoPresent=false;feedMode=false;missingCurrent=false;slots=emptyMap()}
    val sources=mutableStateMapOf<String,MediaLinkResult>()
    internal val cache=PageProbeCache()
    var desktop by mutableStateOf(false)
    var previewImage by mutableStateOf<android.graphics.Bitmap?>(null)
    var waitingForBridge=false
    var generation=0
    var lastUse=System.currentTimeMillis()
    var loadProgress by mutableIntStateOf(100)
    var captureVersion by mutableIntStateOf(0)
    var snapshotSerial=0L
    var scrolled=0
    var hideToolbar by mutableStateOf(false)
    var favicon:String?=null
    var deferredLoad=false
    var pageTitle by mutableStateOf("")
    var pagePoster by mutableStateOf<String?>(null)
    var highlights by mutableStateOf("")
}

class GeckoBrowser(private val context:Context,private val settings:AppSettings){
    val runtime=GeckoHost.get(context)
    val controller=runtime.webExtensionController
    internal val addons=ExtensionActions(this)
    var manageId by mutableStateOf("")
    val tabs=mutableStateListOf<GeckoTab>()
    val closedTabs=mutableStateListOf<String>()
    var selected by mutableIntStateOf(0)
    val current get()=tabs[selected]
    var attachmentTab:GeckoTab?=null
    var attachment by mutableStateOf<WebResponse?>(null)
    val fileScope=kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()+Dispatchers.IO)
    var startSection=""
    var focusAddress by mutableStateOf(false)
    var bridgeStatus by mutableStateOf("Starting media detector…")
    private var extension:WebExtension?=null
    private var closed=false
    private var initializing=true
    private var bridgeReady=false
    private val handler=android.os.Handler(android.os.Looper.getMainLooper())
    private val startWaiting=Runnable{
        if(!closed){
            bridgeReady=true
            tabs.filter{it.waitingForBridge && !it.deferredLoad}.forEach{
                it.waitingForBridge=false
                if(it.url.isNotBlank())it.session.loadUri(it.url)
            }
        }
    }
    fun loadRestored(tab:GeckoTab){
        if(!tab.deferredLoad)return
        tab.deferredLoad=false
        if(bridgeReady){tab.waitingForBridge=false;tab.session.loadUri(tab.url)}
    }
    fun activate(tab:GeckoTab){
        val index=tabs.indexOf(tab)
        if(index>=0){selected=index;persist()}
    }
    init{
        try{
            applyDns(settings.geckoDns,settings.dnsLevel(),settings.values("dnsExceptions"))
        }catch(_:IllegalArgumentException){
            // A malformed saved custom URL must not force a silent plaintext fallback.
            applyDns("https://invalid.invalid/dns-query","Max",emptyList())
            android.widget.Toast.makeText(context,"Invalid saved DNS. Choose a provider in Security and privacy.",1).show()
        }
        applyPreferences()
        val urls=if(settings.restoreTabs)settings.values("gecko_tabs").filter{validatedUrl(it)!=null}.take(20)else emptyList()
        val labels=settings.values("gecko_labels")
        val times=settings.values("gecko_times")
        val now=System.currentTimeMillis()
        val days=when(settings.choice("expire","Manually")){"After one day"->1;"After one week"->7;"After one month"->30;else->0}
        urls.forEachIndexed{i,url->
            val stamp=times.getOrNull(i)?.substringAfter('|')?.toLongOrNull()?:now
            if(keepRestoredTab(i,days,now,stamp)){
                newTab(url)
                tabs.last().lastUse=stamp
                tabs.last().title=labels.getOrNull(i)?.substringAfter('|',"").orEmpty()
            }
        }
        if(tabs.isEmpty())newTab()
        selected=0
        if(settings.flag("private_start",false))newTab(privateMode=true)
        else if(urls.isNotEmpty()&&settings.flag("home_start",false))newTab()
        initializing=false
        if(!current.privateMode)warmIcons(context.applicationContext,fileScope)
        controller.list().accept({addons.update(it.orEmpty())},{})
        // Start initial URLs once. A late extension must never reload a form or a POST.
        handler.postDelayed(startWaiting,1500)
        controller.ensureBuiltIn("resource://android/assets/media-bridge/",MEDIA_EXTENSION).accept({ext->
            if(!closed&&ext!=null){
                extension=ext
                ext.setMessageDelegate(object:WebExtension.MessageDelegate{
                    override fun onMessage(nativeApp:String,message:Any,sender:WebExtension.MessageSender):GeckoResult<Any>?{
                        if(closed||sender.session!=null||message !is JSONObject||!settings.adBlock)return GeckoResult.fromValue<Any>(false)
                        val site=AdBlock.host(message.optString("page"))
                        val blocked=AdBlock.blocked(message.optString("resource"),site,settings)
                        return GeckoResult.fromValue<Any>(blocked)
                    }
                },"velox_filter")
                tabs.forEach{attachBridge(it,ext)}
                bridgeStatus="Media detector ready"
            }
            handler.removeCallbacks(startWaiting)
            startWaiting.run()
        },{error->
            bridgeStatus="Media detector failed: "+(error?.message?:"Unknown error")
            handler.removeCallbacks(startWaiting)
            startWaiting.run()
        })
    }
    internal fun applyAppearance(){
        runtime.settings.setPreferredColorScheme(when(settings.theme){
            "Dark" -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
            "Light" -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
            else -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        })
    }
    fun applyPreferences(){
        applyAppearance()
        val protection=settings.choice("protection","Standard")
        runtime.settings.contentBlocking.setAntiTracking(when(protection){
            "Off"->ContentBlocking.AntiTracking.NONE
            "Strict"->ContentBlocking.AntiTracking.STRICT
            "Custom"->trackerTypes.entries.fold(0){mask,(name,bit)->if(settings.flag("block_$name",true))mask or bit else mask}
            else->ContentBlocking.AntiTracking.DEFAULT
        })
        runtime.settings.setFingerprintingProtection(settings.flag("fingerprint",true))
        runtime.settings.setFingerprintingProtectionPrivateBrowsing(true)
        runtime.settings.setGlobalPrivacyControl(settings.flag("gpc",false))
        applyCookies()
        tabs.forEach{it.session.settings.setUseTrackingProtection(protection!="Off")}
        runtime.settings.setAllowInsecureConnections(when(settings.choice("https","Off")){
            "All tabs"->GeckoRuntimeSettings.HTTPS_ONLY
            "Private tabs"->GeckoRuntimeSettings.HTTPS_ONLY_PRIVATE
            else->GeckoRuntimeSettings.ALLOW_ALL
        })
        runtime.settings.setForceUserScalableEnabled(settings.flag("forceZoom",false))
        val scale=settings.choice("zoom","System").toIntOrNull()
        runtime.settings.setAutomaticFontSizeAdjustment(scale==null)
        if(scale!=null)runtime.settings.setFontSizeFactor(scale/100f)
        val locale=settings.choice("language","System")
        runtime.settings.setLocales(if(locale=="System")null else arrayOf(locale))
    }
    fun applyDns(endpoint:String,level:String,exceptions:List<String>){
        require(level in setOf("Default","Off","Max","Increased")){"Unknown DNS mode"}
        val manual=level=="Increased"||level=="Max"
        val url=if(manual)resolverUrl(endpoint) else ""
        require(exceptions.size<=100 && exceptions.all(::validDnsException)){"Invalid DNS exception"}
        val mode=when(level){
            "Default"->GeckoRuntimeSettings.TRR_MODE_OFF
            "Increased"->GeckoRuntimeSettings.TRR_MODE_FIRST
            "Max"->GeckoRuntimeSettings.TRR_MODE_ONLY
            else->GeckoRuntimeSettings.TRR_MODE_DISABLED
        }
        runtime.settings.apply{
            setDohAutoselectEnabled(level=="Default")
            setTrustedRecursiveResolverExcludedDomains(exceptions)
            setTrustedRecursiveResolverUri(url)
            setTrustedRecursiveResolverMode(mode)
        }
        settings.saveDns(level,url,exceptions)
    }
    fun applyCookies(){
        val mode=when{
            !settings.cookies->ContentBlocking.CookieBehavior.ACCEPT_NONE
            settings.choice("protection","Standard")=="Off"->ContentBlocking.CookieBehavior.ACCEPT_ALL
            settings.choice("protection","Standard")=="Custom" && !settings.flag("isolate",true)->ContentBlocking.CookieBehavior.ACCEPT_ALL
            else->ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
        }
        runtime.settings.contentBlocking.setCookieBehavior(mode)
        runtime.settings.contentBlocking.setCookieBehaviorPrivateMode(mode)
    }
    fun quit(finish:()->Unit){
        if(settings.flag("quitTabs",true)){
            settings.save("gecko_tabs",emptyList());settings.save("gecko_labels",emptyList());settings.save("gecko_times",emptyList())
            initializing=true
        }else persist()
        if(settings.flag("quitHistory",true)){
            settings.save("history",emptyList());settings.save("searches",emptyList());closedTabs.clear()
        }
        var flags=0L
        if(settings.flag("quitCookies",true))flags=flags or StorageController.ClearFlags.COOKIES or StorageController.ClearFlags.DOM_STORAGES or StorageController.ClearFlags.AUTH_SESSIONS
        if(settings.flag("quitCache",true))flags=flags or StorageController.ClearFlags.ALL_CACHES
        if(settings.flag("quitPermissions",true))flags=flags or StorageController.ClearFlags.SITE_SETTINGS
        if(flags==0L)finish() else runtime.storageController.clearData(flags).accept({finish()},{
            initializing=false
            android.widget.Toast.makeText(context,"Could not clear all selected data. Please retry.",1).show()
        })
    }
    fun clearCookies(){runtime.storageController.clearData(StorageController.ClearFlags.COOKIES)}
    fun clearSites(){
        dismissUndo()
        attachment?.discardBody();attachment=null
        runtime.storageController.clearData(StorageController.ClearFlags.SITE_DATA)
        settings.save("gecko_tabs",emptyList());settings.save("gecko_labels",emptyList());settings.save("history",emptyList());settings.save("searches",emptyList())
        closedTabs.clear();tabs.forEach{it.session.close()};tabs.clear();newTab()
    }
    fun persist(){
        if(closed || initializing || !settings.restoreTabs)return
        tabs.getOrNull(selected)?.lastUse=System.currentTimeMillis()
        val normal=tabs.filter{!it.privateMode}.sortedByDescending{it===tabs.getOrNull(selected)}
        settings.save("gecko_tabs",normal.map{it.url})
        settings.save("gecko_times",normal.filter{validatedUrl(it.url)!=null}.mapIndexed{i,t->"$i|"+t.lastUse})
        settings.save("gecko_labels",normal.filter{validatedUrl(it.url)!=null}.mapIndexed{i,t->"$i|"+t.title.take(120)})
    }
    private fun attachBridge(tab:GeckoTab,ext:WebExtension){
        tab.session.webExtensionController.setMessageDelegate(ext,object:WebExtension.MessageDelegate{
            override fun onMessage(nativeApp:String,message:Any,sender:WebExtension.MessageSender):GeckoResult<Any>?{
                if(closed||sender.session!=tab.session||message !is JSONObject)return null
                val page=validatedUrl(sender.url.orEmpty())?:return null
                if(tab.url.isBlank())return null
                if(message.optBoolean("preloadAllowed"))return GeckoResult.fromValue<Any>(
                    !tab.privateMode && tab===tabs.getOrNull(selected) && page==tab.url && settings.flag("preload",true))
                if(message.has("highlights")&&page==tab.url){tab.highlights=message.optString("highlights").take(1400);return null}
                if(message.has("pageTitle")){
                    if(page.substringBefore("#")==tab.url.substringBefore("#") && message.optString("pageUrl").substringBefore("#")==page.substringBefore("#")){
                        tab.favicon=validatedUrl(message.optString("pageIcon"))
                        tab.pageTitle=message.optString("pageTitle").take(160)
                        tab.pagePoster=validatedUrl(message.optString("pagePoster"))
                    }
                    return null
                }
                val array=message.optJSONArray("media")?:return null
                val info=message.optJSONObject("windowInfo")
                if(info!=null){
                    val top=info.optString("page").substringBefore("#")==tab.url.substringBefore("#")
                    val visible=info.optBoolean("video")
                    if((visible && (top || !tab.videoPresent)) || tab.playerPage==page || (!tab.videoPresent && top)){
                        tab.playerPage=if(visible)page else null
                        tab.playerSeconds=info.optDouble("seconds").takeIf{visible&&it.isFinite()&&it>0}
                        tab.videoPresent=info.optBoolean("video")
                        tab.feedMode=info.optBoolean("feed")&&tab.videoPresent
                        tab.missingCurrent=info.optBoolean("missing")
                        tab.slots=buildMap{
                            for(j in 0 until minOf(5,array.length())){
                                val row=array.optJSONObject(j)?:continue
                                val url=validatedUrl(row.optString("url"))?:continue
                                put(url,row.optInt("slot"))
                            }
                        }
                    }
                }
                for(i in 0 until array.length()){
                    val item=array.optJSONObject(i)?:continue
                    val link=validatedUrl(item.optString("url"))?:continue
                    if(AdBlock.blocked(link,AdBlock.host(tab.url),settings))continue
                    val type=if(item.optString("type")=="Image")"Image" else if(item.optString("type")=="HLS"||mediaSuffix(link)=="m3u8")"HLS" else if(item.optString("type")=="DASH"||mediaSuffix(link)=="mpd")"DASH" else "Video"
                    val height=normalizedHeight(item.optInt("height").takeIf{it>0})
                    val width=item.optInt("width").takeIf{it>0}
                    val secs=item.optDouble("duration").takeIf{it.isFinite()&&it>0}
                    val frame=item.optString("frame").takeIf{it.startsWith("data:image/jpeg;base64,")&&it.length<80000}
                    val poster=validatedUrl(item.optString("poster"))
                    val audio=validatedUrl(item.optString("audioTrack"))?.takeIf{
                        item.optBoolean("published") && type=="Video" &&
                            Uri.parse(it).host?.endsWith(".googlevideo.com")==true &&
                            Uri.parse(link).host?.endsWith(".googlevideo.com")==true
                    }
                    val media=MediaLinkResult(link,type,
                        playerGroup=item.optString("playerGroup").takeIf{it.isNotBlank()&&it.length<=80}?.let{"$page#$it"},
                        sourceQuality=item.optInt("sourceQuality").takeIf{it in 1..16384},
                        backupPoster=validatedUrl(item.optString("backupPoster")),
                        published=item.optBoolean("published"),bytes=item.optLong("bytes").takeIf{it>0},inferred=item.optBoolean("inferred"),hintSeconds=item.optDouble("hintSeconds").takeIf{it.isFinite()&&it>0},title=item.optString("title").take(160).ifBlank{mediaFileTitle(link)},thumbnail=poster,thumbnailFrame=frame,duration=secs,width=width,height=height,playback=item.optBoolean("playback"),request=MediaRequestContext(publicOrigin(page),item.optString("agent").take(500),audio,audio!=null))
                    val key=link+":"+(height?:0)
                    // Replace the early no-metadata observation rather than duplicating it.
                    val previous=tab.sources[key]?:if(height!=null)tab.sources.remove(link+":0") else null
                    if(height==null&&tab.sources.values.any{it.url==link&&it.height!=null})continue
                    if(!media.playback&&tab.sources[key]?.playback==true)continue
                    if(previous?.published==true&&!media.published&&!media.playback)continue
                    val merged=if(previous==null)media else media.copy(
                        playerGroup=media.playerGroup?:previous.playerGroup,sourceQuality=media.sourceQuality?:previous.sourceQuality,
                        backupPoster=media.backupPoster?:previous.backupPoster,
                        bytes=media.bytes?:previous.bytes,title=media.title.takeUnless{it==mediaFileTitle(link)}?:previous.title,
                        thumbnail=poster?:previous.thumbnail,thumbnailFrame=frame?:previous.thumbnailFrame)
                    if(tab.sources[key]!=merged && (info==null || previous==null || !previous.playback))tab.sources[key]=merged
                }
                return null
            }
        },"downloader")
    }
    internal fun extensionTab()=createTab("",current.privateMode,true)
    fun newTab(url:String="",privateMode:Boolean=false){
        createTab(url,privateMode,false)
    }
    private fun createTab(url:String,privateMode:Boolean,fromWindow:Boolean,opener:String?=null):GeckoSession?{
        if(tabs.count{it.privateMode==privateMode}>=20&&!initializing){
            android.widget.Toast.makeText(context,"Close a tab to open another",0).show()
            return null
        }
        val session=GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(privateMode).build())
        session.settings.setUseTrackingProtection(settings.choice("protection","Standard")!="Off")
        val tab=GeckoTab(session,url,privateMode)
        (context as? MainActivity)?.let{ session.permissionDelegate=GeckoAccess(it.siteAccess,tab){!closed && tabs.getOrNull(selected)===tab} }
        tab.openerKey=opener
        tab.surface=TabSurface.initial(url,fromWindow)
        tab.deferredLoad=initializing && tabs.isNotEmpty() && url.isNotBlank()
        tab.waitingForBridge=!fromWindow&&!bridgeReady&&url.isNotBlank()
        if(!privateMode)session.historyDelegate=object:GeckoSession.HistoryDelegate{
            override fun onVisited(session:GeckoSession,url:String,lastVisitedURL:String?,flags:Int):GeckoResult<Boolean>{
                return GeckoResult.fromValue(settings.recordVisit(url) && (url==tab.url || url in settings.values("history")))
            }
            override fun getVisited(session:GeckoSession,urls:Array<out String>):GeckoResult<BooleanArray>{
                val visited=if(settings.historyEnabled)settings.values("history").toHashSet() else emptySet<String>()
                return GeckoResult.fromValue(BooleanArray(urls.size){urls[it] in visited})
            }
        }
        session.progressDelegate=object:GeckoSession.ProgressDelegate{
            override fun onPageStart(session:GeckoSession,url:String){tab.loadProgress=4}
            override fun onProgressChange(session:GeckoSession,progress:Int){
                if(tab.loadProgress<100)tab.loadProgress=maxOf(tab.loadProgress,progress.coerceIn(1,100))
            }
            override fun onPageStop(session:GeckoSession,success:Boolean){
                tab.loadProgress=100
                if(success && !privateMode)tab.captureVersion++
            }
        }
        session.scrollDelegate=object:GeckoSession.ScrollDelegate{
            private val afterScroll=Runnable{if(!closed && tab===tabs.getOrNull(selected))tab.captureVersion++}
            override fun onScrollChanged(session:GeckoSession,scrollX:Int,scrollY:Int){
                if(scrollY<30||scrollY<tab.scrolled-5)tab.hideToolbar=false
                else if(scrollY>150&&scrollY>tab.scrolled+5)tab.hideToolbar=true
                if(!privateMode && scrollY!=tab.scrolled && tab===tabs.getOrNull(selected)){
                    handler.removeCallbacks(afterScroll)
                    handler.postDelayed(afterScroll,350)
                }
                tab.scrolled=scrollY
            }
        }
        session.navigationDelegate=object:GeckoSession.NavigationDelegate{
            override fun onNewSession(session:GeckoSession,uri:String):GeckoResult<GeckoSession>?{
                if(closed||tab!==tabs.getOrNull(selected))return null
                if(uri.isNotBlank()&&uri!="about:blank"&&validatedUrl(uri)==null)return null
                // Gecko opens the child itself and preserves the target window relationship.
                val child=createTab(uri.takeUnless{it=="about:blank"}.orEmpty(),privateMode,true,tab.previewKey)?:return null
                return GeckoResult.fromValue(child)
            }
            override fun onLocationChange(session:GeckoSession,url:String?,perms:MutableList<GeckoSession.PermissionDelegate.ContentPermission>,hasUserGesture:Boolean){
                if(closed||tab !in tabs||tab.waitingForBridge)return
                tab.surface=tab.surface.location(url)
                if(url==null)return
                val next=url.takeUnless{it.equals("about:blank",true)}.orEmpty()
                if(tab.url!=next){tab.favicon=null;tab.pageTitle="";tab.pagePoster=null;tab.title="";tab.highlights="";tab.hideToolbar=false;tab.scrolled=0;if(tab.url.substringBefore('#')!=next.substringBefore('#'))tab.previewImage=null;tab.resetFeed();tab.sources.clear();tab.cache.clear();tab.generation++}
                tab.url=next
                if(next.isBlank())return
                if(!privateMode&&settings.recordVisit(next))settings.save("history",listOf(next)+settings.values("history"))
                persist()
            }
            override fun onCanGoBack(session:GeckoSession,canGoBack:Boolean){tab.back=canGoBack}
            override fun onCanGoForward(session:GeckoSession,canGoForward:Boolean){tab.forward=canGoForward}
        }
        session.contentDelegate=object:GeckoSession.ContentDelegate{
            override fun onExternalResponse(session:GeckoSession,response:WebResponse){
                if(closed||tab !in tabs||attachment!=null||response.fullLength()==null||response.body==null||validatedUrl(response.uri)==null){
                    response.discardBody()
                    if(!closed)android.widget.Toast.makeText(context,when{
                        attachment!=null->"Confirm the pending download first"
                        response.statusCode>=400->mediaHttpFailure(response.statusCode)
                        response.statusCode==206->"Server sent only a partial file"
                        else->"No downloadable response received"
                    },1).show()
                    return
                }
                attachmentTab=tab
                attachment=response
            }
            override fun onTitleChange(session:GeckoSession,title:String?){
                if(!tab.deferredLoad && tab.title!=title.orEmpty()){
                    tab.title=title.orEmpty()
                    if(!privateMode){tab.captureVersion++;persist()}
                }
            }
        }
        tabs.add(tab);selected=tabs.lastIndex
        extension?.let{attachBridge(tab,it)}
        addons.attach(session)
        if(!fromWindow){
            session.open(runtime)
            if(!tab.deferredLoad&&!tab.waitingForBridge&&url.isNotBlank())session.loadUri(url)
        }
        persist()
        return session
    }
    fun navigate(value:String,engine:String=settings.defaultEngine(current.privateMode)){
        val input=value.trim();if(input.isEmpty())return
        val target=validatedUrl(input)?: (if(!input.contains(' ')&&input.contains('.'))validatedUrl("https://"+input)else null)?: settings.searchUrl(engine,input)
        if(!current.privateMode&&settings.searchHistory&&target==settings.searchUrl(engine,input))settings.save("searches",listOf(input)+settings.values("searches"))
        current.surface=TabSurface.WEB
        current.favicon=null;current.waitingForBridge=false;current.hideToolbar=false;current.highlights="";current.scrolled=0;current.previewImage=null;current.resetFeed();current.sources.clear();current.cache.clear();current.generation++;current.pageTitle="";current.pagePoster=null;current.title="";current.url=target;current.session.loadUri(target);persist()
    }
    private fun destination(tab:GeckoTab)=backTarget(tab.back,tab.openerKey,tab.privateMode,
        tabs.map{it.previewKey to it.privateMode})
    internal fun canReturn(tab:GeckoTab)=destination(tab)!=BackTarget.HOME
    internal fun goBack(tab:GeckoTab){
        if(closed || tabs.getOrNull(selected)!==tab)return
        when(destination(tab)){
            BackTarget.HISTORY -> tab.session.goBack()
            BackTarget.OPENER -> {
                val parent=tabs.first{it.previewKey==tab.openerKey}
                val childIndex=selected
                activate(parent)
                closeTab(childIndex)
            }
            BackTarget.HOME -> home()
        }
    }
    fun home(){current.openerKey=null;current.surface=TabSurface.HOME;current.waitingForBridge=false;current.title="";current.pageTitle="";current.pagePoster=null;current.hideToolbar=false;current.highlights="";current.scrolled=0;current.previewImage=null;current.resetFeed();current.sources.clear();current.cache.clear();current.generation++;current.url="";current.session.loadUri("about:blank");persist()}
    fun reload(){if(current.waitingForBridge)return;current.loadProgress=4;current.pageTitle="";current.pagePoster=null;current.hideToolbar=false;current.highlights="";current.scrolled=0;current.resetFeed();current.sources.clear();current.cache.clear();current.generation++;current.session.reload()}
    private var pending:GeckoTab?=null
    private var oldIndex=0
    private var replacement:GeckoTab?=null
    var undoKey by mutableStateOf<String?>(null)
        private set
    fun dismissUndo(){
        pending?.session?.close()
        pending=null;replacement=null;undoKey=null
    }
    fun undoClose(){
        val old=pending?:return
        if(tabs.count{it.privateMode==old.privateMode}>=20)return
        val extra=replacement
        pending=null;replacement=null;undoKey=null
        tabs.add(oldIndex.coerceIn(0,tabs.size),old)
        selected=tabs.indexOf(old)
        if(extra!=null && extra in tabs && extra.url.isBlank()){
            tabs.remove(extra);addons.forget(extra.session);extra.session.close()
            selected=tabs.indexOf(old)
        }
        if(!old.privateMode)closedTabs.remove(old.url)
        addons.attach(old.session)
        persist()
    }
    fun closeTab(index:Int,allowUndo:Boolean=false){
        val old=tabs.getOrNull(index)?:return
        if(allowUndo)dismissUndo()
        val active=current
        val count=tabs.size
        if(active===old&&tabs.none{it!==old&&it.privateMode==old.privateMode})newTab(privateMode=old.privateMode)
        if(!old.privateMode&&settings.historyEnabled&&validatedUrl(old.url)!=null){
            closedTabs.remove(old.url);closedTabs.add(0,old.url)
            if(closedTabs.size>20)closedTabs.removeAt(20)
        }
        if(allowUndo){
            pending=old;oldIndex=index;undoKey=old.previewKey
            if(tabs.size>count)replacement=current
            controller.setTabActive(old.session,false)
        }
        // GeckoView releases its previous session when selection is updated.
        val keep=current
        addons.forget(old.session)
        tabs.removeAt(index)
        selected=if(old===keep){
            tabs.indices.filter{tabs[it].privateMode==old.privateMode}.minByOrNull{kotlin.math.abs(it-index)}
                ?:index.coerceAtMost(tabs.lastIndex)
        }else tabs.indexOf(keep)
        if(!allowUndo)android.os.Handler(android.os.Looper.getMainLooper()).post{old.session.close()}
        persist()
    }
    fun close(){dismissUndo();closed=true;extension?.setMessageDelegate(null,"velox_filter");addons.close();handler.removeCallbacks(startWaiting);attachment?.discardBody();attachment=null;fileScope.coroutineContext[kotlinx.coroutines.Job]?.cancel();tabs.forEach{it.session.close()};tabs.clear();controller.setPromptDelegate(null)}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeckoBrowserPanel(browser:GeckoBrowser,settings:AppSettings,onPage:(String)->Unit,onQuit:()->Unit,onSettings:()->Unit,onLegacy:()->Unit,onVerifiedDownload:(MediaLinkResult)->Unit,onStream:(String,String,MediaRequestContext)->Unit){
    val tab=browser.current
    val hostWindow=(LocalContext.current as? android.app.Activity)?.window
    DisposableEffect(tab.privateMode,hostWindow){
        val secure=android.view.WindowManager.LayoutParams.FLAG_SECURE
        val added=tab.privateMode && !settings.flag("privateScreens",false) && ((hostWindow?.attributes?.flags?:0) and secure)==0
        if(added)hostWindow?.addFlags(secure)
        onDispose{if(added)hostWindow?.clearFlags(secure)}
    }
    LaunchedEffect(tab){browser.loadRestored(tab);browser.tabs.forEach{browser.controller.setTabActive(it.session,it==tab)}}
    var dialog by remember(tab){mutableStateOf("")}
    var preview by remember(tab){mutableStateOf<MediaLinkResult?>(null)}
    var results by remember(tab,tab.url){mutableStateOf<List<MediaLinkResult>>(emptyList())}
    var revision by remember(tab){mutableIntStateOf(0)}
    var busy by remember(tab){mutableStateOf(false)}
    fun find(force:Boolean=false){
        if(force){tab.cache.clear();results=emptyList();revision++}
        dialog="Media"
    }
    val slots=tab.slots
    val secondsNow=tab.playerSeconds
    val sources=if(dialog=="Media")tab.sources.values.filter{
        !tab.feedMode || slots.isEmpty() || it.url in slots || (tab.missingCurrent && it.kind in listOf("HLS","DASH","Video"))
    } else emptyList()
    fun ordered(items:Collection<MediaLinkResult>):List<MediaLinkResult>{
        val grouped=groupSources(items)
        val slotOrder=mapOf(0 to 0,-1 to 1,-2 to 2,1 to 3,2 to 4)
        val sorted=grouped.sortedWith(compareBy<MediaLinkResult>{
            when{
                slots[it.url]==0 -> 0
                tab.missingCurrent && it.published && it.verified -> 1
                tab.missingCurrent && it.verified && it.kind in listOf("HLS","DASH") && it.variants.isNotEmpty() &&
                    secondsNow!=null && it.duration!=null && kotlin.math.abs(it.duration-secondsNow)<1.5 -> 2
                else -> 3+(slots[it.url]?.let{slot->slotOrder[slot]}?:5)
            }
        }.thenByDescending{it.playerFile||it.verified}.thenByDescending{it.variants.isNotEmpty()}
            .thenByDescending{it.height?:0}.thenByDescending{it.duration?:0.0})
        return if(tab.feedMode)sorted.distinctBy{it.url}.take(5) else sorted
    }
    LaunchedEffect(tab,tab.url,dialog,revision,sources,slots,secondsNow){
        if(dialog!="Media")return@LaunchedEffect
        val generation=tab.generation
        val observed=sources.filterNot{AdBlock.blocked(it.url,AdBlock.host(tab.url),settings)}
            .sortedWith(compareByDescending<MediaLinkResult>{it.playback}.thenByDescending{it.duration?:0.0})
        val known=linkedMapOf<Triple<String,Int?,Int?>,MediaLinkResult>()
        fun append(item:MediaLinkResult){
            val key=Triple(item.finalUrl?:item.url,item.width,item.height)
            if(known[key]==null||known[key]?.verified==false&&item.verified)known[key]=item
        }
        // Skip preliminary GETs for loaded progressive files, including extensionless player endpoints.
        val playerUrls=observed.filter{it.progressivePlayer()}.map{it.url}.toSet()
        val pending=observed.filter{source->
            if(source.url in playerUrls){
                if(source.playback)append(source.copy(playerFile=true))
                return@filter false
            }
            val cached=tab.cache.get(source)
            if(cached!=null)append(cached)
            cached==null
        }
        results=ordered(known.values)
        busy=pending.isNotEmpty()
        try{
            for(batch in pending.chunked(settings.choice("parallel","3").toIntOrNull()?.coerceIn(1,4)?:3)){
                if(tab.generation!=generation)break
                val checked=batch.map{source->async(Dispatchers.IO){source to MediaProbe.enrich(source)}}.awaitAll()
                if(tab.generation!=generation)break
                for((source,result) in checked){
                    tab.cache.put(source,result)
                    append(result)
                }
                results=ordered(known.values)
            }
        }finally{busy=false}
    }
    BackHandler(tab.surface==TabSurface.WEB){browser.goBack(tab)}
    if(dialog=="VPN/DNS"){
        NetworkScreen(browser,settings){dialog=""}
        return
    }
    if(dialog=="History"||dialog=="Bookmarks"){
        LibraryScreen(browser,settings,dialog){dialog=""}
        return
    }
    ExtensionPopup(browser.addons)
    if(dialog=="Extensions"){
        GeckoExtensions(browser,onClose={dialog=""})
        return
    }
    BrowserChrome(browser,settings,dialog,{action->
        dialog=""
        when(action){
            "Settings"->onSettings()
            "Ad blocking"->{browser.startSection="Ad blocking";onSettings()}
            "Search settings"->{browser.startSection="Search";onSettings()}
            "Tab settings"->{browser.startSection="Tabs";onSettings()}
            "Customize homepage"->{browser.startSection="Homepage";onSettings()}
            "Protection settings"->{browser.startSection="Enhanced Tracking Protection";onSettings()}
            "Passwords"->{browser.startSection="Passwords";onSettings()}
            "Quit"->onQuit()
            "Downloads","Files"->onPage(action)
            "Legacy browser"->onLegacy()
            "Find media"->find()
            else->dialog=action
        }
    })
    browser.attachment?.let{SiteDownload(browser,it){onPage("Downloads")}}
    if(dialog=="Secure DNS")GeckoDnsDialog(browser,settings){dialog=""}
    if(dialog=="Protection")ModalBottomSheet(onDismissRequest={dialog=""}){
        Column(Modifier.fillMaxWidth().padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally){
            coil.compose.AsyncImage(R.drawable.velox,null,Modifier.size(54.dp))
            Text("Privacy report",style=MaterialTheme.typography.headlineSmall,modifier=Modifier.padding(12.dp))
            Text("Tracking protection · "+settings.choice("protection","Standard"))
            Text("HTTPS-Only Mode · "+settings.choice("https","Off"))
            Text("Secure DNS · "+settings.dnsLevel())
            if(tab.url.isNotBlank()){
                var report by remember(tab,tab.url){mutableStateOf("Reading blocking log…")}
                LaunchedEffect(tab,tab.url){
                    browser.runtime.contentBlockingController.getLog(tab.session).accept({entries->
                        val blocked=entries.orEmpty().mapNotNull{entry->
                            val count=entry.blockingData.filter{it.blocked}.sumOf{it.count}
                            if(count>0)entry.origin to count else null
                        }
                        report="Blocked events · "+blocked.sumOf{it.second}+"\n"+blocked.joinToString("\n"){it.first+" · "+it.second}
                    },{report="Blocking log unavailable"})
                }
                Text(report,Modifier.heightIn(max=210.dp).verticalScroll(rememberScrollState()),style=MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick={dialog="";browser.startSection="Enhanced Tracking Protection";onSettings()}){Text("Manage protection")}
        }
    }
    if(dialog=="Media")ModalBottomSheet(onDismissRequest={dialog=""},containerColor=MaterialTheme.colorScheme.background,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)){
        Column(Modifier.fillMaxWidth().padding(16.dp)){
            val cards=remember(results,slots){fileCards(results,slots.entries.firstOrNull{it.value==0}?.key)}
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(if(busy)"Checking media…" else if(results.isEmpty()) "Media" else "Media · ${cards.size}",
                    Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                if(!busy)TextButton(onClick={find(true)}){Text("Rescan")}
            }
            if(!busy&&results.isEmpty()&&!tab.missingCurrent)
                Text(if(tab.videoPresent)"No supported media source found." else "Play a video to check available files.")
            if(!busy&&results.isNotEmpty()&&results.none{it.verified||it.playerFile}){
                if(results.any{it.failure?.contains("403")==true}){
                    Text("Access denied. Refresh the page and play the video again, or use the site’s Download button.",style=MaterialTheme.typography.bodySmall)
                    TextButton(onClick={dialog="";results=emptyList();browser.reload()}){Text("Refresh page")}
                }else Text("No downloadable source verified.",style=MaterialTheme.typography.bodySmall)
            }
            if(!tab.videoPresent&&socialPage(tab.url)&&results.isEmpty()&&!busy)Text("Play the post or open its photo. Available files appear here automatically.")
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.heightIn(max=480.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(tab.missingCurrent&&!busy&&results.isEmpty())item{Text("This player may use separate fragments or restricted media. Try the site’s download option.")}
                items(cards,key={"${it.primary.url}|${it.primary.width}|${it.primary.height}"}){card->
                    val item=card.primary
                    when(val slot=slots[item.url]){
                        null->if(item.published)Text("Current post",color=MaterialTheme.colorScheme.primary) else Unit
                        0->Text("Now playing",color=MaterialTheme.colorScheme.primary)
                        else->Text(if(slot<0)"Previous "+(-slot) else "Next "+slot)
                    }
                    val seconds=item.duration
                    val hint=item.hintSeconds
                    val mismatch=item.inferred&&seconds!=null&&hint!=null&&kotlin.math.abs(seconds-hint)>maxOf(3.0,seconds*.02)
                    val display=when{
                        mismatch->item.copy(title=mediaFileTitle(item.url),thumbnail=null,thumbnailFrame=null,backupPoster=null)
                        item.playback||item.inferred||item.playerFile||item.kind in listOf("HLS","DASH")->{
                            val fallback=tab.pageTitle.ifBlank{tab.title}.trim().take(160)
                            val usable=fallback.isNotBlank()&&!fallback.startsWith("http",true)&&fallback!=mediaFileTitle(item.url)
                            val generic=item.title.isBlank()||item.title==mediaFileTitle(item.url)||item.title.lowercase() in listOf("player","video","video player")
                            item.copy(title=if(generic&&usable)fallback else item.title,
                                thumbnail=item.thumbnail?:tab.pagePoster,
                                backupPoster=item.backupPoster?:tab.pagePoster)
                        }
                        else->item
                    }
                    MediaResultCard(display,{dialog="";onVerifiedDownload(it)},{preview=it;dialog=""},{url,title,request->dialog="";onStream(url,title,request)},card.choices)}
            }
        }
    }
    preview?.let{MediaPreview(it){preview=null}}
}
