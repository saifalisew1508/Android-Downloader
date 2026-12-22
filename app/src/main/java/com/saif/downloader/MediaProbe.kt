package com.saif.downloader

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayOutputStream

// Metadata requests are bounded and never replay cookies, auth headers or DRM requests.
object MediaProbe {
    private const val LIMIT=512*1024
    private fun open(link:String,method:String,request:MediaRequestContext):HttpURLConnection? {
        var url=validatedUrl(link) ?: return null
        repeat(4) {
            val c=URL(url).openConnection() as? HttpURLConnection ?: return null
            c.connectTimeout=4500;c.readTimeout=4500;c.instanceFollowRedirects=false
            c.requestMethod=method
            c.setRequestProperty("Accept-Encoding","identity")
            request.headers().forEach{(name,value)->c.setRequestProperty(name,value)}
            c.useCaches=false
            try {
                val code=c.responseCode
                if(code in 300..399) {
                    val next=c.getHeaderField("Location")
                    c.disconnect()
                    url=resolveMediaRedirect(url,next)?:return null
                } else return c
            } catch(e:Exception){c.disconnect();throw e}
        }
        return null
    }
    private fun manifest(url:String,request:MediaRequestContext):Pair<String,String>? {
        val c=open(url,"GET",request)?:return null
        try {
            if(c.responseCode !in 200..299)throw MediaHttpException(c.responseCode)
            if(c.contentLengthLong>LIMIT)return null
            c.inputStream.use { input ->
                val out=ByteArrayOutputStream();val buffer=ByteArray(8192)
                while(true){
                    val n=input.read(buffer)
                    if(n<0)break
                    if(out.size()+n>LIMIT)return null
                    out.write(buffer,0,n)
                }
                return out.toString("UTF-8") to c.url.toString()
            }
        } finally {c.disconnect()}
    }
    private fun detectSignature(bytes:ByteArray,count:Int):String? {
        if(count<=0)return null
        val prefix=String(bytes,0,count.coerceAtMost(128),Charsets.US_ASCII).trimStart()
        if(prefix.startsWith("#EXTM3U"))return "application/vnd.apple.mpegurl"
        if(prefix.startsWith("<MPD")||prefix.startsWith("<?xml")&&prefix.contains("<MPD"))return "application/dash+xml"
        if(prefix.startsWith("<html",true)||prefix.startsWith("<!doctype",true))return "text/html"
        if(count>=12&&String(bytes,4,4,Charsets.US_ASCII)=="ftyp")return if(String(bytes,8,4,Charsets.US_ASCII) in listOf("avif","avis"))"image/avif" else "video/mp4"
        if(count>=4&&bytes[0]==0x1a.toByte()&&bytes[1]==0x45.toByte()&&bytes[2]==0xdf.toByte()&&bytes[3]==0xa3.toByte())return "video/webm"
        if(count>=12&&String(bytes,0,4,Charsets.US_ASCII)=="RIFF"){
            val tag=String(bytes,8,4,Charsets.US_ASCII)
            if(tag=="AVI ")return "video/x-msvideo"
            if(tag=="WAVE")return "audio/wav"
        }
        if(prefix.startsWith("ID3"))return "audio/mpeg"
        if(prefix.startsWith("fLaC"))return "audio/flac"
        return null
    }
    private fun mimeKind(type:String?):String? {
        val t=type.orEmpty().substringBefore(';').trim().lowercase()
        return when {
            t.contains("mpegurl")->"HLS"
            t=="application/dash+xml"->"DASH"
            t in listOf("image/jpeg","image/png","image/webp","image/avif","image/gif")->"Image"
            t.startsWith("video/")->"Video"
            t.startsWith("audio/")->"Audio"
            else->null
        }
    }
    fun enrich(item:MediaLinkResult):MediaLinkResult {
        // Failure must never retain stale verification, size or a redirect from an earlier scan.
        fun fail(message:String)=item.copy(verified=false,bytes=null,estimatedBytes=null,finalUrl=null,variants=emptyList(),failure=message)
        return try {
            // Verify the actual response body or media MIME. A URL suffix or successful HEAD alone is insufficient.
            // Player probes use the same ordinary GET as a new file transfer.
            // Read only a bounded prefix even on servers that return the entire file.
            val c=open(item.url,"GET",item.request)?:return fail("No HTTP response")
            var result=item.copy(variants=emptyList())
            var document:String?=null
            try{
                if(c.responseCode !in listOf(200,206))return fail(mediaHttpFailure(c.responseCode))
                if(c.responseCode==206 && fullFileRange(c.getHeaderField("Content-Range"))==null)
                    return fail("Only a partial response was available")
                val type=c.contentType?.substringBefore(';')?.trim()
                val stream=item.kind in listOf("HLS","DASH") || mimeKind(type) in listOf("HLS","DASH")
                val hasMetadata=item.playback && item.height!=null && item.duration!=null && item.kind=="Video"
                val prefixLimit=when{stream->LIMIT+1;hasMetadata->8192;else->128*1024}
                val data=ByteArray(prefixLimit)
                var n=0
                c.inputStream.use{input->
                    while(n<prefixLimit){val read=input.read(data,n,prefixLimit-n);if(read<=0)break;n+=read}
                }
                if(n==0)return fail("Empty media response")
                val signature=detectSignature(data,n)
                if(signature=="text/html"||type?.startsWith("text/html",true)==true)return fail("Source returned HTML instead of video")
                val mime=signature?:type
                val mp4=if(mime=="video/mp4"||mime=="audio/mp4"||mediaSuffix(item.url)=="mp4")readMp4Header(data,n) else null
                if(mp4?.fragment==true)return fail("Media segment or initialization data, not a standalone file")
                if(type?.startsWith("application/json",true)==true)return fail("Source returned JSON instead of media")
                if(!item.playback&&mime=="video/mp4"&&signature!="video/mp4"&&mp4?.duration==null)
                    return fail("No standalone MP4 header")
                val kind=mimeKind(mime)?:return fail("Response is not a recognized media file")
                val size=if(c.responseCode==206)lengthFromRange(c.getHeaderField("Content-Range"))else c.contentLengthLong.takeIf{it>0}
                if(kind in listOf("HLS","DASH")){
                    if(n>LIMIT || (size?:0L)>LIMIT)return fail("Playlist too large")
                    if(size==n.toLong() || (c.responseCode==200 && n<prefixLimit))
                        document=String(data,0,n,Charsets.UTF_8)
                }
                result=item.copy(kind=kind,mime=mime,bytes=size,
                    duration=item.duration?:mp4?.duration,width=item.width?:mp4?.width,height=item.height?:mp4?.height,
                    verified=kind in listOf("Video","Audio")||(kind=="Image"&&item.kind=="Image"),finalUrl=c.url.toString(),failure=null)
            }finally{c.disconnect()}
            if(item.request.directPair){
                val track=item.request.audioTrack?:return fail("Missing audio track")
                if(result.kind!="Video"||result.mime!="video/mp4")return fail("Invalid MP4 video track")
                val audio=open(track,"GET",item.request)?:return fail("No audio response")
                try{
                    if(audio.responseCode !in listOf(200,206))return fail(mediaHttpFailure(audio.responseCode))
                    if(audio.responseCode==206 && fullFileRange(audio.getHeaderField("Content-Range"))==null)
                        return fail("Only a partial audio track was available")
                    val prefix=ByteArray(12)
                    java.io.DataInputStream(audio.inputStream).use{it.readFully(prefix)}
                    if(detectSignature(prefix,prefix.size)!="video/mp4")return fail("Invalid MP4 audio track")
                    val audioLength=audio.contentLengthLong
                    result=result.copy(bytes=result.bytes?.takeIf{audioLength>0}?.plus(audioLength))
                }finally{audio.disconnect()}
            }
            if(result.kind in listOf("HLS","DASH")){
                val raw=document?.let{it to (result.finalUrl?:result.url)}?:manifest(result.finalUrl?:result.url,item.request)
                val meta=raw?.let{(text,base)->if(result.kind=="HLS")parseHls(text,base)else parseDash(text,base)}
                    ?:return result.copy(bytes=null,verified=false,failure="Manifest could not be validated")
                var duration=meta.duration?:item.duration
                var protectedStream=meta.isProtected
                var live=meta.live
                if(result.kind=="HLS"&&meta.variants.isNotEmpty()&&!protectedStream){
                    var denied:MediaHttpException?=null
                    val candidates=meta.variants.mapNotNull{it.url}.distinct()
                    val rejected=mutableSetOf<String>()
                    val child=candidates.take(4).firstNotNullOfOrNull{url->
                        val parsed=try{manifest(url,item.request)?.let{parseHls(it.first,it.second)}}catch(e:MediaHttpException){denied=e;null}
                        if(parsed==null)rejected.add(url)
                        parsed
                    }
                    if(child==null)denied?.let{throw it}
                    if(rejected.isNotEmpty())result=result.copy(variants=meta.variants.filterNot{it.url in rejected})
                    if(child==null)return fail("HLS media playlist could not be validated")
                    duration=child.duration?:duration
                    protectedStream=protectedStream||child.isProtected
                    live=child.live
                }
                val available=result.variants.ifEmpty{meta.variants}
                val bw=available.mapNotNull{it.bandwidth}.maxOrNull()
                result=result.copy(bytes=null,duration=duration,variants=available,isProtected=protectedStream,live=live,requiresMuxer=meta.requiresMuxer,
                    verified=true,estimatedBytes=if(duration!=null&&bw!=null&&!live)(duration*bw/8.0).toLong().takeIf{it>0}else null)
            }
            result
        }catch(e:Exception){fail(mediaConnectionFailure(e))}
    }
    private fun parseDash(text:String,base:String):MediaLinkResult? {
        val parser=Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
        parser.setInput(text.reader())
        var duration:Double?=null;var live=false;var isProtected=false;var valid=false
        val variants=mutableListOf<MediaVariant>()
        var event=parser.eventType
        while(event!=XmlPullParser.END_DOCUMENT) {
            if(event==XmlPullParser.START_TAG){
                when(parser.name.substringAfter(':')){
                    "MPD"->{valid=true;duration=isoDuration(parser.getAttributeValue(null,"mediaPresentationDuration"));live=parser.getAttributeValue(null,"type")=="dynamic"}
                    "ContentProtection"->isProtected=true
                    "Representation"->{
                        val h=parser.getAttributeValue(null,"height")
                        val bw=parser.getAttributeValue(null,"bandwidth")?.toLongOrNull()
                        if(h!=null)variants+=MediaVariant(h+"p",bw)
                    }
                }
            }
            event=parser.next()
        }
        return if(valid)MediaLinkResult(base,"DASH",duration=duration?.takeUnless{live},variants=variants.distinct(),isProtected=isProtected,live=live,verified=true)else null
    }
}
