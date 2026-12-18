package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class MediaMetadataTest {
    @Test fun masterVariants() {
        val result=parseHls("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=854x480\nvideo/480.m3u8\n", "https://example.org/master.m3u8")!!
        assertEquals("480p",result.variants.single().label)
        assertEquals("https://example.org/video/480.m3u8",result.variants.single().url)
        assertEquals(900000L,result.variants.single().bandwidth!!)
    }
    @Test fun vodAndEncryption(){
        val result=parseHls("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=key\n#EXTINF:4.5,\na.ts\n#EXTINF:5.5,\nb.ts\n#EXT-X-ENDLIST", "https://example.org/one.m3u8")!!
        assertEquals(10.0,result.duration!!,0.001)
        assertTrue(result.isProtected)
        assertFalse(result.live)
    }
    @Test fun headersAndFormats(){
        assertEquals(2000L,lengthFromRange("bytes 0-0/2000")!!)
        assertNull(lengthFromRange("bytes 0-0/*"))
        assertEquals("HLS",mediaFormat("https://example.org/manifest","application/vnd.apple.mpegurl"))
        assertEquals("1:01",formatDuration(61.0))
        assertTrue(isMediaUrl("https://example.org/film.MP4?token=xyz"))
    }
}
