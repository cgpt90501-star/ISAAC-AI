package com.mutebi.isaacai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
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
    private var cpuWakeLock: PowerManager.WakeLock? = null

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

    private fun handleCommand(raw: String) {
        val command = raw.lowercase(Locale.getDefault()).trim()
        if (command in listOf("stop listening", "turn off hands free", "turn off hands-free", "disable hands free", "disable hands-free")) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, false).apply()
            listeningEnabled = false
            cancelRecognition()
            releaseCpuWakeLock()
            try { tts?.speak("Okay boss. Hands-free microphone is off.", TextToSpeech.QUEUE_FLUSH, null, "ISAAC_HANDSFREE_OFF") } catch (_: Exception) { }
            stopSelf()
            return
        }

        val message = currentMessageId.takeIf { it.isNotBlank() }
            ?.let { IsaacMessageReaderStore.findById(it) }
            ?: IsaacMessageReaderStore.latestUnread()

        when {
            command == "ignore" || command == "ignore it" || command == "cancel" -> {
                currentMessageId = IsaacMessageReaderStore.latestUnread()?.id.orEmpty()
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

            command.contains("explain it") || command == "explain" -> {
                if (message == null) finish("I cannot find that message, boss.")
                else finish("Boss, the message says: ${message.text}. I will not guess at information that is not in the preview.")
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
                val text = raw.drop(prefixLength)
                    .trim()
                    .replaceFirst(Regex("(?i)^(that|saying|with)\\s+"), "")
                    .replaceFirst(Regex("(?i)^to\\s+"), "")
                    .trim()
                val sent = if (message == null || !message.canReply || text.isBlank()) {
                    false
                } else {
                    IsaacMessageReaderStore.sendReply(this, message.id, text) ||
                        IsaacNotificationListenerService.instance
                            ?.sendReplyFromActiveNotification(message.id, text) == true
                }
                if (sent) {
                    currentMessageId = IsaacMessageReaderStore.latestUnread()?.id.orEmpty()
                    finish("Your exact reply was sent, boss.")
                } else {
                    finish("I could not send that reply. This notification may not offer a working quick-reply action. Nothing else was sent.")
                }
            }

            else -> finish("I heard $raw. For a message, say read it, explain it, reply followed by your message, or ignore it. I will keep listening.")
        }
    }

    private fun finish(message: String?) {
        if (!listeningEnabled) return
        if (!message.isNullOrBlank()) announceThenListen(message)
        else scheduleListening(400L)
    }

    override fun onDestroy() {
        listeningEnabled = false
        releaseCpuWakeLock()
        handler.removeCallbacksAndMessages(null)
        try {
            recognizer?.cancel()
            recognizer?.destroy()
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) { }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}