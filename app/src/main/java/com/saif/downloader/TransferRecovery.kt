package com.saif.downloader

internal fun validator(etag:String?,modified:String?):String? =
    etag?.trim()?.takeIf{it.length>2 && it.startsWith('"') && it.endsWith('"') && it.length<=512}
        ?:modified?.trim()?.takeIf{it.endsWith(" GMT") && it.length in 20..64}

internal fun remainingTotal(status:Int,range:String?,start:Long,total:Long,key:String,reply:String?,length:Long):Long? {
    if(status!=206 || start<=0 || key.isBlank() || (reply!=null && reply!=key))return null
    val parts=Regex("""bytes (\d+)-(\d+)/(\d+)""",RegexOption.IGNORE_CASE).matchEntire(range.orEmpty().trim())?.groupValues?:return null
    val end=parts[2].toLongOrNull()?:return null
    val size=parts[3].toLongOrNull()?:return null
    return size.takeIf{it>start && parts[1].toLongOrNull()==start && end==it-1 &&
        (total<=0 || total==it) && (length<0 || length==it-start)}
}

internal class SpeedMeter {
    private data class Sample(val bytes:Long,val time:Long,val speed:Long)
    private val samples=mutableMapOf<Long,Sample>()
    fun sample(id:Long,bytes:Long,time:Long):Long {
        val old=samples[id]
        if(old==null || old.bytes>bytes || time<old.time){
            samples[id]=Sample(bytes,time,0)
            return 0
        }
        val elapsed=time-old.time
        if(elapsed<600)return old.speed
        val rate=(bytes-old.bytes)*1000/elapsed
        val speed=if(old.speed==0L || rate==0L)rate else (old.speed+rate*2)/3
        samples[id]=Sample(bytes,time,speed)
        return speed
    }
    fun retain(ids:Set<Long>){samples.keys.retainAll(ids)}
}
