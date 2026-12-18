package com.saif.downloader
import org.junit.Assert.*
import org.junit.Test
class StreamPlaylistTest {
    @Test fun resolvesMuxedVod(){
        val p=parseClearVodHls("#EXTM3U\n#EXTINF:4,\na.ts\n#EXTINF:4,\nb.ts\n#EXT-X-ENDLIST","https://example.org/path/list.m3u8")
        assertEquals(listOf("https://example.org/path/a.ts","https://example.org/path/b.ts"),p.segments)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsLive(){
        parseClearVodHls("#EXTM3U\n#EXTINF:4,\na.ts","https://example.org/list.m3u8")
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsEncrypted(){
        parseClearVodHls("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=key\n#EXTINF:4,\na.ts\n#EXT-X-ENDLIST","https://example.org/list.m3u8")
    }
}
