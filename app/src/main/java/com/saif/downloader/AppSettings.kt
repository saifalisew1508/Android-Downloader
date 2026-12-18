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

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("downloader_settings",Context.MODE_PRIVATE)
    var theme: String
        get() = prefs.getString("theme","System") ?: "System"
        set(value) { prefs.edit().putString("theme",value).apply() }
    var liquid: Boolean
        get()=prefs.getBoolean("liquid",true)
        set(value){prefs.edit().putBoolean("liquid",value).apply()}
    var wifiOnly: Boolean
        get()=prefs.getBoolean("wifi_only",false)
        set(value){prefs.edit().putBoolean("wifi_only",value).apply()}
    var adBlock:Boolean
        get()=prefs.getBoolean("ad_block",true)
        set(value){prefs.edit().putBoolean("ad_block",value).apply()}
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
fun SettingsPanel(settings: AppSettings, theme:String, liquid:Boolean, onTheme:(String)->Unit,onLiquid:(Boolean)->Unit) {
    var wifi by remember { mutableStateOf(settings.wifiOnly) }
    var history by remember { mutableStateOf(settings.historyEnabled) }
    var cookies by remember { mutableStateOf(settings.cookies) }
    val context=androidx.compose.ui.platform.LocalContext.current
    var adBlock by remember{mutableStateOf(settings.adBlock)}
    var domain by remember{mutableStateOf("")}
    var custom by remember{mutableStateOf(settings.values("ad_custom"))}
    var notice by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        GlassPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Appearance",style=MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("System","Light","Dark").forEach { FilterChip(theme==it,{onTheme(it)},{Text(it)}) }
                }
                PreferenceRow("Liquid glass","Refractive GPU lens on Android 13+",liquid,onLiquid)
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
                PreferenceRow("Block website ads","Blocks known third-party advertising hosts",adBlock,{adBlock=it;settings.adBlock=it})
                OutlinedTextField(domain,{domain=it},label={Text("Custom blocked domain")},singleLine=true,modifier=Modifier.fillMaxWidth())
                TextButton(onClick={val h=AdBlock.host(if(domain.contains("://"))domain else "https://"+domain);if(h.isNotBlank()){custom=(custom+h).distinct();settings.save("ad_custom",custom);domain=""}},enabled=domain.isNotBlank()){Text("Add domain")}
                custom.forEach{h->Row(verticalAlignment=Alignment.CenterVertically){Text(h,Modifier.weight(1f));TextButton(onClick={custom=custom-h;settings.save("ad_custom",custom)}){Text("Remove")}}}
                HorizontalDivider()
                PreferenceRow("Save browsing history","Keep recently visited web addresses",history,{history=it;settings.historyEnabled=it})
                PreferenceRow("Allow cookies","Websites may use cookies",cookies,{cookies=it;settings.cookies=it})
                TextButton(onClick={settings.save("history",emptyList());notice="Browsing history cleared"}) {Text("Clear browsing history")}
                TextButton(onClick={CookieManager.getInstance().removeAllCookies { notice="Cookies cleared" };CookieManager.getInstance().flush()}) {Text("Clear cookies")}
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
