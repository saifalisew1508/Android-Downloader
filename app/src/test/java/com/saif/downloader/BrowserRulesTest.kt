package com.saif.downloader
import org.junit.Test
import org.junit.Assert.*

class BrowserRulesTest {
    @Test fun hostOnly(){
        assertTrue(validDnsException("docs.example.org"))
        listOf("",".","bad..site","user@host","a,b","example.org:443","https://host","host/path").forEach{assertFalse(validDnsException(it))}
    }
    @Test fun preserveActiveAndManual(){
        assertTrue(keepRestoredTab(0,1,86400000,0))
        assertTrue(keepRestoredTab(1,0,86400000,0))
        assertFalse(keepRestoredTab(1,1,86400000,0))
        assertTrue(keepRestoredTab(1,7,86400000,0))
    }
    @Test fun dismissEitherWay(){
        assertTrue(shouldDismiss(-120f,300))
        assertTrue(shouldDismiss(120f,300))
        assertFalse(shouldDismiss(50f,300))
    }
}
