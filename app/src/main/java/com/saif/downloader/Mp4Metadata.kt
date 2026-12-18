package com.saif.downloader

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads only complete ISO-BMFF header boxes in a bounded prefix; never loads mdat. */
internal data class Mp4Header(val duration:Double?,val width:Int?,val height:Int?,val fragment:Boolean)
internal fun readMp4Header(bytes:ByteArray,count:Int):Mp4Header {
    val data=ByteBuffer.wrap(bytes,0,count.coerceIn(0,bytes.size)).order(ByteOrder.BIG_ENDIAN)
    data.limit(count.coerceIn(0,bytes.size))
    data class Box(val type:String,val start:Int,val end:Int)
    fun boxes(start:Int,end:Int):List<Box>{
        val result=mutableListOf<Box>()
        var pos=start
        while(pos<=end-8&&result.size<1024){
            val length=data.getInt(pos).toLong() and 0xffffffffL
            val type=String(bytes,pos+4,4,Charsets.US_ASCII)
            val header=if(length==1L)16 else 8
            if(pos>end-header)break
            val size=when(length){0L->(end-pos).toLong();1L->data.getLong(pos+8);else->length}
            if(size<header||size>end-pos)break
            val next=pos+size.toInt()
            result.add(Box(type,pos+header,next))
            pos=next
        }
        return result
    }
    val top=boxes(0,data.limit())
    val moov=top.firstOrNull{it.type=="moov"}
    if(moov==null)return Mp4Header(null,null,null,top.any{it.type=="moof"||it.type=="styp"}||
        (count>=8 && String(bytes,4,4,Charsets.US_ASCII) in setOf("moof","styp","sidx")))
    val children=boxes(moov.start,moov.end)
    val mvhd=children.firstOrNull{it.type=="mvhd"}
    val duration=mvhd?.let{b->
        val version=if(b.end>b.start)bytes[b.start].toInt() else -1
        val scale=if(version==1&&b.end-b.start>=32)data.getInt(b.start+20).toLong() and 0xffffffffL
            else if(version==0&&b.end-b.start>=20)data.getInt(b.start+12).toLong() and 0xffffffffL else 0L
        val ticks=if(version==1&&b.end-b.start>=32)data.getLong(b.start+24)
            else if(version==0&&b.end-b.start>=20)data.getInt(b.start+16).toLong() and 0xffffffffL else 0L
        if(scale>0&&ticks>0)ticks.toDouble()/scale else null
    }
    var width:Int?=null;var height:Int?=null
    for(track in children.filter{it.type=="trak"}){
        val parts=boxes(track.start,track.end)
        val media=parts.firstOrNull{it.type=="mdia"}?:continue
        val handler=boxes(media.start,media.end).firstOrNull{it.type=="hdlr"}?:continue
        if(handler.end-handler.start<12||String(bytes,handler.start+8,4,Charsets.US_ASCII)!="vide")continue
        val tkhd=parts.firstOrNull{it.type=="tkhd"}?:continue
        if(tkhd.end-tkhd.start<84)continue
        val w=data.getInt(tkhd.end-8).ushr(16);val h=data.getInt(tkhd.end-4).ushr(16)
        if(w>0&&h>0&&w.toLong()*h>(width?:0).toLong()*(height?:0)){width=w;height=h}
    }
    return Mp4Header(duration,width,normalizedHeight(height),duration==null&&children.any{it.type=="mvex"})
}
