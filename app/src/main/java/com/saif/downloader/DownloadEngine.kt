package com.saif.downloader

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.URLUtil

data class Transfer(
    val id: Long, val name: String, val url: String, val mime: String?,
    val status: Int, val reason: Int, val bytes: Long, val total: Long, val stream:Boolean=false, val detail:String?=null,
    val canContinue:Boolean=false,val speed:Long=0,val site:String="",val icon:String=""
) {
    val complete get() = status == DownloadManager.STATUS_SUCCESSFUL
    val failed get() = status == DownloadManager.STATUS_FAILED
    val pausedStream get() = id<0 && status==DownloadManager.STATUS_PAUSED
    val active get() = !complete && !failed
    val kind get() = kindOf(name, mime)
    val progress get() = if (total > 0) (bytes.toDouble() / total).toFloat().coerceIn(0f, 1f) else null
    val label get() = detail?.takeIf{it.isNotBlank()} ?: when (status) {
        DownloadManager.STATUS_SUCCESSFUL -> "Completed"
        DownloadManager.STATUS_FAILED -> when (reason) {
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough storage"
            DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "File already exists"
            DownloadManager.ERROR_CANNOT_RESUME -> "Transfer cannot resume; request a new permitted download"
            in 400..599 -> mediaHttpFailure(reason)
            else -> "Failed (code $reason)"
        }
        DownloadManager.STATUS_PAUSED -> "Waiting / paused by system"
        DownloadManager.STATUS_PENDING -> "Queued"
        else -> "Downloading"
    }
}

class DownloadEngine(private val context: Context) {
    private val manager = context.getSystemService(DownloadManager::class.java)
    private val streams=StreamStore(context)
    companion object { private val admission=Any() }
    fun enqueuePlayer(item:MediaLinkResult):Long=synchronized(admission){
        require(item.playerFile&&item.playback&&!item.isProtected&&!item.live&&validatedUrl(item.url)!=null)
        check(PlayerFiles.pending.values.none{it==item.url}){"Already downloading this video"}
        streams.enqueuePlayer(item).also{AppSettings(context).markQueued(it)}
    }
    private val meter=SpeedMeter()
    fun recover(id:Long,restart:Boolean)=streams.recover(id,restart)
    fun pauseStream(id:Long)=streams.pause(id)
    fun resumeStream(id:Long)=synchronized(admission){streams.resume(id)}
    fun enqueueStream(url:String,title:String,request:MediaRequestContext=MediaRequestContext()):Long=synchronized(admission){streams.enqueue(url,title,request).also{AppSettings(context).markQueued(it)}}

    fun enqueue(input: String,contextHeaders:MediaRequestContext=MediaRequestContext(),title:String?=null,mime:String?=null): Long = synchronized(admission) {
        val url = validatedUrl(input) ?: throw IllegalArgumentException("Enter a valid HTTP or HTTPS link")
        if(mediaSuffix(url)=="m3u8")return@synchronized enqueueStream(url,title?:"Video",contextHeaders)
        require(mediaSuffix(url)!="mpd"){"DASH stream download is not supported yet"}
        val originalName = safeFileName(title?.takeIf{it.substringAfterLast('.',"").matches(Regex("[a-zA-Z0-9]{1,8}"))}?:URLUtil.guessFileName(url, null, mime))
        val settings=AppSettings(context)
        streams.enqueueFile(url,originalName,mime,settings.destination(),contextHeaders)
            .also { settings.markQueued(it) }
    }

    fun list(): List<Transfer> {
        val result = mutableListOf<Transfer>()
        manager.query(DownloadManager.Query()).use { cursor ->
            while (cursor.moveToNext()) {
                fun string(column: String) = cursor.getString(cursor.getColumnIndexOrThrow(column))
                fun long(column: String) = cursor.getLong(cursor.getColumnIndexOrThrow(column))
                result += Transfer(
                    long(DownloadManager.COLUMN_ID),
                    string(DownloadManager.COLUMN_TITLE).orEmpty().ifBlank { "Download" },
                    string(DownloadManager.COLUMN_URI).orEmpty(),
                    string(DownloadManager.COLUMN_MEDIA_TYPE),
                    long(DownloadManager.COLUMN_STATUS).toInt(),
                    long(DownloadManager.COLUMN_REASON).toInt(),
                    long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                    long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                )
            }
        }
        val entries=streams.list().sortedBy{it.id}+result.sortedByDescending { it.id }
        val now=android.os.SystemClock.elapsedRealtime()
        meter.retain(entries.filter{it.status==DownloadManager.STATUS_RUNNING}.map{it.id}.toSet())
        return entries.map{if(it.status==DownloadManager.STATUS_RUNNING)it.copy(speed=meter.sample(it.id,it.bytes,now)) else it}
    }

    // v0.19 wrote attachments directly to MediaStore without a transfer record.
    // Only index completed, app-owned rows, never move or overwrite files.
    fun restoreSavedFiles():Int=synchronized(admission){
        val existing=mutableSetOf<Long>()
        val names=mutableSetOf<String>()
        manager.query(DownloadManager.Query().setFilterByStatus(DownloadManager.STATUS_SUCCESSFUL)).use{cursor->
            val local=cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
            val title=cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
            while(cursor.moveToNext()){
                if(local>=0)cursor.getString(local)?.let{Uri.parse(it).lastPathSegment?.let{file->names.add(file)}}
                if(title>=0)cursor.getString(title)?.let{names.add(it)}
            }
        }
        streams.list().forEach{entry->
            val uri=streams.get(entry.id)?.optString("output")?.takeIf{it.isNotEmpty()}?.let(Uri::parse)
            if(uri?.authority=="media")uri.lastPathSegment?.toLongOrNull()?.let{existing.add(it)}
        }
        val collection=android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val columns=arrayOf("_id","_display_name","mime_type","_size","owner_package_name","relative_path","is_pending")
        val path=Environment.DIRECTORY_DOWNLOADS+"/Velox/"
        var found=0
        val cursor=context.contentResolver.query(collection,columns,"relative_path = ? AND is_pending = 0",arrayOf(path),null)
            ?:error("Cannot read downloads")
        cursor.use{
            while(it.moveToNext()){
                val mediaId=it.getLong(0)
                val name=it.getString(1)?:continue
                val size=it.getLong(3)
                if(it.getString(4)!=context.packageName||it.getString(5)!=path||it.getInt(6)!=0||size<=0L)continue
                if(mediaId in existing||name in names)continue
                val uri=android.content.ContentUris.withAppendedId(collection,mediaId)
                val key=Long.MIN_VALUE/2+mediaId
                if(streams.get(key)!=null)continue
                val row=org.json.JSONObject().put("title",name).put("file",true).put("output",uri.toString())
                    .put("status",DownloadManager.STATUS_SUCCESSFUL).put("mime",it.getString(2)?:"application/octet-stream")
                    .put("bytes",size).put("total",size).put("detail","Saved · Downloads/Velox")
                if(streams.put(key,row))found++
            }
        }
        found
    }

    fun rename(entry:Transfer, name:String) {
        require(entry.complete && entry.id < 0)
        val next=name.trim()
        require(next.isNotEmpty() && next !in listOf(".","..") && next.none { it=='/' || it=='\\' || it.isISOControl() }) { "Invalid file name" }
        val uri=checkNotNull(localUri(entry.id))
        val resolver=context.contentResolver
        val column=android.provider.OpenableColumns.DISPLAY_NAME
        fun actual(u:Uri)=resolver.query(u,arrayOf(column),null,null,null)?.use { if(it.moveToFirst()) it.getString(0) else null }
        val old=checkNotNull(actual(uri))
        val ext=old.substringAfterLast('.', "")
        val target=if(ext.isEmpty() || next.endsWith("."+ext,true)) next else "$next.$ext"
        require(target.toByteArray().size<=240) { "File name too long" }
        if(target==old)return
        val updated=when {
            android.provider.DocumentsContract.isDocumentUri(context,uri) ->
                checkNotNull(android.provider.DocumentsContract.renameDocument(resolver,uri,target))
            uri.authority==android.provider.MediaStore.AUTHORITY -> {
                check(resolver.update(uri,android.content.ContentValues().apply { put(column,target) },null,null)>0)
                uri
            }
            uri.authority==context.packageName+".files" -> {
                val folder=checkNotNull(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS))
                val file=java.io.File(folder,old)
                val to=java.io.File(folder,target)
                fun share(f:java.io.File)=androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".files",f)
                check(share(file)==uri && !to.exists() && file.renameTo(to)) { "Name in use or file unavailable" }
                share(to)
            }
            else -> error("Rename unavailable for this folder")
        }
        val saved=runCatching { actual(updated) }.getOrNull() ?: target
        streams.update(entry.id){it.put("title",saved).put("output",updated.toString())}
    }

    fun remove(id: Long) { if(id<0)streams.remove(id)else manager.remove(id); coverFile(context,id).delete();VideoLibrary.get(context).remove(id) }

    fun localUri(id:Long):Uri?=if(id<0)streams.get(id)?.optString("output")?.takeIf{it.isNotBlank()}?.let(Uri::parse) else manager.getUriForDownloadedFile(id)

    fun open(id: Long) {
        if(id<0){streams.open(id);return}
        val uri = manager.getUriForDownloadedFile(id) ?: error("Downloaded file unavailable")
        val mime = manager.getMimeTypeForDownloadedFile(id) ?: "application/octet-stream"
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}
