package com.saif.downloader

import android.content.Context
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
    fun filterEnabled(profile:FilterProfile):Boolean=prefs.getBoolean("filter_"+profile.name,profile!=FilterProfile.ADGUARD)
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
fun SettingsPanel(settings: AppSettings, theme:String, onTheme:(String)->Unit) {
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
    LaunchedEffect(Unit) {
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        GlassPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Appearance",style=MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("System","Light","Dark").forEach { FilterChip(theme==it,{onTheme(it)},{Text(it)}) }
                }
                Text("Frosted glass",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        GlassPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Downloads",style=MaterialTheme.typography.titleLarge)
                PreferenceRow("Wi-Fi only","Use Wi-Fi for new downloads",wifi,{wifi=it;settings.wifiOnly=it})
                HorizontalDivider()
                Text("Download location",style=MaterialTheme.typography.titleMedium)
                Text("Public Downloads folder",style=MaterialTheme.typography.bodyMedium)
            }
        }
        GlassPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Browser privacy",style=MaterialTheme.typography.titleLarge)
                PreferenceRow("Block website ads","Blocks known advertising network requests",adBlock,{adBlock=it;settings.adBlock=it})
                PreferenceRow("Hide ad elements","Apply supported EasyList cosmetic rules",cosmeticAds,{cosmeticAds=it;settings.cosmeticAds=it})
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
                    LaunchedEffect(profile){count=withContext(Dispatchers.IO){AdBlock.load(context,profile)}}
                    PreferenceRow(profile.title,profile.description,enabled,{enabled=it;settings.setFilterEnabled(profile,it);if(it&&count==0)refresh()})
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
                PreferenceRow("Save browsing history","Keep recently visited web addresses",history,{history=it;settings.historyEnabled=it})
                PreferenceRow("Allow cookies","Websites may use cookies",cookies,{cookies=it;settings.cookies=it})
                TextButton(onClick={settings.save("history",emptyList());notice="Browsing history cleared"}) {Text("Clear browsing history")}
                TextButton(onClick={CookieManager.getInstance().removeAllCookies { notice="Cookies cleared" };CookieManager.getInstance().flush()}) {Text("Clear cookies")}
                HorizontalDivider()
                Text("Private DNS",style=MaterialTheme.typography.titleMedium)
                Text(dnsStatus,style=MaterialTheme.typography.bodySmall)
                Text("Choose a DNS-over-TLS hostname. Android applies it device-wide; this app cannot change the system setting directly.",style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(dns,{dns=it;settings.dnsHostname=it},label={Text("Provider hostname")},singleLine=true,modifier=Modifier.fillMaxWidth())
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    TextButton(onClick={dns="dns.adguard-dns.com";settings.dnsHostname=dns}){Text("AdGuard DNS")}
                    TextButton(onClick={clipboard.setText(AnnotatedString(dns.trim()));notice="DNS hostname copied"},enabled=dns.isNotBlank()){Text("Copy hostname")}
                }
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
                if(notice.isNotEmpty()) Text(notice,style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun PreferenceRow(title:String,description:String,checked:Boolean,onChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {Text(title,style=MaterialTheme.typography.titleMedium);Text(description,style=MaterialTheme.typography.bodySmall)}
        Switch(checked=checked,onCheckedChange=onChange)
    }
}

