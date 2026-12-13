package com.mutebi.isaacai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class IsaacTrustedBackendClientTest {
    @Test
    fun acceptsOnlyHttpsBackendUrls() {
        val url = IsaacTrustedBackendClient.requireSecureBackendUrl(
            "https://example.workers.dev"
        )
        assertEquals("https", url.scheme)
        assertEquals("/", url.encodedPath)
    }

    @Test
    fun rejectsHttpAndCredentialBearingUrls() {
        assertThrows(IllegalArgumentException::class.java) {
            IsaacTrustedBackendClient.requireSecureBackendUrl("http://example.com")
        }
        assertThrows(IllegalArgumentException::class.java) {
            IsaacTrustedBackendClient.requireSecureBackendUrl(
                "https://user:password@example.com"
            )
        }
    }

    @Test
    fun rejectsUrlsWithQueryOrFragment() {
        assertThrows(IllegalArgumentException::class.java) {
            IsaacTrustedBackendClient.requireSecureBackendUrl("https://example.com/?token=x")
        }
        assertThrows(IllegalArgumentException::class.java) {
            IsaacTrustedBackendClient.requireSecureBackendUrl("https://example.com/#secret")
        }
    }

    @Test
    fun rejectsShortOrWhitespaceBearerTokens() {
        assertThrows(IllegalArgumentException::class.java) {
            IsaacTrustedBackendClient(bearerToken = "short")
        }
        assertThrows(IllegalArgumentException::class.java) {
            IsaacTrustedBackendClient(
                bearerToken = "a".repeat(32) + " "
            )
        }
    }

    @Test
    fun candleValidationRejectsInvalidPricesAndVolume() {
        val valid = BrokerCandle("2026-12-13T10:00:00Z", 1.1, 1.2, 1.0, 1.15, 10.0)
        assertEquals(true, valid.isValid())
        assertEquals(
            false,
            valid.copy(high = 1.05).isValid()
        )
        assertEquals(
            false,
            valid.copy(volume = -1.0).isValid()
        )
    }
}
