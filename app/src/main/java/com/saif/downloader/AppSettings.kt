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
        set(v){setFlag("restore_tabs",v);if(!v){save("tabs",emptyList());save("gecko_tabs",emptyList())}}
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
    var maxDownloads:Int
        get()=prefs.getInt("max_downloads",3).coerceIn(1,10)
        set(v){prefs.edit().putInt("max_downloads",v.coerceIn(1,10)).apply()}
    fun location(kind:String)=prefs.getString("location_"+kind,"External storage")?:"External storage"
    fun setLocation(kind:String,value:String){prefs.edit().putString("location_"+kind,value).apply()}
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
    fun save(key:String,values:List<String>){prefs.edit().putString(key,values.distinct().take(100).joinToString("\n")).apply()}
}

@Composable
fun SettingsPanel(section:String,settings: AppSettings, theme:String, onTheme:(String)->Unit, onClearSites:()->Unit={}, onRestoreTabs:()->Unit={}, onBrowserEngine:(Boolean)->Unit={}, onClearCookies:()->Unit={}, onCookieChange:()->Unit={}) {
    var locationDialog by remember { mutableStateOf<String?>(null) }
    var maxDialog by remember { mutableStateOf(false) }
    var locationVersion by remember { mutableIntStateOf(0) }
    var max by remember { mutableIntStateOf(settings.maxDownloads) }
    var wifi by remember { mutableStateOf(settings.wifiOnly) }
    var history by remember { mutableStateOf(settings.historyEnabled) }
    var cookies by remember { mutableStateOf(settings.cookies) }
    val context=androidx.compose.ui.platform.LocalContext.current
    var adBlock by remember{mutableStateOf(settings.adBlock)}
    var cosmeticAds by remember{mutableStateOf(settings.cosmeticAds)}
    var domain by remember{mutableStateOf("")}
    var custom by remember{mutableStateOf(settings.values("ad_custom"))}
    var notice by remember { mutableStateOf("") }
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
                val glass=LocalGlassChoice.current
                PreferenceRow("Liquid Glass","Spring motion, touch highlights and glass edges. Paused in Battery Saver.",glass.value,{
                    glass.value=it;settings.setFlag("liquid",it)
                })
                if(glass.value){
                    val optics=LocalOptics.current
                    val api=android.os.Build.VERSION.SDK_INT
                    Text("Blur · "+optics.blur.toInt()+" dp")
                    Slider(value=optics.blur,onValueChange={optics.blur=it.toInt().toFloat()},valueRange=0f..24f,steps=23,
                        enabled=api>=31,onValueChangeFinished={settings.choose("glassBlur",optics.blur.toInt().toString())})
                    Text("Refraction · "+optics.refraction.toInt()+"%")
                    Slider(value=optics.refraction,onValueChange={optics.refraction=it.toInt().toFloat()},valueRange=0f..100f,
                        enabled=api>=33,onValueChangeFinished={settings.choose("glassBend",optics.refraction.toInt().toString())})
                    if(api<33)Text("Blur requires Android 12. Refraction requires Android 13.",style=MaterialTheme.typography.bodySmall)
                    TextButton(onClick={
                        optics.blur=6f;optics.refraction=65f
                        settings.choose("glassBlur","6");settings.choose("glassBend","65")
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
                Text("Download location",style=MaterialTheme.typography.titleMedium)
                listOf("Video","Image","Audio").forEach { kind ->
                    TextButton(onClick={locationDialog=kind},modifier=Modifier.fillMaxWidth()){
                        Column(Modifier.weight(1f)){Text("$kind download location");Text(remember(kind,locationVersion){settings.location(kind)},style=MaterialTheme.typography.bodySmall)}
                        Text("›")
                    }
                }
                HorizontalDivider()
                StoredToggle("Show download details","Show transfer size and file type",settings.downloadDetails){settings.downloadDetails=it}
                StoredToggle("Enable download history","Keep completed entries in Transfers; saved files remain accessible",settings.downloadHistory){settings.downloadHistory=it}
                TextButton(onClick={maxDialog=true}){Text("Max downloads: $max  ›")}
                StoredToggle("Play sound on completion","While the app is running; follows device sound settings",settings.completionSound){settings.completionSound=it}
                StoredToggle("Vibrate on completion","While the app is running",settings.completionVibration){settings.completionVibration=it}
            }
            "Ad blocking"->{
                PreferenceRow(if(settings.geckoEnabled)"Filter ad media" else "Block website ads","Exclude known advertising networks",adBlock,{adBlock=it;settings.adBlock=it})
                if(adBlock) {
                if(!settings.geckoEnabled)PreferenceRow("Hide ad elements","Apply supported EasyList cosmetic rules",cosmeticAds,{cosmeticAds=it;settings.cosmeticAds=it})
                Text("Filter lists",style=MaterialTheme.typography.titleMedium)
                Text("Independent network filters; not the browser extensions.",style=MaterialTheme.typography.bodySmall)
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
                val vpn=runCatching{connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)==true}.getOrDefault(false)
                Text(if(vpn)"System VPN active" else "System VPN not detected",style=MaterialTheme.typography.bodySmall)
                TextButton(onClick={runCatching{context.startActivity(android.content.Intent(android.provider.Settings.ACTION_VPN_SETTINGS))}.onFailure{notice="VPN settings unavailable"}}){Text("Open Android VPN settings")}
            }
            "Auto convert to MP4"->{
                Text("Convert completed local files while the app is open. Originals are preserved. Codec support varies by device.",style=MaterialTheme.typography.bodySmall)
                listOf("M3U8 (HLS)" to "m3u8","MPD (DASH)" to "mpd","WEBM" to "webm","MKV" to "mkv","MOV" to "mov","OGG" to "ogg","FLV" to "flv","AVI" to "avi","ASF" to "asf","3GP" to "3gp","WMV" to "wmv").forEach{(label,format)->
                    if(format=="mpd")Text("MPD (DASH) — stream export not supported yet",style=MaterialTheme.typography.bodyMedium)
                    else StoredToggle(label,"",settings.autoConvert(format)){settings.setAutoConvert(format,it)}
                }
            }
            "Feedback"->{
                TextButton(onClick={runCatching{context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse("https://github.com/saifalisew1508/Android-Downloader/issues/new")))}}){Text("Feedback")}
            }
        }
        if(notice.isNotEmpty())Text(notice)
    }
    locationDialog?.let{kind->
        var selected by remember(kind,locationVersion){mutableStateOf(settings.location(kind))}
        AlertDialog(onDismissRequest={locationDialog=null},title={Text("$kind download location")},text={
            Column {
                listOf("In-app","External storage","Media library").forEach{option->
                    Row(verticalAlignment=Alignment.CenterVertically){RadioButton(selected==option,{selected=option});Column{Text(option);Text(when(option){"In-app"->"App-specific folder (removed on uninstall)";"Media library"->when(kind){"Video"->"Movies";"Image"->"Pictures";else->"Music"};else->"Downloads / Velox"},style=MaterialTheme.typography.bodySmall)}}
                }
            }
        },confirmButton={Button(onClick={settings.setLocation(kind,selected);locationVersion++;locationDialog=null}){Text("Save")}},dismissButton={TextButton(onClick={locationDialog=null}){Text("Cancel")}})
    }
    if(maxDialog)AlertDialog(onDismissRequest={maxDialog=false},title={Text("Max downloads")},text={Column{Text("At most this many pending or active transfers. New requests are rejected when full.");Slider(value=max.toFloat(),onValueChange={max=it.toInt()},valueRange=1f..10f,steps=8);Text("$max downloads")}},confirmButton={Button(onClick={settings.maxDownloads=max;maxDialog=false}){Text("Save")}},dismissButton={TextButton(onClick={max=settings.maxDownloads;maxDialog=false}){Text("Cancel")}})
}

@Composable
private fun StoredToggle(title:String,description:String,initial:Boolean,save:(Boolean)->Unit){
    var checked by remember(title){mutableStateOf(initial)}
    PreferenceRow(title,description,checked){checked=it;save(it)}
}

@Composable
private fun PreferenceRow(title:String,description:String,checked:Boolean,onChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {Text(title,style=MaterialTheme.typography.titleMedium);if(description.isNotBlank())Text(description,style=MaterialTheme.typography.bodySmall)}
        Switch(checked=checked,onCheckedChange=onChange)
    }
}
