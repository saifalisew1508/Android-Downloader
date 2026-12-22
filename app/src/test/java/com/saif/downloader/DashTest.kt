package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class DashTest {
    private val base="https://cdn.test/v/movie.mpd"
    private val sample= requireNotNull(javaClass.getResourceAsStream("/velox-sample.mpd")).bufferedReader().use{it.readText()}
    private fun manifest(rep:String)= """<MPD mediaPresentationDuration="PT6S"><Period>
        <AdaptationSet mimeType="video/mp4"><Representation id="v" bandwidth="800000">$rep</Representation>
        </AdaptationSet></Period></MPD>"""

    @Test fun selectedQualitySurvivesManifestReload(){
        val info=DashDocument(sample,base).info
        assertEquals(listOf("360p","180p"),info.variants.map{it.label})
        assertEquals(listOf(576000L,316000L),info.variants.map{it.bandwidth})
        val fresh=DashDocument(sample,base)
        assertEquals("https://cdn.test/v/init-stream0.m4s",fresh.select(null).video.init?.url)
        val selected=fresh.select(info.variants.last().dashKey)
        assertEquals("https://cdn.test/v/init-stream1.m4s",selected.video.init?.url)
        assertEquals("https://cdn.test/v/chunk-stream1-00004.m4s",selected.video.parts.last().url)
        assertEquals(5,selected.audio?.parts?.size)
        assertTrue(runCatching{fresh.select("missing")}.isFailure)
    }
    @Test fun acceptsFullFilesAndSegmentRanges(){
        val plan=DashDocument(manifest("<BaseURL>../clip.mp4</BaseURL>"),base).select(null)
        assertNull(plan.audio)
        assertEquals("https://cdn.test/clip.mp4",plan.video.parts.single().url)
        val list="""<BaseURL>clip.mp4</BaseURL><SegmentList><Initialization range="0-9"/>
            <SegmentURL mediaRange="10-29"/><SegmentURL mediaRange="30-49"/></SegmentList>"""
        assertEquals(listOf(0L..9L,10L..29L,30L..49L),
            DashDocument(manifest(list),base).select(null).video.ordered().map{it.range})
    }
    @Test fun finiteTimeBasedTimeline(){
        val template="""<SegmentTemplate timescale="10" media="part-${'$'}Time${'$'}.m4s">
            <SegmentTimeline><S d="20" r="-1"/></SegmentTimeline></SegmentTemplate>"""
        val track=DashDocument(manifest(template),base).select(null).video
        assertEquals(listOf("part-0.m4s","part-20.m4s","part-40.m4s"),track.parts.map{it.url.substringAfterLast('/')})
        assertTrue(runCatching{DashDocument(manifest(template.replace("-1","30001")),base).select(null)}.isFailure)
    }
    @Test fun rejectsUnavailableOrUnsafePresentations(){
        val one=manifest("<BaseURL>file.mp4</BaseURL>")
        listOf(one.replace("<MPD ","<MPD type=\"dynamic\" "),one.replace("<BaseURL>","<ContentProtection/><BaseURL>"),
            "<!DOCTYPE MPD>"+one,one.replace("file.mp4","file:///private"),one.replace("file.mp4","http://cdn.test/clip")).forEach{
            assertTrue(runCatching{DashDocument(it,base).select(null)}.isFailure)
        }
    }
    @Test fun directFileNamingAndIncompleteResponses(){
        assertEquals("Episode. Part 2.mp4",responseFileName("Episode. Part 2","video/mp4",base,null,"video/mp4"))
        assertEquals("Track.m4a",responseFileName("download.bin","audio/mp4",base,"attachment; filename=\"Track.mp4\"","application/octet-stream"))
        assertNull(fullFileRange("bytes 0-8/10"))
        assertEquals(10L,fullFileRange("bytes 0-9/10"))
    }
}
