package com.saif.downloader

import java.net.URI
import java.time.Duration
import java.util.Locale

data class MediaVariant(val label:String,val bandwidth:Long?,val url:String?=null,val resolution:String?=null,
    val audioUrl:String?=null,val audioMissing:Boolean=false,val dashKey:String?=null)
data class MediaLinkResult(
    val url:String, val kind:String, val title:String="", val thumbnail:String?=null,
    val duration:Double?=null,val width:Int?=null,val height:Int?=null,val bytes:Long?=null,
    val mime:String?=null,val variants:List<MediaVariant> = emptyList(),
    val isProtected:Boolean=false,val live:Boolean=false,val verified:Boolean=false,
    val estimatedBytes:Long?=null,val requiresMuxer:Boolean=false,
    val playerFile:Boolean=false,val thumbnailFrame:String?=null,val playback:Boolean=false,val request:MediaRequestContext=MediaRequestContext(),val finalUrl:String?=null,val failure:String?=null,
    val inferred:Boolean=false,val hintSeconds:Double?=null,val published:Boolean=false,
    val playerGroup:String?=null,val sourceQuality:Int?=null,val backupPoster:String?=null
)

private val mediaExtensions=setOf("mp4","m4v","webm","mkv","mov","avi","3gp","mpeg","mpg","ogv","flv","asf","wmv",
    "mp3","m4a","aac","wav","flac","ogg","opus","m3u8","mpd","jpg","jpeg","png","webp","gif","pdf","zip")
fun mediaSuffix(url:String):String=runCatching {
    URI(url).path.orEmpty().trimEnd('/').substringAfterLast('/').substringAfterLast('.',"").lowercase(Locale.ROOT)
}.getOrDefault("")
fun isMediaUrl(url:String):Boolean=validatedUrl(url)!=null && mediaSuffix(url) in mediaExtensions
fun isVideoRequest(url:String):Boolean=validatedUrl(url)!=null && mediaFormat(url) in listOf("Video","Audio","HLS","DASH")
fun normalizedHeight(height:Int?):Int?=height?.let { h -> listOf(144,240,360,480,540,720,1080,1440,2160,4320).firstOrNull{kotlin.math.abs(it-h)<=2}?:h }
fun mediaFileTitle(url:String):String=runCatching{URI(url).path.trimEnd('/').substringAfterLast('/').take(160)}.getOrDefault("").ifBlank{"Media file"}

data class MediaRequestContext(val referer:String?=null,val userAgent:String?=null,
    val audioTrack:String?=null,val directPair:Boolean=false,val dashKey:String?=null){
    fun headers():Map<String,String> = buildMap {
        referer?.takeIf{validatedUrl(it)!=null && it.none{c->c.isISOControl()}}?.let{put("Referer",it)}
        userAgent?.take(500)?.takeIf{it.none{c->c.isISOControl()}}?.let{put("User-Agent",it)}
    }
}
fun publicOrigin(page:String?):String?=runCatching {
    val uri=URI(page.orEmpty());if(uri.scheme !in listOf("https","http")||uri.host.isNullOrBlank()||uri.userInfo!=null)null
    else URI(uri.scheme,null,uri.host,uri.port,"/",null,null).toString()
}.getOrNull()
fun mediaFormat(url:String,mime:String?=null):String {
    val type=mime.orEmpty().substringBefore(';').lowercase(Locale.ROOT)
    return when {
        mediaSuffix(url)=="m3u8" || type.contains("mpegurl") -> "HLS"
        mediaSuffix(url)=="mpd" || type=="application/dash+xml" -> "DASH"
        mediaSuffix(url) in setOf("mp4","m4v","webm","mkv","mov","avi","3gp","mpeg","mpg","ogv") -> "Video"
        mediaSuffix(url) in setOf("mp3","m4a","aac","wav","flac","ogg","opus") -> "Audio"
        else -> kindOf(runCatching{URI(url).path.orEmpty()}.getOrDefault(url),mime).label
    }
}
fun lengthFromRange(contentRange:String?):Long?=contentRange?.substringAfterLast('/')?.toLongOrNull()?.takeIf{it>0}
// Quoted values can contain commas (CODECS, NAME and signed URIs).
private val attributes = Regex("""(?:^|,)([A-Z0-9-]+)=("[^"]*"|[^,]*)""")
internal fun hlsAttributes(line:String)=attributes.findAll(line.substringAfter(':')).associate {
    it.groupValues[1] to it.groupValues[2].removeSurrounding("\"")
}
internal fun encryptedHls(line:String) =
    (line.startsWith("#EXT-X-KEY:") || line.startsWith("#EXT-X-SESSION-KEY:")) && hlsAttributes(line)["METHOD"]!="NONE"

fun parseHls(text:String,base:String):MediaLinkResult? {
    if(!text.trimStart().startsWith("#EXTM3U"))return null
    val lines=text.lineSequence().map{it.trim()}.filter{it.isNotEmpty()&&(!it.startsWith("#")||it.startsWith("#EXT"))}.toList()
    val variants=mutableListOf<MediaVariant>()
    val groups=lines.filter{it.startsWith("#EXT-X-MEDIA:")}.map(::hlsAttributes)
        .filter{it["TYPE"]=="AUDIO" && !it["GROUP-ID"].isNullOrBlank()}.groupBy{it["GROUP-ID"]}
    lines.forEachIndexed { index,line ->
        if(line.startsWith("#EXT-X-STREAM-INF:")) {
            val res=Regex("RESOLUTION=(\\d+)x(\\d+)").find(line)
            val bandwidth=Regex("(?:^|,)BANDWIDTH=(\\d+)").find(line.substringAfter(':'))?.groupValues?.get(1)?.toLongOrNull()
            val link=lines.getOrNull(index+1)?.takeUnless{it.startsWith("#")}
                ?.let{runCatching{resolveMediaRedirect(base,it)}.getOrNull()}?:return@forEachIndexed
            val group=hlsAttributes(line)["AUDIO"]
            val audio=group?.let{groups[it]}?.maxByOrNull{when{
                it["DEFAULT"]=="YES"->2
                it["AUTOSELECT"]=="YES"->1
                else->0
            }}
            val audioUrl=audio?.get("URI")?.let{runCatching{resolveMediaRedirect(base,it)}.getOrNull()}
            // An audio rendition without a URI is carried in the video playlist.
            val missing=group!=null && (audio==null || ("URI" in audio && audioUrl==null))
            val shortSide=res?.groupValues?.drop(1)?.mapNotNull{it.toIntOrNull()}?.minOrNull()
            val label=shortSide?.let{"${it}p"}
                ?: bandwidth?.let{"${it/1000} kbps"} ?: "Variant"
            variants+=MediaVariant(label,bandwidth,link,res?.let{it.groupValues[1]+" × "+it.groupValues[2]},audioUrl,missing)
        }
    }
    if(variants.isEmpty()&&lines.any{it.startsWith("#EXT-X-STREAM-INF:")})return null
    val duration=lines.mapNotNull{if(it.startsWith("#EXTINF:"))it.substringAfter(':').substringBefore(',').toDoubleOrNull() else null}
        .sum().takeIf{it>0 && it.isFinite()}
    val isProtected=lines.any(::encryptedHls)
    val live=variants.isEmpty() && lines.none{it=="#EXT-X-ENDLIST"}
    return MediaLinkResult(base,"HLS",duration=duration?.takeUnless{live},variants=variants.distinct(),isProtected=isProtected,live=live,verified=true,requiresMuxer=variants.any{it.audioUrl!=null})
}
// Keep manifest order in the parser. Rank usable renditions only for verification and display.
internal fun List<MediaVariant>.qualityOrder()=this.sortedWith(compareBy<MediaVariant>{it.audioMissing}.thenByDescending{it.bandwidth?:0})

fun isoDuration(value:String?):Double?=runCatching{Duration.parse(value.orEmpty()).toMillis()/1000.0}.getOrNull()?.takeIf{it>0}
fun formatDuration(seconds:Double?):String {
    if(seconds==null||!seconds.isFinite()||seconds<0)return "Unknown"
    val n=seconds.toLong()
    return if(n>=3600)String.format(Locale.ROOT,"%d:%02d:%02d",n/3600,n/60%60,n%60)
        else String.format(Locale.ROOT,"%d:%02d",n/60,n%60)
}



// Prefer a validated response MIME over unreliable URL suffixes (including redirect endpoints).
fun displayMediaFormat(item:MediaLinkResult):String = when(item.kind) {
    "HLS" -> "M3U8"
    "DASH" -> "MPD"
    else -> when (val mime=item.mime?.substringBefore(';')?.lowercase(Locale.ROOT)) {
        "video/mp4" -> "MP4"
        "audio/mp4" -> "M4A"
        "video/webm","audio/webm" -> "WEBM"
        "audio/mpeg" -> "MP3"
        "video/quicktime" -> "MOV"
        "video/x-matroska" -> "MKV"
        "video/x-msvideo" -> "AVI"
        "audio/wav","audio/x-wav" -> "WAV"
        else -> mime?.substringAfter('/')?.uppercase(Locale.ROOT)
            ?: mediaSuffix(item.url).uppercase(Locale.ROOT).ifBlank{item.kind}
    }
}

internal data class MediaProbeKey(val url:String,val height:Int?,val request:MediaRequestContext)
internal class PageProbeCache {
    private val entries=LinkedHashMap<MediaProbeKey,MediaLinkResult>()
    private val savedAt=mutableMapOf<MediaProbeKey,Long>()
    private fun key(source:MediaLinkResult)=MediaProbeKey(source.url,source.height,source.request)
    fun get(source:MediaLinkResult):MediaLinkResult?=entries[key(source)]?.let{cached->
        val age=System.nanoTime()-(savedAt[key(source)]?:0L)
        if((!cached.verified&&age>30_000_000_000L)||
           (source.playback&&!cached.playback&&!cached.verified)||
           (cached.finalUrl!=null&&cached.finalUrl!=source.url&&age>120_000_000_000L))return null
        cached.copy(playerGroup=source.playerGroup,sourceQuality=source.sourceQuality,backupPoster=source.backupPoster,published=source.published,inferred=source.inferred,hintSeconds=source.hintSeconds,title=source.title.ifBlank{cached.title},thumbnail=source.thumbnail?:cached.thumbnail.takeUnless{cached.inferred},
            thumbnailFrame=source.thumbnailFrame?:cached.thumbnailFrame.takeUnless{cached.inferred},duration=source.duration?:cached.duration,
            width=source.width?:cached.width,height=source.height?:cached.height,playback=source.playback)
    }
    fun put(source:MediaLinkResult,result:MediaLinkResult){
        entries[key(source)]=result; savedAt[key(source)]=System.nanoTime()

    }
    fun clear(){entries.clear();savedAt.clear()}
}

internal fun resolveMediaRedirect(url:String,location:String?):String? {
    if(location.isNullOrBlank())return null
    // URI.resolve drops the filename for a query-only reference.
    val target=if(location.startsWith("?"))url.substringBefore('#').substringBefore('?')+location
        else URI(url).resolve(location).toString()
    if(url.startsWith("https:",true)&&target.startsWith("http:",true))return null
    return validatedUrl(target)
}

// Only a successful verification can replace the original source with a redirect target.
internal fun MediaLinkResult.transferUrl():String {
    if(!verified || failure!=null || isProtected || live)return url
    return finalUrl?.let(::validatedUrl) ?: url
}

// Only ordinary progressive files use the one-request path. Playlists still need validation.
internal fun MediaLinkResult.progressivePlayer()=playback&&kind=="Video"&&!live&&!isProtected&&
    height!=null&&duration!=null&&mediaSuffix(url) in setOf("mp4","webm","m4v","")

// Keep a master card with its quality selector. Its child playlists are not additional videos.
internal fun groupSources(items:Collection<MediaLinkResult>):List<MediaLinkResult>{
    val children=items.filter{it.kind=="HLS" && it.verified}.flatMap{it.variants}
        .flatMap{listOfNotNull(it.url,it.audioUrl)}.toSet()
    return items.filterNot{it.variants.isEmpty() && (it.url in children || (it.finalUrl!=null && it.finalUrl in children))}
}
