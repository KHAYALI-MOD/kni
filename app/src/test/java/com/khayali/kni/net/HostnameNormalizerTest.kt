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
}
