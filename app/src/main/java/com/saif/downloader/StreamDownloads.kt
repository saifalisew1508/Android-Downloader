package com.saif.downloader

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** An independent, deliberately bounded downloader for clear, muxed VOD HLS playlists. */
// A live response may be single-use. Suspend reads without replaying its URL.
internal object LiveTransfers {
    data class Links(val link:String, val page:String?, val poster:String?=null, val frame:String?=null)
    val links=java.util.Collections.synchronizedMap(object:LinkedHashMap<Long,Links>(){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Long,Links>?)=size>48
    })
    private val held=java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    fun hold(id:Long){held.add(id)}
    fun release(id:Long){held.remove(id)}
    suspend fun beforeRead(id:Long){
        while(id in held) kotlinx.coroutines.delay(150)
    }
}

class StreamStore(private val context: Context) {
    private val prefs=context.getSharedPreferences("stream_jobs",Context.MODE_PRIVATE)
    companion object { private val lock=Any() }
    fun get(id:Long):JSONObject?=synchronized(lock){prefs.getString(id.toString(),null)?.let{JSONObject(it)}}
    fun put(id:Long,record:JSONObject)=synchronized(lock){prefs.edit().putString(id.toString(),record.toString()).commit()}
    fun update(id:Long,block:(JSONObject)->Unit)=synchronized(lock){
        val record=get(id)?:return@synchronized
        block(record);put(id,record)
    }
    private val cachedRows=mutableMapOf<Long,Pair<String,Transfer>>()
    fun list():List<Transfer> = synchronized(lock) {
        val data=prefs.all
        cachedRows.keys.removeAll{it.toString() !in data}
        data.mapNotNull{(key,raw)->
            val id=key.toLongOrNull()?:return@mapNotNull null
            if(raw !is String)return@mapNotNull null
            cachedRows[id]?.takeIf{it.first==raw}?.let{return@mapNotNull it.second}
            val j=JSONObject(raw)
            Transfer(id,j.optString("title"),j.optString("url"),j.optString("mime","video/mp2t"),j.optInt("status",DownloadManager.STATUS_PENDING),
                0,j.optLong("bytes"),j.optLong("total",-1),!j.optBoolean("player")&&!j.optBoolean("file"),j.optString("detail").takeIf{it.isNotBlank()},
                j.has("output") && j.optLong("bytes")>0 && (j.optInt("next")>0 || j.optString("validator").isNotEmpty()),
                site=j.optString("site"),icon=j.optString("icon")).also{cachedRows[id]=raw to it}
        }
    }
    fun source(id:Long,page:String?,icon:String?){
        val host=page?.let{Uri.parse(it).host}?:return
        val logo=icon?.let{Uri.parse(it)}?.takeIf{it.scheme=="https" && it.host==host && it.userInfo==null}
        update(id){it.put("site",host).put("icon",logo?.buildUpon()?.clearQuery()?.fragment(null)?.build()?.toString())}
    }
    fun enqueue(url:String,title:String,headers:MediaRequestContext=MediaRequestContext()):Long {
        require(validatedUrl(url)!=null){"Invalid stream URL"}
        val id=synchronized(lock){var id=-System.currentTimeMillis();while(get(id)!=null)id--;id}
        val request=work(id)
        put(id,JSONObject().put("url",url).put("title",safeFileName(title.ifBlank{"Video"}))
            .put("location",AppSettings(context).destination()).put("referer",headers.referer).put("userAgent",headers.userAgent).put("work",request.id.toString()).put("status",DownloadManager.STATUS_PENDING))
        WorkManager.getInstance(context).enqueue(request)
        return id
    }
    fun enqueueAttachment(response:org.mozilla.geckoview.WebResponse,name:String,mime:String,length:Long,page:String?=null,icon:String?=null,privateMode:Boolean=false){
        val settings=AppSettings(context)
        val id=synchronized(lock){
            var key=-System.currentTimeMillis()
            while(get(key)!=null)key--
            key
        }
        // The connection is already open. Do not wait for a new network constraint.
        val request=OneTimeWorkRequestBuilder<StreamWorker>().setInputData(workDataOf("id" to id)).build()
        val job=JSONObject().put("file",true).put("attachment",true).put("title",name).put("mime",mime)
            .put("total",length).put("location",settings.destination()).put("folder",settings.destinationLabel())
            .put("work",request.id.toString()).put("status",DownloadManager.STATUS_PENDING)
        LiveTransfers.links[id]=LiveTransfers.Links(response.uri,page)
        Attachments.register(id,response)
        try{
            check(put(id,job)){"Could not record transfer"}
            if(!privateMode)source(id,page,icon)
            settings.markQueued(id)
            WorkManager.getInstance(context).enqueue(request).result.get()
        }catch(e:Exception){
            Attachments.close(id)
            update(id){it.put("status",DownloadManager.STATUS_FAILED).put("detail","Could not schedule file download")}
            throw e
        }
    }
    fun enqueueFile(url:String,name:String,mime:String?,location:String,headers:MediaRequestContext):Long{
        val id=synchronized(lock){var key=-System.currentTimeMillis();while(get(key)!=null)key--;key}
        val request=work(id)
        put(id,JSONObject().put("file",true).put("url",url).put("title",name).put("mime",mime?:"application/octet-stream")
            .put("location",location).put("referer",headers.referer).put("userAgent",headers.userAgent)
            .put("work",request.id.toString()).put("status",DownloadManager.STATUS_PENDING))
        WorkManager.getInstance(context).enqueue(request)
        return id
    }
    fun enqueuePlayer(item:MediaLinkResult):Long{
        val id=synchronized(lock){var key=-System.currentTimeMillis();while(get(key)!=null)key--;key}
        val request=work(id)
        val title=safeFileName(item.title.substringBefore('?').ifBlank{"Video"}).take(42)+(item.height?.let{" "+it+"p"}?:"")
        PlayerFiles.pending[id]=item.url
        put(id,JSONObject().put("player",true).put("title",title).put("mime","video/mp4")
            .put("location",AppSettings(context).destination()).put("work",request.id.toString()).put("status",DownloadManager.STATUS_PENDING))
        WorkManager.getInstance(context).enqueue(request)
        return id
    }
    private fun work(id:Long)=OneTimeWorkRequestBuilder<StreamWorker>()
            .setInputData(workDataOf("id" to id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(
                if(AppSettings(context).wifiOnly)NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .build()

    fun recover(id:Long,restart:Boolean)=synchronized(lock){
        val job=get(id)?:error("Download no longer exists")
        check(job.optInt("status")==DownloadManager.STATUS_FAILED){"Download is no longer failed"}
        val link=job.optString("url").ifBlank{LiveTransfers.links[id]?.link.orEmpty()}
        check(validatedUrl(link)!=null){"Reopen the source page to obtain a fresh download link"}
        val request=work(id)
        if(restart){
            job.optString("output").takeIf{it.isNotBlank()}?.let{removeOutput(context,Uri.parse(it))}
            listOf("output","identity","next","validator","bytes","total").forEach{job.remove(it)}
            if(job.optBoolean("player"))PlayerFiles.pending[id]=link
        }else check(job.has("output") && job.optLong("bytes")>0){"No saved partial file"}
        job.put("recover",true).put("pause",false).put("work",request.id.toString())
            .put("status",DownloadManager.STATUS_PENDING).put("detail","Queued")
        check(put(id,job))
        try { WorkManager.getInstance(context).enqueue(request).result.get() }
        catch(e:Exception){update(id){it.put("status",DownloadManager.STATUS_FAILED).put("detail","Could not queue transfer")};throw e}
        Unit
    }

    fun pause(id:Long)=update(id){j->
        if(j.optInt("status")==DownloadManager.STATUS_RUNNING){
            if(j.optBoolean("file") || j.optBoolean("player")){
                LiveTransfers.hold(id)
                j.put("status",DownloadManager.STATUS_PAUSED).put("detail","Paused")
            }else j.put("pause",true).put("detail","Pausing after current segments")
        }
    }
    fun resume(id:Long)=synchronized(lock){
        val j=get(id)?:error("Transfer no longer exists")
        check(j.optInt("status")==DownloadManager.STATUS_PAUSED){"Transfer is not paused"}
        if(j.optBoolean("file") || j.optBoolean("player")){
            put(id,j.put("status",DownloadManager.STATUS_RUNNING).put("detail","Downloading"))
            LiveTransfers.release(id)
            return@synchronized Unit
        }
        val request=work(id)
        put(id,j.put("pause",false).put("detail","Queued").put("work",request.id.toString()).put("status",DownloadManager.STATUS_PENDING))
        WorkManager.getInstance(context).enqueue(request)
        Unit
    }
    fun remove(id:Long) {
        LiveTransfers.links.remove(id)
        Attachments.close(id)
        PlayerFiles.pending.remove(id)
        val record=get(id)?:return
        if(record.optInt("status")==DownloadManager.STATUS_SUCCESSFUL){
            record.optString("output").takeIf{it.isNotBlank()}?.let{removeOutput(context,Uri.parse(it))}
            record.remove("output")
        }
        synchronized(lock){prefs.edit().remove(id.toString()).commit()}
        LiveTransfers.release(id)
        record.optString("work").takeIf{it.isNotBlank()}?.let{WorkManager.getInstance(context).cancelWorkById(UUID.fromString(it))}
        record.optString("output").takeIf{it.isNotBlank()}?.let{runCatching{removeOutput(context,Uri.parse(it))}}
    }
    fun open(id:Long) {
        val j=get(id)?:error("Stream file unavailable")
        val uri=j.optString("output").takeIf{it.isNotBlank()}?.let(Uri::parse)?:error("Stream file unavailable")
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,j.optString("mime","video/mp2t")).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}

internal data class ClearPlaylist(val segments:List<String>,val init:String?)
internal fun parseClearVodHls(text:String,base:String):ClearPlaylist {
    val lines=text.lineSequence().map{it.trim()}.filter{it.isNotEmpty()}.toList()
    require(lines.firstOrNull()=="#EXTM3U"){"Not an HLS playlist"}
    require(lines.any{it=="#EXT-X-ENDLIST"}){"Live streams cannot be saved as a completed video"}
    require(lines.none{it.startsWith("#EXT-X-STREAM-INF")||it.startsWith("#EXT-X-MEDIA:")}){"Select a single muxed video quality"}
    require(lines.none{(it.startsWith("#EXT-X-KEY:")||it.startsWith("#EXT-X-SESSION-KEY:"))&&!it.contains("METHOD=NONE")}){"Encrypted stream not supported"}
    require(lines.none{it.startsWith("#EXT-X-BYTERANGE")||it.startsWith("#EXT-X-DISCONTINUITY")||it.startsWith("#EXT-X-GAP")}){"This playlist requires a more advanced muxer"}
    require(lines.any{it.startsWith("#EXTINF:")}){"No media segments"}
    fun resolve(value:String)=resolveMediaRedirect(base,value)?:error("Invalid media URL")
    val maps=lines.filter{it.startsWith("#EXT-X-MAP:")}
    require(maps.distinct().size<=1&&maps.none{it.contains("BYTERANGE")}){"Multiple initialization sections are unsupported"}
    val init=maps.firstOrNull()?.let{Regex("URI=\"([^\"]+)\"").find(it)?.groupValues?.get(1)?.let(::resolve)?:error("Invalid initialization section")}
    val segments=lines.filterNot{it.startsWith("#")}.map(::resolve)
    require(segments.size==lines.count{it.startsWith("#EXTINF:")}){"Missing media segment"}
    require(segments.isNotEmpty()&&segments.size<=30000){"Invalid segment count"}
    return ClearPlaylist(segments,init)
}

// Fetch a bounded batch in parallel. awaitAll preserves the playlist order.
internal suspend fun <T> orderedBatch(items:List<String>,fetch:suspend (String)->T):List<T> = coroutineScope {
    require(items.size<=3)
    items.map{link->async(Dispatchers.IO){fetch(link)}}.awaitAll()
}

internal fun playlistIdentity(links:List<String>):String =
    MessageDigest.getInstance("SHA-256").digest(links.joinToString("\n").toByteArray())
        .joinToString(""){"%02x".format(it)}

internal fun resumeIndex(samePlaylist:Boolean,index:Int,count:Int,recorded:Long,actual:Long):Int =
    if(samePlaylist && index in 1 until count && actual>0 && recorded==actual)index else 0

class StreamWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    private val workerParamsId=params.id
    private val store=StreamStore(context)
    private val id=inputData.getLong("id",0)
    private val requestContext by lazy { val j=store.get(id);MediaRequestContext(j?.optString("referer")?.takeIf{it.isNotBlank()},j?.optString("userAgent")?.takeIf{it.isNotBlank()}) }
    private fun connection(url:String,offset:Long=0,key:String=""):HttpURLConnection {
        var current=validatedUrl(url)?:error("Invalid URL")
        repeat(5){
            val c=URL(current).openConnection() as HttpURLConnection
            c.instanceFollowRedirects=false;c.connectTimeout=15000;c.readTimeout=20000
            requestContext.headers().forEach{(name,value)->c.setRequestProperty(name,value)}
            c.setRequestProperty("Accept-Encoding","identity")
            if(offset>0){
                c.setRequestProperty("Range","bytes=$offset-")
                c.setRequestProperty("If-Range",key)
            }
            val code=try{c.responseCode}catch(e:Exception){c.disconnect();throw e}
            if(code in 300..399){
                val next=c.getHeaderField("Location");c.disconnect()
                current=resolveMediaRedirect(current,next)?:error("Invalid redirect")
            } else {
                if(code !in 200..299){c.disconnect();throw MediaHttpException(code)}
                return c
            }
        }
        error("Too many redirects")
    }
    private fun manifest(url:String):Pair<String,String>{
        val c=connection(url)
        try{val data=c.inputStream.use{input->
            val out=java.io.ByteArrayOutputStream();val buf=ByteArray(8192)
            while(true){val n=input.read(buf);if(n<0)break;require(out.size()+n<=2*1024*1024){"Playlist too large"};out.write(buf,0,n)}
            out.toString("UTF-8")
        };return data to c.url.toString()}finally{c.disconnect()}
    }
    private suspend fun fetchSegment(link:String,folder:File,ts:Boolean):File {
        val file=File.createTempFile("chunk-", ".part",folder)
        val c=connection(link)
        try{
            val type=c.contentType.orEmpty().lowercase()
            require(!type.startsWith("text/html") && !type.contains("json") && (!type.startsWith("text/") || ts)){"Invalid segment response"}
            c.inputStream.use{input->file.outputStream().use{out->
                val buf=ByteArray(64*1024)
                while(true){
                    coroutineContext.ensureActive()
                    val n=input.read(buf)
                    if(n<0)break
                    if(n==0)continue
                    if(ts && out.channel.position()==0L)require((buf[0].toInt() and 255)==0x47){"Invalid MPEG-TS segment"}
                    out.write(buf,0,n)
                }
            }}
            require(file.length()>0 && (c.contentLengthLong<0 || file.length()==c.contentLengthLong)){"Incomplete video segment"}
            return file
        }finally{c.disconnect()}
    }
    private fun foreground(title:String):ForegroundInfo {
        val manager=applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("stream_downloads","Video downloads",NotificationManager.IMPORTANCE_LOW))
        val note=NotificationCompat.Builder(applicationContext,"stream_downloads").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title).setContentText("Downloading").setOngoing(true).setProgress(0,0,true).build()
        return if(Build.VERSION.SDK_INT>=29)ForegroundInfo(id.hashCode(),note,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)else ForegroundInfo(id.hashCode(),note)
    }
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        val record=store.get(id)?:return@withContext Result.failure()
        if(record.optInt("status")==DownloadManager.STATUS_SUCCESSFUL)return@withContext Result.success()
        if(record.optString("work")!=workerParamsId.toString() || (record.optInt("status")==DownloadManager.STATUS_PAUSED && !record.optBoolean("file") && !record.optBoolean("player")))return@withContext Result.success()
        val recovering=record.optBoolean("recover")
        val resolver=applicationContext.contentResolver
        var output:Uri?=record.optString("output").takeIf{it.isNotBlank()}?.let(Uri::parse)
        val folder=File(applicationContext.cacheDir,"stream-"+workerParamsId)
        try {
            setForeground(foreground(record.optString("title")))
            if(record.optBoolean("attachment") && !recovering && output==null){
                output?.let{runCatching{removeOutput(applicationContext,it)}}
                output=null
                Attachments.write(applicationContext,store,id,record)
                return@withContext Result.success()
            }
            if(record.optBoolean("file") || (record.optBoolean("player") && output!=null)){
                val old=output
                val key=record.optString("validator")
                val offset=if(old==null)0L else resolver.openFileDescriptor(old,"r")?.use{it.statSize}?:-1L
                if(old!=null)check(offset>0 && key.isNotBlank()){"Cannot validate partial file. Choose Restart."}
                val link=record.optString("url").ifBlank{LiveTransfers.links[id]?.link?:error("Link expired. Reopen source page.")}
                check(validatedUrl(link)!=null){"Original link unavailable"}
                val c=connection(link,offset,key)
                try{
                    val tag=if(c.contentEncoding.isNullOrBlank() || c.contentEncoding.equals("identity",true))
                        validator(c.getHeaderField("ETag"),c.getHeaderField("Last-Modified")) else null
                    val total=if(offset>0){
                        check(c.contentEncoding.isNullOrBlank() || c.contentEncoding.equals("identity",true))
                        remainingTotal(c.responseCode,c.getHeaderField("Content-Range"),offset,record.optLong("total"),key,tag,c.contentLengthLong)
                            ?:error("Server cannot resume this file. Choose Restart.")
                    }else{
                        require(c.responseCode==200||fullFileRange(c.getHeaderField("Content-Range"))!=null){"Partial file received"}
                        c.contentLengthLong
                    }
                    val mime=c.contentType?.substringBefore(';')?:record.getString("mime")
                    if(record.getString("mime").substringBefore('/') in listOf("video","audio","image")){
                        check(!mime.startsWith("text/",true)&&!mime.contains("json",true)){"Expected media, received a web page"}
                    }
                    check(!mime.startsWith("text/html",true)||record.optString("mime").startsWith("text/html")){"Server returned a webpage"}
                    val dest=old?:createOutput(applicationContext,record.getString("location"),record.getString("title"),mime)
                    output=dest
                    store.update(id){it.put("output",dest.toString()).put("status",DownloadManager.STATUS_RUNNING).put("mime",mime).put("detail","Downloading").put("validator",tag?:key).put("total",total).put("bytes",offset)}
                    var bytes=offset
                    var last=0L
                    c.inputStream.use{input->
                        val stream=if(old==null)checkNotNull(resolver.openOutputStream(dest,"wt")) else {
                            val fd=checkNotNull(resolver.openFileDescriptor(dest,"rw"))
                            android.os.ParcelFileDescriptor.AutoCloseOutputStream(fd).also{ out->
                                try{check(out.channel.size()==offset);out.channel.position(offset)}
                                catch(e:Exception){out.close();throw e}
                            }
                        }
                        stream.use{out->
                        val buf=ByteArray(65536)
                        while(true){
                            coroutineContext.ensureActive()
                            LiveTransfers.beforeRead(id)
                            val n=input.read(buf)
                            if(n<0)break
                            out.write(buf,0,n);bytes+=n
                            val now=android.os.SystemClock.elapsedRealtime()
                            if(now-last>800){last=now;store.update(id){it.put("bytes",bytes)}}
                        }
                    }}
                    check(bytes>0&&(total<0||total==bytes)){"Incomplete download"}
                    coroutineContext.ensureActive()
                    finishOutput(applicationContext,dest)
                    store.update(id){it.put("status",DownloadManager.STATUS_SUCCESSFUL).put("bytes",bytes).put("total",bytes).put("detail","")}
                    return@withContext Result.success()
                }finally{c.disconnect()}
            }
            if(record.optBoolean("player")){
                output?.let{runCatching{removeOutput(applicationContext,it)}}
                output=null
                PlayerFiles.save(applicationContext,store,id,record)
                PlayerFiles.pending.remove(id)
                return@withContext Result.success()
            }
            store.update(id){it.put("status",DownloadManager.STATUS_RUNNING).put("detail","Reading playlist")}
            var raw=manifest(record.getString("url"))
            val master=parseHls(raw.first,raw.second)?:error("Invalid HLS playlist")
            require(!master.isProtected){"Encrypted stream not supported"}
            if(master.variants.isNotEmpty()){
                require(!master.requiresMuxer){"Separate audio tracks require a muxer"}
                val variant=master.variants.maxByOrNull{it.bandwidth?:0}?.url?:error("No playable quality")
                raw=manifest(variant)
            }
            val playlist=parseClearVodHls(raw.first,raw.second)
            val mime=if(playlist.init!=null)"video/mp4"else "video/mp2t"
            val extension=if(playlist.init!=null)".mp4"else ".ts"
            val links=listOfNotNull(playlist.init)+playlist.segments
            val identity=playlistIdentity(links)
            val size=output?.let{uri->runCatching{resolver.openFileDescriptor(uri,"r")?.use{it.statSize}}.getOrNull()}?:-1L
            var index=resumeIndex(identity==record.optString("identity"),record.optInt("next"),links.size,record.optLong("bytes"),size)
            if(recovering && output!=null && index==0)error("Playlist or file changed. Choose Restart.")
            if(index==0){
                output?.let{runCatching{removeOutput(applicationContext,it)}}
                output=null
            }
            folder.deleteRecursively()
            check(folder.mkdirs()){"Cannot create segment cache"}
            val filename=record.optString("title")+"-"+(-id).toString().takeLast(6)+extension
            val location=record.optString("location","External storage")
            val dest=output?:createOutput(applicationContext,location,filename,mime)
            output=dest
            var bytes=if(index==0)0L else size
            store.update(id){it.put("output",dest.toString()).put("mime",mime).put("identity",identity).put("bytes",bytes).put("next",index)}
            while(index<links.size){
                coroutineContext.ensureActive()
                val batch=orderedBatch(links.subList(index,minOf(index+3,links.size))){link->
                    fetchSegment(link,folder,playlist.init==null)
                }
                checkNotNull(resolver.openOutputStream(dest,if(index==0)"wt" else "wa")).use{out->
                    for(chunk in batch){
                        coroutineContext.ensureActive()
                        chunk.inputStream().use{bytes+=it.copyTo(out,64*1024)}
                        chunk.delete()
                    }
                }
                index+=batch.size
                var paused=false
                store.update(id){j->
                    j.put("next",index).put("bytes",bytes).put("detail","Segment $index / ${links.size}")
                    if(index<links.size && j.optBoolean("pause")){
                        j.put("status",DownloadManager.STATUS_PAUSED).put("detail","Paused").put("pause",false)
                        paused=true
                    }
                }
                if(paused)return@withContext Result.success()
            }
            coroutineContext.ensureActive()
            require(bytes>0){"Empty stream"}
            finishOutput(applicationContext,dest)
            store.update(id){it.put("status",DownloadManager.STATUS_SUCCESSFUL).put("bytes",bytes).put("total",bytes).put("detail","")}
            Result.success()
        }catch(e:Exception){
            if(e is CancellationException && store.get(id)!=null)throw e
            val latest=store.get(id)
            val partial=latest?.optString("output")?.takeIf{it.isNotBlank()}?.let(Uri::parse)?:output
            val actual=partial?.let{uri->runCatching{resolver.openFileDescriptor(uri,"r")?.use{it.statSize}}.getOrNull()}?:-1L
            val keep=latest!=null && actual>0 && ((latest.optInt("next")>0 && latest.optLong("bytes")==actual) ||
                (latest.optString("validator").isNotBlank() && (latest.optLong("total")<=0 || actual<latest.optLong("total"))))
            if(!keep)partial?.let{runCatching{removeOutput(applicationContext,it)}}
            if(e is CancellationException)throw e
            PlayerFiles.pending.remove(id)
            store.update(id){
                if(keep)it.put("bytes",actual) else {it.remove("output");it.put("bytes",0)}
                it.put("status",DownloadManager.STATUS_FAILED).put("detail",if(record.optBoolean("attachment") && !recovering)when(e){
                is SecurityException->"Folder permission lost. Choose the folder again."
                is java.io.IOException->"Transfer interrupted. Check storage and connection."
                else->e.message?.take(140)?:"File transfer failed"
            } else if(e is MediaHttpException)mediaHttpFailure(e.code) else if(record.optBoolean("player")&&e !is IllegalStateException&&e !is IllegalArgumentException)"Video transfer interrupted" else e.message?.take(180)?:"Stream download failed")}
            Result.failure()
        }finally{LiveTransfers.release(id);if(record.optBoolean("attachment"))Attachments.close(id);folder.deleteRecursively()}
    }
}

