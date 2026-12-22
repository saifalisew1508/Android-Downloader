package com.saif.downloader

import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

private fun providerTerms(engine:String,term:String):List<String>{
    val query=Uri.encode(term)
    val endpoint=when(engine){
        "Google"->if(term.isEmpty())"https://trends.google.com/trending/rss?geo=IN" else "https://suggestqueries.google.com/complete/search?client=firefox&q="+query
        "DuckDuckGo"->"https://duckduckgo.com/ac/?type=list&q="+query
        "Bing"->"https://api.bing.com/osjson.aspx?query="+query
        "Wikipedia (en)"->"https://en.wikipedia.org/w/api.php?action=opensearch&format=json&search="+query
        else->return emptyList()
    }
    val connection=URL(endpoint).openConnection() as HttpURLConnection
    return try{
        connection.instanceFollowRedirects=false
        connection.connectTimeout=2500
        connection.readTimeout=3000
        connection.useCaches=false
        val text=connection.inputStream.bufferedReader().use{reader->
            val chars=CharArray(131072)
            var n=0
            while(n<chars.size){
                val read=reader.read(chars,n,chars.size-n)
                if(read<=0)break
                n+=read
            }
            String(chars,0,n)
        }
        if(term.isEmpty())Regex("<item>\\s*<title>([^<]+)</title>").findAll(text).take(5).map{android.text.Html.fromHtml(it.groupValues[1],0).toString()}.toList()
        else JSONArray(text).getJSONArray(1).let{a->List(minOf(5,a.length())){a.getString(it).take(160)}}
    }finally{connection.disconnect()}
}

@Composable
internal fun Suggestions(browser:GeckoBrowser,s:AppSettings,engine:String,input:String,go:(String)->Unit,close:()->Unit,edit:(String)->Unit){
    val tab=browser.current
    val term=input.trim()
    val normal=!tab.privateMode
    var remote by remember(tab,term,engine){mutableStateOf(emptyList<String>())}
    val clipboard=LocalClipboardManager.current
    val copied=remember(tab){
        if(normal&&s.flag("clipboard",false))validatedUrl(clipboard.getText()?.text.orEmpty()) else null
    }
    LaunchedEffect(tab,term,engine){
        if(!s.flag("online",false)||(!normal&&!s.flag("onlinePrivate",false)))return@LaunchedEffect
        val trends=term.isEmpty()&&engine=="Google"&&s.flag("trends",false)
        if(!trends&&(term.length !in 2..100||term.any{it in ":./@?&=#"}))return@LaunchedEffect
        delay(350)
        remote=withContext(Dispatchers.IO){runCatching{providerTerms(engine,term)}.getOrDefault(emptyList())}
    }
    val rows=linkedMapOf<String,String>()
    if(normal&&term.isNotEmpty()&&s.flag("complete",true)){
        val history=if(s.historyEnabled&&s.flag("suggestHistory",true))s.values("history")else emptyList()
        val bookmarks=if(s.flag("suggestBookmarks",true))s.values("bookmarks")else emptyList()
        (history+bookmarks).mapNotNull{Uri.parse(it).host}
            .firstOrNull{it.removePrefix("www.").startsWith(term,true)}?.let{rows["https://"+it]="Complete URL"}
    }
    
    if(term.isNotEmpty()&&s.flag("suggestTabs",true)){
        browser.tabs.filter{it!=tab&&it.privateMode==tab.privateMode&&it.url.isNotEmpty()&&(it.url.contains(term,true)||it.title.contains(term,true))}.take(3).forEach{rows[it.url]="Switch to tab"}
    }
    if(normal){
        fun add(key:String,name:String){s.values(key).filter{it.contains(term,true)}.take(if(term.isBlank())100 else 5).forEach{rows.putIfAbsent(it,name)}}
        if(s.flag("recent",true)&&s.searchHistory)add("searches","Recent")
        if(term.isNotEmpty()&&s.flag("suggestBookmarks",true))add("bookmarks","Bookmark")
        if(term.isNotEmpty()&&s.flag("suggestHistory",true)&&s.historyEnabled)add("history","History")
    }
    remote.forEach{rows.putIfAbsent(it,if(term.isEmpty())"Trending · India" else engine)}
    val context=LocalContext.current
    var showLink by remember{mutableStateOf(false)}
    LazyColumn(Modifier.fillMaxWidth().padding(6.dp)){
        if(term.isEmpty()){
            if(tab.url.isNotEmpty())item{
                Row(Modifier.fillMaxWidth().glassRow().padding(8.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f).clickable{edit(tab.url)}){
                        Text(tab.title.ifBlank{"Current page"},maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(Uri.parse(tab.url).host.orEmpty(),maxLines=1,color=MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick={context.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT,tab.url),"Share"))}){Icon(Icons.Default.Share,"Share")}
                    IconButton(onClick={clipboard.setText(androidx.compose.ui.text.AnnotatedString(tab.url))}){Icon(Icons.Default.List,"Copy URL")}
                    IconButton(onClick={edit(tab.url)}){Icon(Icons.Default.Edit,"Edit URL")}
                }
            }
            if(copied!=null)item{
                Row(Modifier.fillMaxWidth().glassRow().padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(if(showLink)copied else "Link you copied",Modifier.weight(1f).clickable{edit(copied)},maxLines=2)
                    TextButton(onClick={showLink=!showLink}){Text(if(showLink)"Hide" else "Show")}
                }
            }
            if(normal&&s.flag("shortcuts_visible",true))item{
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    s.values("shortcuts").forEach{url->
                        val host=Uri.parse(url).host.orEmpty()
                        Column(Modifier.width(88.dp).clickable{go(url)}.padding(6.dp),horizontalAlignment=Alignment.CenterHorizontally){
                            Box(Modifier.size(48.dp).lens(24),contentAlignment=Alignment.Center){
                                coil.compose.AsyncImage("https://$host/favicon.ico",host,Modifier.size(26.dp))
                            }
                            Text(host.removePrefix("www.").substringBefore("."),maxLines=1,style=MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            if(rows.containsValue("Recent"))item{Text("Recent searches",Modifier.padding(15.dp))}
        }
        items(rows.toList(),key={it.first}){(url,type)->
            Row(Modifier.fillMaxWidth().glassRow().clickable{
                if(type=="Switch to tab"){
                    val index=browser.tabs.indexOfFirst{it.url==url&&it.privateMode==tab.privateMode&&it!==tab}
                    close()
                    if(index>=0){browser.selected=index;browser.persist()}
                }else go(url)
            }.padding(horizontal=14.dp,vertical=3.dp),verticalAlignment=Alignment.CenterVertically){
                if(type=="Recent")Icon(Icons.Default.Refresh,null,Modifier.padding(end=10.dp))
                Text(url,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                if(type!="Recent")Text(type,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary)
                IconButton(onClick={edit(url)}){Text("↖",style=MaterialTheme.typography.titleLarge)}
            }
        }
    }
}

@Composable
internal fun ShakeSummary(show:()->Unit){
    val context=androidx.compose.ui.platform.LocalContext.current
    val callback by rememberUpdatedState(show)
    androidx.lifecycle.compose.LifecycleResumeEffect(context){
        val manager=context.getSystemService(android.hardware.SensorManager::class.java)
        val sensor=manager.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
        val listener=object:android.hardware.SensorEventListener{
            var last=0L
            override fun onAccuracyChanged(sensor:android.hardware.Sensor?,accuracy:Int){}
            override fun onSensorChanged(event:android.hardware.SensorEvent){
                if(event.values.sumOf{(it*it).toDouble()}>625&&event.timestamp-last>400000000L){
                    if(event.timestamp-last<1200000000L)callback()
                    last=event.timestamp
                }
            }
        }
        if(sensor!=null)manager.registerListener(listener,sensor,android.hardware.SensorManager.SENSOR_DELAY_UI)
        onPauseOrDispose{manager.unregisterListener(listener)}
    }
}
