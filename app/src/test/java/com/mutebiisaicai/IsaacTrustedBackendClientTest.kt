package com.mutebi.isaacai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class IsaacTrustedBackendClientTest {
    @Test
    fun assistantUsesHttpsServiceOrigin() {
        assertEquals(
            "https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/",
            IsaacTrustedBackendClient.DEFAULT_BASE_URL
        )
    }

    @Test
    fun rejectsInsecureOrCredentialBearingAssistantUrls() {
        assertThrows(IllegalArgumentException::class.java) {
            IsaacTrustedBackendClient.requireSecureBackendUrl("http://example.com/")
        }
        assertThrows(IllegalArgumentException::class.java) {
            IsaacTrustedBackendClient.requireSecureBackendUrl("https://user:pass@example.com/")
        }
        assertThrows(IllegalArgumentException::class.java) {
            IsaacTrustedBackendClient.requireSecureBackendUrl("https://example.com/?token=x")
        }
    }
}
