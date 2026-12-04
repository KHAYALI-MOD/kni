package com.khayali.kni.net

import com.khayali.kni.db.TrafficEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class HostOverrideFailureSuggestionsTest {
    @Test
    fun suggestsExactHostnameAndPortWhenKniDnsReturnsNoAddress() {
        val result = HostOverrideFailureSuggestions.fromTraffic(
            record("KNI DNS profiles returned no A/AAAA address for api.example.com"),
        )
        assertNotNull(result)
        assertEquals(HostOverrideSuggestion("api.example.com", 443), result)
    }

    @Test
    fun suggestsForAndroidSystemResolverFailure() {
        val result = HostOverrideFailureSuggestions.fromTraffic(
            record("Android system resolver could not resolve cdn.example.net", hostname = "cdn.example.net", port = 8443),
        )
        assertEquals("Suggestion must preserve the traffic hostname and port: $result", HostOverrideSuggestion("cdn.example.net", 8443), result)
    }

    @Test
    fun doesNotSuggestForOrdinaryUpstreamConnectionFailure() {
        assertNull(
            HostOverrideFailureSuggestions.fromTraffic(
                record("Could not connect to api.example.com:443 (2 address attempt(s))"),
            ),
        )
    }

    @Test
    fun rejectsRowsThatAlreadyConnectedOrAreNotGatewayFailures() {
        assertNull(
            HostOverrideFailureSuggestions.fromTraffic(
                record(
                    error = "All enabled DNS profiles failed for api.example.com",
                    connectedIp = "192.0.2.10",
                ),
            ),
        )
        assertNull(
            HostOverrideFailureSuggestions.fromTraffic(
                record(
                    error = "All enabled DNS profiles failed for api.example.com",
                    statusCode = 400,
                ),
            ),
        )
    }

    @Test
    fun rejectsIpLiteralsInvalidHostsAndInvalidPorts() {
        assertNull(
            HostOverrideFailureSuggestions.fromTraffic(
                record("All enabled DNS profiles failed", hostname = "192.0.2.20"),
            ),
        )
        assertNull(
            HostOverrideFailureSuggestions.fromTraffic(
                record("All enabled DNS profiles failed", hostname = "bad host"),
            ),
        )
        assertNull(
            HostOverrideFailureSuggestions.fromTraffic(
                record("All enabled DNS profiles failed", port = 0),
            ),
        )
    }

    private fun record(
        error: String,
        hostname: String = "api.example.com",
        port: Int = 443,
        connectedIp: String? = null,
        statusCode: Int? = 502,
    ) = TrafficEntity(
        method = "GET",
        url = "http://$hostname:$port/",
        hostname = hostname,
        port = port,
        connectedIp = connectedIp,
        resolutionSource = null,
        statusCode = statusCode,
        requestHeaders = "GET / HTTP/1.1\\r\\nHost: $hostname\\r\\n",
        responseHeaders = "",
        requestBodyPreview = null,
        responseBodyPreview = null,
        requestBodyTruncated = false,
        responseBodyTruncated = false,
        bytesUploaded = 0,
        bytesDownloaded = 0,
        durationMs = 12,
        error = error,
    )
}
