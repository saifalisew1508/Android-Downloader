package com.saif.downloader

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val SECURITY="Security and privacy"
private val privacyItems=listOf("DNS over HTTPS","Ad blocking","Network","Device privacy","Private browsing",
    "HTTPS-Only Mode","Enhanced Tracking Protection","Site settings","Delete browsing data","Delete browsing data on quit",
    "Notifications","Data collection","Local Network Access / Nearby Devices")

private val groups=linkedMapOf(
    "General" to listOf("Search","Tabs","Homepage","Customize","Passwords","Autofill","Accessibility","Language","Translations","Page summaries","Set as default browser"),
    "Advanced" to listOf(SECURITY,"Backup and restore","Extensions","Open links in apps","Download Settings","Browser engine","Browser Labs","Remote debugging via USB"),
    "About" to listOf("Feedback","About Velox")
)

@Composable
internal fun Modifier.settingsCapsule():Modifier {
    val height=with(androidx.compose.ui.platform.LocalDensity.current){78.sp.toDp().coerceAtLeast(78.dp)}
    return fillMaxWidth().glassRow().height(height)
}

@Composable
private fun Option(label:String,detail:String="",click:()->Unit){
    Column(Modifier.settingsCapsule().clickable(onClick=click).padding(horizontal=18.dp),verticalArrangement=Arrangement.Center){
        Text(label,style=MaterialTheme.typography.bodyLarge,maxLines=if(detail.isBlank())2 else 1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if(detail.isNotBlank())Text(detail,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
internal fun BrowserPreferences(settings:AppSettings,theme:String,browser:GeckoBrowser,exit:()->Unit,clear:()->Unit,legacy:@Composable (String)->Unit){
    val context=LocalContext.current
    var section by rememberSaveable{mutableStateOf(browser.startSection)}
    LaunchedEffect(Unit){browser.startSection=""}
    var searching by rememberSaveable{mutableStateOf(false)}
    var query by rememberSaveable{mutableStateOf("")}
    var sheet by remember{mutableStateOf("")}
    var confirm by remember{mutableStateOf(false)}
    val scroll=rememberScrollState()
    val privacyScroll=rememberScrollState()
    fun back(){
        when{
            section in listOf("Default search engine","Manage alternative search engines")->section="Search"
            section=="Auto convert to MP4"->section="Download Settings"
            section in privacyItems && !searching->section=SECURITY
            section.isNotEmpty()->section=""
            searching->{searching=false;query=""}
            else->exit()
        }
    }
    BackHandler{back()}
    fun launch(action:String,packageUri:Boolean=false){
        val intent=Intent(action)
        if(packageUri)intent.data=Uri.parse("package:"+context.packageName)
        if(action==Settings.ACTION_APP_NOTIFICATION_SETTINGS)intent.putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName)
        runCatching{context.startActivity(intent)}.onFailure{context.startActivity(Intent(Settings.ACTION_SETTINGS))}
    }
    fun detail(name:String)=when(name){
        SECURITY->"Secure DNS, ad blocking and device privacy"
        "Ad blocking"->if(settings.adBlock)"On · Filters and blocked domains" else "Off · Manage ad filters"
        "Device privacy"->"Fingerprinting, VPN and network status"
        "Private browsing"->"Private tabs and screenshot permissions"
        "Site settings"->"Camera, microphone, location and cookies"
        "Delete browsing data"->"Choose which local data to remove"
        "Data collection"->"Review data sharing"
        "Local Network Access / Nearby Devices"->"Manage nearby device access in Android"
        "Browser Labs"->"Preloading, previews and media checks"
        "Browser engine"->if(settings.geckoEnabled)"GeckoView" else "Android WebView"
        "Passwords"->"Manage saved logins"
        "Autofill"->"Choose a filling service"
        "Accessibility"->"Text size and website zoom"
        "Translations"->"Language and translation tools"
        "Page summaries"->"On-device highlights and gestures"
        "Feedback"->"Report a problem on GitHub"
        "Backup and restore"->"Export or merge bookmarks and shortcuts"
        "About Velox"->"Version, updates and licenses"
        "Search"->settings.choice("engine","Google")
        "Tabs"->if(settings.restoreTabs)"Restore tabs" else "Start fresh"
        "Homepage"->if(settings.restoreTabs&&!settings.flag("home_start",false))"Open on last tab" else "Open on homepage"
        "Customize"->theme
        "Language"->settings.choice("language","System")
        "HTTPS-Only Mode"->settings.choice("https","Off")
        "Enhanced Tracking Protection"->settings.choice("protection","Standard")
        "DNS over HTTPS"->if(!settings.geckoEnabled)"Use GeckoView for secure DNS" else settings.dnsLevel()+ (Uri.parse(settings.geckoDns).host?.let{" · $it"}?:"")
        "Delete browsing data on quit"->if(settings.flag("quit_clear",false))"On" else "Off"
        "Open links in apps"->if(settings.externalApps)"Allow in legacy WebView" else "Off"
        "Notifications"->if(context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled())"Allowed" else "Not allowed"
        "Network"->"Private DNS and VPN"
        "Download Settings"->"Storage, Wi-Fi, history and MP4 conversion"
        "Extensions"->"Velox Extensions · Explore, install and manage"
        else->""
    }
    @Composable fun toggle(label:String,key:String,default:Boolean=false,save:(Boolean)->Unit={settings.setFlag(key,it)}){
        var checked by remember(key){mutableStateOf(settings.flag(key,default))}
        Row(Modifier.settingsCapsule().padding(horizontal=18.dp),verticalAlignment=Alignment.CenterVertically){
            Text(label,Modifier.weight(1f))
            Switch(checked,{checked=it;save(it)})
        }
    }
    @Composable fun options(key:String,values:List<String>,default:String=values.first()){
        var current by remember(key){mutableStateOf(settings.choice(key,default))}
        values.forEach{value->
            Row(Modifier.fillMaxWidth().glassRow().clickable{
                current=value;settings.choose(key,value);browser.applyPreferences()
            }.padding(horizontal=18.dp,vertical=16.dp),verticalAlignment=Alignment.CenterVertically){
                RadioButton(selected=current==value,onClick=null)
                Spacer(Modifier.width(16.dp))
                Text(if(key=="zoom"&&value!="System")value+"%" else if(key=="language"&&value!="System")java.util.Locale.forLanguageTag(value).displayName else value)
            }
        }
    }
    if(section=="DNS over HTTPS"){GeckoDnsDialog(browser,settings){back()};return}
    if(sheet=="Extensions"||sheet=="TranslateStore"){GeckoExtensions(browser,if(sheet=="TranslateStore")"translate" else ""){sheet=""};return}
    GlassHeaderScreen(header={
        Row(Modifier.fillMaxWidth().heightIn(min=62.dp).padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically){
            IconButton(onClick={back()}){Icon(Icons.Default.ArrowBack,"Back")}
            if(searching&&section.isBlank()){
                OutlinedTextField(query,{query=it},Modifier.weight(1f),placeholder={Text("Search settings")},singleLine=true)
                IconButton(onClick={query="";searching=false}){Icon(Icons.Default.Close,"Close search")}
            }else{
                Text(section.ifBlank{"Settings"},Modifier.weight(1f).padding(horizontal=8.dp),style=MaterialTheme.typography.headlineSmall)
                if(section.isEmpty())IconButton(onClick={searching=true}){Icon(Icons.Default.Search,"Search settings")}
            }
        }
    }){inset->
        if(section.isEmpty()){
            Column(Modifier.fillMaxWidth().verticalScroll(scroll).then(inset)){
                if(!searching)Surface(Modifier.fillMaxWidth().padding(10.dp),shape=RoundedCornerShape(10.dp),shadowElevation=3.dp){
                    Row(Modifier.padding(20.dp),verticalAlignment=Alignment.CenterVertically){
                        coil.compose.AsyncImage(R.drawable.velox,null,Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)))
                        Column(Modifier.padding(start=16.dp)){
                            Text("Local profile",style=MaterialTheme.typography.titleMedium)
                            Text("Tabs and bookmarks stay on this device",color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                var matches=0
                val visibleGroups=if(searching && query.isNotBlank())groups+mapOf(SECURITY to privacyItems) else groups
                visibleGroups.forEach{(heading,entries)->
                    val visible=entries.filter{(heading+" "+it+" "+detail(it)+if(it=="DNS over HTTPS")" Secure DNS" else if(it=="Ad blocking")" ad blocker adblocker" else "").contains(query.trim(),true)}
                    matches+=visible.size
                    if(visible.isNotEmpty()){
                        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                        Text(heading,Modifier.padding(18.dp),style=MaterialTheme.typography.labelLarge)
                        visible.forEach{name->
                            if(name=="Set as default browser"){
                                val roles=context.getSystemService(android.app.role.RoleManager::class.java)
                                var held by remember{mutableStateOf(roles.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER))}
                                androidx.lifecycle.compose.LifecycleResumeEffect(context){held=roles.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER);onPauseOrDispose{}}
                                Option(name,if(held)"Velox is the default" else "Choose Velox for web links"){defaultBrowser(context)}
                                Option("Open Android default apps","Browser app"){openDefaults(context)}
                            }else if(name=="Remote debugging via USB"){
                                var debug by remember{mutableStateOf(browser.runtime.settings.getRemoteDebuggingEnabled())}
                                Row(Modifier.settingsCapsule().padding(horizontal=18.dp),verticalAlignment=Alignment.CenterVertically){
                                    Column(Modifier.weight(1f)){
                                        Text(name,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                        Text("Inspect tabs from a computer",style=MaterialTheme.typography.bodyMedium)
                                    }
                                    Switch(debug,{debug=it;browser.runtime.settings.setRemoteDebuggingEnabled(it)})
                                }
                            }else Option(if(name=="Local Network Access / Nearby Devices")"Local network access" else name,detail(name)){
                                when(name){
                                    "Set as default browser"->defaultBrowser(context)
                                    "Extensions"->sheet=name
                                    "Notifications"->launch(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    "Local Network Access / Nearby Devices"->launch(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,true)
                                    else->section=name
                                }
                            }
                        }
                    }
                }
                if(matches==0)Text("No settings found",Modifier.padding(18.dp))
            }
        }else if(section==SECURITY){
            Column(Modifier.fillMaxWidth().verticalScroll(privacyScroll).then(inset)){
                privacyItems.forEach{name->
                    val label=when(name){
                        "Local Network Access / Nearby Devices"->"Local network access"
                        "Network"->"Android network settings"
                        "DNS over HTTPS"->"Secure DNS"
                        "Ad blocking"->"Ad blocker"
                        else->name
                    }
                    Option(label,detail(name)){
                        when(name){
                            "Notifications"->launch(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            "Local Network Access / Nearby Devices"->launch(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,true)
                            else->section=name
                        }
                    }
                }
            }
        }else key(section){
            if(section in listOf("Download Settings","Network","Feedback","Browser engine","Ad blocking","Delete browsing data","Customize","Auto convert to MP4")){
                if(section=="Download Settings"||section=="Ad blocking")Spacer(inset)
                
                if(section=="Ad blocking")Option("Manage browser extensions","Install or enable a website blocker"){sheet="Extensions"}
                Box(Modifier.weight(1f).then(if(section=="Download Settings"||section=="Ad blocking")Modifier else inset)){legacy(section)}
            }else Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).then(inset)){
                when(section){
                    "Backup and restore"->BackupScreen(settings,browser)
                    "Device privacy"->{
                        Text("Secure DNS encrypts lookups. Websites still see your public IP. A VPN changes the route for apps it covers.",Modifier.padding(16.dp))
                        NetworkPrivacyStatus()
                        Option("VPN settings","Choose a VPN in Android"){launch(Settings.ACTION_VPN_SETTINGS)}
                        Text("Reduce identifying browser signals in GeckoView. Some sites may work differently. This cannot hide your identity when signed in.",Modifier.padding(16.dp))
                        toggle("Fingerprinting protection","fingerprint",true){settings.setFlag("fingerprint",it);browser.applyPreferences()}
                        toggle("Global Privacy Control","gpc"){settings.setFlag("gpc",it);browser.applyPreferences()}
                        toggle("Preload pages","preload",true)
                        Text("Preloading contacts linked sites before you open them. Turn it off to limit these connections.",Modifier.padding(16.dp))
                    }
                    "Browser Labs"->{
                        Text("Parallel media checks",Modifier.padding(18.dp),style=MaterialTheme.typography.titleMedium)
                        Text("Choose how many sources the browser verifies at once. All results stay available.",Modifier.padding(horizontal=18.dp))
                        options("parallel",listOf("1","2","3","4"),"3")
                        toggle("Show tab previews","previews",true)
                        toggle("Preload pages","preload",true)
                        Text("Allow up to two nearby article links to load early on the same HTTPS site. Uses extra data. Excludes private tabs. Applies on the next page.",Modifier.padding(horizontal=18.dp))
                    }
                    "Default search engine"->{
                        var normal by remember{mutableStateOf(settings.defaultEngine())}
                        var privateName by remember{mutableStateOf(settings.choice("privateEngine","Same as normal"))}
                        var providers by remember{mutableStateOf(settings.providers())}
                        var add by remember{mutableStateOf(false)}
                        for(privateTab in listOf(false,true)){
                            if(privateTab)Text("Private browsing default search engine",Modifier.padding(18.dp),style=MaterialTheme.typography.titleMedium)
                            val names=if(privateTab)listOf("Same as normal")+providers.keys else providers.keys.toList()
                            names.forEach{name->
                                Row(Modifier.fillMaxWidth().clickable{
                                    if(privateTab){privateName=name;settings.choose("privateEngine",name)}
                                    else{normal=name;settings.choose("engine",name)}
                                }.padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                                    RadioButton(name==(if(privateTab)privateName else normal),null)
                                    Spacer(Modifier.width(20.dp))
                                    if(name in providers)ProviderIcon(name,providers[name])
                                    Text(name,Modifier.padding(start=16.dp))
                                }
                            }
                            HorizontalDivider()
                        }
                        Option("+  Add search engine"){add=true}
                        if(add){
                            var label by remember{mutableStateOf("")}
                            var url by remember{mutableStateOf("")}
                            val valid=label.isNotBlank()&&label==label.trim()&&label.none{it.isISOControl()}&&label !in listOf("Same as normal","Bookmarks","Tabs","History","Search settings")&&label !in providers&&'|' !in label&&
                                url.startsWith("https://")&&"%s" in url.substringAfter("://","").substringAfter('/',"")&&
                                validatedUrl(url.replace("%s","test"))!=null
                            AlertDialog(onDismissRequest={add=false},title={Text("Add search engine")},text={Column{
                                OutlinedTextField(label,{label=it.take(40)},singleLine=true,label={Text("Name")})
                                OutlinedTextField(url,{url=it.trim()},singleLine=true,label={Text("Search URL")})
                                Text("Use %s for the query, e.g. https://example.org/search?q=%s")
                            }},confirmButton={TextButton(enabled=valid,onClick={
                                settings.save("customProviders",listOf(label+"|"+url)+settings.values("customProviders"))
                                providers=settings.providers();add=false
                            }){Text("Add")}},dismissButton={TextButton(onClick={add=false}){Text("Cancel")}})
                        }
                    }
                    "Manage alternative search engines"->{
                        settings.providers().forEach{(name,url)->key(name){
                            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                                ProviderIcon(name,url)
                                Box(Modifier.weight(1f)){
                                    if(name==settings.defaultEngine()||name==settings.defaultEngine(true))Text(name+" · Default",Modifier.padding(16.dp))
                                    else toggle(name,"show_"+name,true)
                                }
                            }
                        }}
                    }
                    "Search"->{
                        Option("Default search engine",settings.defaultEngine()){section="Default search engine"}
                        Option("Manage alternative search engines","Edit engines visible in the search menu"){section="Manage alternative search engines"}
                        toggle("Google Lens shortcut when using Google","lens",false)
                        Option("Add search widget to Home screen","Opens Velox with the keyboard ready"){
                            val manager=android.appwidget.AppWidgetManager.getInstance(context)
                            if(!manager.isRequestPinAppWidgetSupported||!manager.requestPinAppWidget(android.content.ComponentName(context,VeloxWidget::class.java),null,null))
                                android.widget.Toast.makeText(context,"Add Velox from your launcher’s Widgets menu",1).show()
                        }
                        HorizontalDivider()
                        Text("Online suggestions",Modifier.padding(18.dp),style=MaterialTheme.typography.titleMedium)
                        Text("Send typed search words to Google, Bing, Wikipedia or DuckDuckGo when selected. Other engines use local suggestions only.",Modifier.padding(horizontal=18.dp))
                        toggle("Show search suggestions","online")
                        toggle("Allow online suggestions in private tabs","onlinePrivate")
                        toggle("Show Google trending searches on empty input","trends")
                        HorizontalDivider()
                        Text("Address bar",Modifier.padding(18.dp),style=MaterialTheme.typography.titleMedium)
                        toggle("Show recent searches","recent",true)
                        toggle("Search browsing history","suggestHistory",true)
                        toggle("Search bookmarks","suggestBookmarks",true)
                        toggle("Search open tabs","suggestTabs",true)
                        toggle("Show clipboard links","clipboard")
                        toggle("Voice search","voice",true)
                        toggle("Autocomplete URLs","complete",true)
                    }
                    "Accessibility"->{
                        toggle("Keyboard compatibility for website search","searchIme",true)
                        Text("Reduces autocorrect interference in web search boxes. Turn off to use normal keyboard suggestions.",Modifier.padding(horizontal=18.dp),style=MaterialTheme.typography.bodySmall)
                        var auto by remember{mutableStateOf(settings.choice("zoom","System")=="System")}
                        var scale by remember{mutableFloatStateOf(settings.choice("zoom","100").toFloatOrNull()?:100f)}
                        fun applySize(){settings.choose("zoom",if(auto)"System" else scale.toInt().toString());browser.applyPreferences()}
                        Row(Modifier.padding(18.dp),verticalAlignment=Alignment.CenterVertically){
                            Text("Automatic font sizing",Modifier.weight(1f))
                            Switch(auto,{auto=it;applySize()})
                        }
                        Text("Website font size · "+if(auto)"Device default" else scale.toInt().toString()+"%",Modifier.padding(horizontal=18.dp))
                        Slider(scale,{scale=it},Modifier.padding(horizontal=18.dp),enabled=!auto,valueRange=50f..200f,steps=29,onValueChangeFinished={applySize()})
                        Text("This is how text will look on websites.",Modifier.padding(18.dp),fontSize=(if(auto)16f else scale*.16f).sp)
                        toggle("Zoom on all websites","forceZoom"){settings.setFlag("forceZoom",it);browser.applyPreferences()}
                    }
                    "Passwords","Autofill"->{
                        Text("Android handles filling and saving passwords, addresses and payment methods. Your provider decides what it supports and syncs. Velox stores no copies.",Modifier.padding(18.dp))
                        toggle("Use Android Autofill in Velox","autofill",true)
                        toggle("Allow Autofill in private tabs","privateFill")
                        val manager=context.getSystemService(android.view.autofill.AutofillManager::class.java)
                        var active by remember{mutableStateOf(manager.isEnabled)}
                        androidx.lifecycle.compose.LifecycleResumeEffect(context){
                            active=manager.isEnabled
                            onPauseOrDispose{}
                        }
                        Option(if(section=="Passwords")"Manage password provider" else "Manage Autofill provider",
                            if(active)"Android Autofill is active" else "Choose a provider in Android settings"){
                            val actions=listOf("android.settings.CREDENTIAL_PROVIDER","android.settings.AUTOFILL_SETTINGS",Settings.ACTION_SECURITY_SETTINGS)
                            actions.firstOrNull{action->runCatching{context.startActivity(Intent(action))}.isSuccess}
                        }
                        Text("Never autofill these sites",Modifier.padding(18.dp))
                        var hosts by remember{mutableStateOf(settings.values("excludedFill"))}
                        var host by remember{mutableStateOf("")}
                        OutlinedTextField(host,{host=it},Modifier.padding(horizontal=18.dp),singleLine=true,label={Text("Domain, e.g. example.com")})
                        TextButton(onClick={
                            val domain=Uri.parse("https://"+host.trim().lowercase().removePrefix("https://").removePrefix("http://")).host.orEmpty()
                            if(domain.isNotEmpty()){hosts=(listOf(domain)+hosts).distinct().take(100);settings.save("excludedFill",hosts);host=""}
                        }){Text("Add exception")}
                        hosts.forEach{h->Option(h,"Tap to remove"){hosts=hosts-h;settings.save("excludedFill",hosts)}}
                    }
                    "Tabs"->{
                        Text("Tab view",Modifier.padding(18.dp))
                        options("tabsLayout",listOf("Grid","List"))
                        Text("Close inactive tabs when restoring",Modifier.padding(16.dp))
                        options("expire",listOf("Manually","After one day","After one week","After one month"))
                        toggle("Restore tabs on startup","restore_tabs",true){settings.restoreTabs=it;browser.persist()}
                        toggle("Show tab previews","previews",true)
                        toggle("Privacy report in tab manager","tabReport",true)
                    }
                    "Page summaries"->{
                        Text("Highlights use sentences from the page on this device. Choose Summarize page in Customize for a toolbar shortcut.",Modifier.padding(18.dp))
                        toggle("Shake to summarize","shake")
                    }
                    "Homepage"->{
                        Text("Wallpapers",Modifier.padding(18.dp),style=MaterialTheme.typography.titleLarge)
                        WallpaperPicker(settings)
                        HorizontalDivider()
                        toggle("Start on the homepage","home_start")
                        toggle("Recently visited","home_history")
                        toggle("Bookmarks","home_bookmarks")
                        toggle("Show site shortcuts","shortcuts_visible",true)
                        toggle("Privacy report","protection_button",true)
                    }
                    "Language"->{
                        Text("Preferred website language",Modifier.padding(18.dp))
                        options("language",listOf("System","en","hi","ur","bn","ar","fr","de","es","it","ja","ko","pt","ru","zh"))
                    }
                    "Translations"->Option("Find translation extensions","Search Velox Extensions"){
                        sheet="TranslateStore"
                    }
                    "Private browsing"->{
                        toggle("Start in a private tab","private_start")
                        toggle("Open external web links in private tabs","privateLinks")
                        toggle("Allow screenshots in private tabs","privateScreens")
                        Option("Open private tab","Private tabs are excluded from saved tabs and history"){browser.newTab(privateMode=true);exit()}
                    }
                    "HTTPS-Only Mode"->options("https",listOf("Off","Private tabs","All tabs"))
                    "Enhanced Tracking Protection"->{
                        var mode by remember{mutableStateOf(settings.choice("protection","Standard"))}
                        fun select(value:String){
                            if(value!="Off")settings.choose("lastProtection",value)
                            mode=value;settings.choose("protection",value);browser.applyPreferences()
                        }
                        Row(Modifier.fillMaxWidth().glassRow().padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                            Text("Enhanced Tracking Protection",Modifier.weight(1f))
                            Switch(mode!="Off",{select(if(it)settings.choice("lastProtection","Standard") else "Off")})
                        }
                        if(mode!="Off"){
                            listOf("Standard" to "Block common trackers and isolate cross-site cookies.",
                                "Strict" to "Also block tracking content, fingerprinting and cryptomining. Some sites may break.",
                                "Custom" to "Choose categories to block.").forEach{(level,description)->
                                Row(Modifier.fillMaxWidth().glassRow().clickable{select(level)}.padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                                    RadioButton(mode==level,null)
                                    Column(Modifier.padding(start=14.dp)){
                                        Text(level)
                                        Text(description,style=MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            if(mode=="Custom"){
                                trackerTypes.keys.forEach{name->
                                    toggle(name,"block_$name",true){settings.setFlag("block_$name",it);browser.applyPreferences()}
                                }
                                toggle("Isolate cross-site cookies","isolate",true){settings.setFlag("isolate",it);browser.applyCookies()}
                            }
                        }
                        toggle("Tell websites not to share or sell data","gpc"){settings.setFlag("gpc",it);browser.applyPreferences()}
                        Text("Reload open pages to apply changes. Extensions can also block content.",Modifier.padding(16.dp))
                    }
                    "Site settings"->{
                        Text("Ask before access on secure sites. Turn off to block new requests. Reload to end an active session.",Modifier.padding(16.dp))
                        listOf("Camera","Microphone","Location").forEach{toggle(it,"ask"+it,true)}
                        Option("Android permissions","Review or revoke device access"){launch(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,true)}
                        Option("Reset site permissions","Forget saved site decisions"){browser.runtime.storageController.clearData(org.mozilla.geckoview.StorageController.ClearFlags.SITE_SETTINGS)}
                        toggle("Allow cookies","cookies",true){settings.cookies=it;browser.applyCookies()}
                        Option("Clear site storage","Removes cookies and site data, history and open tabs"){confirm=true}
                    }
                    "Delete browsing data on quit"->{
                        toggle("Show Quit and clear data in the browser menu","quit_clear")
                        Text("Only when you choose Quit in Velox. Applies to Gecko tabs. Saved files stay on your device.",Modifier.padding(16.dp))
                        toggle("Open tabs","quitTabs",true)
                        toggle("Browsing and search history","quitHistory",true)
                        toggle("Cookies and site data","quitCookies",true)
                        toggle("Cached images and files","quitCache",true)
                        toggle("Site permissions and settings","quitPermissions",true)
                    }
                    "Open links in apps"->toggle("Allow external links in legacy WebView","external_apps"){settings.externalApps=it}
                    "Data collection"->Text("History, bookmarks and preferences are stored locally. Searches go to the selected provider. Extensions and filter updates contact their publishers. Downloads use Android networking.",Modifier.padding(18.dp))
                    "About Velox"->{
                        Option("Check for updates","Check the latest Velox release",LocalUpdateCheck.current)
                        Text("Velox "+context.packageManager.getPackageInfo(context.packageName,0).versionName,Modifier.padding(18.dp),style=MaterialTheme.typography.titleLarge)
                        Option("FFmpegKit 6.1.1","LGPL v3 · Source and build information"){browser.newTab("https://github.com/moizhassankh/ffmpeg-kit-android-16KB");exit()}
                        Option("LGPL v3","View license"){browser.newTab("https://www.gnu.org/licenses/lgpl-3.0.html");exit()}
                        Option("Mozilla GeckoView","Mozilla Public License 2.0"){browser.newTab("https://www.mozilla.org/MPL/2.0/");exit()}
                        Option("Source code"){browser.newTab("https://github.com/saifalisew1508/Velox");exit()}
                    }
                }
            }
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Clear data and close tabs?")},confirmButton={TextButton(onClick={confirm=false;clear()}){Text("Clear")}},dismissButton={TextButton(onClick={confirm=false}){Text("Cancel")}})
    
}

@Composable
private fun NetworkPrivacyStatus(){
    val manager=LocalContext.current.getSystemService(android.net.ConnectivityManager::class.java)
    var summary by remember{mutableStateOf("Checking connection…")}
    LaunchedEffect(manager){
        while(true){
            val network=manager.activeNetwork
            val caps=manager.getNetworkCapabilities(network)
            val properties=manager.getLinkProperties(network)
            val vpn=caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)==true
            summary=if(network==null)"Offline" else
                (if(vpn)"VPN detected" else "No VPN detected")+" · Android Private DNS "+
                    (if(properties?.isPrivateDnsActive==true)"active" else "inactive")
            kotlinx.coroutines.delay(2000)
        }
    }
    Text(summary,Modifier.padding(16.dp),style=MaterialTheme.typography.titleMedium)
}
