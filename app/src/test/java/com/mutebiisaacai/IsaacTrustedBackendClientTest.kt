package com.mutebi.isaacai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException
import org.junit.Test

class IsaacTrustedBackendClientTest {
    @Test
    fun defaultsToTheSingleExnessSystemConnector() {
        assertEquals(
            "https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/",
            IsaacTrustedBackendClient.DEFAULT_BASE_URL
        )
    }

    @Test
    fun bothAndroidClientsUseTheSingleSystemConnectorOrigin() {
        val shared = "one-app-token-for-diagnostics-and-trading-123456"
        val diagnosticClient = IsaacDiagnosticWorkerClient(bearerToken = shared)
        val trustedClient = IsaacTrustedBackendClient(bearerToken = shared)
        assertTrue(IsaacDiagnosticWorkerClient.isValidToken(shared))
        assertEquals("https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/",
            IsaacTrustedBackendClient.DEFAULT_BASE_URL)
        assertEquals("https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/",
            IsaacTrustedBackendClient.DEFAULT_EXECUTION_BASE_URL)
    }

    @Test
    fun routesDiagnosticsAndTradingMutationsToTheSameSystemConnector() {
        assertEquals("https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/",
            IsaacTrustedBackendClient.DEFAULT_EXECUTION_BASE_URL)
        assertEquals("https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/",
            IsaacTrustedBackendClient.DEFAULT_BASE_URL)
    }

    @Test
    fun systemConnectorHealthRequiresUnifiedIdentityDemoAuthorizationAndJournal() {
        val good = JSONObject(
            """{"worker":"isaac-exness-diagnostics","mode":"SYSTEM_CONNECTOR_DEMO","production_worker_modified":true,"status":"configured","journal_ready":true,"demo_execution_authorized":true,"health_schema":"demo-auth-v1"}"""
        )
        assertTrue(IsaacTrustedBackendClient.isVerifiedTrustedHealth(good))
        assertTrue(!IsaacTrustedBackendClient.isVerifiedTrustedHealth(
            JSONObject(good.toString()).put("worker", "not-the-system-connector")
        ))
        assertTrue(!IsaacTrustedBackendClient.isVerifiedTrustedHealth(
            JSONObject(good.toString()).put("demo_execution_authorized", false)
        ))
        assertTrue(!IsaacTrustedBackendClient.isVerifiedTrustedHealth(
            JSONObject(good.toString()).put("journal_ready", false)
        ))
        assertTrue(!IsaacTrustedBackendClient.isVerifiedTrustedHealth(
            JSONObject(good.toString()).put("production_worker_modified", false)
        ))
    }

    @Test
    fun aiControllerAcceptsOnlyVerifiedDemoState() {
        val client = IsaacTrustedBackendClient(bearerToken = "a".repeat(40))
        val running = JSONObject().apply {
            put("state","RUNNING"); put("revision",1)
            put("execution_enabled",true); put("order_submission_enabled",true)
            put("demo_execution_authorized",true); put("account_mode","DEMO_ONLY")
            put("source","ISAAC_PERSISTENT_DEMO_AI_CONTROLLER")
        }
        assertEquals("RUNNING",client.parseAiTradingControlState(running,expectedState="RUNNING").state)
        val wrongSource=JSONObject(running.toString()).put("source","ISAAC_PERSISTENT_DEMO_CONTROLLER")
        assertThrows(IllegalArgumentException::class.java) { client.parseAiTradingControlState(wrongSource) }
    }

    @Test
    fun automationDiagnosticsParsesLiveIndicatorAndStructureValues() {
        val client = IsaacTrustedBackendClient(bearerToken = "a".repeat(40))
        val json = JSONObject().apply {
            put("account_mode", "DEMO_ONLY")
            put("strategy_context", JSONObject().apply {
                put("ema50_h1", 1.08123); put("ema200_h1", 1.07987)
                put("ema50_h4", 1.08050); put("ema200_h4", 1.07750)
                put("h1_support", 1.07500); put("h1_resistance", 1.08500)
                put("m15_pattern", "BULLISH_ENGULFING")
                put("distance_from_ema50_pips", 4.2)
                put("rsi14_m15", 55.0); put("macd_histogram_m15", 0.00012)
                put("atr14_m15", 0.00080)
            })
        }
        val parsed = client.parseAutomationDiagnostics(json)
        assertEquals(1.08123, parsed.ema50H1!!, 0.000001)
        assertEquals(1.07750, parsed.ema200H4!!, 0.000001)
        assertEquals(1.07500, parsed.h1Support!!, 0.000001)
        assertEquals("BULLISH_ENGULFING", parsed.m15Pattern)
        assertEquals(0.00012, parsed.macdHistogramM15!!, 0.000001)
        assertEquals(0.00080, parsed.atr14M15!!, 0.000001)
    }

    @Test
    fun riskSnapshotParsesLiveRiskAndRequiresDemoReadOnlyIdentity() {
        val client=IsaacTrustedBackendClient(bearerToken="a".repeat(40))
        val json=JSONObject().apply {
            put("source","ISAAC_TRUSTED_DEMO_RISK_SNAPSHOT")
            put("account_mode","DEMO_ONLY"); put("demo_account_verified",true)
            put("read_only",true); put("checked_at_ms",System.currentTimeMillis())
            put("balance","10000.00"); put("equity","9900.00"); put("free_margin","9500.00")
            put("open_eurusd_positions",1); put("max_open_positions",2)
            put("risk_state",JSONObject().apply {
                put("allowed",true); put("daily_loss_pct",0.5); put("daily_profit_pct",0.0)
                put("weekly_loss_pct",0.5); put("drawdown_pct",1.0)
                put("trades_today",1); put("daily_losses",0); put("consecutive_losses",0)
                put("open_positions",1); put("risk_pct",1.0); put("reasons",JSONArray())
            })
        }
        val state=client.parseRiskState(json)
        assertEquals(0.5,state.dailyLossPct)
        assertEquals(9500.0,state.freeMargin)
        assertEquals(1,state.openPositions)
        assertEquals(2,state.maxOpenPositions)
        assertTrue(state.demoAccountVerified)
        assertTrue(state.telemetryComplete)
        val missingBalance = JSONObject(json.toString())
        missingBalance.remove("balance")
        val incompleteAccount = client.parseRiskState(missingBalance)
        assertEquals(false, incompleteAccount.telemetryComplete)
        assertEquals(false, incompleteAccount.baselineOrderAllowed)
        val live=JSONObject(json.toString()).put("account_mode","LIVE")
        assertThrows(IllegalArgumentException::class.java) { client.parseRiskState(live) }
    }

    @Test
    fun incompleteRiskJournalNeverDisplaysMissingCountersAsZero() {
        val client = IsaacTrustedBackendClient(bearerToken = "a".repeat(40))
        val json = JSONObject().apply {
            put("source", "ISAAC_TRUSTED_DEMO_RISK_SNAPSHOT")
            put("account_mode", "DEMO_ONLY")
            put("demo_account_verified", true)
            put("read_only", true)
            put("checked_at_ms", System.currentTimeMillis())
            put("balance", "10000.00")
            put("equity", "9900.00")
            put("free_margin", "9500.00")
            put("risk_state", JSONObject().apply {
                put("allowed", false)
                put("reason", "Persistent account risk snapshot is stale.")
            })
        }
        val state = client.parseRiskState(json)
        assertEquals(null, state.tradesToday)
        assertEquals(null, state.dailyLosses)
        assertEquals(null, state.consecutiveLosses)
        assertEquals(null, state.openPositions)
        assertEquals(null, state.riskPercent)
        assertEquals(false, state.baselineOrderAllowed)
        assertEquals(false, state.telemetryComplete)
        assertTrue(state.blockers.any { it.contains("stale") })
    }

    @Test
    fun signalPanelsRequireBothVerifiedStrategyAndAllowedTradePlan() {
        assertEquals(false, isVerifiedStrategySignal(false, false, "BUY SETUP", "BUY"))
        assertEquals(false, isVerifiedStrategySignal(true, false, "BUY SETUP", "BUY"))
        assertEquals(false, isVerifiedStrategySignal(false, true, "SELL SETUP", "SELL"))
        assertEquals(false, isVerifiedStrategySignal(true, true, "BUY SETUP", "SELL"))
        assertEquals(true, isVerifiedStrategySignal(true, true, "BUY SETUP", "BUY"))
        assertEquals(true, isVerifiedStrategySignal(true, true, "SELL SETUP", "SELL"))
        assertEquals(false, isVerifiedStrategySignal(true, true, "BUYING", "BUY"))
    }

    @Test
    fun riskPreviewRejectsScientificNotationBeforeNetworkAccess() {
        val client=IsaacTrustedBackendClient(bearerToken="a".repeat(40))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { client.readRiskState("1e-2") }
        }
    }

    @Test
    fun manualCloseRejectsUnverifiedPositionIdentityBeforeNetworkAccess() {
        val client=IsaacTrustedBackendClient(bearerToken="a".repeat(40))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { client.closeDemoPosition("intent-1","0","idem-1","1.10000") }
        }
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
    fun authenticationFailuresNameTheSharedWorkerSecretWithoutExposingTokenValues() = runBlocking {
        val sharedToken = "one-shared-worker-secret-value-".padEnd(43, 'd')
        val unauthorizedHttp = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(401)
                .message("Unauthorized")
                .body("unauthorized".toResponseBody("text/plain".toMediaType()))
                .build()
        }.build()
        val client = IsaacTrustedBackendClient(
            baseUrl = "https://system-connector.example/",
            bearerToken = sharedToken,
            executionBaseUrl = "https://system-connector.example/",
            http = unauthorizedHttp
        )

        val diagnosticError = runCatching { client.readStatus() }.exceptionOrNull()?.message.orEmpty()
        val executionError = runCatching { client.readAutomationControl() }.exceptionOrNull()?.message.orEmpty()

        assertTrue(diagnosticError.contains("ISAAC_DIAGNOSTIC_TOKEN"))
        assertTrue(executionError.contains("ISAAC_DIAGNOSTIC_TOKEN"))
        assertFalse(diagnosticError.contains("ISAAC_BACKEND_BEARER_TOKEN"))
        assertFalse(executionError.contains("ISAAC_BACKEND_BEARER_TOKEN"))
        assertFalse(diagnosticError.contains(sharedToken))
        assertFalse(executionError.contains(sharedToken))
    }

    @Test
    fun historyAndTradingSnapshotUseTrustedWorkerAndTheSameSharedBearerToken() = runBlocking {
        val sharedToken = "shared-app-token".padEnd(43, 's')
        val requests = mutableListOf<Request>()
        val fakeHttp = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val payload = if (request.url.encodedPath == "/v1/trading/history") {
                JSONObject().apply {
                    put("source", "EXNESS_SIGNED_DEAL_HISTORY")
                    put("account_mode", "DEMO_ONLY")
                    put("order_execution_enabled", false)
                    put("items", JSONArray())
                    put("count", 0)
                }
            } else {
                JSONObject().apply {
                    put("source", "EXNESS_SIGNED_READ_ONLY")
                    put("snapshot", JSONObject().apply {
                        put("account_state", JSONObject().apply {
                            put("balance", "10000.00")
                            put("equity", "10000.00")
                            put("used_margin", "0.00")
                        })
                        put("positions", JSONArray())
                        put("orders", JSONArray())
                    })
                }
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(payload.toString().toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val client = IsaacTrustedBackendClient(
            baseUrl = "https://system-connector.example/",
            bearerToken = sharedToken,
            executionBaseUrl = "https://system-connector.example/",
            http = fakeHttp
        )

        client.readTradingHistory()
        client.readTradingSnapshot()

        assertEquals(2, requests.size)
        assertEquals("system-connector.example", requests[0].url.host)
        assertEquals("/v1/trading/history", requests[0].url.encodedPath)
        assertEquals("system-connector.example", requests[1].url.host)
        assertEquals("/v1/trading/snapshot", requests[1].url.encodedPath)
        assertTrue(requests.all { it.header("Authorization") == "Bearer $sharedToken" })
    }

    @Test
    fun rejectsSeparateDiagnosticsAndExecutionWorkerOrigins() {
        assertThrows(IllegalArgumentException::class.java) {
            IsaacTrustedBackendClient(
                baseUrl = "https://diagnostics.example/",
                bearerToken = "one-shared-worker-token-".padEnd(40, 's'),
                executionBaseUrl = "https://another-worker.example/"
            )
        }
    }

    @Test
    fun acceptsOneSharedDiagnosticAndTrustedWorkerToken() {
        val client = IsaacTrustedBackendClient(
            bearerToken = "one-shared-worker-token-".padEnd(40, 's')
        )
        assertEquals(
            "https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/",
            IsaacTrustedBackendClient.DEFAULT_BASE_URL
        )
        assertEquals(
            "https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/",
            IsaacTrustedBackendClient.DEFAULT_EXECUTION_BASE_URL
        )
    }

    @Test
    fun rejectsInvalidSharedWorkerToken() {
        assertThrows(IllegalArgumentException::class.java) {
            IsaacTrustedBackendClient(bearerToken = "short")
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
            put("demo_execution_authorized", true)
            put("account_mode", "DEMO_ONLY")
            put("source", "ISAAC_PERSISTENT_DEMO_CONTROLLER")
            put("monitor_health", JSONObject().apply {
                put("scheduler_ready", true)
                put("active_positions", 1)
                put("issues", org.json.JSONArray())
            })
        }
        val parsed = client.parseAutomationControlState(running, expectedState = "RUNNING")
        assertEquals("RUNNING", parsed.state)
        assertEquals(true, parsed.executionEnabled)
        assertEquals("DEMO_ONLY", parsed.accountMode)
        assertEquals(true, parsed.monitorSchedulerReady)
        assertEquals(1, parsed.monitorActivePositions)
        assertEquals(0, parsed.monitorIssues)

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
