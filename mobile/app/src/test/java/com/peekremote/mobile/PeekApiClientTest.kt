package com.peekremote.mobile

import com.peekremote.mobile.net.LiveClient
import com.peekremote.mobile.net.ParsedQr
import com.peekremote.mobile.net.PeekApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeekApiClientTest {
    @Test
    fun extractsPairingUrlAndDecodesTokenOnce() {
        assertEquals(
            ParsedQr("https://desk.ts.net/peekremote", "a+b"),
            PeekApiClient.parseQrContent("peekremote://desk.ts.net/peekremote/api/qr-login?t=a%2Bb#ignore"),
        )
        assertEquals(
            ParsedQr("http://[::1]:8080", "xyz"),
            PeekApiClient.parseQrContent("http://[::1]:8080/api/qr-login?t=xyz"),
        )
    }

    @Test
    fun preservesCustomMountAndDefaultsBareAddress() {
        assertEquals("https://desk.ts.net/peekremote", PeekApiClient.normalizeManualBaseUrl(" desk.ts.net/ "))
        assertEquals("http://host:8080/path", PeekApiClient.normalizeManualBaseUrl("http://host:8080/path/?test"))
    }

    @Test
    fun rejectsInvalidAddressesBeforeTheyCanBeSaved() {
        for (raw in listOf("", "https://", "not a URL", "ftp://desk", "https://host:99999", "https://user@host")) {
            assertNull(raw, PeekApiClient.parseQrContent(raw))
            assertEquals(raw, "", PeekApiClient.normalizeManualBaseUrl(raw))
        }
    }

    @Test
    fun malformedSavedComputerDoesNotCrashOnStartOrReconnect() {
        val client = LiveClient("https://invalid host", "test-token")
        try {
            client.start()
            assertTrue(client.telemetry.value.isError)
            client.forceReconnect()
            assertTrue(client.telemetry.value.isError)
        } finally {
            client.close()
        }
    }

    @Test
    fun androidModelCannotInsertInvalidHttpHeaderCharacters() {
        assertEquals("Phone ? ? ??", PeekApiClient.headerText("Phone \u00ae \u2013 \r\n"))
    }
}
