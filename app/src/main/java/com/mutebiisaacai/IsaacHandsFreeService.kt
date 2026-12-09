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
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

class IsaacHandsFreeService : Service(), TextToSpeech.OnInitListener {
    companion object {
        const val ACTION_ENABLE = "com.mutebi.isaacai.handsfree.ENABLE"
        const val ACTION_MESSAGE_ARRIVED = "com.mutebi.isaacai.handsfree.MESSAGE"
        const val EXTRA_MESSAGE_ID = "message_id"
        private const val CHANNEL = "isaac_hands_free"
        private const val ID = 74021
    }
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ready = false
    private var messageId = ""
    private var deadline = 0L
    private val timeout = Runnable { finish("I did not hear a command in time, boss.") }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL, "ISAAC Hands-Free Mode", NotificationManager.IMPORTANCE_LOW)
            )
        }
        tts = TextToSpeech(this, this)
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) { speak("Boss, I am listening. Tell me what to do.") }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) {
                        if (System.currentTimeMillis() < deadline) handler.postDelayed({ listen() }, 700L)
                        else finish("I could not hear a clear command.")
                    }
                    override fun onResults(results: android.os.Bundle?) {
                        val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        handleCommand(phrase)
                    }
                    override fun onPartialResults(partialResults: android.os.Bundle?) {}
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
                })
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) { ready = true; tts?.language = Locale.getDefault() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_ENABLE) {
            getSharedPreferences("isaac_message_reader", MODE_PRIVATE).edit().putBoolean("hands_free_enabled", true).apply()
            startForeground(ID, notice("Ready for your next message"))
        } else if (intent?.action == ACTION_MESSAGE_ARRIVED) {
            if (!getSharedPreferences("isaac_message_reader", MODE_PRIVATE).getBoolean("hands_free_enabled", false)) {
                stopSelf(); return START_NOT_STICKY
            }
            messageId = intent.getStringExtra(EXTRA_MESSAGE_ID).orEmpty()
            startForeground(ID, notice("New message · voice window active"))
            deadline = System.currentTimeMillis() + 60_000L
            handler.removeCallbacks(timeout)
            handler.postDelayed(timeout, 60_000L)
            listen()
        }
        return START_STICKY
    }

    private fun notice(status: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
            else Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        return builder.setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ISAAC Hands-Free Mode").setContentText(status)
            .setOngoing(true).setCategory(Notification.CATEGORY_SERVICE).build()
    }

    private fun listen() {
        if (System.currentTimeMillis() >= deadline) { finish("The listening window has ended."); return }
        val engine = recognizer ?: run { finish("Speech recognition is unavailable on this phone."); return }
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-UG")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        try { engine.startListening(request) } catch (_: Exception) {
            finish("Android could not start the microphone. Check microphone access.")
        }
    }

    private fun handleCommand(raw: String) {
        val command = raw.lowercase(Locale.getDefault()).trim()
        val message = IsaacMessageReaderStore.findById(messageId) ?: IsaacMessageReaderStore.latestUnread()
        when {
            command == "ignore" || command == "ignore it" || command == "cancel" ->
                finish("Okay boss. I will leave that message alone.")
            command.contains("read it") || command == "read" -> {
                if (message == null) finish("I cannot find that message.")
                else {
                    speak("Message from ${message.sender}. ${message.text}")
                    IsaacMessageReaderStore.markRead(this, message.id)
                    finish(null)
                }
            }
            command.contains("explain it") || command == "explain" -> {
                if (message == null) finish("I cannot find that message.")
                else {
                    speak("Boss, the message says: ${message.text}. I will not guess at information that is not in the preview.")
                    finish(null)
                }
            }
            command.startsWith("reply") || command.startsWith("tell him") || command.startsWith("tell her") -> {
                val text = raw.substringAfter("tell him", "").ifBlank {
                    raw.substringAfter("tell her", "").ifBlank { raw.substringAfter("reply", "") }
                }.trim().removePrefix("that ").trim()
                if (message == null || !message.canReply || text.isBlank()) {
                    finish("I could not safely prepare that reply. Nothing was sent.")
                } else if (IsaacMessageReaderStore.sendReply(this, message.id, text)) {
                    finish("Your exact reply was sent, boss.")
                } else finish("The app did not accept the reply. Nothing was sent.")
            }
            else -> finish("I heard ${raw}. Please say read it, explain it, reply and tell them your message, or ignore it.")
        }
    }

    private fun finish(message: String?) {
        handler.removeCallbacks(timeout)
        deadline = 0L
        try { recognizer?.cancel() } catch (_: Exception) {}
        if (!message.isNullOrBlank()) speak(message)
        if (getSharedPreferences("isaac_message_reader", MODE_PRIVATE).getBoolean("hands_free_enabled", false)) {
            getSystemService(NotificationManager::class.java)?.notify(ID, notice("Ready · waiting for the next message"))
        } else stopSelf()
    }

    private fun speak(text: String) {
        if (ready) tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "ISAAC_HANDSFREE")
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.cancel(); recognizer?.destroy(); tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}