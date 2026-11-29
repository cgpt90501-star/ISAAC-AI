package com.mutebi.isaacai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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

private val Gold = Color(0xFFFFD700)
private val Black = Color(0xFF050505)
private val DarkBox = Color(0xFF111111)
private val GoldDark = Color(0xFF332A13)

data class Msg(
    val text: String,
    val isMe: Boolean
)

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

    val messages = remember {
        mutableStateListOf(
            Msg(
                "Welcome! I am your AI assistant created by Mutebi Isaac. How can I help you?",
                false
            )
        )
    }

    val chatState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            chatState.animateScrollToItem(
                messages.lastIndex
            )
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
    // INTERNAL MUTEBI ISAAC AI SETTINGS
    // This does NOT open Android phone Settings.
    // =================================================

    fun openSettings() {

        workspace = "SETTINGS"

        reply(
            "Your MUTEBI ISAAC AI application settings are open."
        )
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
            .replace(
                "search for",
                "",
                ignoreCase = true
            )
            .replace(
                "search",
                "",
                ignoreCase = true
            )
            .replace(
                "google",
                "",
                ignoreCase = true
            )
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
    // Opens the actual installed MetaTrader 5 app.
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
    // COMMAND PROCESSING
    // =================================================

    fun sendCommand(command: String) {

        val cmd = command.trim()

        if (cmd.isBlank()) return

        messages.add(
            Msg(cmd, true)
        )

        val lower = cmd.lowercase()

        when {

            // -----------------------------------------
            // METATRADER 5 COMMANDS
            // -----------------------------------------

            lower.contains("metatrader") ||
            lower.contains("meta trader") ||
            lower.contains("mt5") -> {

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
            // APP SETTINGS
            // -----------------------------------------

            lower.contains("settings") ||
            lower.contains("setting") -> {

                openSettings()
            }

            // -----------------------------------------
            // TRADINGVIEW
            // -----------------------------------------

            lower.contains("tradingview") ||
            lower.contains("trading view") ||
            lower.contains("chart") -> {

                openTradingView()
            }

            // -----------------------------------------
            // MARKETING
            // -----------------------------------------

            lower.contains("market") ||
            lower.contains("advert") -> {

                openMarketing()
            }

            // -----------------------------------------
            // YOUTUBE
            // -----------------------------------------

            lower.contains("youtube") -> {

                openWebsite(
                    "YOUTUBE",
                    "https://www.youtube.com"
                )

                reply(
                    "Opening YouTube inside the working area."
                )
            }

            // -----------------------------------------
            // INTERNET SEARCH
            // -----------------------------------------

            lower.contains("search") ||
            lower.contains("google") ||
            lower.contains("internet") -> {

                openSearch(cmd)
            }

            // -----------------------------------------
            // GREETINGS
            // -----------------------------------------

            lower.contains("hello") ||
            lower.contains("hi") -> {

                workspace = "CHAT"

                reply(
                    "Hello! Welcome back. How can I help you today?"
                )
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

            lower.contains("history") -> {

                workspace = "HISTORY"

                reply(
                    "Your conversation history is displayed."
                )
            }

            // -----------------------------------------
            // DEFAULT RESPONSE
            // -----------------------------------------

            else -> {

                workspace = "CHAT"

                reply(
                    "I received your message: $cmd. " +
                        "I am ready to assist you."
                )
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
                .clip(
                    RoundedCornerShape(16.dp)
                )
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
                // HOME SCREEN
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

                        Spacer(
                            Modifier.height(22.dp)
                        )

                        Box(
                            modifier = Modifier
                                .size(100.dp)
                                .border(
                                    1.dp,
                                    Gold,
                                    CircleShape
                                ),

                            contentAlignment =
                                Alignment.Center
                        ) {

                            Text(
                                "✧",
                                color = Gold,
                                fontSize = 45.sp
                            )
                        }

                        Spacer(
                            Modifier.height(15.dp)
                        )

                        Text(
                            "Ready to assist you anytime, 24/7",
                            color = Gold,
                            fontSize = 13.sp
                        )

                        Spacer(
                            Modifier.height(35.dp)
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 35.dp),

                            contentAlignment =
                                Alignment.CenterEnd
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

                        Spacer(
                            Modifier.height(8.dp)
                        )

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

                                        webViewClient =
                                            WebViewClient()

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

                        Spacer(
                            Modifier.height(15.dp)
                        )

                        Text(
                            workspaceInfo,
                            color = Color.White,
                            fontSize = 16.sp
                        )

                        Spacer(
                            Modifier.height(20.dp)
                        )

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
                            "ISAAC AI",
                            color = Gold,
                            fontSize = 26.sp
                        )

                        Text(
                            "Your conversation is displayed below.",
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

                        Spacer(
                            Modifier.height(8.dp)
                        )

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

                                    color =
                                        if (message.isMe)
                                            Color.White
                                        else
                                            Gold,

                                    modifier =
                                        Modifier.padding(6.dp)
                                )
                            }
                        }
                    }
                }

                // =====================================
                // INTERNAL APP SETTINGS SCREEN
                // =====================================

                "SETTINGS" -> {

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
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

                        Spacer(
                            Modifier.height(18.dp)
                        )

                        HorizontalDivider(
                            color = GoldDark
                        )

                        Spacer(
                            Modifier.height(15.dp)
                        )

                        Text(
                            "Application",
                            color = Gold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )

                        Spacer(
                            Modifier.height(10.dp)
                        )

                        Text(
                            "Name: MUTEBI ISAAC AI",
                            color = Color.White,
                            fontSize = 14.sp
                        )

                        Spacer(
                            Modifier.height(7.dp)
                        )

                        Text(
                            "Owner: Mutebi Isaac",
                            color = Color.White,
                            fontSize = 14.sp
                        )

                        Spacer(
                            Modifier.height(7.dp)
                        )

                        Text(
                            "Design: Black and Gold",
                            color = Color.White,
                            fontSize = 14.sp
                        )

                        Spacer(
                            Modifier.height(18.dp)
                        )

                        HorizontalDivider(
                            color = GoldDark
                        )

                        Spacer(
                            Modifier.height(15.dp)
                        )

                        Text(
                            "Conversation",
                            color = Gold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )

                        Spacer(
                            Modifier.height(8.dp)
                        )

                        Text(
                            "You can clear the messages displayed in your current conversation.",
                            color = Color.White,
                            fontSize = 13.sp
                        )

                        Spacer(
                            Modifier.height(12.dp)
                        )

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

                        Spacer(
                            Modifier.height(18.dp)
                        )

                        HorizontalDivider(
                            color = GoldDark
                        )

                        Spacer(
                            Modifier.height(15.dp)
                        )

                        Text(
                            "Trading",
                            color = Gold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )

                        Spacer(
                            Modifier.height(8.dp)
                        )

                        Text(
                            "MetaTrader 5 opens the actual trading application installed on your phone.",
                            color = Color.White,
                            fontSize = 13.sp
                        )

                        Spacer(
                            Modifier.height(12.dp)
                        )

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

                        Spacer(
                            Modifier.height(15.dp)
                        )

                        Text(
                            "Use the Home button below to return to your main screen.",
                            color = Gold,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        Spacer(
            Modifier.height(8.dp)
        )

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

                Spacer(
                    Modifier.height(5.dp)
                )

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),

                    state = chatState,

                    verticalArrangement =
                        Arrangement.spacedBy(5.dp)
                ) {

                    items(messages) { message ->

                        Row(
                            modifier =
                                Modifier.fillMaxWidth(),

                            horizontalArrangement =
                                if (message.isMe)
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

                                    Spacer(
                                        Modifier.height(5.dp)
                                    )

                                    Text(
                                        message.text,
                                        color = Color.White,
                                        fontSize = 12.sp
                                    )
                                }
                            }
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
                            Color.Black.copy(
                                alpha = 0.70f
                            )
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

                    Spacer(
                        Modifier.height(3.dp)
                    )

                    Text(
                        "Living Room",
                        color = Gold,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(
            Modifier.height(8.dp)
        )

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

            // APP SETTINGS

            ToolBtn("⚙") {
                openSettings()
            }

            // CAMERA

            ToolBtn("📷") {
                openCamera()
            }

            // SEARCH

            ToolBtn("🔍") {
                openSearch(
                    input.ifBlank {
                        "ISAAC AI"
                    }
                )
            }

            // WHATSAPP

            ToolBtn("💬") {
                openWhatsApp()
            }

            // MARKETING

            ToolBtn("📢") {
                openMarketing()
            }

            // TRADINGVIEW

            ToolBtn("📈") {
                openTradingView()
            }

            // METATRADER 5

            ToolBtn("MT5") {
                openMetaTrader()
            }
        }

        Spacer(
            Modifier.height(8.dp)
        )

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

            Spacer(
                Modifier.width(8.dp)
            )

            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(Gold)
                    .clickable {
                        sendCommand(input)
                    },

                contentAlignment =
                    Alignment.Center
            ) {

                Text(
                    "➤",
                    color = Black,
                    fontSize = 24.sp
                )
            }
        }

        Spacer(
            Modifier.height(10.dp)
        )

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

        contentAlignment =
            Alignment.Center
    ) {

        Text(
            text = icon,
            color = Gold,
            fontSize = if (icon == "MT5") 11.sp else 19.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
