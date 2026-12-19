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
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** An independent, deliberately bounded downloader for clear, muxed VOD HLS playlists. */
class StreamStore(private val context: Context) {
    private val prefs=context.getSharedPreferences("stream_jobs",Context.MODE_PRIVATE)
    companion object { private val lock=Any() }
    fun get(id:Long):JSONObject?=synchronized(lock){prefs.getString(id.toString(),null)?.let{JSONObject(it)}}
    fun put(id:Long,record:JSONObject)=synchronized(lock){prefs.edit().putString(id.toString(),record.toString()).commit()}
    fun update(id:Long,block:(JSONObject)->Unit)=synchronized(lock){
        val record=get(id)?:return@synchronized
        block(record);put(id,record)
    }
    fun list():List<Transfer> = synchronized(lock) {
        prefs.all.keys.mapNotNull{key->
            val id=key.toLongOrNull()?:return@mapNotNull null
            val j=get(id)?:return@mapNotNull null
            Transfer(id,j.optString("title"),j.optString("url"),j.optString("mime","video/mp2t"),j.optInt("status",DownloadManager.STATUS_PENDING),
                0,j.optLong("bytes"),j.optLong("total",-1),true,j.optString("detail").takeIf{it.isNotBlank()})
        }
    }
    fun enqueue(url:String,title:String,headers:MediaRequestContext=MediaRequestContext()):Long {
        require(validatedUrl(url)!=null){"Invalid stream URL"}
        val id=synchronized(lock){var id=-System.currentTimeMillis();while(get(id)!=null)id--;id}
        val request=OneTimeWorkRequestBuilder<StreamWorker>()
            .setInputData(workDataOf("id" to id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(
                if(AppSettings(context).wifiOnly)NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .build()
        put(id,JSONObject().put("url",url).put("title",safeFileName(title.ifBlank{"Video"}))
            .put("location",AppSettings(context).location("Video")).put("referer",headers.referer).put("userAgent",headers.userAgent).put("work",request.id.toString()).put("status",DownloadManager.STATUS_PENDING))
        WorkManager.getInstance(context).enqueue(request)
        return id
    }
    fun remove(id:Long) {
        val record=get(id)?:return
        synchronized(lock){prefs.edit().remove(id.toString()).commit()}
        record.optString("work").takeIf{it.isNotBlank()}?.let{WorkManager.getInstance(context).cancelWorkById(UUID.fromString(it))}
        record.optString("output").takeIf{it.isNotBlank()}?.let{runCatching{context.contentResolver.delete(Uri.parse(it),null,null)}}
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
    fun resolve(value:String)=validatedUrl(URI(base).resolve(value).toString())?:error("Invalid media URL")
    val maps=lines.filter{it.startsWith("#EXT-X-MAP:")}
    require(maps.distinct().size<=1&&maps.none{it.contains("BYTERANGE")}){"Multiple initialization sections are unsupported"}
    val init=maps.firstOrNull()?.let{Regex("URI=\"([^\"]+)\"").find(it)?.groupValues?.get(1)?.let(::resolve)?:error("Invalid initialization section")}
    val segments=lines.filterNot{it.startsWith("#")}.map(::resolve)
    require(segments.isNotEmpty()&&segments.size<=30000){"Invalid segment count"}
    return ClearPlaylist(segments,init)
}

class StreamWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    private val store=StreamStore(context)
    private val id=inputData.getLong("id",0)
    private val requestContext by lazy { val j=store.get(id);MediaRequestContext(j?.optString("referer")?.takeIf{it.isNotBlank()},j?.optString("userAgent")?.takeIf{it.isNotBlank()}) }
    private fun connection(url:String):HttpURLConnection {
        var current=validatedUrl(url)?:error("Invalid URL")
        repeat(5){
            val c=URL(current).openConnection() as HttpURLConnection
            c.instanceFollowRedirects=false;c.connectTimeout=15000;c.readTimeout=20000
            requestContext.headers().forEach{(name,value)->c.setRequestProperty(name,value)}
            val code=try{c.responseCode}catch(e:Exception){c.disconnect();throw e}
            if(code in 300..399){
                val next=c.getHeaderField("Location");c.disconnect()
                current=next?.let{validatedUrl(URI(current).resolve(it).toString())}?:error("Invalid redirect")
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
    private fun foreground(title:String):ForegroundInfo {
        val manager=applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("stream_downloads","Video downloads",NotificationManager.IMPORTANCE_LOW))
        val note=NotificationCompat.Builder(applicationContext,"stream_downloads").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title).setContentText("Downloading video segments").setOngoing(true).setProgress(0,0,true).build()
        return if(Build.VERSION.SDK_INT>=29)ForegroundInfo(id.hashCode(),note,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)else ForegroundInfo(id.hashCode(),note)
    }
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        val record=store.get(id)?:return@withContext Result.failure()
        if(record.optInt("status")==DownloadManager.STATUS_SUCCESSFUL)return@withContext Result.success()
        record.optString("output").takeIf{it.isNotBlank()}?.let{runCatching{applicationContext.contentResolver.delete(Uri.parse(it),null,null)}}
        var output:Uri?=null
        try {
            setForeground(foreground(record.optString("title")))
            store.update(id){it.put("status",DownloadManager.STATUS_RUNNING).put("detail","Reading playlist")}
            var raw=manifest(record.getString("url"))
            val master=parseHls(raw.first,raw.second)?:error("Invalid HLS playlist")
            require(!master.isProtected){"Encrypted stream not supported"}
            if(master.variants.isNotEmpty()){
                require(!raw.first.contains("TYPE=AUDIO")){"Separate audio tracks require a muxer"}
                val variant=master.variants.maxByOrNull{it.bandwidth?:0}?.url?:error("No playable quality")
                raw=manifest(variant)
            }
            val playlist=parseClearVodHls(raw.first,raw.second)
            val mime=if(playlist.init!=null)"video/mp4"else "video/mp2t"
            val extension=if(playlist.init!=null)".mp4"else ".ts"
            val resolver=applicationContext.contentResolver
            val filename=record.optString("title")+"-"+(-id).toString().takeLast(6)+extension
            val location=record.optString("location","External storage")
            val dest=if(location=="In-app"){
                val folder=applicationContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES)?:error("App storage unavailable")
                androidx.core.content.FileProvider.getUriForFile(applicationContext,applicationContext.packageName+".files",java.io.File(folder,filename))
            }else{
                val media=location=="Media library"
                resolver.insert(if(media)MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply{
                    put(MediaStore.MediaColumns.DISPLAY_NAME,filename)
                    put(MediaStore.MediaColumns.MIME_TYPE,mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH,if(media)Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_DOWNLOADS+"/Android Downloader")
                    put(MediaStore.MediaColumns.IS_PENDING,1)
                })?:error("Cannot create download file")
            }
            output=dest
            store.update(id){it.put("output",dest.toString()).put("mime",mime)}
            var bytes=0L
            val links=listOfNotNull(playlist.init)+playlist.segments
            resolver.openOutputStream(dest,"w")!!.use { out->
                links.forEachIndexed{index,link->
                    coroutineContext.ensureActive()
                    val c=connection(link)
                    try{
                        require(!c.contentType.orEmpty().startsWith("text/html")){"Server returned a webpage instead of video"}
                        c.inputStream.use{input->
                            val buf=ByteArray(64*1024)
                            var first=true
                            while(true){coroutineContext.ensureActive();val n=input.read(buf);if(n<0)break
                                if(first&&playlist.init==null){require((buf[0].toInt() and 255)==0x47){"Only MPEG-TS segments are supported without an initialization map"};first=false}
                                out.write(buf,0,n);bytes+=n}
                        }
                    }finally{c.disconnect()}
                    store.update(id){it.put("bytes",bytes).put("detail","Segment ${index+1} / ${links.size}")}
                }
            }
            coroutineContext.ensureActive()
            require(bytes>0){"Empty stream"}
            if(location!="In-app")resolver.update(dest,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)
            store.update(id){it.put("status",DownloadManager.STATUS_SUCCESSFUL).put("bytes",bytes).put("total",bytes).put("detail","")}
            Result.success()
        }catch(e:Exception){
            output?.let{runCatching{applicationContext.contentResolver.delete(it,null,null)}}
            if(e is CancellationException)throw e
            store.update(id){it.put("status",DownloadManager.STATUS_FAILED).put("detail",if(e is MediaHttpException)mediaHttpFailure(e.code) else e.message?.take(180)?:"Stream download failed").remove("output")}
            Result.failure()
        }
    }
}
