package com.mutebi.isaacai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.MotionEvent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private val TradingBg = Color(0xFF050B14)
private val TradingPanel = Color(0xFF101B2A)
private val TradingBlue = Color(0xFF43B9F5)
private val TradingGold = Color(0xFFFFD36A)
private val TradingGreen = Color(0xFF20C77A)
private val TradingRed = Color(0xFFFF5364)
private val TradingMuted = Color(0xFF9BAFC4)

private data class TradingSnapshot(
    val symbol: String,
    val bid: Double,
    val ask: Double,
    val balance: Double?,
    val equity: Double?,
    val floatingProfit: Double?,
    val accountCurrency: String,
    val serverTimeMs: Long,
    val buyScore: Int?,
    val sellScore: Int?,
    val signalLabel: String,
    val signalReason: String,
    val observations: List<String>,
    val candles: List<TradingCandle>
) {
    val spreadPips: Double get() = ((ask - bid) * 10000.0).coerceAtLeast(0.0)
}

private data class TradingCandle(val open: Double, val high: Double, val low: Double, val close: Double)


private sealed class TradingFeedState {
    data object NotConfigured : TradingFeedState()
    data object Connecting : TradingFeedState()
    data class Connected(val snapshot: TradingSnapshot) : TradingFeedState()
    data class Error(val message: String) : TradingFeedState()
}

private val tradingHttpClient = OkHttpClient.Builder()
    .connectTimeout(3, TimeUnit.SECONDS)
    .readTimeout(3, TimeUnit.SECONDS)
    .writeTimeout(3, TimeUnit.SECONDS)
    .build()

private const val METATRADER_5_WEB_TERMINAL_URL = "https://web.metatrader.app/"

private fun configureMetaTraderWebView(view: WebView) {
    view.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        javaScriptCanOpenWindowsAutomatically = false
        // The official MetaTrader terminal may open user-triggered terminal windows.
        setSupportMultipleWindows(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            safeBrowsingEnabled = true
        }
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

        // Request the desktop MT5 layout while keeping the page touch-friendly.
        userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        useWideViewPort = true
        loadWithOverviewMode = true

        // Pinch zoom remains available; no intrusive +/- controls are displayed.
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
    }
    // Zero lets WebView calculate its initial scale from the wide viewport.
    view.setInitialScale(0)
    view.webViewClient = WebViewClient()

    // Let the terminal consume vertical swipes while it can scroll. At its
    // top/bottom edge, release the gesture so the outer ISAAC workspace scrolls.
    var lastTouchY = 0f
    view.setOnTouchListener { target, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchY = event.y
                target.parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val deltaY = event.y - lastTouchY
                val terminalCanScroll = when {
                    deltaY > 0f -> target.canScrollVertically(-1)
                    deltaY < 0f -> target.canScrollVertically(1)
                    else -> false
                }
                target.parent?.requestDisallowInterceptTouchEvent(terminalCanScroll)
                lastTouchY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                target.parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        false
    }
}

@Composable
private fun MetaTraderWebTerminalSurface(
    opened: Boolean,
    workspaceMode: Boolean,
    observing: Boolean,
    onReadUpdate: (String) -> Unit,
    onReturnToSetup: () -> Unit
) {
    val context = LocalContext.current
    var webViewHost by remember { mutableStateOf<FrameLayout?>(null) }
    val popupViews = remember { mutableStateListOf<WebView>() }
    fun createChromeClient(): WebChromeClient = object : WebChromeClient() {
        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
            if (!isUserGesture) return false
            val host = webViewHost ?: return false
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            val child = WebView(context)
            configureMetaTraderWebView(child)
            child.webChromeClient = createChromeClient()
            host.addView(child, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            child.bringToFront()
            popupViews.add(child)
            transport.webView = child
            resultMsg.sendToTarget()
            return true
        }
        override fun onCloseWindow(window: WebView?) {
            if (window != null && popupViews.contains(window)) {
                webViewHost?.removeView(window)
                popupViews.remove(window)
                window.stopLoading()
                window.destroy()
            }
        }
    }
    // One persistent WebView stays in the upper chart workspace. Load changes
    // only its presentation and never recreates the login page or session.
    val webView = remember {
        WebView(context).apply {
            configureMetaTraderWebView(this)
            webChromeClient = createChromeClient()
        }
    }
    LaunchedEffect(opened) {
        if (opened && webView.url.isNullOrBlank()) webView.loadUrl(METATRADER_5_WEB_TERMINAL_URL)
    }
    BackHandler(enabled = workspaceMode) {
        onReturnToSetup()
        onReadUpdate("MT5 remains open in the upper working space.")
    }
    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            popupViews.toList().forEach { it.stopLoading(); it.destroy() }
            popupViews.clear()
            webView.destroy()
        }
    }
    LaunchedEffect(webView, observing, opened) {
        if (!opened || !observing) {
            onReadUpdate(if (!opened) "MT5 terminal is not open." else "Terminal observation is stopped.")
            return@LaunchedEffect
        }
        while (isActive) {
            val accessibility = IsaacAccessibilityService.instance
            if (accessibility != null) {
                val elements = accessibility.getTradingScreenElements()
                val textLines = elements.mapNotNull { it.text ?: it.description }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
                val elementLines = elements.take(14).map { element ->
                    val kind = if (element.clickable && element.enabled) "ACTION" else "INFO"
                    "$kind · " + element.label + " · [" + element.left + "," + element.top + "–" + element.right + "," + element.bottom + "]"
                }
                val snapshot = buildString {
                    append("MT5 ACCESSIBILITY OBSERVATION · ELEMENTS: " + elements.size)
                    if (textLines.isNotEmpty()) {
                        append("\nVISIBLE TEXT")
                        textLines.take(28).forEach { append("\n").append(it.take(180)) }
                    }
                    if (elementLines.isNotEmpty()) {
                        append("\nCONTROL POSITIONS")
                        elementLines.forEach { append("\n").append(it) }
                    }
                    if (elements.isEmpty()) append("\nNo readable terminal elements were exposed by Android Accessibility.")
                }.take(3500)
                onReadUpdate(snapshot)
            } else {
                onReadUpdate("Accessibility service is not connected. Enable ISAAC Accessibility in Android Settings.")
            }
            delay(1500L)
        }
    }
    if (opened) {
        AndroidView(
            factory = {
                FrameLayout(context).apply {
                    webViewHost = this
                    addView(webView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                }
            },
            modifier = Modifier.fillMaxWidth().height(if (workspaceMode) 440.dp else 370.dp)
        )
    } else {
        Box(Modifier.fillMaxWidth().height(235.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF07111D)).testTag("mt5-candle-chart"), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("MT5 WORKING SPACE READY", color = TradingGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("Open the official MT5 setup below to sign in.", color = TradingMuted, fontSize = 9.sp)
            }
        }
    }
}

/**
 * Dedicated second display inside the existing ISAAC workspace.
 * No chat composer or voice command is used here. The bridge is read-only:
 * this screen cannot place orders. Order execution remains a separately gated
 * MT5-side capability and is deliberately not enabled by this display.
 */
@Composable
fun IsaacTradingWorkspace(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("isaac_trading_display", Context.MODE_PRIVATE)
    }
    var bridgeUrl by remember { mutableStateOf(prefs.getString("bridge_url", "") ?: "") }
    var bridgeToken by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showTradingMenu by remember { mutableStateOf(false) }
    var showBackgroundStatus by remember { mutableStateOf(false) }
    var messageReaderLinkEnabled by remember { mutableStateOf(prefs.getBoolean("trading_voice_link_enabled", true)) }
    var terminalOpened by remember { mutableStateOf(false) }
    var terminalWorkspaceMode by remember { mutableStateOf(false) }
    var terminalObservationActive by remember { mutableStateOf(false) }
    var terminalScreenText by remember { mutableStateOf("MT5 terminal is not open.") }
    val deskScrollState = rememberScrollState()
    LaunchedEffect(terminalOpened, terminalWorkspaceMode) {
        if (terminalOpened || terminalWorkspaceMode) deskScrollState.animateScrollTo(0)
    }
    var monitoring by remember { mutableStateOf(prefs.getBoolean("monitoring_active", false) && System.currentTimeMillis() - prefs.getLong("monitor_heartbeat_ms", 0L) <= 10_000L) }
    var feedState by remember { mutableStateOf<TradingFeedState>(TradingFeedState.NotConfigured) }
    var lastUpdate by remember { mutableStateOf("No broker data received") }
    val activity = remember {
        mutableStateListOf("Trading display ready.", "Waiting for verified EURUSD demo market data.")
    }
    fun addActivity(line: String) {
        if (activity.lastOrNull() != line) {
            activity.add(0, line)
            while (activity.size > 60) activity.removeAt(activity.lastIndex)
        }
    }

    LaunchedEffect(monitoring, bridgeUrl, bridgeToken) {
        if (!monitoring) return@LaunchedEffect
        if (bridgeUrl.isBlank()) {
            feedState = TradingFeedState.NotConfigured
            addActivity("Observer started — MT5 bridge URL is not configured. No live signal is available.")
            return@LaunchedEffect
        }
        addActivity("Observer started — connecting to the configured MT5 bridge.")
        while (isActive && monitoring) {
            feedState = TradingFeedState.Connecting
            val result = if (bridgeToken.isBlank()) {
                val heartbeat = prefs.getLong("monitor_heartbeat_ms", 0L)
                if (System.currentTimeMillis() - heartbeat > 10_000L) {
                    monitoring = false
                    TradingFeedState.Error("Background monitor heartbeat expired.")
                } else {
                    prefs.getString("snapshot_json", null)?.let { parseTradingSnapshot(it) } ?: TradingFeedState.Connecting
                }
            } else {
                withContext(Dispatchers.IO) { fetchTradingSnapshot(bridgeUrl, bridgeToken) }
            }
            when (result) {
                is TradingFeedState.Connected -> {
                    val age = System.currentTimeMillis() - result.snapshot.serverTimeMs
                    if (result.snapshot.symbol != "EURUSD" || age !in 0..10_000L) {
                        feedState = TradingFeedState.Error(
                            if (result.snapshot.symbol != "EURUSD") "Wrong symbol. EURUSD only." else "Stale or future market data. Signals disabled."
                        )
                        addActivity("Safety gate: rejected invalid symbol or stale market data.")
                    } else {
                        feedState = result
                        lastUpdate = "Updated " + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                            .format(java.util.Date(result.snapshot.serverTimeMs))
                        result.snapshot.observations.take(4).forEach { addActivity(it) }
                    }
                }
                is TradingFeedState.Error -> {
                    feedState = result
                    addActivity("MT5 bridge unavailable: ${result.message}")
                }
                else -> feedState = result
            }
            delay(1000L)
        }
    }

    val snapshot = (feedState as? TradingFeedState.Connected)?.snapshot
    val feedLabel = when {
        terminalObservationActive && monitoring && feedState is TradingFeedState.Connected -> "DEMO FEED CONNECTED · SCREEN OBSERVER ACTIVE"
        terminalObservationActive && monitoring && feedState is TradingFeedState.Error -> "SCREEN OBSERVER ACTIVE · DEMO FEED ERROR"
        terminalObservationActive && monitoring -> "SCREEN OBSERVER ACTIVE · NO VERIFIED FEED"
        terminalObservationActive -> "SCREEN OBSERVATION ONLY · NO MARKET FEED"
        !monitoring -> "STOPPED"
        feedState is TradingFeedState.NotConfigured -> "WAITING FOR MT5 BRIDGE"
        feedState is TradingFeedState.Connecting -> "CONNECTING"
        feedState is TradingFeedState.Connected -> "LIVE · DEMO FEED"
        else -> "FEED ERROR · SIGNALS DISABLED"
    }
    val feedColor = when {
        terminalObservationActive && feedState is TradingFeedState.Connected -> TradingGreen
        terminalObservationActive -> TradingGold
        !monitoring -> TradingMuted
        feedState is TradingFeedState.Connected -> TradingGreen
        feedState is TradingFeedState.Error -> TradingRed
        else -> TradingGold
    }

    val signalSummary = when (val state = feedState) {
        TradingFeedState.NotConfigured -> "NO TRADE — waiting for verified EURUSD DEMO market data."
        TradingFeedState.Connecting -> "ANALYSING — connecting to a fresh EURUSD DEMO feed."
        is TradingFeedState.Connected -> "${state.snapshot.signalLabel}: ${state.snapshot.signalReason}"
        is TradingFeedState.Error -> "NO TRADE — signals disabled: ${state.message}"
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TradingBg)
            .verticalScroll(deskScrollState)
            .testTag("trading-workspace-scroll")
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("ISAAC-AI  /  TRADING DESK", color = TradingGold, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
                Text("EURUSD ONLY  ·  DEMO MODE", color = TradingMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
            Box {
                TextButton(onClick = { showTradingMenu = true }) {
                    Text("⋮", color = TradingBlue, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold)
                }
                DropdownMenu(
                    expanded = showTradingMenu,
                    onDismissRequest = { showTradingMenu = false },
                    modifier = Modifier.background(TradingPanel)
                ) {
                    DropdownMenuItem(
                        text = { Text("Background workers & status", color = Color.White) },
                        onClick = { showTradingMenu = false; showBackgroundStatus = true }
                    )
                    DropdownMenuItem(
                        text = { Text(if (messageReaderLinkEnabled) "Message Reader link: ON" else "Message Reader link: OFF", color = Color.White) },
                        onClick = {
                            messageReaderLinkEnabled = !messageReaderLinkEnabled
                            prefs.edit().putBoolean("trading_voice_link_enabled", messageReaderLinkEnabled).apply()
                            context.getSharedPreferences("isaac_message_reader", Context.MODE_PRIVATE)
                                .edit().putBoolean("trading_voice_link_enabled", messageReaderLinkEnabled).apply()
                            showTradingMenu = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Trading bridge settings", color = Color.White) },
                        onClick = { showTradingMenu = false; showSettings = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Minimize & keep workers running", color = TradingGold, fontWeight = FontWeight.Bold) },
                        onClick = {
                            showTradingMenu = false
                            val hostActivity = context as? Activity
                            if (hostActivity?.moveTaskToBack(true) != true) showBackgroundStatus = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Stop background trading monitor", color = Color(0xFFFF8A8A)) },
                        onClick = {
                            showTradingMenu = false
                            context.startService(Intent(context, IsaacTradingMonitorService::class.java).setAction(IsaacTradingMonitorService.ACTION_STOP))
                            monitoring = false
                            feedState = TradingFeedState.Error("Monitoring stopped by user.")
                            addActivity("Background trading monitor stopped by user.")
                        }
                    )
                }
            }
            TextButton(onClick = onBack, modifier = Modifier.testTag("trading-back")) { Text("BACK", color = TradingGold, fontSize = 10.sp) }
        }

        // BOX 1 — the live terminal occupies the upper chart workspace.
        TradingPanelCard(
            title = if (terminalOpened) "01  ·  MT5 EURUSD WORKING SPACE" else "01  ·  MT5 EURUSD CHART",
            subtitle = if (terminalOpened) "Official MetaTrader Web Terminal · demo first" else "Broker candles appear only after verified demo data arrives"
        ) {
            if (terminalOpened) {
                MetaTraderWebTerminalSurface(
                    opened = true,
                    workspaceMode = terminalWorkspaceMode,
                    observing = terminalObservationActive,
                    onReadUpdate = { latest -> terminalScreenText = latest },
                    onReturnToSetup = { terminalWorkspaceMode = false }
                )
                Text(
                    if (terminalWorkspaceMode) "Terminal loaded in the upper workspace. Scroll down for ISAAC Eyes and the remaining desk panels."
                    else "Sign in to the official MT5 terminal here. After the live chart appears, use Load Terminal to Working Space below.",
                    color = TradingMuted, fontSize = 9.sp, lineHeight = 13.sp
                )
            } else {
                Mt5CandleChart(snapshot?.candles.orEmpty())
                Text(if (snapshot == null) "Waiting for verified MT5 candles. No simulated prices are shown." else "MT5 bridge · EURUSD · ${snapshot.candles.size} closed candles · DEMO", color = TradingMuted, fontSize = 9.sp)
            }
        }


        // BOX 01B — controls operate on the same WebView displayed above.
        TradingPanelCard(
            title = "01B  ·  OFFICIAL METATRADER 5 WEB TERMINAL",
            subtitle = "MetaQuotes web terminal · demo account first"
        ) {
            Text(
                "Open the official MetaTrader 5 website in the upper chart workspace. Sign in there yourself using a supported DEMO account. This keeps the terminal inside the chart area and separate from ISAAC-AI. ISAAC-AI never asks for or stores your password.",
                color = TradingMuted, fontSize = 10.sp, lineHeight = 14.sp
            )
            if (!terminalOpened) {
                Button(onClick = { terminalOpened = true }, modifier = Modifier.fillMaxWidth().height(44.dp).testTag("trading-open-mt5"),
                    colors = ButtonDefaults.buttonColors(containerColor = TradingBlue, contentColor = Color(0xFF06111D))) {
                    Text("OPEN OFFICIAL METATRADER 5 WEBSITE", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(onClick = { terminalWorkspaceMode = true }, enabled = !terminalWorkspaceMode,
                    modifier = Modifier.fillMaxWidth().height(44.dp).testTag("trading-load-terminal"),
                    colors = ButtonDefaults.buttonColors(containerColor = TradingBlue, contentColor = Color(0xFF06111D))) {
                    Text(if (terminalWorkspaceMode) "MT5 IS IN THE WORKING SPACE" else "LOAD TERMINAL TO WORKING SPACE", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                if (terminalWorkspaceMode) TextButton(onClick = { terminalWorkspaceMode = false }) {
                    Text("RETURN TO SETUP CONTROLS", color = TradingMuted, fontSize = 9.sp)
                }
            }
        }

        // BOX 2 — live observation and reasoning stream.
        TradingPanelCard(title = "02  ·  ISAAC EYES — SCREEN & MARKET OBSERVATION", subtitle = "Screen reading is separate from verified market data · newest first") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(feedColor))
                Spacer(Modifier.width(6.dp))
                Text(feedLabel, modifier = Modifier.testTag("trading-feed-status"), color = feedColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(lastUpdate, color = TradingMuted, fontSize = 9.sp)
            }
            if (terminalOpened) {
                Text("MT5 TERMINAL · ACCESSIBILITY READOUT", color = TradingBlue, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text(terminalScreenText.take(900), color = Color(0xFFDCE8F5), fontSize = 8.sp, lineHeight = 11.sp, maxLines = 6)
            }
            Spacer(Modifier.height(7.dp))
            Column(
                Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 185.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                activity.take(24).forEach { line ->
                    Text("›  $line", color = Color(0xFFDCE8F5), fontSize = 10.sp, lineHeight = 14.sp)
                }
            }
            Text("START begins DEMO data monitoring and waits for a verified setup. STOP halts monitoring and prevents new entries. Broker order execution is not enabled in this build.", color = TradingMuted, fontSize = 9.sp, lineHeight = 12.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (monitoring || terminalObservationActive) {
                            if (monitoring) {
                                context.startService(Intent(context, IsaacTradingMonitorService::class.java).setAction(IsaacTradingMonitorService.ACTION_STOP))
                                monitoring = false
                                feedState = if (bridgeUrl.isBlank()) TradingFeedState.NotConfigured else TradingFeedState.Error("Monitoring stopped by user.")
                            }
                            terminalObservationActive = false
                            addActivity("ISAAC Eyes observation stopped.")
                        } else {
                            if (terminalOpened) {
                                terminalObservationActive = true
                                addActivity("ISAAC Eyes started screen-only observation. This does not verify account mode, provide live prices, or place orders.")
                            }
                            if (bridgeUrl.isNotBlank() && bridgeToken.isNotBlank()) {
                                val serviceIntent = Intent(context, IsaacTradingMonitorService::class.java).apply {
                                    action = IsaacTradingMonitorService.ACTION_START
                                    putExtra(IsaacTradingMonitorService.EXTRA_URL, bridgeUrl)
                                    putExtra(IsaacTradingMonitorService.EXTRA_TOKEN, bridgeToken)
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(serviceIntent)
                                else context.startService(serviceIntent)
                                monitoring = true
                                addActivity("Background Eyes started. Monitoring fresh EURUSD DEMO bridge data.")
                            } else if (!terminalOpened) {
                                addActivity("Open the MT5 terminal or configure the secure HTTPS MT5 bridge before monitoring.")
                                showSettings = true
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).height(43.dp).testTag("trading-start-stop"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (monitoring || terminalObservationActive) TradingRed else TradingGreen,
                        contentColor = Color(0xFF06111D)
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(if (monitoring || terminalObservationActive) "STOP" else "START", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                }
                OutlinedButton(onClick = { showSettings = true }, modifier = Modifier.height(43.dp).testTag("trading-bridge-settings"), colors = ButtonDefaults.outlinedButtonColors(contentColor = TradingBlue)) {
                    Text("BRIDGE", fontSize = 10.sp)
                }
            }
        }

        // BOX 3 — compact signal panel. Scores are confluence scores, never
        // presented as a probability of profit. Missing feed means no score.
        TradingPanelCard(title = "03  ·  SIGNAL & RISK PANEL", subtitle = "Confluence score is not a win probability") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SignalScoreCard(
                    modifier = Modifier.weight(1f),
                    label = "BUY",
                    score = snapshot?.buyScore,
                    color = TradingGreen
                )
                SignalScoreCard(
                    modifier = Modifier.weight(1f),
                    label = "SELL",
                    score = snapshot?.sellScore,
                    color = TradingRed
                )
            }
            Spacer(Modifier.height(7.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Bid  ${snapshot?.bid?.let { "%.5f".format(java.util.Locale.US, it) } ?: "—"}", color = Color.White, fontSize = 10.sp)
                Text("Ask  ${snapshot?.ask?.let { "%.5f".format(java.util.Locale.US, it) } ?: "—"}", color = Color.White, fontSize = 10.sp)
                Text("Spread  ${snapshot?.spreadPips?.let { "%.1f".format(java.util.Locale.US, it) } ?: "—"} p", color = TradingGold, fontSize = 10.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Balance  ${snapshot?.balance?.let { "%.2f".format(java.util.Locale.US, it) } ?: "—"} ${snapshot?.accountCurrency.orEmpty()}", color = Color.White, fontSize = 9.sp)
                Text("Equity  ${snapshot?.equity?.let { "%.2f".format(java.util.Locale.US, it) } ?: "—"}", color = Color.White, fontSize = 9.sp)
                Text("Float P/L  ${snapshot?.floatingProfit?.let { "%.2f".format(java.util.Locale.US, it) } ?: "—"}", color = if ((snapshot?.floatingProfit ?: 0.0) >= 0.0) TradingGreen else TradingRed, fontSize = 9.sp)
            }
            Spacer(Modifier.height(5.dp))
            Text("RULESET · EURUSD · DEMO ONLY · Breakout + Retest baseline · Risk tests 0.5% / 1% · SL 15 / TP1 30 / TP2 60 pips · Daily stop 3% · Weekly stop 6%", color = TradingGold, fontSize = 8.sp, lineHeight = 11.sp)
            Text(snapshot?.let { "${it.signalLabel}: ${it.signalReason}" } ?: signalSummary,
                modifier = Modifier.testTag("trading-signal-reason"),
                color = TradingMuted,
                fontSize = 10.sp,
                lineHeight = 14.sp
            )
            Text("Current capability: observe the terminal and analyse verified demo-feed data. This screen does not submit BUY or SELL orders.", color = TradingGold, fontSize = 9.sp)
        }
        Spacer(Modifier.height(4.dp))
    }

    if (showBackgroundStatus) {
        AlertDialog(
            onDismissRequest = { showBackgroundStatus = false },
            title = { Text("ISAAC BACKGROUND WORKERS", color = TradingGold, fontWeight = FontWeight.ExtraBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("Trading monitor: " + if (monitoring) "RUNNING" else "STOPPED", color = if (monitoring) TradingGreen else TradingMuted)
                    Text("Market feed: " + feedLabel, color = feedColor)
                    Text("Latest verified update: " + lastUpdate, color = TradingMuted)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text("Message Reader trading connection", color = Color.White, fontWeight = FontWeight.Bold)
                            Text("Allows Isaac / Message Reader to answer questions using the saved trading status and latest verified EURUSD demo snapshot.", color = TradingMuted, fontSize = 10.sp)
                        }
                        Switch(
                            checked = messageReaderLinkEnabled,
                            onCheckedChange = {
                                messageReaderLinkEnabled = it
                                prefs.edit().putBoolean("trading_voice_link_enabled", it).apply()
                                context.getSharedPreferences("isaac_message_reader", Context.MODE_PRIVATE)
                                    .edit().putBoolean("trading_voice_link_enabled", it).apply()
                            }
                        )
                    }
                    Text("The WebTerminal's visible screen-reading is not a background market feed. The read-only bridge monitor can continue while this app is minimized. A missing or stale feed must never be treated as a live signal.", color = TradingMuted, fontSize = 10.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { showBackgroundStatus = false }) { Text("DONE", color = TradingGold) }
            },
            dismissButton = {
                TextButton(onClick = {
                    context.startService(Intent(context, IsaacTradingMonitorService::class.java).setAction(IsaacTradingMonitorService.ACTION_STOP))
                    monitoring = false
                    feedState = TradingFeedState.Error("Monitoring stopped by user.")
                    addActivity("Background trading monitor stopped by user.")
                    showBackgroundStatus = false
                }) { Text("STOP MONITOR", color = TradingRed) }
            },
            containerColor = TradingPanel
        )
    }

    if (showSettings) {
        TradingSettingsDialog(
            initialUrl = bridgeUrl,
            initialToken = bridgeToken,
            onSave = { url, token ->
                bridgeUrl = url.trim().trimEnd('/')
                bridgeToken = token.trim()
                prefs.edit().putString("bridge_url", bridgeUrl).apply()
                feedState = if (bridgeUrl.isBlank()) TradingFeedState.NotConfigured else TradingFeedState.Connecting
                addActivity(if (bridgeUrl.isBlank()) "MT5 bridge URL cleared." else "MT5 bridge endpoint saved.")
                showSettings = false
            },
            onDismiss = { showSettings = false }
        )
    }
}

@Composable
private fun Mt5CandleChart(candles: List<TradingCandle>) {
    Box(Modifier.fillMaxWidth().height(235.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF07111D)).testTag("mt5-candle-chart"), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
            val grid = Color(0xFF1C3044)
            for (row in 1..4) {
                val y = size.height * row / 5f
                drawLine(grid, Offset(0f, y), Offset(size.width, y), 1f)
            }
            if (candles.isNotEmpty()) {
                val minPrice = candles.minOf { it.low }
                val maxPrice = candles.maxOf { it.high }
                val range = (maxPrice - minPrice).coerceAtLeast(0.00001)
                val slot = size.width / candles.size
                val bodyWidth = (slot * 0.58f).coerceAtLeast(1.5f)
                candles.forEachIndexed { index, candle ->
                    val x = slot * index + slot / 2f
                    fun priceY(price: Double): Float = size.height - (((price - minPrice) / range).toFloat() * size.height)
                    val color = if (candle.close >= candle.open) TradingGreen else TradingRed
                    drawLine(color, Offset(x, priceY(candle.high)), Offset(x, priceY(candle.low)), 1.2f)
                    val top = minOf(priceY(candle.open), priceY(candle.close))
                    val bottom = maxOf(priceY(candle.open), priceY(candle.close))
                    drawRect(color, Offset(x - bodyWidth / 2f, top), Size(bodyWidth, (bottom - top).coerceAtLeast(1.5f)))
                }
            }
        }
        if (candles.isEmpty()) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("MT5 BRIDGE NOT CONNECTED", color = TradingGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text("Verified M15 candles will appear here", color = TradingMuted, fontSize = 9.sp)
        }
    }
}

@Composable
private fun TradingPanelCard(
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(15.dp))
            .background(TradingPanel)
            .border(1.dp, Color(0xFF263C55), RoundedCornerShape(15.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(title, color = TradingGold, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.4.sp)
        Text(subtitle, color = TradingMuted, fontSize = 9.sp)
        content()
    }
}

@Composable
private fun SignalScoreCard(modifier: Modifier, label: String, score: Int?, color: Color) {
    Column(
        modifier.clip(RoundedCornerShape(11.dp))
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(11.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(label, color = color, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
        Text(score?.let { "$it%" } ?: "—", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text(if (score == null) "NO VERIFIED DATA" else "SETUP SCORE", color = TradingMuted, fontSize = 8.sp)
    }
}

@Composable
private fun TradingSettingsDialog(
    initialUrl: String,
    initialToken: String,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var token by remember(initialToken) { mutableStateOf(initialToken) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 560.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF101B2A))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("TRADING DISPLAY SETTINGS", color = TradingGold, fontWeight = FontWeight.ExtraBold)
            Text("MT5 DEMO BRIDGE ENDPOINT", color = TradingBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth().testTag("trading-bridge-url"),
                placeholder = { Text("https://your-secure-bridge.example") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = TradingBlue, unfocusedBorderColor = TradingMuted,
                    focusedLabelColor = TradingBlue, unfocusedLabelColor = TradingMuted
                )
            )
            Text("READ-ONLY BRIDGE TOKEN", color = TradingBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(value = token, onValueChange = { token = it }, modifier = Modifier.fillMaxWidth().testTag("trading-bridge-token"), placeholder = { Text("Enter bridge token") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = TradingBlue, unfocusedBorderColor = TradingMuted))
            Text("Use HTTPS only. The read-only token stays in screen memory and must be entered again after restarting the app. Never enter your MT5 password.", color = TradingMuted, fontSize = 10.sp)
            val validConfiguration = TradingFeedValidation.isValidBridgeConfiguration(url, token)
            var connectionCheck by remember { mutableStateOf("Not tested") }
            var checkingConnection by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            Text("CONNECTION CHECK", color = TradingBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(connectionCheck, color = if (connectionCheck.startsWith("Verified")) TradingGreen else TradingMuted, fontSize = 10.sp, lineHeight = 14.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        checkingConnection = true
                        connectionCheck = "Checking for a fresh EURUSD DEMO snapshot…"
                        scope.launch {
                            val result = fetchTradingSnapshot(url.trim().trimEnd('/'), token.trim())
                            connectionCheck = when (result) {
                                is TradingFeedState.Connected -> "Verified: fresh EURUSD DEMO data received. Signals still require complete strategy evidence."
                                is TradingFeedState.Error -> "Connection failed: ${result.message}"
                                else -> "No verified snapshot was returned."
                            }
                            checkingConnection = false
                        }
                    },
                    enabled = validConfiguration && !checkingConnection,
                    modifier = Modifier.weight(1f).testTag("trading-test-connection"),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TradingBlue)
                ) { Text(if (checkingConnection) "CHECKING…" else "TEST CONNECTION", fontSize = 9.sp) }
                TextButton(onClick = { onSave("", "") }, modifier = Modifier.testTag("trading-bridge-clear")) {
                    Text("CLEAR", color = TradingRed, fontSize = 10.sp)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("CANCEL", color = TradingMuted) }
                TextButton(onClick = { onSave(url, token) }, enabled = validConfiguration, modifier = Modifier.testTag("trading-bridge-save")) {
                    Text("SAVE", color = if (validConfiguration) TradingGold else TradingMuted, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun JSONObject.requireFiniteNumber(key: String): Double {
    val raw = opt(key) as? Number
        ?: throw IllegalStateException("Missing numeric $key")
    val value = raw.toDouble()
    if (!value.isFinite()) throw IllegalStateException("Invalid numeric $key")
    return value
}

private fun JSONObject.optionalFiniteNumber(key: String): Double? {
    if (!has(key) || isNull(key)) return null
    return requireFiniteNumber(key)
}

private fun JSONObject.requireIntegerLong(key: String): Long {
    val raw = opt(key) as? Number
        ?: throw IllegalStateException("Missing numeric $key")
    val value = raw.toDouble()
    if (!value.isFinite() || value <= 0.0 || value != value.toLong().toDouble()) {
        throw IllegalStateException("Invalid integer $key")
    }
    return value.toLong()
}

private fun JSONObject.optionalScore(key: String): Int? {
    if (!has(key) || isNull(key)) return null
    val raw = opt(key) as? Number
        ?: throw IllegalStateException("Invalid numeric $key")
    val value = raw.toDouble()
    if (!value.isFinite() || value != value.toInt().toDouble() || value !in 0.0..100.0) {
        throw IllegalStateException("Score $key must be an integer from 0 to 100")
    }
    return value.toInt()
}

private fun parseTradingSnapshot(
    jsonText: String,
    nowMs: Long = System.currentTimeMillis()
): TradingFeedState {
    return try {
        val json = JSONObject(jsonText)
        val symbol = json.optString("symbol", "")
        val accountMode = json.optString("account_mode", "")
        val bid = json.requireFiniteNumber("bid")
        val ask = json.requireFiniteNumber("ask")
        val timestamp = json.requireIntegerLong("timestamp_ms")
        if (!TradingFeedValidation.isFreshDemoSnapshot(
                symbol = symbol,
                accountMode = accountMode,
                bid = bid,
                ask = ask,
                timestampMs = timestamp,
                nowMs = nowMs
            )
        ) {
            throw IllegalStateException("Invalid, future-dated or stale EURUSD DEMO snapshot")
        }

        val balance = json.optionalFiniteNumber("balance")
        val equity = json.optionalFiniteNumber("equity")
        val floatingProfit = json.optionalFiniteNumber("floating_profit")
        val accountCurrency = json.optString("account_currency", "USD").ifBlank { "USD" }

        val rawSignal = json.opt("signal")
        if (rawSignal != null && rawSignal !is JSONObject) {
            throw IllegalStateException("Signal must be a JSON object")
        }
        val signal = rawSignal as? JSONObject
        val signalLabel = signal?.optString("label", "NO TRADE") ?: "NO TRADE"
        val buyScore = signal?.optionalScore("buy_score")
        val sellScore = signal?.optionalScore("sell_score")
        if (!TradingFeedValidation.isValidSignal(signalLabel, buyScore, sellScore)) {
            throw IllegalStateException("Signal label and directional scores are inconsistent")
        }
        val signalReason = signal?.optString("reason", "")?.trim()
            ?.takeIf { it.isNotBlank() }?.take(500)
            ?: "No complete strategy evidence supplied by the market feed."

        val observationsJson = json.optJSONArray("observations")
        val observations = buildList {
            if (observationsJson != null) {
                for (index in 0 until minOf(observationsJson.length(), 12)) {
                    val value = observationsJson.opt(index) as? String
                        ?: throw IllegalStateException("Observation entries must be text")
                    if (value.isNotBlank()) add(value.trim().take(240))
                }
            }
        }

        val candlesJson = json.optJSONArray("candles")
        if (candlesJson != null && candlesJson.length() > 60) {
            throw IllegalStateException("At most 60 chart candles are accepted")
        }
        val candles = buildList {
            if (candlesJson != null) {
                for (index in 0 until candlesJson.length()) {
                    val candle = candlesJson.optJSONObject(index)
                        ?: throw IllegalStateException("Candle entry $index is not an object")
                    val open = candle.requireFiniteNumber("open")
                    val high = candle.requireFiniteNumber("high")
                    val low = candle.requireFiniteNumber("low")
                    val close = candle.requireFiniteNumber("close")
                    if (minOf(open, high, low, close) <= 0.0 ||
                        high < maxOf(open, close, low) ||
                        low > minOf(open, close, high)
                    ) {
                        throw IllegalStateException("Candle $index has invalid OHLC relationships")
                    }
                    add(TradingCandle(open, high, low, close))
                }
            }
        }

        TradingFeedState.Connected(
            TradingSnapshot(
                symbol = symbol, bid = bid, ask = ask,
                balance = balance, equity = equity, floatingProfit = floatingProfit,
                accountCurrency = accountCurrency, serverTimeMs = timestamp,
                buyScore = buyScore, sellScore = sellScore,
                signalLabel = signalLabel,
                signalReason = signalReason,
                observations = observations, candles = candles
            )
        )
    } catch (error: Exception) {
        TradingFeedState.Error(error.message ?: "Invalid MT5 snapshot")
    }
}

private suspend fun fetchTradingSnapshot(baseUrl: String, token: String): TradingFeedState {
    return try {
        if (!baseUrl.startsWith("https://", true) || token.isBlank()) {
            throw IllegalStateException("A secure HTTPS endpoint and read-only bridge token are required.")
        }
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/api/mt5/snapshot?symbol=EURUSD")
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $token")
            .get().build()
        val jsonText = withContext(Dispatchers.IO) {
            tradingHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                response.body?.string() ?: throw IllegalStateException("Empty bridge response")
            }
        }
        parseTradingSnapshot(jsonText)
    } catch (error: Exception) {
        TradingFeedState.Error(error.message ?: "Connection failed")
    }
}
