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
    timeframe: String = "M15",
    onReadOnlyVerified: (String, List<BrokerCandle>, JSONObject) -> Unit = { _, _, _ -> }
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val diagnosticVault = remember(context) { IsaacDiagnosticTokenVault(context) }
    // Migrate the already-saved token once, so the user does not have to generate
    // or copy another token after this client is switched to the diagnostic Worker.
    val legacyVault = remember(context) { IsaacBackendTokenVault(context) }
    val scope = rememberCoroutineScope()
    var token by remember {
        mutableStateOf(
            diagnosticVault.read()
                ?: legacyVault.read()?.also { existing ->
                    runCatching { diagnosticVault.save(existing) }
                }.orEmpty()
        )
    }
    var status by remember { mutableStateOf("Diagnostics have not been run.") }
    var account by remember { mutableStateOf("Not verified") }
    var market by remember { mutableStateOf("Not supplied by diagnostic Worker") }
    var automation by remember { mutableStateOf("Not checked") }
    var blockers by remember { mutableStateOf("Not checked") }
    var automationControl by remember { mutableStateOf("READ-ONLY · order execution disabled") }
    var readiness by remember { mutableStateOf("Not checked") }
    var busy by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("CONNECTION & SECURITY", color = ConnectionCyan, fontSize = 12.sp)
        Text(
            "Generate a private token for ISAAC Exness Diagnostics. It is encrypted with Android Keystore. Never enter your Exness private signing key in this app.",
            color = ConnectionMuted, fontSize = 9.sp
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("ISAAC Exness diagnostic token") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(enabled = !busy, onClick = {
                try {
                    token = diagnosticVault.generateAndSaveToken()
                    // Keep the existing dashboard client on the same bearer token.
                    legacyVault.save(token)
                    status = "Diagnostic token generated and saved securely for diagnostics and dashboard API access."
                } catch (_: Exception) {
                    status = "Secure token generation failed on this device."
                }
            }) { Text("GENERATE TOKEN", fontSize = 9.sp) }
            Button(
                enabled = token.length in 32..512 && !token.any(Char::isWhitespace) && !busy,
                onClick = {
                    try {
                        diagnosticVault.save(token)
                        legacyVault.save(token)
                        status = "Diagnostic token encrypted and saved for diagnostics and dashboard API access."
                    } catch (_: Exception) {
                        status = "Token format invalid or secure storage unavailable."
                    }
                }
            ) { Text("SAVE SECURELY", fontSize = 9.sp) }
        }
        Button(
            enabled = token.length in 32..512 && !token.any(Char::isWhitespace),
            onClick = {
                clipboard.setText(AnnotatedString(token))
                status = "Diagnostic token copied. Treat it like a password."
            }
        ) { Text("COPY TOKEN", fontSize = 9.sp) }

        Button(enabled = !busy && diagnosticVault.hasToken(), onClick = {
            scope.launch {
                busy = true
                status = "Checking ISAAC Exness Diagnostics Worker…"
                try {
                    val savedToken = diagnosticVault.read()
                        ?: throw IllegalStateException("Generate and save the diagnostic token first.")
                    val client = IsaacDiagnosticWorkerClient(bearerToken = savedToken)
                    val health = client.checkHealth()
                    if (!health.identityVerified) {
                        account = "NOT VERIFIED · LOCKED"
                        market = "Not supplied by diagnostic Worker"
                        automation = "DIAGNOSTIC WORKER IDENTITY NOT VERIFIED"
                        readiness = health.message
                        blockers = "Worker identity or safety mode did not match."
                        automationControl = "READ-ONLY · order execution disabled"
                        status = "Worker responded, but its identity check failed. No trading data was accepted."
                    } else {
                        val report = client.diagnose()
                        val verified = IsaacDiagnosticWorkerClient.isVerifiedDemoReport(report)
                        val stages = report.optJSONObject("stages") ?: JSONObject()
                        val stageLines = mutableListOf<String>()
                        val keys = stages.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val value = stages.opt(key)
                            stageLines += "$key: $value"
                        }
                        readiness = stageLines.joinToString(" · ").ifBlank { "No diagnostic stages returned." }
                        val failed = stageLines.filter {
                            val value = it.substringAfter(": ").uppercase()
                            value == "FALSE" || value.contains("FAIL") || value.contains("ERROR")
                        }
                        blockers = if (failed.isEmpty() && verified) {
                            "No failed read-only checks reported"
                        } else {
                            failed.joinToString(" · ").ifBlank {
                                report.optString("overall", "Diagnostic report did not meet the verified-demo criteria.")
                            }
                        }
                        account = if (verified) "Verified DEMO · read-only" else "NOT VERIFIED · LOCKED"
                        automation = if (verified) "ALL READ-ONLY CHECKS PASSED" else "DIAGNOSTICS INCOMPLETE · SAFE"
                        market = "Not supplied by diagnostic Worker"
                        automationControl = if (!report.optBoolean("orders_enabled", true)) {
                            "READ-ONLY · order execution DISABLED"
                        } else {
                            "UNSAFE RESPONSE · order execution status not accepted"
                        }
                        IsaacSmartAppDataDiagnostics.publish(context, report, verified)
                        status = if (verified) {
                            // Diagnostic success is not a market-feed pass. Only mark the
                            // dashboard connected after signed DEMO, candle and snapshot
                            // requests all succeed through the trading API.
                            try {
                                legacyVault.save(savedToken)
                                val tradingClient = IsaacTrustedBackendClient(bearerToken = savedToken)
                                val brokerVerification = tradingClient.verifyDemoAccount()
                                check(brokerVerification.verified && brokerVerification.demo &&
                                    !brokerVerification.orderExecutionEnabled) {
                                    "Signed trading API did not confirm a read-only DEMO account."
                                }
                                val utc = java.text.SimpleDateFormat(
                                    "yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US
                                ).apply {
                                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                                }
                                val fromTime = utc.format(
                                    java.util.Date(System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L)
                                )
                                val candles = tradingClient.readCandles(timeframe, fromTime, 100)
                                val snapshot = tradingClient.readTradingSnapshot()
                                val controller = tradingClient.readAutomationDiagnostics()
                                check(
                                    controller.demoAccountVerified &&
                                    controller.brokerSnapshotReady &&
                                    controller.eurusdInstrumentReady &&
                                    controller.signedTickReady &&
                                    controller.strategyContextReady &&
                                    controller.durableJournalReady &&
                                    controller.transactionReconciliationReady &&
                                    controller.executionRuntimeReady &&
                                    controller.automationControllerReady &&
                                    controller.monitorSchedulerReady
                                ) {
                                    "Worker controller, signed stream, journal or position-monitor checks are incomplete."
                                }
                                onReadOnlyVerified(timeframe, candles, snapshot)
                                market = "Verified " + candles.size + " signed EURUSD " + timeframe + " candles"
                                val authorizationPending = controller.blockers.contains(
                                    "demo_order_execution_disabled_pending_operator_authorization"
                                )
                                automation = when {
                                    controller.automatedTradingEnabled -> "DEMO AUTOMATED TRADING · RUNNING"
                                    authorizationPending -> "CONNECTION VERIFIED · DEMO START AUTHORIZATION PENDING"
                                    else -> "CONNECTION VERIFIED · DEMO ONLY"
                                }
                                automationControl = when {
                                    controller.automatedTradingEnabled -> "DEMO controller RUNNING"
                                    authorizationPending -> "WORKER DEMO START AUTHORIZATION REQUIRED"
                                    else -> "READY · WAITING FOR START"
                                }
                                blockers = controller.blockers.joinToString(" · ").ifBlank { "No connection blockers reported" }
                                readiness = "Signed account, candles, stream, controller and persistent journal verified"
                                when {
                                    controller.automatedTradingEnabled ->
                                        "System connected. DEMO automated trading is already running."
                                    authorizationPending ->
                                        "Connection verified. Enable ISAAC_DEMO_EXECUTION_ENABLED=true in Worker settings before pressing START."
                                    else ->
                                        "System connected and verified. Automated trading is waiting for the separate START action."
                                }
                            } catch (marketError: Exception) {
                                market = "NOT CONNECTED - " + (marketError.message?.take(100) ?: "signed market API unavailable")
                                "DEMO diagnostics passed; dashboard market connection is still unavailable. No trading enabled."
                            }
                        } else {
                            "Diagnostics completed but DEMO verification did not pass. Trading remains locked."
                        }
                    }
                } catch (error: Exception) {
                    account = "Not verified"
                    market = "Not supplied by diagnostic Worker"
                    automation = "DIAGNOSTICS FAILED · SAFE"
                    readiness = "Connection failed; no verified report is available."
                    blockers = error.message?.take(180) ?: "Diagnostic request failed."
                    automationControl = "READ-ONLY · order execution disabled"
                    status = error.message?.take(180) ?: "ISAAC Exness Diagnostics failed. No order was sent."
                } finally {
                    busy = false
                }
            }
        }) {
            Text(if (busy) "RUNNING DIAGNOSTICS…" else "CONNECT SYSTEM", fontSize = 9.sp)
        }

        Text("Backend: $status", color = ConnectionMuted, fontSize = 9.sp)
        Text("Exness account: $account", color = ConnectionGold, fontSize = 9.sp)
        Text("EURUSD market feed: $market", color = ConnectionMuted, fontSize = 9.sp)
        Text("Automation readiness: $automation", color = ConnectionGold, fontSize = 9.sp)
        Text("Diagnostic stages: $readiness", color = ConnectionMuted, fontSize = 8.sp)
        Text("Outstanding checks: $blockers", color = ConnectionMuted, fontSize = 8.sp)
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
