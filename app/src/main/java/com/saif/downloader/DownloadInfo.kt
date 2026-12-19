package com.saif.downloader

import java.net.URI
import java.util.Locale

enum class MediaKind(val label: String) {
    VIDEO("Video"), AUDIO("Audio"), IMAGE("Image"), DOCUMENT("Document"), OTHER("Other")
}

fun validatedUrl(input: String): String? {
    val trimmed = input.trim()
    return runCatching {
        val uri = URI(trimmed)
        if (uri.scheme?.lowercase(Locale.ROOT) in listOf("http", "https") &&
            !uri.host.isNullOrBlank() && uri.userInfo == null) trimmed else null
    }.getOrNull()
}

fun kindOf(name: String, mime: String?): MediaKind {
    val type = mime.orEmpty().lowercase(Locale.ROOT)
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when {
        type.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "flv", "asf", "wmv", "ogv", "ts") -> MediaKind.VIDEO
        type.startsWith("audio/") || ext in setOf("mp3", "aac", "wav", "m4a", "flac", "ogg") -> MediaKind.AUDIO
        type.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "svg") -> MediaKind.IMAGE
        type.startsWith("text/") || ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "epub") -> MediaKind.DOCUMENT
        else -> MediaKind.OTHER
    }
}

fun safeFileName(input: String): String {
    val name = input.trim().map { c ->
        if (c.isISOControl() || c in "/\\:*?\"<>|") '_' else c
    }.joinToString("").trim('.').take(160)
    return name.ifBlank { "download" }
}
