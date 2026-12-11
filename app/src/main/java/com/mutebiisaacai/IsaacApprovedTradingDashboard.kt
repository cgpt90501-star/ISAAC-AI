package com.mutebi.isaacai

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONObject
import androidx.compose.ui.unit.sp

private val AiBg = Color(0xFF050A14)
private val AiPanel = Color(0xFF101B2C)
private val AiPanelAlt = Color(0xFF0B1422)
private val AiBlue = Color(0xFF36B9F5)
private val AiGold = Color(0xFFFFD36A)
private val AiGreen = Color(0xFF24D18A)
private val AiRed = Color(0xFFFF586B)
private val AiMuted = Color(0xFF9DB0C5)

/**
 * Portrait-first replacement for the retired trading desk presentation.
 * It intentionally renders no invented market/account values and cannot place orders.
 * Live account/API integration is a separate gated implementation.
 */
@Composable
fun IsaacApprovedTradingDashboard(onBack: () -> Unit) {
    var selectedTab by remember { mutableStateOf("HOME") }
    var timeframe by remember { mutableStateOf("H1") }
    var monitorEnabled by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var emergencyLock by remember { mutableStateOf(true) }
    val appContext = LocalContext.current.applicationContext
    val connection = remember { runCatching { IsaacTradingConnectionVault.load(appContext) }.getOrNull() }
    var bridgeUrl by remember { mutableStateOf(connection?.first.orEmpty()) }
    var bridgeToken by remember { mutableStateOf("") }
    var connectionSaved by remember { mutableStateOf(connection != null) }
    var connectionMessage by remember { mutableStateOf(if (connection != null) "Encrypted DEMO bridge credentials are saved. Re-enter token only to replace it." else "Configure a read-only HTTPS DEMO bridge.") }
    var feedStatus by remember { mutableStateOf(appContext.getSharedPreferences("isaac_trading_display", android.content.Context.MODE_PRIVATE).getString("status", "STOPPED") ?: "STOPPED") }
    fun stopMonitor() {
        appContext.startService(android.content.Intent(appContext, IsaacTradingMonitorService::class.java).setAction(IsaacTradingMonitorService.ACTION_STOP))
        monitorEnabled = false
        paused = false
    }
    var chartCandles by remember { mutableStateOf<List<IsaacChartCandle>>(emptyList()) }
    var chartFeedError by remember { mutableStateOf("Waiting for verified DEMO feed") }

    LaunchedEffect(appContext, timeframe) {
        while (true) {
            try {
                val prefs = appContext.getSharedPreferences("isaac_trading_display", android.content.Context.MODE_PRIVATE)
                val raw = prefs.getString("snapshot_json", null)
                if (raw.isNullOrBlank()) {
                    chartCandles = emptyList()
                    chartFeedError = "No verified DEMO candles received"
                } else {
                    val snapshot = JSONObject(raw)
                    val stamp = snapshot.optLong("timestamp_ms", 0L)
                    val now = System.currentTimeMillis()
                    val fresh = stamp > 0L && stamp <= now && now - stamp <= 10_000L &&
                        snapshot.optString("symbol") == "EURUSD" &&
                        snapshot.optString("account_mode") == "DEMO"
                    val key = when (timeframe) {
                        "M5" -> "candles_m5"
                        "M15" -> "candles"
                        "H1" -> "candles_h1"
                        "H4" -> "candles_h4"
                        else -> ""
                    }
                    val parsed = mutableListOf<IsaacChartCandle>()
                    if (fresh && key.isNotEmpty()) {
                        val array = snapshot.optJSONArray(key)
                        if (array != null) {
                            for (i in 0 until array.length()) {
                                val item = array.optJSONObject(i) ?: continue
                                val candle = IsaacChartCandle(
                                    time = item.optLong("time", 0L),
                                    open = item.optDouble("open", Double.NaN),
                                    high = item.optDouble("high", Double.NaN),
                                    low = item.optDouble("low", Double.NaN),
                                    close = item.optDouble("close", Double.NaN)
                                )
                                if (candle.isValid()) parsed.add(candle)
                            }
                        }
                    }
                    chartCandles = if (fresh && parsed.size >= 2) parsed.takeLast(60) else emptyList()
                    chartFeedError = when {
                        !fresh -> "DEMO feed is stale or unavailable"
                        parsed.size < 2 -> "Waiting for enough verified $timeframe candles"
                        else -> ""
                    }
                }
            } catch (_: Exception) {
                chartCandles = emptyList()
                chartFeedError = "Candle data could not be validated"
            }
            feedStatus = appContext.getSharedPreferences("isaac_trading_display", android.content.Context.MODE_PRIVATE)
                .getString("status", "STOPPED") ?: "STOPPED"
            delay(2_000L)
        }
    }

    Column(
        Modifier.fillMaxSize().background(AiBg).testTag("isaac-approved-trading-screen")
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("♛  ISAAC-AI", color = AiGold, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
                    Text("SMART TRADING PARTNER", color = AiMuted, fontSize = 9.sp, letterSpacing = 1.sp)
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.clip(RoundedCornerShape(20.dp))
                            .background(if (feedStatus == "LIVE_DEMO") AiGreen.copy(alpha = .12f) else AiGold.copy(alpha = .10f))
                            .border(1.dp, if (feedStatus == "LIVE_DEMO") AiGreen.copy(alpha = .55f) else AiGold.copy(alpha = .45f), RoundedCornerShape(20.dp))
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (feedStatus == "LIVE_DEMO") AiGreen else AiGold))
                        Spacer(Modifier.width(6.dp))
                        Text(if (feedStatus == "LIVE_DEMO") "DEMO FEED CONNECTED" else "API NOT CONNECTED", color = if (feedStatus == "LIVE_DEMO") AiGreen else AiGold, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    Text("DEMO CONNECTION REQUIRED", color = AiMuted, fontSize = 8.sp)
                    TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                        Text("BACK", color = AiBlue, fontSize = 10.sp)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("isaac-account-summary")) {
                Text("ACCOUNT OVERVIEW", color = AiBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SummaryTile("ACCOUNT", "—", "Not connected", Modifier.weight(1f))
                    SummaryTile("BALANCE", "—", "Broker data needed", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SummaryTile("EQUITY", "—", "Broker data needed", Modifier.weight(1f))
                    SummaryTile("P/L TODAY", "—", "Not available", Modifier.weight(1f))
                }
            }

            if (selectedTab == "HOME" || selectedTab == "MARKETS") {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("🇪🇺  EURUSD", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text("Euro / US Dollar · Waiting for verified quote", color = AiMuted, fontSize = 9.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                chartCandles.lastOrNull()?.let { String.format("%.5f", it.close) } ?: "—",
                                color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold
                            )
                            Text(if (chartCandles.isNotEmpty()) "LAST VERIFIED CLOSE" else "LIVE PRICE UNAVAILABLE", color = AiGold, fontSize = 8.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("M5", "M15", "H1", "H4").forEach { frame ->
                            val active = timeframe == frame
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                                    .background(if (active) AiBlue.copy(alpha = .22f) else AiPanelAlt)
                                    .border(1.dp, if (active) AiBlue else AiMuted.copy(alpha = .25f), RoundedCornerShape(7.dp))
                                    .clickable { timeframe = frame }.testTag("isaac-timeframe-$frame").padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) { Text(frame, color = if (active) AiBlue else AiMuted, fontWeight = FontWeight.Bold, fontSize = 11.sp) }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF07111E))) {
                        Canvas(Modifier.fillMaxSize()) {
                            val stepX = size.width / 7f
                            val stepY = size.height / 5f
                            for (i in 1..4) {
                                drawLine(Color(0xFF1D3147), Offset(0f, stepY * i), Offset(size.width, stepY * i), 1f)
                            }
                            for (i in 1..6) {
                                drawLine(Color(0xFF172A3F), Offset(stepX * i, 0f), Offset(stepX * i, size.height), 1f)
                            }
                            if (chartCandles.isNotEmpty()) {
                                val minPrice = chartCandles.minOf { it.low }
                                val maxPrice = chartCandles.maxOf { it.high }
                                val range = (maxPrice - minPrice).coerceAtLeast(0.00001)
                                val slot = size.width / chartCandles.size.toFloat()
                                val bodyWidth = (slot * 0.58f).coerceIn(2.5f, 10f)
                                chartCandles.forEachIndexed { index, candle ->
                                    val x = slot * (index + 0.5f)
                                    fun y(price: Double): Float =
                                        (size.height - ((price - minPrice) / range * (size.height * 0.82) + size.height * 0.09)).toFloat()
                                    val candleColor = if (candle.close >= candle.open) AiGreen else AiRed
                                    drawLine(candleColor, Offset(x, y(candle.high)), Offset(x, y(candle.low)), 1.5f)
                                    val top = minOf(y(candle.open), y(candle.close))
                                    val bottom = maxOf(y(candle.open), y(candle.close))
                                    drawRect(
                                        color = candleColor,
                                        topLeft = Offset(x - bodyWidth / 2f, top),
                                        size = androidx.compose.ui.geometry.Size(bodyWidth, (bottom - top).coerceAtLeast(2f))
                                    )
                                }
                            }
                        }
                        if (chartCandles.isEmpty()) {
                            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("EURUSD CANDLE CHART", color = AiBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text(chartFeedError, modifier = Modifier.testTag("isaac-chart-status"), color = AiMuted, fontSize = 9.sp)
                            }
                        } else {
                            Column(Modifier.align(Alignment.TopStart).padding(7.dp)) {
                                Text("$timeframe · ${chartCandles.size} CLOSED CANDLES", color = AiGreen, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                Text("VERIFIED DEMO FEED", color = AiMuted, fontSize = 7.sp)
                            }
                            Text(
                                "O ${String.format("%.5f", chartCandles.last().open)}  H ${String.format("%.5f", chartCandles.last().high)}  L ${String.format("%.5f", chartCandles.last().low)}  C ${String.format("%.5f", chartCandles.last().close)}",
                                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                                color = Color.White,
                                fontSize = 7.sp
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("EMA 21   EMA 55   EMA 200", color = AiMuted, fontSize = 9.sp)
                        Text("Spread: —", color = AiGold, fontSize = 9.sp)
                    }
                }
            }

            if (selectedTab == "HOME" || selectedTab == "STRATEGY") {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Panel(Modifier.testTag("isaac-market-analysis")) {
                        Text("MARKET ANALYSIS", color = AiBlue, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        InfoLine("H1 / H4 trend", "Awaiting data")
                        InfoLine("RSI / MACD", "Awaiting data")
                        InfoLine("ATR / Spread", "Awaiting data")
                        InfoLine("Signal", "NO TRADE", AiGold)
                    }
                    Panel(Modifier.testTag("isaac-trade-levels")) {
                        Text("TRADE LEVELS", color = AiGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        InfoLine("Entry", "—")
                        InfoLine("Stop Loss", "—")
                        InfoLine("Take Profit", "—")
                        InfoLine("Setup", "Not validated", AiMuted)
                    }
                }
                Panel {
                    Text("ISAAC-AI  ·  MARKET ASSISTANT", color = AiGold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("I am waiting for verified market and account information. I will not invent a signal or place a trade without the required safety checks.", color = Color.White, fontSize = 11.sp, lineHeight = 16.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(AiGold))
                        Spacer(Modifier.width(6.dp))
                        Text("NO VERIFIED BROKER FEED · NO TRADE", color = AiGold, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (selectedTab == "HOME" || selectedTab == "RISK") {
                Panel {
                    Text("RISK CONTROL", color = AiBlue, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        SummaryTile("RISK / TRADE", "—", "Not configured", Modifier.weight(1f))
                        SummaryTile("DAILY LOSS", "—", "Broker data needed", Modifier.weight(1f))
                        SummaryTile("FREE MARGIN", "—", "Broker data needed", Modifier.weight(1f))
                    }
                    InfoLine("Protection", "LOCKED — API not connected", AiGold)
                    InfoLine("Order permission", "Disabled", AiRed)
                }
            }

            if (selectedTab == "HOME" || selectedTab == "HISTORY") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Panel(Modifier.testTag("isaac-performance")) {
                        Text("PERFORMANCE", color = AiGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        InfoLine("Trades today", "—")
                        InfoLine("Win rate", "—")
                        InfoLine("Profit / loss", "—")
                    }
                    Panel(Modifier.testTag("isaac-open-positions")) {
                        Text("OPEN POSITIONS", color = AiBlue, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Text("No broker connection", color = AiMuted, fontSize = 10.sp)
                        Text("Position data unavailable", color = AiMuted, fontSize = 9.sp)
                    }
                }
                Panel(Modifier.testTag("isaac-account-protection")) {
                    Text("ACCOUNT PROTECTION", color = AiGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    Text("Daily limit and drawdown protection will display verified account values after connection.", color = AiMuted, fontSize = 10.sp)
                }
                Panel(Modifier.testTag("isaac-market-news")) {
                    Text("MARKET NEWS", color = AiBlue, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    Text("News feed is not connected. Headlines and event risk will appear here after a verified source is configured.", color = AiMuted, fontSize = 10.sp)
                }
            }

            if (selectedTab == "SETTINGS") {
                Panel {
                    Text("CONNECTION & SECURITY", color = AiBlue, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    InfoLine("Exness API", "Not connected", AiGold)
                    InfoLine("Credential vault", if (connectionSaved) "Encrypted credentials saved" else "Not configured", if (connectionSaved) AiGreen else AiGold)
                    InfoLine("Trading mode", "Demo-only during development")
                    InfoLine("Live order execution", "Disabled", AiRed)
                    Text("Bridge credentials are encrypted with Android Keystore. Use a read-only DEMO token only. Never use a trading-enabled token here.", color = AiMuted, fontSize = 10.sp)
                    OutlinedTextField(value = bridgeUrl, onValueChange = { bridgeUrl = it }, label = { Text("HTTPS bridge address") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("isaac-bridge-url"))
                    OutlinedTextField(value = bridgeToken, onValueChange = { bridgeToken = it }, label = { Text("Read-only DEMO access token") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("isaac-bridge-token"))
                    Button(onClick = {
                        val saved = runCatching { IsaacTradingConnectionVault.save(appContext, bridgeUrl, bridgeToken) }.getOrDefault(false)
                        connectionSaved = saved
                        connectionMessage = if (saved) { bridgeToken = ""; "Encrypted DEMO connection details saved on this device." } else "Invalid HTTPS address or token. Token must be 32–256 characters without spaces."
                    }, modifier = Modifier.fillMaxWidth().testTag("isaac-bridge-save"), enabled = bridgeToken.isNotBlank()) { Text("SAVE ENCRYPTED DEMO CONNECTION") }
                    Text(connectionMessage, color = if (connectionSaved) AiGreen else AiGold, fontSize = 9.sp)
                    Text("Feed status: $feedStatus", color = AiMuted, fontSize = 9.sp)
                    OutlinedButton(onClick = {
                        runCatching { IsaacTradingConnectionVault.clear(appContext) }
                        stopMonitor()
                        bridgeToken = ""
                        bridgeUrl = ""
                        connectionSaved = false
                        connectionMessage = "Encrypted connection credentials cleared."
                    }, modifier = Modifier.fillMaxWidth().testTag("isaac-bridge-clear")) { Text("CLEAR SAVED CONNECTION") }
                }
            }

            Panel {
                Text("ROBOT CONTROL", color = AiGold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text(if (emergencyLock) "EMERGENCY LOCK ACTIVE" else if (paused) "MONITOR PAUSED" else if (monitorEnabled) "MONITORING REQUESTED · EXECUTION DISABLED" else "ROBOT STOPPED", color = if (emergencyLock) AiRed else AiGreen, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            val saved = runCatching { IsaacTradingConnectionVault.load(appContext) }.getOrNull()
                            if (saved == null) {
                                connectionMessage = "Save a valid read-only DEMO bridge connection in SETTINGS first."
                                selectedTab = "SETTINGS"
                            } else {
                                val intent = android.content.Intent(appContext, IsaacTradingMonitorService::class.java)
                                    .setAction(IsaacTradingMonitorService.ACTION_START)
                                    .putExtra(IsaacTradingMonitorService.EXTRA_URL, saved.first)
                                    .putExtra(IsaacTradingMonitorService.EXTRA_TOKEN, saved.second)
                                if (android.os.Build.VERSION.SDK_INT >= 26) appContext.startForegroundService(intent) else appContext.startService(intent)
                                monitorEnabled = true
                                paused = false
                            }
                        },
                        enabled = !emergencyLock && connectionSaved,
                        modifier = Modifier.weight(1f).testTag("isaac-monitor-start"),
                        colors = ButtonDefaults.buttonColors(containerColor = AiGreen, contentColor = Color.Black),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
                    ) { Text("START", fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = { stopMonitor(); paused = true },
                        enabled = monitorEnabled && !paused,
                        modifier = Modifier.weight(1f).testTag("isaac-monitor-pause"),
                        colors = ButtonDefaults.buttonColors(containerColor = AiBlue, contentColor = Color.Black),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
                    ) { Text("PAUSE", fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = { stopMonitor() },
                        modifier = Modifier.weight(1f).testTag("isaac-monitor-stop"),
                        colors = ButtonDefaults.buttonColors(containerColor = AiRed, contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
                    ) { Text("STOP", fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                }
                OutlinedButton(
                    onClick = { emergencyLock = !emergencyLock; if (emergencyLock) stopMonitor() },
                    modifier = Modifier.fillMaxWidth().testTag("isaac-emergency-lock"),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = if (emergencyLock) AiGreen else AiRed)
                ) { Text(if (emergencyLock) "UNLOCK MONITOR CONTROLS" else "EMERGENCY LOCK") }
                Text("START connects the read-only EURUSD DEMO feed. PAUSE and STOP disconnect monitoring. No broker orders can be placed; execution remains disabled.", color = AiMuted, fontSize = 9.sp, lineHeight = 13.sp)
            }
        }

        Row(
            Modifier.fillMaxWidth().background(Color(0xFF08111E)).padding(horizontal = 3.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            listOf("HOME", "MARKETS", "STRATEGY", "HISTORY", "SETTINGS").forEach { tab ->
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .background(if (selectedTab == tab) AiBlue.copy(alpha = .10f) else Color.Transparent)
                        .clickable { selectedTab = tab }.testTag("isaac-tab-$tab")
                        .padding(vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        when (tab) { "HOME" -> "⌂"; "MARKETS" -> "⌁"; "STRATEGY" -> "◎"; "HISTORY" -> "◷"; else -> "⚙" },
                        color = if (selectedTab == tab) AiGold else AiMuted, fontSize = 17.sp
                    )
                    Text(tab, color = if (selectedTab == tab) AiGold else AiMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    Box(
                        Modifier.width(15.dp).height(2.dp).clip(RoundedCornerShape(2.dp))
                            .background(if (selectedTab == tab) AiGold else Color.Transparent)
                    )
                }
            }
        }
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
        open > 0.0 && high > 0.0 && low > 0.0 && close > 0.0 &&
        high >= maxOf(open, close, low) && low <= minOf(open, close, high)
}

@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(AiPanel).border(1.dp, AiBlue.copy(alpha = .28f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
        content = content
    )
}

@Composable
private fun SummaryTile(title: String, value: String, detail: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(10.dp))
            .background(AiPanelAlt)
            .border(1.dp, AiBlue.copy(alpha = .16f), RoundedCornerShape(10.dp))
            .padding(9.dp)
    ) {
        Text(title, color = AiMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = .5.sp)
        Text(value, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(detail, color = AiMuted, fontSize = 9.sp, lineHeight = 11.sp)
    }
}

@Composable
private fun InfoLine(label: String, value: String, valueColor: Color = Color.White) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = AiMuted, fontSize = 9.sp)
        Text(value, color = valueColor, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
    }
}
