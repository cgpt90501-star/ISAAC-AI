package com.mutebi.isaacai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class IsaacDiagnosticWorkerClientTest {
    @Test
    fun acceptsOnlyCleanHttpsWorkerOrigins() {
        val url = IsaacDiagnosticWorkerClient.requireSecureDiagnosticUrl(
            "https://example.workers.dev"
        )
        assertEquals("https", url.scheme)
        assertEquals("/", url.encodedPath)
    }

    @Test
    fun rejectsHttpCredentialsPathsQueriesAndFragments() {
        val invalid = listOf(
            "http://example.workers.dev",
            "https://user:pass@example.workers.dev",
            "https://example.workers.dev/path",
            "https://example.workers.dev/?token=x",
            "https://example.workers.dev/#secret"
        )
        invalid.forEach { value ->
            assertThrows(IllegalArgumentException::class.java) {
                IsaacDiagnosticWorkerClient.requireSecureDiagnosticUrl(value)
            }
        }
    }

    @Test
    fun validatesBearerTokenShape() {
        assertTrue(IsaacDiagnosticWorkerClient.isValidToken("x".repeat(43)))
        assertFalse(IsaacDiagnosticWorkerClient.isValidToken("short"))
        assertFalse(IsaacDiagnosticWorkerClient.isValidToken("x".repeat(42) + " "))
    }

    @Test
    fun systemConnectorHealthRequiresUnifiedIdentityAndDemoAuthorization() {
        val good = JSONObject(
            """{"worker":"isaac-exness-diagnostics","mode":"SYSTEM_CONNECTOR_DEMO","production_worker_modified":true,"status":"configured","journal_ready":true,"demo_execution_authorized":true,"health_schema":"demo-auth-v1"}"""
        )
        assertTrue(IsaacDiagnosticWorkerClient.isVerifiedDiagnosticsHealth(good))
        assertFalse(IsaacDiagnosticWorkerClient.isVerifiedDiagnosticsHealth(
            JSONObject(good.toString()).put("journal_ready", false)
        ))
        assertFalse(IsaacDiagnosticWorkerClient.isVerifiedDiagnosticsHealth(
            JSONObject(good.toString()).put("demo_execution_authorized", false)
        ))
        assertFalse(IsaacDiagnosticWorkerClient.isVerifiedDiagnosticsHealth(
            JSONObject(good.toString()).put("worker", "not-the-system-connector")
        ))
    }

    @Test
    fun onlyMarksExplicitReadOnlyDemoSuccessAsVerified() {
        val good = JSONObject(
            """{"overall":"ALL_READ_ONLY_CHECKS_PASSED","orders_enabled":false,"credentials_returned":false,"stages":{"account_id_match_on_account":true,"demo_account_confirmed":true}}"""
        )
        assertTrue(IsaacDiagnosticWorkerClient.isVerifiedDemoReport(good))

        val liveOrUnknown = JSONObject(
            """{"overall":"ALL_READ_ONLY_CHECKS_PASSED","orders_enabled":false,"credentials_returned":false,"stages":{"account_id_match_on_account":true,"demo_account_confirmed":false}}"""
        )
        assertFalse(IsaacDiagnosticWorkerClient.isVerifiedDemoReport(liveOrUnknown))

        val unsafe = JSONObject(
            """{"overall":"ALL_READ_ONLY_CHECKS_PASSED","orders_enabled":true,"credentials_returned":false,"stages":{"account_id_match_on_account":true,"demo_account_confirmed":true}}"""
        )
        assertFalse(IsaacDiagnosticWorkerClient.isVerifiedDemoReport(unsafe))
    }
}
