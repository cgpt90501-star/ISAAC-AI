package com.mutebi.isaacai

import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.WebView
import android.webkit.WebViewClient

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

import com.google.firebase.Firebase
import com.google.firebase.initialize
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// =====================================================
// COLORS
// =====================================================

private val Gold = Color(0xFFFFD700)
private val Black = Color(0xFF050505)
private val DarkBox = Color(0xFF111111)
private val GoldDark = Color(0xFF332A13)

// =====================================================
// MESSAGE MODEL
// =====================================================

data class Msg(
    val text: String,
    val isMe: Boolean
)

// =====================================================
// ACCESSIBILITY GESTURE HELPERS
// These use your existing IsaacAccessibilityService.
// =====================================================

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

        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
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

        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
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

// =====================================================
// MAIN ACTIVITY
// =====================================================

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initialize Firebase before creating the AI model.
        Firebase.initialize(context = this)

        // Connect the Gemini model immediately when the app opens.
        Firebase.ai(
            backend = GenerativeBackend.googleAI()
        ).generativeModel("gemini-3.8-flash")

        // Debug provider is for debug APKs only.
        // Release builds must use the production App Check provider.
        if (BuildConfig.DEBUG) {
            Firebase.appCheck.installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
        }

        setContent {
            MaterialTheme {
                IsaacApp()
            }
        }
    }
}

// =====================================================
// ISAAC LIVING ROOM IMAGE
// =====================================================

@Composable
fun IsaacLivingRoomImage() {
    Image(
        painter = painterResource(id = R.drawable.isaac_living_room),
        contentDescription = "Mutebi Isaac Living Room",
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize()
    )
}

// =====================================================
// MAIN APPLICATION
// =====================================================

@Composable
fun IsaacApp() {

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // -------------------------------------------------
    // FIREBASE GEMINI MODEL
    // -------------------------------------------------

    val aiModel = remember {
        Firebase.ai(
            backend = GenerativeBackend.googleAI(),
            useLimitedUseAppCheckTokens = false
        ).generativeModel("gemini-3.8-flash")
    }

    // -------------------------------------------------
    // APPLICATION STATE
    // -------------------------------------------------

    var input by remember { mutableStateOf("") }
    var workspace by remember { mutableStateOf("HOME") }
    var workspaceTitle by remember { mutableStateOf("") }
    var workspaceInfo by remember { mutableStateOf("") }
    var workspaceUrl by remember { mutableStateOf("") }

    var isThinking by remember { mutableStateOf(false) }

    val messages = remember {
        mutableStateListOf(
            Msg(
                "Welcome! I am Isaac, your AI assistant created by Mutebi Isaac. How can I help you?",
                false
            )
        )
    }

    val chatState = rememberLazyListState()

    // -------------------------------------------------
    // LONG TASK STATE
    // -------------------------------------------------

    val taskSteps = remember {
        mutableStateListOf<String>()
    }

    var currentTaskStep by remember { mutableIntStateOf(0) }
    var taskRunning by remember { mutableStateOf(false) }
    var taskPaused by remember { mutableStateOf(false) }
    var taskStopRequested by remember { mutableStateOf(false) }
    var taskName by remember { mutableStateOf("") }

    // When a sensitive action is stopped for the user,
    // continue skips that action rather than repeating it.
    var skipCurrentStepOnContinue by remember {
        mutableStateOf(false)
    }

    // -------------------------------------------------
    // AUTO SCROLL CHAT
    // -------------------------------------------------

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

    // -------------------------------------------------
    // MESSAGE HELPERS
    // -------------------------------------------------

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

    // -------------------------------------------------
    // ACCESSIBILITY STATUS
    // -------------------------------------------------

    fun isIsaacControlOn(): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        return enabled.contains(
            "com.mutebi.isaacai/.IsaacAccessibilityService",
            ignoreCase = true
        )
    }

    fun accessibilityService(): IsaacAccessibilityService? {
        if (!isIsaacControlOn()) return null
        return IsaacAccessibilityService.instance
    }

    // -------------------------------------------------
    // OPEN INSTALLED APPLICATIONS
    // -------------------------------------------------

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

                showWorkspace(
                    appName,
                    "$appName has been opened. Return to MUTEBI ISAAC AI to continue."
                )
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

    // -------------------------------------------------
    // CHROME
    // -------------------------------------------------

    fun openChrome(url: String = "https://www.google.com"): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage("com.android.chrome")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            context.startActivity(intent)

            showWorkspace(
                "GOOGLE CHROME",
                "Chrome has been opened. Return to Isaac AI when you want me to continue."
            )
            reply("Opening Google Chrome.")
            true
        } catch (_: Exception) {
            try {
                val browserIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(url)
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

                context.startActivity(browserIntent)
                reply("Chrome was not available. I opened the available browser.")
                true
            } catch (_: Exception) {
                reply("I could not open a browser on this phone.")
                false
            }
        }
    }

    // -------------------------------------------------
    // INTERNAL SETTINGS
    // -------------------------------------------------

    fun openSettings() {
        workspace = "SETTINGS"
        reply("Your MUTEBI ISAAC AI application settings are open.")
    }

    // -------------------------------------------------
    // ACCESSIBILITY SETTINGS
    // -------------------------------------------------

    fun openAccessibilitySettings() {
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)

            reply(
                "Opening Accessibility Settings. Enable ISAAC-AI to give me Eyes and Hands."
            )
        } catch (_: Exception) {
            reply("Could not open Accessibility Settings.")
        }
    }

    // -------------------------------------------------
    // READ PHONE SCREEN
    // -------------------------------------------------

    fun readPhoneScreen(): String {
        val service = accessibilityService()

        if (service == null) {
            val message =
                "My Eyes are OFF. Enable ISAAC-AI Accessibility first."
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

    // -------------------------------------------------
    // CLICK SCREEN TEXT
    // -------------------------------------------------

    fun clickPhoneButton(target: String): Boolean {
        val service = accessibilityService()

        if (service == null) {
            reply("My Hands are OFF. Enable ISAAC-AI Accessibility first.")
            return false
        }

        if (target.isBlank()) {
            reply("Please tell me which button to click.")
            return false
        }

        val success = service.clickByText(target)

        if (success) {
            reply("I sent a click action to: $target")
        } else {
            reply("I could not find or click '$target' on the visible screen.")
        }

        return success
    }

    // -------------------------------------------------
    // PHONE GESTURES
    // -------------------------------------------------

    fun performPhoneGesture(action: String): Boolean {
        val service = accessibilityService()

        if (service == null) {
            reply(
                "Isaac Eyes + Hands are OFF. Enable Accessibility before asking me to control the screen."
            )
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

        if (success) {
            reply("I performed the $action action.")
        } else {
            reply("I could not complete the $action action.")
        }

        return success
    }

    // -------------------------------------------------
    // CAMERA
    // -------------------------------------------------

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
                showWorkspace(
                    "CAMERA",
                    "Camera opened. Return to Isaac AI to continue."
                )
                reply("Opening camera.")
                true
            }
        } catch (_: Exception) {
            reply("Unable to open camera.")
            false
        }
    }

    // -------------------------------------------------
    // INTERNET SEARCH
    // -------------------------------------------------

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

    // -------------------------------------------------
    // APP SHORTCUTS
    // -------------------------------------------------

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
            "Welcome to your marketing workspace.\n\n" +
                "You can request help creating business advertisements, marketing posts and promotional content."
        )
        reply("Your marketing workspace is ready.")
    }

    // -------------------------------------------------
    // CLEAR CHAT
    // -------------------------------------------------

    fun clearChatHistory() {
        messages.clear()
        messages.add(
            Msg(
                "Your conversation has been cleared. How can I help you?",
                false
            )
        )
    }

    // -------------------------------------------------
    // GEMINI AI
    // -------------------------------------------------

    fun askIsaacAI(question: String) {
        if (isThinking) {
            reply("Please wait for my current answer before sending another question.")
            return
        }

        isThinking = true
        workspace = "CHAT"

        coroutineScope.launch {
            try {
                val conversationContext = messages
                    .takeLast(4)
                    .joinToString("\n") { message ->
                        if (message.isMe) {
                            "USER: ${message.text}"
                        } else {
                            "ISAAC: ${message.text}"
                        }
                    }

                val prompt = """
You are MUTEBI ISAAC AI. Creator is Mutebi Isaac. Be friendly, simple English, also understand Luganda. Be short and fast. Never invent prices. Never promise profit.
HISTORY:
$conversationContext
QUESTION:
$question
Answer short and clear.
""".trimIndent()

                val response = aiModel.generateContent(prompt)
                val answer = response.text?.trim()

                if (!answer.isNullOrBlank()) {
                    messages.add(Msg(answer, false))
                } else {
                    reply("I could not generate an answer. Please try again.")
                }
            } catch (e: Exception) {
                reply(
                    "I am having trouble connecting to my AI brain.\n\n" +
                        "Please check your internet connection and Firebase App Check configuration.\n\n" +
                        "Error: ${e.localizedMessage ?: "Unknown error"}"
                )
            } finally {
                isThinking = false
            }
        }
    }

    // -------------------------------------------------
    // SENSITIVE TASK CHECK
    // -------------------------------------------------

    fun isSensitiveTaskStep(step: String): Boolean {
        val lower = step.lowercase()

        val sensitiveWords = listOf(
            "password",
            "passcode",
            "verification code",
            "otp",
            "one time code",
            "two factor",
            "2fa",
            "payment",
            "pay ",
            "purchase",
            "buy ",
            "send money",
            "transfer money",
            "place a trade",
            "open a trade",
            "close a trade",
            "delete account",
            "delete message",
            "post ",
            "publish",
            "send message",
            "send email",
            "submit order",
            "confirm order",
            "withdraw",
            "deposit"
        )

        return sensitiveWords.any { lower.contains(it) }
    }

    // -------------------------------------------------
    // PLAN LONG TASK
    // -------------------------------------------------

    fun runLongTask(task: String) {
        if (taskRunning || isThinking) {
            reply("I am already working on something. Finish or stop the current task first.")
            return
        }

        val cleanTask = task
            .replace(
                Regex(
                    "^(do this task|do these steps|long task|task:)\\s*",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .trim()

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

        reply("I am studying your request and preparing the task steps.")

        coroutineScope.launch {
            try {
                val visibleScreen = if (isIsaacControlOn()) {
                    IsaacAccessibilityService.instance
                        ?.getScreenText()
                        ?: "Screen text is unavailable."
                } else {
                    "Accessibility is not enabled."
                }

                val plannerPrompt = """
                    You are the safe task planner for MUTEBI ISAAC AI.

                    USER TASK:
                    $cleanTask

                    CURRENT PHONE SCREEN:
                    $visibleScreen

                    AVAILABLE ACTIONS:
                    OPEN_APP: app name
                    OPEN_URL: full web address
                    SEARCH_WEB: words to search for
                    CLICK: visible button or text
                    READ_SCREEN
                    SCROLL_DOWN
                    SCROLL_UP
                    SWIPE_LEFT
                    SWIPE_RIGHT
                    BACK
                    LONG_PRESS
                    DRAG: x1,y1,x2,y2
                    WAIT: seconds
                    PAUSE_USER: explanation

                    DRAG COORDINATES:
                    Use percentages from 0.0 to 1.0.
                    Example:
                    DRAG: 0.50,0.70,0.50,0.30

                    RULES:
                    - Make a practical plan for the user's actual task.
                    - Use READ_SCREEN before clicking if the correct target is uncertain.
                    - Do not invent buttons or screen contents.
                    - Do not claim actions have already happened.
                    - Use WAIT only when necessary, maximum 8 seconds.
                    - Use PAUSE_USER for passwords, OTPs, payments, purchases,
                      transfers, trading, deleting important data, posting,
                      or sending messages and emails.
                    - Never enter or store passwords or verification codes.
                    - Never place or close a financial trade.
                    - Do not plan an action that requires unsupported permissions.
                    - Use short, clear action lines.
                    - Return ONLY action lines, without Markdown or an introduction.

                    Each line must start with one of the action names listed above.
                """.trimIndent()

                val response = aiModel.generateContent(plannerPrompt)
                val planText = response.text?.trim().orEmpty()

                val plannedSteps = planText
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .map {
                        it.replace(Regex("^\\d+[.)]\\s*"), "").trim()
                    }
                    .filter { line ->
                        val upper = line.uppercase()

                        upper.startsWith("OPEN_APP:") ||
                            upper.startsWith("OPEN_URL:") ||
                            upper.startsWith("SEARCH_WEB:") ||
                            upper.startsWith("CLICK:") ||
                            upper == "READ_SCREEN" ||
                            upper == "SCROLL_DOWN" ||
                            upper == "SCROLL_UP" ||
                            upper == "SWIPE_LEFT" ||
                            upper == "SWIPE_RIGHT" ||
                            upper == "BACK" ||
                            upper == "LONG_PRESS" ||
                            upper.startsWith("DRAG:") ||
                            upper.startsWith("WAIT:") ||
                            upper.startsWith("PAUSE_USER:")
                    }

                if (plannedSteps.isEmpty()) {
                    reply("I could not create a safe action plan. Please explain the task differently.")
                    return@launch
                }

                taskSteps.clear()
                taskSteps.addAll(plannedSteps)

                currentTaskStep = 0
                taskPaused = false
                taskStopRequested = false

                reply(
                    "TASK PLAN READY: I prepared ${taskSteps.size} steps for: $taskName"
                )
            } catch (e: Exception) {
                reply(
                    "I could not prepare the task because my AI connection failed.\n\n" +
                        (e.localizedMessage ?: "Unknown error")
                )
            } finally {
                isThinking = false
            }

            if (taskSteps.isNotEmpty()) {
                startTaskExecution()
            }
        }
    }

    // -------------------------------------------------
    // EXECUTE ONE TASK ACTION
    // -------------------------------------------------

    suspend fun executeTaskAction(step: String): Boolean {
        val action = step.trim()
        val upper = action.uppercase()

        // A manual user step is never automatically performed.
        if (upper.startsWith("PAUSE_USER:")) {
            taskPaused = true
            reply(
                "I NEED YOUR HELP:\n${action.substringAfter(":").trim()}\n\n" +
                    "When you have finished, say CONTINUE."
            )
            return false
        }

        // Local safety check: do not rely only on Gemini's plan.
        if (isSensitiveTaskStep(action)) {
            taskPaused = true
            skipCurrentStepOnContinue = true

            reply(
                "SAFETY PAUSE:\n" +
                    "This step may involve a sensitive action:\n$action\n\n" +
                    "Please handle it yourself. I will not perform it automatically. " +
                    "After you finish, say CONTINUE."
            )
            return false
        }

        // OPEN APP
        if (upper.startsWith("OPEN_APP:")) {
            val appName = action.substringAfter(":").trim()

            if (appName.contains("chrome", true) ||
                appName.contains("browser", true)
            ) return openChrome()

            if (appName.contains("whatsapp", true)) return openWhatsApp()

            if (appName.contains("metatrader", true) ||
                appName.contains("meta trader", true) ||
                appName.equals("mt5", true)
            ) return openMetaTrader()

            if (appName.contains("camera", true)) return openCamera()

            if (appName.contains("tradingview", true)) {
                openTradingView()
                return true
            }

            if (appName.contains("youtube", true)) {
                return openChrome("https://www.youtube.com")
            }

            if (appName.contains("settings", true)) {
                openSettings()
                return true
            }

            reply("I do not have a direct app-opening connection for '$appName'.")
            return false
        }

        // OPEN URL
        if (upper.startsWith("OPEN_URL:")) {
            val url = action.substringAfter(":").trim()

            if (!url.startsWith("https://", true) &&
                !url.startsWith("http://", true)
            ) {
                reply("That does not look like a valid web address.")
                return false
            }

            return openChrome(url)
        }

        // SEARCH WEB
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

        // CLICK
        if (upper.startsWith("CLICK:")) {
            val target = action.substringAfter(":").trim()

            if (target.isBlank()) {
                reply("The button or link name is missing.")
                return false
            }

            val service = accessibilityService()

            if (service == null) {
                taskPaused = true
                reply("Enable ISAAC Eyes + Hands, then say CONTINUE.")
                return false
            }

            val before = service.getScreenText()
            val clicked = service.clickByText(target)

            if (!clicked) {
                reply("I could not find a clickable item matching '$target'.")
                return false
            }

            reply("I sent a click action for '$target'. Checking the screen.")
            delay(800)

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

        // READ SCREEN
        if (upper == "READ_SCREEN") {
            val service = accessibilityService()

            if (service == null) {
                taskPaused = true
                reply("Enable ISAAC Eyes + Hands, then say CONTINUE.")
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

        // SCROLL, SWIPE, BACK, LONG PRESS
        if (upper in listOf(
                "SCROLL_DOWN",
                "SCROLL_UP",
                "SWIPE_LEFT",
                "SWIPE_RIGHT",
                "BACK",
                "LONG_PRESS"
            )
        ) {
            val service = accessibilityService()

            if (service == null) {
                taskPaused = true
                reply("Enable ISAAC Eyes + Hands, then say CONTINUE.")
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
                delay(300)
                return true
            }

            reply("I could not complete $upper.")
            return false
        }

        // DRAG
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
                reply("Enable ISAAC Eyes + Hands, then say CONTINUE.")
                return false
            }

            val success = service.dragIsaacScreen(
                values[0],
                values[1],
                values[2],
                values[3]
            )

            if (success) {
                reply("I performed the drag gesture.")
                delay(300)
                return true
            }

            reply("I could not perform the drag gesture.")
            return false
        }

        // WAIT
        if (upper.startsWith("WAIT:")) {
            val seconds = action.substringAfter(":")
                .trim()
                .toIntOrNull()
                ?: 2

            val safeSeconds = seconds.coerceIn(1, 8)

            reply("Waiting $safeSeconds seconds.")
            delay(safeSeconds * 1000L)
            return true
        }

        reply("I do not understand this action, so I stopped:\n$action")
        return false
    }

    // -------------------------------------------------
    // RUN TASK PLAN
    // -------------------------------------------------

    fun startTaskExecution() {
        if (taskRunning) return

        if (taskSteps.isEmpty()) {
            reply("There is no saved task. Give me a task first.")
            return
        }

        if (currentTaskStep >= taskSteps.size) {
            reply("This task has already reached the end of its plan.")
            return
        }

        taskPaused = false
        taskStopRequested = false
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
                        "TASK STEP ${currentTaskStep + 1} OF ${taskSteps.size}:\n$step"
                    )

                    val successful = executeTaskAction(step)

                    if (taskStopRequested || taskPaused) break

                    if (!successful) {
                        taskPaused = true
                        reply(
                            "I stopped at step ${currentTaskStep + 1} because I could not verify the action."
                        )
                        break
                    }

                    currentTaskStep++

                    if (currentTaskStep < taskSteps.size) {
                        delay(300)
                    }
                }
            } finally {
                taskRunning = false
            }

            when {
                taskStopRequested -> {
                    reply("The task has been stopped.")
                }

                taskPaused -> {
                    reply("The task is paused. Check the phone, then say CONTINUE.")
                }

                currentTaskStep >= taskSteps.size -> {
                    reply(
                        "I reached the end of the task plan. Please check the phone to confirm the final result."
                    )
                }
            }
        }
    }

    // -------------------------------------------------
    // CONTINUE TASK
    // -------------------------------------------------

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

    // -------------------------------------------------
    // STOP TASK
    // -------------------------------------------------

    fun stopLongTask() {
        taskStopRequested = true
        taskPaused = false

        if (!taskRunning) {
            taskSteps.clear()
            currentTaskStep = 0
            skipCurrentStepOnContinue = false
        }

        reply("Your task has been cancelled.")
    }

    // -------------------------------------------------
    // COMMAND PROCESSING
    // -------------------------------------------------

    fun sendCommand(command: String) {
        val cmd = command.trim()
        if (cmd.isBlank()) return

        val lower = cmd.lowercase()

        if (lower in listOf("stop task", "cancel task", "stop")) {
            messages.add(Msg(cmd, true))
            stopLongTask()
            input = ""
            return
        }

        if (lower in listOf(
                "continue",
                "next",
                "next step",
                "go on",
                "continue task"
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
                lower.contains("eyes and hands") -> openAccessibilitySettings()

            lower.contains("what do you see") ||
                lower.contains("what is on screen") ||
                lower.contains("read the screen") -> readPhoneScreen()

            lower.startsWith("click ") -> {
                clickPhoneButton(cmd.substringAfter("click ").trim())
            }

            lower.contains("scroll down") -> performPhoneGesture("SCROLL_DOWN")
            lower.contains("scroll up") -> performPhoneGesture("SCROLL_UP")
            lower.contains("swipe left") -> performPhoneGesture("SWIPE_LEFT")
            lower.contains("swipe right") -> performPhoneGesture("SWIPE_RIGHT")
            lower.contains("long press") -> performPhoneGesture("LONG_PRESS")
            lower == "back" || lower == "go back" || lower == "press back" ->
                performPhoneGesture("BACK")

            lower.contains("metatrader") ||
                lower.contains("meta trader") ||
                lower == "mt5" ||
                lower.contains("open mt5") -> openMetaTrader()

            lower.contains("whatsapp") -> openWhatsApp()
            lower.contains("camera") -> openCamera()

            lower == "settings" ||
                lower == "setting" ||
                lower.contains("open settings") -> openSettings()

            lower.contains("tradingview") ||
                lower.contains("trading view") ||
                lower == "open chart" ||
                lower == "show chart" -> openTradingView()

            lower.contains("marketing") ||
                lower.contains("advertisement") ||
                lower.contains("create an advert") -> openMarketing()

            lower == "chrome" ||
                lower == "open chrome" ||
                lower == "google chrome" ||
                lower == "open google chrome" -> openChrome()

            lower == "open youtube" ||
                lower == "go to youtube" -> openChrome("https://www.youtube.com")

            lower.startsWith("search for ") ||
                lower.startsWith("search ") ||
                lower.startsWith("google ") -> openSearch(cmd)

            lower == "home" ||
                lower.contains("go home") ||
                lower.contains("open home") -> {
                workspace = "HOME"
                reply("Welcome to your home workspace.")
            }

            lower == "history" ||
                lower.contains("open history") ||
                lower.contains("show history") -> {
                workspace = "HISTORY"
                reply("Your conversation history is displayed.")
            }

            lower == "clear chat" ||
                lower == "clear history" -> clearChatHistory()

            else -> askIsaacAI(cmd)
        }

        input = ""
    }

    // -------------------------------------------------
    // ANDROID BACK NAVIGATION INSIDE ISAAC
    // -------------------------------------------------

    BackHandler(enabled = workspace != "HOME") {
        workspace = "HOME"
    }

    // =================================================
    // MAIN SCREEN LAYOUT
    // =================================================

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        // =============================================
        // 1. MAIN WORKING AREA
        // =============================================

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

                        Spacer(Modifier.height(35.dp))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 35.dp),
                            contentAlignment = Alignment.CenterEnd
                        ) {
                            Text(
                                "You: Hello Isaac",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(GoldDark)
                                    .padding(15.dp)
                            )
                        }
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
                                    color = if (message.isMe) Color.White else Gold,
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
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )

                        Spacer(Modifier.height(10.dp))
                        Text("Name: MUTEBI ISAAC AI", color = Color.White)
                        Spacer(Modifier.height(7.dp))
                        Text("Owner: Mutebi Isaac", color = Color.White)
                        Spacer(Modifier.height(7.dp))
                        Text("Design: Black and Gold", color = Color.White)

                        Spacer(Modifier.height(18.dp))
                        HorizontalDivider(color = GoldDark)
                        Spacer(Modifier.height(15.dp))

                        Text(
                            "Conversation",
                            color = Gold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            "You can clear the messages displayed in your current conversation.",
                            color = Color.White,
                            fontSize = 13.sp
                        )

                        Spacer(Modifier.height(12.dp))

                        Button(
                            onClick = { clearChatHistory() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Gold,
                                contentColor = Black
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("CLEAR CHAT HISTORY", fontWeight = FontWeight.Bold)
                        }

                        Spacer(Modifier.height(18.dp))
                        HorizontalDivider(color = GoldDark)
                        Spacer(Modifier.height(15.dp))

                        Text(
                            "Trading",
                            color = Gold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            "MetaTrader 5 opens the actual trading application installed on your phone.",
                            color = Color.White,
                            fontSize = 13.sp
                        )

                        Spacer(Modifier.height(12.dp))

                        Button(
                            onClick = { openMetaTrader() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Gold,
                                contentColor = Black
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("OPEN METATRADER 5", fontWeight = FontWeight.Bold)
                        }

                        Spacer(Modifier.height(18.dp))
                        HorizontalDivider(color = GoldDark)
                        Spacer(Modifier.height(15.dp))

                        Text(
                            "Firebase App Check",
                            color = Gold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            "Debug builds use the Firebase App Check debug provider. " +
                                "Keep your debug token private and register it in Firebase Console. " +
                                "Release builds must use a production App Check provider.",
                            color = Color.White,
                            fontSize = 13.sp
                        )

                        Spacer(Modifier.height(18.dp))
                        HorizontalDivider(color = GoldDark)
                        Spacer(Modifier.height(15.dp))

                        Text(
                            "AI Model: Gemini 3.8 Flash - FAST + CONNECTED ON OPEN",
                            color = Gold,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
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
                            if (isIsaacControlOn()) {
                                "Accessibility: ENABLED"
                            } else {
                                "Accessibility: DISABLED"
                            },
                            color = if (isIsaacControlOn()) Gold else Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            "Allow Isaac to read visible screen text, tap buttons, " +
                                "scroll, swipe and use Android Back when you request it.",
                            color = Color.White,
                            fontSize = 13.sp
                        )

                        Spacer(Modifier.height(12.dp))

                        Button(
                            onClick = { openAccessibilitySettings() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Gold,
                                contentColor = Black
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                "ENABLE ISAAC EYES + HANDS",
                                fontWeight = FontWeight.Bold
                            )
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
                            onClick = { performPhoneGesture("SCROLL_DOWN") },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GoldDark,
                                contentColor = Gold
                            )
                        ) {
                            Text("TEST SCROLL")
                        }

                        Spacer(Modifier.height(18.dp))

                        Text(
                            "Use the Home button below to return to your main screen.",
                            color = Gold,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // =============================================
        // 2. PERMANENT LOWER PANELS
        // =============================================

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.88f),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            // LEFT: AI CONVERSATION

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
                                        if (message.isMe) GoldDark
                                        else Color(0xFF242424)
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

            // RIGHT: LIVING ROOM

            Box(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Black)
                    .border(4.dp, Gold, RoundedCornerShape(16.dp))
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

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.70f))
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
                        "Living Room",
                        color = Gold,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // =============================================
        // 3. APP SHORTCUTS
        // =============================================

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolBtn("⚙") { openSettings() }
            ToolBtn("📷") { openCamera() }
            ToolBtn("🔍") {
                openSearch(input.ifBlank { "ISAAC AI" })
            }
            ToolBtn("💬") { openWhatsApp() }
            ToolBtn("📢") { openMarketing() }
            ToolBtn("📈") { openTradingView() }
            ToolBtn("MT5") { openMetaTrader() }
        }

        Spacer(Modifier.height(8.dp))

        // =============================================
        // 4. MESSAGE INPUT
        // =============================================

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

            Spacer(Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(Gold)
                    .clickable { sendCommand(input) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "➤",
                    color = Black,
                    fontSize = 24.sp
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // =============================================
        // 5. BOTTOM NAVIGATION
        // =============================================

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

// =====================================================
// SHORTCUT BUTTON
// =====================================================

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
