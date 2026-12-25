package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class NetworkPolicyTest {
    @Test fun hostnamesAreNormalizedAndNeverContainCredentials() {
        assertEquals("vpn.example.org", networkHost(" VPN.Example.org "))
        listOf("", "https://vpn.org", "user@vpn.org", "vpn.org:500", "example.org/path",
            "vpn..org", "127.0.0.1", "bad name.test", "localhost", "a".repeat(64) + ".org",
            "vpn.org\nsecond.org").forEach {
            assertTrue(it, runCatching { networkHost(it) }.isFailure)
        }
    }

    @Test fun missingOrMalformedLoginIsRejected() {
        checkVpnLogin("me@example.org", "user", " p @ ss ")
        assertTrue(runCatching { checkVpnLogin("", "user", "test") }.isFailure)
        assertTrue(runCatching { checkVpnLogin("id", "user\nname", "test") }.isFailure)
        assertTrue(runCatching { checkVpnLogin("id", "user", " ") }.isFailure)
    }

    @Test fun resolverChoiceNeverClaimsAVpnConnection() {
        val plain = NetworkStatus(Route.ONLINE)
        assertEquals("System", plain.badge("Off"))
        assertEquals("Auto", plain.badge("Default"))
        assertEquals("DNS first", plain.badge("Increased"))
        assertEquals("DNS max", plain.badge("Max"))
        assertEquals("Private DNS", plain.copy(privateDns = "dns.example.org").badge("Off"))
        assertEquals("VPN on", plain.copy(vpn = true).badge("Max"))
        assertEquals("Offline", NetworkStatus(Route.OFFLINE).badge("Max"))
        assertEquals("Unknown", NetworkStatus(Route.UNKNOWN).badge("Off"))
        assertTrue(NetworkStatus(Route.PORTAL).summary.contains("Sign-in required"))
    }
}
