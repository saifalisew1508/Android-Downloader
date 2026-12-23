package com.saif.downloader

import kotlin.math.abs

// Direct players commonly label portrait encodes by their vertical resolution.
// A source label is authoritative only when it describes this particular URL.
internal fun MediaLinkResult.fileQuality():Int? =
    sourceQuality?.takeIf{it in 1..16384} ?: normalizedHeight(height?.takeIf{it>0})

internal fun MediaLinkResult.fileVariant():MediaVariant {
    val label=if(kind=="Video")fileQuality()?.let{"${it}p"} else null
    val resolution=if(width!=null&&height!=null)"$width × $height" else null
    val rate=duration?.takeIf{it>0}?.let{seconds->bytes?.let{(it*8.0/seconds).toLong()}}
    return MediaVariant(label?:displayMediaFormat(this),rate,url,resolution)
}

internal data class FileCard(val primary:MediaLinkResult,val choices:List<MediaLinkResult>)

private fun MediaLinkResult.sameRecording(other:MediaLinkResult):Boolean {
    if(playerGroup==null || playerGroup!=other.playerGroup || !playerFile || !other.playerFile)return false
    if(duration==null || other.duration==null || abs(duration-other.duration)>.35)return false
    if(width==null||height==null||other.width==null||other.height==null||height<=0||other.height<=0)return false
    if(abs(width.toDouble()/height-other.width.toDouble()/other.height)>.012)return false
    return url!=other.url && fileQuality()!=other.fileQuality()
}

// Only collapse quality switches of the active player. Duration or title alone is ambiguous.
internal fun fileCards(rows:List<MediaLinkResult>,current:String?):List<FileCard>{
    val active=rows.firstOrNull{it.url==current&&it.playerFile}
    val matches=if(active==null)emptyList() else rows.filter{active.sameRecording(it)}.distinctBy{it.fileQuality()}
    if(active==null||matches.isEmpty())return rows.map{FileCard(it,emptyList())}
    val choices=(matches+active).sortedByDescending{it.fileQuality()}
    val frame=active.thumbnailFrame?:matches.firstNotNullOfOrNull{it.thumbnailFrame}
    val poster=active.thumbnail?:matches.firstNotNullOfOrNull{it.thumbnail}
    return rows.filterNot{it in matches}.map{
        if(it===active)FileCard(it.copy(thumbnailFrame=frame,thumbnail=poster),choices)else FileCard(it,emptyList())
    }
}
