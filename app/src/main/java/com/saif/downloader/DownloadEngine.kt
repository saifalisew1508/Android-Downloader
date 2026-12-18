package com.saif.downloader

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.URLUtil

data class Transfer(
    val id: Long, val name: String, val url: String, val mime: String?,
    val status: Int, val reason: Int, val bytes: Long, val total: Long
) {
    val complete get() = status == DownloadManager.STATUS_SUCCESSFUL
    val failed get() = status == DownloadManager.STATUS_FAILED
    val active get() = !complete && !failed
    val kind get() = kindOf(name, mime)
    val progress get() = if (total > 0) (bytes.toDouble() / total).toFloat().coerceIn(0f, 1f) else null
    val label get() = when (status) {
        DownloadManager.STATUS_SUCCESSFUL -> "Completed"
        DownloadManager.STATUS_FAILED -> when (reason) {
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough storage"
            DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "File already exists"
            else -> "Failed (code $reason)"
        }
        DownloadManager.STATUS_PAUSED -> "Waiting / paused by system"
        DownloadManager.STATUS_PENDING -> "Queued"
        else -> "Downloading"
    }
}

class DownloadEngine(private val context: Context) {
    private val manager = context.getSystemService(DownloadManager::class.java)

    fun enqueue(input: String): Long {
        val url = validatedUrl(input) ?: throw IllegalArgumentException("Enter a valid HTTP or HTTPS link")
        val originalName = safeFileName(URLUtil.guessFileName(url, null, null))
        val suffix = java.util.UUID.randomUUID().toString().take(8)
        val dot = originalName.lastIndexOf('.')
        val filename = if (dot > 0) originalName.substring(0, dot) + "-" + suffix + originalName.substring(dot)
            else "$originalName-$suffix"
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(originalName)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
            .setAllowedOverMetered(!AppSettings(context).wifiOnly)
            .setAllowedOverRoaming(false)
        if (AppSettings(context).wifiOnly) request.setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI)
        return manager.enqueue(request)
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
        return result.sortedByDescending { it.id }
    }

    fun remove(id: Long) { manager.remove(id) }

    fun open(id: Long) {
        val uri = manager.getUriForDownloadedFile(id) ?: error("Downloaded file unavailable")
        val mime = manager.getMimeTypeForDownloadedFile(id) ?: "application/octet-stream"
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}
