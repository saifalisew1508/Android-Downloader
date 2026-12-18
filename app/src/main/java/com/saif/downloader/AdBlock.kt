package com.saif.downloader

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

enum class FilterProfile(val title:String,val description:String,val source:String) {
    EASY_LIST("EasyList","Advertising filters also used by uBlock Origin","https://easylist.to/easylist/easylist.txt"),
    EASY_PRIVACY("EasyPrivacy","Tracker protection, similar in purpose to Ghostery","https://easylist.to/easylist/easyprivacy.txt"),
    ADGUARD("AdGuard DNS filter","Additional advertising and tracking domains","https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt")
}

// A purposely limited native ABP-compatible network-rule subset. Unsupported
// cosmetic, scriptlet, regex, resource-type and domain-option rules are skipped.
internal data class DomainRule(val domain:String,val path:String,val boundary:Boolean,val exception:Boolean,val thirdParty:Boolean) {
    fun matches(urlPath:String,external:Boolean):Boolean {
        if(thirdParty&&!external)return false
        if(path.isEmpty())return true
        if(!urlPath.startsWith(path))return false
        if(!boundary||urlPath.length==path.length)return true
        val next=urlPath[path.length]
        return !next.isLetterOrDigit()&&next !in "_-.%"
    }
}
internal fun parseDomainRule(line:String):DomainRule? {
    var value=line.trim()
    if(value.isEmpty()||value.startsWith("!")||value.startsWith("[")||value.contains("##")||value.contains("#@#"))return null
    val exception=value.startsWith("@@")
    if(exception)value=value.removePrefix("@@")
    val options=value.substringAfter('$',"")
    if(options.isNotEmpty()&&options!="third-party")return null
    value=value.substringBefore('$')
    if(!value.startsWith("||"))return null
    value=value.removePrefix("||")
    val domain=value.takeWhile{it.isLetterOrDigit()||it=='.'||it=='-'}.lowercase()
    if(!domain.contains('.')||domain.length>253||domain.split('.').any{it.isEmpty()||it.startsWith('-')||it.endsWith('-')})return null
    val rest=value.drop(domain.length)
    if(rest.isEmpty()||rest=="^")return DomainRule(domain,"",true,exception,options=="third-party")
    if(!rest.startsWith("/")||rest.contains('*')||rest.contains('|')||rest.dropLast(1).contains('^'))return null
    return DomainRule(domain,rest.removeSuffix("^"),rest.endsWith("^"),exception,options=="third-party")
}

object AdBlock {
    private val builtIn=setOf("doubleclick.net","googlesyndication.com","googleadservices.com","adservice.google.com",
        "adnxs.com","taboola.com","outbrain.com","criteo.com","criteo.net","adsrvr.org","rubiconproject.com",
        "pubmatic.com","openx.net","adform.net","scorecardresearch.com","zedo.com","popads.net","popcash.net",
        "exoclick.com","trafficjunky.net","adsterra.com","propellerads.com")
    private val cache=ConcurrentHashMap<FilterProfile,Map<String,List<DomainRule>>>()
    private const val MAX_BYTES=8*1024*1024
    private fun file(context:Context,profile:FilterProfile)=AtomicFile(java.io.File(context.filesDir,"filter-${profile.name}.txt"))
    private fun compile(text:String)=text.lineSequence().mapNotNull(::parseDomainRule).distinct().take(150000).groupBy{it.domain}
    fun ruleCount(profile:FilterProfile)=cache[profile]?.values?.sumOf{it.size}?:0
    fun load(context:Context,profile:FilterProfile):Int {
        if(cache.containsKey(profile))return ruleCount(profile)
        val content=runCatching{file(context,profile).readFully().takeIf{it.size<=MAX_BYTES}?.toString(Charsets.UTF_8)}.getOrNull()?:return 0
        val compiled=compile(content)
        cache.putIfAbsent(profile,compiled)
        return ruleCount(profile)
    }
    fun refresh(context:Context,profile:FilterProfile):Int = synchronized(profile) {
        val conn=URL(profile.source).openConnection() as HttpURLConnection
        conn.connectTimeout=10000;conn.readTimeout=12000;conn.instanceFollowRedirects=false
        val out=java.io.ByteArrayOutputStream()
        try{
            check(conn.responseCode==200){"Filter download HTTP ${conn.responseCode}"}
            check(conn.contentLengthLong<=MAX_BYTES){"Filter is too large"}
            conn.inputStream.use{input->
                val buffer=ByteArray(16384)
                while(true){
                    val n=input.read(buffer);if(n<0)break
                    check(out.size()+n<=MAX_BYTES){"Filter is too large"}
                    out.write(buffer,0,n)
                }
            }
        }finally{conn.disconnect()}
        val content=out.toString("UTF-8")
        val compiled=compile(content)
        val count=compiled.values.sumOf{it.size}
        check(count>=100){"Filter list is empty or invalid"}
        val atomic=file(context,profile)
        val stream=atomic.startWrite()
        try{stream.write(out.toByteArray());atomic.finishWrite(stream)}catch(e:Exception){atomic.failWrite(stream);throw e}
        cache[profile]=compiled
        count
    }
    fun host(url:String):String=runCatching{Uri.parse(url).host.orEmpty().lowercase().trimEnd('.')}.getOrDefault("")
    fun match(host:String,rule:String):Boolean=host==rule||host.endsWith("."+rule)
    fun blocked(requestUrl:String,topHost:String,settings:AppSettings):Boolean {
        if(!settings.adBlock||topHost.isBlank()||settings.values("ad_exceptions").any{match(topHost,it)})return false
        val host=host(requestUrl)
        if(host.isBlank())return false
        val external=!match(host,topHost)&&!match(topHost,host)
        val uri=Uri.parse(requestUrl)
        val path=uri.encodedPath.orEmpty()+ (uri.encodedQuery?.let{"?$it"}?:"")
        val suffixes=generateSequence(host){it.substringAfter('.', "").takeIf{suffix->suffix.contains('.')}}.toList()
        var denied=false
        for(profile in FilterProfile.entries){
            if(!settings.filterEnabled(profile))continue
            val rules=cache[profile]?:continue
            for(suffix in suffixes)for(rule in rules[suffix].orEmpty()){
                // Avoid blocking the site's own entire host; explicit path rules may still apply.
                if(!external&&rule.path.isEmpty()&&!rule.exception)continue
                if(rule.matches(path,external)){if(rule.exception)return false;denied=true}
            }
        }
        return denied||(external&&(builtIn+settings.values("ad_custom")).any{match(host,it)})
    }
    fun response()=WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(ByteArray(0)))
}
