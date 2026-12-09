package com.mutebi.isaacai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Notification-based communication bridge.
 * Reads only content exposed by Android notifications; it does not bypass
 * another app's private storage or open the source app to read.
 */
data class IsaacIncomingMessage(
    val id: String,
    val packageName: String,
    val appName: String,
    val sender: String,
    val text: String,
    val timestamp: Long,
    val mediaMimeType: String = "",
    val mediaUri: String = "",
    val priority: String = "NORMAL",
    val isRead: Boolean = false,
    val canReply: Boolean = false
)

private data class IsaacReplyTarget(
    val pendingIntent: PendingIntent,
    val remoteInputs: Array<RemoteInput>
)

data class IsaacNotificationAction(val action: String, val messageId: String)

object IsaacNotificationActionBus {
    private val _pending = MutableStateFlow<IsaacNotificationAction?>(null)
    val pending: StateFlow<IsaacNotificationAction?> = _pending.asStateFlow()
    fun post(action: IsaacNotificationAction) { _pending.value = action }
    fun clear() { _pending.value = null }
}

object IsaacMessageReaderStore {
    private const val PREFS = "isaac_message_reader"
    private const val HISTORY_KEY = "message_history"
    private val lock = Any()
    private var initialized = false
    private val _messages = MutableStateFlow<List<IsaacIncomingMessage>>(emptyList())
    val messages: StateFlow<List<IsaacIncomingMessage>> = _messages.asStateFlow()
    private val replyTargets = ConcurrentHashMap<String, IsaacReplyTarget>()
    private val autoReplyHandler = Handler(Looper.getMainLooper())
    private val autoReplyCallbacks = ConcurrentHashMap<String, Runnable>()
    @Volatile private var foregroundPackageName: String = ""

    private const val AUTO_ACKNOWLEDGEMENT =
        "Hello, I’m Isaac’s AI assistant on his phone. I’ve received your message, but Isaac is currently busy. I’ll let him know when he checks his phone. Thank you for understanding."

    fun initialize(context: Context) {
        synchronized(lock) {
            if (initialized) return
            initialized = true
            val raw = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(HISTORY_KEY, null) ?: return
            val restored = mutableListOf<IsaacIncomingMessage>()
            try {
                val array = JSONArray(raw)
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    restored.add(
                        IsaacIncomingMessage(
                            id = item.optString("id"),
                            packageName = item.optString("packageName"),
                            appName = item.optString("appName"),
                            sender = item.optString("sender"),
                            text = item.optString("text"),
                            timestamp = item.optLong("timestamp"),
                            mediaMimeType = item.optString("mediaMimeType"),
                            mediaUri = item.optString("mediaUri"),
                            priority = item.optString("priority", "NORMAL"),
                            isRead = item.optBoolean("isRead", false),
                            canReply = item.optBoolean("canReply", false)
                        )
                    )
                }
            } catch (_: Exception) {
                // Damaged history must not prevent notification listening.
            }
            _messages.value = restored.take(60)
        }
    }

    fun add(
        context: Context,
        message: IsaacIncomingMessage,
        replyAction: Notification.Action?
    ): Boolean {
        initialize(context)
        synchronized(lock) {
            val remoteInputs = replyAction?.remoteInputs
            val pendingIntent = replyAction?.actionIntent
            if (remoteInputs != null && remoteInputs.isNotEmpty() && pendingIntent != null) {
                replyTargets[message.id] = IsaacReplyTarget(pendingIntent, remoteInputs)
            }
            if (_messages.value.any { it.id == message.id }) return false
            _messages.value = (listOf(message) + _messages.value).take(60)
            persist(context)
            return true
        }
    }

    fun markRead(context: Context, id: String) {
        initialize(context)
        cancelAutoAcknowledgement(id)
        synchronized(lock) {
            _messages.value = _messages.value.map {
                if (it.id == id) it.copy(isRead = true) else it
            }
            persist(context)
        }
    }

    fun findById(id: String): IsaacIncomingMessage? =
        _messages.value.firstOrNull { it.id == id }

    fun latestUnread(): IsaacIncomingMessage? =
        _messages.value.firstOrNull { !it.isRead }

    fun latestWithMedia(): IsaacIncomingMessage? =
        _messages.value.firstOrNull {
            it.mediaUri.isNotBlank() && it.mediaMimeType.startsWith("video/", true)
        }

    fun sendReply(context: Context, id: String, text: String): Boolean {
        if (text.isBlank()) return false
        val target = replyTargets[id] ?: return false
        return try {
            val fillInIntent = android.content.Intent()
            val results = Bundle()
            target.remoteInputs.forEach { input ->
                results.putCharSequence(input.resultKey, text)
            }
            RemoteInput.addResultsToIntent(target.remoteInputs, fillInIntent, results)
            target.pendingIntent.send(context, 0, fillInIntent)
            cancelAutoAcknowledgement(id)
            markRead(context, id)
            replyTargets.remove(id)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun shouldAutoAcknowledge(message: IsaacIncomingMessage): Boolean {
        val body = message.text.trim()
        if (message.mediaMimeType.startsWith("audio/", true)) return true
        if (body.isBlank()) return false
        return body.contains("?") || Regex(
            "(?i)\\b(please|can you|could you|would you|are you|were you|will you|have you|did you|do you|let me know|call me|message me|send me|where are you|when can|what time|how soon|need you|urgent|as soon as possible)\\b"
        ).containsMatchIn(body)
    }

    fun scheduleAutoAcknowledgement(context: Context, id: String) {
        val message = findById(id) ?: return
        if (!message.canReply || !shouldAutoAcknowledge(message) ||
            IsaacAccessibilityService.instance == null
        ) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("message_auto_ack_enabled", false)) return
        if (foregroundPackageName == message.packageName) return

        cancelAutoAcknowledgement(id)
        val callback = Runnable {
            autoReplyCallbacks.remove(id)
            val latest = findById(id) ?: return@Runnable
            val stillEnabled = prefs.getBoolean("message_auto_ack_enabled", false)
            val monitoringStillEnabled = prefs.getBoolean("message_reader_enabled", false)
            if (!stillEnabled || !monitoringStillEnabled || latest.isRead || !latest.canReply ||
                foregroundPackageName == latest.packageName ||
                IsaacAccessibilityService.instance == null
            ) return@Runnable
            sendReply(context.applicationContext, id, AUTO_ACKNOWLEDGEMENT)
        }
        autoReplyCallbacks[id] = callback
        autoReplyHandler.postDelayed(callback, 60_000L)
    }

    fun cancelAutoAcknowledgement(id: String) {
        autoReplyCallbacks.remove(id)?.let { autoReplyHandler.removeCallbacks(it) }
    }

    fun noteForegroundPackage(packageName: String) {
        if (packageName.isBlank()) return
        foregroundPackageName = packageName
        _messages.value.filter { it.packageName == packageName }.forEach {
            cancelAutoAcknowledgement(it.id)
        }
    }

    fun cancelAutoAcknowledgementsForNotification(notificationKey: String) {
        val prefix = notificationKey + "|"
        autoReplyCallbacks.keys.filter { it.startsWith(prefix) }.forEach {
            cancelAutoAcknowledgement(it)
        }
    }

    private fun persist(context: Context) {
        val array = JSONArray()
        _messages.value.forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("packageName", item.packageName)
                    .put("appName", item.appName)
                    .put("sender", item.sender)
                    .put("text", item.text)
                    .put("timestamp", item.timestamp)
                    .put("mediaMimeType", item.mediaMimeType)
                    .put("mediaUri", item.mediaUri)
                    .put("priority", item.priority)
                    .put("isRead", item.isRead)
                    .put("canReply", item.canReply)
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(HISTORY_KEY, array.toString())
            .apply()
    }
}

class IsaacNotificationListenerService : NotificationListenerService() {
    companion object {
        const val ACTION_READ = "com.mutebi.isaacai.action.READ_NOTIFICATION"
        const val ACTION_EXPLAIN = "com.mutebi.isaacai.action.EXPLAIN_NOTIFICATION"
        const val ACTION_TALK = "com.mutebi.isaacai.action.TALK_NOTIFICATION"
        const val ACTION_REPLY = "com.mutebi.isaacai.action.REPLY_NOTIFICATION"
        const val EXTRA_ACTION = "isaac_notification_action"
        const val EXTRA_MESSAGE_ID = "isaac_notification_message_id"
        private const val ACTION_PANEL_CHANNEL = "isaac_voice_message_prompts"
    }

    private var speech: TextToSpeech? = null
    private var speechReady = false
    private val queuedAnnouncements = ArrayDeque<String>()

    override fun onCreate() {
        super.onCreate()
        IsaacMessageReaderStore.initialize(this)
        createActionPanelChannel()
        speech = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                speechReady = true
                speech?.language = Locale.getDefault()
                speech?.setSpeechRate(0.78f)
                while (queuedAnnouncements.isNotEmpty()) {
                    speakAnnouncement(queuedAnnouncements.removeFirst())
                }
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        // Rebuild the local list without announcing old notifications again.
        try {
            activeNotifications?.forEach { sbn ->
                captureNotification(sbn, announce = false)
            }
        } catch (_: Exception) {
            // The listener may reconnect while Android is updating it.
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        captureNotification(sbn, announce = true)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        IsaacMessageReaderStore.cancelAutoAcknowledgementsForNotification(sbn.key)
        super.onNotificationRemoved(sbn)
    }

    private fun captureNotification(sbn: StatusBarNotification, announce: Boolean) {
        try {
            if (sbn.packageName == packageName) return
            val notification = sbn.notification ?: return
            if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
            if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
            if (notification.category == Notification.CATEGORY_SERVICE) return

            val prefs = getSharedPreferences("isaac_message_reader", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("message_reader_enabled", false)) return

            val extras = notification.extras ?: Bundle()
            @Suppress("DEPRECATION")
            val rawMessageBundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            val messageBundles = rawMessageBundles?.mapNotNull { it as? Bundle }.orEmpty()
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val ordinaryText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val replyAction = notification.actions?.firstOrNull {
                !it.remoteInputs.isNullOrEmpty() && it.actionIntent != null
            }
            val isMessageNotification = messageBundles.isNotEmpty() ||
                notification.category == Notification.CATEGORY_MESSAGE || replyAction != null

            val appLabel = try {
                val app = packageManager.getApplicationInfo(sbn.packageName, 0)
                packageManager.getApplicationLabel(app).toString()
            } catch (_: Exception) {
                sbn.packageName.substringAfterLast(".")
            }

            val payloads: List<Bundle?> = if (messageBundles.isNotEmpty()) {
                messageBundles
            } else {
                listOf(null)
            }
            var addedAny = false
            var latestAddedMessage: IsaacIncomingMessage? = null

            payloads.forEach { messageBundle ->
                val senderFromBundle = messageBundle?.getCharSequence("sender")?.toString()
                val sender = senderFromBundle?.takeIf { it.isNotBlank() } ?: title
                val body = messageBundle?.getCharSequence("text")?.toString()
                    ?.takeIf { it.isNotBlank() } ?: ordinaryText
                @Suppress("DEPRECATION")
                val mediaUri = messageBundle?.getParcelable("dataUri") as? Uri
                val mediaMime = messageBundle?.getString("type")
                    ?: messageBundle?.getString("dataMimeType")
                    ?: ""
                val timestamp = messageBundle?.getLong("time")?.takeIf { it > 0L } ?: sbn.postTime

                if (sender.isBlank() && body.isBlank() && mediaUri == null) return@forEach

                val id = sbn.key + "|" + timestamp + "|" +
                    (sender + body + mediaUri).hashCode().toString()
                val lower = body.lowercase(Locale.getDefault())
                val priority = when {
                    listOf("emergency", "urgent", "as soon as possible").any { lower.contains(it) } -> "HIGH"
                    listOf("important", "appointment", "meeting today").any { lower.contains(it) } -> "IMPORTANT"
                    else -> "NORMAL"
                }

                val message = IsaacIncomingMessage(
                    id = id,
                    packageName = sbn.packageName,
                    appName = appLabel,
                    sender = sender.ifBlank { appLabel },
                    text = body,
                    timestamp = timestamp,
                    mediaMimeType = mediaMime,
                    mediaUri = mediaUri?.toString().orEmpty(),
                    priority = priority,
                    canReply = replyAction != null
                )
                if (IsaacMessageReaderStore.add(this, message, replyAction)) {
                    addedAny = true
                    latestAddedMessage = message
                }
            }

            if (announce && addedAny && prefs.getBoolean("hands_free_enabled", false)) {
                val handsFreeIntent = Intent(this, IsaacHandsFreeService::class.java).apply {
                    action = IsaacHandsFreeService.ACTION_MESSAGE_ARRIVED
                    putExtra(IsaacHandsFreeService.EXTRA_MESSAGE_ID, latestAddedMessage?.id.orEmpty())
                }
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(handsFreeIntent)
                    else startService(handsFreeIntent)
                } catch (_: Exception) {
                    // Android may block microphone access if the foreground service was stopped.
                }
            }

            if (announce && addedAny && isMessageNotification &&
                latestAddedMessage?.canReply == true
            ) {
                IsaacMessageReaderStore.scheduleAutoAcknowledgement(this, latestAddedMessage!!.id)
            }

            if (announce && addedAny &&
                prefs.getBoolean("message_reader_announcements", true) &&
                !prefs.getBoolean("hands_free_enabled", false)
            ) {
                val target = latestAddedMessage
                if (target != null) showActionPanel(target, isMessageNotification)
                val announcement = if (isMessageNotification) {
                    "Boss, you have a new message from " + appLabel + ". I have displayed options to read it, explain it, or talk to me."
                } else {
                    "Boss, you have a new notification from " + appLabel + ". I have displayed options to read it, explain it, or talk to me."
                }
                if (speechReady) speakAnnouncement(announcement)
                else if (queuedAnnouncements.size < 5) queuedAnnouncements.addLast(announcement)
            }
        } catch (_: Exception) {
            // One malformed notification must not stop the listener.
        }
    }

    private fun createActionPanelChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                ACTION_PANEL_CHANNEL,
                "ISAAC voice message prompts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Compact prompts with Read it, Explain it, and Talk to ISAAC actions."
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun showActionPanel(message: IsaacIncomingMessage, isMessage: Boolean) {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val title = if (isMessage) "ISAAC has a new message" else "ISAAC found new information"
            val body = buildString {
                append(message.appName)
                if (message.sender.isNotBlank() && message.sender != message.appName) append(" · ").append(message.sender)
                append("\nChoose what you want ISAAC to do.")
                if (message.text.isNotBlank()) append("\n").append(message.text.take(180))
            }
            fun actionIntent(action: String): PendingIntent {
                val intent = Intent(this, MainActivity::class.java).apply {
                    putExtra(EXTRA_ACTION, action)
                    putExtra(EXTRA_MESSAGE_ID, message.id)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                val requestCode = (message.id + action).hashCode()
                return PendingIntent.getActivity(
                    this,
                    requestCode,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, ACTION_PANEL_CHANNEL)
            } else {
                Notification.Builder(this).setPriority(Notification.PRIORITY_HIGH)
            }
            val notification = builder
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(title)
                .setContentText(message.appName + " · Tap here to talk to ISAAC")
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(actionIntent(ACTION_TALK))
                .addAction(Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_play),
                    "READ IT",
                    actionIntent(ACTION_READ)
                ).build())
                .addAction(Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_info_details),
                    "EXPLAIN IT",
                    actionIntent(ACTION_EXPLAIN)
                ).build())
                .apply {
                    if (message.canReply) {
                        addAction(Notification.Action.Builder(
                            Icon.createWithResource(this@IsaacNotificationListenerService, android.R.drawable.ic_menu_send),
                            "REPLY",
                            actionIntent(ACTION_REPLY)
                        ).build())
                    }
                }
                .build()
            manager.notify(message.id.hashCode(), notification)
        } catch (_: Exception) {
            // Notification access may be granted while posting notifications is restricted.
        }
    }

    private fun speakAnnouncement(text: String) {
        try {
            speech?.speak(
                text,
                TextToSpeech.QUEUE_ADD,
                null,
                "ISAAC_NOTIFICATION_" + System.currentTimeMillis()
            )
        } catch (_: Exception) {
            // Speech is optional; the notification remains available in the app.
        }
    }

    override fun onDestroy() {
        speech?.stop()
        speech?.shutdown()
        speech = null
        speechReady = false
        queuedAnnouncements.clear()
        super.onDestroy()
    }
}
