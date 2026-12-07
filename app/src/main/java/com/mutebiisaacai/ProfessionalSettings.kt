package com.mutebi.isaacai

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class IsaacSetting(
    val key: String,
    val title: String,
    val description: String,
    val defaultEnabled: Boolean = false
)

private data class IsaacSettingGroup(
    val name: String,
    val items: List<IsaacSetting>
)

private fun isaacSettingGroup(
    name: String,
    prefix: String,
    rows: List<Pair<String, String>>,
    enabledByDefault: Set<Int> = emptySet()
): IsaacSettingGroup = IsaacSettingGroup(
    name = name,
    items = rows.mapIndexed { index, row ->
        IsaacSetting(
            key = "${prefix}_${(index + 1).toString().padStart(2, '0')}",
            title = row.first,
            description = row.second,
            defaultEnabled = index + 1 in enabledByDefault
        )
    }
)

private fun isaacSettingGroups(): List<IsaacSettingGroup> {
    val application = listOf(
        "Automatic conversation saving" to "Save conversations locally on this device.",
        "Restore last workspace" to "Return to the workspace you last used.",
        "Start on Home" to "Open the Home workspace when the app starts.",
        "Confirm application exit" to "Ask before leaving the application.",
        "Keep screen awake" to "Keep the display awake while Isaac is actively working.",
        "Background refresh" to "Allow eligible content to refresh in the background.",
        "Task completion notifications" to "Show a notification when a task finishes.",
        "Error notifications" to "Show a notification when an operation needs attention.",
        "News update notifications" to "Notify when the updates page refreshes.",
        "Reminder notifications" to "Allow reminders created inside the app.",
        "Sound feedback" to "Play short sounds for important app events.",
        "Vibration feedback" to "Use vibration for important interactions.",
        "Haptic feedback" to "Use supported touch feedback on controls.",
        "Compact navigation" to "Use a more compact navigation layout.",
        "Reduce animations" to "Prefer simpler transitions to save resources.",
        "Battery saver" to "Reduce optional background activity.",
        "Data saver" to "Reduce optional network loading.",
        "Wi-Fi only downloads" to "Prefer Wi-Fi for large downloads.",
        "Clean temporary files" to "Allow safe temporary-file cleanup.",
        "Storage warnings" to "Warn when available device storage is low.",
        "Export conversations" to "Allow conversations to be exported when requested.",
        "Import conversations" to "Allow supported conversation backups to be imported.",
        "Back up preferences" to "Include application preferences in a backup.",
        "Restore preferences" to "Allow preferences to be restored from a backup.",
        "Remember selected language" to "Keep your preferred language between sessions.",
        "Remember selected AI model" to "Keep the selected provider model when supported.",
        "Application lock" to "Require device authentication before opening protected areas.",
        "Biometric unlock" to "Use biometrics when the device supports them.",
        "PIN fallback" to "Allow the device's secure PIN as a biometric fallback.",
        "Hide sensitive previews" to "Hide private content in app previews where possible.",
        "Clipboard protection" to "Avoid exposing sensitive copied content in app previews.",
        "Clear clipboard on exit" to "Clear app-copied text when leaving a protected session.",
        "Automatic lock timeout" to "Use an inactivity timeout for protected app areas.",
        "Hide content in Recents" to "Reduce sensitive content shown in Android's Recents screen.",
        "Diagnostic reports" to "Keep technical diagnostics that help investigate errors.",
        "Anonymous usage metrics" to "Allow anonymous feature-use measurements.",
        "Retry network requests" to "Retry temporary connection failures.",
        "Offline fallback" to "Use available offline responses when the network is unavailable.",
        "Automatic reconnection" to "Retry a disconnected provider connection.",
        "Network timeout alerts" to "Explain when a request takes too long.",
        "Open links inside Isaac" to "Prefer the built-in research view for supported links.",
        "Prefer external browser" to "Prefer a browser app when a task explicitly asks for it.",
        "Confirm external app launch" to "Show a brief confirmation before opening another app.",
        "Show app launch status" to "Display whether Android accepted an app launch request.",
        "Remember last opened app" to "Keep the last selected app available as a shortcut.",
        "Check for application updates" to "Check for updates when an update source is configured.",
        "Notify about application updates" to "Show update notices when available.",
        "Accessibility hints" to "Show short explanations for accessibility controls.",
        "Large touch targets" to "Prefer larger controls for easier tapping.",
        "One-handed layout" to "Prefer controls that are easier to reach with one hand.",
        "Restore default preferences" to "Show a reset option for application preferences."
    )

    val ai = listOf(
        "Natural-language understanding" to "Interpret requests by meaning rather than exact wording.",
        "Spelling correction" to "Allow correction of obvious typing and speech-recognition mistakes.",
        "Slang understanding" to "Interpret common informal expressions and abbreviations.",
        "Conversation context" to "Use recent conversation context when answering.",
        "Long-term task mode" to "Allow supported multi-step tasks to continue across many actions.",
        "Adaptive task planning" to "Re-plan after observing the result of each action.",
        "Automatic task recovery" to "Retry recoverable task failures without asking unnecessarily.",
        "Retry temporary failures" to "Retry temporary network and page-loading failures.",
        "Re-plan after failed actions" to "Choose another safe route when an action fails.",
        "Verify task completion" to "Check visible evidence before reporting a task as complete.",
        "Observe after actions" to "Read the available screen after important actions.",
        "Single-action planning" to "Choose one next action at a time for reliable execution.",
        "Task progress updates" to "Show meaningful progress while a long task runs.",
        "Quiet task status" to "Reduce repeated status messages during execution.",
        "Extended task cycles" to "Permit longer supported tasks before reaching a cycle limit.",
        "Smart retry limits" to "Limit retries to avoid endless loops.",
        "Wait for pages to load" to "Allow pages time to finish loading before the next action.",
        "Smart button matching" to "Match close variations of visible button labels.",
        "Read visible screen text" to "Use text exposed by Android accessibility services.",
        "Split-screen awareness" to "Inspect available app windows when Android exposes them.",
        "Installed-app navigation" to "Open and navigate supported installed applications.",
        "Browser research" to "Use a browser for requested research tasks.",
        "Summarize search results" to "Summarize relevant search results when readable.",
        "Verify information sources" to "Prefer evidence that can be checked against a source.",
        "Compare search results" to "Compare multiple sources before drawing conclusions.",
        "Prefer first relevant result" to "Use the first relevant result when the request asks for it.",
        "Video navigation" to "Navigate supported video pages and visible video controls.",
        "Image understanding" to "Use image-analysis capability when an image model is connected.",
        "PDF understanding" to "Read PDF text when an available extractor supports it.",
        "Document summarization" to "Summarize accessible document text.",
        "Code generation" to "Enable code-writing workflows when a coding model is connected.",
        "Code explanation" to "Explain code in clear, practical language.",
        "Code debugging" to "Help identify and repair code errors.",
        "Code formatting" to "Format generated code consistently.",
        "Image generation" to "Enable image-generation workflows when an image provider is connected.",
        "Image editing" to "Enable image editing when an image provider is connected.",
        "Improve image prompts" to "Help turn short image requests into clear prompts.",
        "Automatic language detection" to "Detect the language used in a message when possible.",
        "Luganda speech input" to "Request Luganda recognition from the installed speech service.",
        "Luganda responses" to "Allow Luganda answers when the model understands the request.",
        "English speech input" to "Request English recognition from the installed speech service.",
        "Mixed Luganda-English" to "Allow natural Luganda and English in the same request.",
        "Voice input" to "Allow spoken instructions through Android speech recognition.",
        "Voice responses" to "Read assistant responses aloud using Android text-to-speech.",
        "Gentle voice mode" to "Prefer slower, calmer speech with natural pacing.",
        "Speak final answers only" to "Avoid reading internal progress messages aloud.",
        "Natural speech pauses" to "Prefer shorter spoken sections and calmer pacing.",
        "AI model fallback" to "Allow a configured backup model when the main model fails.",
        "Model availability checks" to "Check whether the selected model is reachable.",
        "Provider diagnostics" to "Show useful connection diagnostics when an AI provider fails."
    )

    val display = listOf(
        "Show Working Space border" to "Show or hide the main Working Space boundary.",
        "Show conversation border" to "Show or hide the conversation panel boundary.",
        "Show panel dividers" to "Show separators between major app sections.",
        "Rounded panel corners" to "Use rounded corners on supported panels.",
        "Panel shadows" to "Use subtle shadows to separate panels.",
        "Compact cards" to "Reduce spacing inside cards and panels.",
        "Show icons" to "Show icons beside supported controls.",
        "Show labels" to "Show text labels beside supported icons.",
        "Show status indicators" to "Show connection and activity indicators.",
        "High-contrast text" to "Increase contrast for easier reading.",
        "Larger text" to "Prefer larger text in supported areas.",
        "Bold headings" to "Use stronger headings in supported screens.",
        "Reduce motion" to "Reduce optional movement and transitions.",
        "Subtle animations" to "Allow small interface animations.",
        "Show workspace background" to "Show the selected Working Space background.",
        "Dim background image" to "Apply a dark overlay over background images.",
        "Show dock labels" to "Show labels for supported dock shortcuts.",
        "Show bottom navigation" to "Show the bottom navigation row.",
        "Show workspace title" to "Show the current Working Space title.",
        "Show message timestamps" to "Show message times when available.",
        "Show copy controls" to "Show convenient copy actions for responses.",
        "Show task progress badge" to "Show the current task progress indicator.",
        "Show updates badge" to "Show an indicator when updates are available.",
        "Show app status" to "Show connection and accessibility status.",
        "Custom border colour" to "Allow a custom accent colour for supported boundaries."
    )

    return listOf(
        isaacSettingGroup("Application", "app", application, setOf(1, 2, 3, 7, 8, 16, 17, 20, 25, 36, 37, 38, 39, 41, 46, 47, 48, 49)),
        isaacSettingGroup("AI Intelligence", "ai", ai, setOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46)),
        isaacSettingGroup("Phone Display", "display", display, setOf(1, 2, 3, 4, 7, 8, 9, 10, 13, 14, 15, 16, 17, 18, 19, 21, 22, 24, 25))
    )
}

@Composable
fun IsaacProfessionalSettingsScreen(
    speechRate: Float,
    onSpeechRateChange: (Float) -> Unit,
    inputLanguage: String,
    onInputLanguageChange: (String) -> Unit,
    responseLanguage: String,
    onResponseLanguageChange: (String) -> Unit,
    accentColorName: String,
    onAccentColorChange: (String) -> Unit,
    borderWidth: Float,
    onBorderWidthChange: (Float) -> Unit,
    cornerRadius: Float,
    onCornerRadiusChange: (Float) -> Unit,
    onDisplaySettingChanged: (String, Boolean) -> Unit,
    onBack: () -> Unit,
    onWorkingSpaceSettings: () -> Unit,
    onMakeHome: () -> Unit,
    onClearHistory: () -> Unit,
    onOpenMetaTrader: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onTestEyes: () -> Unit,
    onTestScroll: () -> Unit
) {
    val context = LocalContext.current
    val preferences = remember {
        context.getSharedPreferences("isaac_professional_settings", Context.MODE_PRIVATE)
    }
    val groups = remember { isaacSettingGroups() }
    val values = remember { mutableStateMapOf<String, Boolean>() }
    var selectedGroup by remember { mutableStateOf("Application") }
    var search by remember { mutableStateOf("") }

    LaunchedEffect(groups) {
        groups.flatMap { it.items }.forEach { item ->
            values[item.key] = preferences.getBoolean(item.key, item.defaultEnabled)
        }
    }

    val activeGroup = groups.first { it.name == selectedGroup }
    val visibleItems = activeGroup.items.filter { item ->
        search.isBlank() ||
            item.title.contains(search, ignoreCase = true) ||
            item.description.contains(search, ignoreCase = true)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF050505))
            .padding(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("MUTEBI ISAAC AI", color = Color(0xFFFFD700), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("PROFESSIONAL SETTINGS", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = onBack,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))
            ) { Text("BACK") }
        }

        Spacer(Modifier.height(10.dp))
        TextField(
            value = search,
            onValueChange = { search = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("Search settings...") },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color(0xFF171717),
                unfocusedContainerColor = Color(0xFF171717),
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                cursorColor = Color(0xFFFFD700)
            )
        )

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            groups.forEach { group ->
                FilterChip(
                    selected = selectedGroup == group.name,
                    onClick = { selectedGroup = group.name; search = "" },
                    label = { Text("${group.name} · ${group.items.size}") }
                )
            }
        }

        if (selectedGroup == "AI Intelligence") {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF171717)),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(Modifier.padding(10.dp)) {
                    Text("VOICE & LANGUAGE", color = Color(0xFFFFD700), fontWeight = FontWeight.Bold)
                    Text("Speech speed · ${"%.2f".format(speechRate)}", color = Color.White, fontSize = 12.sp)
                    Slider(value = speechRate, onValueChange = onSpeechRateChange, valueRange = 0.65f..1.0f)
                    Text("Input language", color = Color.LightGray, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("Auto", "English", "Luganda").forEach { choice ->
                            FilterChip(selected = inputLanguage == choice, onClick = { onInputLanguageChange(choice) }, label = { Text(choice) })
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Text("Response language", color = Color.LightGray, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("Automatic", "English", "Luganda", "Bilingual").forEach { choice ->
                            FilterChip(selected = responseLanguage == choice, onClick = { onResponseLanguageChange(choice) }, label = { Text(choice) })
                        }
                    }
                    Text("Luganda recognition and speech depend on the speech service and voice installed on this phone.", color = Color.LightGray, fontSize = 10.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (selectedGroup == "Phone Display") {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF171717)),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(Modifier.padding(10.dp)) {
                    Text("BOUNDARIES & APPEARANCE", color = Color(0xFFFFD700), fontWeight = FontWeight.Bold)
                    Text("Boundary colour", color = Color.LightGray, fontSize = 12.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("Gold", "Cyan", "Green", "Purple", "Orange", "White").forEach { choice ->
                            FilterChip(selected = accentColorName == choice, onClick = { onAccentColorChange(choice) }, label = { Text(choice) })
                        }
                    }
                    Text("Boundary thickness · ${"%.1f".format(borderWidth)} dp", color = Color.White, fontSize = 12.sp)
                    Slider(value = borderWidth, onValueChange = onBorderWidthChange, valueRange = 0f..5f)
                    Text("Panel corner radius · ${"%.0f".format(cornerRadius)} dp", color = Color.White, fontSize = 12.sp)
                    Slider(value = cornerRadius, onValueChange = onCornerRadiusChange, valueRange = 0f..28f)
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            items(visibleItems, key = { it.key }) { item ->
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF171717)),
                    shape = RoundedCornerShape(11.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(item.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(item.description, color = Color.LightGray, fontSize = 10.sp)
                        }
                        Switch(
                            checked = values[item.key] ?: item.defaultEnabled,
                            onCheckedChange = { enabled ->
                                values[item.key] = enabled
                                preferences.edit().putBoolean(item.key, enabled).apply()
                                if (selectedGroup == "Phone Display") onDisplaySettingChanged(item.key, enabled)
                            }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF171717)),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(Modifier.padding(9.dp)) {
                Text("QUICK CONTROLS", color = Color(0xFFFFD700), fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Button(onClick = onWorkingSpaceSettings, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("WORKSPACE", fontSize = 10.sp) }
                    Button(onClick = onMakeHome, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("HOME APP", fontSize = 10.sp) }
                    Button(onClick = onClearHistory, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("CLEAR CHAT", fontSize = 10.sp) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Button(onClick = onOpenMetaTrader, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("MT5", fontSize = 10.sp) }
                    Button(onClick = onOpenAccessibility, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("EYES + HANDS", fontSize = 10.sp) }
                    Button(onClick = onTestEyes, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("TEST EYES", fontSize = 10.sp) }
                    Button(onClick = onTestScroll, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("SCROLL", fontSize = 10.sp) }
                }
            }
        }
    }
}
