package com.mutebi.isaacai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException
import org.junit.Test

class IsaacTrustedBackendClientTest {
    @Test
    fun defaultsToTheNewReadOnlyExnessDiagnosticsWorker() {
        assertEquals(
            "https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/",
            IsaacTrustedBackendClient.DEFAULT_BASE_URL
        )
    }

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
    fun automationControlActionsAreRestrictedToStartAndPause() {
        val client = IsaacTrustedBackendClient(bearerToken = "a".repeat(40))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { client.setAutomationControl("execute") }
        }
    }

    @Test
    fun automationControllerAcceptsOnlyVerifiedDemoRunningState() {
        val client = IsaacTrustedBackendClient(bearerToken = "a".repeat(40))
        val running = JSONObject().apply {
            put("state", "RUNNING")
            put("revision", 2)
            put("execution_enabled", true)
            put("order_submission_enabled", true)
            put("account_mode", "DEMO_ONLY")
            put("source", "ISAAC_PERSISTENT_DEMO_CONTROLLER")
        }
        val parsed = client.parseAutomationControlState(running, expectedState = "RUNNING")
        assertEquals("RUNNING", parsed.state)
        assertEquals(true, parsed.executionEnabled)
        assertEquals("DEMO_ONLY", parsed.accountMode)

        val liveMode = JSONObject(running.toString()).put("account_mode", "LIVE")
        assertThrows(IllegalArgumentException::class.java) {
            client.parseAutomationControlState(liveMode, expectedState = "RUNNING")
        }
        val inconsistent = JSONObject(running.toString()).put("order_submission_enabled", false)
        assertThrows(IllegalArgumentException::class.java) {
            client.parseAutomationControlState(inconsistent, expectedState = "RUNNING")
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

    @Test
    fun candleParserAcceptsFlatBidOnlyAndNestedBidFormatsButRejectsAskOnly() {
        val flat = JSONArray().put(JSONObject().apply {
            put("time", "2026-12-13T10:00:00Z")
            put("open", 1.1); put("high", 1.2); put("low", 1.0)
            put("close", 1.15); put("volume", 10)
        })
        val nestedBid = JSONArray().put(JSONObject().apply {
            put("time", "2026-12-13T10:15:00Z")
            put("bid", JSONObject().apply {
                put("open", 1.15); put("high", 1.25); put("low", 1.05); put("close", 1.2)
            })
            put("volume", 12)
        })
        val askOnly = JSONArray().put(JSONObject().apply {
            put("time", "2026-12-13T10:30:00Z")
            put("ask", JSONObject().apply {
                put("open", 1.2); put("high", 1.3); put("low", 1.1); put("close", 1.25)
            })
            put("volume", 12)
        })

        with(IsaacTrustedBackendClient) {
            assertEquals(1.1, flat.toCandles().single().open, 0.000001)
            assertEquals(1.2, nestedBid.toCandles().single().close, 0.000001)
            assertThrows(IOException::class.java) { askOnly.toCandles() }
        }
    }

    @Test
    fun demoOrderSubmissionRequiresExplicitOperatorConfirmation() {
        val client = IsaacTrustedBackendClient(bearerToken = "a".repeat(40))
        val request = DemoPositionRequest(
            intentId = "test-intent",
            idempotencyKey = "test-idempotency",
            plan = JSONObject(),
            requestedVolume = "0.01",
            entryPrice = "1.10000",
            deviation = "10"
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { client.submitDemoPosition(request, operatorConfirmedDemo = false) }
        }
    }

}
