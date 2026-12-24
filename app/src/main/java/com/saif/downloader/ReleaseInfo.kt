package com.saif.downloader

import org.json.JSONObject

internal const val RELEASES_URL="https://github.com/saifalisew1508/Velox/releases"
internal data class ReleaseInfo(val version:String,val url:String,val bytes:Long,val digest:String)

internal fun isUpgrade(current:String,next:String):Boolean {
    fun parse(s:String)=s.takeIf{it.matches(Regex("[0-9]{1,8}([.][0-9]{1,8}){2}"))}?.split('.')?.map(String::toInt)
    val old=parse(current)?:return false
    val fresh=parse(next)?:return false
    return fresh.zip(old).firstOrNull{it.first!=it.second}?.let{it.first>it.second}?:false
}

internal fun parseRelease(json:JSONObject,current:String,abi:String):ReleaseInfo?{
    val tag=json.getString("tag_name")
    val version=tag.removePrefix("v")
    if(json.optBoolean("draft")||json.optBoolean("prerelease")||tag!="v$version"||!isUpgrade(current,version))return null
    require(abi in setOf("arm64-v8a","armeabi-v7a","x86_64"))
    val name="Velox-$version-android-$abi-test.apk"
    val assets=json.getJSONArray("assets")
    val item=(0 until assets.length()).map{assets.getJSONObject(it)}.single{it.optString("name")==name}
    val url="$RELEASES_URL/download/$tag/$name"
    require(item.getString("browser_download_url")==url && item.optString("state")=="uploaded")
    val hash=item.getString("digest")
    require(hash.matches(Regex("sha256:[0-9a-f]{64}")))
    val size=item.getLong("size")
    require(size in 1L..536870912L)
    return ReleaseInfo(version,url,size,hash.substringAfter(':'))
}
