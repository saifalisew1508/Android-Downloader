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
    EASY_PRIVACY("Ghostery-style tracker protection","EasyPrivacy rules; not the Ghostery extension","https://easylist.to/easylist/easyprivacy.txt"),
    UBLOCK("uBlock Origin filters","Public uBlock filters; supported rule subset, not the extension","https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt"),
    ADGUARD("AdGuard filter","Additional advertising and tracking domains","https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt")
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
        "exoclick.com","trafficjunky.net","adsterra.com","propellerads.com","sacdnssedge.com")
    // Publish one immutable generation so a refresh cannot mix old CSS with new rules.
    private data class FilterSet(
        val domains:Map<String,List<DomainRule>>,
        val cosmetic:List<CosmeticRule>,
        val count:Int
    )
    private val cache=ConcurrentHashMap<FilterProfile,FilterSet>()
    private val revisions=java.util.concurrent.atomic.AtomicLong(0)
    fun revision()=revisions.get()
    private fun compileCosmetic(text:String)=text.lineSequence().mapNotNull(::parseCosmeticRule).distinct().take(30000).toList()
    fun cosmeticCss(host:String,settings:AppSettings):String{
        if(!settings.adBlock||!settings.cosmeticAds||host.isBlank()||settings.allowedSites().matches(host))return ""
        val applicable=FilterProfile.entries.filter{settings.filterEnabled(it)}.flatMap{cache[it]?.cosmetic.orEmpty()}.filter{it.applies(host)}
        val exceptions=applicable.filter{it.exception}.map{it.selector}.toSet()
        val basic=listOf("ins.adsbygoogle","[data-ad-slot]","[data-ad-client]","iframe[src*='doubleclick.net']")
        return (applicable.filterNot{it.exception}.sortedByDescending{it.domains.isNotEmpty()}.map{it.selector}+basic)
            .distinct().filterNot{it in exceptions}.take(2500).joinToString("\n"){it+" {display:none!important;}"}
    }
    private const val MAX_BYTES=8*1024*1024
    private fun file(context:Context,profile:FilterProfile)=AtomicFile(java.io.File(context.filesDir,"filter-${profile.name}.txt"))
    private fun compile(text:String)=text.lineSequence().mapNotNull(::parseDomainRule).distinct().take(150000).groupBy{it.domain}
    private fun filters(content:String):FilterSet {
        val domains=compile(content)
        return FilterSet(domains,compileCosmetic(content),domains.values.sumOf{it.size})
    }
    fun ruleCount(profile:FilterProfile)=cache[profile]?.count?:0
    fun load(context:Context,profile:FilterProfile):Int = synchronized(profile) {
        cache[profile]?.let { return@synchronized it.count }
        val source=file(context,profile)
        val content=runCatching {
            source.openRead().use { input ->
                if(input.channel.size() !in 1L..MAX_BYTES.toLong()) return@synchronized 0
                input.readBytes().toString(Charsets.UTF_8)
            }
        }.getOrNull() ?: return@synchronized 0
        val next=filters(content)
        if(next.count<100)return@synchronized 0
        cache[profile]=next
        revisions.incrementAndGet()
        next.count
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
        val compiled=filters(content)
        val count=compiled.count
        check(count>=100){"Filter list is empty or invalid"}
        val atomic=file(context,profile)
        val stream=atomic.startWrite()
        try{stream.write(out.toByteArray());atomic.finishWrite(stream)}catch(e:Exception){atomic.failWrite(stream);throw e}
        cache[profile]=compiled
        revisions.incrementAndGet()
        count
    }
    fun host(url:String):String=runCatching{Uri.parse(url).host.orEmpty().lowercase().trimEnd('.')}.getOrDefault("")
    fun match(host:String,rule:String):Boolean=host==rule||host.endsWith("."+rule)
    fun blocked(requestUrl:String,topHost:String,settings:AppSettings):Boolean {
        if(!settings.adBlock||topHost.isBlank()||settings.allowedSites().matches(topHost))return false
        val uri=Uri.parse(requestUrl)
        val host=uri.host.orEmpty().lowercase().trimEnd('.')
        if(host.isBlank())return false
        val external=!match(host,topHost)&&!match(topHost,host)
        val path=uri.encodedPath.orEmpty()+ (uri.encodedQuery?.let{"?$it"}?:"")
        val suffixes=generateSequence(host){it.substringAfter('.', "").takeIf{suffix->suffix.contains('.')}}.toList()
        var denied=false
        for(profile in FilterProfile.entries){
            if(!settings.filterEnabled(profile))continue
            val rules=cache[profile]?.domains?:continue
            for(suffix in suffixes)for(rule in rules[suffix].orEmpty()){
                // Avoid blocking the site's own entire host; explicit path rules may still apply.
                if(!external&&rule.path.isEmpty()&&!rule.exception)continue
                if(rule.matches(path,external)){if(rule.exception)return false;denied=true}
            }
        }
        return denied || (external && (suffixes.any { it in builtIn } ||
            settings.blockedSites().matches(host)))
    }
    fun response()=WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(ByteArray(0)))
}

// Apply a conservative subset of ordinary CSS hiding rules, never scriptlets.
internal data class CosmeticRule(val domains:List<String>,val selector:String,val exception:Boolean) {
    fun applies(host:String):Boolean {
        val positive=domains.filterNot{it.startsWith("~")}
        val negative=domains.filter{it.startsWith("~")}.map{it.removePrefix("~")}
        fun matches(domain:String)=host==domain||host.endsWith("."+domain)
        return negative.none(::matches)&&(positive.isEmpty()||positive.any(::matches))
    }
}
internal fun parseCosmeticRule(line:String):CosmeticRule?{
    val exception=line.contains("#@#")
    val marker=if(exception)"#@#" else "##"
    if(!line.contains(marker))return null
    val domains=line.substringBefore(marker).split(',').map{it.trim().lowercase()}.filter{it.isNotEmpty()}
    if(domains.any{!it.removePrefix("~").matches(Regex("[a-z0-9.-]+"))})return null
    val selector=line.substringAfter(marker).trim()
    if(selector.isEmpty()||selector.length>180||selector.contains(':')||selector.contains(',')||
        selector.any{it in "{};@<>"||it.isISOControl()}||selector.startsWith("+")||selector.startsWith("^"))return null
    // Only class/id selectors and narrowly scoped attribute selectors. No plain video/body hiding.
    if(!selector.contains('.')&&!selector.contains('#')&&!selector.contains('['))return null
    if(selector.contains("url(",true))return null
    return CosmeticRule(domains,selector,exception)
}
