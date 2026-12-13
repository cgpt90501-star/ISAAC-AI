package com.mutebi.isaacai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Authenticated, read-only client for ISAAC's trusted backend.
 *
 * The bearer token is supplied at runtime and is never written to disk, logged,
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
        const val DEFAULT_BASE_URL = "https://isaac-ai-trusted-backend.mutebiisaac333.workers.dev/"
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
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()

        private fun JSONArray.toCandles(): List<BrokerCandle> = buildList {
            for (index in 0 until length()) {
                val item = optJSONObject(index)
                    ?: throw IOException("Broker candle record is malformed.")
                // Exness bid/ask candles contain nested price objects. This client
                // requests bid explicitly and refuses an unlabelled or missing bid side.
                val bid = item.optJSONObject("bid")
                    ?: throw IOException("Verified bid candle data is unavailable.")
                val candle = BrokerCandle(
                    time = item.optString("time"),
                    open = bid.optDouble("open", Double.NaN),
                    high = bid.optDouble("high", Double.NaN),
                    low = bid.optDouble("low", Double.NaN),
                    close = bid.optDouble("close", Double.NaN),
                    volume = item.optDouble("volume", Double.NaN)
                )
                require(candle.isValid()) { "Broker candle values failed validation." }
                add(candle)
            }
        }
    }
}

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
