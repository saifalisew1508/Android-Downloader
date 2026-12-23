package com.saif.downloader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.mozilla.geckoview.WebExtension

@Composable
internal fun StoreBrowser(initial:String,picks:Boolean,installed:List<WebExtension>,busy:Boolean,
    manage:(String)->Unit,install:(StoreEntry)->Unit){
    val context=LocalContext.current.applicationContext
    var query by remember(picks){mutableStateOf(initial)}
    var refresh by remember{mutableIntStateOf(0)}
    val search=if(picks)"" else query.trim()
    var pages by remember(search,picks){mutableStateOf(emptyList<StoreEntry>())}
    var page by remember(search,picks){mutableIntStateOf(1)}
    var loading by remember(search,picks){mutableStateOf(true)}
    var more by remember(search,picks){mutableStateOf(false)}
    var error by remember(search,picks){mutableStateOf(false)}
    val scroll=rememberLazyListState()
    LaunchedEffect(search,picks,page,refresh){
        loading=true;error=false
        try{
            if(page==1){
                scroll.scrollToItem(0)
                if(search.isBlank()&&pages.isEmpty()){
                    pages=withContext(Dispatchers.IO){ExtensionCatalog.cached(context,picks).entries}
                }
                if(search.isNotBlank())delay(420)
            }
            val result=withContext(Dispatchers.IO){ExtensionCatalog.load(context,picks,search,page)}
            pages=if(page==1)result.entries else (pages+result.entries).distinctBy{it.slug}
            more=result.more
        }catch(e:CancellationException){throw e}
        catch(_:Exception){error=true}
        finally{loading=false}
    }
    val visible=if(picks)pages.filter{it.name.contains(query.trim(),true)||it.summary.contains(query.trim(),true)}else pages
    Column(Modifier.fillMaxSize().padding(horizontal=14.dp)){
        OutlinedTextField(query,{query=it.take(100)},Modifier.fillMaxWidth(),
            singleLine=true,shape=androidx.compose.foundation.shape.RoundedCornerShape(32.dp),
            placeholder={Text(if(picks)"Filter Velox Picks" else "Search extensions")},
            leadingIcon={Icon(Icons.Default.Search,null)},trailingIcon={
                if(query.isNotEmpty())IconButton(onClick={query=""}){Icon(Icons.Default.Close,"Clear search")}
                else IconButton(enabled=!loading,onClick={if(page>1)page=1 else refresh++}){Icon(Icons.Default.Refresh,"Refresh catalog")}
            })
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=6.dp))
        if(error)Row(verticalAlignment=Alignment.CenterVertically){
            Text(if(visible.isEmpty())"Catalog unavailable. Check your connection." else "Could not refresh. Showing saved results.",
                Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
            TextButton(onClick={refresh++}){Text("Retry")}
        }
        LazyColumn(Modifier.fillMaxSize(),state=scroll,contentPadding=PaddingValues(vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(!loading&&!error&&visible.isEmpty())item{Text("No matches. Try another search.")}
            items(visible,key={it.slug}){row->
                val local=installed.firstOrNull{it.id==row.id||it.metaData?.amoListingUrl?.contains("/addon/"+row.slug+"/")==true}
                var expanded by remember(row.slug){mutableStateOf(false)}
                GlassPanel(Modifier.fillMaxWidth(),22){
                    Column(Modifier.fillMaxWidth().clickable{expanded=!expanded}.padding(14.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically){
                            AddonIcon(local,row.slug,row.icon)
                            Column(Modifier.weight(1f)){
                                Text(row.name,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                                val details=listOf(row.author,row.version).filter{it.isNotBlank()}.joinToString(" · ")
                                if(details.isNotEmpty())Text(details,style=MaterialTheme.typography.labelSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(6.dp))
                            FilledTonalButton(enabled=!busy,contentPadding=PaddingValues(horizontal=13.dp),onClick={
                                if(local!=null)manage(local.id)else install(row)
                            }){Text(if(local!=null)"Manage" else "Install")}
                        }
                        if(row.summary.isNotBlank())Text(row.summary,Modifier.padding(top=6.dp),maxLines=if(expanded)12 else 2,
                            overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if(more&&!loading&&!error)item{
                OutlinedButton(onClick={page++},modifier=Modifier.fillMaxWidth()){Text("Load more")}
            }
        }
    }
}
