package com.saif.downloader

import java.net.URI
import javax.net.ssl.HttpsURLConnection

internal val secureResolvers=linkedMapOf(
    "Cloudflare (1.1.1.1)" to "https://cloudflare-dns.com/dns-query",
    "Google Public DNS" to "https://dns.google/dns-query",
    "AdGuard" to "https://dns.adguard-dns.com/dns-query",
    "Quad9" to "https://dns.quad9.net/dns-query",
    "CleanBrowsing Family" to "https://doh.cleanbrowsing.org/doh/family-filter/",
    "OpenDNS" to "https://doh.opendns.com/dns-query",
    "NextDNS" to "https://dns.nextdns.io/"
)

internal fun resolverUrl(raw:String):String{
    val url=raw.trim().removeSuffix("{?dns}")
    val uri=runCatching{URI(url)}.getOrNull()
    require(uri!=null && uri.scheme=="https" && !uri.host.isNullOrBlank() &&
        uri.rawUserInfo==null && uri.fragment==null && (uri.port==-1||uri.port in 1..65535) &&
        url.length<=2048 && url.none{it.isWhitespace()}){"Enter a valid HTTPS resolver URL without credentials or a fragment."}
    return url
}

// One IN A question for example.com, zero transaction ID for DoH caching.
internal val resolverQuestion=byteArrayOf(0,0,1,0,0,1,0,0,0,0,0,0,7,101,120,97,109,112,108,101,3,99,111,109,0,0,1,0,1)
internal fun validAnswer(bytes:ByteArray):Boolean{
    if(bytes.size<resolverQuestion.size+16 || bytes.size>65535)return false
    fun word(i:Int)=((bytes[i].toInt() and 255) shl 8) or (bytes[i+1].toInt() and 255)
    if(word(0)!=0 || (word(2) and 0xfa0f)!=0x8000 || word(4)!=1 ||
        !bytes.copyOfRange(12,resolverQuestion.size).contentEquals(resolverQuestion.copyOfRange(12,resolverQuestion.size)))return false
    var p=resolverQuestion.size
    repeat(word(6)){
        while(true){
            if(p>=bytes.size)return false
            val length=bytes[p++].toInt() and 255
            if(length==0)break
            if(length>=192){p++;break}
            if(length>63)return false
            p+=length
        }
        if(p+10>bytes.size)return false
        val len=word(p+8)
        if(p+10+len>bytes.size)return false
        if(word(p)==1 && word(p+2)==1 && len==4)return true
        p+=10+len
    }
    return false
}

internal fun checkResolver(endpoint:String){
    val c=URI(resolverUrl(endpoint)).toURL().openConnection() as HttpsURLConnection
    try{
        c.instanceFollowRedirects=false
        c.connectTimeout=5500
        c.readTimeout=5500
        c.requestMethod="POST"
        c.doOutput=true
        c.setRequestProperty("Content-Type","application/dns-message")
        c.setRequestProperty("Accept","application/dns-message")
        c.setFixedLengthStreamingMode(resolverQuestion.size)
        c.outputStream.use{it.write(resolverQuestion)}
        check(c.responseCode==200 && c.contentType?.substringBefore(';')?.trim().equals("application/dns-message",true))
        val buffer=ByteArray(65536)
        var size=0
        c.inputStream.use{input->
            while(size<buffer.size){
                val n=input.read(buffer,size,buffer.size-size)
                if(n<0)break
                size+=n
            }
        }
        check(validAnswer(buffer.copyOf(size)))
    }finally{c.disconnect()}
}
