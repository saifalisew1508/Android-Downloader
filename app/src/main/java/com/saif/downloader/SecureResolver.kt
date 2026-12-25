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
// This probe asks only for example.com A. Check the echoed question, answer
// owner and all declared record boundaries before reporting success.
internal fun validAnswer(bytes: ByteArray): Boolean {
    if (bytes.size !in (resolverQuestion.size + 16)..65535) return false
    fun octet(i: Int) = bytes[i].toInt() and 255
    fun word(i: Int) = (octet(i) shl 8) or octet(i + 1)
    if (word(0) != 0 || (word(2) and 0xfa4f) != 0x8000 || word(4) != 1 || word(6) == 0) return false
    for (i in 12 until resolverQuestion.size) if (bytes[i] != resolverQuestion[i]) return false

    var cursor = resolverQuestion.size
    var found = false
    val answers = word(6)
    repeat(answers + word(8) + word(10)) { record ->
        var offset = cursor
        var end = -1
        var jumps = 0
        var length = 0
        var matches = true
        while (true) {
            if (offset >= bytes.size) return false
            val label = octet(offset)
            if (label >= 192) {
                if (offset + 1 >= bytes.size || ++jumps > 16) return false
                val target = word(offset) and 0x3fff
                if (target !in 12 until offset) return false
                if (end < 0) end = offset + 2
                offset = target
                continue
            }
            if (label > 63 || offset + label >= bytes.size || length + label + 1 > 255) return false
            for (i in 0..label) {
                val pos = 12 + length++
                if (pos >= resolverQuestion.size - 4 || resolverQuestion[pos] != bytes[offset + i]) matches = false
            }
            offset += label + 1
            if (label == 0) break
        }
        cursor = if (end < 0) offset else end
        if (cursor + 10 > bytes.size) return false
        val size = word(cursor + 8)
        if (cursor + 10 + size > bytes.size) return false
        if (record < answers && matches && length == resolverQuestion.size - 16 &&
            word(cursor) == 1 && word(cursor + 2) == 1 && size == 4) found = true
        cursor += 10 + size
    }
    return found && cursor == bytes.size
}

internal fun checkResolver(endpoint:String){
    val c=URI(resolverUrl(endpoint)).toURL().openConnection() as HttpsURLConnection
    try{
        c.useCaches=false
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
