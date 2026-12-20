package com.saif.downloader

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal fun defaultBrowser(context:Context){
    val roles=context.getSystemService(RoleManager::class.java)
    runCatching{
        if(roles.isRoleAvailable(RoleManager.ROLE_BROWSER)&&!roles.isRoleHeld(RoleManager.ROLE_BROWSER))
            context.startActivity(roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER))
        else context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
    }.onFailure{android.widget.Toast.makeText(context,"Open Default apps in Android settings",1).show()}
}

@Composable internal fun LibraryScreen(browser:GeckoBrowser,settings:AppSettings,name:String,close:()->Unit){
    val key=if(name=="Bookmarks")"bookmarks" else "history"
    var entries by remember(key){mutableStateOf(settings.values(key))}
    var searching by remember{mutableStateOf(false)}
    var query by remember{mutableStateOf("")}
    var confirm by remember{mutableStateOf(false)}
    fun update(values:List<String>){entries=values;settings.save(key,values)}
    fun back(){if(searching){query="";searching=false}else close()}
    BackHandler{back()}
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
        Column{
            Row(Modifier.fillMaxWidth().heightIn(min=60.dp),verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick={back()}){Icon(Icons.Default.ArrowBack,"Back")}
                if(searching)OutlinedTextField(query,{query=it},Modifier.weight(1f),singleLine=true,placeholder={Text("Search "+name.lowercase())})
                else Text(name,Modifier.weight(1f).padding(start=14.dp),style=MaterialTheme.typography.headlineSmall)
                IconButton(onClick={searching=!searching;query=""}){Icon(if(searching)Icons.Default.Close else Icons.Default.Search,"Search")}
                IconButton(onClick={confirm=true},enabled=entries.isNotEmpty()){Icon(Icons.Default.Delete,"Clear "+name)}
            }
            if(key=="bookmarks"&&!browser.current.privateMode&&validatedUrl(browser.current.url)!=null)
                TextButton(onClick={update((listOf(browser.current.url)+entries).distinct().take(100))}){Text("＋  Bookmark current page")}
            if(key=="history"&&!searching){
                val recent=browser.closedTabs
                LaunchedEffect(settings.historyEnabled){if(!settings.historyEnabled)recent.clear()}
                var expanded by remember{mutableStateOf(false)}
                Row(Modifier.fillMaxWidth().clickable{expanded=!expanded}.padding(18.dp),verticalAlignment=Alignment.CenterVertically){
                    Icon(Icons.Default.DateRange,null)
                    Text("Recently closed tabs ("+recent.size+")",Modifier.weight(1f).padding(start=16.dp))
                    Icon(if(expanded)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,null)
                }
                if(expanded)Column(Modifier.heightIn(max=180.dp).verticalScroll(rememberScrollState())){
                    recent.toList().forEach{url->TextButton(onClick={browser.newTab(url);recent.remove(url);close()}){Text(url,maxLines=1,overflow=TextOverflow.Ellipsis)}}
                }
            }
            HorizontalDivider()
            val matches=entries.filter{it.contains(query,true)}
            if(matches.isEmpty())Text(if(query.isBlank())"No "+name.lowercase()+" yet" else "No matches",Modifier.padding(22.dp))
            LazyColumn{
                items(matches){url->
                    val domain=Uri.parse(url).host.orEmpty().removePrefix("www.")
                    Row(Modifier.fillMaxWidth().clickable{browser.navigate(url);close()}.padding(start=18.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.size(34.dp).background(MaterialTheme.colorScheme.primaryContainer,RoundedCornerShape(8.dp)),contentAlignment=Alignment.Center){Text(domain.take(1).uppercase(),color=MaterialTheme.colorScheme.onPrimaryContainer)}
                        Column(Modifier.weight(1f).padding(start=16.dp)){
                            Text(domain,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(url.substringBefore('?'),style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick={update(entries-url)}){Icon(Icons.Default.Close,"Remove")}
                    }
                }
            }
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Clear "+name.lowercase()+"?")},confirmButton={TextButton(onClick={update(emptyList());if(key=="history")browser.closedTabs.clear();confirm=false}){Text("Clear")}},dismissButton={TextButton(onClick={confirm=false}){Text("Cancel")}})
}

@Composable internal fun ProviderIcon(name:String){
    if(name=="Google"){
        Canvas(Modifier.size(22.dp)){
            val pen=androidx.compose.ui.graphics.drawscope.Stroke(size.width*.17f)
            val blue=Color(0xff4285F4)
            listOf(blue,Color(0xff34A853),Color(0xffFBBC05),Color(0xffEA4335)).forEachIndexed{i,color->
                drawArc(color,listOf(0f,50f,145f,215f)[i],listOf(51f,96f,71f,105f)[i],false,center*.17f,size*.83f,style=pen)
            }
            drawLine(blue,center,center.copy(x=size.width*.99f),size.width*.17f)
        }
    }else Box(Modifier.size(24.dp).background(MaterialTheme.colorScheme.primary,CircleShape),contentAlignment=Alignment.Center){Text(name.take(1),color=MaterialTheme.colorScheme.onPrimary)}
}
