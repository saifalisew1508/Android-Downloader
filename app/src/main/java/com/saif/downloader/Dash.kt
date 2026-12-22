package com.saif.downloader

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.ceil

// Clear, finite, single-period MP4. Expand only the requested representation at transfer time.
internal data class DashPlan(val video:ClearPlaylist,val audio:ClearPlaylist?)
private fun Element.attr(key:String)=getAttribute(key)?.takeIf{it.isNotBlank()}
private fun Element.children(tag:String):List<Element> = buildList {
    var child=this@children.firstChild
    while(child!=null){
        if(child is Element && (child.localName?:child.nodeName)==tag)add(child)
        child=child.nextSibling
    }
}
private fun Element.child(tag:String)=children(tag).firstOrNull()
private fun dashUrl(base:String,path:String):String {
    require(path.isNotBlank() && path.length<=8192)
    return resolveMediaRedirect(base,path)?:error("Invalid DASH URL")
}
private fun dashRange(value:String?):LongRange?{
    if(value==null)return null
    val start=value.substringBefore('-').toLong()
    val end=value.substringAfter('-', "").toLong()
    require(start>=0 && end>=start && end<Long.MAX_VALUE)
    return start..end
}

private val token=Regex("""\$(RepresentationID|Bandwidth|Number|Time)(?:%0([1-9]|1[0-9])d)?\$|\$\$""")
private class DashTrack(
    val key:String, val path:List<Element>, val base:String, val seconds:Double?
){
    private val rep=path.last()
    private fun inherited(name:String)=path.asReversed().firstNotNullOfOrNull{it.attr(name)}
    val kind=inherited("contentType")?:inherited("mimeType")?.substringBefore('/')
    val mp4=inherited("mimeType") in listOf("video/mp4","audio/mp4")
    val rate=rep.attr("bandwidth")?.toLongOrNull()?.takeIf{it in 1..10_000_000_000L}
    private val width=inherited("width")?.toIntOrNull()
    private val height=inherited("height")?.toIntOrNull()
    val main=path.any{it.children("Role").any{role->role.attr("value")=="main"}}
    private fun address():String=path.fold(base){parent,node->
        node.child("BaseURL")?.let{dashUrl(parent,it.textContent.trim())}?:parent
    }
    fun variant(audio:DashTrack?):MediaVariant{
        val side=listOfNotNull(width,height).minOrNull()
        val label=side?.let{"${it}p"}?:rate?.let{"${it/1000} kbps"}?:"MP4"
        val resolution=if(width!=null && height!=null)"$width × $height" else null
        return MediaVariant(label,rate?.plus(audio?.rate?:0),resolution=resolution,dashKey=key)
    }
    private fun expand(pattern:String,number:Long,time:Long):String {
        require(pattern.length<=4096)
        return token.replace(pattern){match->
            val value=when(match.groupValues[1]){
                "RepresentationID"->requireNotNull(rep.attr("id")).also{require(it.length<=128)}
                "Bandwidth"->requireNotNull(rate).toString()
                "Number"->number.toString()
                "Time"->time.toString()
                else->"$"
            }
            value.padStart(match.groupValues[2].toIntOrNull()?:0,'0')
        }
    }
    fun playlist():ClearPlaylist{
        val location=address()
        val descriptors=path.mapNotNull{it.child("SegmentTemplate")?:it.child("SegmentList")?:it.child("SegmentBase")}
        val type=descriptors.lastOrNull()?.localName
        if(type==null||type=="SegmentBase"){
            require(location!=base&&!location.substringBefore('?').endsWith('/')){"No standalone track URL"}
            return ClearPlaylist(listOf(MediaPart(location)),null)
        }
        val nodes=descriptors.asReversed().takeWhile{it.localName==type}
        fun attr(key:String)=nodes.firstNotNullOfOrNull{it.attr(key)}
        fun part(node:Element,name:String,range:String):MediaPart{
            val url=node.attr(name)?.let{dashUrl(location,it)}?:location
            require(url!=base)
            return MediaPart(url,dashRange(node.attr(range)))
        }
        if(type=="SegmentList"){
            val init=nodes.firstNotNullOfOrNull{it.child("Initialization")}?.let{part(it,"sourceURL","range")}
            val entries=nodes.firstNotNullOfOrNull{it.children("SegmentURL").takeIf{rows->rows.isNotEmpty()}}
            require(entries!=null&&entries.size<=30000)
            return ClearPlaylist(entries.map{part(it,"media","mediaRange")},init)
        }
        val media=requireNotNull(attr("media"))
        val scale=attr("timescale")?.toLong()?:1L
        val start=attr("startNumber")?.toLong()?:1L
        val offset=attr("presentationTimeOffset")?.toLong()?:0L
        require(scale>0 && start>=0 && offset>=0)
        val durationTicks=seconds?.let{ceil(it*scale).toLong()}
        val init=attr("initialization")?.let{MediaPart(dashUrl(location,expand(it,start,0)))}
        val parts=mutableListOf<MediaPart>()
        var time=0L
        var chars=0
        fun emit(count:Long,duration:Long){
            require(count in 1L..(30000L-parts.size) && duration>0){"Invalid DASH segment count"}
            repeat(count.toInt()){
                val url=dashUrl(location,expand(media,Math.addExact(start,parts.size.toLong()),time))
                chars+=url.length
                require(chars<=8_000_000&&parts.lastOrNull()?.url!=url){"Invalid DASH template"}
                parts+=MediaPart(url)
                time=Math.addExact(time,duration)
            }
        }
        val timeline=nodes.firstNotNullOfOrNull{it.child("SegmentTimeline")}?.children("S")
        if(timeline==null){
            val duration=requireNotNull(attr("duration")).toLong()
            require(duration>0)
            val count=attr("endNumber")?.toLong()?.let{it-start+1}
                ?:ceil(requireNotNull(durationTicks).toDouble()/duration).toLong()
            emit(count,duration)
        }else{
            for((index,entry) in timeline.withIndex()){
                val duration=requireNotNull(entry.attr("d")).toLong()
                time=entry.attr("t")?.toLong()?:time
                val repeat=entry.attr("r")?.toLong()?:0
                require(duration>0 && time>=0 && repeat>=-1)
                val count=if(repeat>=0)repeat+1 else {
                    val end=timeline.getOrNull(index+1)?.let{requireNotNull(it.attr("t")).toLong()}
                        ?:Math.addExact(offset,requireNotNull(durationTicks))
                    require(end>time)
                    ceil((end-time).toDouble()/duration).toLong()
                }
                emit(count,duration)
            }
        }
        require(parts.isNotEmpty())
        return ClearPlaylist(parts,init)
    }
}

internal class DashDocument(text:String,base:String){
    val info:MediaLinkResult
    private val videos=mutableListOf<DashTrack>()
    private var audio:DashTrack?=null
    init{
        require(text.length<=2*1024*1024 && !text.contains("<!DOCTYPE",true) && !text.contains("<!ENTITY",true))
        val parser=DocumentBuilderFactory.newInstance().apply{
            isNamespaceAware=true
            isExpandEntityReferences=false
        }.newDocumentBuilder()
        parser.setEntityResolver{_,_->error("External references are unsupported")}
        val root=parser.parse(InputSource(StringReader(text))).documentElement
        require((root.localName?:root.nodeName)=="MPD")
        val restricted=root.getElementsByTagNameNS("*","ContentProtection").length>0
        val live=(root.attr("type")?:"static")!="static"
        val period=root.children("Period").singleOrNull()
        val seconds=isoDuration(period?.attr("duration")?:root.attr("mediaPresentationDuration"))
        if(!restricted&&!live&&period!=null){
            val tracks=mutableListOf<DashTrack>()
            for((a,set) in period.children("AdaptationSet").withIndex()){
                for((i,rep) in set.children("Representation").withIndex()){
                    require(tracks.size<512)
                    val key="${set.attr("id")?:a}/${rep.attr("id")?:i}/${rep.attr("bandwidth")}"
                    tracks+=DashTrack(key,listOf(root,period,set,rep),base,seconds)
                }
            }
            val sounds=tracks.filter{it.kind=="audio"}
            audio=sounds.filter{it.mp4}.maxWithOrNull(compareBy<DashTrack>{it.main}.thenBy{it.rate?:0L})
            if(sounds.isEmpty()||audio!=null)
                videos+=tracks.filter{it.kind=="video"&&it.mp4}.sortedByDescending{it.rate?:0}
        }
        info=MediaLinkResult(base,"DASH",duration=seconds?.takeUnless{live},isProtected=restricted,live=live,
            verified=true,requiresMuxer=audio!=null,variants=videos.map{it.variant(audio)})
    }
    fun select(key:String?):DashPlan{
        require(!info.live&&!info.isProtected){"Live or protected DASH cannot be saved"}
        val video=if(key==null)videos.firstOrNull() else videos.singleOrNull{it.key==key}
        requireNotNull(video){"No matching MP4 quality in this DASH presentation"}
        return DashPlan(video.playlist(),audio?.playlist())
    }
}
