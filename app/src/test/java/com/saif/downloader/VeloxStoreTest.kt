package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class VeloxStoreTest {
    private val signed="https://addons.mozilla.org/firefox/downloads/file/123/example.xpi"
    private val item="""{"slug":"example","guid":"a@example.test","type":"extension","name":{"en-US":"Example"},
        "current_version":{"version":"1","compatibility":{"android":{"min":"120"}},
        "file":{"url":"$signed"}}}"""

    @Test fun catalogUsesAndroidPackagesAndLocalNames(){
        val desktop=item.replace("android","firefox").replace("a@example","b@example")
        val page=ExtensionCatalog.parse("""{"results":[$item,$item,$desktop],"next":"page2"}""")
        assertEquals("Example",page.entries.single().name)
        assertEquals(signed,page.entries.single().download)
        assertTrue(page.more)
        assertFalse(ExtensionCatalog.parse("""{"results":[],"next":null}""").more)
    }
    @Test fun restrictsSignedPackageOrigin(){
        assertTrue(ExtensionCatalog.signedSource(signed))
        assertFalse(ExtensionCatalog.signedSource(signed.replace("org/","org.evil.test/")))
        assertFalse(ExtensionCatalog.signedSource(signed.replace("https","http")))
        assertFalse(ExtensionCatalog.signedSource("file:///tmp/addon.xpi"))
        assertFalse(ExtensionCatalog.signedSource("https://addons.mozilla.org/downloads/x.zip"))
    }
    @Test fun curatedListDoesNotAcceptPackageUrls(){
        val rows=ExtensionCatalog.picks("valid\tName\tSummary\nhttps://host/file.xpi\tUnknown\tBad\nvalid\tOther\tDuplicate")
        assertEquals("valid",rows.single().slug)
    }
    @Test fun searchDoesNotChangeFilters(){
        val url=ExtensionCatalog.url("page &app=other",2)
        assertTrue(url.contains("app=android"))
        assertTrue(url.endsWith("page=2&q=page+%26app%3Dother"))
    }
    @Test fun liveAndroidCatalogWhenAvailable(){
        org.junit.Assume.assumeTrue(System.getenv("GITHUB_ACTIONS")=="true")
        val response=try{ExtensionCatalog.explore("",1)}catch(e:java.io.IOException){
            println("Catalog connection unavailable: "+e.message)
            org.junit.Assume.assumeNoException(e);return
        }
        val result=ExtensionCatalog.parse(response)
        assertTrue(result.entries.isNotEmpty())
        println("Android catalog matched ${result.entries.size} signed-package links")
    }
    @Test fun openerSurvivesTabReordering(){
        val tabs=listOf("other" to false,"origin" to false,"child" to false)
        assertEquals(BackTarget.OPENER,backTarget(false,"origin",false,tabs.reversed()))
        assertEquals(BackTarget.HISTORY,backTarget(true,"origin",false,tabs))
        assertEquals(BackTarget.HOME,backTarget(false,"origin",false,tabs.take(1)))
        assertEquals(BackTarget.HOME,backTarget(false,"origin",true,tabs))
        assertEquals(BackTarget.HOME,backTarget(false,null,false,tabs))
    }
    @Test fun clearGlassHasNoTint(){
        for(opacity in listOf(.48f,.74f,1f)){
            assertEquals(0f,glassFill(100f,opacity),0f)
            assertEquals(opacity/2,glassFill(50f,opacity),.00001f)
            assertEquals(opacity,glassFill(0f,opacity),0f)
        }
    }
}
