package com.saif.downloader

import android.content.Context
import androidx.compose.foundation.clickable
import android.webkit.CookieManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("downloader_settings",Context.MODE_PRIVATE)
    init {
        if(!prefs.getBoolean("starterSites25",false)){
            val sites=listOf("https://www.google.com","https://www.cricbuzz.com","https://www.facebook.com",
                "https://www.instagram.com","https://x.com","https://www.reddit.com","https://www.threads.com",
                "https://hdhub4u.eat/","http://vegamovies.is","https://toonworld4all.me")
            val edit=prefs.edit()
            for(key in listOf("shortcuts","bookmarks")){
                val existing=values(key)
                val known=existing.map{it.trimEnd('/')}.toSet()
                edit.putString(key,(existing+sites.filterNot{it.trimEnd('/') in known}).joinToString("\n"))
            }
            edit.putBoolean("starterSites25",true).apply()
        }
    }
    fun flag(key:String,default:Boolean)=prefs.getBoolean(key,default)
    fun setFlag(key:String,value:Boolean){prefs.edit().putBoolean(key,value).apply()}
    fun choice(key:String,default:String)=values(key).firstOrNull()?:default
    fun choose(key:String,value:String)=save(key,listOf(value))
    var geckoEnabled:Boolean
        get()=flag("gecko_enabled",true)
        set(v)=setFlag("gecko_enabled",v)
    var geckoDns:String
        get()=prefs.getString("gecko_dns","").orEmpty()
        set(v){prefs.edit().putString("gecko_dns",v).apply()}
    var restoreTabs:Boolean
        get()=flag("restore_tabs",true)
        set(v){setFlag("restore_tabs",v);if(!v){save("tabs",emptyList());save("gecko_tabs",emptyList());save("gecko_labels",emptyList());save("gecko_times",emptyList())}}
    var externalApps:Boolean
        get()=flag("external_apps",false)
        set(v)=setFlag("external_apps",v)
    var searchHistory:Boolean
        get()=flag("search_history",true)
        set(v){setFlag("search_history",v);if(!v)save("searches",emptyList())}
    var downloadDetails:Boolean
        get()=flag("download_details",true)
        set(v)=setFlag("download_details",v)
    var downloadHistory:Boolean
        get()=flag("download_history",true)
        set(v)=setFlag("download_history",v)
    var completionSound:Boolean
        get()=flag("completion_sound",false)
        set(v)=setFlag("completion_sound",v)
    var completionVibration:Boolean
        get()=flag("completion_vibration",false)
        set(v)=setFlag("completion_vibration",v)
    fun destination()=prefs.getString("destination",null)?:prefs.getString("location_Video",null)?:"External storage"
    fun setDestination(value:String){prefs.edit().putString("destination",value).apply()}
    fun destinationLabel()=when(val value=destination()){
        "External storage"->"Downloads/Velox"
        "Media library"->"Media library · Movies, Pictures or Music"
        "In-app"->"In-app · Removed on uninstall"
        else->android.net.Uri.parse(value).lastPathSegment?:value
    }
    fun autoConvert(format:String)=flag("convert_"+format,false)
    fun setAutoConvert(format:String,value:Boolean)=setFlag("convert_"+format,value)
    fun markQueued(id:Long){setFlag("queued_"+id,true)}
    fun markHandled(id:Long):Boolean {
        if(!flag("queued_"+id,false))return false
        val key="handled_"+id
        if(flag(key,false))return false
        setFlag(key,true);return true
    }
    var theme: String
        get() = prefs.getString("theme","System") ?: "System"
        set(value) { prefs.edit().putString("theme",value).apply() }
    var wifiOnly: Boolean
        get()=prefs.getBoolean("wifi_only",false)
        set(value){prefs.edit().putBoolean("wifi_only",value).apply()}
    var cosmeticAds:Boolean
        get()=prefs.getBoolean("cosmetic_ads",true)
        set(value){prefs.edit().putBoolean("cosmetic_ads",value).apply()}
    var adBlock:Boolean
        get()=prefs.getBoolean("ad_block",true)
        set(value){prefs.edit().putBoolean("ad_block",value).apply()}
    fun filterEnabled(profile:FilterProfile):Boolean=prefs.getBoolean("filter_"+profile.name,profile==FilterProfile.EASY_LIST||profile==FilterProfile.EASY_PRIVACY)
    fun setFilterEnabled(profile:FilterProfile,value:Boolean){prefs.edit().putBoolean("filter_"+profile.name,value).apply()}
    var dnsHostname:String
        get()=prefs.getString("dns_hostname","dns.adguard-dns.com").orEmpty()
        set(value){prefs.edit().putString("dns_hostname",value).apply()}
    var historyEnabled: Boolean
        get()=prefs.getBoolean("history_enabled",true)
        set(value){prefs.edit().putBoolean("history_enabled",value).apply()}
    var cookies: Boolean
        get()=prefs.getBoolean("cookies",true)
        set(value){prefs.edit().putBoolean("cookies",value).apply();CookieManager.getInstance().setAcceptCookie(value)}
    fun values(key:String): List<String> = prefs.getString(key,"").orEmpty().lineSequence().filter { it.isNotBlank() }.toList()
    internal fun savedLinks() = LinkBackup(values("bookmarks"), values("shortcuts"))
    internal fun mergeLinks(original: LinkBackup, merged: LinkBackup) {
        check(savedLinks() == original)
        prefs.edit().putString("bookmarks", merged.bookmarks.joinToString("\n"))
            .putString("shortcuts", merged.shortcuts.joinToString("\n")).apply()
    }
    fun save(key:String,values:List<String>){
        val clean=values.map{it.replace('\n',' ').replace('\r',' ')}
        val entries=if(key=="tabs"||key=="gecko_tabs")clean else clean.distinct()
        prefs.edit().putString(key,(if(key=="bookmarks"||key=="shortcuts")entries else entries.take(100)).joinToString("\n")).apply()
    }
}

@Composable
fun SettingsPanel(section:String,settings: AppSettings, theme:String, onTheme:(String)->Unit, onClearSites:()->Unit={}, onRestoreTabs:()->Unit={}, onBrowserEngine:(Boolean)->Unit={}, onClearCookies:()->Unit={}, onCookieChange:()->Unit={}) {
    var locationDialog by remember {mutableStateOf(false)}
    var destination by remember {mutableStateOf(settings.destinationLabel())}
    var wifi by remember { mutableStateOf(settings.wifiOnly) }
    var history by remember { mutableStateOf(settings.historyEnabled) }
    var cookies by remember { mutableStateOf(settings.cookies) }
    val context=androidx.compose.ui.platform.LocalContext.current
    var adBlock by remember{mutableStateOf(settings.adBlock)}
    var cosmeticAds by remember{mutableStateOf(settings.cosmeticAds)}
    var domain by remember{mutableStateOf("")}
    var custom by remember{mutableStateOf(settings.values("ad_custom"))}
    var notice by remember { mutableStateOf("") }
    val picker=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()){uri->
        if(uri!=null)runCatching{
            context.contentResolver.takePersistableUriPermission(uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            settings.setDestination(uri.toString())
            destination=settings.destinationLabel()
            locationDialog=false
        }.onFailure{android.widget.Toast.makeText(context,"Cannot use this folder. Choose another folder.",1).show()}
    }
    val scope=rememberCoroutineScope()
    val clipboard=LocalClipboardManager.current
    var dns by remember { mutableStateOf(settings.dnsHostname) }
    var dnsStatus by remember { mutableStateOf("Checking system DNS…") }
    LaunchedEffect(section) {
        if(section!="Network")return@LaunchedEffect
        while(true){
            dnsStatus=runCatching {
                val cm=context.getSystemService(android.net.ConnectivityManager::class.java)
                val lp=cm.getLinkProperties(cm.activeNetwork)
                if(lp?.isPrivateDnsActive==true)"Active: "+(lp.privateDnsServerName?:"Automatic")
                else "Private DNS not active on current network"
            }.getOrDefault("System DNS status unavailable")
            delay(2000)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        when(section){
            "Customize"->{
                val packageManager=context.packageManager
                fun iconComponent(name:String)=android.content.ComponentName(context,context.packageName+".Velox"+name)
                var ice by remember{mutableStateOf(packageManager.getComponentEnabledSetting(iconComponent("Ice"))==1)}
                Text("App icon",style=MaterialTheme.typography.titleMedium)
                Row{
                    listOf("Default","Ice").forEach{label->
                        val light=label=="Ice"
                        TextButton(onClick={
                            if(light!=ice){
                                packageManager.setComponentEnabledSetting(iconComponent(label),1,1)
                                packageManager.setComponentEnabledSetting(iconComponent(if(light)"Default" else "Ice"),2,1)
                                ice=light
                            }
                        }){
                            coil.compose.AsyncImage(if(light)R.drawable.velox_ice else R.drawable.velox,null,Modifier.size(40.dp))
                            RadioButton(ice==light,null,Modifier.padding(6.dp))
                            Text(label)
                        }
                    }
                }
                var showWall by remember{mutableStateOf(false)}
                OutlinedButton(onClick={showWall=!showWall},modifier=Modifier.fillMaxWidth()){
                    Text(if(showWall)"Hide backgrounds" else "Background")
                }
                if(showWall)WallpaperPicker(settings)
                val glass=LocalGlassChoice.current
                PreferenceRow("Liquid Glass","Spring motion, touch highlights and glass edges. Paused in Battery Saver.",glass.value,{
                    glass.value=it;settings.setFlag("liquid",it)
                })
                if(glass.value){
                    val optics=LocalOptics.current
                    val api=android.os.Build.VERSION.SDK_INT
                    Box(Modifier.fillMaxWidth().padding(vertical=8.dp).glassMotion().lens(30).padding(18.dp),
                        contentAlignment=Alignment.Center){Text("Velox  ·  Glass preview",style=MaterialTheme.typography.titleMedium)}
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text("Transparency · "+optics.transparency.toInt()+"%",Modifier.weight(1f))
                        TextButton(onClick={
                            optics.transparency=100f;optics.blur=0f
                            settings.choose("glassTransparency","100");settings.choose("glassBlur","0")
                        }){Text("Clear glass")}
                    }
                    Slider(value=optics.transparency,onValueChange={optics.transparency=it.toInt().toFloat()},
                        valueRange=0f..100f,onValueChangeFinished={settings.choose("glassTransparency",optics.transparency.toInt().toString())})
                    Text("Blur · "+optics.blur.toInt()+" dp")
                    Slider(value=optics.blur,onValueChange={optics.blur=it.toInt().toFloat()},valueRange=0f..24f,steps=23,
                        enabled=api>=31,onValueChangeFinished={settings.choose("glassBlur",optics.blur.toInt().toString())})
                    Text("Refraction · "+optics.refraction.toInt()+"%")
                    Slider(value=optics.refraction,onValueChange={optics.refraction=it.toInt().toFloat()},valueRange=0f..100f,
                        enabled=api>=33,onValueChangeFinished={settings.choose("glassBend",optics.refraction.toInt().toString())})
                    Text("Color separation · "+optics.dispersion.toInt()+"%")
                    Slider(value=optics.dispersion,onValueChange={optics.dispersion=it.toInt().toFloat()},valueRange=0f..100f,
                        enabled=api>=33,onValueChangeFinished={settings.choose("glassDispersion",optics.dispersion.toInt().toString())})
                    Text("Edge thickness · "+(optics.edge.toInt()/10f)+" dp")
                    Slider(value=optics.edge,onValueChange={optics.edge=it.toInt().toFloat()},valueRange=0f..35f,steps=34,
                        onValueChangeFinished={settings.choose("glassEdge",optics.edge.toInt().toString())})
                    Text("Glass depth · "+optics.depth.toInt()+"%")
                    Slider(value=optics.depth,onValueChange={optics.depth=it.toInt().toFloat()},valueRange=0f..100f,
                        onValueChangeFinished={settings.choose("glassDepth",optics.depth.toInt().toString())})
                    Text("Shine · "+optics.shine.toInt()+"%")
                    Slider(value=optics.shine,onValueChange={optics.shine=it.toInt().toFloat()},valueRange=0f..100f,
                        onValueChangeFinished={settings.choose("glassShine",optics.shine.toInt().toString())})
                    if(api<33)Text("Blur requires Android 12. Refraction requires Android 13.",style=MaterialTheme.typography.bodySmall)
                    TextButton(onClick={
                        optics.dispersion=55f;settings.choose("glassDispersion","55")
                        optics.shine=82f;optics.edge=5f;optics.transparency=100f
                        settings.choose("glassTransparency","100");settings.choose("glassEdge","5");settings.choose("glassShine","82")
                        optics.blur=0f;optics.refraction=85f;optics.depth=78f;settings.choose("glassDepth","78")
                        settings.choose("glassBlur","0");settings.choose("glassBend","85")
                    }){Text("Reset glass effects")}
                }
                HorizontalDivider()
                Text("Appearance",style=MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("System","Light","Dark").forEach { FilterChip(theme==it,{onTheme(it)},{Text(it)}) }
                }
                @Composable fun choices(title:String,key:String,items:List<String>){
                    var selected by remember(key){mutableStateOf(settings.choice(key,items.first()))}
                    HorizontalDivider()
                    Text(title,style=MaterialTheme.typography.titleMedium)
                    items.forEach{item->
                        Row(Modifier.fillMaxWidth().clickable{selected=item;settings.choose(key,item)}.padding(vertical=10.dp)){
                            RadioButton(selected==item,null)
                            Text(item,Modifier.padding(start=14.dp))
                        }
                    }
                }
                choices("Address bar location","locationBar",listOf("Top","Bottom"))
                StoredToggle("Show tab bar","Switch tabs directly above the page",settings.flag("tabBar",false)){settings.setFlag("tabBar",it)}
                choices("Toolbar layout","layoutBar",listOf("Simple","Expanded"))
                choices("Toolbar shortcut","actionBar",listOf("New tab","Share","Add bookmark","Translate","Homepage","Back","Summarize page","None"))
                HorizontalDivider()
                Text("Gestures",style=MaterialTheme.typography.titleMedium)
                listOf("pull" to "Pull to refresh","hideBar" to "Scroll to hide toolbar","swipe" to "Swipe address bar to switch tabs","vertical" to "Swipe toolbar vertically to see tabs","shake" to "Shake to summarize").forEach{(id,title)->
                    key(id){StoredToggle(title,"",settings.flag(id,id=="swipe"||id=="vertical")){settings.setFlag(id,it)}}
                }
            }
            "Browser engine"->{
                var useGecko by remember{mutableStateOf(settings.geckoEnabled)}
                Text("Browser engine",style=MaterialTheme.typography.titleLarge)
                listOf(true,false).forEach{mode->
                    Row(Modifier.fillMaxWidth().clickable{settings.geckoEnabled=mode;useGecko=mode;onBrowserEngine(mode)}.padding(vertical=14.dp)){
                        RadioButton(useGecko==mode,null)
                        Column(Modifier.padding(start=14.dp)){
                            Text(if(mode)"GeckoView" else "Android WebView")
                            Text(if(mode)"Extensions, private tabs and secure DNS" else "System browser engine with built-in filter lists. Separate tabs and cookies.",style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            "Download Settings"->{
                PreferenceRow("Wi-Fi only","Use Wi-Fi for new downloads",wifi,{wifi=it;settings.wifiOnly=it})
                HorizontalDivider()
                Column(Modifier.fillMaxWidth().clickable{locationDialog=true}.padding(vertical=10.dp)){
                    Text("Default download location")
                    Text(destination,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.primary)
                }
                StoredToggle("Floating download button","Show on visible videos with detected media",settings.flag("floating",true)){settings.setFlag("floating",it)}
                HorizontalDivider()
                StoredToggle("Show download details","Show transfer size and file type",settings.downloadDetails){settings.downloadDetails=it}
                StoredToggle("Enable download history","Keep completed entries in Transfers; saved files remain accessible",settings.downloadHistory){settings.downloadHistory=it}
                StoredToggle("Play sound on completion","While the app is running; follows device sound settings",settings.completionSound){settings.completionSound=it}
                StoredToggle("Vibrate on completion","While the app is running",settings.completionVibration){settings.completionVibration=it}
                HorizontalDivider()
                Text("Delete or remove downloads",style=MaterialTheme.typography.titleMedium)
                var removal by remember{mutableStateOf(settings.choice("removal","Ask each time"))}
                listOf("Ask each time","Remove from history","Delete from device").forEach{mode->
                    Row(Modifier.fillMaxWidth().clickable{removal=mode;settings.choose("removal",mode)}.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                        RadioButton(removal==mode,null);Text(mode,Modifier.padding(start=12.dp))
                    }
                }
                StoredToggle("Manage downloads with another app","Offer compatible apps for direct file links",settings.flag("externalManager",false)){settings.setFlag("externalManager",it)}
                HorizontalDivider()
                Text("Auto convert to MP4",style=MaterialTheme.typography.titleMedium)
                Text("Convert completed local files while the app is open. Originals are preserved. Codec support varies by device.",style=MaterialTheme.typography.bodySmall)
                listOf("M3U8 (HLS)" to "m3u8","MPD (DASH)" to "mpd","WEBM" to "webm","MKV" to "mkv","MOV" to "mov","OGG" to "ogg","FLV" to "flv","AVI" to "avi","ASF" to "asf","3GP" to "3gp","WMV" to "wmv").forEach{(label,format)->
                    if(format=="mpd")Text("MPD (DASH) · Supported MP4 tracks are combined automatically",style=MaterialTheme.typography.bodyMedium)
                    else StoredToggle(label,"",settings.autoConvert(format)){settings.setAutoConvert(format,it)}
                }
            }
            "Ad blocking"->{
                PreferenceRow("Block website ads","Block matching page requests and media",adBlock,{adBlock=it;settings.adBlock=it})
                if(adBlock) {
                if(!settings.geckoEnabled)PreferenceRow("Hide ad elements","Apply supported EasyList cosmetic rules",cosmeticAds,{cosmeticAds=it;settings.cosmeticAds=it})
                Text("Filter lists",style=MaterialTheme.typography.titleMedium)
                Text("Only supported domain and path rules apply. Reload open pages after changes.",style=MaterialTheme.typography.bodySmall)
                FilterProfile.entries.forEach{profile->
                    var enabled by remember(profile){mutableStateOf(settings.filterEnabled(profile))}
                    var count by remember(profile){mutableIntStateOf(AdBlock.ruleCount(profile))}
                    var busy by remember(profile){mutableStateOf(false)}
                    var status by remember(profile){mutableStateOf("")}
                    fun refresh(){
                        if(busy)return
                        busy=true;status=""
                        scope.launch {
                            try{count=withContext(Dispatchers.IO){AdBlock.refresh(context,profile)};status="Updated"}
                            catch(e:Exception){if(e is kotlinx.coroutines.CancellationException)throw e;status="Update failed; existing rules kept"}
                            finally{busy=false}
                        }
                    }
                    LaunchedEffect(profile){count=withContext(Dispatchers.IO){AdBlock.load(context,profile)};if(enabled&&count==0)refresh()}
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Checkbox(checked=enabled,onCheckedChange={enabled=it;settings.setFilterEnabled(profile,it);if(it&&count==0)refresh()})
                        Column(Modifier.weight(1f)){Text(profile.title);Text(profile.description,style=MaterialTheme.typography.bodySmall)}
                    }
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Text(if(busy)"Updating…" else "$count rules"+if(status.isBlank())"" else " · $status",
                            modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                        TextButton(onClick={refresh()},enabled=!busy){Text("Update")}
                    }
                    HorizontalDivider()
                }
                OutlinedTextField(domain,{domain=it},label={Text("Custom blocked domain")},singleLine=true,modifier=Modifier.fillMaxWidth())
                TextButton(onClick={val h=AdBlock.host(if(domain.contains("://"))domain else "https://"+domain);if(h.isNotBlank()){custom=(custom+h).distinct();settings.save("ad_custom",custom);domain=""}},enabled=domain.isNotBlank()){Text("Add domain")}
                custom.forEach{h->Row(verticalAlignment=Alignment.CenterVertically){Text(h,Modifier.weight(1f));TextButton(onClick={custom=custom-h;settings.save("ad_custom",custom)}){Text("Remove")}}}
                HorizontalDivider()
                }
            }
            "Delete browsing data"->{
                PreferenceRow("Do not save browsing history","Stops recording visited addresses",!history,{history=!it;settings.historyEnabled=!it;if(it)settings.save("history",emptyList())})
                StoredToggle("Do not save search history","Stops recording search queries",!settings.searchHistory){settings.searchHistory=!it}
                TextButton(onClick={settings.save("searches",emptyList());notice="Search history cleared"}){Text("Clear search history")}
                PreferenceRow("Disable cookies globally","Some websites may stop working",!cookies,{cookies=!it;settings.cookies=!it;onCookieChange()})
                TextButton(onClick={settings.save("history",emptyList());notice="Browsing history cleared"}) {Text("Clear browsing history")}
                TextButton(onClick={CookieManager.getInstance().removeAllCookies { notice="Cookies cleared" };CookieManager.getInstance().flush();onClearCookies()}) {Text("Clear cookies")}
                TextButton(onClick={onClearSites();notice="Site data, cache and open tabs cleared"}){Text("Clear all sites")}
            }
            "Network"->{
                Text("Private DNS",style=MaterialTheme.typography.titleMedium)
                Text(dnsStatus,style=MaterialTheme.typography.bodySmall)
                Text("Choose a DNS-over-TLS hostname. Android applies it device-wide; this app cannot change the system setting directly.",style=MaterialTheme.typography.bodySmall)
                val providers=linkedMapOf("Cloudflare" to "one.one.one.one","Google DNS" to "dns.google","AdGuard DNS (ad filtering)" to "dns.adguard-dns.com","Quad9" to "dns.quad9.net")
                var provider by remember { mutableStateOf(providers.entries.firstOrNull{it.value==dns}?.key?:"Other") }
                (providers.keys+"Other").forEach { name ->
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        RadioButton(selected=provider==name,onClick={provider=name;dns=providers[name].orEmpty();settings.dnsHostname=dns})
                        Text(name)
                    }
                }
                if(provider=="Other")OutlinedTextField(dns,{dns=it;settings.dnsHostname=it},label={Text("Custom DNS-over-TLS hostname")},singleLine=true,modifier=Modifier.fillMaxWidth())
                TextButton(onClick={clipboard.setText(AnnotatedString(dns.trim()));notice="DNS hostname copied"},enabled=dns.isNotBlank()){Text("Copy hostname")}
                TextButton(onClick={
                    val opened=runCatching{context.startActivity(android.content.Intent("android.settings.PRIVATE_DNS_SETTINGS"))}.isSuccess
                    if(!opened)runCatching{context.startActivity(android.content.Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS))}
                        .onFailure{notice="Open Android Settings and search for Private DNS"}
                }){Text("Open Private DNS settings")}
                HorizontalDivider()
                Text("VPN",style=MaterialTheme.typography.titleMedium)
                val connectivity=context.getSystemService(android.net.ConnectivityManager::class.java)
                var vpn by remember{mutableStateOf(false)}
                LaunchedEffect(connectivity){while(true){vpn=runCatching{connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)==true}.getOrDefault(false)
                    delay(2000)
                }}
                Text(if(vpn)"System VPN active" else "System VPN not detected",style=MaterialTheme.typography.bodySmall)
                TextButton(onClick={runCatching{context.startActivity(android.content.Intent(android.provider.Settings.ACTION_VPN_SETTINGS))}.onFailure{notice="VPN settings unavailable"}}){Text("Open Android VPN settings")}
            }
            "Feedback"->{
                TextButton(onClick={runCatching{context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse("https://github.com/saifalisew1508/Velox/issues/new")))}}){Text("Feedback")}
            }
        }
        if(notice.isNotEmpty())Text(notice)
    }
    if(locationDialog){
        var selected by remember{mutableStateOf(settings.destination())}
        AlertDialog(onDismissRequest={locationDialog=false},title={Text("Download location")},text={
            Column{
                for(option in listOf("In-app","External storage","Media library")){
                    val external=option=="External storage"
                    val chosen=selected==option||(external&&selected.startsWith("content:"))
                    Row(Modifier.fillMaxWidth().clickable{
                        if(external&&chosen)picker.launch(null) else selected=option
                    }.padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
                        RadioButton(chosen,null)
                        Column(Modifier.padding(start=12.dp)){
                            Text(option)
                            Text(when(option){
                                "In-app"->"Removed on uninstall"
                                "Media library"->"Movies, Pictures, Music"
                                else->if(selected.startsWith("content:"))destination else "Downloads/Velox"
                            },style=MaterialTheme.typography.bodySmall)
                        }
                    }
                    if(external&&chosen){
                        TextButton(onClick={picker.launch(null)}){Text("Choose another folder")}
                        if(selected.startsWith("content:"))TextButton(onClick={selected="External storage"}){Text("Reset to Downloads/Velox")}
                    }
                }
            }
        },confirmButton={Button(onClick={settings.setDestination(selected);destination=settings.destinationLabel();locationDialog=false}){Text("Save")}},
        dismissButton={TextButton(onClick={locationDialog=false}){Text("Cancel")}})
    }
}

@Composable
private fun StoredToggle(title:String,description:String,initial:Boolean,save:(Boolean)->Unit){
    var checked by remember(title){mutableStateOf(initial)}
    PreferenceRow(title,description,checked){checked=it;save(it)}
}

@Composable
private fun PreferenceRow(title:String,description:String,checked:Boolean,onChange:(Boolean)->Unit) {
    Row(Modifier.settingsCapsule().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {Text(title,style=MaterialTheme.typography.titleMedium);if(description.isNotBlank())Text(description,style=MaterialTheme.typography.bodySmall)}
        Switch(checked=checked,onCheckedChange=onChange)
    }
}
