package com.saif.downloader
import org.junit.Assert.*
import org.junit.Test
class PlaybackMetadataTest {
    @Test fun trailingSlashFormat(){
        assertEquals("mp4",mediaSuffix("https://example.org/files/video.mp4/?a=b"))
        assertTrue(isVideoRequest("https://example.org/files/video.mp4/"))
        assertFalse(isVideoRequest("https://example.org/thumbnail.jpg"))
        assertEquals(1080,normalizedHeight(1081)!!)
    }
    @Test fun privacySafeOrigin(){
        assertEquals("https://example.org/",publicOrigin("https://example.org/private?q=token"))
        assertNull(publicOrigin("file:///data/file"))
        assertFalse(MediaRequestContext("https://example.org/","bad\r\nheader").headers().containsKey("User-Agent"))
    }
}
