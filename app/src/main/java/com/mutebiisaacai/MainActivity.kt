package com.mutebi.isaacai

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

private val Gold = Color(0xFFFFD700)
private val Black = Color(0xFF050505)
private val DarkBox = Color(0xFF111111)
private val GoldDark = Color(0xFF332A13)

private const val GROQ_MODEL = "llama-3.3-70b-versatile"
private const val GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"

data class Msg(val text: String, val isMe: Boolean)

private data class InstalledApp(
    val packageName: String,
    val componentName: ComponentName,
    val label: String,
    val icon: Drawable
)

private data class DockShortcut(
    val id: String,
    val icon: String,
    val action: () -> Unit
)

// ---------------------------------------------------------
// ACCESSIBILITY STATUS
// ---------------------------------------------------------

private fun isIsaacAccessibilityEnabled(context: Context): Boolean {
    return try {
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val expectedComponent = ComponentName(
            context,
            IsaacAccessibilityService::class.java
        )

        enabledServices.split(':')
            .mapNotNull {
                ComponentName.unflattenFromString(it.trim())
            }
            .any { it == expectedComponent }
    } catch (_: Exception) {
        false
    }
}

// ---------------------------------------------------------
// ACCESSIBILITY GESTURES
// ---------------------------------------------------------

private fun IsaacAccessibilityService.performIsaacGesture(
    startX: Float,
    startY: Float,
    endX: Float,
    endY: Float,
    duration: Long = 450L
): Boolean {
    return try {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }

        val gesture =
            android.accessibilityservice.GestureDescription.Builder()
                .addStroke(
                    android.accessibilityservice.GestureDescription.StrokeDescription(
                        path,
                        0L,
                        duration.coerceIn(100L, 2000L)
                    )
                )
                .build()

        dispatchGesture(gesture, null, null)
    } catch (_: Exception) {
        false
    }
}

private fun IsaacAccessibilityService.scrollIsaacScreen(
    down: Boolean
): Boolean {
    val width = resources.displayMetrics.widthPixels.toFloat()
    val height = resources.displayMetrics.heightPixels.toFloat()
    val x = width * 0.50f
    val startY = if (down) height * 0.78f else height * 0.30f
    val endY = if (down) height * 0.30f else height * 0.78f

    return performIsaacGesture(x, startY, x, endY, 500L)
}

private fun IsaacAccessibilityService.swipeIsaacScreen(
    left: Boolean
): Boolean {
    val width = resources.displayMetrics.widthPixels.toFloat()
    val height = resources.displayMetrics.heightPixels.toFloat()
    val y = height * 0.50f
    val startX = if (left) width * 0.82f else width * 0.18f
    val endX = if (left) width * 0.18f else width * 0.82f

    return performIsaacGesture(startX, y, endX, y, 450L)
}

private fun IsaacAccessibilityService.longPressIsaacScreen(): Boolean {
    return try {
        val width = resources.displayMetrics.widthPixels.toFloat()
        val height = resources.displayMetrics.heightPixels.toFloat()

        val path = Path().apply {
            moveTo(width * 0.50f, height * 0.50f)
        }

        val gesture =
            android.accessibilityservice.GestureDescription.Builder()
                .addStroke(
                    android.accessibilityservice.GestureDescription.StrokeDescription(
                        path,
                        0L,
                        1000L
                    )
                )
                .build()

        dispatchGesture(gesture, null, null)
    } catch (_: Exception) {
        false
    }
}

private fun IsaacAccessibilityService.dragIsaacScreen(
    x1Percent: Float,
    y1Percent: Float,
    x2Percent: Float,
    y2Percent: Float
): Boolean {
    val width = resources.displayMetrics.widthPixels.toFloat()
    val height = resources.displayMetrics.heightPixels.toFloat()

    return performIsaacGesture(
        width * x1Percent.coerceIn(0f, 1f),
        height * y1Percent.coerceIn(0f, 1f),
        width * x2Percent.coerceIn(0f, 1f),
        height * y2Percent.coerceIn(0f, 1f),
        900L
    )
}

// ---------------------------------------------------------
// MAIN ACTIVITY
// ---------------------------------------------------------

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme {
                IsaacApp()
            }
        }
    }
}

// ---------------------------------------------------------
// LIVING ROOM IMAGE
// ---------------------------------------------------------

@Composable
fun IsaacLivingRoomImage() {
    Image(
        painter = painterResource(R.drawable.isaac_living_room),
        contentDescription = "Mutebi Isaac Living Room",
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize()
    )
}

// ---------------------------------------------------------
// LIVING ROOM BUTTON
// ---------------------------------------------------------

@Composable
private fun RoomButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 42.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Gold,
            contentColor = Black
        ),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(
            horizontal = 10.dp,
            vertical = 7.dp
        )
    ) {
        Text(
            label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

// ---------------------------------------------------------
// FULL-SCREEN LIVING ROOM
// ---------------------------------------------------------

@Composable
private fun IsaacLivingRoomScreen(
    voiceEnabled: Boolean,
    onVoiceToggle: () -> Unit,
    onBack: () -> Unit,
    onSit: () -> Unit,
    onStand: () -> Unit,
    onWave: () -> Unit,
    onDance: () -> Unit,
    onTvToggle: () -> Unit,
    onLightToggle: () -> Unit,
    onFanToggle: () -> Unit,
    onSofa: () -> Unit,
    onTradingView: () -> Unit,
    onYouTube: () -> Unit,
    lampOn: Boolean,
    tvOn: Boolean,
    fanOn: Boolean,
    action: String
) {
    val infiniteTransition =
        rememberInfiniteTransition(label = "room_animation")

    val fanRotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 900,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "fan_rotation"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
    ) {
        IsaacLivingRoomImage()

        if (!lampOn) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.48f))
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RoomButton("← HOME", onBack)

                Text(
                    "MUTEBI ISAAC",
                    color = Gold,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                RoomButton(
                    if (voiceEnabled) "🔊" else "🔇",
                    onVoiceToggle
                )
            }

            Spacer(Modifier.weight(1f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (tvOn) "📺 TV ON" else "📺 TV OFF",
                    color = Gold,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    if (lampOn) "💡 LIGHT ON" else "💡 LIGHT OFF",
                    color = Gold,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    if (fanOn) "🌀 FAN ON" else "🌀 FAN OFF",
                    color = Gold,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.rotate(
                        if (fanOn) fanRotation else 0f
                    )
                )
            }

            Spacer(Modifier.height(10.dp))

            Text(
                "ISAAC: $action",
                color = Gold,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .background(
                        Color.Black.copy(alpha = 0.75f),
                        RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            )

            Spacer(Modifier.height(12.dp))

            Text(
                "ISAAC'S ACTIONS",
                color = Gold,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )

            Spacer(Modifier.height(7.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RoomButton("SIT", onSit, Modifier.weight(1f))
                RoomButton("STAND", onStand, Modifier.weight(1f))
                RoomButton("WAVE", onWave, Modifier.weight(1f))
                RoomButton("DANCE", onDance, Modifier.weight(1f))
            }

            Spacer(Modifier.height(12.dp))

            Text(
                "ROOM CONTROLS",
                color = Gold,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )

            Spacer(Modifier.height(7.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RoomButton(
                    if (tvOn) "TV OFF" else "TV ON",
                    onTvToggle,
                    Modifier.weight(1f)
                )
                RoomButton(
                    if (lampOn) "LIGHT OFF" else "LIGHT ON",
                    onLightToggle,
                    Modifier.weight(1f)
                )
                RoomButton(
                    if (fanOn) "FAN OFF" else "FAN ON",
                    onFanToggle,
                    Modifier.weight(1f)
                )
                RoomButton("SOFA", onSofa, Modifier.weight(1f))
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RoomButton(
                    "OPEN YOUTUBE",
                    onYouTube,
                    Modifier.weight(1f)
                )
                RoomButton(
                    "TRADINGVIEW",
                    onTradingView,
                    Modifier.weight(1f)
                )
            }
        }
    }
}

// ---------------------------------------------------------
// MAIN ISAAC APPLICATION
// ---------------------------------------------------------

@Composable
fun IsaacApp() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val groqClient = remember {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    var input by remember { mutableStateOf("") }
    var workspace by remember { mutableStateOf("HOME") }
    var workspaceTitle by remember { mutableStateOf("") }
    var workspaceInfo by remember { mutableStateOf("") }
    var workspaceUrl by remember { mutableStateOf("") }
    var isThinking by remember { mutableStateOf(false) }

    var voiceEnabled by remember { mutableStateOf(true) }
    var lampOn by remember { mutableStateOf(true) }
    var tvOn by remember { mutableStateOf(false) }
    var fanOn by remember { mutableStateOf(false) }
    var roomAction by remember { mutableStateOf("STANDING") }
    var roomEmotion by remember { mutableStateOf("NEUTRAL") }

    // -----------------------------------------------------
    // ANDROID TEXT-TO-SPEECH
    // -----------------------------------------------------

    var ttsReady by remember { mutableStateOf(false) }

    val tts = remember(context) {
        TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
        }
    }

    LaunchedEffect(tts, ttsReady) {
        if (ttsReady) {
            tts.language = Locale.US
        }
    }

    DisposableEffect(tts) {
        onDispose {
            tts.stop()
            tts.shutdown()
        }
    }

    fun speakIsaac(text: String) {
        if (voiceEnabled && ttsReady && text.isNotBlank()) {
            tts.speak(
                text,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "ISAAC_RESPONSE"
            )
        }
    }

    // -----------------------------------------------------
    // EMOTION DETECTION
    // -----------------------------------------------------

    fun detectEmotion(text: String): String {
        val value = text.lowercase(Locale.getDefault())

        return when {
            listOf(
                "happy", "excited", "wonderful", "great news",
                "i won", "i succeeded", "feeling good", "joyful"
            ).any { value.contains(it) } -> "HAPPY"

            listOf(
                "sad", "crying", "lonely", "heartbroken",
                "depressed", "hopeless", "feeling down"
            ).any { value.contains(it) } -> "SAD"

            listOf(
                "angry", "furious", "stressed", "frustrated",
                "annoyed", "fed up"
            ).any { value.contains(it) } -> "STRESSED"

            listOf(
                "scared", "afraid", "frightened", "worried",
                "terrified"
            ).any { value.contains(it) } -> "SCARED"

            listOf(
                "tired", "exhausted", "sleepy", "burnt out"
            ).any { value.contains(it) } -> "TIRED"

            else -> "NEUTRAL"
        }
    }

    val messages = remember {
        mutableStateListOf(
            Msg(
                "Welcome! I am Isaac, your AI assistant created by Mutebi Isaac. How can I help you?",
                false
            )
        )
    }

    val chatState = rememberLazyListState()
    val taskSteps = remember { mutableStateListOf<String>() }

    var currentTaskStep by remember { mutableIntStateOf(0) }
    var taskRunning by remember { mutableStateOf(false) }
    var taskPaused by remember { mutableStateOf(false) }
    var taskStopRequested by remember { mutableStateOf(false) }
    var taskName by remember { mutableStateOf("") }
    var skipCurrentStepOnContinue by remember { mutableStateOf(false) }
    var currentTime by remember { mutableStateOf("") }
    var currentDate by remember { mutableStateOf("") }

    var installedAppOpener: ((String) -> Boolean)? = null

    var accessibilityEnabled by remember {
        mutableStateOf(isIsaacAccessibilityEnabled(context))
    }

    var accessibilityConnected by remember {
        mutableStateOf(IsaacAccessibilityService.instance != null)
    }

    LaunchedEffect(Unit) {
        while (true) {
            accessibilityEnabled = isIsaacAccessibilityEnabled(context)
            accessibilityConnected =
                IsaacAccessibilityService.instance != null
            delay(750L)
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val now = Date()

            currentTime = SimpleDateFormat(
                "hh:mm:ss a",
                Locale.getDefault()
            ).format(now)

            currentDate = SimpleDateFormat(
                "EEEE, dd MMMM yyyy",
                Locale.getDefault()
            ).format(now)

            delay(1000L)
        }
    }

    LaunchedEffect(messages.size, isThinking, taskRunning) {
        val lastIndex = if (isThinking || taskRunning) {
            messages.size
        } else {
            (messages.size - 1).coerceAtLeast(0)
        }

        if (lastIndex >= 0) {
            chatState.animateScrollToItem(lastIndex)
        }
    }

    // -----------------------------------------------------
    // BASIC MESSAGE FUNCTIONS
    // -----------------------------------------------------

    fun reply(message: String) {
        messages.add(Msg(message, false))
    }

    fun showWorkspace(title: String, description: String) {
        workspace = "INFO"
        workspaceTitle = title
        workspaceInfo = description
    }

    fun openWebsite(title: String, url: String) {
        workspace = "WEB"
        workspaceTitle = title
        workspaceUrl = url
    }

    fun isIsaacControlOn(): Boolean =
        isIsaacAccessibilityEnabled(context)

    fun accessibilityService(): IsaacAccessibilityService? =
        IsaacAccessibilityService.instance

    fun accessibilityUnavailableMessage(): String {
        return if (isIsaacControlOn()) {
            "ISAAC Eyes + Hands are enabled in Android Settings, but Android has not connected the service yet. Please wait a moment."
        } else {
            "ISAAC Eyes + Hands are disabled. Open Accessibility Settings and enable ISAAC-AI."
        }
    }

    // -----------------------------------------------------
    // GROQ AI CONNECTION
    // -----------------------------------------------------

    suspend fun requestGroqResponse(
        conversation: JSONArray,
        maxTokens: Int = 2048
    ): String {
        val apiKey = BuildConfig.GROQ_KEY.trim()

        if (apiKey.isBlank()) {
            throw IllegalStateException(
                "GROQ_KEY is missing. Add GROQ_KEY to your GitHub repository secrets and rebuild the APK."
            )
        }

        val payload = JSONObject()
            .put("model", GROQ_MODEL)
            .put("messages", conversation)
            .put("temperature", 0.7)
            .put("max_tokens", maxTokens)
            .toString()

        val request = Request.Builder()
            .url(GROQ_URL)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(
                payload.toRequestBody(
                    "application/json; charset=utf-8".toMediaType()
                )
            )
            .build()

        return withContext(Dispatchers.IO) {
            groqClient.newCall(request).execute().use { response ->
                val responseBody = response.body?.string().orEmpty()

                if (!response.isSuccessful) {
                    val errorMessage = try {
                        JSONObject(responseBody)
                            .optJSONObject("error")
                            ?.optString("message")
                            ?.takeIf { it.isNotBlank() }
                    } catch (_: Exception) {
                        null
                    }

                    throw IllegalStateException(
                        errorMessage ?: "Groq returned HTTP ${response.code}."
                    )
                }

                val content = JSONObject(responseBody)
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .optString("content")
                    .trim()

                if (content.isBlank()) {
                    throw IllegalStateException(
                        "Groq returned an empty answer."
                    )
                }

                content
            }
        }
    }

    fun createChatConversation(): JSONArray {
        val conversation = JSONArray()

        conversation.put(
            JSONObject()
                .put("role", "system")
                .put(
                    "content",
                    """
                    You are MUTEBI ISAAC AI, a helpful, intelligent Android assistant created by Mutebi Isaac.

                    Speak naturally, clearly, respectfully and helpfully. Give useful explanations and practical answers. Remember the conversation context provided in the messages.

                    You are running inside an Android application. You cannot directly see the phone screen unless the application provides screen text. Do not claim to have performed an action unless the application confirms it.

                    The application can execute task-planner commands only when the user explicitly requests a task that requires multiple phone actions. Never invent completed actions.

                    For normal questions, answer normally. Do not return task commands for ordinary conversation.

                    The user's emotional state may be described as: $roomEmotion. Respond with appropriate empathy without mentioning this internal label.

                    The app owner is Mutebi Isaac. The application is called MUTEBI ISAAC AI.
                    """.trimIndent()
                )
        )

        messages.toList()
            .takeLast(24)
            .forEach { message ->
                conversation.put(
                    JSONObject()
                        .put(
                            "role",
                            if (message.isMe) "user" else "assistant"
                        )
                        .put("content", message.text)
                )
            }

        return conversation
    }

    fun groqErrorMessage(error: Exception): String {
        val message = error.message.orEmpty()

        return when {
            message.contains("401") ||
                message.contains("invalid_api_key", true) ||
                message.contains("authentication", true) ->
                "Groq rejected the API key. Please check the GROQ_KEY secret in GitHub and rebuild the APK."

            message.contains("429") ||
                message.contains("rate_limit", true) ->
                "Groq is receiving too many requests or the account has reached its usage limit. Please wait and try again."

            message.contains("model_decommissioned", true) ||
                message.contains("model_not_found", true) ||
                message.contains("llama-3.3-70b-versatile", true) &&
                message.contains("decommission", true) ->
                "The requested Groq model is no longer available for this account. The application is still configured to use llama-3.3-70b-versatile."

            message.contains("Unable to resolve host", true) ||
                message.contains("No address associated with hostname", true) ->
                "I cannot connect to Groq. Please check your internet connection."

            message.contains("timeout", true) ->
                "The connection to Groq timed out. Please try again."

            message.contains("GROQ_KEY is missing", true) ->
                message

            else ->
                "I encountered a Groq connection error: $message"
        }
    }

    // -----------------------------------------------------
    // EXTERNAL APPLICATIONS
    // -----------------------------------------------------

    fun openExternalApp(
        packageName: String,
        appName: String
    ): Boolean {
        return try {
            val launchIntent =
                context.packageManager.getLaunchIntentForPackage(packageName)

            if (launchIntent == null) {
                showWorkspace(
                    appName,
                    "$appName could not be found on this phone. Please install it first."
                )
                reply("$appName is not installed or cannot be opened.")
                false
            } else {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                reply("Opening $appName.")
                true
            }
        } catch (e: Exception) {
            reply(
                "There was a problem opening $appName: " +
                    (e.localizedMessage ?: "Unknown error")
            )
            false
        }
    }

    fun openDiscoveredApp(app: InstalledApp): Boolean {
        return try {
            val launchIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = app.componentName
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            context.startActivity(launchIntent)
            reply("Opening ${app.label}.")
            true
        } catch (e: Exception) {
            reply(
                "There was a problem opening ${app.label}: " +
                    (e.localizedMessage ?: "Unknown error")
            )
            false
        }
    }

    fun openChrome(url: String = "https://www.google.com"): Boolean {
        openWebsite("CHROME BROWSER", url)
        reply("Opening the browser in your Isaac working space.")
        return true
    }

    fun openGoogle() {
        openWebsite("GOOGLE SEARCH", "https://www.google.com")
        reply("Google Search opened in your working space.")
    }

    fun openSettings() {
        workspace = "SETTINGS"
        reply("Your MUTEBI ISAAC AI application settings are open.")
    }

    fun openAccessibilitySettings() {
        try {
            context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            )
            reply("Opening Accessibility Settings. Enable ISAAC-AI to give me Eyes and Hands.")
        } catch (_: Exception) {
            reply("Could not open Accessibility Settings.")
        }
    }

    fun readPhoneScreen(): String {
        val service = accessibilityService()

        if (service == null) {
            val message = accessibilityUnavailableMessage()
            reply(message)
            return message
        }

        val screenText = service.getScreenText()

        if (screenText.isBlank()) {
            reply("I cannot read visible text on the current screen.")
            return ""
        }

        reply("WHAT I CAN SEE:\n$screenText")
        return screenText
    }

    fun clickPhoneButton(target: String): Boolean {
        val service = accessibilityService()

        if (service == null) {
            reply(accessibilityUnavailableMessage())
            return false
        }

        if (target.isBlank()) {
            reply("Please tell me which button to click.")
            return false
        }

        val success = service.clickByText(target)

        reply(
            if (success) {
                "I sent a click action to: $target"
            } else {
                "I could not find or click '$target' on the visible screen."
            }
        )

        return success
    }

    fun performPhoneGesture(action: String): Boolean {
        val service = accessibilityService()

        if (service == null) {
            reply(accessibilityUnavailableMessage())
            return false
        }

        val success = when (action.uppercase()) {
            "SCROLL_DOWN" -> service.scrollIsaacScreen(true)
            "SCROLL_UP" -> service.scrollIsaacScreen(false)
            "SWIPE_LEFT" -> service.swipeIsaacScreen(true)
            "SWIPE_RIGHT" -> service.swipeIsaacScreen(false)
            "LONG_PRESS" -> service.longPressIsaacScreen()
            "BACK" -> service.performGlobalAction(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
            )
            else -> false
        }

        reply(
            if (success) "I performed the $action action."
            else "I could not complete the $action action."
        )

        return success
    }

    fun openCamera(): Boolean {
        return try {
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)

            if (intent.resolveActivity(context.packageManager) == null) {
                reply("No camera application is available.")
                false
            } else {
                context.startActivity(
                    Intent.createChooser(intent, "Open Camera")
                )
                reply("Opening camera.")
                true
            }
        } catch (_: Exception) {
            reply("Unable to open camera.")
            false
        }
    }

    fun openSearch(query: String) {
        val search = query
            .replace("search for", "", ignoreCase = true)
            .replace("search", "", ignoreCase = true)
            .replace("google", "", ignoreCase = true)
            .trim()
            .ifBlank { "ISAAC AI" }

        openWebsite(
            "INTERNET SEARCH",
            "https://www.google.com/search?q=${Uri.encode(search)}"
        )

        reply("Searching the internet for: $search")
    }

    fun openWhatsApp(): Boolean =
        openExternalApp("com.whatsapp", "WHATSAPP")

    fun openMetaTrader(): Boolean =
        openExternalApp("net.metaquotes.metatrader5", "METATRADER 5")

    fun openTradingView() {
        openWebsite(
            "TRADING CHARTS",
            "https://www.tradingview.com/chart/"
        )
        reply("Opening TradingView charts.")
    }

    fun openMarketing() {
        showWorkspace(
            "MARKETING WORKSPACE",
            "Welcome to your marketing workspace.\n\nYou can request help creating business advertisements, marketing posts and promotional content."
        )
        reply("Your marketing workspace is ready.")
    }

    fun clearChatHistory() {
        messages.clear()
        messages.add(
            Msg("Your conversation has been cleared. How can I help you?", false)
        )
    }

    // -----------------------------------------------------
    // LIVING ROOM ACTIONS
    // -----------------------------------------------------

    fun setRoomAction(action: String) {
        roomAction = action
        workspace = "LIVING_ROOM"
    }

    fun toggleRoomVoice() {
        voiceEnabled = !voiceEnabled

        if (!voiceEnabled) {
            tts.stop()
            reply("Voice responses are now muted. I will reply with text.")
        } else {
            reply("Voice responses are now enabled.")
            speakIsaac("Voice responses are now enabled.")
        }
    }

    // -----------------------------------------------------
    // ASK ISAAC AI
    // -----------------------------------------------------

    fun askIsaacAI(question: String) {
        if (isThinking) {
            reply("Please wait for my current answer before sending another question.")
            return
        }

        if (question.isBlank()) return

        roomEmotion = detectEmotion(question)
        workspace = "CHAT"
        isThinking = true

        val conversation = createChatConversation()

        coroutineScope.launch {
            try {
                val answer = requestGroqResponse(conversation)
                reply(answer)
                speakIsaac(answer)
            } catch (e: Exception) {
                val error = groqErrorMessage(e)
                reply(error)
                speakIsaac(error)
            } finally {
                isThinking = false
            }
        }
    }

    // -----------------------------------------------------
    // SENSITIVE ACTION PROTECTION
    // -----------------------------------------------------

    fun isSensitiveTaskStep(step: String): Boolean {
        val lower = step.lowercase()

        val sensitiveWords = listOf(
            "password", "passcode", "verification code", "otp",
            "one time code", "two factor", "2fa", "payment",
            "pay ", "purchase", "buy ", "send money",
            "transfer money", "place a trade", "open a trade",
            "close a trade", "delete account", "delete message",
            "post ", "publish", "send message", "send email",
            "submit order", "confirm order", "withdraw", "deposit"
        )

        return sensitiveWords.any { lower.contains(it) }
    }

    fun isSensitiveClickTarget(target: String): Boolean {
        val value = target.trim().lowercase()

        val sensitiveTargets = listOf(
            "pay", "payment", "purchase", "buy", "checkout",
            "send", "submit", "confirm", "delete", "remove",
            "withdraw", "transfer", "publish", "post",
            "place order", "open trade", "close trade",
            "open position", "close position"
        )

        return sensitiveTargets.any {
            value == it || value.contains(it)
        }
    }

    // -----------------------------------------------------
    // TASK ACTION EXECUTOR
    // -----------------------------------------------------

    suspend fun executeTaskAction(step: String): Boolean {
        val action = step.trim()
        val upper = action.uppercase()

        if (upper.startsWith("PAUSE_USER:")) {
            taskPaused = true
            skipCurrentStepOnContinue = true

            reply(
                "I NEED YOUR HELP:\n${action.substringAfter(":").trim()}\n\nWhen finished, say CONTINUE."
            )
            return false
        }

        if (isSensitiveTaskStep(action)) {
            taskPaused = true
            skipCurrentStepOnContinue = true

            reply(
                "SAFETY PAUSE:\nThis step may involve a sensitive action:\n$action\n\nPlease handle it yourself. After you finish, say CONTINUE."
            )
            return false
        }

        if (upper.startsWith("OPEN_APP:")) {
            val appName = action.substringAfter(":").trim()

            when {
                appName.contains("chrome", true) ||
                    appName.contains("browser", true) ->
                    return openChrome()

                appName.contains("google", true) -> {
                    openGoogle()
                    return true
                }

                appName.contains("chatgpt", true) ->
                    return openExternalApp("com.openai.chatgpt", "CHATGPT")

                appName.contains("whatsapp", true) ->
                    return openWhatsApp()

                appName.contains("metatrader", true) ||
                    appName.contains("meta trader", true) ||
                    appName.equals("mt5", true) ->
                    return openMetaTrader()

                appName.contains("camera", true) ->
                    return openCamera()

                appName.contains("tradingview", true) -> {
                    openTradingView()
                    return true
                }

                appName.contains("youtube", true) ->
                    return openChrome("https://www.youtube.com")

                appName.contains("settings", true) -> {
                    openSettings()
                    return true
                }
            }

            val opener = installedAppOpener

            if (opener != null) return opener.invoke(appName)

            reply("The installed-app list is not ready yet.")
            return false
        }

        if (upper.startsWith("OPEN_URL:")) {
            val url = action.substringAfter(":").trim()

            if (
                !url.startsWith("https://", true) &&
                !url.startsWith("http://", true)
            ) {
                reply("That does not look like a valid web address.")
                return false
            }

            return openChrome(url)
        }

        if (upper.startsWith("SEARCH_WEB:")) {
            val query = action.substringAfter(":").trim()

            if (query.isBlank()) {
                reply("The search words are missing.")
                return false
            }

            return openChrome(
                "https://www.google.com/search?q=${Uri.encode(query)}"
            )
        }

        if (upper.startsWith("CLICK:")) {
            val target = action.substringAfter(":").trim()

            if (target.isBlank()) {
                reply("The button or link name is missing.")
                return false
            }

            if (isSensitiveClickTarget(target)) {
                taskPaused = true
                skipCurrentStepOnContinue = true

                reply(
                    "SAFETY PAUSE:\nThis button may perform a sensitive action: $target\n\nPlease handle this action yourself. Say CONTINUE when finished."
                )
                return false
            }

            val service = accessibilityService()

            if (service == null) {
                taskPaused = true
                reply(accessibilityUnavailableMessage())
                return false
            }

            val before = service.getScreenText()
            val clicked = service.clickByText(target)

            if (!clicked) {
                reply("I could not find a clickable item matching '$target'.")
                return false
            }

            reply("I sent a click action for '$target'. Checking the screen.")
            delay(800L)

            val after = service.getScreenText()

            if (after.isBlank()) {
                reply("The click was sent, but I cannot verify the new screen.")
                return false
            }

            if (before == after) {
                reply("The screen did not visibly change. I cannot confirm success.")
                return false
            }

            reply("The screen changed after the click.")
            return true
        }

        if (upper == "READ_SCREEN") {
            val service = accessibilityService()

            if (service == null) {
                taskPaused = true
                reply(accessibilityUnavailableMessage())
                return false
            }

            val text = service.getScreenText()

            if (text.isBlank()) {
                reply("I cannot read visible text on the current screen.")
                return false
            }

            reply("CURRENT SCREEN:\n$text")
            return true
        }

        if (
            upper in listOf(
                "SCROLL_DOWN", "SCROLL_UP", "SWIPE_LEFT",
                "SWIPE_RIGHT", "BACK", "LONG_PRESS"
            )
        ) {
            val service = accessibilityService()

            if (service == null) {
                taskPaused = true
                reply(accessibilityUnavailableMessage())
                return false
            }

            val success = when (upper) {
                "SCROLL_DOWN" -> service.scrollIsaacScreen(true)
                "SCROLL_UP" -> service.scrollIsaacScreen(false)
                "SWIPE_LEFT" -> service.swipeIsaacScreen(true)
                "SWIPE_RIGHT" -> service.swipeIsaacScreen(false)
                "BACK" -> service.performGlobalAction(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                )
                "LONG_PRESS" -> service.longPressIsaacScreen()
                else -> false
            }

            if (success) {
                reply("I performed $upper.")
                delay(300L)
                return true
            }

            reply("I could not complete $upper.")
            return false
        }

        if (upper.startsWith("DRAG:")) {
            val values = action.substringAfter(":")
                .split(",")
                .mapNotNull { it.trim().toFloatOrNull() }

            if (values.size != 4) {
                reply("Drag coordinates are invalid.")
                return false
            }

            val service = accessibilityService()

            if (service == null) {
                taskPaused = true
                reply(accessibilityUnavailableMessage())
                return false
            }

            val success = service.dragIsaacScreen(
                values[0], values[1], values[2], values[3]
            )

            if (success) {
                reply("I performed the drag gesture.")
                delay(300L)
                return true
            }

            reply("I could not perform the drag gesture.")
            return false
        }

        if (upper.startsWith("WAIT:")) {
            val seconds = action.substringAfter(":")
                .trim()
                .toIntOrNull() ?: 2

            val safeSeconds = seconds.coerceIn(1, 8)

            reply("Waiting $safeSeconds seconds.")
            delay(safeSeconds * 1000L)
            return true
        }

        reply("I do not understand this action, so I stopped:\n$action")
        return false
    }

    // -----------------------------------------------------
    // TASK EXECUTION
    // -----------------------------------------------------

    fun startTaskExecution() {
        if (
            taskRunning || taskSteps.isEmpty() ||
            taskPaused || taskStopRequested
        ) return

        taskRunning = true

        coroutineScope.launch {
            try {
                while (
                    currentTaskStep < taskSteps.size &&
                    !taskStopRequested &&
                    !taskPaused
                ) {
                    val step = taskSteps[currentTaskStep]

                    reply(
                        "TASK STEP ${currentTaskStep + 1}/${taskSteps.size}:\n$step"
                    )

                    val success = executeTaskAction(step)

                    if (taskStopRequested || taskPaused) break

                    if (!success) {
                        taskPaused = true
                        reply(
                            "TASK PAUSED because this step could not be completed. Say CONTINUE to try again."
                        )
                        break
                    }

                    currentTaskStep++
                }

                if (taskStopRequested) {
                    reply("The task has been stopped.")
                } else if (
                    !taskPaused &&
                    currentTaskStep >= taskSteps.size
                ) {
                    reply("TASK COMPLETED: $taskName")
                }
            } catch (e: Exception) {
                taskPaused = true
                reply(
                    "The task stopped because of an error:\n" +
                        (e.localizedMessage ?: "Unknown error")
                )
            } finally {
                taskRunning = false

                if (taskStopRequested) {
                    taskSteps.clear()
                    currentTaskStep = 0
                    skipCurrentStepOnContinue = false
                    taskStopRequested = false
                    taskPaused = false
                }
            }
        }
    }

    // -----------------------------------------------------
    // AI TASK PLANNER
    // -----------------------------------------------------

    fun runLongTask(task: String) {
        if (taskRunning || isThinking) {
            reply("I am already working on something. Finish or stop the current task first.")
            return
        }

        val cleanTask = task.replace(
            Regex(
                "^(do this task|do these steps|long task|task:)\\s*",
                RegexOption.IGNORE_CASE
            ),
            ""
        ).trim()

        if (cleanTask.isBlank()) {
            reply("Please describe the task you want me to perform.")
            return
        }

        taskName = cleanTask
        taskSteps.clear()
        currentTaskStep = 0
        taskPaused = false
        taskStopRequested = false
        skipCurrentStepOnContinue = false
        isThinking = true

        reply("I am preparing a safe action plan for: $cleanTask")

        coroutineScope.launch {
            try {
                val plannerConversation = JSONArray()

                plannerConversation.put(
                    JSONObject()
                        .put("role", "system")
                        .put(
                            "content",
                            """
                            You are the task planner for MUTEBI ISAAC AI, an Android assistant.

                            Convert the user's requested phone task into a short, ordered list of executable commands.

                            Return ONLY valid JSON in this exact format:
                            {"steps":["COMMAND_1","COMMAND_2"]}

                            Supported commands:
                            OPEN_APP:app name
                            OPEN_URL:https://example.com
                            SEARCH_WEB:search words
                            CLICK:visible button or link text
                            READ_SCREEN
                            SCROLL_DOWN
                            SCROLL_UP
                            SWIPE_LEFT
                            SWIPE_RIGHT
                            BACK
                            LONG_PRESS
                            DRAG:x1,y1,x2,y2
                            WAIT:seconds
                            PAUSE_USER:explain what the user must do personally

                            Drag coordinates must be decimal screen percentages from 0.0 to 1.0.

                            Use only these supported commands. Do not include explanations outside the JSON. Do not claim that any action has already happened.

                            SAFETY RULES:
                            - Never plan actions involving passwords, passcodes, OTPs, verification codes or private authentication details.
                            - Never plan payments, purchases, money transfers, deposits, withdrawals, trades, sending messages, sending emails, publishing, deleting, or submitting orders.
                            - For a sensitive action, use PAUSE_USER and clearly tell the user to perform it themselves.
                            - Do not plan a click on a button that could confirm a payment, purchase, deletion, trade, message or other irreversible action.
                            - If the task cannot be completed with the supported commands, use PAUSE_USER to explain the limitation.
                            - Keep plans concise and use WAIT only when necessary.
                            """.trimIndent()
                        )
                )

                plannerConversation.put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", cleanTask)
                )

                val response = requestGroqResponse(
                    plannerConversation,
                    maxTokens = 1200
                )

                val jsonText = response
                    .substringAfter("{", "")
                    .let { if (it.isNotBlank()) "{$it" else "" }

                if (jsonText.isBlank()) {
                    throw IllegalStateException(
                        "The task planner returned an invalid response."
                    )
                }

                val plan = JSONObject(jsonText)
                val steps = plan.optJSONArray("steps")
                    ?: throw IllegalStateException(
                        "The task planner did not return a steps list."
                    )

                val preparedSteps = mutableListOf<String>()

                for (index in 0 until steps.length()) {
                    val step = steps.optString(index).trim()

                    if (step.isNotBlank()) {
                        preparedSteps.add(step)
                    }
                }

                if (preparedSteps.isEmpty()) {
                    throw IllegalStateException(
                        "The task planner did not create any executable steps."
                    )
                }

                if (preparedSteps.size > 20) {
                    throw IllegalStateException(
                        "The task contains too many steps. Please divide it into smaller tasks."
                    )
                }

                taskSteps.clear()
                taskSteps.addAll(preparedSteps)

                reply(
                    "TASK PLAN READY: $taskName\n" +
                        preparedSteps.mapIndexed { index, step ->
                            "${index + 1}. $step"
                        }.joinToString("\n") +
                        "\n\nSay CONTINUE to start. Sensitive actions will be paused for your approval."
                )
            } catch (e: Exception) {
                val error = groqErrorMessage(e)
                reply("I could not prepare the task plan.\n$error")
            } finally {
                isThinking = false
            }
        }
    }

    fun continueLongTask() {
        if (taskRunning) {
            reply("I am already working through the task.")
            return
        }

        if (taskSteps.isEmpty()) {
            reply("There is no saved task. Give me a task first.")
            return
        }

        if (skipCurrentStepOnContinue) {
            currentTaskStep++
            skipCurrentStepOnContinue = false
        }

        if (currentTaskStep >= taskSteps.size) {
            reply("There are no remaining steps in this task.")
            taskPaused = false
            return
        }

        taskPaused = false
        taskStopRequested = false

        reply("Continuing your task from step ${currentTaskStep + 1}.")
        startTaskExecution()
    }

    fun stopLongTask() {
        taskStopRequested = true
        taskPaused = false

        if (!taskRunning) {
            taskSteps.clear()
            currentTaskStep = 0
            skipCurrentStepOnContinue = false
            taskStopRequested = false
        }

        reply("Your task has been cancelled.")
    }

    // -----------------------------------------------------
    // COMMAND HANDLER
    // -----------------------------------------------------

    fun sendCommand(command: String) {
        val cmd = command.trim()
        if (cmd.isBlank()) return

        val lower = cmd.lowercase(Locale.getDefault())

        if (lower in listOf("stop task", "cancel task", "stop")) {
            messages.add(Msg(cmd, true))
            stopLongTask()
            input = ""
            return
        }

        if (
            lower in listOf(
                "continue", "next", "next step",
                "go on", "continue task"
            )
        ) {
            messages.add(Msg(cmd, true))
            continueLongTask()
            input = ""
            return
        }

        if (taskRunning) {
            reply("I am currently working on your task. Say STOP TASK if you want me to stop.")
            input = ""
            return
        }

        if (isThinking) {
            reply("Please wait until I finish my current AI operation.")
            input = ""
            return
        }

        messages.add(Msg(cmd, true))
        roomEmotion = detectEmotion(cmd)

        // Living Room commands are checked before general AI commands.
        when {
            lower in listOf(
                "open living room",
                "living room",
                "go to living room"
            ) -> {
                workspace = "LIVING_ROOM"
                roomAction = "STANDING"
                reply("Welcome to the Living Room, Mutebi Isaac.")
                speakIsaac("Welcome to the Living Room, Mutebi Isaac.")
                input = ""
                return
            }

            lower.contains("sit down") || lower == "sit" -> {
                setRoomAction("SITTING")
                reply("Isaac is sitting down.")
                input = ""
                return
            }

            lower.contains("stand up") || lower == "stand" -> {
                setRoomAction("STANDING")
                reply("Isaac is standing.")
                input = ""
                return
            }

            lower.contains("wave") -> {
                setRoomAction("WAVING")
                reply("Isaac is waving hello.")
                input = ""
                return
            }

            lower.contains("dance") -> {
                setRoomAction("DANCING")
                reply("Isaac is dancing.")
                input = ""
                return
            }

            lower.contains("turn on the light") ||
                lower.contains("switch on the light") -> {
                lampOn = true
                workspace = "LIVING_ROOM"
                reply("The Living Room light is on.")
                input = ""
                return
            }

            lower.contains("turn off the light") ||
                lower.contains("switch off the light") -> {
                lampOn = false
                workspace = "LIVING_ROOM"
                reply("The Living Room light is off.")
                input = ""
                return
            }

            lower.contains("turn on the fan") ||
                lower.contains("switch on the fan") -> {
                fanOn = true
                workspace = "LIVING_ROOM"
                reply("The fan is on.")
                input = ""
                return
            }

            lower.contains("turn off the fan") ||
                lower.contains("switch off the fan") -> {
                fanOn = false
                workspace = "LIVING_ROOM"
                reply("The fan is off.")
                input = ""
                return
            }

            lower.contains("turn on the tv") ||
                lower.contains("switch on the tv") -> {
                tvOn = true
                workspace = "LIVING_ROOM"
                reply("The television is on.")
                input = ""
                return
            }

            lower.contains("turn off the tv") ||
                lower.contains("switch off the tv") -> {
                tvOn = false
                workspace = "LIVING_ROOM"
                reply("The television is off.")
                input = ""
                return
            }

            lower.contains("open youtube") ||
                lower.contains("watch youtube") -> {
                openChrome("https://www.youtube.com")
                input = ""
                return
            }

            lower.contains("explain trading") -> {
                setRoomAction("TEACHING")
                openTradingView()
                input = ""
                return
            }

            lower.contains("joke") -> {
                setRoomAction("LAUGHING")
                askIsaacAI("Tell me a short, clean joke.")
                input = ""
                return
            }

            lower.contains("pray") -> {
                setRoomAction("PRAYING")
                askIsaacAI("Please share a short, respectful prayer.")
                input = ""
                return
            }

            lower.contains("thumbs up") -> {
                setRoomAction("THUMBS UP")
                reply("Isaac gives you a thumbs up!")
                input = ""
                return
            }

            lower.contains("sofa") -> {
                setRoomAction("SITTING")
                reply("Isaac is sitting on the sofa.")
                input = ""
                return
            }
        }

        val hasSequenceWords =
            lower.contains(" and then ") ||
                lower.contains(" then ") ||
                lower.contains(" after that ") ||
                lower.contains(" next ") ||
                lower.contains(" first ") ||
                lower.contains(" finally ")

        val isLongTask =
            lower.startsWith("do this task") ||
                lower.startsWith("do these steps") ||
                lower.startsWith("long task") ||
                lower.startsWith("task:") ||
                hasSequenceWords

        when {
            isLongTask -> runLongTask(cmd)

            lower.contains("enable control") ||
                lower.contains("give you control") ||
                lower.contains("eyes and hands") ->
                openAccessibilitySettings()

            lower.contains("what do you see") ||
                lower.contains("what is on screen") ||
                lower.contains("read the screen") ->
                readPhoneScreen()

            lower.startsWith("click ") ->
                clickPhoneButton(cmd.substringAfter("click ").trim())

            lower.contains("scroll down") ->
                performPhoneGesture("SCROLL_DOWN")

            lower.contains("scroll up") ->
                performPhoneGesture("SCROLL_UP")

            lower.contains("swipe left") ->
                performPhoneGesture("SWIPE_LEFT")

            lower.contains("swipe right") ->
                performPhoneGesture("SWIPE_RIGHT")

            lower.contains("long press") ->
                performPhoneGesture("LONG_PRESS")

            lower == "back" ||
                lower == "go back" ||
                lower == "press back" ->
                performPhoneGesture("BACK")

            lower.contains("metatrader") ||
                lower.contains("meta trader") ||
                lower == "mt5" ->
                openMetaTrader()

            lower == "open whatsapp" || lower == "whatsapp" ->
                openWhatsApp()

            lower == "open camera" || lower == "camera" ->
                openCamera()

            lower == "settings" ||
                lower == "setting" ||
                lower == "open settings" ->
                openSettings()

            lower.contains("tradingview") ||
                lower.contains("trading view") ||
                lower == "open chart" ||
                lower == "show chart" ->
                openTradingView()

            lower.contains("marketing") ||
                lower.contains("advertisement") ||
                lower.contains("create an advert") ->
                openMarketing()

            lower == "chrome" ||
                lower == "open chrome" ||
                lower == "google chrome" ||
                lower == "open google chrome" ->
                openChrome()

            lower == "google" ||
                lower == "open google" ||
                lower == "google search" ->
                openGoogle()

            lower == "open chatgpt" || lower == "launch chatgpt" ->
                openExternalApp("com.openai.chatgpt", "CHATGPT")

            lower.startsWith("search for ") ||
                lower.startsWith("search ") ||
                lower.startsWith("google ") ->
                openSearch(cmd)

            lower == "home" ||
                lower == "go home" ||
                lower == "open home" -> {
                workspace = "HOME"
                reply("Welcome to your home workspace.")
            }

            lower == "history" ||
                lower == "open history" ||
                lower == "show history" -> {
                workspace = "HISTORY"
                reply("Your conversation history is displayed.")
            }

            lower == "clear chat" || lower == "clear history" ->
                clearChatHistory()

            else -> askIsaacAI(cmd)
        }

        input = ""
    }

    // -----------------------------------------------------
    // VOICE RECOGNITION
    // -----------------------------------------------------

    val speechLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val spoken = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()

                if (!spoken.isNullOrBlank()) {
                    sendCommand(spoken)
                }
            }
        }

    val microphonePermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                val speechIntent = Intent(
                    RecognizerIntent.ACTION_RECOGNIZE_SPEECH
                ).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE,
                        Locale.getDefault()
                    )
                    putExtra(
                        RecognizerIntent.EXTRA_PROMPT,
                        "Speak to MUTEBI ISAAC AI"
                    )
                }

                try {
                    speechLauncher.launch(speechIntent)
                } catch (_: Exception) {
                    reply("No speech recognition service is available.")
                }
            } else {
                reply("Microphone permission is required for voice commands.")
            }
        }

    // -----------------------------------------------------
    // ANDROID HOME ROLE
    // -----------------------------------------------------

    val homeRoleLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val manager = context.getSystemService(RoleManager::class.java)

                if (manager?.isRoleHeld(RoleManager.ROLE_HOME) == true) {
                    reply("MUTEBI ISAAC AI is now selected as your Home app.")
                } else {
                    reply("Isaac was not selected as the default Home app.")
                }
            }
        }

    fun requestIsaacHome() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val manager = context.getSystemService(RoleManager::class.java)

                if (
                    manager != null &&
                    manager.isRoleAvailable(RoleManager.ROLE_HOME)
                ) {
                    homeRoleLauncher.launch(
                        manager.createRequestRoleIntent(RoleManager.ROLE_HOME)
                    )
                } else {
                    context.startActivity(
                        Intent(Settings.ACTION_HOME_SETTINGS)
                    )
                }
            } else {
                context.startActivity(
                    Intent(Settings.ACTION_HOME_SETTINGS)
                )
            }
        } catch (_: Exception) {
            reply("Unable to open Android Home app settings.")
        }
    }

    // -----------------------------------------------------
    // DISCOVER INSTALLED LAUNCHER ACTIVITIES
    // -----------------------------------------------------

    val installedApps = remember(context) {
        val pm = context.packageManager

        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolvedActivities = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            pm.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(
                    PackageManager.MATCH_ALL.toLong()
                )
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(
                launcherIntent,
                PackageManager.MATCH_ALL
            )
        }

        val discoveredApps = resolvedActivities.mapNotNull { resolveInfo ->
            val activityInfo = resolveInfo.activityInfo
                ?: return@mapNotNull null

            try {
                val component = ComponentName(
                    activityInfo.packageName,
                    activityInfo.name
                )

                InstalledApp(
                    packageName = activityInfo.packageName,
                    componentName = component,
                    label = resolveInfo.loadLabel(pm).toString(),
                    icon = resolveInfo.loadIcon(pm)
                )
            } catch (_: Exception) {
                null
            }
        }.toMutableList()

        val ownComponent = ComponentName(
            context,
            MainActivity::class.java
        )

        if (discoveredApps.none { it.componentName == ownComponent }) {
            try {
                discoveredApps.add(
                    InstalledApp(
                        packageName = context.packageName,
                        componentName = ownComponent,
                        label = pm.getApplicationLabel(
                            pm.getApplicationInfo(context.packageName, 0)
                        ).toString(),
                        icon = pm.getApplicationIcon(context.packageName)
                    )
                )
            } catch (_: Exception) {
                // Keep successfully discovered applications.
            }
        }

        discoveredApps
            .distinctBy { it.componentName }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    installedAppOpener = { appName ->
        val match = installedApps.firstOrNull {
            it.label.equals(appName, true) ||
                it.label.contains(appName, true)
        }

        if (match == null) {
            reply("I could not find an installed app named '$appName'.")
            false
        } else {
            openDiscoveredApp(match)
        }
    }

    // -----------------------------------------------------
    // BACK BUTTON
    // -----------------------------------------------------

    BackHandler(enabled = workspace != "HOME") {
        workspace = "HOME"
    }

    // -----------------------------------------------------
    // FULL-SCREEN LIVING ROOM OR MAIN APP
    // -----------------------------------------------------

    if (workspace == "LIVING_ROOM") {
        IsaacLivingRoomScreen(
            voiceEnabled = voiceEnabled,
            onVoiceToggle = { toggleRoomVoice() },
            onBack = { workspace = "HOME" },
            onSit = { setRoomAction("SITTING") },
            onStand = { setRoomAction("STANDING") },
            onWave = { setRoomAction("WAVING") },
            onDance = { setRoomAction("DANCING") },
            onTvToggle = {
                tvOn = !tvOn
                roomAction = if (tvOn) "TV TURNED ON" else "TV TURNED OFF"
            },
            onLightToggle = {
                lampOn = !lampOn
                roomAction = if (lampOn) "LIGHT TURNED ON" else "LIGHT TURNED OFF"
            },
            onFanToggle = {
                fanOn = !fanOn
                roomAction = if (fanOn) "FAN TURNED ON" else "FAN TURNED OFF"
            },
            onSofa = { setRoomAction("SITTING ON SOFA") },
            onTradingView = { openTradingView() },
            onYouTube = { openChrome("https://www.youtube.com") },
            lampOn = lampOn,
            tvOn = tvOn,
            fanOn = fanOn,
            action = roomAction
        )
    } else {

        // -------------------------------------------------
        // MAIN APPLICATION INTERFACE
        // -------------------------------------------------

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Black)
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            // MAIN HOME / WORKSPACE PANEL

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1.35f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(DarkBox)
                    .border(1.dp, Gold, RoundedCornerShape(16.dp))
                    .padding(10.dp)
            ) {
                when (workspace) {
                    "HOME" -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                currentTime,
                                color = Gold,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                currentDate,
                                color = Gold,
                                fontSize = 14.sp
                            )

                            Spacer(Modifier.height(18.dp))
                            Text("🎙", fontSize = 45.sp)

                            Text(
                                "Welcome",
                                color = Gold,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                "Your AI Assistant is Ready",
                                color = Gold,
                                fontSize = 15.sp
                            )

                            Spacer(Modifier.height(22.dp))

                            Box(
                                modifier = Modifier
                                    .size(100.dp)
                                    .border(1.dp, Gold, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("✧", color = Gold, fontSize = 45.sp)
                            }

                            Spacer(Modifier.height(15.dp))

                            Text(
                                "Ready to assist you anytime, 24/7",
                                color = Gold,
                                fontSize = 13.sp
                            )
                        }
                    }

                    "WEB" -> {
                        Column(Modifier.fillMaxSize()) {
                            Text(
                                workspaceTitle,
                                color = Gold,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )

                            Spacer(Modifier.height(8.dp))

                            key(workspaceUrl) {
                                AndroidView(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(10.dp)),
                                    factory = { ctx ->
                                        WebView(ctx).apply {
                                            settings.javaScriptEnabled = true
                                            settings.domStorageEnabled = true
                                            webViewClient = WebViewClient()
                                            loadUrl(workspaceUrl)
                                        }
                                    }
                                )
                            }
                        }
                    }

                    "INFO" -> {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            Text(
                                workspaceTitle,
                                color = Gold,
                                fontWeight = FontWeight.Bold,
                                fontSize = 21.sp
                            )

                            Spacer(Modifier.height(15.dp))

                            Text(
                                workspaceInfo,
                                color = Color.White,
                                fontSize = 16.sp
                            )

                            Spacer(Modifier.height(20.dp))

                            Text(
                                "Return to Home using the navigation below.",
                                color = Gold,
                                fontSize = 12.sp
                            )
                        }
                    }

                    "CHAT" -> {
                        Column(
                            Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                "MUTEBI ISAAC AI",
                                color = Gold,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(Modifier.height(10.dp))

                            Text(
                                if (isThinking) "ISAAC IS THINKING..."
                                else "Your AI conversation is active.",
                                color = Color.White,
                                fontSize = 14.sp
                            )
                        }
                    }

                    "HISTORY" -> {
                        Column(Modifier.fillMaxSize()) {
                            Text(
                                "CONVERSATION HISTORY",
                                color = Gold,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            )

                            Spacer(Modifier.height(8.dp))

                            LazyColumn(Modifier.fillMaxSize()) {
                                items(messages) { message ->
                                    Text(
                                        (if (message.isMe) "YOU: " else "ISAAC: ") +
                                            message.text,
                                        color = if (message.isMe) {
                                            Color.White
                                        } else {
                                            Gold
                                        },
                                        modifier = Modifier.padding(6.dp)
                                    )
                                }
                            }
                        }
                    }

                    "SETTINGS" -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp),
                            horizontalAlignment = Alignment.Start
                        ) {
                            Text(
                                "MUTEBI ISAAC AI",
                                color = Gold,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                "APPLICATION SETTINGS",
                                color = Color.White,
                                fontSize = 14.sp
                            )

                            Spacer(Modifier.height(18.dp))
                            HorizontalDivider(color = GoldDark)
                            Spacer(Modifier.height(15.dp))

                            Text(
                                "Application",
                                color = Gold,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(Modifier.height(8.dp))
                            Text("Name: MUTEBI ISAAC AI", color = Color.White)
                            Text("Owner: Mutebi Isaac", color = Color.White)
                            Text("Design: Black and Gold", color = Color.White)

                            Spacer(Modifier.height(18.dp))
                            HorizontalDivider(color = GoldDark)
                            Spacer(Modifier.height(15.dp))

                            Text(
                                "Home Screen",
                                color = Gold,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(Modifier.height(8.dp))

                            Text(
                                "Choose Isaac as your Android Home app. Android will ask you to confirm this choice.",
                                color = Color.White,
                                fontSize = 13.sp
                            )

                            Spacer(Modifier.height(10.dp))

                            Button(
                                onClick = { requestIsaacHome() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Gold,
                                    contentColor = Black
                                )
                            ) {
                                Text("MAKE ISAAC MY HOME APP")
                            }

                            Spacer(Modifier.height(18.dp))
                            HorizontalDivider(color = GoldDark)
                            Spacer(Modifier.height(15.dp))

                            Text(
                                "Conversation",
                                color = Gold,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(Modifier.height(8.dp))

                            Text(
                                "You can clear the messages displayed in your current conversation.",
                                color = Color.White,
                                fontSize = 13.sp
                            )

                            Spacer(Modifier.height(10.dp))

                            Button(
                                onClick = { clearChatHistory() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Gold,
                                    contentColor = Black
                                )
                            ) {
                                Text(
                                    "CLEAR CHAT HISTORY",
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(Modifier.height(18.dp))
                            HorizontalDivider(color = GoldDark)
                            Spacer(Modifier.height(15.dp))

                            Text(
                                "Trading",
                                color = Gold,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(Modifier.height(8.dp))

                            Text(
                                "MetaTrader 5 opens the actual trading application installed on your phone.",
                                color = Color.White,
                                fontSize = 13.sp
                            )

                            Spacer(Modifier.height(10.dp))

                            Button(
                                onClick = { openMetaTrader() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Gold,
                                    contentColor = Black
                                )
                            ) {
                                Text(
                                    "OPEN METATRADER 5",
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(Modifier.height(18.dp))
                            HorizontalDivider(color = GoldDark)
                            Spacer(Modifier.height(15.dp))

                            Text(
                                "AI CONNECTION",
                                color = Gold,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp
                            )

                            Spacer(Modifier.height(8.dp))

                            Text(
                                "Connected to Groq using the llama-3.3-70b-versatile model.",
                                color = Color.White,
                                fontSize = 13.sp
                            )

                            Spacer(Modifier.height(18.dp))
                            HorizontalDivider(color = GoldDark)
                            Spacer(Modifier.height(15.dp))

                            Text(
                                "ISAAC EYES + HANDS",
                                color = Gold,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(Modifier.height(8.dp))

                            Text(
                                when {
                                    accessibilityConnected ->
                                        "Accessibility: ENABLED AND CONNECTED"

                                    accessibilityEnabled ->
                                        "Accessibility: ENABLED — CONNECTING"

                                    else ->
                                        "Accessibility: DISABLED"
                                },
                                color = if (accessibilityEnabled) Gold else Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(Modifier.height(8.dp))

                            Text(
                                "Allow Isaac to read visible screen text, tap buttons, scroll, swipe and use Android Back when you request it.",
                                color = Color.White,
                                fontSize = 13.sp
                            )

                            Spacer(Modifier.height(10.dp))

                            Button(
                                onClick = { openAccessibilitySettings() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Gold,
                                    contentColor = Black
                                )
                            ) {
                                Text("ENABLE ISAAC EYES + HANDS")
                            }

                            Spacer(Modifier.height(10.dp))

                            Button(
                                onClick = { readPhoneScreen() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = GoldDark,
                                    contentColor = Gold
                                )
                            ) {
                                Text("TEST ISAAC EYES")
                            }

                            Spacer(Modifier.height(10.dp))

                            Button(
                                onClick = {
                                    performPhoneGesture("SCROLL_DOWN")
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = GoldDark,
                                    contentColor = Gold
                                )
                            ) {
                                Text("TEST SCROLL")
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // PERMANENT LOWER PANELS

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.88f),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {

                // AI CONVERSATION PANEL

                Column(
                    modifier = Modifier
                        .weight(1.25f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(18.dp))
                        .background(DarkBox)
                        .border(
                            3.dp,
                            Color(0xFFD4AF37),
                            RoundedCornerShape(12.dp)
                        )
                        .padding(9.dp)
                ) {
                    Text(
                        "AI CONVERSATION",
                        color = Gold,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(Modifier.height(5.dp))

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        state = chatState,
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        items(messages) { message ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = if (message.isMe) {
                                    Arrangement.End
                                } else {
                                    Arrangement.Start
                                }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.94f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (message.isMe) {
                                                GoldDark
                                            } else {
                                                Color(0xFF242424)
                                            }
                                        )
                                        .border(
                                            0.7.dp,
                                            GoldDark,
                                            RoundedCornerShape(12.dp)
                                        )
                                        .padding(9.dp)
                                ) {
                                    Column {
                                        Text(
                                            if (message.isMe) "YOU" else "ISAAC",
                                            color = Gold,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )

                                        Spacer(Modifier.height(5.dp))

                                        Text(
                                            message.text,
                                            color = Color.White,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }

                        if (isThinking) {
                            item {
                                Text(
                                    "ISAAC IS THINKING...",
                                    color = Gold,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }

                        if (taskRunning) {
                            item {
                                Text(
                                    "TASK IN PROGRESS: ${currentTaskStep + 1}/${taskSteps.size}",
                                    color = Gold,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }

                        if (taskPaused) {
                            item {
                                Text(
                                    "TASK PAUSED — SAY CONTINUE",
                                    color = Gold,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }
                    }
                }

                // SMALL LIVING ROOM PANEL

                Box(
                    modifier = Modifier
                        .weight(0.95f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Black)
                        .border(4.dp, Gold, RoundedCornerShape(16.dp))
                        .clickable {
                            workspace = "LIVING_ROOM"
                        }
                ) {
                    IsaacLivingRoomImage()

                    Text(
                        "MUTEBI ISAAC",
                        color = Gold,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp)
                    )

                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(7.dp)
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.8f))
                            .border(1.dp, Gold, CircleShape)
                            .clickable { toggleRoomVoice() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (voiceEnabled) "🔊" else "🔇",
                            fontSize = 18.sp
                        )
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.75f))
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Your AI Assistant",
                            color = Color.White,
                            fontSize = 11.sp
                        )

                        Spacer(Modifier.height(3.dp))

                        Text(
                            "Tap to Open Living Room",
                            color = Gold,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // HORIZONTAL APP DOCK

            val shortcuts = listOf(
                DockShortcut("settings", "⚙") { openSettings() },
                DockShortcut("camera", "📷") { openCamera() },
                DockShortcut("search", "🔍") {
                    openSearch(input.ifBlank { "ISAAC AI" })
                },
                DockShortcut("whatsapp", "💬") { openWhatsApp() },
                DockShortcut("marketing", "📢") { openMarketing() },
                DockShortcut("tradingview", "📈") { openTradingView() },
                DockShortcut("mt5", "MT5") { openMetaTrader() },
                DockShortcut("chrome", "🌐") { openChrome() },
                DockShortcut("google", "G") { openGoogle() }
            )

            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(shortcuts, key = { it.id }) { shortcut ->
                    ToolBtn(shortcut.icon, shortcut.action)
                }

                items(
                    installedApps,
                    key = { it.componentName.flattenToString() }
                ) { app ->
                    InstalledAppButton(
                        app = app,
                        onClick = { openDiscoveredApp(app) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // MESSAGE INPUT, MICROPHONE AND SEND

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = {
                        Text("Type here...", color = Color.LightGray)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(30.dp))
                        .border(1.dp, Gold, RoundedCornerShape(30.dp)),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Black,
                        unfocusedContainerColor = Black,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = Gold
                    ),
                    singleLine = true
                )

                Spacer(Modifier.width(5.dp))

                Box(
                    modifier = Modifier
                        .size(45.dp)
                        .clip(CircleShape)
                        .border(1.dp, Gold, CircleShape)
                        .background(GoldDark)
                        .clickable {
                            microphonePermissionLauncher.launch(
                                Manifest.permission.RECORD_AUDIO
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("🎙", fontSize = 21.sp)
                }

                Spacer(Modifier.width(5.dp))

                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Gold)
                        .clickable {
                            sendCommand(input)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("➤", color = Black, fontSize = 24.sp)
                }
            }

            Spacer(Modifier.height(10.dp))

            // BOTTOM NAVIGATION

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(35.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Home",
                    color = Gold,
                    modifier = Modifier.clickable {
                        workspace = "HOME"
                    }
                )

                Text(
                    "Chart",
                    color = Gold,
                    modifier = Modifier.clickable {
                        openTradingView()
                    }
                )

                Text(
                    "History",
                    color = Gold,
                    modifier = Modifier.clickable {
                        workspace = "HISTORY"
                    }
                )

                Text(
                    "Settings",
                    color = Gold,
                    modifier = Modifier.clickable {
                        openSettings()
                    }
                )
            }
        }
    }
}

// ---------------------------------------------------------
// INSTALLED APP BUTTON
// ---------------------------------------------------------

@Composable
private fun InstalledAppButton(
    app: InstalledApp,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(43.dp)
            .clip(CircleShape)
            .border(1.3.dp, Gold, CircleShape)
            .background(Black)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier.size(27.dp),
            factory = { ctx ->
                ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageDrawable(app.icon)
                    contentDescription = app.label
                }
            },
            update = {
                it.setImageDrawable(app.icon)
                it.contentDescription = app.label
            }
        )
    }
}

// ---------------------------------------------------------
// DOCK SHORTCUT BUTTON
// ---------------------------------------------------------

@Composable
fun ToolBtn(
    icon: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(43.dp)
            .clip(CircleShape)
            .border(1.3.dp, Gold, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = icon,
            color = Gold,
            fontSize = if (icon == "MT5") 11.sp else 19.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
