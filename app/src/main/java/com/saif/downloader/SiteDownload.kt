package com.saif.downloader

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.webkit.URLUtil
import android.widget.Toast
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import org.json.JSONObject
import org.mozilla.geckoview.WebResponse
import java.util.concurrent.ConcurrentHashMap

internal fun WebResponse.resumeValidator():String? {
    val coding=header("Content-Encoding").orEmpty()
    if(coding.isNotBlank() && !coding.equals("identity",true))return null
    return validator(header("ETag"),header("Last-Modified"))
}

internal fun WebResponse.header(name:String)=headers.entries.firstOrNull{it.key.equals(name,true)}?.value
internal fun WebResponse.discardBody(){body?.let{stream->CoroutineScope(Dispatchers.IO).launch{runCatching{stream.close()}}}}

// An attachment already has an open response. Never persist cookies or replay a signed URL.
internal object Attachments {
    private val pending=ConcurrentHashMap<Long,WebResponse>()
    fun register(id:Long,response:WebResponse){check(pending.putIfAbsent(id,response)==null)}
    fun close(id:Long){pending.remove(id)?.discardBody()}

    suspend fun write(context:Context,store:StreamStore,id:Long,record:JSONObject){
        val response=pending[id]?:error("Transfer interrupted. Open the website and tap its download link again.")
        val resolver=context.contentResolver
        val destination=record.getString("location")
        val expected=record.optLong("total",-1)
        val name=record.getString("title")
        store.update(id){it.put("status",DownloadManager.STATUS_RUNNING)}
        val uri=createOutput(context,destination,name,record.getString("mime"))
        var complete=false
        try{
            val savedName=runCatching{
                resolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use{
                    if(it.moveToFirst())it.getString(0)else null
                }
            }.getOrNull()?:name
            store.update(id){it.put("validator",response.resumeValidator()).put("output",uri.toString()).put("title",savedName)}
            var count=0L
            var last=0L
            checkNotNull(response.body).use{input->
                checkNotNull(resolver.openOutputStream(uri,"wt")){"Cannot write to selected folder"}.use{out->
                    val buffer=ByteArray(128*1024)
                    while(true){
                        currentCoroutineContext().ensureActive()
                        LiveTransfers.beforeRead(id)
                        val n=input.read(buffer)
                        if(n<0)break
                        if(n==0)continue
                        out.write(buffer,0,n)
                        count+=n
                        val now=android.os.SystemClock.elapsedRealtime()
                        if(now-last>=750){
                            last=now
                            store.update(id){it.put("bytes",count)}
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            check(count>0){"The website returned an empty file"}
            check(expected<0||count==expected){"Incomplete file. Received $count of $expected bytes."}
            check(store.get(id)!=null){"Download cancelled"}
            finishOutput(context,uri)
            store.update(id){it.put("status",DownloadManager.STATUS_SUCCESSFUL).put("bytes",count).put("total",count)
                .put("detail","Saved · "+record.optString("folder","Velox"))}
            complete=true
        }finally{if(!complete && store.get(id)?.optString("output").isNullOrBlank())runCatching{removeOutput(context,uri)}}
    }
}

internal fun attachmentName(url:String,disposition:String?,type:String?):String{
    val explicit=disposition?.let{header->
        Regex("""(?i)filename\*\s*=\s*UTF-8'[^']*'([^;]+)""").find(header)?.groupValues?.get(1)?.let{Uri.decode(it.trim())}
            ?:Regex("""(?i)filename\s*=\s*"([^"]+)"""").find(header)?.groupValues?.get(1)
            ?:Regex("""(?i)filename\s*=\s*([^;]+)""").find(header)?.groupValues?.get(1)?.trim()
    }
    return safeFileName(explicit?.takeIf{it.isNotBlank()}?:URLUtil.guessFileName(url,disposition,type))
}

internal fun fullFileRange(header:String?):Long?{
    val range=Regex("""bytes 0-(\d+)/(\d+)""",RegexOption.IGNORE_CASE).matchEntire(header.orEmpty().trim())?:return null
    val total=range.groupValues[2].toLongOrNull()?:return null
    return total.takeIf{it>0&&range.groupValues[1].toLongOrNull()==it-1}
}

internal fun WebResponse.fullLength():Long?{
    if(statusCode==206)return fullFileRange(header("Content-Range"))
    if(statusCode!=200)return null
    val encoding=header("Content-Encoding").orEmpty()
    return if(encoding.isBlank()||encoding.equals("identity",true))header("Content-Length")?.toLongOrNull()?:-1L else -1L
}

@Composable
internal fun SiteDownload(browser:GeckoBrowser,response:WebResponse,onQueued:()->Unit){
    val context=LocalContext.current.applicationContext
    val settings=remember{AppSettings(context)}
    val raw=response.header("Content-Type")?.substringBefore(';')?.trim()
    val name=remember(response){attachmentName(response.uri,response.header("Content-Disposition"),raw)}
    val type=raw?.takeUnless{it.isBlank()||it=="application/octet-stream"}
        ?:android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.',"").lowercase())
        ?:"application/octet-stream"
    val length=response.fullLength()?:-1L
    val size=if(length>0)" · "+android.text.format.Formatter.formatFileSize(context,length) else ""
    fun cancel(){response.discardBody();browser.attachment=null;browser.attachmentTab=null}
    AlertDialog(onDismissRequest={cancel()},title={Text("Download file?")},text={
        Text(name+size+"\n"+Uri.parse(response.uri).host.orEmpty()+"\n"+settings.destinationLabel())
    },dismissButton={TextButton(onClick={cancel()}){Text("Cancel")}},confirmButton={
        TextButton(onClick={
            if(browser.attachment!==response)return@TextButton
            val cm=context.getSystemService(android.net.ConnectivityManager::class.java)
            if(settings.wifiOnly&&cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)!=true){
                cancel();Toast.makeText(context,"Connect to Wi-Fi to download",1).show()
            }else{
                browser.attachment=null
                val tab=browser.attachmentTab?:browser.current
                browser.attachmentTab=null
                val source=tab.url
                val icon=tab.favicon
                val privateMode=tab.privateMode
                browser.fileScope.launch{
                    try{
                        StreamStore(context).enqueueAttachment(response,name,type,length,source,icon,privateMode)
                        withContext(Dispatchers.Main){onQueued()}
                    }catch(e:Exception){
                        response.discardBody()
                        withContext(Dispatchers.Main){Toast.makeText(context,"Cannot start download. Please try again.",1).show()}
                    }
                }
            }
        }){Text("Download")}
    })
}
