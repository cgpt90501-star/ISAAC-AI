package com.mutebi.isaacai

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val AiBg = Color(0xFF020711)
private val AiPanel = Color(0xFF07172B)
private val AiPanelAlt = Color(0xFF061020)
private val AiBlue = Color(0xFF087DFF)
private val AiCyan = Color(0xFF24C8FF)
private val AiGold = Color(0xFFFFD33D)
private val AiGreen = Color(0xFF16F36B)
private val AiRed = Color(0xFFFF263C)
private val AiMuted = Color(0xFFB7C9DF)

internal fun isVerifiedStrategySignal(
    strategySignalReady: Boolean,
    planAllowed: Boolean,
    signalLabel: String?,
    direction: String
): Boolean {
    val expected = direction.trim().uppercase(Locale.US)
    if (expected !in setOf("BUY", "SELL") || !strategySignalReady || !planAllowed) return false
    val label = signalLabel?.trim()?.uppercase(Locale.US).orEmpty()
    return label == expected || label.startsWith("$expected ")
}

/**
 * Dashboard calls both Workers: diagnostics must use its own token, while
 * execution/control/history calls use the trusted DEMO backend token.
 */
private fun dashboardBackendClient(context: android.content.Context): IsaacTrustedBackendClient {
    val diagnosticToken = IsaacDiagnosticTokenVault(context).read()
        ?: throw IllegalStateException("Diagnostic token is not saved on this phone.")
    val executionToken = IsaacBackendTokenVault(context).read()
        ?: throw IllegalStateException("Trusted backend token is not saved on this phone.")
    return IsaacTrustedBackendClient(
        bearerToken = diagnosticToken,
        executionBearerToken = executionToken
    )
}

/**
 * Compact, reference-led ISAAC-AI trading terminal.
 * The screenshot is reproduced with native Compose components, not used as a static background.
 * Broker values remain unavailable until a verified Exness feed is connected.
 * Rule-based and AI start controls remain independent; manual orders use the shared DEMO execution pipeline.
 */
@Composable
fun IsaacApprovedTradingDashboard(onBack: () -> Unit) {
    var selectedTab by remember { mutableStateOf("HOME") }
    var robotState by remember { mutableStateOf("UNKNOWN") }
    var executionMonitorReady by remember { mutableStateOf(false) }
    var robotMessage by remember { mutableStateOf("Broker feed not connected · trading locked") }
    var apiConnected by remember { mutableStateOf(false) }
    var trustedExecutionAuthorized by remember { mutableStateOf(false) }
    val appContext = LocalContext.current
    val controlScope = rememberCoroutineScope()
    var controlBusy by remember { mutableStateOf(false) }
    var aiBusy by remember { mutableStateOf(false) }
    var aiState by remember { mutableStateOf("UNKNOWN") }
    var aiMessage by remember { mutableStateOf("Independent AI trader is stopped.") }
    var manualBusy by remember { mutableStateOf(false) }
    var manualLot by remember { mutableStateOf("0.02") }
    var manualStopLoss by remember { mutableStateOf("") }
    var manualTakeProfit by remember { mutableStateOf("") }
    var manualMessage by remember { mutableStateOf("Manual DEMO orders are waiting for verified market data.") }
    var managedPositions by remember { mutableStateOf<JSONObject?>(null) }
    var marketFeedStatus by remember { mutableStateOf("Not connected") }
    var m5FeedStatus by remember { mutableStateOf("NOT VERIFIED") }
    var safeRefreshBusy by remember { mutableStateOf(false) }
    val currentManualLot by rememberUpdatedState(manualLot)
    val currentTrustedExecutionAuthorized by rememberUpdatedState(trustedExecutionAuthorized)
    val safeRefreshBusyState = rememberUpdatedState(safeRefreshBusy)
    var brokerSnapshot by remember { mutableStateOf<JSONObject?>(null) }
    var tradingHistory by remember { mutableStateOf<JSONObject?>(null) }
    var historyLoadError by remember { mutableStateOf<String?>(null) }
    var automationDiagnostics by remember { mutableStateOf<AutomationDiagnostics?>(null) }
    var riskSnapshot by remember { mutableStateOf<DemoRiskSnapshot?>(null) }
    var diagnosticsLoadError by remember { mutableStateOf<String?>(null) }
    var safeRefreshMessage by remember { mutableStateOf("Manual safe refresh · no orders sent") }
    val tabs = listOf("HOME", "MARKETS", "STRATEGY", "HISTORY", "SETTINGS")

    // Load signed broker deal history only when the user opens History.
    LaunchedEffect(selectedTab, apiConnected) {
        if (selectedTab == "HISTORY" && apiConnected) {
            try {
                val token = IsaacBackendTokenVault(appContext).read()
                    ?: throw IllegalStateException("Backend token is not saved on this phone.")
                tradingHistory = dashboardBackendClient(appContext).readTradingHistory()
                historyLoadError = null
            } catch (error: Exception) {
                tradingHistory = null
                historyLoadError = error.message?.take(140) ?: "Signed broker history could not be loaded."
            }
        }
    }

    fun safeRefresh() {
        if (safeRefreshBusyState.value) return
        if (!apiConnected) {
            safeRefreshMessage = "Connect Everything first."
            return
        }
        controlScope.launch {
            safeRefreshBusy = true
            safeRefreshMessage = "Refreshing shared read-only data…"
            val refreshFailures = mutableListOf<String>()
            try {
                val backend = dashboardBackendClient(appContext)
                automationDiagnostics = backend.readAutomationDiagnostics()
                diagnosticsLoadError = null
                try {
                    val m5Start = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }.format(Date(System.currentTimeMillis() - 5 * 5 * 60_000L))
                    val m5Candles = backend.readCandles("M5", m5Start, count = 5)
                    if (m5Candles.isNotEmpty()) {
                        m5FeedStatus = "${m5Candles.size} signed · latest ${m5Candles.last().time}"
                    } else {
                        m5FeedStatus = "NOT VERIFIED"
                        refreshFailures += "M5 candles"
                    }
                } catch (_: Exception) {
                    m5FeedStatus = "NOT VERIFIED"
                    refreshFailures += "M5 candles"
                }

                if (currentTrustedExecutionAuthorized) {
                    try {
                        managedPositions = backend.readManagedDemoPositions()
                    } catch (_: Exception) {
                        managedPositions = null
                        refreshFailures += "managed positions"
                    }

                    var ruleMonitorReady = false
                    var aiMonitorReady = false
                    try {
                        val control = backend.readAutomationControl()
                        robotState = control.state
                        robotMessage = "Rule-based automation: " + control.state
                        ruleMonitorReady = control.monitorSchedulerReady
                    } catch (_: Exception) {
                        robotState = "UNKNOWN"
                        robotMessage = "Rule-based control status is unavailable."
                        refreshFailures += "rule-based control"
                    }
                    try {
                        val aiControl = backend.readAiTradingControl()
                        aiState = aiControl.state
                        aiMessage = "Independent AI trader: " + aiControl.state
                        aiMonitorReady = aiControl.monitorSchedulerReady
                    } catch (_: Exception) {
                        aiState = "UNKNOWN"
                        aiMessage = "AI trader control status is unavailable."
                        refreshFailures += "AI control"
                    }
                    executionMonitorReady = ruleMonitorReady && aiMonitorReady
                    if (!ruleMonitorReady || !aiMonitorReady) {
                        refreshFailures += "trusted position monitor"
                    }
                    try {
                        val refreshedRisk = backend.readRiskState(currentManualLot)
                        riskSnapshot = refreshedRisk
                        if (!refreshedRisk.telemetryComplete) {
                            refreshFailures += "risk telemetry incomplete"
                        }
                    } catch (_: Exception) {
                        riskSnapshot = null
                        refreshFailures += "risk telemetry"
                    }
                } else {
                    managedPositions = null
                    riskSnapshot = null
                    executionMonitorReady = false
                    robotState = "UNKNOWN"
                    aiState = "UNKNOWN"
                    refreshFailures += "trusted DEMO execution telemetry locked"
                }
                marketFeedStatus = "Shared signed diagnostics refreshed"
                safeRefreshMessage = if (refreshFailures.isEmpty()) {
                    "SAFE REFRESH COMPLETE · NO ORDERS SENT"
                } else {
                    "SAFE REFRESH PARTIAL · " + refreshFailures.distinct().joinToString(", ")
                }
            } catch (error: Exception) {
                diagnosticsLoadError = error.message?.take(120) ?: "Safe refresh failed."
                automationDiagnostics = null
                m5FeedStatus = "NOT VERIFIED"
                marketFeedStatus = "Not verified"
                managedPositions = null
                riskSnapshot = null
                brokerSnapshot = null
                executionMonitorReady = false
                robotState = "UNKNOWN"
                aiState = "UNKNOWN"
                robotMessage = "Rule-based control status is unavailable."
                aiMessage = "AI trader control status is unavailable."
                safeRefreshMessage = "SAFE REFRESH FAILED · stale verified values cleared"
            } finally {
                safeRefreshBusy = false
            }
        }
    }

    LaunchedEffect(apiConnected, selectedTab) {
        if (apiConnected && (selectedTab == "HOME" || selectedTab == "MARKETS" || selectedTab == "STRATEGY")) {
            while (true) {
                safeRefresh()
                delay(30_000)
            }
        }
    }

    fun submitManualOrder(side: String) {
        if (manualBusy || !apiConnected || !trustedExecutionAuthorized || !executionMonitorReady) {
            manualMessage = "Connect Everything and verify the trusted DEMO position monitor before opening a position."
            return
        }
        val diagnostic = automationDiagnostics
        val entry = if (side == "buy") diagnostic?.currentAsk else diagnostic?.currentBid
        val stop = manualStopLoss.toDoubleOrNull()
        val target = manualTakeProfit.toDoubleOrNull()
        val lot = manualLot.toBigDecimalOrNull()
        if (diagnostic?.demoAccountVerified != true || !diagnostic.newsClearanceReady ||
            entry == null || stop == null || target == null || lot == null || lot <= java.math.BigDecimal.ZERO) {
            manualMessage = "Verified DEMO account, clear news gate, current quote, lot, SL and TP are required."
            return
        }
        val risk = kotlin.math.abs(entry - stop)
        val expectedFinal = if (side == "buy") entry + risk * 4.0 else entry - risk * 4.0
        val ordered = if (side == "buy") stop < entry && target > entry else stop > entry && target < entry
        val stopDistancePips = risk / 0.0001
        if (!ordered || stopDistancePips !in 12.0..18.0 || kotlin.math.abs(target - expectedFinal) > 0.000005) {
            manualMessage = "SL must be 12–18 pips and TP must be the 1:4 final target. The system derives the 1:2 partial target."
            return
        }
        val target1 = if (side == "buy") entry + risk * 2.0 else entry - risk * 2.0
        val plan = JSONObject().apply {
            put("allowed", true); put("symbol", "EURUSD"); put("account_mode", "DEMO")
            put("side", side); put("entry_reference", entry); put("stop_loss", stop)
            put("stop_distance_pips", risk / 0.0001); put("take_profit_1", target1)
            put("take_profit_2", target); put("target_1_reward_risk", 2.0)
            put("target_2_reward_risk", 4.0); put("strategy", "MANUAL_OPERATOR")
            put("execution_mode", "manual")
        }
        controlScope.launch {
            manualBusy = true
            try {
                val token = IsaacBackendTokenVault(appContext).read()
                    ?: throw IllegalStateException("Save the trusted backend token in Settings first.")
                val entryText = String.format(Locale.US, "%.5f", entry)
                val requestId = UUID.randomUUID().toString().replace("-", "")
                val request = DemoPositionRequest(
                    intentId = "manual-$requestId", idempotencyKey = "isaac-order-$requestId",
                    plan = plan, requestedVolume = manualLot, entryPrice = entryText,
                    deviation = "20", executionMode = "manual"
                )
                val result = dashboardBackendClient(appContext)
                    .submitDemoPosition(request, operatorConfirmedDemo = true)
                manualMessage = "Manual DEMO $side request accepted. Intent ${result.optString("intent_id", "recorded")}."
                managedPositions = dashboardBackendClient(appContext).readManagedDemoPositions()
            } catch (error: Exception) {
                manualMessage = error.message?.take(180) ?: "Manual DEMO order was blocked."
            } finally { manualBusy = false }
        }
    }

    fun toggleAiTrading() {
        if (aiBusy || !apiConnected || !trustedExecutionAuthorized || (aiState != "RUNNING" && !executionMonitorReady)) {
            aiMessage = "Connect Everything and verify trusted DEMO execution authorization first."
            return
        }
        controlScope.launch {
            aiBusy = true
            try {
                val token = IsaacBackendTokenVault(appContext).read()
                    ?: throw IllegalStateException("Save the trusted backend token in Settings first.")
                val action = if (aiState == "RUNNING") "stop" else "start"
                val state = dashboardBackendClient(appContext).setAiTradingControl(action)
                aiState = state.state
                executionMonitorReady = state.monitorSchedulerReady
                aiMessage = if (state.state == "RUNNING")
                    "Independent AI DEMO trader is running. It chooses its own direction and lot; shared risk checks still apply."
                else "AI new entries stopped. Existing positions remain protected and monitored."
            } catch (error: Exception) {
                aiMessage = error.message?.take(180) ?: "AI trading control was blocked."
            } finally { aiBusy = false }
        }
    }

    fun closeManagedPosition(intentId: String, positionId: String, direction: String) {
        if (manualBusy || !apiConnected || !trustedExecutionAuthorized) return
        val diagnostic = automationDiagnostics
        val closePrice = if (direction.equals("buy", true) || direction.equals("long", true))
            diagnostic?.currentBid else diagnostic?.currentAsk
        if (closePrice == null) {
            manualMessage = "A fresh signed close quote is unavailable."
            return
        }
        controlScope.launch {
            manualBusy = true
            try {
                val token = IsaacBackendTokenVault(appContext).read()
                    ?: throw IllegalStateException("Trusted backend token is unavailable.")
                val result = dashboardBackendClient(appContext).closeDemoPosition(
                    intentId, positionId, "manual-close-" + UUID.randomUUID().toString().replace("-", ""),
                    String.format(Locale.US, "%.5f", closePrice)
                )
                manualMessage = "Manual close request accepted. State: ${result.optString("state", "pending")}."
                managedPositions = dashboardBackendClient(appContext).readManagedDemoPositions()
            } catch (error: Exception) {
                manualMessage = error.message?.take(180) ?: "Manual close was blocked."
            } finally { manualBusy = false }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Color.Black).testTag("isaac-approved-trading-screen")
    ) {
        if (selectedTab == "SETTINGS") {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("BOT B · CONNECTION & SETTINGS", color = AiGold, fontSize = 15.sp, fontWeight = FontWeight.Black)
                    TextButton(onClick = { selectedTab = "HOME" }) { Text("BACK", color = Color.White) }
                }
                IsaacTradingConnectionPanel(
                    onTrustedBackendVerified = {
                        trustedExecutionAuthorized = it
                        if (!it) {
                            executionMonitorReady = false
                            apiConnected = false
                            automationDiagnostics = null
                            riskSnapshot = null
                            managedPositions = null
                            brokerSnapshot = null
                            m5FeedStatus = "NOT VERIFIED"
                            marketFeedStatus = "Not connected"
                            robotState = "UNKNOWN"
                            aiState = "UNKNOWN"
                        }
                    },
                    onTrustedMonitorReady = { executionMonitorReady = it },
                    onReadOnlyVerified = { diagnostics, risk, positions, ruleControl, aiControl, snapshot ->
                        brokerSnapshot = snapshot
                        automationDiagnostics = diagnostics
                        riskSnapshot = risk
                        managedPositions = positions
                        robotState = ruleControl.state
                        robotMessage = "Rule-based automation: " + ruleControl.state
                        aiState = aiControl.state
                        aiMessage = "Independent AI trader: " + aiControl.state
                        executionMonitorReady = ruleControl.monitorSchedulerReady && aiControl.monitorSchedulerReady
                        apiConnected = true
                        marketFeedStatus = "Shared signed market data connected"
                        diagnosticsLoadError = null
                    }
                )
                BotBPanel {
                    Text("RULE-BASED AUTOMATION · DEMO", color = AiGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    BotBControlButton(if (robotState == "RUNNING") "Stop Automatic" else "Start Automatic", if (robotState == "RUNNING") AiRed else AiGreen, enabled = !controlBusy && apiConnected && trustedExecutionAuthorized && robotState != "UNKNOWN" && (robotState == "RUNNING" || executionMonitorReady)) {
                        controlScope.launch {
                            controlBusy = true
                            try {
                                val token = IsaacBackendTokenVault(appContext).read() ?: throw IllegalStateException("Trusted backend token is not saved.")
                                val action = if (robotState == "RUNNING") "stop" else "start"
                                val state = dashboardBackendClient(appContext).setAutomationControl(action)
                                robotState = state.state
                                executionMonitorReady = state.monitorSchedulerReady
                                robotMessage = "Rule-based automation: " + state.state
                            } catch (error: Exception) {
                                robotMessage = error.message?.take(140) ?: "Automation control failed."
                            } finally { controlBusy = false }
                        }
                    }
                    Text(robotMessage, color = AiMuted, fontSize = 9.sp)
                    Text("INDEPENDENT AI TRADER", color = AiGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (aiState == "RUNNING") "AI TRADER · RUNNING" else "AI TRADER · STOPPED", color = if (aiState == "RUNNING") AiGreen else AiMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Switch(
                            checked = aiState == "RUNNING",
                            onCheckedChange = { toggleAiTrading() },
                            enabled = !aiBusy && apiConnected && trustedExecutionAuthorized && aiState != "UNKNOWN" && (aiState == "RUNNING" || executionMonitorReady)
                        )
                    }
                    Text(aiMessage, color = AiMuted, fontSize = 9.sp)
                    Text("DEMO ONLY · Manual, rule-based and AI decisions remain independent and share the trusted execution pipeline.", color = AiGold, fontSize = 9.sp)
                }
            }
        } else if (selectedTab == "HOME") {
            val buySetupVerified = isVerifiedStrategySignal(
                automationDiagnostics?.strategySignalReady == true,
                automationDiagnostics?.planAllowed == true,
                automationDiagnostics?.signalLabel,
                "BUY"
            )
            val sellSetupVerified = isVerifiedStrategySignal(
                automationDiagnostics?.strategySignalReady == true,
                automationDiagnostics?.planAllowed == true,
                automationDiagnostics?.signalLabel,
                "SELL"
            )
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 7.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                BotBPanel(Modifier.fillMaxWidth().testTag("isaac-account-summary")) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("♛", color = AiGold, fontSize = 30.sp, fontWeight = FontWeight.Black)
                            Column {
                                Text("BOT B", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
                                Text("OPTION A", color = AiGold, fontSize = 11.sp, letterSpacing = 4.sp)
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            BotBControlButton("● DEMO", AiGold, enabled = true) { selectedTab = "SETTINGS" }
                            Text("v2.4 PRO", color = AiGold, fontSize = 9.sp)
                            Text("FOREX · EUR/USD", color = AiMuted, fontSize = 8.sp)
                            TextButton(onClick = { safeRefresh() }, enabled = apiConnected && !safeRefreshBusy) {
                                Text(if (safeRefreshBusy) "REFRESHING…" else "SAFE REFRESH", color = if (safeRefreshBusy) AiMuted else AiCyan, fontSize = 8.sp)
                            }
                        }
                    }
                    Text(
                        safeRefreshMessage,
                        color = when {
                            safeRefreshMessage.startsWith("SAFE REFRESH FAILED") -> AiRed
                            safeRefreshMessage.startsWith("SAFE REFRESH PARTIAL") -> AiGold
                            safeRefreshBusy -> AiCyan
                            else -> AiMuted
                        },
                        fontSize = 8.sp
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    BotBSignalBox(Modifier.weight(1f), if (buySetupVerified) "BUY" else "WAIT", if (buySetupVerified) "▲ LONG SETUP" else "NO BUY SETUP", if (buySetupVerified) AiGreen else AiMuted, if (buySetupVerified) "↗" else "—")
                    BotBPanel(Modifier.weight(1.55f)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            Text("SL", color = AiGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text("TP", color = AiCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text("SET", color = AiGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(value = manualStopLoss, onValueChange = { manualStopLoss = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("SL", fontSize = 9.sp) })
                            OutlinedTextField(value = manualTakeProfit, onValueChange = { manualTakeProfit = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("TP", fontSize = 9.sp) })
                        }
                        BotBControlButton("⚙ SET", AiGold, enabled = true) { manualMessage = "SL and TP values are set for the next manual DEMO order." }
                    }
                    BotBSignalBox(Modifier.weight(1f), if (sellSetupVerified) "SELL" else "WAIT", if (sellSetupVerified) "▼ SHORT SETUP" else "NO SELL SETUP", if (sellSetupVerified) AiRed else AiMuted, if (sellSetupVerified) "↘" else "—")
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    BotBPanel(Modifier.weight(1f)) {
                        Text("◉ RSI", color = AiGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(automationDiagnostics?.rsi14M15?.let { "%.2f".format(Locale.US, it) } ?: "—", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Black)
                        BotBStrengthTrack()
                        Text(automationDiagnostics?.rsi14M15?.let { if (it >= 50.0) "▲ Bullish" else "▼ Bearish" } ?: "Awaiting AI data", color = if ((automationDiagnostics?.rsi14M15 ?: 50.0) >= 50.0) AiGreen else AiRed, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    BotBPanel(Modifier.weight(1.45f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("IRS", color = AiGold, fontSize = 24.sp, fontWeight = FontWeight.Black)
                        Text("INTELLIGENT SIGNAL", color = AiGold, fontSize = 8.sp, letterSpacing = 2.sp)
                        Box(Modifier.size(108.dp).clip(CircleShape).background(Brush.radialGradient(listOf(Color(0xFF3D3008), Color(0xFF090909), Color.Black))).border(2.dp, AiGold, CircleShape), contentAlignment = Alignment.Center) {
                            Text("AI", color = AiGold, fontSize = 30.sp, fontWeight = FontWeight.Black)
                        }
                        Text(if (aiState == "RUNNING") "AI ANALYZING" else "AI STANDBY", color = AiGold, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        BotBPanel {
                            Text("⌁ MA White", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text(automationDiagnostics?.ema50H1?.let { "%.5f".format(Locale.US, it) } ?: "—", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                        BotBPanel {
                            Text("⌁ MA Yellow", color = AiGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text(automationDiagnostics?.ema200H1?.let { "%.5f".format(Locale.US, it) } ?: "—", color = AiGold, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                BotBPanel(Modifier.fillMaxWidth().testTag("isaac-market-strength")) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("BUY STRENGTH", color = AiGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text("—", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black)
                        }
                        Text("»", color = AiGold, fontSize = 24.sp, fontWeight = FontWeight.Black)
                        Column(horizontalAlignment = Alignment.End) {
                            Text("SELL STRENGTH", color = AiRed, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text("— %", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black)
                        }
                    }
                    Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(8.dp))) {
                        Box(Modifier.weight(1f).fillMaxHeight().background(AiMuted.copy(alpha = .35f)))
                        Box(Modifier.weight(1f).fillMaxHeight().background(AiMuted.copy(alpha = .35f)))
                    }
                    Text("Strength values appear only when supplied by verified AI analysis.", color = AiMuted, fontSize = 8.sp)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Top) {
                    BotBPanel(Modifier.weight(1.05f)) {
                        Text("▥ Market Data Info", color = AiGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        val d = automationDiagnostics
                        val bid = d?.currentBid
                        val ask = d?.currentAsk
                        val mid = if (bid != null && ask != null) (bid + ask) / 2.0 else null
                        BotBInfoRow("Symbol", "EUR/USD")
                        BotBInfoRow("Price", mid?.let { "%.5f".format(Locale.US, it) } ?: "—")
                        BotBInfoRow("Spread", d?.spreadPips?.let { "%.1f pips".format(Locale.US, it) } ?: "—")
                        BotBInfoRow("Session", d?.sessionAllowed?.let { if (it) "London / New York · Active" else "Outside session" } ?: "Awaiting AI feed")
                        BotBInfoRow("Timeframe", "Live market")
                        BotBInfoRow("Trend", d?.h1Structure ?: "Awaiting AI feed")
                        Text("DISPLAY ONLY · no market-data request is made by this panel.", color = AiGreen, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                    }
                    BotBPanel(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            BotBManualButton(Modifier.weight(1f), "▲", "BUY", "OPEN LONG", AiGreen, enabled = !manualBusy && apiConnected && trustedExecutionAuthorized && executionMonitorReady) { submitManualOrder("buy") }
                            BotBManualButton(Modifier.weight(1f), "▼", "SELL", "OPEN SHORT", AiRed, enabled = !manualBusy && apiConnected && trustedExecutionAuthorized && executionMonitorReady) { submitManualOrder("sell") }
                        }
                        Text("LOT", color = AiGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            BotBControlButton("−", AiGold, enabled = true) {
                                val v = manualLot.toDoubleOrNull() ?: 0.10
                                manualLot = "%.2f".format(Locale.US, (v - 0.02).coerceAtLeast(0.02))
                            }
                            Text(manualLot, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black)
                            BotBControlButton("+", AiGold, enabled = true) {
                                val v = manualLot.toDoubleOrNull() ?: 0.10
                                manualLot = "%.2f".format(Locale.US, (v + 0.02).coerceAtMost(100.0))
                            }
                        }
                    }
                }
                Text(manualMessage, color = AiMuted, fontSize = 8.sp)
            }
        } else {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TradingTabContent(
                    selectedTab = selectedTab,
                    apiConnected = apiConnected,
                    marketFeedStatus = marketFeedStatus,
                    m5FeedStatus = m5FeedStatus,
                    tradingHistory = tradingHistory,
                    historyLoadError = historyLoadError,
                    automationDiagnostics = automationDiagnostics,
                    diagnosticsLoadError = diagnosticsLoadError,
                    riskSnapshot = riskSnapshot,
                    managedPositions = managedPositions
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF050505)).padding(horizontal = 3.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { tab ->
                TextButton(
                    onClick = { selectedTab = tab },
                    modifier = Modifier.weight(1f).testTag("isaac-tab-$tab")
                ) {
                    Text(
                        tab,
                        color = if (selectedTab == tab) AiGold else AiMuted,
                        fontSize = 8.sp,
                        fontWeight = if (selectedTab == tab) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}


@Composable
private fun BotBPanel(
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier.clip(RoundedCornerShape(13.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF101010), Color(0xFF030303), Color(0xFF090909))))
            .border(1.2.dp, Brush.linearGradient(listOf(Color(0xFFFFE28A), Color(0xFF76602B), Color(0xFFFFD33D))), RoundedCornerShape(13.dp))
            .padding(7.dp),
        horizontalAlignment = horizontalAlignment,
        verticalArrangement = Arrangement.spacedBy(5.dp),
        content = content
    )
}

@Composable
private fun BotBControlButton(
    label: String,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        Modifier.clip(RoundedCornerShape(9.dp))
            .background(color.copy(alpha = if (enabled) .16f else .07f))
            .border(1.dp, color.copy(alpha = if (enabled) 1f else .35f), RoundedCornerShape(9.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = color, fontSize = 10.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun BotBSignalBox(
    modifier: Modifier,
    title: String,
    subtitle: String,
    color: Color,
    arrow: String
) {
    Column(
        modifier.clip(RoundedCornerShape(13.dp))
            .background(Brush.verticalGradient(listOf(color.copy(alpha = .27f), Color(0xFF050505))))
            .border(1.5.dp, color, RoundedCornerShape(13.dp))
            .padding(vertical = 14.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(arrow, color = color, fontSize = 24.sp, fontWeight = FontWeight.Black)
        Text(title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black)
        Text(subtitle, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Text("SIGNAL", color = color, fontSize = 7.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun BotBStrengthTrack() {
    Row(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(6.dp))) {
        Box(Modifier.weight(1f).fillMaxHeight().background(AiRed))
        Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFFFFD33D)))
        Box(Modifier.weight(1f).fillMaxHeight().background(AiGreen))
    }
}

@Composable
private fun BotBInfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = AiMuted, fontSize = 8.sp, maxLines = 1)
        Text(value, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun BotBManualButton(
    modifier: Modifier,
    arrow: String,
    title: String,
    subtitle: String,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier.clip(CircleShape)
            .background(Brush.verticalGradient(listOf(color.copy(alpha = .30f), Color.Black)))
            .border(2.dp, color.copy(alpha = if (enabled) 1f else .35f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 13.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(arrow, color = color, fontSize = 24.sp, fontWeight = FontWeight.Black)
        Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
        Text(subtitle, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}


@Composable
private fun TradingTabContent(
    selectedTab: String,
    apiConnected: Boolean,
    marketFeedStatus: String,
    m5FeedStatus: String,
    tradingHistory: JSONObject?,
    historyLoadError: String?,
    automationDiagnostics: AutomationDiagnostics?,
    diagnosticsLoadError: String?,
    riskSnapshot: DemoRiskSnapshot?,
    managedPositions: JSONObject?
) {
    Column(Modifier.fillMaxWidth().testTag("isaac-tab-page-$selectedTab"), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        when (selectedTab) {
            "MARKETS" -> {
                NeonPanel(Modifier.fillMaxWidth()) {
                    Text("MARKETS · EURUSD", color = AiCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (!apiConnected) "MARKET DATA: NOT CONNECTED"
                        else if (automationDiagnostics == null) "CONNECTED · CHECKING DEMO DIAGNOSTICS"
                        else "CONNECTED · SIGNED READ-ONLY",
                        color = if (apiConnected) AiGreen else AiGold,
                        fontSize = 11.sp, fontWeight = FontWeight.Bold
                    )
                    InfoLine("Shared market feed", if (apiConnected) marketFeedStatus else "Unavailable")
                    InfoLine("M5 candles", m5FeedStatus)
                    InfoLine("M15 candles", if (automationDiagnostics?.strategyContextReady == true) "Verified · auto-refresh 30s" else "NOT VERIFIED")
                    InfoLine("H1 candles", if (automationDiagnostics?.strategyContextReady == true) "Verified · auto-refresh 30s" else "NOT VERIFIED")
                    InfoLine("H4 candles", if (automationDiagnostics?.strategyContextReady == true) "Verified · auto-refresh 30s" else "NOT VERIFIED")
                    InfoLine("H1 structure", automationDiagnostics?.h1Structure ?: "Unavailable")
                    InfoLine("M15 RSI 14", automationDiagnostics?.rsi14M15?.let { "%.1f".format(java.util.Locale.US, it) } ?: "Unavailable")
                    InfoLine("MACD histogram", automationDiagnostics?.macdHistogramM15?.let { "%.5f".format(java.util.Locale.US, it) } ?: "Unavailable")
                    InfoLine("ATR14", automationDiagnostics?.atr14M15?.let { "%.1f pips".format(java.util.Locale.US, it / 0.0001) } ?: "Unavailable")
                    InfoLine("Spread", automationDiagnostics?.spreadPips?.let { "%.2f pips".format(java.util.Locale.US, it) } ?: "Unavailable")
                    InfoLine("Approved session", automationDiagnostics?.sessionAllowed?.let { if (it) "Allowed" else "Outside session" } ?: "Not verified")
                    if (diagnosticsLoadError != null) Text(diagnosticsLoadError!!, color = AiGold, fontSize = 8.sp)
                    Text("No chart prices or candles are fabricated. New entries remain blocked until the full preflight and position-protection checks pass.", color = AiMuted, fontSize = 10.sp)
                    val currentDecision = when {
                        isVerifiedStrategySignal(automationDiagnostics?.strategySignalReady == true, automationDiagnostics?.planAllowed == true, automationDiagnostics?.signalLabel, "BUY") -> "BUY SETUP"
                        isVerifiedStrategySignal(automationDiagnostics?.strategySignalReady == true, automationDiagnostics?.planAllowed == true, automationDiagnostics?.signalLabel, "SELL") -> "SELL SETUP"
                        automationDiagnostics?.strategyContextReady == true -> "NO TRADE"
                        else -> "NOT VERIFIED"
                    }
                    val currentDecisionColor = when (currentDecision) {
                        "BUY SETUP" -> AiGreen
                        "SELL SETUP" -> AiRed
                        else -> AiMuted
                    }
                    Text("CURRENT DECISION: $currentDecision", color = currentDecisionColor, fontSize = 10.sp, fontWeight = FontWeight.Black)
                }
                NeonPanel(Modifier.fillMaxWidth()) {
                    Text("MARKET NEWS & SESSION FILTER", color = AiCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    InfoLine("Economic calendar", if (automationDiagnostics?.newsClearanceReady == true) "Verified" else "Not verified")
                    InfoLine("News clearance", if (automationDiagnostics?.newsClearanceReady == true) "CLEAR" else "BLOCKED / NOT VERIFIED")
                    InfoLine("Session validation", automationDiagnostics?.sessionAllowed?.let { if (it) "Allowed" else "Outside session" } ?: "Not verified")
                    Text("The bot must stand aside whenever news or session evidence is missing or stale.", color = AiMuted, fontSize = 10.sp)
                }
            }
            "STRATEGY" -> {
                NeonPanel(Modifier.fillMaxWidth()) {
                    Text("APPROVED EURUSD BASELINE", color = AiGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    InfoLine("Entry timeframe", "M15")
                    InfoLine("Trend confirmation", "H1 + H4")
                    InfoLine("Trend indicators", "EMA 50 / EMA 200")
                    InfoLine("H1 EMA50", automationDiagnostics?.ema50H1?.let { "%.5f".format(Locale.US, it) } ?: "—")
                    InfoLine("H1 EMA200", automationDiagnostics?.ema200H1?.let { "%.5f".format(Locale.US, it) } ?: "—")
                    InfoLine("H4 EMA50", automationDiagnostics?.ema50H4?.let { "%.5f".format(Locale.US, it) } ?: "—")
                    InfoLine("H4 EMA200", automationDiagnostics?.ema200H4?.let { "%.5f".format(Locale.US, it) } ?: "—")
                    InfoLine("Momentum filter", "RSI 14")
                    InfoLine("Price structure", "H1 support / resistance")
                    InfoLine("H1 support", automationDiagnostics?.h1Support?.let { "%.5f".format(Locale.US, it) } ?: "—")
                    InfoLine("H1 resistance", automationDiagnostics?.h1Resistance?.let { "%.5f".format(Locale.US, it) } ?: "—")
                    InfoLine("Entry confirmation", automationDiagnostics?.m15Pattern ?: "M15 engulfing / pin bar")
                    InfoLine("Trade direction", "Only with confirmed trend")
                    Text("London and New York sessions only for the approved baseline. Asian-session entries are excluded.", color = AiMuted, fontSize = 10.sp)
                }
                NeonPanel(Modifier.fillMaxWidth()) {
                    Text("AUTOMATION RELEASE GATES", color = AiGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    InfoLine("Authenticated broker feed", if (automationDiagnostics?.brokerSnapshotReady == true) "Verified" else "Not verified")
                    InfoLine("Objective structure / retest evidence", if (automationDiagnostics?.strategySignalReady == true) "Setup verified · analysis only" else if (automationDiagnostics?.strategyContextReady == true) "Context checked · no valid setup" else "Incomplete")
                    InfoLine("News clearance", if (automationDiagnostics?.newsClearanceReady == true) "CLEAR" else "BLOCKED / NOT VERIFIED")
                    InfoLine("Persistent risk limits", if (riskSnapshot?.baselineOrderAllowed == true) "PASSED" else if (riskSnapshot == null) "NOT VERIFIED" else "BLOCKED")
                    InfoLine("Execution runtime", if (automationDiagnostics?.executionRuntimeReady == true) "READY" else "NOT VERIFIED")
                    InfoLine("Order execution", if (automationDiagnostics?.orderExecutionEnabled == true) "Enabled" else "Disabled")
                    Text("A missing mandatory condition means NO TRADE. Synthetic tests are not proof of a profitable or live-ready strategy.", color = AiRed, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
                NeonPanel(Modifier.fillMaxWidth()) {
                    Text("LIVE DEMO RISK & POSITION HEALTH", color = AiGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    InfoLine("Account verification", if (riskSnapshot?.demoAccountVerified == true) "VERIFIED DEMO" else "NOT VERIFIED")
                    InfoLine("Balance", riskSnapshot?.balance?.let { "USD %.2f".format(Locale.US, it) } ?: "—")
                    InfoLine("Equity", riskSnapshot?.equity?.let { "USD %.2f".format(Locale.US, it) } ?: "—")
                    InfoLine("Free margin", riskSnapshot?.freeMargin?.let { "USD %.2f".format(Locale.US, it) } ?: "—")
                    InfoLine("Daily loss", riskSnapshot?.dailyLossPct?.let { "%.2f%%".format(Locale.US, it) } ?: "—")
                    InfoLine("Daily profit", riskSnapshot?.dailyProfitPct?.let { "%.2f%%".format(Locale.US, it) } ?: "—")
                    InfoLine("Weekly loss", riskSnapshot?.weeklyLossPct?.let { "%.2f%%".format(Locale.US, it) } ?: "—")
                    InfoLine("Drawdown", riskSnapshot?.drawdownPct?.let { "%.2f%%".format(Locale.US, it) } ?: "—")
                    InfoLine("Trades today", riskSnapshot?.tradesToday?.toString() ?: "NOT VERIFIED")
                    InfoLine("Daily losses", riskSnapshot?.dailyLosses?.toString() ?: "NOT VERIFIED")
                    InfoLine("Consecutive losses", riskSnapshot?.consecutiveLosses?.toString() ?: "NOT VERIFIED")
                    InfoLine("Open positions", riskSnapshot?.openPositions?.toString() ?: "NOT VERIFIED")
                    InfoLine("Position capacity", riskSnapshot?.let {
                        if (it.openPositions != null && it.maxOpenPositions != null)
                            "${it.openPositions} / ${it.maxOpenPositions}"
                        else "NOT VERIFIED"
                    } ?: "NOT VERIFIED")
                    InfoLine("Position monitor", if (automationDiagnostics?.monitorSchedulerReady == true) "READY" else "NOT VERIFIED")
                    InfoLine("Managed position records", managedPositions?.optInt("count", -1)?.takeIf { it >= 0 }?.toString() ?: "NOT VERIFIED")
                    InfoLine("Risk authorization", if (riskSnapshot?.baselineOrderAllowed == true) "PASSED" else if (riskSnapshot == null) "NOT VERIFIED" else "BLOCKED")
                    Text("Missing or stale telemetry is shown as unavailable and must never be treated as a zero-risk reading.", color = AiMuted, fontSize = 9.sp)
                }
            }
            "HISTORY" -> {
                NeonPanel(Modifier.fillMaxWidth()) {
                    Text("HISTORY · BROKER-VERIFIED RECORDS", color = AiCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    if (!apiConnected) {
                        Text("Connect and verify the Exness DEMO account in Settings to load signed deal history.", color = AiMuted, fontSize = 10.sp)
                    } else if (tradingHistory == null) {
                        Text(historyLoadError ?: "Loading signed broker history…", color = AiGold, fontSize = 10.sp)
                    } else {
                        val items = tradingHistory.optJSONArray("items") ?: org.json.JSONArray()
                        InfoLine("Signed EURUSD deal records · 7 days", items.length().toString())
                        InfoLine("History completeness", if (tradingHistory.optBoolean("history_complete")) "Complete" else "More records required")
                        InfoLine("Source", "Exness signed deal history")
                        if (!tradingHistory.optBoolean("history_complete")) {
                            Text("History is paginated. Performance totals remain unavailable until every page is reconciled.", color = AiGold, fontSize = 9.sp)
                        }
                        if (items.length() == 0) {
                            Text("No EURUSD deals were returned in the verified seven-day window.", color = AiMuted, fontSize = 10.sp)
                        } else {
                            for (index in 0 until minOf(items.length(), 12)) {
                                val record = items.optJSONObject(index) ?: continue
                                val deal = record.optJSONObject("deal") ?: continue
                                val kind = deal.optString("type", "deal").uppercase()
                                val position = deal.optString("position_id", "—")
                                val volume = deal.optString("volume", "—")
                                val price = deal.optString("price", "—")
                                val stamp = record.optString("event_time", deal.optString("create_time", "Time unavailable"))
                                Text("$kind · Position $position · $volume lots · $price", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                                Text(stamp, color = AiMuted, fontSize = 8.sp)
                            }
                            if (items.length() > 12) Text("Showing the latest 12 of " + items.length() + " returned deal records.", color = AiMuted, fontSize = 8.sp)
                        }
                    }
                    Text("Profit, win rate and trade totals stay blank until complete position-level reconciliation is available.", color = AiMuted, fontSize = 9.sp)
                }
            }
            "SETTINGS" -> {
                IsaacTradingConnectionPanel()
                NeonPanel(Modifier.fillMaxWidth()) {
                    Text("ACCOUNT PROTECTION POLICY", color = AiGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    InfoLine("Risk per trade", "1% maximum")
                    InfoLine("Maximum trades per day", "3")
                    InfoLine("Daily loss stop", "−3%")
                    InfoLine("Daily profit stop", "+4%")
                    InfoLine("Daily loss count stop", "2 losses")
                    InfoLine("Weekly loss stop", "−6%")
                    InfoLine("Consecutive-loss stop", "4 losses")
                    InfoLine("Martingale / grid", "OFF")
                    Text("Account protection overrides every strategy signal. These are policy limits, not live account readings.", color = AiMuted, fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun HeaderMetric(icon: String, value: String, label: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Text(icon, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(value, color = color, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, color = AiMuted, fontSize = 6.sp, maxLines = 1)
    }
}

@Composable
private fun NeonPanel(
    modifier: Modifier = Modifier,
    contentPadding: androidx.compose.ui.unit.Dp = 7.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier.clip(RoundedCornerShape(10.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF0A1B31), AiPanel, Color(0xFF061020))))
            .border(1.dp, AiBlue.copy(alpha = .85f), RoundedCornerShape(10.dp))
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content
    )
}

@Composable
private fun PanelTitle(title: String, color: Color) {
    Text(title, color = color, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
}

@Composable
private fun TinyLine(label: String, value: String, valueColor: Color = Color.White) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = AiMuted, fontSize = 7.sp, maxLines = 1)
        Text(value, color = valueColor, fontSize = 7.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun RobotButton(label: String, color: Color, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp))
            .background(color.copy(alpha = .16f))
            .border(1.dp, color, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick).testTag(tag)
            .padding(vertical = 6.dp, horizontal = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = color, fontSize = 8.sp, fontWeight = FontWeight.Black, maxLines = 1)
    }
}

@Composable
private fun InfoLine(label: String, value: String, valueColor: Color = Color.White) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = AiMuted, fontSize = 9.sp)
        Text(value, color = valueColor, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
    }
}

