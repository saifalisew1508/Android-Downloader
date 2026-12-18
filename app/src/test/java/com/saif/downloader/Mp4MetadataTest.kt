package com.saif.downloader

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class Mp4MetadataTest {
    private fun box(type:String,payload:ByteArray):ByteArray =
        ByteBuffer.allocate(8+payload.size).putInt(8+payload.size).put(type.toByteArray(Charsets.US_ASCII)).put(payload).array()
    @Test fun readsFastStartMovieHeader(){
        val mvhd=ByteBuffer.allocate(20).apply{putInt(12,1000);putInt(16,5000)}.array()
        val tkhd=ByteBuffer.allocate(84).apply{putInt(76,1280 shl 16);putInt(80,720 shl 16)}.array()
        val handler=ByteBuffer.allocate(12).apply{position(8);put("vide".toByteArray())}.array()
        val data=box("ftyp",ByteArray(8))+box("moov",box("mvhd",mvhd)+box("trak",box("tkhd",tkhd)+box("mdia",box("hdlr",handler))))
        val metadata=readMp4Header(data,data.size)
        assertEquals(5.0,metadata.duration!!,0.0)
        assertEquals(1280,metadata.width!!)
        assertEquals(720,metadata.height!!)
        assertFalse(metadata.fragment)
    }
    @Test fun rejectsStandaloneFragment(){
        val data=box("styp",ByteArray(8))+box("moof",ByteArray(0))
        assertTrue(readMp4Header(data,data.size).fragment)
    }
    @Test fun formatUsesActualMimeNotRedirectSuffix(){
        assertEquals("MP4",displayMediaFormat(MediaLinkResult("https://example.test/redirect.php","Video",mime="video/mp4")))
    }
}
