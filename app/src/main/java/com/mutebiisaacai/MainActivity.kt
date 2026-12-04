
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

// FIREBASE IMPORTS
import com.google.firebase.Firebase
import com.google.firebase.initialize
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend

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

    // FIREBASE GEMINI MODEL

    val aiModel = remember {
        Firebase.ai(
            backend = GenerativeBackend.googleAI(),
            useLimitedUseAppCheckTokens = false
        ).generativeModel("gemini-3.8-flash")
    }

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
    // GENERAL LONG TASK MODE
    // =================================================

    val taskSteps = remember {
        mutableListOf<String>()
    }

    var currentTaskStep by remember {
        mutableStateOf(0)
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

        chatState.animateScrollToItem(lastIndex)
    }

    // =================================================
    // CHAT REPLY
    // =================================================

    fun reply(message: String) {
        messages.add(Msg(message, false))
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
    ) {

        try {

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

            } else {

                showWorkspace(
                    appName,
                    "$appName could not be found on this phone. Please install it first."
                )

                reply(
                    "$appName is not installed or cannot be opened."
                )
            }

        } catch (e: Exception) {

            showWorkspace(
                appName,
                "Unable to open $appName. Please check that it is installed."
            )

            reply(
                "There was a problem opening $appName."
            )
        }
    }

    // =================================================
    // INTERNAL ISAAC AI SETTINGS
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
                "Opening Accessibility Settings. " +
                    "Turn ON ISAAC-AI to give me Eyes and Hands."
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

    fun readPhoneScreen() {

        if (isIsaacControlOn()) {

            val screenText =
                IsaacAccessibilityService.instance
                    ?.getScreenText()
                    ?: "My Eyes are OFF."

            reply(
                "I can see:\n$screenText"
            )

        } else {

            reply(
                "My Eyes are OFF. Type 'enable control' " +
                    "and turn ON ISAAC-AI."
            )
        }
    }

    // =================================================
    // CLICK PHONE SCREEN BUTTONS
    // =================================================

    fun clickPhoneButton(target: String) {

        if (!isIsaacControlOn()) {

            reply(
                "My Hands are OFF. Type 'enable control' " +
                    "and turn ON ISAAC-AI first."
            )

            return
        }

        if (target.isBlank()) {

            reply(
                "Please tell me which button to click."
            )

            return
        }

        val ok =
            IsaacAccessibilityService.instance
                ?.clickByText(target)
                ?: false

        if (ok) {

            reply("Clicked $target.")

        } else {

            reply(
                "Could not find or click $target on screen."
            )
        }
    }

    // =================================================
    // CAMERA
    // =================================================

    fun openCamera() {

        try {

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

            } else {

                reply(
                    "No camera application is available."
                )
            }

        } catch (e: Exception) {

            reply("Unable to open camera.")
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

    fun openWhatsApp() {

        openExternalApp(
            "com.whatsapp",
            "WHATSAPP"
        )
    }

    // =================================================
    // METATRADER 5
    // =================================================

    fun openMetaTrader() {

        openExternalApp(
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
                "You can request help creating business advertisements, " +
                "marketing posts and promotional content."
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

        reply("Conversation history cleared.")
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

                    messages.add(
                        Msg(
                            "I could not generate an answer. Please try again.",
                            false
                        )
                    )
                }

            } catch (e: Exception) {

                messages.add(
                    Msg(
                        "I am having trouble connecting to my AI brain.\n\n" +
                            "Please check your internet connection.\n\n" +
                            "Error: ${e.localizedMessage ?: "Unknown error"}",
                        false
                    )
                )

            } finally {

                isThinking = false
            }
        }
    }

    // =================================================
    // GENERAL LONG TASK MODE: NEXT STEP
    // =================================================

    fun doNextTaskStep() {

        if (taskSteps.isEmpty()) {

            reply(
                "There is no saved task. Give me a task first."
            )

            return
        }

        if (currentTaskStep >= taskSteps.size) {

            reply(
                "TASK FINISHED BRO! All steps done."
            )

            return
        }

        val step = taskSteps[currentTaskStep].trim()

        val lowerStep = step.lowercase()

        // SECURITY: NEVER HANDLE PASSWORDS OR LOGIN DETAILS

        if (
            lowerStep.contains("login") ||
            lowerStep.contains("password") ||
            lowerStep.contains("sign in")
        ) {

            // Skip the login step so CONTINUE moves to
            // the next task after the user logs in manually.

            currentTaskStep++

            reply(
                "PAUSED AT LOGIN: Please login yourself, then say CONTINUE and I will continue the rest of the task."
            )

            return
        }

        // Move the task pointer forward.

        currentTaskStep++

        // =================================================
        // EXECUTE THE CURRENT TASK STEP
        // =================================================

        when {

            // ACCESSIBILITY: CLICK A SCREEN BUTTON

            lowerStep.startsWith("click ") -> {

                val target = step
                    .substringAfter("click ")
                    .trim()

                clickPhoneButton(target)
            }

            // ACCESSIBILITY: READ PHONE SCREEN

            lowerStep.contains("read screen") ||
            lowerStep.contains("what do you see") ||
            lowerStep.contains("what is on screen") -> {

                readPhoneScreen()
            }

            // OPEN WHATSAPP

            lowerStep.contains("whatsapp") -> {

                openWhatsApp()
            }

            // OPEN CAMERA

            lowerStep.contains("camera") -> {

                openCamera()
            }

            // OPEN METATRADER 5

            lowerStep.contains("metatrader") ||
            lowerStep.contains("meta trader") ||
            lowerStep == "mt5" ||
            lowerStep.contains("open mt5") -> {

                openMetaTrader()
            }

            // OPEN TRADINGVIEW

            lowerStep.contains("tradingview") ||
            lowerStep.contains("trading view") -> {

                openTradingView()
            }

            // OPEN SETTINGS

            lowerStep == "settings" ||
            lowerStep == "open settings" -> {

                openSettings()
            }

            // OPEN MARKETING

            lowerStep.contains("marketing") -> {

                openMarketing()
            }

            // OPEN YOUTUBE

            lowerStep.contains("youtube") -> {

                openWebsite(
                    "YOUTUBE",
                    "https://www.youtube.com"
                )

                reply("Opening YouTube.")
            }

            // OPEN A WEBSITE USING A URL

            Regex("https?://\\S+", RegexOption.IGNORE_CASE)
                .find(step) != null -> {

                val url = Regex(
                    "https?://\\S+",
                    RegexOption.IGNORE_CASE
                ).find(step)?.value ?: ""

                openWebsite(
                    "TASK WEBSITE",
                    url
                )

                reply("Opening the requested website.")
            }

            // SEARCH THE INTERNET

            lowerStep.startsWith("search ") ||
            lowerStep.startsWith("google ") ||
            lowerStep.startsWith("find ") ||
            lowerStep.startsWith("look for ") -> {

                openSearch(step)
            }

            // OPEN A GENERAL WEBSITE OR SEARCH FOR INFORMATION

            lowerStep.startsWith("open ") ||
            lowerStep.startsWith("go to ") -> {

                openSearch(step)
            }

            // GENERAL TASK STEP

            else -> {

                openSearch(step)
            }
        }

        reply(
            "Step $currentTaskStep DONE: $step. Say CONTINUE for next step."
        )
    }

    // =================================================
    // GENERAL LONG TASK MODE: SAVE TASK
    // =================================================

    fun runLongTask(task: String) {

        // Remove the task command at the beginning.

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
                "Please tell me the task you want me to perform."
            )

            return
        }

        // Split the task into individual steps.

        val parts = cleanTask.split(
            Regex(
                "\\s*(?:,|\\band\\s+then\\b|\\bthen\\b|\\bafter\\s+that\\b)\\s*",
                RegexOption.IGNORE_CASE
            )
        )

        taskSteps.clear()

        taskSteps.addAll(
            parts.map { it.trim() }
                .filter { it.isNotBlank() }
        )

        currentTaskStep = 0

        if (taskSteps.isEmpty()) {

            reply(
                "I could not identify the task steps. Please try again."
            )

            return
        }

        reply(
            "TASK SAVED: I have ${taskSteps.size} steps. I will do them one by one. Say CONTINUE to start."
        )

        // Automatically start the first step.

        doNextTaskStep()
    }

    // =================================================
    // GENERAL LONG TASK MODE: STOP TASK
    // =================================================

    fun stopLongTask() {

        taskSteps.clear()

        currentTaskStep = 0

        reply("Task stopped.")
    }

    // =================================================
    // COMMAND PROCESSING
    // =================================================

    fun sendCommand(command: String) {

        val cmd = command.trim()

        if (cmd.isBlank()) return

        if (isThinking) {

            reply(
                "Please wait until I finish answering your previous question."
            )

            input = ""
            return
        }

        messages.add(
            Msg(cmd, true)
        )

        val lower = cmd.lowercase()

        when {

            // =========================================
            // GENERAL LONG TASK MODE
            // =========================================

            lower.startsWith("do this task") ||
            lower.startsWith("do these steps") ||
            lower.startsWith("long task") ||
            lower.startsWith("task:") -> {

                runLongTask(cmd)
            }

            // CONTINUE TO NEXT TASK STEP

            lower == "continue" ||
            lower == "next" ||
            lower == "next step" ||
            lower == "go on" -> {

                doNextTaskStep()
            }

            // STOP OR CANCEL TASK

            lower == "stop task" ||
            lower == "cancel task" -> {

                stopLongTask()
            }

            // =========================================
            // ACCESSIBILITY COMMANDS
            // =========================================

            lower.contains("enable control") ||
            lower.contains("give you control") ||
            lower.contains("eyes and hands") -> {

                openAccessibilitySettings()
            }

            lower.contains("what do you see") ||
            lower.contains("what is on screen") -> {

                readPhoneScreen()
            }

            lower.startsWith("click ") -> {

                val target = cmd
                    .substringAfter("click ", "")
                    .trim()

                clickPhoneButton(target)
            }

            // =========================================
            // METATRADER 5
            // =========================================

            lower.contains("metatrader") ||
            lower.contains("meta trader") ||
            lower == "mt5" ||
            lower.contains("open mt5") -> {

                openMetaTrader()
            }

            // =========================================
            // WHATSAPP
            // =========================================

            lower.contains("whatsapp") -> {

                openWhatsApp()
            }

            // =========================================
            // CAMERA
            // =========================================

            lower.contains("camera") -> {

                openCamera()
            }

            // =========================================
            // SETTINGS
            // =========================================

            lower == "settings" ||
            lower == "setting" ||
            lower.contains("open settings") -> {

                openSettings()
            }

            // =========================================
            // TRADINGVIEW
            // =========================================

            lower.contains("tradingview") ||
            lower.contains("trading view") ||
            lower == "open chart" ||
            lower == "show chart" -> {

                openTradingView()
            }

            // =========================================
            // MARKETING
            // =========================================

            lower.contains("marketing") ||
            lower.contains("advertisement") ||
            lower.contains("create an advert") -> {

                openMarketing()
            }

            // =========================================
            // YOUTUBE
            // =========================================

            lower.contains("youtube") &&
            (
                lower.contains("open") ||
                lower.contains("go to")
            ) -> {

                openWebsite(
                    "YOUTUBE",
                    "https://www.youtube.com"
                )

                reply(
                    "Opening YouTube inside the working area."
                )
            }

            // =========================================
            // INTERNET SEARCH
            // =========================================

            lower.startsWith("search for ") ||
            lower.startsWith("search ") ||
            lower.startsWith("google ") -> {

                openSearch(cmd)
            }

            // =========================================
            // HOME
            // =========================================

            lower == "home" ||
            lower.contains("go home") ||
            lower.contains("open home") -> {

                workspace = "HOME"

                reply(
                    "Welcome to your home workspace."
                )
            }

            // =========================================
            // HISTORY
            // =========================================

            lower == "history" ||
            lower.contains("open history") ||
            lower.contains("show history") -> {

                workspace = "HISTORY"

                reply(
                    "Your conversation history is displayed."
                )
            }

            // =========================================
            // GEMINI AI
            // =========================================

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

                // HOME WORKSPACE

                "HOME" -> {

                    Column(
                        modifier = Modifier.fillMaxSize(),

                        horizontalAlignment =
                            Alignment.CenterHorizontally,

                        verticalArrangement =
                            Arrangement.Center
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
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(GoldDark)
                                    .padding(15.dp)
                            )
                        }
                    }
                }

                // WEBSITE WORKSPACE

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

                // INFORMATION WORKSPACE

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

                // CHAT WORKSPACE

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
                            if (isThinking)
                                "ISAAC IS THINKING..."
                            else
                                "Your AI conversation is active.",

                            color = Color.White,
                            fontSize = 14.sp
                        )
                    }
                }

                // HISTORY WORKSPACE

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

                // INTERNAL APP SETTINGS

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

                        HorizontalDivider(color = GoldDark)

                        Spacer(Modifier.height(15.dp))

                        // FIREBASE APP CHECK TROUBLESHOOTING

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

                        HorizontalDivider(color = GoldDark)

                        Spacer(Modifier.height(15.dp))

                        Text(
                            "AI Model: Gemini 3.8 Flash",
                            color = Gold,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )

                        // ACCESSIBILITY SETTINGS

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

                            horizontalArrangement = if (message.isMe)
                                Arrangement.End
                            else
                                Arrangement.Start
                        ) {

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.94f)
                                    .clip(RoundedCornerShape(12.dp))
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
                }
            }

            // RIGHT: LIVING ROOM IMAGE

            Box(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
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

            verticalAlignment = Alignment.CenterVertically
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
                    .clip(RoundedCornerShape(30.dp))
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
