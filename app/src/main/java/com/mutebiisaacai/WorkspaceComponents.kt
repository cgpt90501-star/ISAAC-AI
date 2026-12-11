package com.mutebi.isaacai

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import android.widget.Toast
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
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

// MI AI WELCOME SPLASH
// ---------------------------------------------------------

@Composable
fun MIWelcomeSplash(onFinished: () -> Unit) {
    val motion = rememberInfiniteTransition(label = "mi_welcome_motion")
    val logoScale by motion.animateFloat(
        initialValue = 0.97f,
        targetValue = 1.035f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "logo_breathe"
    )
    val glowAlpha by motion.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.78f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100),
            repeatMode = RepeatMode.Reverse
        ),
        label = "logo_glow"
    )
    val dotOne by motion.animateFloat(
        initialValue = 0.28f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "loading_dot_one"
    )
    val dotTwo by motion.animateFloat(
        initialValue = 0.28f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650, delayMillis = 180), RepeatMode.Reverse),
        label = "loading_dot_two"
    )
    val dotThree by motion.animateFloat(
        initialValue = 0.28f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650, delayMillis = 360), RepeatMode.Reverse),
        label = "loading_dot_three"
    )
    LaunchedEffect(Unit) {
        delay(10_000L)
        onFinished()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF123D8B),
                        Color(0xFF071A42),
                        Color(0xFF020817)
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        // Subtle animated orbital rings give the welcome screen depth.
        Box(
            Modifier
                .size(310.dp)
                .graphicsLayer { alpha = glowAlpha * 0.55f }
                .border(1.dp, Color(0xFF168BFF), CircleShape)
        )
        Box(
            Modifier
                .size(270.dp)
                .border(1.dp, Color(0xFFD6AD45).copy(alpha = glowAlpha), CircleShape)
        )
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 25.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                "✦  MI AI  ✦",
                color = Color(0xFFFFD76B),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 4.sp
            )
            Spacer(Modifier.height(18.dp))
            Image(
                painter = painterResource(R.drawable.ic_isaac_launcher),
                contentDescription = "MI AI gold and blue emblem",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(176.dp)
                    .graphicsLayer {
                        scaleX = logoScale
                        scaleY = logoScale
                        shadowElevation = 24.dp.toPx() * glowAlpha
                    }
            )
            Spacer(Modifier.height(26.dp))
            Text(
                "WELCOME TO",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 3.sp
            )
            Spacer(Modifier.height(3.dp))
            Text(
                "MI AI",
                color = Color(0xFFFFD76B),
                fontSize = 42.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 3.sp
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "An AI bot created by Mutebi Isaac.",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Feel free to ask any question, and you'll receive a helpful answer.",
                color = Color(0xFFE3ECFF),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.height(27.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(dotOne, dotTwo, dotThree).forEach { alpha ->
                    Box(
                        Modifier
                            .size(11.dp)
                            .graphicsLayer {
                                this.alpha = alpha
                                scaleX = 0.85f + alpha * 0.35f
                                scaleY = 0.85f + alpha * 0.35f
                            }
                            .background(Color(0xFF42C8FF), CircleShape)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "PREPARING YOUR AI EXPERIENCE...",
                color = Color(0xFFB9D8FF),
                fontSize = 10.sp,
                letterSpacing = 1.5.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(34.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFFB98720))
                    .border(1.dp, Color(0xFFFFE39A), RoundedCornerShape(22.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "ONLY THE BEST IS GOOD ENOUGH.",
                    color = Color(0xFF08142D),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )
            }
        }
    }
}

// ---------------------------------------------------------
// LIVING ROOM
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

@Composable
fun RoomButton(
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

// WORKING SPACE SETTINGS POPUP
// ---------------------------------------------------------

data class WorkspaceExtraSetting(
    val category: String, val key: String, val title: String,
    val description: String, val defaultEnabled: Boolean = true
)

val workspaceExtraSettings = listOf(
    WorkspaceExtraSetting("Home display", "ws_home_brand", "Show Isaac branding", "Show the MUTEBI ISAAC AI heading."),
    WorkspaceExtraSetting("Home display", "ws_home_ready", "Show ready indicator", "Show the assistant readiness badge."),
    WorkspaceExtraSetting("Home display", "ws_home_clock", "Show live clock", "Show the local-time clock card."),
    WorkspaceExtraSetting("Home display", "ws_home_date", "Show date", "Show the date beneath the clock."),
    WorkspaceExtraSetting("Home display", "ws_home_greeting", "Show welcome greeting", "Show the personal greeting section."),
    WorkspaceExtraSetting("Home display", "ws_home_talk", "Show Talk to Isaac", "Show the main voice-command button."),
    WorkspaceExtraSetting("Home display", "ws_home_status", "Show status cards", "Show AI and phone-control status cards."),
    WorkspaceExtraSetting("Home display", "ws_home_tagline", "Show home tagline", "Show the short footer message."),
    WorkspaceExtraSetting("Workspace layout", "ws_border", "Show workspace border", "Show the outline around the main working area."),
    WorkspaceExtraSetting("Workspace layout", "ws_rounding", "Rounded workspace corners", "Use rounded corners on the working area."),
    WorkspaceExtraSetting("Workspace layout", "ws_compact_padding", "Compact workspace padding", "Give content more usable room."),
    WorkspaceExtraSetting("Workspace layout", "ws_menu", "Show workspace menu", "Show the three-dot workspace menu."),
    WorkspaceExtraSetting("Workspace layout", "ws_dock", "Show app dock", "Show pinned and installed app shortcuts."),
    WorkspaceExtraSetting("Workspace layout", "ws_bottom_nav", "Show bottom navigation", "Show Home, Chart, History and Settings."),
    WorkspaceExtraSetting("Workspace layout", "ws_composer", "Show message composer", "Show the text and voice command bar."),
    WorkspaceExtraSetting("Conversation", "ws_copy_controls", "Show copy controls", "Keep copy actions in the workspace menu."),
    WorkspaceExtraSetting("Conversation", "ws_task_status", "Show task progress", "Show active task and thinking indicators."),
    WorkspaceExtraSetting("Conversation", "ws_sender_labels", "Show sender labels", "Keep YOU and ISAAC labels visible."),
    WorkspaceExtraSetting("Conversation", "ws_compact_messages", "Compact message spacing", "Reduce vertical space between messages."),
    WorkspaceExtraSetting("Conversation", "ws_message_cards", "Use message cards", "Keep responses inside readable cards."),
    WorkspaceExtraSetting("Conversation", "ws_auto_scroll", "Auto-scroll responses", "Move to the newest response automatically."),
    WorkspaceExtraSetting("Conversation", "ws_keep_scroll", "Preserve scroll position", "Avoid jumping while older content is read.", false),
    WorkspaceExtraSetting("Conversation", "ws_input_hint", "Show input guidance", "Keep helpful guidance near the command field."),
    WorkspaceExtraSetting("Browser and media", "ws_research_upload", "Show research attachment button", "Allow files to be attached in research view."),
    WorkspaceExtraSetting("Browser and media", "ws_page_swipe", "Enable page swipe navigation", "Allow supported horizontal swipe navigation."),
    WorkspaceExtraSetting("Browser and media", "ws_browser_zoom", "Allow browser zoom", "Keep pinch zoom available in web content."),
    WorkspaceExtraSetting("Browser and media", "ws_page_title", "Show page title", "Show the current page title in the workspace."),
    WorkspaceExtraSetting("Browser and media", "ws_browser_controls", "Show browser controls", "Keep available browser controls visible."),
    WorkspaceExtraSetting("Browser and media", "ws_image_preview", "Show image previews", "Show available image previews in content."),
    WorkspaceExtraSetting("Browser and media", "ws_media_fit", "Fit media to workspace", "Prefer media sizing that uses the available panel."),
    WorkspaceExtraSetting("Accessibility and performance", "ws_large_targets", "Larger touch targets", "Prefer larger tap areas for supported controls."),
    WorkspaceExtraSetting("Accessibility and performance", "ws_reduce_motion", "Reduce motion", "Prefer reduced optional animation and movement.", false),
    WorkspaceExtraSetting("Accessibility and performance", "ws_confirm_launch", "Confirm app launches", "Request confirmation before opening an installed app.", false),
    WorkspaceExtraSetting("Accessibility and performance", "ws_quiet_status", "Quiet status messages", "Reduce repeated progress messages during tasks."),
    WorkspaceExtraSetting("Accessibility and performance", "ws_pause_refresh", "Pause background refresh", "Pause automatic updates while saving battery or data.", false)
)

@Composable
fun WorkingSpaceSettingsDialog(
    size: Int, onSizeChange: (Int) -> Unit,
    backgroundName: String, onBackgroundChange: (String) -> Unit,
    textColorName: String, onTextColorChange: (String) -> Unit,
    textSize: Int, onTextSizeChange: (Int) -> Unit,
    textStyle: String, onTextStyleChange: (String) -> Unit,
    backgroundImageUri: String, onChooseBackgroundImage: () -> Unit,
    onRemoveBackgroundImage: () -> Unit, backgroundDim: Float,
    onBackgroundDimChange: (Float) -> Unit,
    dataSaver: Boolean, onDataSaverChange: (Boolean) -> Unit,
    focusMode: Boolean, onFocusModeChange: (Boolean) -> Unit,
    showLivingRoom: Boolean, onShowLivingRoomChange: (Boolean) -> Unit,
    refreshInterval: String, onRefreshIntervalChange: (String) -> Unit,
    autoScrollResponses: Boolean, onAutoScrollResponsesChange: (Boolean) -> Unit,
    keepUpdatesOpen: Boolean, onKeepUpdatesOpenChange: (Boolean) -> Unit,
    showCopyControls: Boolean, onShowCopyControlsChange: (Boolean) -> Unit,
    showResearchUpload: Boolean, onShowResearchUploadChange: (Boolean) -> Unit,
    extendedScroll: Boolean, onExtendedScrollChange: (Boolean) -> Unit,
    advancedSettings: Map<String, Boolean>,
    onAdvancedSettingChange: (String, Boolean) -> Unit,
    onOpenDeviceCare: () -> Unit,
    onOpenLauncherStyle: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.88f),
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFF111827),
            border = androidx.compose.foundation.BorderStroke(1.dp, Gold.copy(alpha = 0.82f))
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("WORKING SPACE SETTINGS", color = Gold, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Only controls for your Working Space", color = Color.LightGray, fontSize = 10.sp)
                    }
                    Text("✕", color = Gold, fontSize = 22.sp, modifier = Modifier.clickable { onDismiss() }.padding(5.dp))
                }

                HorizontalDivider(color = GoldDark)
                Text("LAUNCHER STYLES", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text(
                    "Choose a full-screen launcher style. Each style keeps its own top-left three-dot settings menu and remembers its own display choices. Your normal Working Space and Trading workspace stay separate.",
                    color = Color(0xFFD5DEEC),
                    fontSize = 11.sp
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Button(
                        onClick = { onOpenLauncherStyle("IPHONE") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF294B79), contentColor = Color.White)
                    ) { Text("iPhone", fontWeight = FontWeight.Bold, fontSize = 11.sp) }
                    Button(
                        onClick = { onOpenLauncherStyle("SAMSUNG") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF245B55), contentColor = Color.White)
                    ) { Text("Samsung", fontWeight = FontWeight.Bold, fontSize = 11.sp) }
                    Button(
                        onClick = { onOpenLauncherStyle("PIXEL") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A5265), contentColor = Color.White)
                    ) { Text("Pixel", fontWeight = FontWeight.Bold, fontSize = 11.sp) }
                }

                HorizontalDivider(color = GoldDark)
                Text("WORKSPACE SIZE", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text("Display level " + size + " / 20", color = Color.White, fontSize = 11.sp)
                Slider(
                    value = size.toFloat(),
                    onValueChange = { onSizeChange(it.toInt().coerceIn(1, 20)) },
                    valueRange = 1f..20f,
                    steps = 18
                )

                HorizontalDivider(color = GoldDark)
                Text("APPEARANCE", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text("Working Space background", color = Color.LightGray, fontSize = 10.sp)
                SettingsChoiceRow(listOf("Black", "White", "Black and Gold", "Orange"), backgroundName, onBackgroundChange)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Button(
                        onClick = onChooseBackgroundImage,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Black)
                    ) { Text("Choose image", fontSize = 10.sp) }
                    if (backgroundImageUri.isNotBlank()) {
                        Button(
                            onClick = onRemoveBackgroundImage,
                            colors = ButtonDefaults.buttonColors(containerColor = GoldDark, contentColor = Gold)
                        ) { Text("Remove", fontSize = 10.sp) }
                    }
                }
                if (backgroundImageUri.isNotBlank()) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(76.dp).clip(RoundedCornerShape(10.dp)),
                        factory = { ctx -> ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageURI(Uri.parse(backgroundImageUri)) } },
                        update = { it.setImageURI(Uri.parse(backgroundImageUri)) }
                    )
                }
                Text("Background dim", color = Color.LightGray, fontSize = 10.sp)
                Slider(value = backgroundDim, onValueChange = onBackgroundDimChange, valueRange = 0f..0.75f)
                Text("Text colour", color = Color.LightGray, fontSize = 10.sp)
                SettingsChoiceRow(listOf("Black", "Green", "Orange", "White", "According to AI's responses"), textColorName, onTextColorChange)
                Text("Text size: " + textSize + " sp", color = Color.White, fontSize = 11.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(12, 14, 16, 18, 20, 24, 28).forEach { value ->
                        SettingsSmallChoice(value.toString(), textSize == value) { onTextSizeChange(value) }
                    }
                }
                SettingsChoiceRow(listOf("Bold", "Normal", "According to AI's responses"), textStyle, onTextStyleChange)

                HorizontalDivider(color = GoldDark)
                Text("WORKSPACE BEHAVIOUR", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                WorkspaceSettingSwitch("Data saver", "Reduce background loading", dataSaver, onDataSaverChange)
                WorkspaceSettingSwitch("Focus mode", "Hide extra panels while reading", focusMode, onFocusModeChange)
                WorkspaceSettingSwitch("Show Living Room", "Show or hide the avatar panel", showLivingRoom, onShowLivingRoomChange)
                WorkspaceSettingSwitch("Auto-scroll responses", "Move to the newest conversation message", autoScrollResponses, onAutoScrollResponsesChange)
                WorkspaceSettingSwitch("Keep Updates open", "Prevent horizontal gestures from closing Updates while scrolling", keepUpdatesOpen, onKeepUpdatesOpenChange)
                WorkspaceSettingSwitch("Show copy controls", "Keep copy actions available in the workspace menu", showCopyControls, onShowCopyControlsChange)
                WorkspaceSettingSwitch("Show research attachment", "Allow files to be attached in research view", showResearchUpload, onShowResearchUploadChange)
                WorkspaceSettingSwitch("Extended screen scrolling", "Use a longer swipe distance for phone navigation", extendedScroll, onExtendedScrollChange)
                Text("Updates refresh", color = Color.LightGray, fontSize = 10.sp)
                SettingsChoiceRow(listOf("Manual", "15 minutes", "30 minutes", "1 hour"), refreshInterval, onRefreshIntervalChange)

                Text("ADDITIONAL CONTROLS", color = Gold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                WorkspaceSettingSwitch(
                    "Confirm app launches",
                    "Ask before opening an installed app",
                    advancedSettings["ws_confirm_launch"] ?: false
                ) { onAdvancedSettingChange("ws_confirm_launch", it) }
                WorkspaceSettingSwitch(
                    "Reduce motion",
                    "Reduce optional movement and animation",
                    advancedSettings["ws_reduce_motion"] ?: false
                ) { onAdvancedSettingChange("ws_reduce_motion", it) }
                WorkspaceSettingSwitch(
                    "Larger touch targets",
                    "Make supported controls easier to tap",
                    advancedSettings["ws_large_targets"] ?: false
                ) { onAdvancedSettingChange("ws_large_targets", it) }
                WorkspaceSettingSwitch(
                    "Quiet status messages",
                    "Reduce repeated progress messages",
                    advancedSettings["ws_quiet_status"] ?: true
                ) { onAdvancedSettingChange("ws_quiet_status", it) }

                HorizontalDivider(color = GoldDark)
                Text("DEVICE CARE", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text("Battery, charging, app health, data use, permissions and connectivity tools.", color = Color.LightGray, fontSize = 10.sp)
                Button(
                    onClick = onOpenDeviceCare,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Black)
                ) { Text("OPEN DEVICE CARE", fontWeight = FontWeight.Bold) }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldDark, contentColor = Gold)
                ) { Text("CLOSE SETTINGS", fontWeight = FontWeight.Bold) }
            }
        }
    }
}
@Composable
fun WorkspaceSettingSwitch(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(description, color = Color.LightGray, fontSize = 10.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun RichResponseContent(
    content: String,
    textColor: Color,
    fontSize: Int,
    textWeight: FontWeight,
    onCopy: (String) -> Unit
) {
    val segments = remember(content) {
        val pattern = Regex("\\x60\\x60\\x60([A-Za-z0-9_+-]*)\\s*\\n([\\s\\S]*?)\\x60\\x60\\x60")
        val result = mutableListOf<Triple<Boolean, String, String>>()
        var cursor = 0
        pattern.findAll(content).forEach { match ->
            if (match.range.first > cursor) result.add(Triple(false, "", content.substring(cursor, match.range.first)))
            result.add(Triple(true, match.groupValues[1], match.groupValues[2]))
            cursor = match.range.last + 1
        }
        if (cursor < content.length) result.add(Triple(false, "", content.substring(cursor)))
        if (result.isEmpty()) result.add(Triple(false, "", content))
        result
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { (isCode, language, value) ->
            if (isCode) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF080808),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, GoldDark)
                ) {
                    Column(Modifier.padding(9.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(language.ifBlank { "CODE" }.uppercase(), color = Gold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text("COPY CODE", color = Gold, fontSize = 10.sp, modifier = Modifier.clickable { onCopy(value) }.padding(3.dp))
                        }
                        SelectionContainer {
                            Text(value.trimEnd(), color = Color(0xFFE8E8E8), fontSize = (fontSize - 1).coerceAtLeast(10).sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            } else if (value.isNotBlank()) {
                SelectionContainer {
                    Text(value, color = textColor, fontSize = fontSize.sp, fontWeight = textWeight)
                }
            }
        }
    }
}

@Composable
fun SettingsChoiceRow(
    choices: List<String>,
    selected: String,
    onSelect: (String) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        choices.forEach { choice ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (selected == choice) GoldDark
                        else Color(0xFF242424)
                    )
                    .clickable { onSelect(choice) }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = selected == choice,
                    onClick = { onSelect(choice) },
                    colors = RadioButtonDefaults.colors(
                        selectedColor = Gold,
                        unselectedColor = Color.LightGray
                    )
                )

                Text(
                    choice,
                    color = if (selected == choice) Gold else Color.White,
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
fun RowScope.SettingsSmallChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Gold else GoldDark)
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Black else Gold,
            fontWeight = FontWeight.Bold
        )
    }

}
