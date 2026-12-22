package com.saif.downloader

internal fun validDnsException(host:String):Boolean =
    host.isNotEmpty() && host.all{it in "abcdefghijklmnopqrstuvwxyz0123456789.-"} &&
        runCatching{java.net.URI("https://$host").host==host}.getOrDefault(false)

internal fun keepRestoredTab(index:Int,days:Int,now:Long,lastUse:Long):Boolean =
    index==0 || days==0 || now-lastUse<days*86400000L

internal fun shouldDismiss(dx:Float,width:Int)=width>0 && kotlin.math.abs(dx)>width*.35f
