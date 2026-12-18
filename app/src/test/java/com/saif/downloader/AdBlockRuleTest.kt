package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class AdBlockRuleTest {
    @Test fun parsesHostAndException(){
        val rule=parseDomainRule("||ads.example.test^")!!
        assertEquals("ads.example.test",rule.domain)
        assertFalse(rule.exception)
        assertTrue(rule.matches("/media.mp4",true))
        assertTrue(parseDomainRule("@@||ads.example.test^")!!.exception)
    }
    @Test fun respectsThirdPartyAndPathBoundary(){
        val rule=parseDomainRule("||example.test/ads^\$third-party")!!
        assertTrue(rule.matches("/ads/video.mp4",true))
        assertFalse(rule.matches("/adsafe",true))
        assertFalse(rule.matches("/ads/video.mp4",false))
    }
    @Test fun skipsUnsupportedRules(){
        assertNull(parseDomainRule("example.test##.advert"))
        assertNull(parseDomainRule("||example.test^\$script"))
        assertNull(parseDomainRule("||example.test/ad*"))
    }
}
