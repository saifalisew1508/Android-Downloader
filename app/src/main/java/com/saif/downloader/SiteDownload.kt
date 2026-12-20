package com.saif.downloader

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import android.webkit.URLUtil
import android.widget.Toast
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import org.mozilla.geckoview.WebResponse

private fun WebResponse.header(name:String)=headers.entries.firstOrNull{it.key.equals(name,true)}?.value
internal fun WebResponse.discardBody(){body?.let{stream->CoroutineScope(Dispatchers.IO).launch{runCatching{stream.close()}}}}

// Save the response the site already sent. Do not issue a second request for a one-time link.
@Composable
internal fun SiteDownload(browser:GeckoBrowser,response:WebResponse){
    val context=LocalContext.current.applicationContext
    val type=response.header("Content-Type")?.substringBefore(';')?.trim()?:"application/octet-stream"
    val name=remember(response){safeFileName(URLUtil.guessFileName(response.uri,response.header("Content-Disposition"),type))}
    fun cancel(){response.discardBody();browser.attachment=null}
    AlertDialog(onDismissRequest={cancel()},title={Text("Download file?")},text={
        Text(name+"\n"+android.net.Uri.parse(response.uri).host.orEmpty()+"\nDownloads / Velox")
    },dismissButton={TextButton(onClick={cancel()}){Text("Cancel")}},confirmButton={
        TextButton(onClick={
            browser.attachment=null
            val settings=AppSettings(context)
            val cm=context.getSystemService(android.net.ConnectivityManager::class.java)
            if(settings.wifiOnly&&cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)!=true){
                response.discardBody();Toast.makeText(context,"Connect to Wi-Fi to download",1).show()
            }else{
                Toast.makeText(context,"Saving "+name,0).show()
                browser.fileScope.launch{
                    val message=try{saveAttachment(context,response,name,type);"Saved to Downloads / Velox"}
                    catch(e:Exception){"File could not be saved"}
                    withContext(Dispatchers.Main){Toast.makeText(context,message,1).show()}
                }
            }
        }){Text("Download")}
    })
}

private suspend fun saveAttachment(context:Context,response:WebResponse,name:String,type:String){
    val resolver=context.contentResolver
    val expected=if(response.header("Content-Encoding").orEmpty().let{it.isEmpty()||it=="identity"})response.header("Content-Length")?.toLongOrNull() else null
    checkNotNull(response.body).use{input->
        val uri=checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply{
            put(MediaStore.MediaColumns.DISPLAY_NAME,name)
            put(MediaStore.MediaColumns.MIME_TYPE,type)
            put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/Velox")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }))
        var complete=false
        try{
            val count=checkNotNull(resolver.openOutputStream(uri)).use{out->
                val buffer=ByteArray(65536)
                var n=0L
                while(true){
                    currentCoroutineContext().ensureActive()
                    val read=input.read(buffer)
                    if(read<0)break
                    out.write(buffer,0,read);n+=read
                }
                n
            }
            check(count>0&&(expected==null||count==expected))
            check(resolver.update(uri,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)>0)
            complete=true
        }finally{if(!complete)resolver.delete(uri,null,null)}
    }
}
