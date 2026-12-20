package com.mutebi.isaacai

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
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

/**
 * Compact, reference-led ISAAC-AI trading terminal.
 * The screenshot is reproduced with native Compose components, not used as a static background.
 * Broker values remain unavailable until a verified Exness feed is connected.
 * Robot controls are interactive locally but cannot submit orders in this build.
 */
@Composable
fun IsaacApprovedTradingDashboard(onBack: () -> Unit) {
    var selectedTab by remember { mutableStateOf("HOME") }
    var timeframe by remember { mutableStateOf("M15") }
    var emergencyLock by remember { mutableStateOf(true) }
    var robotState by remember { mutableStateOf("STOPPED") }
    var robotMessage by remember { mutableStateOf("Broker feed not connected · trading locked") }
    var apiConnected by remember { mutableStateOf(false) }
    val appContext = LocalContext.current
    val controlScope = rememberCoroutineScope()
    var controlBusy by remember { mutableStateOf(false) }
    var marketFeedStatus by remember { mutableStateOf("Not connected") }
    var verifiedChartTimeframe by remember { mutableStateOf<String?>(null) }
    var chartCandles by remember { mutableStateOf<List<IsaacChartCandle>>(emptyList()) }
    var brokerSnapshot by remember { mutableStateOf<JSONObject?>(null) }
    var tradingHistory by remember { mutableStateOf<JSONObject?>(null) }
    var historyLoadError by remember { mutableStateOf<String?>(null) }
    var automationDiagnostics by remember { mutableStateOf<AutomationDiagnostics?>(null) }
    var diagnosticsLoadError by remember { mutableStateOf<String?>(null) }
    val tabs = listOf("HOME", "MARKETS", "STRATEGY", "HISTORY", "SETTINGS")
    val dashboardScrollState = rememberScrollState()

    // Load signed broker deal history only when the user opens History.
    LaunchedEffect(selectedTab, apiConnected) {
        if (selectedTab == "HISTORY" && apiConnected) {
            try {
                val token = IsaacBackendTokenVault(appContext).read()
                    ?: throw IllegalStateException("Backend token is not saved on this phone.")
                tradingHistory = IsaacTrustedBackendClient(bearerToken = token).readTradingHistory()
                historyLoadError = null
            } catch (error: Exception) {
                tradingHistory = null
                historyLoadError = error.message?.take(140) ?: "Signed broker history could not be loaded."
            }
        }
    }

    // Refresh only while this dashboard is composed, with one bounded request
    // cycle every 30 seconds. A timeframe change cancels the old cycle and fetches
    // the newly selected signed EURUSD candles; no fabricated fallback is used.
    LaunchedEffect(apiConnected, timeframe) {
        if (!apiConnected) {
            automationDiagnostics = null
            diagnosticsLoadError = null
            brokerSnapshot = null
            chartCandles = emptyList()
            verifiedChartTimeframe = null
            marketFeedStatus = "Not connected"
        } else {
            while (true) {
                try {
                    val token = IsaacBackendTokenVault(appContext).read()
                        ?: throw IllegalStateException("Backend token is not saved on this phone.")
                    val backend = IsaacTrustedBackendClient(bearerToken = token)
                    val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }
                    val from = utc.format(Date(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)))
                    val candles = backend.readCandles(timeframe, from, 100)
                    val snapshot = backend.readTradingSnapshot()
                    val diagnostics = backend.readAutomationDiagnostics()
                    brokerSnapshot = snapshot
                    automationDiagnostics = diagnostics
                    chartCandles = candles.mapIndexed { index, candle ->
                        IsaacChartCandle(index + 1L, candle.open, candle.high, candle.low, candle.close)
                    }
                    verifiedChartTimeframe = timeframe
                    marketFeedStatus = "Verified ${candles.size} EURUSD $timeframe candles"
                    diagnosticsLoadError = null
                    // Restore only the persisted intent; it never means orders are enabled.
                    try { robotState = backend.readAutomationControl().state }
                    catch (_: Exception) { robotState = "CONTROL STATE UNAVAILABLE" }
                } catch (error: Exception) {
                    diagnosticsLoadError = error.message?.take(120) ?: "Live refresh unavailable."
                    marketFeedStatus = "Refresh failed · verified values cleared"
                    // Fail closed: never leave an old account snapshot, readiness result,
                    // or chart visible as if it were current after any refresh failure.
                    brokerSnapshot = null
                    automationDiagnostics = null
                    chartCandles = emptyList()
                    verifiedChartTimeframe = null
                }
                delay(30_000L)
            }
        }
    }

    // Selecting a destination takes the user to its content while the bottom
    // navigation remains fixed and immediately available.
    LaunchedEffect(selectedTab) {
        if (selectedTab == "HOME") {
            dashboardScrollState.animateScrollTo(0)
        } else {
            // Wait for the selected tab's content to enter composition and layout
            // before reading maxValue; otherwise the first navigation can stop
            // at the old HOME height and leave the destination below the viewport.
            withFrameNanos { }
            dashboardScrollState.animateScrollTo(dashboardScrollState.maxValue)
        }
    }

    Column(
        Modifier.fillMaxSize().background(AiBg).testTag("isaac-approved-trading-screen")
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(dashboardScrollState)
                .padding(horizontal = 5.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Compact account/status strip, matching the single-row reference header.
            Row(
                Modifier.fillMaxWidth().heightIn(min = 54.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Brush.horizontalGradient(listOf(Color(0xFF071326), Color(0xFF020711), Color(0xFF071326))))
                    .border(1.dp, AiBlue.copy(alpha = .75f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 6.dp, vertical = 5.dp).testTag("isaac-account-summary"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Column(Modifier.weight(1.35f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text("♛ ISAAC-AI", color = AiGold, fontSize = 15.sp, fontWeight = FontWeight.Black, maxLines = 1)
                    Text("SMART TRADING ROBOT", color = Color.White, fontSize = 7.sp, maxLines = 1)
                }
                HeaderMetric("●", if (apiConnected) "Connected" else "NOT CONNECTED", "Exness API", if (apiConnected) AiGreen else AiGold, Modifier.weight(1f))
                HeaderMetric("♟", "DEMO ONLY", "Trading policy", AiCyan, Modifier.weight(.75f))
                HeaderMetric("$", brokerSnapshot?.optJSONObject("snapshot")?.optJSONObject("account_state")?.optString("balance") ?: "—", "Balance", Color.White, Modifier.weight(.75f))
                HeaderMetric("▥", brokerSnapshot?.optJSONObject("snapshot")?.optJSONObject("account_state")?.optString("equity") ?: "—", "Equity", Color.White, Modifier.weight(.75f))
                HeaderMetric("▲", "—", "P/L Today", AiGreen, Modifier.weight(.75f))
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { selectedTab = "SETTINGS" }.testTag("isaac-notifications")) {
                    Text("♧", color = AiCyan, fontSize = 17.sp)
                    Text("⚙", color = AiMuted, fontSize = 11.sp)
                }
            }

            // Main split: chart left, assistant and actionable signal right.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                NeonPanel(Modifier.weight(2.15f).clickable { selectedTab = "MARKETS" }.testTag("isaac-market-chart")) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("🇪🇺 🇺🇸", fontSize = 12.sp)
                        Column(Modifier.weight(1f)) {
                            Text("EURUSD ▾", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                            Text("Euro / US Dollar", color = AiMuted, fontSize = 7.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("—", color = AiGreen, fontSize = 17.sp, fontWeight = FontWeight.Black)
                            Text("WAITING FOR QUOTE", color = AiMuted, fontSize = 6.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("M5", "M15", "H1", "H4", "⌁").forEach { frame ->
                            val active = timeframe == frame
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(5.dp))
                                    .background(if (active) AiBlue.copy(alpha = .35f) else AiPanelAlt)
                                    .border(1.dp, if (active) AiCyan else AiBlue.copy(alpha = .45f), RoundedCornerShape(5.dp))
                                    .clickable {
                                        if (frame != "⌁") {
                                            timeframe = frame
                                            if (apiConnected) {
                                                chartCandles = emptyList()
                                                marketFeedStatus = "Loading signed $frame candles…"
                                            } else {
                                                chartCandles = emptyList()
                                                marketFeedStatus = "Connect the verified DEMO account to load $frame candles"
                                            }
                                        } else selectedTab = "MARKETS"
                                    }
                                    .testTag("isaac-timeframe-$frame").padding(vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) { Text(frame, color = if (active) Color.White else AiMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(148.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF030D1B))) {
                        Canvas(Modifier.fillMaxSize()) {
                            val dx = size.width / 7f
                            val dy = size.height / 5f
                            for (i in 1..4) drawLine(Color(0xFF153452), Offset(0f, dy * i), Offset(size.width, dy * i), 1f)
                            for (i in 1..6) drawLine(Color(0xFF102A43), Offset(dx * i, 0f), Offset(dx * i, size.height), 1f)
                            if (chartCandles.isNotEmpty()) {
                                val lo = chartCandles.minOf { it.low }; val hi = chartCandles.maxOf { it.high }
                                val range = (hi - lo).coerceAtLeast(0.00001)
                                val slot = size.width / chartCandles.size
                                chartCandles.forEachIndexed { index, c ->
                                    fun y(v: Double) = (size.height - ((v - lo) / range * size.height)).toFloat()
                                    val x = slot * (index + .5f)
                                    val color = if (c.close >= c.open) AiGreen else AiRed
                                    drawLine(color, Offset(x, y(c.high)), Offset(x, y(c.low)), 1.3f)
                                    drawRect(color, Offset(x - 2f, minOf(y(c.open), y(c.close))), androidx.compose.ui.geometry.Size(4f, (kotlin.math.abs(y(c.open)-y(c.close))).coerceAtLeast(2f)))
                                }
                            } else {
                                // Quiet chart grid only: never fabricate candle prices.
                                drawLine(AiCyan.copy(alpha=.45f), Offset(0f, size.height*.68f), Offset(size.width, size.height*.68f), 1f, pathEffect=null)
                            }
                        }
                        if (chartCandles.isEmpty()) {
                            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("EURUSD CANDLE CHART", color = AiCyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    if (apiConnected) "Verified account · $marketFeedStatus" else "Waiting for verified market feed",
                                    Modifier.testTag("isaac-chart-status"), color = AiMuted, fontSize = 7.sp
                                )
                            }
                        } else {
                            Text("$timeframe · VERIFIED CLOSED CANDLES", Modifier.align(Alignment.TopStart).padding(5.dp), color = AiGreen, fontSize = 7.sp)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("━ EMA 50   ━ EMA 200", color = AiMuted, fontSize = 7.sp)
                        Text("Spread: —", color = AiGold, fontSize = 7.sp)
                    }
                }

                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    NeonPanel(Modifier.heightIn(min = 154.dp).clickable { selectedTab = "STRATEGY" }.testTag("isaac-ai-observation"), contentPadding = 5.dp) {
                        Image(
                            painter = painterResource(R.drawable.isaac_trading_avatar),
                            contentDescription = "ISAAC-AI assistant avatar",
                            modifier = Modifier.fillMaxWidth().height(78.dp).clip(RoundedCornerShape(7.dp))
                        )
                        Text("ISAAC-AI", color = AiGold, fontSize = 11.sp, fontWeight = FontWeight.Black)
                        Text("Your Trading Partner", color = Color.White, fontSize = 7.sp)
                        Text("Waiting for verified market data. I will explain the setup when evidence is available.", color = AiMuted, fontSize = 7.sp, lineHeight = 9.sp)
                    }
                    NeonPanel(Modifier.heightIn(min = 112.dp).clickable { selectedTab = "STRATEGY" }.testTag("isaac-trading-signal"), contentPadding = 6.dp) {
                        val diagnostic = automationDiagnostics
                        val planReady = diagnostic?.planAllowed == true
                        Text("TRADING SIGNAL", color = AiGold, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                        Text(if (planReady) diagnostic?.signalLabel ?: "NO TRADE" else "NO TRADE", color = if (planReady) AiGreen else AiGold, fontSize = 16.sp, fontWeight = FontWeight.Black)
                        Text(if (planReady) "SETUP ONLY · NO ORDER SENT" else diagnostic?.signalReason ?: "Waiting for verified setup", color = AiMuted, fontSize = 7.sp, maxLines = 2)
                        Text("Entry  ${diagnostic?.entryReference?.takeIf { planReady }?.let { "%.5f".format(java.util.Locale.US, it) } ?: "—"}", color = Color.White, fontSize = 8.sp)
                        Text("SL  ${diagnostic?.stopLoss?.takeIf { planReady }?.let { "%.5f".format(java.util.Locale.US, it) } ?: "—"}   TP  ${diagnostic?.takeProfit2?.takeIf { planReady }?.let { "%.5f".format(java.util.Locale.US, it) } ?: "—"}", color = Color.White, fontSize = 8.sp)
                        Text("LOCKED", color = AiRed, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Four compact operational panels in one row.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                NeonPanel(Modifier.weight(1f).clickable { selectedTab = "MARKETS" }.testTag("isaac-market-analysis"), contentPadding = 6.dp) {
                    PanelTitle("MARKET ANALYSIS", AiCyan)
                    val diagnostic = automationDiagnostics
                    TinyLine("Trend", diagnostic?.h1Structure ?: if (apiConnected) "Checking" else "Awaiting")
                    TinyLine("RSI", diagnostic?.rsi14M15?.let { "%.1f".format(java.util.Locale.US, it) } ?: "—")
                    TinyLine("MACD", diagnostic?.macdHistogramM15?.let { "%.5f".format(Locale.US, it) } ?: "—")
                    TinyLine("ATR", diagnostic?.atr14M15?.let { "%.5f".format(Locale.US, it) } ?: "—")
                    TinyLine("Spread", diagnostic?.spreadPips?.let { "%.2f pips".format(java.util.Locale.US, it) } ?: "—")
                }
                NeonPanel(Modifier.weight(1f).clickable { selectedTab = "STRATEGY" }.testTag("isaac-trade-levels"), contentPadding = 6.dp) {
                    val diagnostic = automationDiagnostics
                    val planReady = diagnostic?.planAllowed == true
                    PanelTitle("TRADE LEVELS", AiGold)
                    TinyLine("Entry", diagnostic?.entryReference?.takeIf { planReady }?.let { "%.5f".format(java.util.Locale.US, it) } ?: "—")
                    TinyLine("Stop Loss", diagnostic?.stopLoss?.takeIf { planReady }?.let { "%.5f".format(java.util.Locale.US, it) } ?: "—")
                    TinyLine("Take Profit", diagnostic?.takeProfit2?.takeIf { planReady }?.let { "%.5f".format(java.util.Locale.US, it) } ?: "—")
                    TinyLine("Setup", if (planReady) diagnostic?.signalLabel ?: "Verified" else "NO TRADE")
                }
                NeonPanel(Modifier.weight(1f).clickable { selectedTab = "SETTINGS" }.testTag("isaac-risk-control"), contentPadding = 6.dp) {
                    PanelTitle("RISK CONTROL", AiGold)
                    val account = brokerSnapshot?.optJSONObject("snapshot")?.optJSONObject("account_state")
                    TinyLine("Risk/trade", "1.0% policy")
                    TinyLine("Daily loss", "— · baseline unavailable")
                    TinyLine("Free margin", account?.optString("free_margin")?.takeIf { it.isNotBlank() && it != "null" } ?: "—")
                    Text("Orders locked · signed account only", color = AiGold, fontSize = 7.sp)
                }
                NeonPanel(Modifier.weight(1f).testTag("isaac-robot-controls"), contentPadding = 5.dp) {
                    PanelTitle("AUTOMATION CONTROL · DEMO", AiGold)
                    RobotButton("▶ START REQUEST", AiGreen, "isaac-monitor-start") {
                        if (emergencyLock || !apiConnected || controlBusy) {
                            robotMessage = if (emergencyLock) "Emergency lock active" else if (!apiConnected) "Cannot request start: DEMO connection not verified" else "Backend control request in progress"
                        } else {
                            controlScope.launch {
                                controlBusy = true
                                try {
                                    val token = IsaacBackendTokenVault(appContext).read()
                                        ?: throw IllegalStateException("Save the diagnostics token in Settings first.")
                                    val state = IsaacTrustedBackendClient(bearerToken = token).setAutomationControl("start")
                                    robotState = state.state
                                    robotMessage = "Start request saved by backend. Order execution remains disabled."
                                } catch (error: Exception) {
                                    robotMessage = error.message?.take(140) ?: "Backend start request failed."
                                } finally { controlBusy = false }
                            }
                        }
                    }
                    RobotButton("Ⅱ PAUSE", AiBlue, "isaac-monitor-pause") {
                        if (controlBusy) {
                            robotMessage = "Backend control request in progress"
                        } else {
                            controlScope.launch {
                                controlBusy = true
                                try {
                                    val token = IsaacBackendTokenVault(appContext).read()
                                        ?: throw IllegalStateException("Save the diagnostics token in Settings first.")
                                    val state = IsaacTrustedBackendClient(bearerToken = token).setAutomationControl("pause")
                                    robotState = state.state
                                    robotMessage = "Backend automation state paused. Existing position protection is separate."
                                } catch (error: Exception) {
                                    robotMessage = error.message?.take(140) ?: "Backend pause request failed."
                                } finally { controlBusy = false }
                            }
                        }
                    }
                    RobotButton("■ STOP", AiRed, "isaac-monitor-stop") {
                        if (controlBusy) {
                            robotMessage = "Backend control request in progress"
                        } else {
                            controlScope.launch {
                                controlBusy = true
                                try {
                                    val token = IsaacBackendTokenVault(appContext).read()
                                        ?: throw IllegalStateException("Save the diagnostics token in Settings first.")
                                    val state = IsaacTrustedBackendClient(bearerToken = token).setAutomationControl("stop")
                                    robotState = state.state
                                    robotMessage = "Backend STOPPED state saved. No background trading controller is active; no order was submitted."
                                } catch (error: Exception) {
                                    robotMessage = error.message?.take(140) ?: "Backend stop request failed."
                                } finally { controlBusy = false }
                            }
                        }
                    }
                    Text(if (emergencyLock) "LOCK ACTIVE" else if (controlBusy) "CONTACTING BACKEND" else robotState, color = if (emergencyLock) AiRed else AiMuted, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Four compact account/operations panels.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                NeonPanel(Modifier.weight(1f).clickable { selectedTab = "HISTORY" }.testTag("isaac-performance"), contentPadding = 6.dp) {
                    PanelTitle("PERFORMANCE", AiGold)
                    TinyLine("Trades", "—")
                    TinyLine("Win rate", "—")
                    TinyLine("Profit", "—", AiGreen)
                }
                NeonPanel(Modifier.weight(1f).clickable { selectedTab = "HISTORY" }.testTag("isaac-open-positions"), contentPadding = 6.dp) {
                    PanelTitle("OPEN POSITIONS", AiCyan)
                    Text(brokerSnapshot?.optJSONObject("snapshot")?.optJSONArray("positions")?.length()?.toString() ?: "—", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black)
                    Text(if (brokerSnapshot == null) "No verified positions" else "Broker-verified positions", color = AiMuted, fontSize = 7.sp)
                }
                NeonPanel(Modifier.weight(1f).clickable { selectedTab = "SETTINGS" }.testTag("isaac-account-protection"), contentPadding = 6.dp) {
                    PanelTitle("ACCOUNT PROTECTION", AiGold)
                    TinyLine("Daily limit", "−3% / +4% policy")
                    TinyLine("Drawdown", "— · peak baseline unavailable")
                    Text(
                        if (automationDiagnostics?.monitorSchedulerReady == true) "Monitor scheduler ready"
                        else "Position monitor NOT verified",
                        color = if (automationDiagnostics?.monitorSchedulerReady == true) AiGreen else AiRed,
                        fontSize = 7.sp
                    )
                }
                NeonPanel(Modifier.weight(1f).clickable { selectedTab = "MARKETS" }.testTag("isaac-market-news"), contentPadding = 6.dp) {
                    PanelTitle("MARKET NEWS", AiCyan)
                    Text("News feed not connected", color = AiMuted, fontSize = 8.sp, lineHeight = 10.sp)
                    Text("Event updates will appear here after a trusted source is configured.", color = AiMuted, fontSize = 7.sp, lineHeight = 9.sp)
                }
            }

            if (selectedTab != "HOME") {
                if (selectedTab == "SETTINGS") {
                    IsaacTradingConnectionPanel(
                        timeframe = timeframe,
                        onReadOnlyVerified = { verifiedTimeframe, candles, snapshot ->
                            brokerSnapshot = snapshot
                            apiConnected = true
                            verifiedChartTimeframe = verifiedTimeframe
                            chartCandles = candles.mapIndexed { index, candle ->
                                IsaacChartCandle(
                                    time = index + 1L,
                                    open = candle.open,
                                    high = candle.high,
                                    low = candle.low,
                                    close = candle.close
                                )
                            }
                            marketFeedStatus = "Verified ${candles.size} EURUSD $verifiedTimeframe candles"
                            robotMessage = "Signed DEMO feed verified · order execution remains disabled"
                        }
                    )
                } else TradingTabContent(selectedTab, apiConnected, marketFeedStatus, tradingHistory, historyLoadError, automationDiagnostics, diagnosticsLoadError)
            }

            Text(robotMessage, Modifier.fillMaxWidth().testTag("isaac-robot-status"), color = AiMuted, fontSize = 8.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = {
                        if (!emergencyLock) {
                            // Engage the local lock immediately, then persist PAUSED.
                            emergencyLock = true
                            robotState = "STOPPED"
                            robotMessage = "Emergency lock engaged locally · confirming backend pause…"
                            controlScope.launch {
                                controlBusy = true
                                try {
                                    val token = IsaacBackendTokenVault(appContext).read()
                                        ?: throw IllegalStateException("Save the backend token in Settings first.")
                                    val state = IsaacTrustedBackendClient(bearerToken = token).setAutomationControl("pause")
                                    robotState = state.state
                                    robotMessage = "Emergency lock engaged · persistent backend pause confirmed."
                                } catch (_: Exception) {
                                    robotMessage = "Emergency lock remains active locally · backend pause could not be confirmed. Keep execution locked."
                                } finally { controlBusy = false }
                            }
                        } else {
                            emergencyLock = false
                            robotMessage = "Local lock released · backend remains PAUSED until a separate start request."
                        }
                    },
                    modifier = Modifier.testTag("isaac-emergency-lock")
                ) { Text(if (emergencyLock) "🔒 EMERGENCY LOCK · TAP TO UNLOCK" else "🔓 EMERGENCY LOCK · TAP TO LOCK", color = if (emergencyLock) AiRed else AiGreen, fontSize = 8.sp) }
                TextButton(onClick = onBack) { Text("BACK", color = AiMuted, fontSize = 8.sp) }
            }
        }

        // Persistent compact navigation, every destination is switchable.
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF030B18))
                .border(width = 1.dp, color = AiBlue.copy(alpha = .55f))
                .padding(horizontal = 3.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            tabs.forEach { tab ->
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(9.dp))
                        .background(if (selectedTab == tab) Brush.verticalGradient(listOf(Color(0xFF243D18), Color(0xFF101B12))) else Brush.verticalGradient(listOf(Color(0xFF0A1B31), Color(0xFF040C19))))
                        .border(1.dp, if (selectedTab == tab) AiGold else AiBlue.copy(alpha = .7f), RoundedCornerShape(9.dp))
                        .clickable { selectedTab = tab }.testTag("isaac-tab-$tab")
                        .padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Text(when (tab) { "HOME" -> "⌂"; "MARKETS" -> "▥"; "STRATEGY" -> "♧"; "HISTORY" -> "◷"; else -> "⚙" }, color = if (selectedTab == tab) AiGold else AiCyan, fontSize = 16.sp)
                    Text(tab, color = if (selectedTab == tab) Color.White else AiMuted, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}


@Composable
private fun TradingTabContent(
    selectedTab: String,
    apiConnected: Boolean,
    marketFeedStatus: String,
    tradingHistory: JSONObject?,
    historyLoadError: String?,
    automationDiagnostics: AutomationDiagnostics?,
    diagnosticsLoadError: String?
) {
    Column(Modifier.fillMaxWidth().testTag("isaac-tab-page-$selectedTab"), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        when (selectedTab) {
            "MARKETS" -> {
                NeonPanel(Modifier.fillMaxWidth()) {
                    Text("MARKETS · EURUSD", color = AiCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (!apiConnected) "MARKET DATA: NOT CONNECTED"
                        else if (automationDiagnostics == null) "CONNECTED · CHECKING LIVE DIAGNOSTICS"
                        else "CONNECTED · SIGNED READ-ONLY",
                        color = if (apiConnected) AiGreen else AiGold,
                        fontSize = 11.sp, fontWeight = FontWeight.Bold
                    )
                    InfoLine("Verified candle history", if (apiConnected) marketFeedStatus else "Unavailable")
                    InfoLine("H1 structure", automationDiagnostics?.h1Structure ?: "Unavailable")
                    InfoLine("M15 RSI 14", automationDiagnostics?.rsi14M15?.let { "%.1f".format(java.util.Locale.US, it) } ?: "Unavailable")
                    InfoLine("Spread", automationDiagnostics?.spreadPips?.let { "%.2f pips".format(java.util.Locale.US, it) } ?: "Unavailable")
                    InfoLine("Approved session", automationDiagnostics?.sessionAllowed?.let { if (it) "Allowed" else "Outside session" } ?: "Not verified")
                    if (diagnosticsLoadError != null) Text(diagnosticsLoadError!!, color = AiGold, fontSize = 8.sp)
                    Text("No chart prices or candles are fabricated. New entries remain blocked until the full preflight and position-protection checks pass.", color = AiMuted, fontSize = 10.sp)
                    Text("CURRENT DECISION: NO TRADE", color = AiRed, fontSize = 10.sp, fontWeight = FontWeight.Black)
                }
                NeonPanel(Modifier.fillMaxWidth()) {
                    Text("MARKET NEWS & SESSION FILTER", color = AiCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    InfoLine("Economic calendar", "Not connected")
                    InfoLine("News clearance", "Not verified")
                    InfoLine("Session validation", "Not connected")
                    Text("The bot must stand aside whenever news or session evidence is missing or stale.", color = AiMuted, fontSize = 10.sp)
                }
            }
            "STRATEGY" -> {
                NeonPanel(Modifier.fillMaxWidth()) {
                    Text("APPROVED EURUSD BASELINE", color = AiGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    InfoLine("Entry timeframe", "M15")
                    InfoLine("Trend confirmation", "H1 + H4")
                    InfoLine("Trend indicators", "EMA 50 / EMA 200")
                    InfoLine("Momentum filter", "RSI 14")
                    InfoLine("Price structure", "H1 support / resistance")
                    InfoLine("Entry confirmation", "M15 engulfing / pin bar")
                    InfoLine("Trade direction", "Only with confirmed trend")
                    Text("London and New York sessions only for the approved baseline. Asian-session entries are excluded.", color = AiMuted, fontSize = 10.sp)
                }
                NeonPanel(Modifier.fillMaxWidth()) {
                    Text("AUTOMATION RELEASE GATES", color = AiGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    InfoLine("Authenticated broker feed", if (automationDiagnostics?.brokerSnapshotReady == true) "Verified" else "Not verified")
                    InfoLine("Objective structure / retest evidence", if (automationDiagnostics?.strategySignalReady == true) "Setup verified · analysis only" else if (automationDiagnostics?.strategyContextReady == true) "Context checked · no valid setup" else "Incomplete")
                    InfoLine("News clearance", "Not connected")
                    InfoLine("Broker-specific risk preflight", "Not verified")
                    InfoLine("Order execution", if (automationDiagnostics?.orderExecutionEnabled == true) "Enabled" else "Disabled")
                    Text("A missing mandatory condition means NO TRADE. Synthetic tests are not proof of a profitable or live-ready strategy.", color = AiRed, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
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

private data class IsaacChartCandle(
    val time: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double
) {
    fun isValid(): Boolean = time > 0L &&
        open.isFinite() && high.isFinite() && low.isFinite() && close.isFinite() &&
        open > 0.0 && high >= maxOf(open, close, low) &&
        low > 0.0 && low <= minOf(open, close, high)
}
