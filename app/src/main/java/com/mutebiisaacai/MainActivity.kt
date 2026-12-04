package com.mutebi.isaacai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.WebView
import android.webkit.WebViewClient

import androidx.activity.ComponentActivity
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

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// =====================================================
// MUTEBI ISAAC AI COLORS
// =====================================================

private val Gold = Color(0xFFFFD700)
private val Black = Color(0xFF050505)
private val DarkBox = Color(0xFF111111)
private val GoldDark = Color(0xFF332A13)

// =====================================================
// MESSAGE DATA
// =====================================================

data class Msg(
    val text: String,
    val isMe: Boolean
)

// =====================================================
// MAIN ACTIVITY
// =====================================================

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Firebase.initialize(context = this)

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
        painter = painterResource(
            id = R.drawable.isaac_living_room
        ),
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

    // =================================================
    // FIREBASE GEMINI MODEL
    // =================================================

    val aiModel = remember {
        Firebase.ai(
            backend = GenerativeBackend.googleAI(),
            useLimitedUseAppCheckTokens = false
        ).generativeModel("gemini-3.8-flash")
    }

    // =================================================
    // APPLICATION STATE
    // =================================================

    var input by remember {
        mutableStateOf("")
    }

    var workspace by remember {
        mutableStateOf("HOME")
    }

    var workspaceTitle by remember {
        mutableStateOf("")
    }

    var workspaceInfo by remember {
        mutableStateOf("")
    }

    var workspaceUrl by remember {
        mutableStateOf("")
    }

    var isThinking by remember {
        mutableStateOf(false)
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

    // =================================================
    // GENERAL LONG TASK ENGINE
    // =================================================

    val taskSteps = remember {
        mutableStateListOf<String>()
    }

    var currentTaskStep by remember {
        mutableIntStateOf(0)
    }

    var taskRunning by remember {
        mutableStateOf(false)
    }

    var taskPaused by remember {
        mutableStateOf(false)
    }

    var taskStopRequested by remember {
        mutableStateOf(false)
    }

    var taskName by remember {
        mutableStateOf("")
    }

    // =================================================
    // AUTO SCROLL CHAT
    // =================================================

    LaunchedEffect(messages.size, isThinking) {

        val lastIndex = if (isThinking) {
            messages.size
        } else {
            (messages.size - 1).coerceAtLeast(0)
        }

        if (lastIndex >= 0) {
            chatState.animateScrollToItem(lastIndex)
        }
    }

    // =================================================
    // CHAT REPLY
    // =================================================

    fun reply(message: String) {
        messages.add(
            Msg(message, false)
        )
    }

    // =================================================
    // WORKSPACE FUNCTIONS
    // =================================================

    fun showWorkspace(
        title: String,
        description: String
    ) {
        workspace = "INFO"
        workspaceTitle = title
        workspaceInfo = description
    }

    fun openWebsite(
        title: String,
        url: String
    ) {
        workspace = "WEB"
        workspaceTitle = title
        workspaceUrl = url
    }

    // =================================================
    // OPEN INSTALLED ANDROID APPLICATIONS
    // =================================================

    fun openExternalApp(
        packageName: String,
        appName: String
    ): Boolean {

        return try {

            val launchIntent =
                context.packageManager
                    .getLaunchIntentForPackage(packageName)

            if (launchIntent != null) {

                launchIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK
                )

                context.startActivity(launchIntent)

                showWorkspace(
                    appName,
                    "$appName has been opened. Return to MUTEBI ISAAC AI to continue."
                )

                reply("Opening $appName.")

                true

            } else {

                showWorkspace(
                    appName,
                    "$appName could not be found on this phone. Please install it first."
                )

                reply(
                    "$appName is not installed or cannot be opened."
                )

                false
            }

        } catch (e: Exception) {

            reply(
                "There was a problem opening $appName: ${e.localizedMessage ?: "Unknown error"}"
            )

            false
        }
    }

    // =================================================
    // OPEN CHROME
    // =================================================

    fun openChrome(
        url: String = "https://www.google.com"
    ): Boolean {

        return try {

            val chromeIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse(url)
            ).apply {
                setPackage("com.android.chrome")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            context.startActivity(chromeIntent)

            showWorkspace(
                "GOOGLE CHROME",
                "Chrome has been opened. Return to Isaac AI when you want me to continue."
            )

            reply("Opening Google Chrome.")

            true

        } catch (e: Exception) {

            try {

                val browserIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(url)
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

                context.startActivity(browserIntent)

                reply(
                    "Chrome was not available. I opened the available browser instead."
                )

                true

            } catch (secondError: Exception) {

                reply(
                    "I could not open a browser on this phone."
                )

                false
            }
        }
    }

    // =================================================
    // OPEN ISAAC'S INTERNAL SETTINGS
    // =================================================

    fun openSettings() {

        workspace = "SETTINGS"

        reply(
            "Your MUTEBI ISAAC AI application settings are open."
        )
    }

    // =================================================
    // ACCESSIBILITY SETTINGS
    // =================================================

    fun openAccessibilitySettings() {

        try {

            val intent = Intent(
                Settings.ACTION_ACCESSIBILITY_SETTINGS
            )

            intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
            )

            context.startActivity(intent)

            reply(
                "Opening Accessibility Settings. Turn ON ISAAC-AI to give me Eyes and Hands."
            )

        } catch (e: Exception) {

            reply(
                "Could not open Accessibility Settings."
            )
        }
    }

    // =================================================
    // CHECK ISAAC ACCESSIBILITY STATUS
    // =================================================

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

    // =================================================
    // READ PHONE SCREEN
    // =================================================

    fun readPhoneScreen(): String {

        if (!isIsaacControlOn()) {

            return "My Eyes are OFF. Open Settings and enable ISAAC-AI Accessibility first."
        }

        val screenText =
            IsaacAccessibilityService.instance
                ?.getScreenText()
                ?: "I cannot see the screen right now."

        reply(
            "WHAT I CAN SEE:\n$screenText"
        )

        return screenText
    }

    // =================================================
    // CLICK PHONE SCREEN BUTTONS
    // =================================================

    fun clickPhoneButton(target: String): Boolean {

        if (!isIsaacControlOn()) {

            reply(
                "My Hands are OFF. Enable ISAAC-AI Accessibility first."
            )

            return false
        }

        if (target.isBlank()) {

            reply(
                "Please tell me which button to click."
            )

            return false
        }

        val ok =
            IsaacAccessibilityService.instance
                ?.clickByText(target)
                ?: false

        if (ok) {

            reply(
                "I sent a click action to: $target"
            )

        } else {

            reply(
                "I could not find or click '$target' on the visible screen."
            )
        }

        return ok
    }

    // =================================================
    // CAMERA
    // =================================================

    fun openCamera(): Boolean {

        return try {

            val intent =
                Intent(MediaStore.ACTION_IMAGE_CAPTURE)

            if (
                intent.resolveActivity(
                    context.packageManager
                ) != null
            ) {

                context.startActivity(
                    Intent.createChooser(
                        intent,
                        "Open Camera"
                    )
                )

                showWorkspace(
                    "CAMERA",
                    "Camera opened. Return to Isaac AI to continue."
                )

                reply("Opening camera.")

                true

            } else {

                reply(
                    "No camera application is available."
                )

                false
            }

        } catch (e: Exception) {

            reply("Unable to open camera.")

            false
        }
    }

    // =================================================
    // INTERNET SEARCH
    // =================================================

    fun openSearch(query: String) {

        val search = query
            .replace("search for", "", ignoreCase = true)
            .replace("search", "", ignoreCase = true)
            .replace("google", "", ignoreCase = true)
            .trim()
            .ifBlank {
                "ISAAC AI"
            }

        openWebsite(
            "INTERNET SEARCH",
            "https://www.google.com/search?q=${Uri.encode(search)}"
        )

        reply(
            "Searching the internet for: $search"
        )
    }

    // =================================================
    // WHATSAPP
    // =================================================

    fun openWhatsApp(): Boolean {

        return openExternalApp(
            "com.whatsapp",
            "WHATSAPP"
        )
    }

    // =================================================
    // METATRADER 5
    // =================================================

    fun openMetaTrader(): Boolean {

        return openExternalApp(
            "net.metaquotes.metatrader5",
            "METATRADER 5"
        )
    }

    // =================================================
    // TRADINGVIEW
    // =================================================

    fun openTradingView() {

        openWebsite(
            "TRADING CHARTS",
            "https://www.tradingview.com/chart/"
        )

        reply("Opening TradingView charts.")
    }

    // =================================================
    // MARKETING
    // =================================================

    fun openMarketing() {

        showWorkspace(
            "MARKETING WORKSPACE",
            "Welcome to your marketing workspace.\n\n" +
                "You can request help creating business advertisements, marketing posts and promotional content."
        )

        reply("Your marketing workspace is ready.")
    }

    // =================================================
    // CLEAR CHAT HISTORY
    // =================================================

    fun clearChatHistory() {

        messages.clear()

        messages.add(
            Msg(
                "Your conversation has been cleared. How can I help you?",
                false
            )
        )
    }

    // =================================================
    // FIREBASE GEMINI AI INTELLIGENCE
    // =================================================

    fun askIsaacAI(question: String) {

        if (isThinking) {

            reply(
                "Please wait for my current answer before sending another question."
            )

            return
        }

        isThinking = true
        workspace = "CHAT"

        coroutineScope.launch {

            try {

                val conversationContext =
                    messages
                        .takeLast(12)
                        .joinToString("\n") { message ->

                            if (message.isMe) {
                                "USER: ${message.text}"
                            } else {
                                "ISAAC: ${message.text}"
                            }
                        }

                val prompt = """
                    You are MUTEBI ISAAC AI.

                    Your name is Isaac.
                    Your creator and owner is Mutebi Isaac.
                    You are a friendly, intelligent personal assistant.

                    Your home is called THE HOUSE.

                    PERSONALITY:
                    - Be friendly and respectful.
                    - Be intelligent and helpful.
                    - Speak in simple English.
                    - Understand and respond in Luganda.
                    - Explain difficult things in easy words.
                    - Be honest when you do not know something.
                    - Never invent facts.
                    - Never pretend to perform actions you have not performed.

                    YOUR ABILITIES:
                    - Answer general questions.
                    - Help with education and learning.
                    - Help with business and marketing.
                    - Explain technology and programming.
                    - Help with Android applications.
                    - Explain forex trading concepts.
                    - Help the user understand EUR/USD.
                    - Help with MetaTrader 5.
                    - Assist with writing and calculations.

                    TRADING RULES:
                    - Never invent live forex prices.
                    - You cannot automatically see the user's MT5 chart.
                    - Ask for a screenshot or market information when necessary.
                    - Explain risks and uncertainty.
                    - Never promise guaranteed profits.
                    - Never claim to have placed a trade.

                    CONVERSATION HISTORY:
                    $conversationContext

                    CURRENT USER QUESTION:
                    $question

                    Respond naturally as Isaac.
                    Give a clear and useful answer.
                    Use simple English.
                """.trimIndent()

                val response =
                    aiModel.generateContent(prompt)

                val answer =
                    response.text?.trim()

                if (!answer.isNullOrBlank()) {

                    messages.add(
                        Msg(answer, false)
                    )

                } else {

                    reply(
                        "I could not generate an answer. Please try again."
                    )
                }

            } catch (e: Exception) {

                reply(
                    "I am having trouble connecting to my AI brain.\n\n" +
                        "Please check your internet connection.\n\n" +
                        "Error: ${e.localizedMessage ?: "Unknown error"}"
                )

            } finally {

                isThinking = false
            }
        }
    }

    // =================================================
    // LONG TASK: CHECK FOR SENSITIVE ACTIONS
    // =================================================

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

        return sensitiveWords.any {
            lower.contains(it)
        }
    }

    // =================================================
    // LONG TASK: PLAN TASK USING GEMINI
    // =================================================

    fun runLongTask(task: String) {

        if (taskRunning || isThinking) {

            reply(
                "I am already working on something. Finish or stop the current task first."
            )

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

            reply(
                "Please describe the task you want me to perform."
            )

            return
        }

        taskName = cleanTask
        taskSteps.clear()
        currentTaskStep = 0
        taskPaused = false
        taskStopRequested = false

        isThinking = true

        reply(
            "I am studying your request and preparing the task steps."
        )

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
                    You are the task planner for MUTEBI ISAAC AI on an Android phone.

                    The user can give ANY kind of multi-step task, not only TikTok tasks.
                    Understand the actual goal and make a practical plan for it.

                    USER TASK:
                    $cleanTask

                    CURRENT PHONE SCREEN:
                    $visibleScreen

                    AVAILABLE ACTIONS:
                    1. OPEN_APP: app name
                       Examples: Chrome, WhatsApp, Camera, MetaTrader 5.

                    2. OPEN_URL: full web address
                       Example: https://www.example.com

                    3. SEARCH_WEB: words to search for in a browser.

                    4. CLICK: visible button, link, tab, menu item or label.

                    5. READ_SCREEN
                       Read the current visible screen.

                    6. WAIT: number of seconds
                       Use only when a page needs time to load. Maximum 8 seconds.

                    7. PAUSE_USER: explain what the user must do manually.

                    IMPORTANT RULES:
                    - Create steps for the user's actual request.
                    - Do not assume the task is about TikTok.
                    - Use the current screen when it helps.
                    - Use short, clear action descriptions.
                    - Do not invent app names, buttons or screen contents.
                    - Do not claim an action has already happened.
                    - Do not create a CLICK action for something not yet visible.
                    - Use READ_SCREEN before clicking when the correct target is uncertain.
                    - Use PAUSE_USER for passwords, login credentials, OTP codes, payments, purchases, money transfers, trading, deleting important data, posting, or sending messages/emails.
                    - Never ask the AI to enter or store passwords or verification codes.
                    - Never plan to place or close a financial trade.
                    - If a required action is not supported, use PAUSE_USER and explain the limitation.
                    - Do not make up a successful result.

                    OUTPUT FORMAT:
                    Return ONLY action lines.
                    Use one action per line.
                    Do not use Markdown code fences.
                    Do not write an introduction or conclusion.

                    Examples:
                    OPEN_APP: Chrome
                    SEARCH_WEB: TikTok
                    WAIT: 3
                    READ_SCREEN
                    CLICK: TikTok
                    WAIT: 3
                    READ_SCREEN
                    PAUSE_USER: Please log in yourself. Do not share your password with me.

                    Every action must start with one of:
                    OPEN_APP:
                    OPEN_URL:
                    SEARCH_WEB:
                    CLICK:
                    READ_SCREEN
                    WAIT:
                    PAUSE_USER:
                """.trimIndent()

                val response =
                    aiModel.generateContent(plannerPrompt)

                val planText =
                    response.text?.trim().orEmpty()

                val plannedSteps = planText
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .map {
                        it.replace(
                            Regex("^\\d+[.)]\\s*"),
                            ""
                        ).trim()
                    }
                    .filter { line ->

                        val upper = line.uppercase()

                        upper.startsWith("OPEN_APP:") ||
                        upper.startsWith("OPEN_URL:") ||
                        upper.startsWith("SEARCH_WEB:") ||
                        upper.startsWith("CLICK:") ||
                        upper == "READ_SCREEN" ||
                        upper.startsWith("WAIT:") ||
                        upper.startsWith("PAUSE_USER:")
                    }

                if (plannedSteps.isEmpty()) {

                    reply(
                        "I could not create a safe action plan for this request. Please explain the task in a different way."
                    )

                    return@launch
                }

                taskSteps.clear()
                taskSteps.addAll(plannedSteps)

                currentTaskStep = 0
                taskPaused = false
                taskStopRequested = false

                reply(
                    "TASK PLAN READY: I prepared ${taskSteps.size} steps for your request. I will work through them and check the screen after actions."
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

    // =================================================
    // LONG TASK: EXECUTE ONE ACTION
    // =================================================

    suspend fun executeTaskAction(step: String): Boolean {

        val action = step.trim()
        val upper = action.uppercase()

        // ---------------------------------------------
        // PAUSE FOR USER
        // ---------------------------------------------

        if (upper.startsWith("PAUSE_USER:")) {

            val instruction =
                action.substringAfter(":").trim()

            taskPaused = true

            reply(
                "I NEED YOUR HELP:\n$instruction\n\nWhen you have finished, say CONTINUE."
            )

            return false
        }

        // ---------------------------------------------
        // OPEN AN APPLICATION
        // ---------------------------------------------

        if (upper.startsWith("OPEN_APP:")) {

            val appName =
                action.substringAfter(":").trim()

            if (appName.isBlank()) {
                reply("The app name is missing.")
                return false
            }

            if (
                appName.contains("chrome", true) ||
                appName.contains("browser", true)
            ) {
                return openChrome()
            }

            if (appName.contains("whatsapp", true)) {
                return openWhatsApp()
            }

            if (
                appName.contains("metatrader", true) ||
                appName.contains("meta trader", true) ||
                appName.equals("mt5", true)
            ) {
                return openMetaTrader()
            }

            if (appName.contains("camera", true)) {
                return openCamera()
            }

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

            reply(
                "I do not yet have a direct app-opening connection for '$appName'. I will not pretend that I opened it."
            )

            return false
        }

        // ---------------------------------------------
        // OPEN A WEBSITE
        // ---------------------------------------------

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

        // ---------------------------------------------
        // SEARCH THE WEB
        // ---------------------------------------------

        if (upper.startsWith("SEARCH_WEB:")) {

            val query =
                action.substringAfter(":").trim()

            if (query.isBlank()) {
                reply("The search words are missing.")
                return false
            }

            return openChrome(
                "https://www.google.com/search?q=${Uri.encode(query)}"
            )
        }

        // ---------------------------------------------
        // CLICK A SCREEN ITEM
        // ---------------------------------------------

        if (upper.startsWith("CLICK:")) {

            val target =
                action.substringAfter(":").trim()

            if (target.isBlank()) {
                reply("The button or link name is missing.")
                return false
            }

            if (!isIsaacControlOn()) {

                taskPaused = true

                reply(
                    "I need Accessibility enabled before I can click phone-screen items. Enable ISAAC Eyes + Hands, then say CONTINUE."
                )

                return false
            }

            val before =
                IsaacAccessibilityService.instance
                    ?.getScreenText()
                    .orEmpty()

            val clicked =
                IsaacAccessibilityService.instance
                    ?.clickByText(target)
                    ?: false

            if (!clicked) {

                reply(
                    "I could not find a clickable screen item matching '$target'. I have stopped so I do not click the wrong thing."
                )

                return false
            }

            reply(
                "I sent a click action for '$target'. I am checking the screen now."
            )

            delay(1800)

            val after =
                IsaacAccessibilityService.instance
                    ?.getScreenText()
                    .orEmpty()

            if (after.isBlank()) {

                reply(
                    "The click was sent, but I cannot read the new screen to verify the result."
                )

                return false
            }

            if (before == after) {

                reply(
                    "The click action was sent, but the screen did not visibly change. I cannot confirm that the requested action succeeded."
                )

                return false
            }

            reply(
                "The screen changed after the click. I will continue with the next planned step."
            )

            return true
        }

        // ---------------------------------------------
        // READ THE CURRENT SCREEN
        // ---------------------------------------------

        if (upper == "READ_SCREEN") {

            if (!isIsaacControlOn()) {

                taskPaused = true

                reply(
                    "I cannot read the phone screen because Accessibility is OFF. Enable ISAAC Eyes + Hands, then say CONTINUE."
                )

                return false
            }

            val screenText =
                IsaacAccessibilityService.instance
                    ?.getScreenText()
                    .orEmpty()

            if (screenText.isBlank()) {

                reply(
                    "I cannot read any visible text on the current screen."
                )

                return false
            }

            reply(
                "CURRENT SCREEN:\n$screenText"
            )

            return true
        }

        // ---------------------------------------------
        // WAIT
        // ---------------------------------------------

        if (upper.startsWith("WAIT:")) {

            val seconds =
                action.substringAfter(":")
                    .trim()
                    .toIntOrNull()
                    ?: 2

            val safeSeconds =
                seconds.coerceIn(1, 8)

            reply(
                "Waiting $safeSeconds seconds for the screen to load."
            )

            delay(safeSeconds * 1000L)

            return true
        }

        reply(
            "I do not understand this action, so I stopped instead of guessing:\n$action"
        )

        return false
    }

    // =================================================
    // LONG TASK: RUN THE PLAN
    // =================================================

    fun startTaskExecution() {

        if (taskRunning) return

        if (taskSteps.isEmpty()) {

            reply(
                "There is no saved task. Give me a task first."
            )

            return
        }

        if (currentTaskStep >= taskSteps.size) {

            reply(
                "This task has already reached the end of its plan."
            )

            return
        }

        taskPaused = false
        taskStopRequested = false
        taskRunning = true

        coroutineScope.launch {

            while (
                currentTaskStep < taskSteps.size &&
                !taskStopRequested &&
                !taskPaused
            ) {

                val step =
                    taskSteps[currentTaskStep]

                reply(
                    "TASK STEP ${currentTaskStep + 1} OF ${taskSteps.size}:\n$step"
                )

                val successful =
                    executeTaskAction(step)

                if (taskStopRequested || taskPaused) {
                    break
                }

                if (!successful) {

                    taskPaused = true

                    reply(
                        "I stopped at step ${currentTaskStep + 1} because I could not verify that the action worked. You can check the phone and then say CONTINUE, or say STOP TASK."
                    )

                    break
                }

                currentTaskStep++

                if (
                    currentTaskStep < taskSteps.size &&
                    !taskStopRequested &&
                    !taskPaused
                ) {
                    delay(900)
                }
            }

            taskRunning = false

            if (taskStopRequested) {

                reply("The task has been stopped.")

            } else if (taskPaused) {

                reply(
                    "The task is paused. Complete the requested action or check the phone, then say CONTINUE."
                )

            } else if (currentTaskStep >= taskSteps.size) {

                reply(
                    "I have reached the end of the task plan. Please check the phone to confirm the final result."
                )
            }
        }
    }

    // =================================================
    // LONG TASK: CONTINUE
    // =================================================

    fun continueLongTask() {

        if (taskRunning) {

            reply(
                "I am already working through the task."
            )

            return
        }

        if (taskSteps.isEmpty()) {

            reply(
                "There is no saved task. Give me a task first."
            )

            return
        }

        if (currentTaskStep >= taskSteps.size) {

            reply(
                "There are no remaining steps in this task."
            )

            return
        }

        taskPaused = false
        taskStopRequested = false

        reply(
            "Continuing your task from step ${currentTaskStep + 1}."
        )

        startTaskExecution()
    }

    // =================================================
    // LONG TASK: STOP
    // =================================================

    fun stopLongTask() {

        taskStopRequested = true
        taskPaused = false
        taskRunning = false

        taskSteps.clear()
        currentTaskStep = 0

        reply(
            "Your task has been cancelled."
        )
    }

    // =================================================
    // COMMAND PROCESSING
    // =================================================

    fun sendCommand(command: String) {

        val cmd = command.trim()

        if (cmd.isBlank()) return

        val lower = cmd.lowercase()

        // Stop must remain available while a task is running.

        if (
            lower == "stop task" ||
            lower == "cancel task" ||
            lower == "stop"
        ) {

            messages.add(
                Msg(cmd, true)
            )

            stopLongTask()
            input = ""

            return
        }

        // Continue must be available after a task pauses.

        if (
            lower == "continue" ||
            lower == "next" ||
            lower == "next step" ||
            lower == "go on" ||
            lower == "continue task"
        ) {

            messages.add(
                Msg(cmd, true)
            )

            continueLongTask()
            input = ""

            return
        }

        if (taskRunning) {

            reply(
                "I am currently working on your task. Say STOP TASK if you want me to stop."
            )

            input = ""

            return
        }

        if (isThinking) {

            reply(
                "Please wait until I finish my current AI operation."
            )

            input = ""

            return
        }

        messages.add(
            Msg(cmd, true)
        )

        // =================================================
        // DETECT GENERAL MULTI-STEP TASKS
        // =================================================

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

            // -----------------------------------------
            // GENERAL LONG TASK MODE
            // -----------------------------------------

            isLongTask -> {

                runLongTask(cmd)
            }

            // -----------------------------------------
            // ACCESSIBILITY COMMANDS
            // -----------------------------------------

            lower.contains("enable control") ||
            lower.contains("give you control") ||
            lower.contains("eyes and hands") -> {

                openAccessibilitySettings()
            }

            lower.contains("what do you see") ||
            lower.contains("what is on screen") ||
            lower.contains("read the screen") -> {

                readPhoneScreen()
            }

            lower.startsWith("click ") -> {

                val target = cmd
                    .substringAfter("click ", "")
                    .trim()

                clickPhoneButton(target)
            }

            // -----------------------------------------
            // METATRADER 5
            // -----------------------------------------

            lower.contains("metatrader") ||
            lower.contains("meta trader") ||
            lower == "mt5" ||
            lower.contains("open mt5") -> {

                openMetaTrader()
            }

            // -----------------------------------------
            // WHATSAPP
            // -----------------------------------------

            lower.contains("whatsapp") -> {

                openWhatsApp()
            }

            // -----------------------------------------
            // CAMERA
            // -----------------------------------------

            lower.contains("camera") -> {

                openCamera()
            }

            // -----------------------------------------
            // SETTINGS
            // -----------------------------------------

            lower == "settings" ||
            lower == "setting" ||
            lower.contains("open settings") -> {

                openSettings()
            }

            // -----------------------------------------
            // TRADINGVIEW
            // -----------------------------------------

            lower.contains("tradingview") ||
            lower.contains("trading view") ||
            lower == "open chart" ||
            lower == "show chart" -> {

                openTradingView()
            }

            // -----------------------------------------
            // MARKETING
            // -----------------------------------------

            lower.contains("marketing") ||
            lower.contains("advertisement") ||
            lower.contains("create an advert") -> {

                openMarketing()
            }

            // -----------------------------------------
            // CHROME
            // -----------------------------------------

            lower == "chrome" ||
            lower == "open chrome" ||
            lower == "google chrome" ||
            lower == "open google chrome" -> {

                openChrome()
            }

            // -----------------------------------------
            // YOUTUBE
            // -----------------------------------------

            lower == "open youtube" ||
            lower == "go to youtube" -> {

                openChrome("https://www.youtube.com")
            }

            // -----------------------------------------
            // INTERNET SEARCH
            // -----------------------------------------

            lower.startsWith("search for ") ||
            lower.startsWith("search ") ||
            lower.startsWith("google ") -> {

                openSearch(cmd)
            }

            // -----------------------------------------
            // HOME
            // -----------------------------------------

            lower == "home" ||
            lower.contains("go home") ||
            lower.contains("open home") -> {

                workspace = "HOME"

                reply(
                    "Welcome to your home workspace."
                )
            }

            // -----------------------------------------
            // HISTORY
            // -----------------------------------------

            lower == "history" ||
            lower.contains("open history") ||
            lower.contains("show history") -> {

                workspace = "HISTORY"

                reply(
                    "Your conversation history is displayed."
                )
            }

            // -----------------------------------------
            // CLEAR CHAT
            // -----------------------------------------

            lower == "clear chat" ||
            lower == "clear history" -> {

                clearChatHistory()
            }

            // -----------------------------------------
            // GEMINI AI
            // -----------------------------------------

            else -> {

                askIsaacAI(cmd)
            }
        }

        input = ""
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
                .border(
                    1.dp,
                    Gold,
                    RoundedCornerShape(16.dp)
                )
                .padding(10.dp)
        ) {

            when (workspace) {

                // =====================================
                // HOME WORKSPACE
                // =====================================

                "HOME" -> {

                    Column(
                        modifier = Modifier.fillMaxSize(),

                        horizontalAlignment =
                            Alignment.CenterHorizontally,

                        verticalArrangement =
                            Arrangement.Center
                    ) {

                        Text(
                            "🎙",
                            fontSize = 45.sp
                        )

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
                                .border(
                                    1.dp,
                                    Gold,
                                    CircleShape
                                ),

                            contentAlignment = Alignment.Center
                        ) {

                            Text(
                                "✧",
                                color = Gold,
                                fontSize = 45.sp
                            )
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
                                    .clip(
                                        RoundedCornerShape(16.dp)
                                    )
                                    .background(GoldDark)
                                    .padding(15.dp)
                            )
                        }
                    }
                }

                // =====================================
                // WEBSITE WORKSPACE
                // =====================================

                "WEB" -> {

                    Column(
                        Modifier.fillMaxSize()
                    ) {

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
                                    .clip(
                                        RoundedCornerShape(10.dp)
                                    ),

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

                // =====================================
                // INFORMATION WORKSPACE
                // =====================================

                "INFO" -> {

                    Column(
                        Modifier
                            .fillMaxSize()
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

                // =====================================
                // CHAT WORKSPACE
                // =====================================

                "CHAT" -> {

                    Column(
                        Modifier.fillMaxSize(),

                        verticalArrangement =
                            Arrangement.Center,

                        horizontalAlignment =
                            Alignment.CenterHorizontally
                    ) {

                        Text(
                            "MUTEBI ISAAC AI",
                            color = Gold,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.height(10.dp))

                        Text(
                            if (isThinking)
                                "ISAAC IS THINKING..."
                            else
                                "Your AI conversation is active.",

                            color = Color.White,
                            fontSize = 14.sp
                        )
                    }
                }

                // =====================================
                // HISTORY WORKSPACE
                // =====================================

                "HISTORY" -> {

                    Column(
                        Modifier.fillMaxSize()
                    ) {

                        Text(
                            "CONVERSATION HISTORY",
                            color = Gold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )

                        Spacer(Modifier.height(8.dp))

                        LazyColumn(
                            Modifier.fillMaxSize()
                        ) {

                            items(messages) { message ->

                                Text(
                                    (
                                        if (message.isMe)
                                            "YOU: "
                                        else
                                            "ISAAC: "
                                    ) + message.text,

                                    color = if (message.isMe)
                                        Color.White
                                    else
                                        Gold,

                                    modifier = Modifier.padding(6.dp)
                                )
                            }
                        }
                    }
                }

                // =====================================
                // INTERNAL APP SETTINGS
                // =====================================

                "SETTINGS" -> {

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(
                                rememberScrollState()
                            )
                            .padding(12.dp),

                        horizontalAlignment =
                            Alignment.Start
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

                        HorizontalDivider(
                            color = GoldDark
                        )

                        Spacer(Modifier.height(15.dp))

                        Text(
                            "Application",
                            color = Gold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )

                        Spacer(Modifier.height(10.dp))

                        Text(
                            "Name: MUTEBI ISAAC AI",
                            color = Color.White,
                            fontSize = 14.sp
                        )

                        Spacer(Modifier.height(7.dp))

                        Text(
                            "Owner: Mutebi Isaac",
                            color = Color.White,
                            fontSize = 14.sp
                        )

                        Spacer(Modifier.height(7.dp))

                        Text(
                            "Design: Black and Gold",
                            color = Color.White,
                            fontSize = 14.sp
                        )

                        Spacer(Modifier.height(18.dp))

                        HorizontalDivider(
                            color = GoldDark
                        )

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
                            onClick = {
                                clearChatHistory()
                            },

                            colors = ButtonDefaults.buttonColors(
                                containerColor = Gold,
                                contentColor = Black
                            ),

                            shape = RoundedCornerShape(10.dp)
                        ) {

                            Text(
                                "CLEAR CHAT HISTORY",
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(Modifier.height(18.dp))

                        HorizontalDivider(
                            color = GoldDark
                        )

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
                            onClick = {
                                openMetaTrader()
                            },

                            colors = ButtonDefaults.buttonColors(
                                containerColor = Gold,
                                contentColor = Black
                            ),

                            shape = RoundedCornerShape(10.dp)
                        ) {

                            Text(
                                "OPEN METATRADER 5",
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(Modifier.height(18.dp))

                        HorizontalDivider(
                            color = GoldDark
                        )

                        Spacer(Modifier.height(15.dp))

                        Text(
                            "Firebase App Check",
                            color = Gold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            "To fix UNREGISTERED:\n\n" +
                                "Go to Firebase Console > App Check > Manage debug tokens. " +
                                "Add your Debug Secret from Logcat.\n\n" +
                                "If you cannot register the Debug Secret yet, temporarily " +
                                "turn OFF App Check enforcement for the Gemini API service " +
                                "your app uses while testing.\n\n" +
                                "Important: The Debug Secret is different from an App Check JWT. " +
                                "Do not register an ordinary JWT as a debug token.",

                            color = Color.White,
                            fontSize = 13.sp
                        )

                        Spacer(Modifier.height(18.dp))

                        HorizontalDivider(
                            color = GoldDark
                        )

                        Spacer(Modifier.height(15.dp))

                        Text(
                            "AI Model: Gemini 3.8 Flash",
                            color = Gold,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.height(18.dp))

                        HorizontalDivider(
                            color = GoldDark
                        )

                        Spacer(Modifier.height(15.dp))

                        Text(
                            "ISAAC EYES + HANDS",
                            color = Gold,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            if (isIsaacControlOn())
                                "Accessibility: ENABLED"
                            else
                                "Accessibility: DISABLED",

                            color = if (isIsaacControlOn())
                                Gold
                            else
                                Color.White,

                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            "Allow Isaac to read visible screen text and tap buttons when you request it.",

                            color = Color.White,
                            fontSize = 13.sp
                        )

                        Spacer(Modifier.height(12.dp))

                        Button(
                            onClick = {
                                openAccessibilitySettings()
                            },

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
                            onClick = {
                                readPhoneScreen()
                            },

                            colors = ButtonDefaults.buttonColors(
                                containerColor = GoldDark,
                                contentColor = Gold
                            )
                        ) {

                            Text("TEST ISAAC EYES")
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

            horizontalArrangement =
                Arrangement.spacedBy(8.dp)
        ) {

            // =========================================
            // LEFT: AI CONVERSATION
            // =========================================

            Column(
                modifier = Modifier
                    .weight(1.25f)
                    .fillMaxHeight()
                    .clip(
                        RoundedCornerShape(18.dp)
                    )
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

                    verticalArrangement =
                        Arrangement.spacedBy(5.dp)
                ) {

                    items(messages) { message ->

                        Row(
                            modifier = Modifier.fillMaxWidth(),

                            horizontalArrangement = if (message.isMe)
                                Arrangement.End
                            else
                                Arrangement.Start
                        ) {

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.94f)
                                    .clip(
                                        RoundedCornerShape(12.dp)
                                    )
                                    .background(
                                        if (message.isMe)
                                            GoldDark
                                        else
                                            Color(0xFF242424)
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
                                        if (message.isMe)
                                            "YOU"
                                        else
                                            "ISAAC",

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

            // =========================================
            // RIGHT: LIVING ROOM IMAGE
            // =========================================

            Box(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
                    .clip(
                        RoundedCornerShape(16.dp)
                    )
                    .background(Black)
                    .border(
                        4.dp,
                        Gold,
                        RoundedCornerShape(16.dp)
                    )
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
                        .background(
                            Color.Black.copy(alpha = 0.70f)
                        )
                        .padding(8.dp),

                    horizontalAlignment =
                        Alignment.CenterHorizontally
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

            horizontalArrangement =
                Arrangement.SpaceBetween,

            verticalAlignment =
                Alignment.CenterVertically
        ) {

            ToolBtn("⚙") {
                openSettings()
            }

            ToolBtn("📷") {
                openCamera()
            }

            ToolBtn("🔍") {
                openSearch(
                    input.ifBlank {
                        "ISAAC AI"
                    }
                )
            }

            ToolBtn("💬") {
                openWhatsApp()
            }

            ToolBtn("📢") {
                openMarketing()
            }

            ToolBtn("📈") {
                openTradingView()
            }

            ToolBtn("MT5") {
                openMetaTrader()
            }
        }

        Spacer(Modifier.height(8.dp))

        // =============================================
        // 4. MESSAGE INPUT AND SEND BUTTON
        // =============================================

        Row(
            modifier = Modifier.fillMaxWidth(),

            verticalAlignment =
                Alignment.CenterVertically
        ) {

            TextField(
                value = input,

                onValueChange = {
                    input = it
                },

                placeholder = {

                    Text(
                        "Type here...",
                        color = Color.LightGray
                    )
                },

                modifier = Modifier
                    .weight(1f)
                    .clip(
                        RoundedCornerShape(30.dp)
                    )
                    .border(
                        1.dp,
                        Gold,
                        RoundedCornerShape(30.dp)
                    ),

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
                    .clickable {
                        sendCommand(input)
                    },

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

            horizontalArrangement =
                Arrangement.SpaceAround,

            verticalAlignment =
                Alignment.CenterVertically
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
// SHORTCUT BUTTON COMPONENT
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
            .border(
                1.3.dp,
                Gold,
                CircleShape
            )
            .clickable {
                onClick()
            },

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
