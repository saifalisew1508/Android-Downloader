package com.saif.downloader

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

internal data class StoreEntry(val slug:String,val name:String,val summary:String,
    val id:String="",val download:String="",val icon:String?=null,val version:String="",val author:String="")
internal data class StorePage(val entries:List<StoreEntry>,val more:Boolean)

internal object ExtensionCatalog {
    private const val api="https://addons.mozilla.org/api/v5/addons"
    private const val featured="https://raw.githubusercontent.com/saifalisew1508/Velox/main/app/src/main/assets/extensions.tsv"
    private val validSlug=Regex("[a-zA-Z0-9_-]{1,100}")
    fun signedSource(link:String):Boolean=runCatching{
        val u=URI(link)
        u.scheme=="https" && u.host=="addons.mozilla.org" && u.port==-1 && u.userInfo==null &&
            u.path.contains("/downloads/") && u.path.endsWith(".xpi",true) && u.normalize()==u
    }.getOrDefault(false)
    fun picks(raw:String)=raw.lineSequence().take(200).mapNotNull{line->
        val cols=line.split('\t')
        if(cols.size!=3||!validSlug.matches(cols[0])||cols[1].isBlank())null
        else StoreEntry(cols[0],cols[1].take(80),cols[2].take(100))
    }.distinctBy{it.slug}.toList()
    private fun JSONObject.label(key:String):String{
        val obj=optJSONObject(key)
        val value=if(obj==null)optString(key)else obj.optString("en-US").ifBlank{
            obj.keys().asSequence().firstOrNull()?.let{obj.optString(it)}.orEmpty()
        }
        return value.takeUnless{it=="null"}.orEmpty().trim()
    }
    private fun entry(row:JSONObject):StoreEntry?{
        val slug=row.label("slug")
        val id=row.label("guid")
        val name=row.label("name")
        if(!validSlug.matches(slug)||id.isBlank()||name.isBlank()||row.label("type")!="extension")return null
        val version=row.optJSONObject("current_version")?:return null
        val compat=version.optJSONObject("compatibility")
        if(compat!=null && compat.isNull("android"))return null
        val file=version.optJSONObject("file")?:return null
        val url=file.label("url")
        if(!signedSource(url)||file.optBoolean("is_disabled"))return null
        val image=row.label("icon_url").takeIf{it.startsWith("https://")}
        return StoreEntry(slug,name.take(96),row.label("summary").take(240),id,url,image,
            version.label("version").take(32),row.optJSONArray("authors")?.optJSONObject(0)?.label("name").orEmpty().take(72))
    }
    fun parse(raw:String):StorePage{
        val json=JSONObject(raw)
        val data=json.getJSONArray("results")
        return StorePage((0 until data.length()).mapNotNull{data.optJSONObject(it)?.let(::entry)}
            .distinctBy{it.id},json.label("next").isNotEmpty())
    }
    private fun read(address:String):String{
        val c=URL(address).openConnection() as HttpURLConnection
        try{
            c.connectTimeout=6500;c.readTimeout=9500;c.instanceFollowRedirects=false
            c.setRequestProperty("Accept","application/json, text/plain")
            if(c.responseCode!=200)throw java.io.IOException("Catalog returned HTTP "+c.responseCode)
            return c.inputStream.bufferedReader().use{input->
                val buffer=CharArray(8192)
                buildString{
                    while(true){
                        val n=input.read(buffer)
                        if(n<0)break
                        require(length+n<=3_000_000)
                        append(buffer,0,n)
                    }
                }
            }
        }finally{c.disconnect()}
    }
    fun url(query:String,page:Int):String{
        require(page>0)
        val q=query.trim().take(100)
        return "$api/search/?app=android&appversion=162.0&type=extension&lang=en-US&page_size=30&page=$page"+
            if(q.isEmpty())"" else "&q="+URLEncoder.encode(q,"UTF-8")
    }
    internal fun explore(query:String,page:Int)=read(url(query,page))
    private fun cache(c:Context)=c.getSharedPreferences("velox_store",0)
    fun cached(c:Context,curated:Boolean):StorePage{
        val prefs=cache(c)
        if(!curated)runCatching{parse(prefs.getString("first","").orEmpty())}.getOrNull()?.let{return it}
        val raw=prefs.getString("picks",null)?:c.assets.open("extensions.tsv").bufferedReader().use{it.readText()}
        return StorePage(picks(raw),false)
    }
    fun load(c:Context,curated:Boolean,query:String,page:Int):StorePage{
        val raw=if(curated)read(featured) else explore(query,page)
        val result=if(curated)StorePage(picks(raw).also{require(it.isNotEmpty())},false)else parse(raw)
        if(query.isBlank()&&page==1&&result.entries.isNotEmpty()&&raw.length<600000)
            cache(c).edit().putString(if(curated)"picks" else "first",raw).apply()
        return result
    }
    fun resolve(item:StoreEntry):StoreEntry{
        if(signedSource(item.download))return item
        require(validSlug.matches(item.slug))
        val data=JSONObject(read("$api/addon/${item.slug}/?app=android&appversion=162.0&lang=en-US"))
        return requireNotNull(entry(data))
    }
}
