package com.saif.downloader

import org.json.*
import org.junit.Assert.*
import org.junit.Test

class ReleaseInfoTest{
    @Test fun compare(){
        assertTrue(isUpgrade("0.9.2","0.10.0"))
        for(v in listOf("0.33.0","0.30.0","0.39.0-beta","...","0.34"))assertFalse(isUpgrade("0.33.0",v))
    }
    @Test fun onlyCorrectBuild(){
        val file="Velox-0.34.0-android-arm64-v8a-test.apk"
        val asset=JSONObject().put("name",file).put("browser_download_url","$RELEASES_URL/download/v0.34.0/$file")
            .put("size",1000).put("state","uploaded").put("digest","sha256:"+"a".repeat(64))
        val info=JSONObject().put("tag_name","v0.34.0").put("assets",JSONArray().put(asset))
        fun parse(abi:String="arm64-v8a")=parseRelease(info,"0.33.0",abi)
        assertEquals("0.34.0",parse()?.version)
        assertTrue(runCatching{parse("x86_64")}.isFailure)
        info.put("prerelease",true)
        assertNull(parse())
        info.put("prerelease",false)
        asset.put("digest","")
        assertTrue(runCatching{parse()}.isFailure)
        asset.put("digest","sha256:"+"a".repeat(64)).put("browser_download_url","https://example.org/$file")
        assertTrue(runCatching{parse()}.isFailure)
    }
}
