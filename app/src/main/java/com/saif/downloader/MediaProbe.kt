package com.saif.downloader

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URI
import java.io.ByteArrayOutputStream

// Metadata requests are bounded and never replay cookies, auth headers or DRM requests.
object MediaProbe {
    private const val LIMIT=512*1024
    private fun open(link:String,method:String,range:Boolean=false):HttpURLConnection? {
        var url=validatedUrl(link) ?: return null
        repeat(4) {
            val c=URL(url).openConnection() as? HttpURLConnection ?: return null
            c.connectTimeout=3500;c.readTimeout=3500;c.instanceFollowRedirects=false
            c.requestMethod=method
            c.setRequestProperty("Accept-Encoding","identity")
            if(range)c.setRequestProperty("Range","bytes=0-0")
            try {
                val code=c.responseCode
                if(code in 300..399) {
                    val next=c.getHeaderField("Location")?.let{URI(url).resolve(it).toString()}
                    c.disconnect()
                    url=next?.let(::validatedUrl)?:return null
                } else return c
            } catch(e:Exception){c.disconnect();throw e}
        }
        return null
    }
    private fun manifest(url:String):Pair<String,String>? {
        val c=open(url,"GET")?:return null
        try {
            if(c.responseCode !in 200..299 || c.contentLengthLong>LIMIT)return null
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
    fun enrich(item:MediaLinkResult):MediaLinkResult=runCatching {
        var result=item
        val c=open(item.url,"HEAD")
        try {
            val code=c?.responseCode ?: 0
            if(code in 200..299){
                val mime=c?.contentType?.substringBefore(';')
                val bytes=c?.contentLengthLong?.takeIf{it>0}
                result=result.copy(mime=mime?:item.mime,bytes=bytes?:item.bytes,kind=mediaFormat(item.url,mime).takeUnless{it=="Other"}?:result.kind,verified=true)
            }
        } finally {c?.disconnect()}
        if(!result.verified||result.bytes==null) {
            val ranged=open(item.url,"GET",true)
            try{
                if(ranged!=null && (ranged.responseCode==206 || ranged.responseCode==200)){
                    val mime=ranged.contentType?.substringBefore(';')
                    val size=if(ranged.responseCode==206)lengthFromRange(ranged.getHeaderField("Content-Range"))
                        else ranged.contentLengthLong.takeIf{it>0}
                    result=result.copy(mime=mime?:result.mime,bytes=size?:result.bytes,kind=mediaFormat(item.url,mime).takeUnless{it=="Other"}?:result.kind,verified=true)
                }
            }finally{ranged?.disconnect()}
        }
        if(result.kind=="HLS"||result.kind=="DASH"){
            val raw=manifest(result.url)
            val meta=raw?.let{(text,base)->if(result.kind=="HLS")parseHls(text,base) else parseDash(text,base)}
            if(meta!=null){
                var duration=meta.duration?:item.duration
                var isProtected=meta.isProtected
                var live=meta.live
                if(result.kind=="HLS" && meta.variants.isNotEmpty() && !isProtected){
                    // One representative variant is enough to obtain VOD duration without fetching segments.
                    val child=meta.variants.firstNotNullOfOrNull { it.url }?.let{manifest(it)}
                        ?.let{parseHls(it.first,it.second)}
                    duration=child?.duration?:duration
                    isProtected=child?.isProtected==true
                    live=child?.live==true
                }
                val bandwidth=meta.variants.mapNotNull{it.bandwidth}.maxOrNull()
                result=result.copy(bytes=null,duration=duration,variants=meta.variants,isProtected=isProtected,live=live,requiresMuxer=meta.requiresMuxer,
                    estimatedBytes=if(duration!=null&&bandwidth!=null&&!live)(duration*bandwidth/8.0).toLong().takeIf{it>0} else null)
            } else result=result.copy(bytes=null)
        }
        result
    }.getOrDefault(item)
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
