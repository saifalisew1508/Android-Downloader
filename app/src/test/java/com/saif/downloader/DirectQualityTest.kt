package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class DirectQualityTest {
    private val current=MediaLinkResult("https://cdn.test/b.mp4","Video",width=810,height=1440,
        duration=2174.0,bytes=1089000000L,playerFile=true,playerGroup="one")
    private val previous=current.copy(url="https://cdn.test/a.mp4",width=608,height=1080,
        bytes=670000000L,thumbnail="https://cdn.test/cover.jpg",thumbnailFrame="frame")

    @Test fun portraitLabelsMatchPlayerHeight(){
        assertEquals("1440p",current.fileVariant().label)
        assertEquals("810 × 1440",current.fileVariant().resolution)
        assertEquals("1080p",previous.fileVariant().label)
        assertEquals("720p",current.copy(width=1280,height=720).fileVariant().label)
        assertEquals("810p",current.copy(width=1440,height=810).fileVariant().label)
        assertEquals("720p",current.copy(sourceQuality=720).fileVariant().label)
    }

    @Test fun switchSharesArtworkButKeepsTwoDistinctFiles(){
        val card=fileCards(listOf(previous,current),current.url).single()
        assertEquals(current.url,card.primary.url)
        assertEquals("frame",card.primary.thumbnailFrame)
        assertEquals(previous.thumbnail,card.primary.thumbnail)
        assertEquals(listOf(current.url,previous.url),card.choices.map{it.fileVariant().url})
        assertEquals(listOf(current.bytes,previous.bytes),card.choices.map{it.bytes})
        assertNotEquals(current.fileVariant().bandwidth,previous.fileVariant().bandwidth)
    }

    @Test fun unrelatedClipsDoNotShareImages(){
        listOf(previous.copy(playerGroup="other"),previous.copy(duration=92.0),
            previous.copy(width=1920),previous.copy(playerGroup=null),previous.copy(playerFile=false),
            previous.copy(width=810,height=1440)).forEach{other->
            val cards=fileCards(listOf(current,other),current.url)
            assertEquals(2,cards.size)
            assertNull(cards.first().primary.thumbnailFrame)
        }
    }
}
