package com.mutebi.isaacai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Persistent read-only EURUSD DEMO feed watcher. It never sends or modifies orders. */
class IsaacTradingMonitorService : Service() {
    companion object {
        const val ACTION_START = "com.mutebi.isaacai.trading.START"
        const val ACTION_STOP = "com.mutebi.isaacai.trading.STOP"
        const val EXTRA_URL = "bridge_url"
        const val EXTRA_TOKEN = "bridge_token"
        private const val CHANNEL_ID = "isaac_trading_monitor"
        private const val NOTIFICATION_ID = 7421
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            monitorJob?.cancel()
            getSharedPreferences("isaac_trading_display", MODE_PRIVATE).edit()
                .putBoolean("monitoring_active", false).putString("status", "STOPPED").apply()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START) return START_NOT_STICKY
        val url = intent.getStringExtra(EXTRA_URL).orEmpty().trim().trimEnd('/')
        val token = intent.getStringExtra(EXTRA_TOKEN).orEmpty().trim()
        if (!url.startsWith("https://", true) || token.isBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("Connecting to EURUSD DEMO bridge"))
        monitorJob?.cancel()
        monitorJob = scope.launch {
            val prefs = getSharedPreferences("isaac_trading_display", MODE_PRIVATE)
            prefs.edit().putBoolean("monitoring_active", true).putString("status", "CONNECTING").putLong("monitor_heartbeat_ms", System.currentTimeMillis()).apply()
            while (isActive) {
                try {
                    val request = Request.Builder()
                        .url(url + "/api/mt5/snapshot?symbol=EURUSD")
                        .header("Accept", "application/json")
                        .header("Authorization", "Bearer $token")
                        .get().build()
                    val payload = client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                        response.body?.string() ?: throw IllegalStateException("Empty bridge response")
                    }
                    val json = JSONObject(payload)
                    // Require actual JSON numbers; do not silently coerce strings or booleans.
                    val bid = (json.opt("bid") as? Number)?.toDouble()
                        ?: throw IllegalStateException("Missing numeric bid")
                    val ask = (json.opt("ask") as? Number)?.toDouble()
                        ?: throw IllegalStateException("Missing numeric ask")
                    val rawTimestamp = json.opt("timestamp_ms") as? Number
                        ?: throw IllegalStateException("Missing numeric source timestamp")
                    val timestamp = rawTimestamp.toLong()
                    val now = System.currentTimeMillis()
                    val timestampIsInteger = rawTimestamp.toDouble().isFinite() &&
                        rawTimestamp.toDouble() == timestamp.toDouble()
                    val valid = timestampIsInteger && TradingFeedValidation.isFreshDemoSnapshot(
                        symbol = json.optString("symbol"),
                        accountMode = json.optString("account_mode"),
                        bid = bid,
                        ask = ask,
                        timestampMs = timestamp,
                        nowMs = now
                    )
                    if (!valid) throw IllegalStateException("Invalid, future-dated or stale EURUSD DEMO snapshot")
                    prefs.edit().putString("snapshot_json", payload)
                        .putLong("last_update_ms", timestamp).putLong("monitor_heartbeat_ms", now).putBoolean("monitoring_active", true).putString("status", "LIVE_DEMO").apply()
                    val manager = getSystemService(NotificationManager::class.java)
                    manager.notify(NOTIFICATION_ID, buildNotification("EURUSD DEMO feed is fresh · read-only"))
                } catch (error: Exception) {
                    prefs.edit().putString("status", "FEED_ERROR")
                        .putString("last_error", error.message ?: "Feed unavailable").putLong("monitor_heartbeat_ms", System.currentTimeMillis()).putBoolean("monitoring_active", true).apply()
                    val manager = getSystemService(NotificationManager::class.java)
                    manager.notify(NOTIFICATION_ID, buildNotification("Feed unavailable · no verified signal"))
                }
                delay(2_000L)
            }
        }
        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "ISAAC Trading Monitor", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder.setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("ISAAC-AI · EURUSD Eyes")
            .setContentText(message)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        getSharedPreferences("isaac_trading_display", MODE_PRIVATE).edit()
            .putBoolean("monitoring_active", false).apply()
        scope.cancel()
        super.onDestroy()
    }
}
