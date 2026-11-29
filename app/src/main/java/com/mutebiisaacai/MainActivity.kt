
package com.mutebi.isaacai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.Locale

private val Gold = Color(0xFFE5BD69)
private val GoldBright = Color(0xFFFFD875)
private val Black = Color(0xFF050505)
private val Panel = Color(0xFF101010)
private val Panel2 = Color(0xFF19170F)
private val Muted = Color(0xFFB9A77F)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Gold,
                    background = Black,
                    surface = Panel,
                    onPrimary = Black,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                MutebiIsaacApp()
            }
        }
    }
}

private data class ChatMessage(
    val fromUser: Boolean,
    val text: String
)

@Composable
fun MutebiIsaacApp() {

    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var message by remember { mutableStateOf("") }
    var selectedTab by remember { mutableStateOf("Home") }
    var listening by remember { mutableStateOf(false) }

    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                false,
                "Welcome! I am your AI assistant created by Mutebi Isaac. How can I help you?"
            )
        )
    }

    val tts = remember {
        mutableStateOf<TextToSpeech?>(null)
    }

    DisposableEffect(context) {
        val engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts.value?.language = Locale.US
            }
        }

        tts.value = engine

        onDispose {
            engine.stop()
            engine.shutdown()
            tts.value = null
        }
    }

    val speechRecognizer = remember {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context)
        } else {
            null
        }
    }

    val latestSpeechCallback by rememberUpdatedState<(String) -> Unit> {
        spoken ->
        message = spoken
        listening = false
    }

    DisposableEffect(speechRecognizer) {

        speechRecognizer?.setRecognitionListener(
            object : RecognitionListener {

                override fun onReadyForSpeech(params: Bundle?) {
                    listening = true
                }

                override fun onBeginningOfSpeech() {
                    listening = true
                }

                override fun onRmsChanged(rmsdB: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    listening = false
                }

                override fun onError(error: Int) {
                    listening = false
                }

                override fun onResults(results: Bundle?) {

                    val spoken = results
                        ?.getStringArrayList(
                            SpeechRecognizer.RESULTS_RECOGNITION
                        )
                        ?.firstOrNull()
                        .orEmpty()

                    if (spoken.isNotBlank()) {
                        latestSpeechCallback(spoken)
                    }

                    listening = false
                }

                override fun onPartialResults(
                    partialResults: Bundle?
                ) {}

                override fun onEvent(
                    eventType: Int,
                    params: Bundle?
                ) {}
            }
        )

        onDispose {
            speechRecognizer?.destroy()
        }
    }

    fun startListening() {

        val recognizer = speechRecognizer ?: return

        val intent = Intent(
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
                "Speak to Mutebi Isaac AI"
            )
        }

        recognizer.startListening(intent)
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->

            if (granted) {
                startListening()
            } else {
                messages.add(
                    ChatMessage(
                        false,
                        "Microphone permission is required for voice input."
                    )
                )
            }
        }

    fun sendMessage() {

        val outgoing = message.trim()

        if (outgoing.isEmpty()) return

        messages.add(
            ChatMessage(true, outgoing)
        )

        message = ""
        keyboardController?.hide()

        val reply = localDemoReply(outgoing)

        messages.add(
            ChatMessage(false, reply)
        )

        tts.value?.speak(
            reply,
            TextToSpeech.QUEUE_FLUSH,
            null,
            "mutebi_reply"
        )
    }

    fun requestVoiceInput() {

        if (speechRecognizer == null) {
            messages.add(
                ChatMessage(
                    false,
                    "Speech recognition is not available on this device."
                )
            )
            return
        }

        if (
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            startListening()
        } else {
            permissionLauncher.launch(
                Manifest.permission.RECORD_AUDIO
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
            .padding(
                start = 12.dp,
                end = 12.dp,
                top = 10.dp,
                bottom = 8.dp
            )
    ) {

        // TOP WORKING SCREEN

        Workspace(
            selectedTab = selectedTab,
            modifier = Modifier.weight(1f)
        )

        // AI CONVERSATION AND LIVING ROOM

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp),

            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {

            ConversationPanel(
                messages = messages,
                modifier = Modifier
                    .weight(1.12f)
                    .fillMaxHeight()
            )

            LivingRoomPanel(
                modifier = Modifier
                    .weight(0.88f)
                    .fillMaxHeight()
            )
        }

        Spacer(Modifier.height(10.dp))

        // SEVEN SHORTCUT BUTTONS

        ShortcutRow { shortcut ->

            val text = when (shortcut) {

                "Contacts" -> "Contacts shortcut selected."

                "WhatsApp" -> "WhatsApp shortcut selected."

                "Browser" -> "Browser shortcut selected."

                "Instagram" -> "Instagram shortcut selected."

                "Notes" -> "Notes shortcut selected."

                "Trading" -> "Trading shortcut selected."

                else -> "Pinterest shortcut selected."
            }

            messages.add(
                ChatMessage(false, text)
            )
        }

        Spacer(Modifier.height(10.dp))

        // MESSAGE INPUT

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .clip(RoundedCornerShape(32.dp))
                .border(
                    1.5.dp,
                    Gold,
                    RoundedCornerShape(32.dp)
                )
                .background(Color(0xFF080808))
                .padding(
                    start = 16.dp,
                    end = 5.dp
                ),

            verticalAlignment = Alignment.CenterVertically
        ) {

            BasicTextField(
                value = message,

                onValueChange = {
                    message = it
                },

                modifier = Modifier.weight(1f),

                singleLine = true,

                textStyle = TextStyle(
                    color = Color.White,
                    fontSize = 16.sp
                ),

                keyboardOptions = KeyboardOptions(
                    imeAction = ImeAction.Send
                ),

                keyboardActions = KeyboardActions(
                    onSend = {
                        sendMessage()
                    }
                ),

                decorationBox = { innerTextField ->

                    if (message.isEmpty()) {
                        Text(
                            "Type here...",
                            color = Muted,
                            fontSize = 17.sp
                        )
                    }

                    innerTextField()
                }
            )

            // VOICE BUTTON

            GoldCircleButton("🎙") {
                requestVoiceInput()
            }

            Spacer(Modifier.width(4.dp))

            // SEND BUTTON

            GoldCircleButton("➤") {
                sendMessage()
            }
        }

        if (listening) {

            Text(
                "Listening... Speak now",
                color = GoldBright,
                fontSize = 12.sp,
                modifier = Modifier.padding(
                    start = 14.dp,
                    top = 4.dp
                )
            )
        }

        Spacer(Modifier.height(8.dp))

        // BOTTOM NAVIGATION

        BottomNavigation(
            selectedTab = selectedTab,
            onSelect = {
                selectedTab = it
            }
        )
    }
}

// LOCAL DEMONSTRATION RESPONSE

private fun localDemoReply(text: String): String {

    val lower = text.lowercase()

    return when {

        "hello" in lower || "hi" in lower ->
            "Hello! I am Mutebi Isaac AI. It is good to hear from you. How can I help?"

        "luganda" in lower || "oli otya" in lower ->
            "Gyendi! Nnyamba ntya leero?"

        "time" in lower ->
            "I can help with time-related tasks once the required services are connected."

        else ->
            "I have received your message: \"$text\". To give intelligent answers, connect this app to a secure AI backend."
    }
}

// TOP WORKSPACE

@Composable
private fun Workspace(
    selectedTab: String,
    modifier: Modifier = Modifier
) {

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),

        horizontalAlignment = Alignment.CenterHorizontally,

        verticalArrangement = Arrangement.Center
    ) {

        Spacer(Modifier.height(10.dp))

        Text(
            "🎙",
            fontSize = 48.sp
        )

        Text(
            text = when (selectedTab) {

                "Home" -> "Welcome"

                "Chart" -> "Your Chart"

                "History" -> "Conversation History"

                else -> "Settings"
            },

            color = GoldBright,
            fontSize = 38.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )

        Text(
            text = when (selectedTab) {

                "Home" -> "Your AI Assistant is Ready"

                "Chart" -> "Your information and activity"

                "History" -> "Your recent conversations"

                else -> "Personalise Mutebi Isaac AI"
            },

            color = Gold,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )

        Spacer(Modifier.height(22.dp))

        Box(
            modifier = Modifier
                .size(94.dp)
                .clip(CircleShape)
                .border(1.dp, Gold, CircleShape)
                .background(Panel2),

            contentAlignment = Alignment.Center
        ) {

            Text(
                "✧",
                color = GoldBright,
                fontSize = 48.sp
            )
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = when (selectedTab) {

                "Home" -> "Ready to assist you anytime, 24/7"

                "Chart" -> "Chart tools will appear here"

                "History" -> "Your messages remain in the conversation panel"

                else -> "Voice and app preferences"
            },

            color = Color(0xFFE6D5AC),
            fontSize = 13.sp,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(16.dp))

        if (selectedTab == "Home") {

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {

                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.78f)
                        .clip(
                            RoundedCornerShape(
                                topStart = 18.dp,
                                topEnd = 18.dp,
                                bottomStart = 18.dp
                            )
                        )
                        .background(Color(0xFFC49A50))
                        .padding(
                            horizontal = 16.dp,
                            vertical = 13.dp
                        )
                ) {

                    Text(
                        "You: Hello Isaac",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
            }

        } else {

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Panel)
                    .border(
                        1.dp,
                        Gold.copy(alpha = 0.6f),
                        RoundedCornerShape(16.dp)
                    )
                    .padding(16.dp),

                contentAlignment = Alignment.Center
            ) {

                Text(
                    text = when (selectedTab) {

                        "Chart" -> "Chart workspace placeholder"

                        "History" -> "Your conversation is shown below"

                        else -> "Settings workspace placeholder"
                    },

                    color = Muted,
                    textAlign = TextAlign.Center
                )
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

// AI CONVERSATION PANEL

@Composable
private fun ConversationPanel(
    messages: List<ChatMessage>,
    modifier: Modifier = Modifier
) {

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF090909))
            .border(
                1.dp,
                Gold.copy(alpha = 0.7f),
                RoundedCornerShape(20.dp)
            )
            .padding(10.dp)
    ) {

        Text(
            "AI conversation",
            color = Gold,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )

        Spacer(Modifier.height(7.dp))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),

            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {

            messages.takeLast(8).forEach { item ->

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(15.dp))
                        .background(
                            if (item.fromUser) {
                                Color(0xFF302719)
                            } else {
                                Panel2
                            }
                        )
                        .border(
                            0.8.dp,
                            Gold.copy(alpha = 0.55f),
                            RoundedCornerShape(15.dp)
                        )
                        .padding(9.dp)
                ) {

                    Text(
                        if (item.fromUser) "You:" else "AI:",
                        color = GoldBright,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )

                    Text(
                        item.text,
                        color = Color.White,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }
}

// LIVING ROOM PANEL

@Composable
private fun LivingRoomPanel(
    modifier: Modifier = Modifier
) {

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF17130E))
            .border(1.dp, Gold, RoundedCornerShape(20.dp))
            .padding(10.dp),

        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        Text(
            "Mutebi Isaac",
            color = GoldBright,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF2B2118)),

            contentAlignment = Alignment.Center
        ) {

            // Temporary character placeholder.
            // Replace with the real 3D Isaac image later.

            Text(
                "🤵🏿",
                fontSize = 70.sp
            )
        }

        Text(
            "Online assistant",
            color = Color(0xFFB8D9A7),
            fontSize = 11.sp
        )
    }
}

// SEVEN GOLD SHORTCUTS

@Composable
private fun ShortcutRow(
    onShortcut: (String) -> Unit
) {

    val shortcuts = listOf(
        "👥" to "Contacts",
        "◉" to "WhatsApp",
        "➤" to "Browser",
        "◎" to "Instagram",
        "✎" to "Notes",
        "◈" to "Trading",
        "℗" to "Pinterest"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),

        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {

        shortcuts.forEach { (symbol, name) ->

            Box(
                modifier = Modifier
                    .padding(horizontal = 3.dp)
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(Black)
                    .border(
                        1.5.dp,
                        Gold,
                        CircleShape
                    )
                    .clickable {
                        onShortcut(name)
                    },

                contentAlignment = Alignment.Center
            ) {

                Text(
                    symbol,
                    color = GoldBright,
                    fontSize = 24.sp
                )
            }
        }
    }
}

// GOLD CIRCULAR BUTTON

@Composable
private fun GoldCircleButton(
    symbol: String,
    onClick: () -> Unit
) {

    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(Color(0xFF251D10))
            .border(
                1.dp,
                Gold,
                CircleShape
            )
            .clickable {
                onClick()
            },

        contentAlignment = Alignment.Center
    ) {

        Text(
            symbol,
            fontSize = 21.sp,
            color = GoldBright
        )
    }
}

// HOME, CHART, HISTORY AND SETTINGS

@Composable
private fun BottomNavigation(
    selectedTab: String,
    onSelect: (String) -> Unit
) {

    val tabs = listOf(
        "Home",
        "Chart",
        "History",
        "Settings"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .border(
                0.5.dp,
                Gold.copy(alpha = 0.4f),
                RoundedCornerShape(8.dp)
            ),

        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically
    ) {

        tabs.forEach { tab ->

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable {
                        onSelect(tab)
                    },

                horizontalAlignment = Alignment.CenterHorizontally,

                verticalArrangement = Arrangement.Center
            ) {

                Text(
                    tab,

                    color = if (selectedTab == tab) {
                        GoldBright
                    } else {
                        Muted
                    },

                    fontSize = 14.sp,

                    fontWeight = if (selectedTab == tab) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Normal
                    }
                )

                Spacer(Modifier.height(4.dp))

                Box(
                    modifier = Modifier
                        .width(54.dp)
                        .height(2.dp)
                        .background(
                            if (selectedTab == tab) {
                                GoldBright
                            } else {
                                Color.Transparent
                            }
                        )
                )
            }
        }
    }
}
