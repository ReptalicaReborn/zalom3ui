package com.zalom3ui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RelayPairingTest {
    @Test
    fun parsesValidHttpLanUri() {
        val parsed = parseRelayPairingUri(
            "zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc123",
        )
        assertEquals(
            RelayPairingRequest(serverUrl = "http://192.168.1.42:3000", token = "abc123"),
            parsed,
        )
    }

    @Test
    fun parsesValidHttpsAndTailscaleUriWithPathPrefix() {
        val parsed = parseRelayPairingUri(
            "ZALOM3UI://CONNECT/?url=https%3A%2F%2Fmy-pc.tail12345.ts.net%2Fzalo%2F&token=tok%2Babc%2F123%3D",
        )
        assertEquals(
            RelayPairingRequest(
                serverUrl = "https://my-pc.tail12345.ts.net/zalo",
                token = "tok+abc/123=",
            ),
            parsed,
        )
    }

    @Test
    fun preservesLiteralPlusInTokenAndOrderIndependence() {
        val parsed = parseRelayPairingUri(
            "zalom3ui://connect?token=base64+tok/en==&url=https%3A%2F%2Frelay.example.com%3A8443%2Fapi-root",
        )
        assertEquals(
            RelayPairingRequest(
                serverUrl = "https://relay.example.com:8443/api-root",
                token = "base64+tok/en==",
            ),
            parsed,
        )
    }

    @Test
    fun rejectsWrongSchemeOrHostOrPath() {
        assertNull(parseRelayPairingUri(null))
        assertNull(parseRelayPairingUri(""))
        assertNull(parseRelayPairingUri("   "))
        assertNull(parseRelayPairingUri("https://connect?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc"))
        assertNull(parseRelayPairingUri("zalom3ui://other?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc"))
        assertNull(parseRelayPairingUri("zalom3ui://connect/extra?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc"))
        assertNull(parseRelayPairingUri("zalom3ui://user@connect?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc"))
        assertNull(parseRelayPairingUri("zalom3ui://connect:9999?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc"))
    }

    @Test
    fun rejectsMissingUrlOrToken() {
        assertNull(parseRelayPairingUri("zalom3ui://connect"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000&token="))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000&token=%20%20"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?token=abc123"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=&token=abc123"))
    }

    @Test
    fun rejectsNonHttpSchemesAndInvalidUrls() {
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=javascript%3Aalert(1)&token=abc123"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=file%3A%2F%2F%2Fetc%2Fpasswd&token=abc123"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=ftp%3A%2F%2F192.168.1.42%3A21&token=abc123"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=192.168.1.42%3A3000&token=abc123"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F&token=abc123"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F%3A3000&token=abc123"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=https%3A%2F%2Fuser%3Apass%40example.com&token=abc123"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000%3Ffoo%3Dbar&token=abc123"))
    }

    @Test
    fun rejectsControlCharsInTokenOrUrl() {
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc%0D%0AEvil%3A1"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc%0Adef"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc%0Ddef"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc%00def"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000%0D%0A&token=abc123"))
    }

    @Test
    fun rejectsMalformedQueryAndPercentEncoding() {
        assertNull(parseRelayPairingUri("zalom3ui://connect?garbage"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000&badparam"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%ZZ192.168.1.42&token=abc123"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc%2"))
        assertNull(parseRelayPairingUri("zalom3ui://connect?url=http%3A%2F%2F192.168.1.42%3A3000&token=abc&token=def"))
        assertNull(parseRelayPairingUri("not a valid uri with spaces"))
    }
}
