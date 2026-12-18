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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

private val ConnectionCyan = Color(0xFF24C8FF)
private val ConnectionGold = Color(0xFFFFD33D)
private val ConnectionRed = Color(0xFFFF263C)
private val ConnectionMuted = Color(0xFFB7C9DF)

@Composable
internal fun IsaacTradingConnectionPanel(
    timeframe: String = "M15",
    onReadOnlyVerified: (String, List<BrokerCandle>) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val vault = remember(context) { IsaacBackendTokenVault(context) }
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(vault.read().orEmpty()) }
    var status by remember { mutableStateOf("Pairing has not been tested.") }
    var account by remember { mutableStateOf("Not verified") }
    var market by remember { mutableStateOf("Not connected") }
    var automation by remember { mutableStateOf("Not checked") }
    var blockers by remember { mutableStateOf("Not checked") }
    var automationControl by remember { mutableStateOf("PAUSED · not loaded") }
    var demoVerified by remember { mutableStateOf(false) }
    var readiness by remember { mutableStateOf("Not checked") }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("CONNECTION & SECURITY", color = ConnectionCyan, fontSize = 12.sp)
        Text("Generate a private phone-to-backend pairing token. It is encrypted with Android Keystore. Never enter your Exness private signing key in this app.", color = ConnectionMuted, fontSize = 9.sp)
        OutlinedTextField(value = token, onValueChange = { token = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Trusted backend bearer token") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(enabled = !busy, onClick = { try { token = vault.generateAndSaveToken(); status = "Backend token generated and saved. Copy it into the original trusted backend Worker’s Cloudflare secret ISAAC_BACKEND_BEARER_TOKEN." } catch (_: Exception) { status = "Secure token generation failed on this device." } }) { Text("GENERATE TOKEN", fontSize = 9.sp) }
            Button(enabled = token.length in 32..512 && !token.any(Char::isWhitespace) && !busy, onClick = { try { vault.save(token); status = "Pairing token encrypted and saved on this phone." } catch (_: Exception) { status = "Token format invalid or secure storage unavailable." } }) { Text("SAVE SECURELY", fontSize = 9.sp) }
        }
        Button(enabled = token.length in 32..512 && !token.any(Char::isWhitespace), onClick = { clipboard.setText(AnnotatedString(token)); status = "Pairing token copied. Treat it like a password." }) { Text("COPY TOKEN", fontSize = 9.sp) }
        Button(enabled = !busy && vault.hasToken(), onClick = {
            scope.launch {
                busy = true
                status = "Checking authenticated backend…"
                try {
                    val savedToken = vault.read() ?: throw IllegalStateException("No saved token.")
                    val client = IsaacTrustedBackendClient(bearerToken = savedToken)
                    val backend = client.readStatus()
                    if (!backend.backendConfigured || !backend.demoBindingConfigured) {
                        account = "Backend configuration incomplete"; market = "Not connected"; status = backend.reason
                    } else {
                        val verified = client.verifyDemoAccount()
                        val safeDemo = verified.verified && verified.demo && verified.source == "EXNESS_SIGNED_READ_ONLY" && !verified.orderExecutionEnabled
                        account = if (safeDemo) "Verified DEMO · read-only" else "NOT VERIFIED · LOCKED"
                        if (safeDemo) {
                            val utcFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                            val from = utcFormat.format(Date(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)))
                            val candles = client.readCandles(timeframe, from, 5)
                            market = "Verified " + candles.size + " EURUSD " + timeframe + " candles"
                            onReadOnlyVerified(timeframe, candles)
                            // Diagnostics are a separate, more expensive probe. A
                            // diagnostics failure must not erase successful signed
                            // account and candle verification.
                            try {
                                val diagnostics = client.readAutomationDiagnostics()
                                automation = if (diagnostics.automatedTradingEnabled && diagnostics.orderExecutionEnabled) "AUTOMATION ENABLED" else "NOT ENABLED · SAFE"
                                readiness = listOf(
                                    "DEMO ${if (diagnostics.demoAccountVerified) "verified" else "blocked"}",
                                    "snapshot ${if (diagnostics.brokerSnapshotReady) "ready" else "not ready"}",
                                    "EURUSD ${if (diagnostics.eurusdInstrumentReady) "ready" else "not ready"}",
                                    "signed tick ${if (diagnostics.signedTickReady) "ready" else "not ready"}",
                                    "strategy ${if (diagnostics.strategyContextReady) "ready" else "not ready"}",
                                    "journal ${if (diagnostics.durableJournalReady) "ready" else "not ready"}",
                                    "reconciliation ${if (diagnostics.transactionReconciliationReady) "ready" else "not ready"}",
                                    "runtime ${if (diagnostics.executionRuntimeReady) "ready" else "not ready"}",
                                    "monitor ${if (diagnostics.monitorSchedulerReady) "ready" else "not ready"}",
                                    "orders ${if (diagnostics.orderExecutionEnabled) "enabled" else "DISABLED"}"
                                ).joinToString(" · ")
                                blockers = if (diagnostics.blockers.isEmpty()) "No reported blockers" else diagnostics.blockers.joinToString(", ")
                            } catch (diagnosticError: Exception) {
                                automation = "Diagnostics unavailable · SAFE"
                                readiness = "Live readiness checks unavailable; execution remains locked."
                                blockers = diagnosticError.message?.take(140) ?: "Diagnostics request failed"
                            }
                            demoVerified = true
                            try {
                                val control = client.readAutomationControl()
                                automationControl = "${control.state} · revision ${control.revision} · orders locked"
                            } catch (_: Exception) {
                                automationControl = "Control state unavailable · fail-closed"
                            }
                            status = "Authenticated trusted backend and signed DEMO market data verified. Execution remains locked."
                        } else { market = "Not connected"; status = "DEMO verification failed. Trading remains locked." }
                    }
                } catch (error: Exception) {
                    demoVerified = false
                    account = "Not verified"
                    market = "Not connected"
                    automation = "NOT ENABLED · SAFE"
                    readiness = "Connection failed; execution remains locked."
                    status = error.message?.take(160) ?: "Read-only connection failed; no order was sent."
                }
                finally { busy = false }
            }
        }) { Text(if (busy) "CHECKING…" else "TEST READ-ONLY CONNECTION", fontSize = 9.sp) }
        Text("Backend: $status", color = ConnectionMuted, fontSize = 9.sp)
        Text("Exness account: $account", color = ConnectionGold, fontSize = 9.sp)
        Text("EURUSD market feed: $market", color = ConnectionMuted, fontSize = 9.sp)
        Text("Automation readiness: $automation", color = ConnectionGold, fontSize = 9.sp)
        Text("Live automation checks: $readiness", color = ConnectionMuted, fontSize = 8.sp)
        Text("Outstanding checks: $blockers", color = ConnectionMuted, fontSize = 8.sp)
        Text("Automation control: $automationControl", color = ConnectionGold, fontSize = 9.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(enabled = !busy && demoVerified && vault.hasToken(), onClick = {
                scope.launch {
                    busy = true
                    try {
                        val client = IsaacTrustedBackendClient(bearerToken = vault.read() ?: throw IllegalStateException("No saved token."))
                        val control = client.setAutomationControl("start")
                        automationControl = "${control.state} · revision ${control.revision} · execution LOCKED"
                        status = "Start request recorded only. No broker order was enabled or sent."
                    } catch (error: Exception) {
                        status = error.message?.take(140) ?: "Start request failed; execution remains locked."
                    } finally { busy = false }
                }
            }) { Text("START REQUEST", fontSize = 9.sp) }
            Button(enabled = !busy && vault.hasToken(), onClick = {
                scope.launch {
                    busy = true
                    try {
                        val client = IsaacTrustedBackendClient(bearerToken = vault.read() ?: throw IllegalStateException("No saved token."))
                        val control = client.setAutomationControl("pause")
                        automationControl = "${control.state} · revision ${control.revision} · orders locked"
                        status = "Pause state saved. Broker execution remains disabled."
                    } catch (error: Exception) {
                        status = error.message?.take(140) ?: "Pause request failed; execution remains locked."
                    } finally { busy = false }
                }
            }) { Text("PAUSE", fontSize = 9.sp) }
        }
        Text("Order permission", color = ConnectionMuted, fontSize = 9.sp)
        Text("DISABLED", color = ConnectionRed, fontSize = 10.sp)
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

        Text("Exness API key and private signing key belong in Cloudflare secrets only—not here, GitHub, or ChatGPT.", color = ConnectionMuted, fontSize = 9.sp)
    }
}
