package com.saif.downloader

import android.app.DownloadManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CoreFeaturesTest {
    @Test fun roundTripAndMerge() {
        val a = "https://example.org/path?q=one&b=two#section"
        val b = "https://example.org/नमस्ते"
        val original = LinkBackup(listOf(a),listOf(b))
        val copy = readLinks(original.encode().inputStream())
        assertEquals(original,copy)
        assertEquals(LinkBackup(listOf(a,b),listOf(b,a)), copy.merge(LinkBackup(listOf(b,a),listOf(a,b))))
        assertEquals(copy,copy.merge(copy))
    }

    @Test fun rejectUnsafeOrOversizedBackup() {
        for (row in listOf("bookmark\tjavascript:alert(1)", "shortcut\tfile:///etc/test",
            "bookmark\thttps://user:pw@example.org", "history\thttps://example.org", "shortcut\tbad")) {
            val raw = "Velox links v1\nbookmark\thttps://example.org\n$row\n"
            assertTrue(runCatching { readLinks(raw.byteInputStream()) }.isFailure)
        }
        assertTrue(runCatching { readLinks(ByteArray(2097153).inputStream()) }.isFailure)
        assertTrue(runCatching { readLinks("Velox links v2\n".byteInputStream()) }.isFailure)
        assertTrue(runCatching { LinkBackup(emptyList(), List(101) { "https://example.org/$it" }).encode() }.isFailure)
    }

    @Test fun matchingAndBatchScope() {
        val a = Transfer(-1, "Zed.mp4","https://media.example.org/v?token=secret","video/mp4",
            DownloadManager.STATUS_RUNNING,0,20,-1,speed=4000)
        val b = a.copy(id=-2,name="Alpha.mp4",status=DownloadManager.STATUS_PAUSED,total=200,speed=0)
        val c = a.copy(id=3,name="Other.pdf",mime="application/pdf",total=100,speed=40)
        val rows = listOf(a,b,c)
        assertEquals(listOf(b,c,a), rows.matchingTransfers("","All","All types",TransferSort.SIZE))
        assertEquals(listOf(a,c,b), rows.matchingTransfers("","All","All types",TransferSort.SPEED))
        assertEquals(listOf(b,a), rows.matchingTransfers("MEDIA.EXAMPLE","All","Video",TransferSort.NAME))
        assertTrue(rows.matchingTransfers("secret","All","All types",TransferSort.DEFAULT).isEmpty())
        assertEquals(listOf(-1L),rows.batchIds(false))
        val paused = rows.matchingTransfers("alpha","Paused","Video",TransferSort.DEFAULT)
        assertEquals(listOf(-2L),paused.batchIds(true))
        assertTrue(paused.batchIds(false).isEmpty())
        assertTrue(rows.matchingTransfers("","Queued","All types",TransferSort.DEFAULT).isEmpty())
    }

    @Test fun checkCompatibilityBeforeDownload() {
        val hash = "a".repeat(64)
        val name = "Velox-0.40.0-android-arm64-v8a-test.apk"
        val assets = JSONArray()
        val info = JSONObject().put("tag_name","v0.40.0").put("assets",assets)
        fun checkBuild() = compatibleRelease(info,"0.39.0","arm64-v8a",setOf(hash))
        assertTrue(runCatching { checkBuild() }.exceptionOrNull() is MissingAndroidBuild)
        assets.put(JSONObject().put("name",name).put("state","uploaded").put("size",1000)
            .put("browser_download_url","$RELEASES_URL/download/v0.40.0/$name").put("digest","sha256:$hash"))
        assertNotNull(checkBuild())
        val marker = "<!-- velox-android-cert:$hash -->"
        info.put("body","Notes\n$marker\nDownloads")
        assertNotNull(checkBuild())
        info.put("body",marker.replace(hash,"b".repeat(64)))
        assertTrue(runCatching { checkBuild() }.exceptionOrNull() is SignerMismatch)
        info.put("body","$marker\n$marker")
        assertTrue(runCatching { checkBuild() }.isFailure)
        assertNull(compatibleRelease(info,"0.40.0","arm64-v8a",emptySet()))
    }
}
