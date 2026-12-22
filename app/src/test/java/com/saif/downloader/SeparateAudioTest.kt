package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class SeparateAudioTest {
    private val base="https://cdn.test/v/master.m3u8"
    private val master="""#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="lang",NAME="A, one",URI="other.m3u8"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="lang",NAME="B",DEFAULT=YES,URI="../selected.m3u8?a=1,b=2"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="inside",NAME="C"
#EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS="avc1.1,mp4a.2",RESOLUTION=720x1280,AUDIO="lang"
720.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=500000,AUDIO="inside"
embedded.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=400000,AUDIO="absent"
missing.m3u8"""
    @Test fun matchesOnlyTheSelectedGroup(){
        val rows=parseHls(master,base)!!.variants
        assertEquals("720p",rows.first().label)
        assertEquals("https://cdn.test/selected.m3u8?a=1,b=2",rows.first().audioUrl)
        assertNull(rows[1].audioUrl)
        assertFalse(rows[1].audioMissing)
        assertTrue(rows[2].audioMissing)
        assertTrue(parseHls(master.replace("../selected","http://bad.test/track"),base)!!.variants.first().audioMissing)
    }
    @Test fun displayOrderPrioritizesUsableAudio(){
        val rows=parseHls(master.replace("../selected","http://bad.test/track"),base)!!.variants
        assertEquals("https://cdn.test/v/embedded.m3u8",rows.qualityOrder().first().url)
        assertTrue(rows.first().audioMissing)
        assertEquals(listOf(800000L,500000L,400000L),rows.reversed().map{it.copy(audioMissing=false)}.qualityOrder().map{it.bandwidth})
    }
    @Test fun removesChildrenButKeepsUnrelatedVideos(){
        val parent=parseHls(master,base)!!
        val child=parent.variants.first()
        val other=MediaLinkResult("https://cdn.test/movie.mp4","Video")
        assertEquals(listOf(parent,other),groupSources(listOf(parent,MediaLinkResult(child.url!!,"HLS"),
            MediaLinkResult(child.audioUrl!!,"HLS"),other)))
    }
    @Test(expected=IllegalArgumentException::class) fun encryptedAudioIsRejected(){
        parseClearVodHls("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key?METHOD=NONE\"\n#EXTINF:1,\na.ts\n#EXT-X-ENDLIST",base)
    }
    @Test fun explicitAndImplicitByteRanges(){
        val raw="""#EXTM3U
#EXT-X-MAP:URI="movie.mp4",BYTERANGE="40@0"
#EXTINF:4,
#EXT-X-BYTERANGE:20@40
movie.mp4
#EXTINF:5,
#EXT-X-BYTERANGE:15
movie.mp4
#EXT-X-ENDLIST"""
        val playlist=parseClearVodHls(raw,base)
        assertEquals(listOf(0L..39L,40L..59L,60L..74L),playlist.ordered().map{it.range})
        assertTrue(runCatching{parseClearVodHls(raw.replace("15\nmovie","15\nother"),base)}.isFailure)
        assertTrue(runCatching{parseClearVodHls(raw.replace("20@40","0@40"),base)}.isFailure)
    }
}
