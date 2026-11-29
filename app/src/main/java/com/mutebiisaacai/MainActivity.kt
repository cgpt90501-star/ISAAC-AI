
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import org.json.JSONObject

private val Gold = Color(0xFFFFD700)
private val Black = Color(0xFF050505)
private val DarkBox = Color(0xFF111111)
private val Panel = Color(0xFF1B1B1B)
private val GoldDark = Color(0xFF382D12)

data class Msg(val text: String, val isMe: Boolean)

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

@Composable
fun IsaacApp() {
    val context = LocalContext.current
    val preferences = remember {
        context.getSharedPreferences("isaac_preferences", 0)
    }

    var page by remember { mutableStateOf("HOME") }
    var input by remember { mutableStateOf("") }
    var webTitle by remember { mutableStateOf("") }
    var webUrl by remember { mutableStateOf("") }

    var voiceEnabled by remember {
        mutableStateOf(preferences.getBoolean("voice", true))
    }

    var notificationsEnabled by remember {
        mutableStateOf(preferences.getBoolean("notifications", true))
    }

    var confirmActions by remember {
        mutableStateOf(preferences.getBoolean("confirm", true))
    }

    val messages = remember {
        mutableStateListOf<Msg>().apply {
            val saved = preferences.getString("history", "[]")
            try {
                val array = JSONArray(saved)
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    add(
                        Msg(
                            item.getString("text"),
                            item.getBoolean("isMe")
                        )
                    )
                }
            } catch (_: Exception) {
                clear()
            }

            if (isEmpty()) {
                add(
                    Msg(
                        "Welcome! I am your AI assistant. How can I help you?",
                        false
                    )
                )
            }
        }
    }

    val chatState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            chatState.animateScrollToItem(messages.lastIndex)
        }
    }

    // SAVE CONVERSATION HISTORY ON THE PHONE.
    fun saveHistory() {
        try {
            val array = JSONArray()
            messages.forEach {
                val item = JSONObject()
                item.put("text", it.text)
                item.put("isMe", it.isMe)
                array.put(item)
            }
            preferences.edit()
                .putString("history", array.toString())
                .apply()
        } catch (_: Exception) {
        }
    }

    fun addReply(text: String) {
        messages.add(Msg(text, false))
        saveHistory()
    }

    // MAIN WORKING AREA: OPEN A WEBSITE.
    fun openWebsite(title: String, url: String) {
        webTitle = title
        webUrl = url
        page = "WEB"
    }

    // OPEN EXTERNAL APPLICATIONS SAFELY.
    fun openExternal(packageName: String, name: String) {
        try {
            val intent = context.packageManager
                .getLaunchIntentForPackage(packageName)

            if (intent != null) {
                context.startActivity(intent)
                addReply("Opening $name. Return to Isaac AI to continue.")
            } else {
                addReply("$name is not installed or cannot be opened.")
                page = "HOME"
            }
        } catch (_: Exception) {
            addReply("Unable to open $name.")
        }
    }

    fun openCamera() {
        try {
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)

            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                addReply("Opening camera.")
            } else {
                addReply("No camera application is available.")
            }
        } catch (_: Exception) {
            addReply("Unable to open camera.")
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

        addReply("Searching the internet for: $search")
    }

    // COMMAND PROCESSING.
    fun sendCommand(command: String) {
        val cmd = command.trim()
        if (cmd.isBlank()) return

        messages.add(Msg(cmd, true))
        saveHistory()

        val lower = cmd.lowercase()

        when {
            lower == "home" || lower.contains("go home") -> {
                page = "HOME"
                addReply("Returning to your home screen.")
            }

            lower == "chat" || lower.contains("open chat") -> {
                page = "CHAT"
            }

            lower.contains("history") -> {
                page = "HISTORY"
            }

            lower.contains("app settings") ||
            lower.contains("isaac settings") -> {
                page = "SETTINGS"
            }

            lower.contains("metatrader") ||
            lower.contains("meta trader") ||
            lower.contains("mt5") -> {
                openExternal("net.metaquotes.metatrader5", "MetaTrader 5")
            }

            lower.contains("whatsapp") -> {
                openExternal("com.whatsapp", "WhatsApp")
            }

            lower.contains("camera") -> {
                openCamera()
            }

            lower.contains("phone settings") -> {
                try {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS))
                    addReply("Opening Android phone settings.")
                } catch (_: Exception) {
                    addReply("Unable to open phone settings.")
                }
            }

            lower.contains("youtube") -> {
                openWebsite("YOUTUBE", "https://www.youtube.com")
                addReply("Opening YouTube.")
            }

            lower.contains("tradingview") ||
            lower.contains("trading view") -> {
                openWebsite(
                    "TRADINGVIEW",
                    "https://www.tradingview.com/chart/"
                )
                addReply("Opening TradingView.")
            }

            lower.contains("chart") ||
            lower.contains("trading") -> {
                page = "CHART"
                openWebsite(
                    "TRADING CHARTS",
                    "https://www.tradingview.com/chart/"
                )
                addReply("Opening your trading charts.")
            }

            lower.contains("market") ||
            lower.contains("advert") -> {
                page = "MARKETING"
                addReply("Your marketing workspace is ready.")
            }

            lower.contains("search") ||
            lower.contains("google") ||
            lower.contains("internet") -> {
                openSearch(cmd)
            }

            lower.contains("hello") ||
            lower == "hi" -> {
                page = "CHAT"
                addReply("Hello! Welcome back. How can I help you?")
            }

            else -> {
                page = "CHAT"
                addReply(
                    "I received your message: $cmd. " +
                    "I am ready to assist you."
                )
            }
        }

        input = ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        // =================================
        // MAIN WORKING AREA
        // =================================

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.35f)
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, Gold, RoundedCornerShape(16.dp))
                .background(DarkBox)
                .padding(12.dp)
        ) {

            when (page) {

                "HOME" -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text("🎙", fontSize = 43.sp)

                        Text(
                            "Welcome",
                            color = Gold,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            "Your AI Assistant is Ready",
                            color = Gold,
                            fontSize = 15.sp
                        )

                        Spacer(Modifier.height(18.dp))

                        Box(
                            modifier = Modifier
                                .size(105.dp)
                                .border(2.dp, Gold, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("✧", color = Gold, fontSize = 48.sp)
                        }

                        Spacer(Modifier.height(18.dp))

                        Text(
                            "Ready to assist you anytime, 24/7",
                            color = Gold,
                            fontSize = 13.sp
                        )

                        Spacer(Modifier.height(20.dp))

                        Text(
                            "You: Hello Isaac",
                            color = Color.White,
                            modifier = Modifier
                                .clip(RoundedCornerShape(15.dp))
                                .background(GoldDark)
                                .padding(12.dp)
                        )
                    }
                }

                "CHAT" -> {
                    Column(Modifier.fillMaxSize()) {
                        PageTitle("MY CONVERSATION")

                        ConversationList(messages)
                    }
                }

                "HISTORY" -> {
                    Column(Modifier.fillMaxSize()) {
                        PageTitle("CONVERSATION HISTORY")

                        if (messages.isEmpty()) {
                            EmptyMessage("No conversation history yet.")
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f)
                            ) {
                                items(messages) { message ->
                                    MessageBubble(message)
                                }
                            }

                            GoldButton("RETURN TO CHAT") {
                                page = "CHAT"
                            }

                            Spacer(Modifier.height(6.dp))

                            GoldButton("CLEAR HISTORY") {
                                messages.clear()
                                messages.add(
                                    Msg("Your history has been cleared.", false)
                                )
                                saveHistory()
                            }
                        }
                    }
                }

                "SETTINGS" -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                    ) {
                        PageTitle("ISAAC AI SETTINGS")

                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                SettingSwitch(
                                    "Voice assistant",
                                    "Enable voice features when connected.",
                                    voiceEnabled
                                ) {
                                    voiceEnabled = it
                                    preferences.edit()
                                        .putBoolean("voice", it)
                                        .apply()
                                }
                            }

                            item {
                                SettingSwitch(
                                    "Notifications",
                                    "Allow assistant notifications when implemented.",
                                    notificationsEnabled
                                ) {
                                    notificationsEnabled = it
                                    preferences.edit()
                                        .putBoolean("notifications", it)
                                        .apply()
                                }
                            }

                            item {
                                SettingSwitch(
                                    "Confirm actions",
                                    "Request confirmation for supported actions.",
                                    confirmActions
                                ) {
                                    confirmActions = it
                                    preferences.edit()
                                        .putBoolean("confirm", it)
                                        .apply()
                                }
                            }

                            item {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Panel)
                                        .padding(12.dp)
                                ) {
                                    Text(
                                        "APPLICATION",
                                        color = Gold,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "MUTEBI ISAAC AI",
                                        color = Color.White
                                    )
                                    Text(
                                        "The House",
                                        color = Gold
                                    )
                                    Text(
                                        "Version 1.0",
                                        color = Color.LightGray,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }

                "MARKETING" -> {
                    Column(Modifier.fillMaxSize()) {
                        PageTitle("MARKETING WORKSPACE")
                        Text(
                            "Welcome to your marketing workspace.\n\n" +
                            "You can prepare business advertisements, " +
                            "promotional messages and marketing content.\n\n" +
                            "AI content generation requires an AI connection.",
                            color = Color.White,
                            fontSize = 15.sp
                        )
                    }
                }

                "WEB" -> {
                    Column(Modifier.fillMaxSize()) {
                        PageTitle(webTitle)

                        key(webUrl) {
                            AndroidView(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(10.dp)),
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        webViewClient = WebViewClient()
                                        loadUrl(webUrl)
                                    }
                                },
                                onRelease = { webView ->
                                    webView.stopLoading()
                                    webView.destroy()
                                }
                            )
                        }
                    }
                }

                "CHART" -> {
                    Column(Modifier.fillMaxSize()) {
                        PageTitle("TRADING CHARTS")
                        GoldButton("OPEN TRADINGVIEW") {
                            openWebsite(
                                "TRADINGVIEW",
                                "https://www.tradingview.com/chart/"
                            )
                        }
                    }
                }

                else -> {
                    EmptyMessage("Select a section from the navigation.")
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // =================================
        // TWO PERMANENT LOWER BOXES
        // =================================

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.88f),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            // LEFT: CONVERSATION.
            Column(
                modifier = Modifier
                    .weight(1.25f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, GoldDark, RoundedCornerShape(16.dp))
                    .background(DarkBox)
                    .padding(8.dp)
            ) {
                Text(
                    "AI CONVERSATION",
                    color = Gold,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )

                Spacer(Modifier.height(5.dp))

                ConversationList(messages)
            }

            // RIGHT: ISAAC'S LIVING ROOM.
            Column(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, GoldDark, RoundedCornerShape(16.dp))
                    .background(Color(0xFF20170F))
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    "MUTEBI ISAAC",
                    color = Gold,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(12.dp))

                Text("👨🏾‍💼", fontSize = 58.sp)

                Text(
                    "Your AI Assistant",
                    color = Color.White,
                    fontSize = 10.sp
                )

                Text(
                    "Living Room",
                    color = Gold,
                    fontSize = 10.sp
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // =================================
        // APP SHORTCUTS
        // =================================

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            ToolBtn("⚙") { page = "SETTINGS" }
            ToolBtn("📷") { openCamera() }
            ToolBtn("🔍") { openSearch(input.ifBlank { "ISAAC AI" }) }
            ToolBtn("💬") {
                openExternal("com.whatsapp", "WhatsApp")
            }
            ToolBtn("📢") { page = "MARKETING" }
            ToolBtn("📈") {
                openWebsite(
                    "TRADINGVIEW",
                    "https://www.tradingview.com/chart/"
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // =================================
        // MESSAGE INPUT
        // =================================

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextField(
                value = input,
                onValueChange = { input = it },
                placeholder = {
                    Text(
                        "Type here...",
                        color = Color.LightGray,
                        fontSize = 13.sp
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(28.dp))
                    .border(1.dp, Gold, RoundedCornerShape(28.dp)),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Black,
                    unfocusedContainerColor = Black,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = Gold
                ),
                singleLine = true,
                keyboardActions = KeyboardActions(
                    onDone = { sendCommand(input) }
                )
            )

            Spacer(Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(CircleShape)
                    .background(Gold)
                    .clickable {
                        sendCommand(input)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("➤", color = Black, fontSize = 23.sp)
            }
        }

        Spacer(Modifier.height(8.dp))

        // =================================
        // BOTTOM NAVIGATION
        // =================================

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavigationItem("⌂", "Home", page == "HOME") {
                page = "HOME"
            }

            NavigationItem("▤", "Chart", page == "CHART") {
                openWebsite(
                    "TRADINGVIEW",
                    "https://www.tradingview.com/chart/"
                )
            }

            NavigationItem("◷", "History", page == "HISTORY") {
                page = "HISTORY"
            }

            NavigationItem("⚙", "Settings", page == "SETTINGS") {
                page = "SETTINGS"
            }
        }
    }
}

// =====================================
// REUSABLE COMPONENTS
// =====================================

@Composable
fun PageTitle(title: String) {
    Text(
        title,
        color = Gold,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(bottom = 10.dp)
    )
}

@Composable
fun EmptyMessage(text: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White)
    }
}

@Composable
fun ConversationList(messages: List<Msg>) {
    val state = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            state.animateScrollToItem(messages.lastIndex)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = state,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        items(messages) { message ->
            MessageBubble(message)
        }
    }
}

@Composable
fun MessageBubble(message: Msg) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isMe)
            Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (message.isMe) GoldDark else Panel
                )
                .padding(8.dp)
        ) {
            Text(
                if (message.isMe) "YOU" else "ISAAC",
                color = Gold,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                message.text,
                color = Color.White,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
fun SettingSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Panel)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = Gold,
                fontWeight = FontWeight.Bold
            )

            Text(
                description,
                color = Color.LightGray,
                fontSize = 11.sp
            )
        }

        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Black,
                checkedTrackColor = Gold
            )
        )
    }
}

@Composable
fun GoldButton(
    title: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Gold)
            .clickable { onClick() }
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            title,
            color = Black,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun ToolBtn(
    icon: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .border(1.3.dp, Gold, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(icon, fontSize = 18.sp)
    }
}

@Composable
fun NavigationItem(
    icon: String,
    title: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(
            icon,
            color = if (selected) Color.White else Gold,
            fontSize = 17.sp
        )

        Text(
            title,
            color = if (selected) Color.White else Gold,
            fontSize = 10.sp,
            fontWeight = if (selected)
                FontWeight.Bold else FontWeight.Normal
        )
    }
}
