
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.Locale

private val Gold = Color(0xFFE5BD69)
private val BrightGold = Color(0xFFFFD875)
private val Black = Color(0xFF050505)
private val Panel = Color(0xFF101010)
private val DarkGold = Color(0xFF302719)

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
                    surface = Panel
                )
            ) {
                MutebiIsaacApp()
            }
        }
    }
}

private data class Message(
    val user: Boolean,
    val content: String
)

@Composable
fun MutebiIsaacApp() {

    val context = LocalContext.current

    var input by remember { mutableStateOf("") }
    var currentTab by remember { mutableStateOf("Home") }
    var listening by remember { mutableStateOf(false) }

    val chat = remember {
        mutableStateListOf(
            Message(
                false,
                "Welcome! I am your AI assistant created by Mutebi Isaac. How can I help you?"
            )
        )
    }

    var speechEngine by remember {
        mutableStateOf<TextToSpeech?>(null)
    }

    DisposableEffect(context) {

        val engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                speechEngine?.language = Locale.US
            }
        }

        speechEngine = engine

        onDispose {
            engine.stop()
            engine.shutdown()
            speechEngine = null
        }
    }

    val recognizer = remember {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context)
        } else {
            null
        }
    }

    DisposableEffect(recognizer) {

        recognizer?.setRecognitionListener(
            object : RecognitionListener {

                override fun onReadyForSpeech(params: Bundle?) {
                    listening = true
                }

                override fun onBeginningOfSpeech() {
                    listening = true
                }

                override fun onRmsChanged(value: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    listening = false
                }

                override fun onError(error: Int) {
                    listening = false
                }

                override fun onResults(results: Bundle?) {

                    val words = results
                        ?.getStringArrayList(
                            SpeechRecognizer.RESULTS_RECOGNITION
                        )
                        ?.firstOrNull()

                    if (!words.isNullOrBlank()) {
                        input = words
                    }

                    listening = false
                }

                override fun onPartialResults(results: Bundle?) {}

                override fun onEvent(
                    eventType: Int,
                    params: Bundle?
                ) {}
            }
        )

        onDispose {
            recognizer?.destroy()
        }
    }

    fun startVoice() {

        val voice = recognizer ?: return

        val intent = Intent(
            RecognizerIntent.ACTION_RECOGNIZE_SPEECH
        )

        intent.putExtra(
            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
        )

        intent.putExtra(
            RecognizerIntent.EXTRA_LANGUAGE,
            Locale.getDefault()
        )

        intent.putExtra(
            RecognizerIntent.EXTRA_PROMPT,
            "Speak to Mutebi Isaac AI"
        )

        voice.startListening(intent)
    }

    val microphonePermission =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->

            if (granted) {
                startVoice()
            } else {
                chat.add(
                    Message(
                        false,
                        "Please allow microphone permission to use voice input."
                    )
                )
            }
        }

    fun sendMessage() {

        val text = input.trim()

        if (text.isEmpty()) return

        chat.add(Message(true, text))

        input = ""

        val answer = when {

            text.lowercase().contains("hello") ||
            text.lowercase().contains("hi") ->
                "Hello! Welcome to Mutebi Isaac AI. How can I help you today?"

            text.lowercase().contains("oli otya") ->
                "Gyendi! Nnyamba ntya leero?"

            text.lowercase().contains("luganda") ->
                "Gyendi! I am ready to communicate with you."

            else ->
                "Thank you for your message. I am Mutebi Isaac AI. My online AI connection still needs to be configured."
        }

        chat.add(Message(false, answer))

        speechEngine?.speak(
            answer,
            TextToSpeech.QUEUE_FLUSH,
            null,
            "ISAAC_AI"
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
            .padding(10.dp)
    ) {

        // MAIN WORKING DISPLAY

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),

            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {

            Text("🎙", fontSize = 48.sp)

            Text(
                text = when (currentTab) {
                    "Home" -> "Welcome"
                    "Chart" -> "Your Chart"
                    "History" -> "History"
                    else -> "Settings"
                },
                color = BrightGold,
                fontSize = 38.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = "Your AI Assistant is Ready",
                color = Gold,
                fontSize = 15.sp
            )

            Spacer(Modifier.height(22.dp))

            Box(
                modifier = Modifier
                    .size(100.dp)
                    .clip(CircleShape)
                    .border(1.dp, Gold, CircleShape)
                    .background(Panel),

                contentAlignment = Alignment.Center
            ) {
                Text(
                    "★",
                    color = BrightGold,
                    fontSize = 45.sp
                )
            }

            Spacer(Modifier.height(12.dp))

            Text(
                "Ready to assist you anytime, 24/7",
                color = Color.White,
                fontSize = 13.sp
            )

            Spacer(Modifier.height(18.dp))

            if (currentTab == "Home") {

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {

                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.78f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFFC49A50))
                            .padding(15.dp)
                    ) {
                        Text(
                            "You: Hello Isaac",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

            } else {

                Text(
                    "$currentTab workspace",
                    color = Gold,
                    fontSize = 18.sp
                )
            }
        }

        // CONVERSATION AND LIVING ROOM

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(185.dp),

            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            // AI CHAT

            Column(
                modifier = Modifier
                    .weight(1.15f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(18.dp))
                    .border(1.dp, Gold, RoundedCornerShape(18.dp))
                    .background(Color(0xFF090909))
                    .padding(9.dp)
            ) {

                Text(
                    "AI conversation",
                    color = Gold,
                    fontSize = 13.sp
                )

                Spacer(Modifier.height(6.dp))

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),

                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {

                    chat.takeLast(8).forEach { item ->

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (item.user) DarkGold
                                    else Color(0xFF19170F)
                                )
                                .padding(8.dp)
                        ) {

                            Text(
                                if (item.user) "You:" else "AI:",
                                color = BrightGold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                item.content,
                                color = Color.White,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // ISAAC LIVING ROOM

            Column(
                modifier = Modifier
                    .weight(0.85f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(18.dp))
                    .border(1.dp, Gold, RoundedCornerShape(18.dp))
                    .background(Color(0xFF21180F))
                    .padding(8.dp),

                horizontalAlignment = Alignment.CenterHorizontally
            ) {

                Text(
                    "Mutebi Isaac",
                    color = BrightGold,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF39291B)),

                    contentAlignment = Alignment.Center
                ) {

                    // Temporary character.
                    // The real 3D Isaac picture will be added separately.

                    Text(
                        "🤵🏿",
                        fontSize = 65.sp
                    )
                }

                Text(
                    "Online Now",
                    color = Color.Green,
                    fontSize = 11.sp
                )
            }
        }

        Spacer(Modifier.height(9.dp))

        // SEVEN SHORTCUTS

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

            shortcuts.forEach { shortcut ->

                Box(
                    modifier = Modifier
                        .padding(horizontal = 3.dp)
                        .size(48.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, Gold, CircleShape)
                        .background(Black)
                        .clickable {

                            chat.add(
                                Message(
                                    false,
                                    "${shortcut.second} shortcut selected."
                                )
                            )
                        },

                    contentAlignment = Alignment.Center
                ) {

                    Text(
                        shortcut.first,
                        color = BrightGold,
                        fontSize = 22.sp
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // MESSAGE INPUT

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .clip(RoundedCornerShape(32.dp))
                .border(1.5.dp, Gold, RoundedCornerShape(32.dp))
                .background(Color(0xFF090909))
                .padding(start = 15.dp, end = 5.dp),

            verticalAlignment = Alignment.CenterVertically
        ) {

            BasicTextField(
                value = input,

                onValueChange = {
                    input = it
                },

                modifier = Modifier.weight(1f),

                singleLine = true,

                textStyle = androidx.compose.ui.text.TextStyle(
                    color = Color.White,
                    fontSize = 16.sp
                ),

                decorationBox = { field ->

                    if (input.isEmpty()) {
                        Text(
                            "Type here...",
                            color = Gold,
                            fontSize = 17.sp
                        )
                    }

                    field()
                }
            )

            // MICROPHONE

            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(DarkGold)
                    .clickable {

                        if (
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                        ) {
                            startVoice()
                        } else {
                            microphonePermission.launch(
                                Manifest.permission.RECORD_AUDIO
                            )
                        }
                    },

                contentAlignment = Alignment.Center
            ) {
                Text("🎙", fontSize = 22.sp)
            }

            Spacer(Modifier.width(5.dp))

            // SEND BUTTON

            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Gold)
                    .clickable {
                        sendMessage()
                    },

                contentAlignment = Alignment.Center
            ) {
                Text(
                    "➤",
                    color = Black,
                    fontSize = 22.sp
                )
            }
        }

        if (listening) {
            Text(
                "Listening... Speak now",
                color = BrightGold,
                fontSize = 11.sp
            )
        }

        Spacer(Modifier.height(8.dp))

        // BOTTOM NAVIGATION

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .border(
                    0.5.dp,
                    Gold,
                    RoundedCornerShape(8.dp)
                ),

            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {

            listOf(
                "Home",
                "Chart",
                "History",
                "Settings"
            ).forEach { tab ->

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable {
                            currentTab = tab
                        },

                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {

                    Text(
                        tab,

                        color = if (currentTab == tab) {
                            BrightGold
                        } else {
                            Gold
                        },

                        fontSize = 13.sp,

                        fontWeight = if (currentTab == tab) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Normal
                        }
                    )

                    Spacer(Modifier.height(3.dp))

                    Box(
                        modifier = Modifier
                            .width(45.dp)
                            .height(2.dp)
                            .background(
                                if (currentTab == tab) {
                                    BrightGold
                                } else {
                                    Color.Transparent
                                }
                            )
                    )
                }
            }
        }
    }
}
