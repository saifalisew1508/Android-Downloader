package com.saif.downloader
import org.junit.Assert.*
import org.junit.Test
class StreamPlaylistTest {
    @Test fun checkpointMustMatchPlaylistAndFile(){
        val a=listOf("init","a","b","c")
        assertNotEquals(playlistIdentity(a),playlistIdentity(a.reversed()))
        assertEquals(3,resumeIndex(true,3,4,156L,156L))
        assertEquals(0,resumeIndex(false,3,4,156L,156L))
        assertEquals(0,resumeIndex(true,3,4,156L,100L))
        assertEquals(0,resumeIndex(true,4,4,156L,156L))
    }
    @Test fun parallelSegmentsKeepPlaylistOrder()=kotlinx.coroutines.runBlocking{
        val a=listOf("3","2","1")
        assertEquals(a,orderedBatch(a){kotlinx.coroutines.delay(it.toLong()*10);it})
    }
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
