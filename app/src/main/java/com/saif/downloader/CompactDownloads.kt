package com.saif.downloader

import android.app.DownloadManager
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun CompactDownload(
    entry:Transfer, engine:DownloadEngine, details:Boolean, history:Boolean,
    refresh:()->Unit, notice:(String)->Unit, retry:()->Unit, convert:()->Unit,
    forget:()->Unit, delete:()->Unit
){
    val context=LocalContext.current
    val clipboard=LocalClipboardManager.current
    val scope=rememberCoroutineScope()
    val id=entry.id
    val colors=MaterialTheme.colorScheme
    val links=LiveTransfers.links[id]
    val direct=entry.url.ifBlank { links?.link.orEmpty() }
    val source=links?.page.orEmpty()
    val video=entry.kind==MediaKind.VIDEO
    val paused=entry.pausedStream
    val resumeFailed=entry.failed && entry.canContinue && direct.isNotEmpty()
    val control=id<0 && (resumeFailed || paused || entry.status==DownloadManager.STATUS_RUNNING)
    val action=if(paused || resumeFailed)"Resume" else "Pause"
    val linkLabel=if(video)"Video link" else "File link"
    var menu by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }
    var name by remember(entry.name){mutableStateOf(entry.name)}
    var busy by remember { mutableStateOf(false) }
    fun size(value:Long)=Formatter.formatShortFileSize(context,value.coerceAtLeast(0))
    val amount=if(entry.active && entry.total>0)"${size(entry.bytes)} / ${size(entry.total)}" else size(entry.bytes)
    fun change(block:()->Unit){
        if(busy)return
        busy=true
        scope.launch {
            try { withContext(Dispatchers.IO){block()};refresh();dialog="" }
            catch(e:CancellationException){throw e}
            catch(e:Exception){notice(e.message?:"File unavailable or permission denied")}
            finally { busy=false }
        }
    }
    fun toggle()=change{if(resumeFailed)engine.recover(id,false) else if(paused)engine.resumeStream(id) else engine.pauseStream(id)}
    fun openWith(){
        runCatching{
            val uri=checkNotNull(engine.localUri(id))
            val view=Intent(Intent.ACTION_VIEW).setDataAndType(uri,entry.mime?:context.contentResolver.getType(uri)?:"*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(view,"Open with another app"))
        }.onFailure{notice("File unavailable or no compatible app")}
    }
    Row(Modifier.fillMaxWidth().clickable {
        if(entry.complete)runCatching{engine.open(id)}.onFailure{notice("Could not open file")}
        else dialog="Properties"
    }.padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
        Box {
        if(entry.complete && video) LocalVideo(entry,engine)
        else Box(Modifier.size(80.dp,54.dp).clip(RoundedCornerShape(9.dp)).background(colors.secondaryContainer),
            contentAlignment=Alignment.Center){
            Text(if(video)"▶" else entry.kind.label,style=MaterialTheme.typography.labelMedium,color=colors.onSecondaryContainer)
            val preview by produceState<Any?>(null,id,entry.complete,links){
                value=withContext(Dispatchers.IO){
                    if(entry.complete && entry.mime?.startsWith("image/")==true)runCatching{engine.localUri(id)}.getOrNull()
                    else runCatching{links?.frame?.takeIf{it.isNotBlank()}?.substringAfter(',')?.let{
                        android.util.Base64.decode(it,android.util.Base64.DEFAULT)
                    }}.getOrNull()?:links?.poster
                }
            }
            if(preview!=null)coil.compose.AsyncImage(preview,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        }
        val domain=entry.site.ifBlank{android.net.Uri.parse(source.ifBlank{direct}).host.orEmpty()}
        if(domain.isNotBlank()){
            val fallback="https://$domain/favicon.ico"
            var failedIcon by remember(entry.icon){mutableStateOf(false)}
            Box(Modifier.align(Alignment.TopStart).padding(2.dp).size(19.dp).background(colors.surface,RoundedCornerShape(5.dp)),
                contentAlignment=Alignment.Center){
                Text(domain.removePrefix("www.").take(1).uppercase(),style=MaterialTheme.typography.labelSmall)
                if(entry.site.isNotBlank())coil.compose.AsyncImage(if(failedIcon)fallback else entry.icon.ifBlank{fallback},
                    domain,Modifier.size(17.dp),onError={failedIcon=true})
            }
        }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text(entry.name,style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
            val caption=when{
                entry.failed -> if(entry.bytes>0)"${size(entry.bytes)} · ${entry.label}" else entry.label
                entry.status==DownloadManager.STATUS_RUNNING -> if(details)amount else entry.label
                !details -> entry.label
                paused -> "Paused · $amount"
                entry.complete -> entry.name.substringAfterLast('.', "").takeIf{it.length in 1..6}?.uppercase()?.let{"$it · $amount"}?:"${entry.kind.label} · $amount"
                else -> "$amount · ${entry.label}"
            }
            Text(caption,style=MaterialTheme.typography.bodySmall,color=if(entry.failed)colors.error else colors.onSurfaceVariant,
                maxLines=1,overflow=TextOverflow.Ellipsis)
            if(entry.status==DownloadManager.STATUS_RUNNING)
                Text("${size(entry.speed)}/s",style=MaterialTheme.typography.labelSmall,color=colors.primary,maxLines=1)
            if(entry.active){
                val bar=Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp))
                val progress=entry.progress
                if(progress==null && !paused)LinearProgressIndicator(modifier=bar)
                else LinearProgressIndicator(progress={progress?:0f},modifier=bar)
            }
        }
        if(control)IconButton(onClick={toggle()},enabled=!busy && entry.label!="Pausing after current segments"){
            if(paused || resumeFailed)Icon(Icons.Default.PlayArrow,action,tint=colors.primary)
            else Box(Modifier.size(20.dp),contentAlignment=Alignment.Center){
                Row(Modifier.semantics { contentDescription=action },horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    repeat(2){Spacer(Modifier.size(5.dp,16.dp).background(colors.primary,RoundedCornerShape(1.dp)))}
                }
            }
        }
        Box{
            IconButton(onClick={menu=true}){Icon(Icons.Default.MoreVert,"Options for ${entry.name}")}
            DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
                @Composable fun option(label:String,icon:androidx.compose.ui.graphics.vector.ImageVector,click:()->Unit){
                    DropdownMenuItem(text={Text(label,color=if(label=="Delete")colors.error else colors.onSurface)},
                        leadingIcon={Icon(icon,null)},onClick={menu=false;click()})
                }
                if(control)DropdownMenuItem(text={Text(action)},onClick={menu=false;toggle()},enabled=!busy && entry.label!="Pausing after current segments")
                if(entry.failed){
                    if(id<0 && direct.isNotBlank())option("Restart from beginning",Icons.Default.Refresh){dialog="Restart download?"}
                    if(id>=0 || direct.isBlank() || source.isNotBlank() || entry.site.isNotBlank())
                        option(if(id>=0)"Retry" else "Reopen source",Icons.Default.Refresh,retry)
                }
                if(entry.complete && id<0)option("Rename",Icons.Default.Edit){name=entry.name;dialog="Rename"}
                option(linkLabel,Icons.Default.Share){dialog=linkLabel}
                option("Source URL",Icons.Default.Search){dialog="Source URL"}
                option("Properties",Icons.Default.Info){dialog="Properties"}
                if(entry.complete){
                    option("Open with another app",Icons.Default.ArrowForward,::openWith)
                    if(video)option("Convert to MP4",Icons.Default.PlayArrow,convert)
                    if(history)option("Remove from history",Icons.Default.Close,forget)
                }
                HorizontalDivider()
                option("Delete",Icons.Default.Delete,delete)
            }
        }
    }
    HorizontalDivider(color=colors.outlineVariant.copy(alpha=.5f))
    if(dialog.isNotEmpty()){
        val link=if(dialog==linkLabel)direct else source
        val isLink=dialog==linkLabel || dialog=="Source URL"
        AlertDialog(onDismissRequest={dialog=""},title={Text(dialog)},text={
            when{
                dialog=="Restart download?" -> Text("Discard any saved progress and download this file from the beginning?")
                dialog=="Rename" -> OutlinedTextField(name,{name=it},singleLine=true,label={Text("File name")})
                isLink -> androidx.compose.foundation.text.selection.SelectionContainer{
                    Text(link.ifBlank{"This URL is unavailable for this download."},Modifier.verticalScroll(rememberScrollState()))
                }
                else -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(entry.name,style=MaterialTheme.typography.titleMedium)
                    Text(entry.label)
                    Text(amount)
                    Text(entry.mime?:entry.kind.label)
                    if(entry.complete && video){
                        val info by produceState<String?>(null,id,entry.name){
                            value=withContext(Dispatchers.IO){runCatching{VideoLibrary.get(context.applicationContext).read(id)?.details}.getOrNull()}
                        }
                        info?.let{Text(it)}
                    }
                    if(entry.failed && direct.isBlank())Text("Original link unavailable. Reopen the website to retry.")
                    else if(entry.failed && !resumeFailed)Text("No verifiable partial file. Restart will download from the beginning.")
                    if(entry.active && !entry.stream && id<0)Text("Pausing holds the connection open. If it expires, restart the download.")
                }
            }
        },confirmButton={
            if(dialog=="Restart download?")TextButton(onClick={change{engine.recover(id,true)}},enabled=!busy){Text("Restart")}
            else if(dialog=="Rename")TextButton(onClick={change{engine.rename(entry,name)}},enabled=name.isNotBlank()&&!busy){Text("Save")}
            else if(isLink && link.isNotBlank())TextButton(onClick={clipboard.setText(AnnotatedString(link));dialog="";notice("Link copied")}){Text("Copy")}
        },dismissButton={TextButton(onClick={dialog=""}){Text("Close")}})
    }
}
