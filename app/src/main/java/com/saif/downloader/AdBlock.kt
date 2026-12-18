package com.saif.downloader

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

// Original hostname filter; not the uBlock extension or a cosmetic filter engine.
object AdBlock {
    private val builtIn=setOf("doubleclick.net","googlesyndication.com","googleadservices.com","adservice.google.com",
        "adnxs.com","taboola.com","outbrain.com","criteo.com","criteo.net","adsrvr.org","rubiconproject.com",
        "pubmatic.com","openx.net","adform.net","scorecardresearch.com","zedo.com","popads.net","popcash.net",
        "exoclick.com","trafficjunky.net","adsterra.com","propellerads.com")
    fun host(url:String):String=runCatching{Uri.parse(url).host.orEmpty().lowercase().trimEnd('.')}.getOrDefault("")
    fun match(host:String,rule:String):Boolean=host==rule||host.endsWith("."+rule)
    fun blocked(requestUrl:String,topHost:String,settings:AppSettings):Boolean {
        if(!settings.adBlock||topHost.isBlank()||settings.values("ad_exceptions").any{match(topHost,it)})return false
        val host=host(requestUrl)
        if(host.isEmpty()||match(host,topHost)||match(topHost,host))return false
        return (builtIn+settings.values("ad_custom")).any{match(host,it)}
    }
    fun response()=WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(ByteArray(0)))
}
