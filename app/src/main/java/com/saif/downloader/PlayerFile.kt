package com.saif.downloader

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.*
import org.json.JSONObject
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import java.io.BufferedInputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// A loaded player is useful evidence of format, not permission to save.
// Never persist signed links in WorkManager input, history or notification text.
internal object PlayerFiles {
    val pending=ConcurrentHashMap<Long,String>()
    private suspend fun fetch(context:Context,url:String):WebResponse=withContext(Dispatchers.Main){
        val executor=GeckoWebExecutor(GeckoHost.get(context))
        val request=WebRequest.Builder(url).method("GET").build()
        val result=CompletableDeferred<WebResponse>()
        executor.fetch(request,GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS).accept({response->
            if(response==null)result.completeExceptionally(java.io.IOException())
            else if(!result.complete(response))response.discardBody()
        },{result.completeExceptionally(java.io.IOException())})
        try{withTimeout(30000){result.await()}}
        catch(e:Exception){result.cancel();throw e}
    }

    suspend fun save(context:Context,store:StreamStore,id:Long,record:JSONObject){
        val url=pending[id]?:error("Link expired. Start again from the video page.")
        store.update(id){it.put("status",DownloadManager.STATUS_RUNNING).put("detail","Connecting")}
        val response=try{fetch(context,url)}catch(e:Exception){
            currentCoroutineContext().ensureActive()
            error("Could not connect to the video server")
        }
        if(response.statusCode!=200){
            response.discardBody()
            throw MediaHttpException(response.statusCode)
        }
        fun header(name:String)=response.headers.entries.firstOrNull{it.key.equals(name,true)}?.value
        val expected=if(header("Content-Encoding").orEmpty().let{it.isBlank()||it=="identity"})header("Content-Length")?.toLongOrNull() else null
        val resolver=context.contentResolver
        val location=record.getString("location")
        val inApp=location=="In-app"
        BufferedInputStream(checkNotNull(response.body){"Empty response"},65536).use{input->
            val prefix=ByteArray(64)
            input.mark(128)
            var length=0
            while(length<prefix.size){
                val read=input.read(prefix,length,prefix.size-length)
                if(read<=0)break
                length+=read
            }
            input.reset()
            val signature=String(prefix,0,length,Charsets.ISO_8859_1)
            val type=header("Content-Type").orEmpty().lowercase()
            require(!type.startsWith("text/")&&!type.contains("json")){"Server returned a page instead of video"}
            val ext=when{
                length>=12&&signature.substring(4,8)=="ftyp"->"mp4"
                length>=4&&signature.startsWith("\u001a\u0045\u00df\u00a3")->"webm"
                else->error("Response is not a standalone MP4 or WebM")
            }
            val mime="video/"+ext
            val name=record.getString("title").take(54)+"-"+(-id).toString().takeLast(8)+"."+ext
            val dest=if(inApp){
                val dir=checkNotNull(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES))
                androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".files",java.io.File(dir,name))
            }else{
                val library=location=="Media library"
                checkNotNull(resolver.insert(if(library)MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply{
                    put(MediaStore.MediaColumns.DISPLAY_NAME,name)
                    put(MediaStore.MediaColumns.MIME_TYPE,mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH,if(library)Environment.DIRECTORY_MOVIES else "Download/Velox")
                    put(MediaStore.MediaColumns.IS_PENDING,1)
                })){"Cannot create file"}
            }
            var complete=false
            try{
                store.update(id){it.put("output",dest.toString()).put("title",name).put("mime",mime).put("total",expected?:-1L).put("detail","Downloading")}
                var n=0L
                var last=0L
                checkNotNull(resolver.openOutputStream(dest,"wt")).use{out->
                    val bytes=ByteArray(65536)
                    while(true){
                        currentCoroutineContext().ensureActive()
                        val count=input.read(bytes)
                        if(count<0)break
                        out.write(bytes,0,count)
                        n+=count
                        val now=android.os.SystemClock.elapsedRealtime()
                        if(now-last>850){
                            last=now
                            store.update(id){it.put("bytes",n)}
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                check(n>0&&(expected==null||n==expected)){"Incomplete video"}
                if(!inApp)check(resolver.update(dest,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)>0)
                store.update(id){it.put("status",DownloadManager.STATUS_SUCCESSFUL).put("bytes",n).put("total",n).put("detail","")}
                complete=true
            }finally{if(!complete)runCatching{resolver.delete(dest,null,null)}}
        }
    }
}
