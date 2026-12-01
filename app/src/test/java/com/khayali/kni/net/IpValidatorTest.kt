package com.khayali.kni.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IpValidatorTest {
    @Test fun acceptsValidIpv4() {
        assertTrue(IpValidator.isValidIp("192.0.2.10"))
        assertTrue(IpValidator.isValidIp("0.0.0.0"))
        assertTrue(IpValidator.isValidIp("255.255.255.255"))
    }

    @Test fun rejectsMalformedIpv4AndHostnames() {
        assertFalse(IpValidator.isValidIp("256.1.1.1"))
        assertFalse(IpValidator.isValidIp("192.168.1"))
        assertFalse(IpValidator.isValidIp("192.168.001.1"))
        assertFalse(IpValidator.isValidIp("example.com"))
    }

    @Test fun acceptsValidIpv6() {
        assertTrue(IpValidator.isValidIp("2001:db8::1"))
        assertTrue(IpValidator.isValidIp("::1"))
        assertTrue(IpValidator.isValidIp("::ffff:192.0.2.1"))
    }

    @Test fun rejectsMalformedIpv6AndScopeIds() {
        assertFalse(IpValidator.isValidIp("2001:db8:::1"))
        assertFalse(IpValidator.isValidIp("host:name"))
        assertFalse(IpValidator.isValidIp("fe80::1%wlan0"))
    }
}
