package com.mutebi.isaacai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.pm.PackageManager
import android.media.AudioManager
import android.app.KeyguardManager
import android.provider.MediaStore
import android.view.KeyEvent
import android.content.Intent
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * User-enabled, persistent hands-free listener for the Message Reader.
 *
 * Android's SpeechRecognizer is a one-utterance API, so the service safely
 * starts a fresh recognition session after each result/error. The foreground
 * service and Android microphone privacy indicator remain active until the
 * user turns Hands-Free Mode off in Message Reader.
 */
class IsaacHandsFreeService : Service(), TextToSpeech.OnInitListener {
    companion object {
        const val ACTION_ENABLE = "com.mutebi.isaacai.handsfree.ENABLE"
        const val ACTION_MESSAGE_ARRIVED = "com.mutebi.isaacai.handsfree.MESSAGE"
        const val EXTRA_MESSAGE_ID = "message_id"
        private const val CHANNEL = "isaac_hands_free"
        private const val ID = 74021
        private const val PREFS = "isaac_message_reader"
        private const val PREF_ENABLED = "hands_free_enabled"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var speechReady = false
    private var listeningEnabled = false
    private var recognitionInProgress = false
    private var speaking = false
    private var currentMessageId = ""
    private var pendingSpeech: String? = null
    private var lastSpokenResponse: String = ""
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private val networkExecutor = Executors.newSingleThreadExecutor()
    private val groqClient = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()

    private val taskStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            val status = intent?.getStringExtra(IsaacMessageReaderTaskBridge.EXTRA_STATUS).orEmpty()
            if (listeningEnabled && status.isNotBlank()) finish(status)
        }
    }

    private fun keepCpuAwake() {
        try {
            val held = cpuWakeLock
            if (held?.isHeld == true) return
            val power = getSystemService(POWER_SERVICE) as PowerManager
            cpuWakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ISAAC:HandsFree").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            updateNotice("Hands-free is active · Android may suspend background listening")
        }
    }

    private fun releaseCpuWakeLock() {
        try {
            cpuWakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        } finally {
            cpuWakeLock = null
        }
    }

    private val restartListening = Runnable {
        if (listeningEnabled && !speaking && !recognitionInProgress) listen()
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val taskStatusFilter = IntentFilter(IsaacMessageReaderTaskBridge.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(taskStatusReceiver, taskStatusFilter, android.content.Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(taskStatusReceiver, taskStatusFilter)
        }
        tts = TextToSpeech(this, this)

        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) {
                        recognitionInProgress = true
                        updateNotice("Microphone active · waiting for your voice")
                    }

                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit

                    override fun onError(error: Int) {
                        recognitionInProgress = false
                        if (listeningEnabled) scheduleListening(
                            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1200L else 700L
                        )
                    }

                    override fun onResults(results: android.os.Bundle?) {
                        recognitionInProgress = false
                        val phrase = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                            .trim()
                        if (phrase.isBlank()) scheduleListening(500L)
                        else handleCommand(phrase)
                    }

                    override fun onPartialResults(partialResults: android.os.Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
                })
            }
        }
    }

    private fun requestGroq(messages: JSONArray, maxTokens: Int): String {
        val key = BuildConfig.GROQ_KEY.trim()
        if (key.isBlank()) throw IllegalStateException("The AI service key is unavailable.")
        val payload = JSONObject()
            .put("model", GROQ_MODEL)
            .put("messages", messages)
            .put("tool_choice", "none")
            .put("temperature", 0.2)
            .put("max_tokens", maxTokens)
            .toString()
        val request = Request.Builder()
            .url(GROQ_URL)
            .addHeader("Authorization", "Bearer " + key)
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return groqClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val root = try { JSONObject(body) } catch (_: Exception) { JSONObject() }
            if (!response.isSuccessful) {
                val detail = root.optJSONObject("error")?.optString("message").orEmpty()
                throw IllegalStateException(detail.ifBlank { "AI service returned HTTP " + response.code + "." })
            }
            val answer = root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?.trim()
                .orEmpty()
            if (answer.isBlank()) throw IllegalStateException("AI service returned an empty answer.")
            answer
        }
    }

    private fun explainMessage(message: IsaacIncomingMessage) {
        cancelRecognition()
        updateNotice("Preparing an explanation for " + message.sender)
        networkExecutor.execute {
            val source = message.text.ifBlank {
                "The notification from " + message.appName + " did not include a readable text preview."
            }
            val explanation = try {
                val request = JSONArray()
                    .put(JSONObject().put("role", "system").put("content", "Explain the supplied phone notification clearly and simply. Identify what it means, any requested action, dates or deadlines, and anything the user should be careful about. Do not invent details. Speak naturally and address the user as boss."))
                    .put(JSONObject().put("role", "user").put("content", "App: " + message.appName + "\nSender: " + message.sender + "\nNotification: " + source))
                requestGroq(request, 520)
            } catch (_: Exception) {
                "I could not reach the AI explanation service. The available message says: " + source
            }
            handler.post {
                if (listeningEnabled) {
                    IsaacMessageReaderStore.markRead(this, message.id)
                    finish("Boss, let me explain it. " + explanation)
                }
            }
        }
    }

    private fun prepareAndSendReply(message: IsaacIncomingMessage, userIntent: String) {
        cancelRecognition()
        updateNotice("Preparing a reply for " + message.sender)
        networkExecutor.execute {
            val fallback = if (
                userIntent.contains("busy", true) ||
                userIntent.contains("occupied", true) ||
                userIntent.contains("cannot talk", true) ||
                userIntent.contains("not free", true)
            ) {
                "Hello, I’m a little busy at the moment. I’ll get back to you as soon as I can. Thank you for understanding."
            } else {
                userIntent.trim().let {
                    if (it.endsWith(".") || it.endsWith("!") || it.endsWith("?")) it else it + "."
                }
            }
            val draft = try {
                val request = JSONArray()
                    .put(JSONObject().put("role", "system").put("content", "Rewrite the user's intended reply as a concise, natural, polite message suitable for WhatsApp or another messaging app. Preserve the user's meaning and facts. Do not add promises, dates, explanations, or personal details the user did not provide. Return only the message text."))
                    .put(JSONObject().put("role", "user").put("content", "Recipient: " + message.sender + "\nUser's intended reply: " + userIntent))
                requestGroq(request, 180).trim().trim('"').ifBlank { fallback }
            } catch (_: Exception) {
                fallback
            }
            val sent = try {
                IsaacMessageReaderStore.sendReply(this, message.id, draft) ||
                    IsaacNotificationListenerService.instance
                        ?.sendReplyFromActiveNotification(message.id, draft) == true
            } catch (_: Exception) {
                false
            }
            handler.post {
                if (listeningEnabled) {
                    if (sent) {
                        currentMessageId = IsaacMessageReaderStore.latestUnread()?.id.orEmpty()
                        finish("Boss, I sent this to " + message.sender + ": " + draft)
                    } else {
                        finish("I prepared a reply for " + message.sender + ", but Android did not provide a working quick-reply action. Nothing was sent.")
                    }
                }
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL, "ISAAC Hands-Free Mode", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            speechReady = false
            scheduleListening(500L)
            return
        }
        speechReady = true
        tts?.language = Locale.getDefault()
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                handler.post { speaking = true }
            }

            override fun onDone(utteranceId: String?) {
                handler.post {
                    speaking = false
                    scheduleListening(450L)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handler.post {
                    speaking = false
                    scheduleListening(450L)
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                handler.post {
                    speaking = false
                    scheduleListening(450L)
                }
            }
        })
        pendingSpeech?.also {
            pendingSpeech = null
            announceThenListen(it)
        } ?: scheduleListening(350L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val preferences = getSharedPreferences(PREFS, MODE_PRIVATE)
        when (intent?.action) {
            ACTION_ENABLE -> {
                preferences.edit().putBoolean(PREF_ENABLED, true).apply()
                listeningEnabled = true
                startForeground(ID, notice("Starting hands-free microphone"))
                keepCpuAwake()
                announceThenListen("Hands-free mode is on, boss. I will keep listening until you turn it off.")
            }

            ACTION_MESSAGE_ARRIVED -> {
                if (!preferences.getBoolean(PREF_ENABLED, false)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                listeningEnabled = true
                currentMessageId = intent.getStringExtra(EXTRA_MESSAGE_ID).orEmpty()
                startForeground(ID, notice("New message · listening for your instruction"))
                keepCpuAwake()
                cancelRecognition()
                val message = IsaacMessageReaderStore.findById(currentMessageId)
                val prompt = if (message != null) {
                    "Boss, a new message from ${message.sender}. Say read it, explain it, or reply."
                } else {
                    "Boss, a new notification arrived. Tell me what you would like me to do."
                }
                announceThenListen(prompt)
            }

            else -> {
                // START_STICKY can recreate the service with a null intent.
                if (preferences.getBoolean(PREF_ENABLED, false)) {
                    listeningEnabled = true
                    startForeground(ID, notice("Restoring hands-free microphone"))
                    keepCpuAwake()
                    scheduleListening(700L)
                } else {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        return START_STICKY
    }

    private fun notice(status: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
            else Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        return builder.setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ISAAC Hands-Free Mode")
            .setContentText(status)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun updateNotice(status: String) {
        if (listeningEnabled) {
            getSystemService(NotificationManager::class.java)?.notify(ID, notice(status))
        }
    }

    private fun scheduleListening(delayMillis: Long) {
        handler.removeCallbacks(restartListening)
        if (listeningEnabled) handler.postDelayed(restartListening, delayMillis)
    }

    private fun listen() {
        if (!listeningEnabled || speaking || recognitionInProgress) return
        val engine = recognizer
        if (engine == null) {
            updateNotice("Speech recognition unavailable · check Android voice service")
            return
        }
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-UG")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            // Keep the mic session open for up to one minute while waiting for a command.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 60_000L)
            // After a spoken command, finish promptly once the user pauses.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_400L)
        }
        try {
            recognitionInProgress = true
            engine.startListening(request)
        } catch (_: Exception) {
            recognitionInProgress = false
            updateNotice("Could not start microphone · checking again")
            scheduleListening(1500L)
        }
    }

    private fun announceThenListen(text: String) {
        handler.removeCallbacks(restartListening)
        if (!listeningEnabled) return
        cancelRecognition()
        if (!speechReady || tts == null) {
            pendingSpeech = text
            return
        }
        speaking = true
        val result = tts?.speak(
            text,
            TextToSpeech.QUEUE_FLUSH,
            null,
            "ISAAC_HANDSFREE_${System.nanoTime()}"
        ) ?: TextToSpeech.ERROR
        if (result == TextToSpeech.ERROR) {
            speaking = false
            scheduleListening(500L)
        }
    }

    private fun cancelRecognition() {
        handler.removeCallbacks(restartListening)
        if (recognitionInProgress) {
            try { recognizer?.cancel() } catch (_: Exception) { }
        }
        recognitionInProgress = false
    }

    private fun openMessagingApp(packageName: String, label: String) {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        if (launch == null) { finish("Boss, " + label + " is not installed."); return }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { startActivity(launch); finish("Opening " + label + ", boss.") }
        catch (_: Exception) { finish("I could not open " + label + ".") }
    }

    /**
     * Launch an installed application by its visible launcher label.
     * Android may block a background activity launch while the phone is locked;
     * in that case we explain the restriction instead of claiming success.
     */
    private fun isPhoneLockedOrScreenOff(): Boolean {
        val power = getSystemService(POWER_SERVICE) as PowerManager
        val keyguard = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        return !power.isInteractive || keyguard.isKeyguardLocked
    }

    private fun openInstalledAppByVoice(requestedName: String): Boolean {
        if (isPhoneLockedOrScreenOff()) {
            finish("Boss, unlock your phone and turn the screen on before I open an app. I can still control music that is already playing.")
            return true
        }
        val wanted = requestedName.lowercase(Locale.getDefault())
            .replace(Regex("[^a-z0-9 ]"), " ").trim()
        if (wanted.isBlank()) return false
        return try {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val matches = packageManager.queryIntentActivities(launcherIntent, 0)
            val selected = matches.firstOrNull { info ->
                val label = info.loadLabel(packageManager).toString()
                    .lowercase(Locale.getDefault())
                    .replace(Regex("[^a-z0-9 ]"), " ").trim()
                label == wanted || label.contains(wanted) || wanted.contains(label)
            } ?: return false
            val launch = packageManager.getLaunchIntentForPackage(selected.activityInfo.packageName)
                ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
            finish("Opening " + selected.loadLabel(packageManager) + ", boss.")
            true
        } catch (_: SecurityException) {
            finish("Android is blocking app opening while the phone is locked. Unlock your phone and ask me again.")
            true
        } catch (_: Exception) {
            finish("I could not open that app. Please unlock the phone and try again.")
            true
        }
    }

    private fun sendMediaKey(keyCode: Int, confirmation: String) {
        try {
            val audio = getSystemService(AUDIO_SERVICE) as AudioManager
            val down = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
            val up = KeyEvent(KeyEvent.ACTION_UP, keyCode)
            audio.dispatchMediaKeyEvent(down)
            audio.dispatchMediaKeyEvent(up)
            finish(confirmation)
        } catch (_: Exception) {
            finish("I could not control the current music session. Open your music app and try again.")
        }
    }

    private fun playMusicSearch(spokenRequest: String) {
        if (isPhoneLockedOrScreenOff()) {
            finish("Boss, to choose a new song I need you to unlock the phone and turn the screen on. Once music starts, it can continue playing with the screen off.")
            return
        }
        val query = spokenRequest
            .replace(Regex("(?i)^(?:i want to |i would like to |please )?(?:listen(?: to)? |play )"), "")
            .replace(Regex("(?i)\\b(from|using) (?:my )?(?:play store|google play store)\\b"), "")
            .replace(Regex("(?i)\\b(music|songs|song)\\b"), "")
            .trim()
        val search = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(android.app.SearchManager.QUERY, query.ifBlank { "music" })
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            if (packageManager.resolveActivity(search, PackageManager.MATCH_DEFAULT_ONLY) == null) {
                finish("Boss, I could not find a music app that accepts voice music searches. Install or open a music player first.")
                return
            }
            startActivity(search)
            finish("I sent your music request to the available music app. If Android asks, unlock the phone and choose the player.")
        } catch (_: SecurityException) {
            finish("Android will not start a new music search while the phone is locked. Unlock once, start the music, and it can continue playing with the screen off.")
        } catch (_: Exception) {
            finish("I could not start a music search. Please open your music app once and try again.")
        }
    }

    private fun adjustMusicVolume(direction: Int) {
        try {
            val audio = getSystemService(AUDIO_SERVICE) as AudioManager
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
            finish(if (direction == AudioManager.ADJUST_RAISE) "Music volume increased, boss." else "Music volume reduced, boss.")
        } catch (_: Exception) {
            finish("I could not change the music volume.")
        }
    }


    /** Open a settings page only after an explicit user request; never alter settings. */
    private fun openPhoneSettingsByVoice(command: String): Boolean {
        val asksToOpen = command.startsWith("open ") || command.startsWith("show ") ||
            command.startsWith("take me to ") || command.startsWith("go to ")
        if (!asksToOpen || !command.contains("setting")) return false
        if (isPhoneLockedOrScreenOff()) {
            finish("Boss, unlock your phone and turn the screen on first, then ask me to open that settings page.")
            return true
        }
        val target: Intent = when {
            command.contains("wi-fi") || command.contains("wifi") || command.contains("wireless") -> Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
            command.contains("bluetooth") -> Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
            command.contains("battery") || command.contains("power") -> Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS)
            command.contains("display") || command.contains("screen") || command.contains("brightness") -> Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS)
            command.contains("sound") || command.contains("volume") || command.contains("ringtone") -> Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)
            command.contains("notification") -> Intent(android.provider.Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS)
            command.contains("location") || command.contains("gps") -> Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            command.contains("security") || command.contains("privacy") || command.contains("lock screen") -> Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)
            command.contains("accessibility") -> Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
            command.contains("date") || command.contains("time") -> Intent(android.provider.Settings.ACTION_DATE_SETTINGS)
            command.contains("permission") || command.contains("app info") || command.contains("application") ->
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = android.net.Uri.parse("package:" + packageName)
                }
            else -> Intent(android.provider.Settings.ACTION_SETTINGS)
        }
        return try {
            startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish("Opening Android Settings, boss. I will not change anything unless you ask.")
            true
        } catch (_: Exception) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                finish("That exact shortcut is unavailable, so I opened the main Settings page. I will not change anything.")
            } catch (_: Exception) {
                finish("Android did not allow me to open Settings. Please open the phone's Settings app manually.")
            }
            true
        }
    }

    private fun settingsHelpContext(): String {
        val workspace = getSharedPreferences("isaac_workspace_preferences", MODE_PRIVATE)
        val reader = getSharedPreferences(PREFS, MODE_PRIVATE)
        val trading = getSharedPreferences("isaac_trading_display", MODE_PRIVATE)
        return buildString {
            append("DEVICE: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
            append("; Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append("). ")
            append("Settings help is on-demand only. Never scan or announce settings in background. ")
            append("Android does not expose every private system setting to ordinary apps. Never claim complete visibility or invent toggle states. ")
            append("Give likely step-by-step paths and note Samsung menu wording may vary. Separate Android Settings from ISAAC-AI settings. ")
            append("Known app preferences only: launcher active=").append(workspace.getBoolean("iphone_launcher_active", false))
            append(", launcher voice enabled=").append(workspace.getBoolean("iphone_launcher_voice_enabled", true))
            append(", launcher voice app opening=").append(workspace.getBoolean("iphone_launcher_voice_open_apps", true))
            append(", Message Reader hands-free enabled=").append(reader.getBoolean(PREF_ENABLED, false))
            append(", trading voice link enabled=").append(reader.getBoolean("trading_voice_link_enabled", true))
            append(", trading monitor marked active=").append(trading.getBoolean("monitoring_active", false))
            append(". These are not a complete phone-settings inventory.")
        }
    }

    private fun readTodayMessages() {
        val start = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val today = IsaacMessageReaderStore.messages.value.filter { it.timestamp >= start }.sortedBy { it.timestamp }
        if (today.isEmpty()) { finish("Boss, I have no saved notification messages from today. I can only read content Android exposed in notifications."); return }
        val summary = today.takeLast(12).joinToString(". ") { item ->
            (item.sender.ifBlank { item.appName }) + " from " + item.appName + ": " + item.text.ifBlank { "No readable preview." }
        }
        finish("Boss, here are up to twelve notification messages saved today. " + summary)
    }
    private fun answerIsaacQuestion(question: String) {
        val readerPrefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val tradingLinkEnabled = readerPrefs.getBoolean("trading_voice_link_enabled", true)
        val tradingPrefs = getSharedPreferences("isaac_trading_display", MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val heartbeat = tradingPrefs.getLong("monitor_heartbeat_ms", 0L)
        val monitorActive = tradingPrefs.getBoolean("monitoring_active", false)
        val heartbeatFresh = monitorActive && now - heartbeat in 0L..15_000L
        val monitorStatus = tradingPrefs.getString("status", "NOT_CONFIGURED") ?: "NOT_CONFIGURED"
        val rawSnapshot = tradingPrefs.getString("snapshot_json", "").orEmpty()
        val snapshotContext = try {
            val snapshot = JSONObject(rawSnapshot)
            val stamp = snapshot.optLong("timestamp_ms", 0L)
            val fresh = snapshot.optString("symbol") == "EURUSD" &&
                snapshot.optString("account_mode") == "DEMO" &&
                now - stamp in 0L..10_000L &&
                snapshot.optDouble("bid", -1.0) > 0.0 &&
                snapshot.optDouble("ask", -1.0) >= snapshot.optDouble("bid", -1.0)
            if (!fresh) {
                "No fresh verified EURUSD DEMO snapshot is available. Do not quote old prices or invent a signal."
            } else {
                val signal = snapshot.optJSONObject("signal")
                val observations = snapshot.optJSONArray("observations")
                val notes = buildList {
                    if (observations != null) {
                        for (i in 0 until minOf(observations.length(), 5)) {
                            val item = observations.optString(i).trim()
                            if (item.isNotBlank()) add(item.take(180))
                        }
                    }
                }
                buildString {
                    append("Fresh EURUSD DEMO snapshot. Bid ")
                    append(snapshot.optDouble("bid"))
                    append(", ask ")
                    append(snapshot.optDouble("ask"))
                    append(". Signal: ")
                    append(signal?.optString("label", "NO TRADE") ?: "NO TRADE")
                    append(". Reason: ")
                    append(signal?.optString("reason", "No reason supplied") ?: "No reason supplied")
                    if (signal?.has("buy_score") == true) append(". Buy setup score: ").append(signal.optInt("buy_score"))
                    if (signal?.has("sell_score") == true) append(". Sell setup score: ").append(signal.optInt("sell_score"))
                    if (notes.isNotEmpty()) append(". Observations: ").append(notes.joinToString("; "))
                    append(". Snapshot timestamp: ").append(stamp)
                }
            }
        } catch (_: Exception) {
            "No valid market snapshot is saved."
        }
        val appState = buildString {
            append("Trading monitor heartbeat: ")
            append(if (heartbeatFresh) "recent and monitor marked active" else "not confirmed fresh or monitor stopped")
            append(". Stored monitor status: ").append(monitorStatus).append(". ")
            append(if (tradingLinkEnabled) "Trading voice link is enabled. " else "Trading voice link is disabled. ")
            append(if (tradingLinkEnabled) snapshotContext else "Trading status sharing is disabled in Message Reader settings.")
            append(" The current mobile trading workspace is read-only. It does not send, modify, or close orders. The available snapshot schema does not contain an open-positions list, so open broker trades cannot be verified from this app. The embedded Exness WebTerminal is not an automated-trading engine. Never claim that an order was placed or that a broker position is absent.")
        }
        updateNotice("Preparing an answer about ISAAC-AI")
        networkExecutor.execute {
            val answer = try {
                val messages = JSONArray()
                    .put(JSONObject().put("role", "system").put("content",
                        "You are ISAAC-AI, the user's spoken assistant inside the ISAAC-AI Android app. Answer naturally and concisely, as speech. Explain the app, Message Reader, background workers, Android phone settings, and supplied trading status. For settings questions, use the supplied device context and give clear step-by-step navigation. Samsung menu wording may vary; state uncertainty rather than inventing screens. Distinguish Android system settings from ISAAC-AI in-app settings. Respond only when the user explicitly calls and asks; never initiate settings checks or unsolicited announcements. Never claim you can inspect every Android setting or know a toggle's current state unless that exact value is supplied. Never change settings, permissions, or security controls yourself; guide the user and require explicit user confirmation before a change. Supplied app preferences are limited app state, not a full phone scan. For trading, treat supplied app state as the only source of live facts. If data is missing, stale, or the link is disabled, say so. Never invent prices, signals, balances, open positions, orders, or service status. If asked whether a trade is open, explain that this read-only mobile bridge does not expose broker positions and does not place orders, so direct the user to the broker terminal. A setup score is not a probability of profit and a signal is not a guarantee. Do not imply WebTerminal supports Expert Advisors. Address the user respectfully as boss.")
                    )
                    .put(JSONObject().put("role", "user").put("content",
                        "CURRENT ISAAC-AI APP STATE:\n" + settingsHelpContext() + "\n" + appState + "\n\nUSER'S SPOKEN QUESTION:\n" + question))
                requestGroq(messages, 420)
            } catch (_: Exception) {
                if (!tradingLinkEnabled) {
                    "Boss, the trading connection in Message Reader is switched off. You can enable it in Message Reader settings."
                } else if (heartbeatFresh) {
                    "Boss, the background monitor is marked active, but I could not reach the AI service to explain the latest status. I will not guess about a trading signal."
                } else {
                    "Boss, I could not reach the AI service, and I do not have a fresh confirmed trading update. Please check the Trading Master display when you can."
                }
            }
            handler.post {
                if (listeningEnabled) finish("Boss, " + answer)
            }
        }
    }


    /**
     * Route explicit game, editing, task-continuation, and app-check commands
     * into the existing Working Space adaptive task engine.
     */
    private fun routeMessageReaderTaskCommand(command: String, spoken: String): Boolean {
        val action = when {
            command in listOf("continue", "continue task", "continue the task", "go on", "next step") -> "CONTINUE"
            command in listOf("stop task", "cancel task", "stop the task", "cancel the task") -> "STOP"
            command.contains("not what i wanted") || command.contains("not what i asked") ||
                command.contains("wrong result") || command.contains("you misunderstood") ||
                command.contains("that is wrong") || command.contains("that's wrong") ||
                command.contains("not correct") -> "FEEDBACK"
            command in listOf(
                "check my apps", "check my app", "check app settings",
                "check my app settings", "quick app checkup", "run app checkup",
                "test my app", "check isaac app", "check isaac settings",
                "run diagnostics", "check applications"
            ) || command.startsWith("check my apps ") ||
                command.startsWith("check my app settings ") ||
                command.startsWith("quick app checkup ") -> "CHECKUP"
            Regex("\\b(game|chess|puzzle|board game)\\b").containsMatchIn(command) &&
                (command.contains("play") || command.contains("help me")) -> "START"
            Regex("\\b(edit|editing|trim|crop|cut|caption|subtitle)\\b").containsMatchIn(command) &&
                Regex("\\b(video|clip|photo|picture|image|gallery|capcut)\\b").containsMatchIn(command) -> "START"
            command.startsWith("do this task") || command.startsWith("long task") ||
                command.startsWith("task:") || command.contains(" and then ") ||
                command.contains(" after that ") -> "START"
            else -> return false
        }

        if (isPhoneLockedOrScreenOff()) {
            finish("Boss, unlock your phone and turn the screen on first. I will not operate other apps while the phone is locked.")
            return true
        }

        return try {
            IsaacMessageReaderTaskBridge.enqueue(
                context = this,
                action = action,
                instruction = if (action == "START") spoken else ""
            )
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            )
            val response = when (action) {
                "CONTINUE" -> "Opening ISAAC-AI and reconnecting to your saved task, boss."
                "STOP" -> "Opening ISAAC-AI so I can stop the current task, boss."
                "CHECKUP" -> "Opening ISAAC-AI to check its available app settings and permissions, boss."
                else -> "Opening ISAAC-AI. I am connecting your request to the existing Eyes and Hands task system, boss."
            }
            finish(response)
            true
        } catch (_: Exception) {
            finish("Boss, I saved your request, but Android did not open ISAAC-AI. Please unlock and open ISAAC-AI; your request will be waiting.")
            true
        }
    }

    /**
     * Cloud language-understanding fallback for spoken phrases that the
     * offline phrase dictionary cannot confidently normalize. The model may
     * classify a request, but it cannot invent permission or bypass local
     * command gates. Replies, trading actions, purchases, deletion and
     * settings changes are deliberately excluded from this fallback.
     */
    private fun interpretSpokenCommand(spoken: String) {
        cancelRecognition()
        updateNotice("Understanding your words")
        networkExecutor.execute {
            val parsed = try {
                val messages = JSONArray()
                    .put(JSONObject().put("role", "system").put("content",
                        "You are a speech-intent interpreter for a Ugandan user who may speak English with grammar mistakes, missing words, unusual word order, or mixed phrasing. Understand the intended meaning; do not criticize or correct the speaker. Return exactly one JSON object with keys type, command, confidence. type must be COMMAND, QUESTION, or UNCLEAR. If it is clearly a normal information question, use QUESTION. If it is clearly one of these simple user-requested commands, use COMMAND and rewrite it as one short direct command: open <app name>; read message; explain message; check isaac app; continue task; stop task; or do this task: <faithful short description> for an explicitly requested multi-step phone task. Never infer a missing recipient or message. Never create a reply or send a message. Never convert an unclear request into an action. For trading, financial transactions, purchases, deleting files, changing settings or permissions, or any potentially destructive action, use UNCLEAR. If unsure, use UNCLEAR. confidence is a number from 0 to 1. command must be empty unless type is COMMAND. Output JSON only."
                    ))
                    .put(JSONObject().put("role", "user").put("content", spoken))
                val raw = requestGroq(messages, 160)
                val start = raw.indexOf('{')
                val end = raw.lastIndexOf('}')
                if (start < 0 || end <= start) throw IllegalStateException("No structured intent returned.")
                JSONObject(raw.substring(start, end + 1))
            } catch (_: Exception) {
                JSONObject().put("type", "UNCLEAR").put("command", "").put("confidence", 0.0)
            }
            handler.post {
                if (!listeningEnabled) return@post
                val type = parsed.optString("type", "UNCLEAR").uppercase(Locale.ROOT)
                val confidence = parsed.optDouble("confidence", 0.0)
                val command = SpokenLanguageDictionary.normalize(parsed.optString("command", ""))
                val containsSensitiveAction = Regex(
                    "\\b(delete|erase|remove|clear|overwrite|replace original|publish|share|send|reply|pay|purchase|buy|sell|trade|order|transfer|change settings|change permissions)\\b"
                ).containsMatchIn(command)
                val safeTaskCommand = command.startsWith("do this task") && !containsSensitiveAction
                val allowed = command.startsWith("open ") ||
                    command in setOf("read message", "explain message", "check isaac app", "continue task", "stop task") ||
                    safeTaskCommand
                when {
                    type == "COMMAND" && confidence >= 0.82 && allowed -> handleCommand(command, allowAiInterpretation = false, taskInstructionOverride = spoken)
                    type == "QUESTION" -> answerIsaacQuestion(spoken)
                    else -> finish("Boss, I want to make sure I understood you correctly. Please say that another way, or tell me the app or action you mean. I will not guess and tap the wrong thing.")
                }
            }
        }
    }

    private fun isLikelyInformationQuestion(spoken: String): Boolean {
        val value = spoken.trim().lowercase(Locale.ROOT)
        return Regex("^(what|why|how|when|where|who|which|is |are |am |do i\\b|does |did |will i\\b|should i\\b|explain |teach me |tell me why\\b)").containsMatchIn(value)
    }

    private fun handleCommand(raw: String, allowAiInterpretation: Boolean = true, taskInstructionOverride: String? = null) {
        val spoken = raw.trim().replace(
            Regex("(?i)^(?:hey\\s+)?(?:isaac|message reader|voice recorder)[,\\s:.-]*"),
            ""
        ).trim()
        if (spoken.isBlank()) {
            finish("Yes boss, I am here. What would you like to know?")
            return
        }
        val command = SpokenLanguageDictionary.normalize(spoken)
        if (command in listOf("stop listening", "turn off hands free", "turn off hands-free", "disable hands free", "disable hands-free")) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, false).apply()
            listeningEnabled = false
            cancelRecognition()
            releaseCpuWakeLock()
            try { tts?.speak("Okay boss. Hands-free microphone is off.", TextToSpeech.QUEUE_FLUSH, null, "ISAAC_HANDSFREE_OFF") } catch (_: Exception) { }
            stopSelf()
            return
        }

        val launcherPreferences = getSharedPreferences("isaac_workspace_preferences", MODE_PRIVATE)
        val iphoneLauncherIsActive = launcherPreferences.getBoolean("iphone_launcher_active", false)
        if (iphoneLauncherIsActive &&
            !launcherPreferences.getBoolean("iphone_launcher_voice_enabled", true)
        ) {
            finish("Boss, voice commands are disabled in the iPhone-style launcher. Use its on-screen controls, or enable Voice in the launcher.")
            return
        }

        val isAppLaunchCommand = command.startsWith("open ") ||
            command.startsWith("launch ") || command.startsWith("go to ")
        if (iphoneLauncherIsActive &&
            !launcherPreferences.getBoolean("iphone_launcher_voice_open_apps", true) &&
            isAppLaunchCommand
        ) {
            finish("Boss, voice app launching is disabled in the launcher. Enable it in Voice & Smart Control, or open the app by tapping its icon.")
            return
        }

        val message = currentMessageId.takeIf { it.isNotBlank() }
            ?.let { IsaacMessageReaderStore.findById(it) }
            ?: IsaacMessageReaderStore.latestUnread()

        when {
            routeMessageReaderTaskCommand(command, taskInstructionOverride ?: spoken) -> Unit
            openPhoneSettingsByVoice(command) -> Unit
            command in listOf("pause music", "pause the music", "stop music", "stop the music") ->
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, "I sent the pause command to your music player, boss.")
            command in listOf("resume music", "continue music", "continue playing", "play music", "resume the song") ->
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY, "I sent the play command to your music player, boss.")
            command in listOf("next song", "next track", "skip song", "skip this song") ->
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT, "I sent the next-track command, boss.")
            command in listOf("previous song", "previous track", "go back a song") ->
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "I sent the previous-track command, boss.")
            command in listOf("increase volume", "turn up volume", "volume up", "make it louder") ->
                adjustMusicVolume(AudioManager.ADJUST_RAISE)
            command in listOf("decrease volume", "turn down volume", "volume down", "make it quieter") ->
                adjustMusicVolume(AudioManager.ADJUST_LOWER)
            (command.contains("listen") || command.contains("music") || command.contains("song") ||
                (command.startsWith("play ") && !command.startsWith("play store"))) ->
                playMusicSearch(spoken)
            command.startsWith("open ") || command.startsWith("launch ") || command.startsWith("go to ") -> {
                val appName = command.removePrefix("open ").removePrefix("launch ").removePrefix("go to ").trim()
                if (!openInstalledAppByVoice(appName)) {
                    finish("Boss, I could not find an installed app named " + appName + ". Check its name or open it from the launcher.")
                }
            }
            command in listOf("open whatsapp", "launch whatsapp", "go to whatsapp") -> openMessagingApp("com.whatsapp", "WhatsApp")
            command in listOf("open whatsapp business", "launch whatsapp business") -> openMessagingApp("com.whatsapp.w4b", "WhatsApp Business")
            command in listOf("open messages", "open sms", "launch messages", "go to messages") -> {
                try {
                    val smsIntent = Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_MESSAGING").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(smsIntent); finish("Opening your Messages app, boss.")
                } catch (_: Exception) { finish("I could not find a default Messages app on this phone.") }
            }
            command.contains("today") && (command.contains("messages") || command.contains("whatsapp")) -> readTodayMessages()
            command in listOf("repeat", "repeat that", "say that again") -> finish(lastSpokenResponse.ifBlank { "There is no previous answer to repeat, boss." })
            command in listOf("keep quiet", "be quiet", "quiet mode") -> {
                cancelRecognition(); speaking = false; tts?.stop()
                updateNotice("Quiet mode · microphone remains enabled"); scheduleListening(350L)
            }
            command in listOf("what is happening on my phone", "phone status") -> {
                val battery = try {
                    val info = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val level = info?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                    val scale = info?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) ?: -1
                    if (level >= 0 && scale > 0) "Battery is " + ((level * 100) / scale) + " percent." else "Battery level unavailable."
                } catch (_: Exception) { "Battery level unavailable." }
                val unread = IsaacMessageReaderStore.messages.value.count { !it.isRead }
                finish("Boss, " + battery + " I have " + unread + " unread notification previews saved. I cannot inspect fresh screen pixels while your display is off.")
            }
            command == "ignore" || command == "ignore it" || command == "cancel" -> {                currentMessageId = IsaacMessageReaderStore.latestUnread()?.id.orEmpty()
                finish("Okay boss. I will leave that message alone.")
            }

            command.contains("read it") || command == "read" || command == "read message" -> {
                if (message == null) finish("I cannot find an unread message, boss.")
                else {
                    IsaacMessageReaderStore.markRead(this, message.id)
                    currentMessageId = IsaacMessageReaderStore.latestUnread()?.id.orEmpty()
                    finish("Message from ${message.sender}. ${message.text}")
                }
            }

            command.contains("explain") -> {
                if (message == null) finish("I cannot find that message, boss.")
                else explainMessage(message)
            }

            command.startsWith("tell him") || command.startsWith("tell her") ||
                command.startsWith("tell them") || command.startsWith("send a reply") ||
                command.startsWith("reply") -> {
                val prefixLength = when {
                    command.startsWith("tell him") -> "tell him".length
                    command.startsWith("tell her") -> "tell her".length
                    command.startsWith("tell them") -> "tell them".length
                    command.startsWith("send a reply") -> "send a reply".length
                    else -> "reply".length
                }
                val text = spoken.drop(prefixLength)
                    .trim()
                    .replaceFirst(Regex("(?i)^(that|saying|with)\\s+"), "")
                    .replaceFirst(Regex("(?i)^to\\s+"), "")
                    .trim()
                when {
                    message == null -> finish("I cannot find the message you want to answer, boss.")
                    !message.canReply -> finish("This notification does not offer a supported quick-reply action. Nothing was sent.")
                    text.isBlank() -> finish("Boss, tell me the words you want me to send.")
                    else -> prepareAndSendReply(message, text)
                }
            }

            else -> if (allowAiInterpretation && !isLikelyInformationQuestion(spoken)) interpretSpokenCommand(spoken) else answerIsaacQuestion(spoken)
        }
    }

    private fun finish(message: String?) {
        if (!listeningEnabled) return
        if (!message.isNullOrBlank()) {
            lastSpokenResponse = message
            announceThenListen(message)
        }
        else scheduleListening(400L)
    }

    override fun onDestroy() {
        listeningEnabled = false
        try { unregisterReceiver(taskStatusReceiver) } catch (_: Exception) { }
        releaseCpuWakeLock()
        handler.removeCallbacksAndMessages(null)
        try {
            recognizer?.cancel()
            recognizer?.destroy()
            tts?.stop()
            tts?.shutdown()
            networkExecutor.shutdownNow()
        } catch (_: Exception) { }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}