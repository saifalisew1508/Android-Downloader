package com.saif.downloader

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.URLUtil

data class Transfer(
    val id: Long, val name: String, val url: String, val mime: String?,
    val status: Int, val reason: Int, val bytes: Long, val total: Long, val stream:Boolean=false, val detail:String?=null
) {
    val complete get() = status == DownloadManager.STATUS_SUCCESSFUL
    val failed get() = status == DownloadManager.STATUS_FAILED
    val pausedStream get() = stream && status==DownloadManager.STATUS_PAUSED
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
    private fun checkCapacity(){check(list().count{it.active&&!it.pausedStream}<AppSettings(context).maxDownloads){"Download limit reached. Wait for a transfer to finish."}}
    fun enqueuePlayer(item:MediaLinkResult):Long=synchronized(admission){
        require(item.playerFile&&item.playback&&!item.isProtected&&!item.live&&validatedUrl(item.url)!=null)
        check(PlayerFiles.pending.values.none{it==item.url}){"Already downloading this video"}
        checkCapacity()
        streams.enqueuePlayer(item).also{AppSettings(context).markQueued(it)}
    }
    fun pauseStream(id:Long)=streams.pause(id)
    fun resumeStream(id:Long)=synchronized(admission){checkCapacity();streams.resume(id)}
    fun enqueueStream(url:String,title:String,request:MediaRequestContext=MediaRequestContext()):Long=synchronized(admission){checkCapacity();streams.enqueue(url,title,request).also{AppSettings(context).markQueued(it)}}

    fun enqueue(input: String,contextHeaders:MediaRequestContext=MediaRequestContext(),title:String?=null,mime:String?=null): Long = synchronized(admission) {
        val url = validatedUrl(input) ?: throw IllegalArgumentException("Enter a valid HTTP or HTTPS link")
        if(mediaSuffix(url)=="m3u8")return@synchronized enqueueStream(url,title?:"Video",contextHeaders)
        require(mediaSuffix(url)!="mpd"){"DASH stream download is not supported yet"}
        checkCapacity()
        val originalName = safeFileName(URLUtil.guessFileName(url, null, mime))
        val suffix = java.util.UUID.randomUUID().toString().take(8)
        val dot = originalName.lastIndexOf('.')
        val filename = if (dot > 0) originalName.substring(0, dot) + "-" + suffix + originalName.substring(dot)
            else "$originalName-$suffix"
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(title?.takeIf{it.isNotBlank()}?.take(160)?:originalName)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(!AppSettings(context).wifiOnly)
            .setAllowedOverRoaming(false)
        val kind=kindOf(originalName,mime).label
        val location=AppSettings(context).location(kind)
        val directory=when(kind){"Video"->Environment.DIRECTORY_MOVIES;"Image"->Environment.DIRECTORY_PICTURES;"Audio"->Environment.DIRECTORY_MUSIC;else->Environment.DIRECTORY_DOWNLOADS}
        when(location){
            "In-app"->request.setDestinationInExternalFilesDir(context,directory,filename)
            "Media library"->request.setDestinationInExternalPublicDir(directory,filename)
            else->request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,"Velox/"+filename)
        }
        contextHeaders.headers().forEach{(name,value)->request.addRequestHeader(name,value)}
        if(mime?.startsWith("video/")==true||mime?.startsWith("audio/")==true||mime?.startsWith("image/")==true)request.setMimeType(mime)
        if (AppSettings(context).wifiOnly) request.setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI)
        manager.enqueue(request).also{AppSettings(context).markQueued(it)}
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
        return streams.list().sortedBy{it.id}+result.sortedByDescending { it.id }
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
