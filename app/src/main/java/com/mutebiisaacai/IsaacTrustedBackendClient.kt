package com.mutebi.isaacai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * Authenticated client for the ISAAC Exness backend.
 *
 * Read methods verify signed broker data; the explicit DEMO submission method
 * is separate from connection checks and remains subject to server-side
 * deployment, persistent-control, preflight, journal and lifecycle gates.
 * The bearer token is supplied at runtime and is never written to logs,
 * placed in a URL, or packaged as a BuildConfig constant. Exness signing keys
 * must never be supplied to this class; they remain exclusively server-side.
 */
class IsaacTrustedBackendClient(
    baseUrl: String = DEFAULT_BASE_URL,
    private val bearerToken: String,
    private val http: OkHttpClient = defaultHttpClient()
) {
    private val root: HttpUrl = requireSecureBackendUrl(baseUrl)

    init {
        require(bearerToken.length in 32..512 && bearerToken.none(Char::isWhitespace)) {
            "A valid backend access token is required."
        }
    }

    suspend fun readConnectionBundle(): JSONObject = withContext(Dispatchers.IO) {
        get("v1/automation/diagnostics")
    }

    suspend fun readStatus(): BackendStatus = withContext(Dispatchers.IO) {
        val json = get("v1/status")
        BackendStatus(
            backendConfigured = json.optBoolean("backend_configured", false),
            demoBindingConfigured = json.optBoolean("demo_account_binding_configured", false),
            brokerConnected = json.optBoolean("broker_connected", false),
            marketDataReady = json.optBoolean("market_data_ready", false),
            automatedTradingEnabled = json.optBoolean("automated_trading_enabled", false),
            accountMode = json.optString("account_mode", "UNKNOWN"),
            reason = json.optString("reason", "Status unavailable.")
        )
    }


    suspend fun readAutomationDiagnostics(): AutomationDiagnostics = withContext(Dispatchers.IO) {
        parseAutomationDiagnostics(get("v1/automation/diagnostics"))
    }

    internal fun parseAutomationDiagnostics(json: JSONObject): AutomationDiagnostics {
        val blockersJson = json.optJSONArray("blockers") ?: JSONArray()
        val blockers = buildList {
            for (index in 0 until blockersJson.length()) {
                val value = blockersJson.optString(index).takeIf { it.isNotBlank() }
                if (value != null) add(value)
            }
        }
        val context = json.optJSONObject("strategy_context")
        val signal = json.optJSONObject("strategy_signal")
        val plan = json.optJSONObject("trade_plan")
        val rsi = context?.optDouble("rsi14_m15", Double.NaN)?.takeIf { it.isFinite() }
        val macd = context?.optDouble("macd_histogram_m15", Double.NaN)?.takeIf { it.isFinite() }
        val atr = context?.optDouble("atr14_m15", Double.NaN)?.takeIf { it.isFinite() }
        val spread = context?.optDouble("spread_pips", Double.NaN)?.takeIf { it.isFinite() }
        fun planNumber(name: String): Double? =
            plan?.optDouble(name, Double.NaN)?.takeIf { it.isFinite() }
        return AutomationDiagnostics(
            accountMode = json.optString("account_mode", "UNKNOWN"),
            demoAccountVerified = json.optBoolean("broker_demo_account_verified", false),
            brokerSnapshotReady = json.optBoolean("broker_snapshot_ready", false),
            eurusdInstrumentReady = json.optBoolean("eurusd_instrument_ready", false),
            signedTickReady = json.optBoolean("signed_tick_probe_ready", false),
            strategyContextReady = json.optBoolean("strategy_context_ready", false),
            h1Structure = context?.optString("h1_structure")?.takeIf { it.isNotBlank() },
            rsi14M15 = rsi,
            macdHistogramM15 = macd,
            atr14M15 = atr,
            spreadPips = spread,
            sessionAllowed = context?.takeIf { it.has("session_allowed") }?.optBoolean("session_allowed"),
            dataQualityOk = context?.takeIf { it.has("data_quality_ok") }?.optBoolean("data_quality_ok"),
            strategySignalReady = json.optBoolean("strategy_signal_ready", false),
            signalLabel = signal?.optString("label") ?: "NO TRADE",
            signalReason = signal?.optString("reason")?.takeIf { it.isNotBlank() },
            planAllowed = plan?.optBoolean("allowed") == true,
            entryReference = planNumber("entry_reference"),
            stopLoss = planNumber("stop_loss"),
            takeProfit1 = planNumber("take_profit_1"),
            takeProfit2 = planNumber("take_profit_2"),
            stopDistancePips = planNumber("stop_distance_pips"),
            durableJournalReady = json.optBoolean("durable_journal_ready", false),
            transactionReconciliationReady = json.optBoolean("transaction_stream_reconciliation_ready", false),
            executionRuntimeReady = json.optBoolean("trusted_execution_runtime_ready", false),
            automationControllerReady = json.optBoolean("automation_controller_ready", false),
            monitorSchedulerReady = json.optBoolean("persistent_position_monitor_scheduler_ready", false),
            orderExecutionEnabled = json.optBoolean("order_execution_enabled", false),
            automatedTradingEnabled = json.optBoolean("automated_trading_enabled", false),
            blockers = blockers,
            source = json.optString("source", "UNKNOWN")
        )
    }

    /** Read persistent operator intent; this never authorizes broker execution. */
    suspend fun readAutomationControl(): AutomationControlState = withContext(Dispatchers.IO) {
        parseAutomationControlState(get("v1/automation/control"))
    }

    /** Persist an explicit operator action and verify the exact DEMO-only state returned. */
    suspend fun setAutomationControl(action: String): AutomationControlState = withContext(Dispatchers.IO) {
        require(action == "start" || action == "pause" || action == "stop") { "Unsupported automation control action." }
        val expected = when (action) {
            "start" -> "RUNNING"
            "pause" -> "PAUSED"
            else -> "STOPPED"
        }
        parseAutomationControlState(
            postJson("v1/automation/control", JSONObject().put("action", action)),
            expectedState = expected
        )
    }

    internal fun parseAutomationControlState(
        json: JSONObject,
        expectedState: String? = null
    ): AutomationControlState {
        val state = json.optString("state", "UNKNOWN")
        val execution = json.optBoolean("execution_enabled", false)
        val submissions = json.optBoolean("order_submission_enabled", false)
        require(json.optString("account_mode") == "DEMO_ONLY") {
            "Automation controller did not confirm DEMO-only account mode."
        }
        require(json.optString("source") == "ISAAC_PERSISTENT_DEMO_CONTROLLER") {
            "Automation controller identity could not be verified."
        }
        require(state in setOf("RUNNING", "PAUSED", "STOPPED")) {
            "Automation controller returned an unknown state."
        }
        require(execution == (state == "RUNNING") && submissions == (state == "RUNNING")) {
            "Automation controller state and execution permissions do not match."
        }
        if (expectedState != null) require(state == expectedState) {
            "Automation controller did not confirm the requested $expectedState state."
        }
        return AutomationControlState(
            state = state,
            revision = json.optInt("revision", 0),
            executionEnabled = execution,
            orderSubmissionEnabled = submissions,
            source = json.optString("source"),
            accountMode = json.optString("account_mode")
        )
    }

    /** Explicitly operator-confirmed DEMO request; never called automatically. */
    suspend fun submitDemoPosition(
        request: DemoPositionRequest,
        operatorConfirmedDemo: Boolean
    ): JSONObject = withContext(Dispatchers.IO) {
        require(operatorConfirmedDemo) { "Explicit DEMO operator confirmation is required." }
        require(request.intentId.isNotBlank() && request.idempotencyKey.isNotBlank()) {
            "Execution identifiers are required."
        }
        require(request.requestedVolume.toDoubleOrNull()?.let { it > 0.0 } == true) {
            "Requested volume is invalid."
        }
        require(request.entryPrice.toDoubleOrNull()?.let { it > 0.0 } == true) {
            "Entry price is invalid."
        }
        require(request.deviation.toIntOrNull()?.let { it in 0..1000 } == true) {
            "Price deviation is invalid."
        }
        val payload = JSONObject().apply {
            put("intent_id", request.intentId)
            put("idempotency_key", request.idempotencyKey)
            put("plan", request.plan)
            put("requested_volume", request.requestedVolume)
            put("entry_price", request.entryPrice)
            put("deviation", request.deviation)
        }
        postJson("v1/demo/positions/open", payload)
    }

    /** Read the broker's bounded signed seven-day EURUSD deal history. */
    suspend fun readTradingHistory(): JSONObject = withContext(Dispatchers.IO) {
        val json = get("v1/trading/history")
        require(json.optString("source") == "EXNESS_SIGNED_DEAL_HISTORY" &&
            json.optString("account_mode") == "DEMO_ONLY" &&
            !json.optBoolean("order_execution_enabled", true)) {
            "Deal history source or execution state could not be verified."
        }
        require(json.optJSONArray("items") != null &&
            json.optInt("count", -1) == json.optJSONArray("items")!!.length()) {
            "Broker deal history is malformed."
        }
        json
    }

    /** Read broker-confirmed account, orders and positions; never trades. */
    suspend fun readTradingSnapshot(): JSONObject = withContext(Dispatchers.IO) {
        val json = get("v1/trading/snapshot")
        require(json.optString("source") == "EXNESS_SIGNED_READ_ONLY") {
            "Trading snapshot source could not be verified."
        }
        val snapshot = json.optJSONObject("snapshot")
            ?: throw IOException("Verified trading snapshot is unavailable.")
        val account = snapshot.optJSONObject("account_state")
            ?: throw IOException("Verified account figures are unavailable.")
        for (field in listOf("balance", "equity", "used_margin")) {
            val value = account.optString(field, "")
            require(value.toBigDecimalOrNull() != null) {
                "Broker account $field is missing or invalid."
            }
        }
        require(snapshot.optJSONArray("positions") != null && snapshot.optJSONArray("orders") != null) {
            "Broker positions or orders are unavailable."
        }
        json
    }

    suspend fun verifyDemoAccount(): DemoAccountVerification = withContext(Dispatchers.IO) {
        val json = get("v1/account/verification")
        DemoAccountVerification(
            verified = json.optBoolean("account_verified", false),
            demo = json.optString("account_mode", "UNKNOWN") == "DEMO",
            source = json.optString("source", "UNKNOWN"),
            orderExecutionEnabled = json.optBoolean("order_execution_enabled", false)
        )
    }

    suspend fun readCandles(
        timeframe: String,
        fromTime: String,
        count: Int = 100
    ): List<BrokerCandle> = withContext(Dispatchers.IO) {
        require(timeframe in ALLOWED_TIMEFRAMES) { "Unsupported candle timeframe." }
        require(fromTime.length in 20..40 && fromTime.endsWith("Z")) {
            "Candle start time must be a UTC ISO-8601 timestamp."
        }
        require(count in 1..1000) { "Candle count is outside the allowed range." }

        val query = mapOf(
            "instrument" to "EURUSD",
            "timeframe" to timeframe,
            "from_time" to fromTime,
            "count" to count.toString(),
            "price_type" to "bid"
        )
        val json = get("v1/market-data/candles", query)
        require(json.optString("source") == "EXNESS_SIGNED_READ_ONLY") {
            "The market-data source could not be verified."
        }
        require(json.optString("instrument") == "EURUSD") {
            "The backend returned an unexpected instrument."
        }
        val values = json.optJSONArray("candles")
            ?: throw IOException("Verified candle data is unavailable.")
        val candles = values.toCandles()
        require(candles.isNotEmpty() && candles.size <= count) {
            "The broker returned an invalid candle count."
        }
        require(candles.zipWithNext().all { (a, b) -> a.time < b.time }) {
            "Broker candle timestamps are not strictly increasing."
        }
        candles
    }


    private fun postJson(path: String, payload: JSONObject): JSONObject {
        val url = root.newBuilder().addPathSegments(path).build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $bearerToken")
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("ISAAC DEMO request was blocked (HTTP ${response.code}); no success is assumed.")
            }
            val body = response.body?.string()
                ?: throw IOException("ISAAC backend returned an empty response.")
            return try {
                JSONObject(body)
            } catch (_: Exception) {
                throw IOException("ISAAC backend returned an invalid response.")
            }
        }
    }

    private fun get(path: String, query: Map<String, String> = emptyMap()): JSONObject {
        val builder = root.newBuilder()
            .addPathSegments(path)
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        val request = Request.Builder()
            .url(builder.build())
            .header("Authorization", "Bearer $bearerToken")
            .header("Accept", "application/json")
            .get()
            .build()

        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                // Do not forward response bodies: upstream details may be sensitive.
                throw IOException("ISAAC backend request failed (HTTP ${response.code}).")
            }
            val body = response.body?.string()
                ?: throw IOException("ISAAC backend returned an empty response.")
            return try {
                JSONObject(body)
            } catch (_: Exception) {
                throw IOException("ISAAC backend returned an invalid response.")
            }
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/"
        val ALLOWED_TIMEFRAMES = setOf("M5", "M15", "H1", "H4")

        internal fun requireSecureBackendUrl(value: String): HttpUrl {
            val parsed = value.trim().toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Backend URL is invalid.")
            require(parsed.isHttps && parsed.username.isEmpty() && parsed.password.isEmpty()) {
                "Backend URL must use HTTPS and cannot contain credentials."
            }
            require(parsed.query == null && parsed.fragment == null) {
                "Backend URL cannot contain query parameters or fragments."
            }
            return parsed.newBuilder().encodedPath(
                parsed.encodedPath.trimEnd('/') + "/"
            ).build()
        }

        private fun defaultHttpClient() = OkHttpClient.Builder()
        // Ignore a stale Android/global HTTP proxy (e.g. a private 10.x.x.x:8080 host).
        // These HTTPS clients must connect directly to the configured Cloudflare Worker.
        .proxy(Proxy.NO_PROXY)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()

        internal fun JSONArray.toCandles(): List<BrokerCandle> = buildList {
            for (index in 0 until length()) {
                val item = optJSONObject(index)
                    ?: throw IOException("Broker candle record is malformed.")
                // The backend requests bid-only data. Exness may return either
                // flat OHLC fields for a single price side or nested bid/ask fields.
                // Prefer bid when present; never silently accept ask-only data.
                val prices = item.optJSONObject("bid") ?: run {
                    if (item.has("ask")) {
                        throw IOException("Verified bid candle data is unavailable.")
                    }
                    item
                }
                val candle = BrokerCandle(
                    time = item.optString("time"),
                    open = prices.optDouble("open", Double.NaN),
                    high = prices.optDouble("high", Double.NaN),
                    low = prices.optDouble("low", Double.NaN),
                    close = prices.optDouble("close", Double.NaN),
                    volume = item.optDouble("volume", Double.NaN)
                )
                require(candle.isValid()) { "Broker candle values failed validation." }
                add(candle)
            }
        }
    }
}


data class DemoPositionRequest(
    val intentId: String,
    val idempotencyKey: String,
    val plan: JSONObject,
    val requestedVolume: String,
    val entryPrice: String,
    val deviation: String
)

data class AutomationControlState(
    val state: String,
    val revision: Int,
    val executionEnabled: Boolean,
    val orderSubmissionEnabled: Boolean,
    val source: String,
    val accountMode: String
)

data class AutomationDiagnostics(
    val accountMode: String,
    val demoAccountVerified: Boolean,
    val brokerSnapshotReady: Boolean,
    val eurusdInstrumentReady: Boolean,
    val signedTickReady: Boolean,
    val strategyContextReady: Boolean,
    val h1Structure: String?,
    val rsi14M15: Double?,
    val macdHistogramM15: Double?,
    val atr14M15: Double?,
    val spreadPips: Double?,
    val sessionAllowed: Boolean?,
    val dataQualityOk: Boolean?,
    val strategySignalReady: Boolean,
    val signalLabel: String,
    val signalReason: String?,
    val planAllowed: Boolean,
    val entryReference: Double?,
    val stopLoss: Double?,
    val takeProfit1: Double?,
    val takeProfit2: Double?,
    val stopDistancePips: Double?,
    val durableJournalReady: Boolean,
    val transactionReconciliationReady: Boolean,
    val executionRuntimeReady: Boolean,
    val automationControllerReady: Boolean,
    val monitorSchedulerReady: Boolean,
    val orderExecutionEnabled: Boolean,
    val automatedTradingEnabled: Boolean,
    val blockers: List<String>,
    val source: String
)

data class BackendStatus(
    val backendConfigured: Boolean,
    val demoBindingConfigured: Boolean,
    val brokerConnected: Boolean,
    val marketDataReady: Boolean,
    val automatedTradingEnabled: Boolean,
    val accountMode: String,
    val reason: String
)

data class DemoAccountVerification(
    val verified: Boolean,
    val demo: Boolean,
    val source: String,
    val orderExecutionEnabled: Boolean
)

data class BrokerCandle(
    val time: String,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double
) {
    fun isValid(): Boolean =
        time.isNotBlank() &&
            open.isFinite() && high.isFinite() && low.isFinite() &&
            close.isFinite() && volume.isFinite() &&
            open > 0.0 && low > 0.0 && high >= maxOf(open, close, low) &&
            low <= minOf(open, close, high) && volume >= 0.0
}
