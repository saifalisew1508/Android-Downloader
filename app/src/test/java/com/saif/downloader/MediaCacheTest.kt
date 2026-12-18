package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class MediaCacheTest {
    @Test fun reusesVerifiedResultAndInvalidatesNewQuality(){
        val cache=PageProbeCache()
        val source=MediaLinkResult("https://example.test/movie.mp4","Video",height=720,playback=true)
        cache.put(source,source.copy(verified=true,bytes=1234L))
        assertEquals(1234L,cache.get(source)?.bytes)
        assertTrue(cache.get(source.copy(title="Updated title"))!!.verified)
        assertNull(cache.get(source.copy(height=1080)))
        cache.clear()
        assertNull(cache.get(source))
    }
    @Test fun cachesFailureUntilExplicitRescan(){
        val cache=PageProbeCache()
        val source=MediaLinkResult("https://example.test/movie.mp4","Video")
        cache.put(source,source.copy(failure="HTTP 403"))
        assertEquals("HTTP 403",cache.get(source)?.failure)
        assertNull(cache.get(source.copy(url="https://example.test/new.mp4")))
    }
    @Test fun parsesRestrictedCosmeticRules(){
        assertTrue(parseCosmeticRule("example.test##.ad-banner")!!.applies("www.example.test"))
        assertFalse(parseCosmeticRule("example.test##.ad-banner")!!.applies("other.test"))
        assertTrue(parseCosmeticRule("example.test#@#.ad-banner")!!.exception)
        assertNull(parseCosmeticRule("example.test##+js(scriptlet)"))
        assertNull(parseCosmeticRule("example.test##.ad{color:red}"))
    }
}
