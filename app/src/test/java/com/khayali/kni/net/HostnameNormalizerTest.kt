package com.khayali.kni.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HostnameNormalizerTest {
    @Test fun lowercasesAndRemovesTrailingDot() {
        assertEquals("api.example.com", HostnameNormalizer.normalize(" API.Example.COM. "))
    }

    @Test fun rejectsUrlAndIpValues() {
        assertThrows(IllegalArgumentException::class.java) {
            HostnameNormalizer.normalize("https://api.example.com/path")
        }
        assertThrows(IllegalArgumentException::class.java) {
            HostnameNormalizer.normalize("192.0.2.1")
        }
    }

    @Test fun normalizesWildcardPattern() {
        assertEquals("*.example.com", HostnameNormalizer.normalizePattern(" *.Example.COM. "))
    }

    @Test fun wildcardMatchesSubdomainsButNotApexOrSuffixLookalikes() {
        assertEquals(true, HostnameNormalizer.wildcardMatches("api.example.com", "*.example.com"))
        assertEquals(true, HostnameNormalizer.wildcardMatches("v2.api.example.com", "*.example.com"))
        assertEquals(false, HostnameNormalizer.wildcardMatches("example.com", "*.example.com"))
        assertEquals(false, HostnameNormalizer.wildcardMatches("example.com.attacker.invalid", "*.example.com"))
    }

}