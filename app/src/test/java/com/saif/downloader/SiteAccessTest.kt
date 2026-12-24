package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class SiteAccessTest {
    @Test fun exactSecureOrigins(){
        assertEquals("https://example.com",secureOrigin("https://EXAMPLE.com:443/path?q=1#page"))
        assertNotEquals(secureOrigin("https://example.com:8443"),secureOrigin("https://example.com"))
        assertNotEquals(secureOrigin("https://sub.example.com"),secureOrigin("https://example.com"))
        listOf(null,"","file:///tmp/a","https://example.org@evil.com","http://example.com","data:text/html,test","https://").forEach{
            assertNull(secureOrigin(it))
        }
    }
}
