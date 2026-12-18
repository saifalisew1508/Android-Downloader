package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class DownloadInfoTest {
    @Test fun validatesLinks() {
        assertEquals("https://example.org/file.mp4", validatedUrl(" https://example.org/file.mp4 "))
        assertNull(validatedUrl("file:///etc/passwd"))
        assertNull(validatedUrl("https://"))
        assertNull(validatedUrl("https://user:pass@example.org/file"))
        assertNull(validatedUrl("invalid text"))
    }
    @Test fun categorizesMedia() {
        assertEquals(MediaKind.VIDEO, kindOf("clip.MP4", null))
        assertEquals(MediaKind.AUDIO, kindOf("file", "audio/mpeg"))
        assertEquals(MediaKind.DOCUMENT, kindOf("book.pdf", "application/pdf"))
        assertEquals(MediaKind.OTHER, kindOf("archive.zip", null))
    }
    @Test fun sanitizesFileNames() {
        assertEquals("a_b.mp4", safeFileName("a/b.mp4"))
        assertEquals("download", safeFileName(".."))
    }
}
