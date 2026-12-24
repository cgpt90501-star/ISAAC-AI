package com.mutebi.isaacai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject

private val ConnectionCyan = Color(0xFF24C8FF)
private val ConnectionGold = Color(0xFFFFD33D)
private val ConnectionRed = Color(0xFFFF263C)
private val ConnectionMuted = Color(0xFFB7C9DF)

@Composable
internal fun IsaacTradingConnectionPanel(
    onReadOnlyVerified: (
        AutomationDiagnostics,
        DemoRiskSnapshot,
        JSONObject,
        AutomationControlState,
        AutomationControlState,
        JSONObject
    ) -> Unit = { _, _, _, _, _, _ -> },
    onTrustedBackendVerified: (Boolean) -> Unit = {},
    onTrustedMonitorReady: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val diagnosticVault = remember(context) { IsaacDiagnosticTokenVault(context) }
    // Diagnostic and trusted execution Workers have independent bearer secrets.
    val legacyVault = remember(context) { IsaacBackendTokenVault(context) }
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(diagnosticVault.read().orEmpty()) }
    var executionToken by remember { mutableStateOf(legacyVault.read().orEmpty()) }
    var status by remember { mutableStateOf("Diagnostics have not been run.") }
    var account by remember { mutableStateOf("Not verified") }
    var market by remember { mutableStateOf("Not supplied by diagnostic Worker") }
    var automation by remember { mutableStateOf("Not checked") }
    var blockers by remember { mutableStateOf("Not checked") }
    var probeErrors by remember { mutableStateOf("No upstream errors reported.") }
    var accountPermission by remember { mutableStateOf("Not checked") }
    var executionAuthorization by remember { mutableStateOf("Not checked") }
    var automationControl by remember { mutableStateOf("READ-ONLY · order execution disabled") }
    var readiness by remember { mutableStateOf("Not checked") }
    var busy by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("CONNECTION & SECURITY", color = ConnectionCyan, fontSize = 12.sp)
        Text(
            "Diagnostics and trusted DEMO execution use separate private tokens. Save each token in the matching Cloudflare Worker secret. Never enter your Exness private signing key here.",
            color = ConnectionMuted, fontSize = 9.sp
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("ISAAC Exness diagnostic token") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(enabled = !busy && !diagnosticVault.hasToken(), onClick = {
                try {
                    token = diagnosticVault.generateAndSaveToken()
                    status = "New diagnostic token saved. Update ISAAC_DIAGNOSTIC_TOKEN on isaac-exness-diagnostics."
                } catch (_: Exception) {
                    status = "Diagnostic token generation failed on this device."
                }
            }) { Text(if (diagnosticVault.hasToken()) "TOKEN ALREADY SAVED" else "GENERATE TOKEN", fontSize = 9.sp) }
            Button(
                enabled = token.length in 32..512 && !token.any(Char::isWhitespace) && !busy,
                onClick = {
                    try {
                        diagnosticVault.save(token)
                        status = "Diagnostic token saved securely on this device."
                    } catch (_: Exception) {
                        status = "Diagnostic token format invalid or secure storage unavailable."
                    }
                }
            ) { Text("SAVE SECURELY", fontSize = 9.sp) }
        }
        OutlinedTextField(
            value = executionToken,
            onValueChange = { executionToken = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Trusted DEMO execution token") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(enabled = !busy && !legacyVault.hasToken(), onClick = {
                try {
                    executionToken = legacyVault.generateAndSaveToken()
                    status = "New trusted token saved. Update ISAAC_BACKEND_BEARER_TOKEN on isaac-ai-trusted-backend."
                } catch (_: Exception) {
                    status = "Trusted token generation failed on this device."
                }
            }) { Text(if (legacyVault.hasToken()) "BACKEND TOKEN SAVED" else "GENERATE BACKEND TOKEN", fontSize = 8.sp) }
            Button(
                enabled = executionToken.length in 32..512 && !executionToken.any(Char::isWhitespace) && !busy,
                onClick = {
                    try {
                        legacyVault.save(executionToken)
                        status = "Trusted execution token saved securely on this device."
                    } catch (_: Exception) {
                        status = "Trusted token format invalid or secure storage unavailable."
                    }
                }
            ) { Text("SAVE BACKEND TOKEN", fontSize = 8.sp) }
        }
        Button(
            enabled = executionToken.length in 32..512 && !executionToken.any(Char::isWhitespace),
            onClick = {
                clipboard.setText(AnnotatedString(executionToken))
                status = "Trusted execution token copied. Treat it like a password."
            }
        ) { Text("COPY BACKEND TOKEN", fontSize = 9.sp) }
        Button(
            enabled = token.length in 32..512 && !token.any(Char::isWhitespace),
            onClick = {
                clipboard.setText(AnnotatedString(token))
                status = "Diagnostic token copied. Treat it like a password."
            }
        ) { Text("COPY TOKEN", fontSize = 9.sp) }

        Button(enabled = !busy && diagnosticVault.hasToken() && legacyVault.hasToken(), onClick = {
            scope.launch {
                busy = true
                status = "Checking ISAAC Exness Diagnostics Worker…"
                try {
                    val savedToken = diagnosticVault.read()
                        ?: throw IllegalStateException("Generate and save the diagnostic token first.")
                    val savedExecutionToken = legacyVault.read()
                        ?: throw IllegalStateException("Save the trusted DEMO execution token first.")
                    val client = IsaacDiagnosticWorkerClient(bearerToken = savedToken)
                    val health = client.checkHealth()
                    if (!health.identityVerified) {
                        onTrustedBackendVerified(false)
                        account = "NOT VERIFIED · LOCKED"
                        market = "Not supplied by diagnostic Worker"
                        automation = "DIAGNOSTIC WORKER IDENTITY NOT VERIFIED"
                        readiness = health.message
                        blockers = "Worker identity or safety mode did not match."
                        automationControl = "READ-ONLY · order execution disabled"
                        status = "Worker responded, but its identity check failed. No trading data was accepted."
                    } else {
                        val tradingClient = IsaacTrustedBackendClient(
                            bearerToken = savedToken,
                            executionBearerToken = savedExecutionToken
                        )
                        val trustedHealth = tradingClient.checkTrustedWorkerHealth()
                        check(trustedHealth.identityVerified) { trustedHealth.message }
                        val report = tradingClient.readConnectionBundle()
                        val trustedControl = tradingClient.readAutomationControl()
                        val aiControl = tradingClient.readAiTradingControl()
                        val positionMonitorReady = trustedControl.monitorSchedulerReady && aiControl.monitorSchedulerReady
                        onTrustedMonitorReady(positionMonitorReady)
                        val managedPositions = tradingClient.readManagedDemoPositions()
                        val managedArray = managedPositions.optJSONArray("positions")
                            ?: throw IllegalStateException("Trusted backend position journal is unavailable.")
                        check(managedPositions.optInt("count", -1) == managedArray.length()) {
                            "Trusted backend position journal count did not reconcile."
                        }
                        val riskSnapshot = tradingClient.readRiskState()
                        val riskStateReady = riskSnapshot.demoAccountVerified &&
                            riskSnapshot.accountMode == "DEMO_ONLY" &&
                            riskSnapshot.maxOpenPositions == 2 &&
                            riskSnapshot.telemetryComplete
                        val errorObject = report.optJSONObject("probe_errors") ?: JSONObject()
                        val errorLines = mutableListOf<String>()
                        val errorKeys = errorObject.keys()
                        while (errorKeys.hasNext()) {
                            val key = errorKeys.next()
                            val detail = errorObject.optJSONObject(key) ?: continue
                            val parts = mutableListOf<String>()
                            if (detail.has("upstream_http_status") && !detail.isNull("upstream_http_status")) {
                                parts += "HTTP " + detail.optInt("upstream_http_status")
                            }
                            if (detail.has("exness_error_code") && !detail.isNull("exness_error_code")) {
                                parts += "Exness " + detail.optInt("exness_error_code")
                            }
                            detail.optString("safe_message").takeIf { it.isNotBlank() }?.let(parts::add)
                            if (parts.isEmpty()) parts += detail.optString("error_type", "Unknown error")
                            errorLines += "$key: " + parts.joinToString(" · ")
                        }
                        probeErrors = errorLines.joinToString(" | ").ifBlank { "No upstream errors reported." }
                        val identityVerified = report.optBoolean("demo_account_identity_verified", false)
                        val accountTradingEnabled = report.optBoolean("account_trading_enabled", false)
                        executionAuthorization = if (trustedControl.demoExecutionAuthorized) {
                            "Trusted backend DEMO execution authorization: ENABLED"
                        } else {
                            "Trusted backend DEMO execution authorization: NOT ACTIVE"
                        }
                        accountPermission = buildString {
                            append("DEMO identity: ")
                            append(if (identityVerified) "verified" else "not verified")
                            append(" · Broker status: ")
                            append(report.optString("broker_account_status", "unknown"))
                            append(" · Trade mode: ")
                            append(report.optString("broker_trade_mode", "unknown"))
                            append(" · Execution mode: ")
                            append(report.optString("broker_execution_mode", "unknown"))
                            append(" · Trading allowed: ")
                            append(if (accountTradingEnabled) "yes" else "no")
                        }
                        val stages = JSONObject().apply {
                            put("demo_account", report.optBoolean("broker_demo_account_verified", false))
                            put("broker_snapshot", report.optBoolean("broker_snapshot_ready", false))
                            put("eurusd_instrument", report.optBoolean("eurusd_instrument_ready", false))
                            put("signed_market_tick", report.optBoolean("signed_tick_probe_ready", false))
                            put("strategy_candles", report.optBoolean("strategy_context_ready", false))
                            put("news_clearance", report.optBoolean("news_clearance_ready", false))
                            put("durable_journal", report.optBoolean("durable_journal_ready", false))
                            put("transaction_reconciliation", report.optBoolean("transaction_stream_reconciliation_ready", false))
                            put("execution_runtime", report.optBoolean("trusted_execution_runtime_ready", false))
                            put("automation_controller", report.optBoolean("automation_controller_ready", false))
                            put("diagnostic_position_monitor", report.optBoolean("persistent_position_monitor_scheduler_ready", false))
                            put("trusted_position_monitor", trustedControl.monitorSchedulerReady)
                            put("ai_position_monitor", aiControl.monitorSchedulerReady)
                        }
                        val stageLines = mutableListOf<String>()
                        val keys = stages.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            stageLines += "$key: ${stages.optBoolean(key)}"
                        }
                        val requiredChecks = listOf(
                            "broker_demo_account_verified",
                            "broker_snapshot_ready",
                            "eurusd_instrument_ready",
                            "signed_tick_probe_ready",
                            "strategy_context_ready",
                            "news_clearance_ready",
                            "durable_journal_ready",
                            "transaction_stream_reconciliation_ready",
                            "trusted_execution_runtime_ready",
                            "automation_controller_ready"
                        )
                        val missing = requiredChecks.filter { !report.optBoolean(it, false) }
                        val verified = report.optString("account_mode") == "DEMO_ONLY" && missing.isEmpty() && riskStateReady
                        onTrustedBackendVerified(trustedControl.demoExecutionAuthorized && verified)
                        stageLines += "trusted_risk_state: $riskStateReady"
                        stageLines += "trusted_position_monitor: $positionMonitorReady"
                        readiness = stageLines.joinToString(" · ").ifBlank { "No diagnostic stages returned." }
                        blockers = listOfNotNull(
                            report.optJSONArray("blockers")?.toString(),
                            if (!positionMonitorReady) "Trusted position monitor is not ready; new entries are locked." else null
                        ).filter { it.isNotBlank() }.joinToString(" · ").ifBlank {
                            if (verified) "No failed read-only checks reported" else "Required live checks are incomplete."
                        }
                        account = if (report.optBoolean("broker_demo_account_verified", false)) {
                            "Verified DEMO · read-only"
                        } else "NOT VERIFIED · LOCKED"
                        automation = when {
                            !verified -> "LIVE CONNECTION CHECKS INCOMPLETE · SAFE"
                            !positionMonitorReady -> "CONNECTED · TRUSTED POSITION MONITOR NOT READY"
                            else -> "ALL READ-ONLY CHECKS PASSED"
                        }
                        market = "Signed market data pending validation"
                        automationControl = "READ-ONLY · order execution DISABLED · TRUSTED POSITION MONITOR $positionMonitorReady"
                        report.put("overall", if (verified) "ALL_READ_ONLY_CHECKS_PASSED" else "READ_ONLY_CHECKS_INCOMPLETE")
                        report.put("orders_enabled", false)
                        report.put("stages", stages)
                        IsaacSmartAppDataDiagnostics.publish(context, report, verified && positionMonitorReady)
                        status = if (verified) {
                            // Diagnostic success is not a market-feed pass. Only mark the
                            // dashboard connected after signed DEMO, candle and snapshot
                            // requests all succeed through the trading API.
                            try {
                                val connection = report
                                val candleSets = connection.optJSONObject("market_candles")
                                    ?: throw IllegalStateException("Verified strategy candle data is unavailable.")
                                val candleData = linkedMapOf<String, List<BrokerCandle>>()
                                for (frame in listOf("M15", "H1", "H4")) {
                                    val candleArray = candleSets.optJSONArray(frame) ?: continue
                                    val candles = with(IsaacTrustedBackendClient) {
                                        candleArray.toCandles()
                                    }
                                    check(candles.zipWithNext().all { (previous, next) ->
                                        previous.time < next.time
                                    }) { "Signed $frame candle timestamps are not strictly increasing." }
                                    if (candles.isNotEmpty()) candleData[frame] = candles
                                }
                                check(candleData.keys.containsAll(listOf("M15", "H1", "H4"))) {
                                    "Signed M15, H1 and H4 strategy candles failed validation."
                                }
                                val brokerSnapshot = connection.optJSONObject("broker_snapshot")
                                    ?: throw IllegalStateException("Verified broker snapshot is unavailable.")
                                val snapshot = JSONObject()
                                    .put("snapshot", brokerSnapshot)
                                    .put("source", "EXNESS_SIGNED_READ_ONLY")
                                val controller = tradingClient.parseAutomationDiagnostics(connection)
                                onReadOnlyVerified(
                                    controller, riskSnapshot, managedPositions,
                                    trustedControl, aiControl, snapshot
                                )
                                market = "Shared signed market data and strategy context verified"
                                val ruleRunning = trustedControl.state == "RUNNING"
                                val authorizationPending = !trustedControl.demoExecutionAuthorized
                                automation = when {
                                    !positionMonitorReady -> "CONNECTED · TRUSTED POSITION MONITOR NOT READY"
                                    ruleRunning -> "DEMO AUTOMATIC · RUNNING"
                                    authorizationPending -> "CONNECTED · DEMO EXECUTION LOCKED"
                                    else -> "CONNECTED · READY FOR DEMO START"
                                }
                                automationControl = "TRUSTED WORKER · DEMO AUTH ${trustedControl.demoExecutionAuthorized} · MONITOR $positionMonitorReady · RULE ${trustedControl.state} · AI ${aiControl.state} · POSITIONS ${managedArray.length()}"
                                blockers = listOfNotNull(
                                    controller.blockers.filterNot { it == "demo_order_execution_disabled_pending_operator_authorization" }
                                        .joinToString(" · ").takeIf { it.isNotBlank() },
                                    if (!positionMonitorReady) "Trusted position monitor is not ready; new entries are locked." else null
                                ).joinToString(" · ").ifBlank { "Both Workers and all required dependencies verified" }
                                readiness = "Diagnostics Worker, trusted execution Worker, DEMO account, shared market data, independent controllers, durable journal and trusted position monitor checked"
                                when {
                                    !positionMonitorReady ->
                                        "Workers connected, but the trusted DEMO position monitor is not ready. New entries remain locked; existing positions can still be closed."
                                    ruleRunning ->
                                        "Everything connected. Rule-based DEMO automation is already running."
                                    authorizationPending ->
                                        "Read-only connections verified, but the trusted Worker has not authorized DEMO execution."
                                    else ->
                                        "Everything connected. DEMO trading is authorized and waiting for the separate Start Automatic action."
                                }
                            } catch (marketError: Exception) {
                                onTrustedBackendVerified(false)
                                market = "NOT CONNECTED - " + (marketError.message?.take(100) ?: "signed market API unavailable")
                                "DEMO diagnostics passed; dashboard market connection is still unavailable. No trading enabled."
                            }
                        } else {
                            onTrustedBackendVerified(false)
                            "Diagnostics completed but DEMO verification did not pass. Trading remains locked."
                        }
                    }
                } catch (error: Exception) {
                    account = "Not verified"
                    market = "Not supplied by diagnostic Worker"
                    automation = "DIAGNOSTICS FAILED · SAFE"
                    readiness = "Connection failed; no verified report is available."
                    blockers = error.message?.take(180) ?: "Diagnostic request failed."
                    automationControl = "TRUSTED BACKEND NOT VERIFIED · TRADING LOCKED"
                    onTrustedBackendVerified(false)
                    status = error.message?.take(180) ?: "ISAAC Exness Diagnostics failed. No order was sent."
                } finally {
                    busy = false
                }
            }
        }) {
            Text(if (busy) "Connecting Everything…" else "Connect Everything", fontSize = 9.sp)
        }

        Text("Backend: $status", color = ConnectionMuted, fontSize = 9.sp)
        Text("Exness account: $account", color = ConnectionGold, fontSize = 9.sp)
        Text("EURUSD market feed: $market", color = ConnectionMuted, fontSize = 9.sp)
        Text("Automation readiness: $automation", color = ConnectionGold, fontSize = 9.sp)
        Text("Diagnostic stages: $readiness", color = ConnectionMuted, fontSize = 8.sp)
        Text("Outstanding checks: $blockers", color = ConnectionMuted, fontSize = 8.sp)
        Text("Broker account permission: $accountPermission", color = ConnectionMuted, fontSize = 8.sp)
        Text(executionAuthorization, color = ConnectionGold, fontSize = 8.sp)
        Text("Upstream diagnostic details: $probeErrors", color = ConnectionMuted, fontSize = 8.sp)
        Text("Automation control: $automationControl", color = ConnectionGold, fontSize = 9.sp)
        Text("Order permission", color = ConnectionMuted, fontSize = 9.sp)
        Text("DEMO ONLY · SERVER GATED", color = ConnectionGold, fontSize = 10.sp)
        Text("Development mode: DEMO ONLY", color = ConnectionMuted, fontSize = 9.sp)

        Text("ACCOUNT PROTECTION POLICY", color = ConnectionGold, fontSize = 11.sp)
        Text("Risk per trade", color = ConnectionMuted, fontSize = 9.sp)
        Text("1% maximum", color = ConnectionGold, fontSize = 9.sp)
        Text("Maximum open positions: 2", color = ConnectionMuted, fontSize = 9.sp)
        Text("Maximum trades per day: 3", color = ConnectionMuted, fontSize = 9.sp)
        Text("Daily loss stop: −3%", color = ConnectionMuted, fontSize = 9.sp)
        Text("Daily profit stop: +4%", color = ConnectionMuted, fontSize = 9.sp)
        Text("Weekly loss stop: −6%", color = ConnectionMuted, fontSize = 9.sp)
        Text("Consecutive-loss stop: 4 losses", color = ConnectionMuted, fontSize = 9.sp)
        Text("Martingale / grid: OFF", color = ConnectionMuted, fontSize = 9.sp)
        Text(
            "Exness API key and private signing key belong in Cloudflare secrets only—not here, GitHub, or ChatGPT.",
            color = ConnectionMuted, fontSize = 9.sp
        )
    }
}
