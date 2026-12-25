package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class SiteRulesTest {
    @Test fun matchesClosestParentOnlyAtLabelBoundaries() {
        val rules = SiteRules("Example.org\nshop.example.org\n\n")
        assertEquals("shop.example.org", rules.matchingDomain("US.shop.example.org."))
        assertTrue(rules.matches("example.org"))
        assertFalse(rules.matches("notexample.org"))
        assertFalse(rules.matches("example.org.other"))
        assertFalse(rules.matches(""))
    }

    @Test fun reusesRulesUntilStoredTextChanges() {
        val index = SiteRuleIndex()
        val first = index.read("ads.test")
        assertSame(first, index.read("ads.test"))
        assertFalse(index.read("").matches("ads.test"))
        assertTrue(index.read("other.test").matches("img.other.test"))
        assertTrue(first.matches("ads.test"))
    }

    @Test fun connectionProblemsTakePriorityOverConfiguredDns() {
        val status = NetworkStatus(Route.PORTAL, link = "Wi-Fi", metered = true)
        assertEquals("Wi-Fi · Metered", status.details)
        assertEquals("Sign in", status.badge("Max"))
        assertEquals("Limited", status.copy(route = Route.LIMITED, vpn = true).badge("Max"))
        assertNull(NetworkStatus(Route.OFFLINE).details)
    }
}
