package com.mutebi.isaacai

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import org.json.JSONObject
import java.io.File

data class IsaacMessageReaderCheckup(
    val report: String,
    val spokenSummary: String,
    val logFileName: String
)

/**
 * On-demand checks for settings and capabilities Android actually exposes.
 * It deliberately does not inspect message bodies, screenshots, passwords,
 * private app databases, or the Trading Display's configuration.
 */
object IsaacMessageReaderDiagnostics {
    private const val LOG_FILE = "message_reader_diagnostics.jsonl"

    fun run(context: Context): IsaacMessageReaderCheckup {
        val app = context.applicationContext
        val reader = app.getSharedPreferences("isaac_message_reader", Context.MODE_PRIVATE)
        val workspace = app.getSharedPreferences("isaac_workspace_preferences", Context.MODE_PRIVATE)
        val items = mutableListOf<Triple<String, String, String>>()

        val readerEnabled = reader.getBoolean("message_reader_enabled", false)
        val notificationAccess = hasNotificationAccess(app)
        items += Triple(
            "Notification access",
            when {
                notificationAccess -> "READY"
                readerEnabled -> "NEEDS ATTENTION"
                else -> "OFF"
            },
            when {
                notificationAccess -> "Android allows Message Reader to receive notification events."
                readerEnabled -> "Grant notification access if you want Message Reader to read notification previews."
                else -> "Message Reader monitoring is off, so notification access is not currently required."
            }
        )

        items += Triple(
            "Message Reader",
            if (readerEnabled) "ON" else "OFF",
            if (readerEnabled) "Notification reading is enabled in ISAAC-AI."
            else "Notification reading is currently off; this may be intentional."
        )

        val announcementsEnabled = reader.getBoolean("message_reader_announcements", true)
        items += Triple(
            "Message Reader announcements",
            if (announcementsEnabled) "ON" else "OFF",
            if (announcementsEnabled) "Gentle app-level notification announcements are enabled."
            else "Gentle notification announcements are disabled."
        )

        val autoAcknowledgements = reader.getBoolean("message_auto_ack_enabled", false)
        items += Triple(
            "Automatic message acknowledgements",
            if (autoAcknowledgements) "REVIEW" else "SAFE",
            if (autoAcknowledgements) "Automatic acknowledgements are enabled; review this setting carefully."
            else "Automatic acknowledgements are disabled."
        )

        val handsFreeEnabled = reader.getBoolean("hands_free_enabled", false)
        val microphoneGranted = Build.VERSION.SDK_INT < 23 ||
            app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        items += Triple(
            "Hands-Free microphone",
            when {
                handsFreeEnabled && microphoneGranted -> "READY"
                handsFreeEnabled -> "NEEDS ATTENTION"
                else -> "OFF"
            },
            when {
                handsFreeEnabled && microphoneGranted -> "Hands-Free is enabled and microphone permission is granted."
                handsFreeEnabled -> "Hands-Free is enabled, but microphone permission is not granted."
                else -> "Hands-Free is off; enable it only when you want voice listening."
            }
        )

        val accessibilityEnabled = hasAccessibilityAccess(app)
        val accessibilityConnected = IsaacAccessibilityService.instance != null
        items += Triple(
            "Eyes and Hands accessibility",
            when {
                accessibilityEnabled && accessibilityConnected -> "READY"
                accessibilityEnabled -> "WAITING"
                else -> "NEEDS ATTENTION"
            },
            when {
                accessibilityEnabled && accessibilityConnected -> "The accessibility service is enabled and connected. It can read exposed screen controls and perform supported gestures."
                accessibilityEnabled -> "Android lists the service as enabled, but the service is not currently connected."
                else -> "Enable ISAAC-AI under Android Accessibility settings to use Eyes and Hands."
            }
        )

        val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryExempt = Build.VERSION.SDK_INT < 23 || power.isIgnoringBatteryOptimizations(app.packageName)
        items += Triple(
            "Battery optimisation",
            if (batteryExempt) "INFO" else "REVIEW",
            if (batteryExempt) "ISAAC-AI is exempt from battery optimisation."
            else "Samsung or Android may restrict long-running background listening. Review battery settings if services stop unexpectedly."
        )

        val launcherVoice = workspace.getBoolean("iphone_launcher_voice_enabled", true)
        val launcherAppOpening = workspace.getBoolean("iphone_launcher_voice_open_apps", true)
        items += Triple(
            "Launcher voice controls",
            "INFO",
            "Voice commands: " + (if (launcherVoice) "on" else "off") + "; voice app opening: " + (if (launcherAppOpening) "on" else "off") + "."
        )

        val savedTask = TaskCheckpointStore(app).load()
        items += Triple(
            "Long-term task checkpoint",
            when (savedTask?.status) {
                GoalTaskStatus.ACTIVE -> "ACTIVE"
                GoalTaskStatus.PAUSED -> "PAUSED"
                GoalTaskStatus.COMPLETED -> "INFO"
                GoalTaskStatus.CANCELLED, null -> "IDLE"
            },
            when (savedTask?.status) {
                GoalTaskStatus.ACTIVE -> "A saved task is active: " + safeText(savedTask.goal, 120)
                GoalTaskStatus.PAUSED -> "A saved task is paused and can be resumed: " + safeText(savedTask.goal, 120)
                GoalTaskStatus.COMPLETED -> "The last saved task is complete."
                GoalTaskStatus.CANCELLED, null -> "No unfinished task checkpoint is saved."
            }
        )

        val launchableApps = try {
            app.packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                0
            ).size
        } catch (_: Exception) { -1 }
        items += Triple(
            "Installed launchable apps",
            "INFO",
            if (launchableApps >= 0) "$launchableApps launchable app entries are visible to Android. This does not prove each app works internally."
            else "Android did not provide the installed-app count."
        )

        val version = try {
            app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) { "unknown" }
        val device = Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE
        val attention = items.count {
            it.second == "NEEDS ATTENTION" || it.second == "WAITING" ||
                it.second == "REVIEW" || it.second == "PAUSED"
        }
        val report = buildString {
            appendLine("ISAAC-AI QUICK CHECKUP")
            appendLine("Device: $device")
            appendLine("App version: $version")
            appendLine("Review items: $attention")
            items.forEach { (name, status, detail) ->
                appendLine("[$status] $name — $detail")
            }
            appendLine("Limitations: Android does not expose every private setting or another app's internal health. Screen reading is limited to accessibility text and controls exposed by the current app.")
            appendLine("Trading Display settings and trading behaviour were not inspected or changed.")
            appendLine("Saved local log: $LOG_FILE")
            append("GitHub sync: not configured in this app build; no GitHub credential is embedded in the APK.")
        }

        appendEvent(
            app,
            event = "APP_CHECKUP",
            goal = "User-requested ISAAC-AI settings and capability check",
            detail = "Review items: $attention; device: $device; app version: $version"
        )
        appendFullReport(app, report)

        val summary = if (attention == 0) {
            "Boss, the available ISAAC-AI checks look ready. I also saved the checkup report locally."
        } else {
            "Boss, I found $attention settings or service items to review. I have listed them in the Working Space and saved the report locally."
        }
        return IsaacMessageReaderCheckup(report, summary, LOG_FILE)
    }

    fun appendTaskEvent(
        context: Context,
        event: String,
        goal: String,
        action: String = "",
        detail: String = ""
    ) {
        appendEvent(context.applicationContext, event, goal, action, detail)
    }

    private fun appendEvent(
        context: Context,
        event: String,
        goal: String,
        action: String = "",
        detail: String = ""
    ) {
        try {
            val record = JSONObject()
                .put("timestamp_ms", System.currentTimeMillis())
                .put("event", safeText(event, 80))
                .put("goal", safeText(goal, 300))
                .put("action", safeText(action, 180))
                .put("detail", safeText(detail, 500))
            File(context.filesDir, LOG_FILE).appendText(record.toString() + "\n")
        } catch (_: Exception) {
            // A diagnostics log failure must never stop Message Reader or tasks.
        }
    }

    private fun appendFullReport(context: Context, report: String) {
        try {
            val record = JSONObject()
                .put("timestamp_ms", System.currentTimeMillis())
                .put("event", "APP_CHECKUP_REPORT")
                .put("report", report.take(6000))
            File(context.filesDir, LOG_FILE).appendText(record.toString() + "\n")
        } catch (_: Exception) {
            // A report log failure must never interrupt the checkup.
        }
    }

    private fun hasNotificationAccess(context: Context): Boolean {
        return try {
            val component = ComponentName(context, IsaacNotificationListenerService::class.java)
            if (Build.VERSION.SDK_INT >= 27) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.isNotificationListenerAccessGranted(component)
            } else {
                val raw = Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners"
                ).orEmpty()
                raw.split(":").any { ComponentName.unflattenFromString(it.trim()) == component }
            }
        } catch (_: Exception) { false }
    }

    private fun hasAccessibilityAccess(context: Context): Boolean {
        return try {
            val component = ComponentName(context, IsaacAccessibilityService::class.java)
            val raw = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            raw.split(":").any { ComponentName.unflattenFromString(it.trim()) == component }
        } catch (_: Exception) { false }
    }

    private fun safeText(value: String, limit: Int): String {
        val redacted = value.replace(
            Regex("(?i)(password|passcode|one[- ]time code|verification code|otp)\\s*[:=]?\\s*[^\\s,;]+"),
            "$1=[redacted]"
        )
        return redacted.trim().take(limit)
    }
}
