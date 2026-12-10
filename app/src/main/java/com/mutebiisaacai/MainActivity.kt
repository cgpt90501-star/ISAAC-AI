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

private val Gold = Color(0xFFFFD700)
private val Black = Color(0xFF050505)
private val DarkBox = Color(0xFF111111)
private val GoldDark = Color(0xFF332A13)

private const val GROQ_MODEL = "openai/gpt-oss-20b"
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
    val label: String,
    val action: () -> Unit
)

// ---------------------------------------------------------
// ACCESSIBILITY STATUS AND GESTURES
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
    down: Boolean,
    extended: Boolean = true
): Boolean {
    val width = resources.displayMetrics.widthPixels.toFloat()
    val height = resources.displayMetrics.heightPixels.toFloat()
    val x = width * 0.50f
    val startY = if (down) {
        height * if (extended) 0.92f else 0.78f
    } else {
        height * if (extended) 0.08f else 0.30f
    }
    val endY = if (down) {
        height * if (extended) 0.08f else 0.30f
    } else {
        height * if (extended) 0.92f else 0.78f
    }

    return performIsaacGesture(x, startY, x, endY, if (extended) 650L else 500L)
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
        publishNotificationAction(intent)

        setContent {
            MaterialTheme {
                var showWelcome by remember { mutableStateOf(true) }
                LaunchedEffect(Unit) {
                    delay(2800L)
                    showWelcome = false
                }
                Box(Modifier.fillMaxSize()) {
                    IsaacApp()
                    if (showWelcome) {
                        MIWelcomeSplash(onFinished = { showWelcome = false })
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        publishNotificationAction(intent)
    }

    private fun publishNotificationAction(intent: Intent?) {
        val sourceIntent = intent ?: return
        val action = sourceIntent.getStringExtra(IsaacNotificationListenerService.EXTRA_ACTION).orEmpty()
        val messageId = sourceIntent.getStringExtra(IsaacNotificationListenerService.EXTRA_MESSAGE_ID).orEmpty()
        if (action.isNotBlank() && messageId.isNotBlank()) {
            IsaacNotificationActionBus.post(IsaacNotificationAction(action, messageId))
            sourceIntent.removeExtra(IsaacNotificationListenerService.EXTRA_ACTION)
            sourceIntent.removeExtra(IsaacNotificationListenerService.EXTRA_MESSAGE_ID)
        }
    }
}

// ---------------------------------------------------------
// MI AI WELCOME SPLASH
// ---------------------------------------------------------

@Composable
private fun MIWelcomeSplash(onFinished: () -> Unit) {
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
        delay(2800L)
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

// WORKING SPACE SETTINGS POPUP
// ---------------------------------------------------------

private data class WorkspaceExtraSetting(
    val category: String, val key: String, val title: String,
    val description: String, val defaultEnabled: Boolean = true
)

private val workspaceExtraSettings = listOf(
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
private fun WorkingSpaceSettingsDialog(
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
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.92f),
            shape = RoundedCornerShape(12.dp), color = Color(0xFF171717),
            border = androidx.compose.foundation.BorderStroke(1.dp, Gold)
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(11.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("WORKING SPACE SETTINGS", color = Gold, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("✕", color = Gold, fontSize = 22.sp, modifier = Modifier.clickable { onDismiss() }.padding(5.dp))
                }
                HorizontalDivider(color = GoldDark)
                Spacer(Modifier.height(10.dp))
                Text("1. WORKSPACE SIZE · LEVEL $size / 20", color = Gold, fontWeight = FontWeight.Bold)
                Text("Choose how much room the Working Space receives.", color = Color.LightGray, fontSize = 11.sp)
                Text("Increase the workspace to level 20 for an expanded video and reading view.", color = Color.LightGray, fontSize = 11.sp)
                Slider(
                    value = size.toFloat(),
                    onValueChange = { onSizeChange(it.toInt().coerceIn(1, 20)) },
                    valueRange = 1f..20f,
                    steps = 18
                )
                Text("LEVEL $size / 20", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                Text("2. BACKGROUND COLOUR", color = Gold, fontWeight = FontWeight.Bold)
                SettingsChoiceRow(listOf("Black", "White", "Black and Gold", "Orange"), backgroundName, onBackgroundChange)
                Spacer(Modifier.height(8.dp))
                Text("3. PERSONAL BACKGROUND IMAGE", color = Gold, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onChooseBackgroundImage, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Black)) { Text("Choose image") }
                    if (backgroundImageUri.isNotBlank()) Button(onClick = onRemoveBackgroundImage, colors = ButtonDefaults.buttonColors(containerColor = GoldDark, contentColor = Gold)) { Text("Remove") }
                }
                if (backgroundImageUri.isNotBlank()) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(86.dp).clip(RoundedCornerShape(10.dp)),
                        factory = { ctx -> ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageURI(Uri.parse(backgroundImageUri)) } },
                        update = { it.setImageURI(Uri.parse(backgroundImageUri)) }
                    )
                }
                Text("Image brightness overlay", color = Color.LightGray, fontSize = 11.sp)
                Slider(value = backgroundDim, onValueChange = onBackgroundDimChange, valueRange = 0f..0.75f)
                Spacer(Modifier.height(8.dp))
                Text("4. TEXT APPEARANCE", color = Gold, fontWeight = FontWeight.Bold)
                SettingsChoiceRow(listOf("Black", "Green", "Orange", "White", "According to AI's responses"), textColorName, onTextColorChange)
                Text("Text size: $textSize sp", color = Color.White, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(12, 14, 16, 18, 20, 24, 28).forEach { value -> SettingsSmallChoice(value.toString(), textSize == value) { onTextSizeChange(value) } }
                }
                SettingsChoiceRow(listOf("Bold", "Normal", "According to AI's responses"), textStyle, onTextStyleChange)
                Spacer(Modifier.height(8.dp))
                Text("5. WORKSPACE BEHAVIOUR", color = Gold, fontWeight = FontWeight.Bold)
                WorkspaceSettingSwitch("Data saver", "Reduce background loading", dataSaver, onDataSaverChange)
                WorkspaceSettingSwitch("Focus mode", "Hide extra panels while reading", focusMode, onFocusModeChange)
                WorkspaceSettingSwitch("Show Living Room", "Show or hide the avatar panel", showLivingRoom, onShowLivingRoomChange)
                Text("6. UPDATES REFRESH", color = Gold, fontWeight = FontWeight.Bold)
                SettingsChoiceRow(listOf("Manual", "15 minutes", "30 minutes", "1 hour"), refreshInterval, onRefreshIntervalChange)
                Spacer(Modifier.height(8.dp))
                Text("7. MORE WORKING SPACE CONTROLS", color = Gold, fontWeight = FontWeight.Bold)
                WorkspaceSettingSwitch("Auto-scroll new responses", "Move to the newest conversation message", autoScrollResponses, onAutoScrollResponsesChange)
                WorkspaceSettingSwitch("Keep Updates open", "Prevent horizontal gestures from closing Updates while scrolling", keepUpdatesOpen, onKeepUpdatesOpenChange)
                WorkspaceSettingSwitch("Show copy controls", "Keep copy actions available in the Working Space menu", showCopyControls, onShowCopyControlsChange)
                WorkspaceSettingSwitch("Show Research attachment plus", "Show only a plus icon inside the browser/research view", showResearchUpload, onShowResearchUploadChange)
                WorkspaceSettingSwitch("Extended screen scrolling", "Use a longer swipe distance for phone navigation", extendedScroll, onExtendedScrollChange)
                Spacer(Modifier.height(12.dp))
                Text("8. DEVICE CARE", color = Gold, fontWeight = FontWeight.Bold)
                Text("Battery, charging, app health, data use, permissions and connectivity tools.", color = Color.LightGray, fontSize = 10.sp)
                Button(
                    onClick = onOpenDeviceCare,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Black)
                ) { Text("OPEN DEVICE CARE", fontWeight = FontWeight.Bold) }
                Spacer(Modifier.height(12.dp))
                Text("9. ADVANCED WORKSPACE CONTROLS · 35 SETTINGS", color = Gold, fontWeight = FontWeight.Bold)
                Text("Choose which parts of the workspace remain visible and how the panels behave.", color = Color.LightGray, fontSize = 10.sp)
                workspaceExtraSettings.groupBy { it.category }.forEach { (category, settings) ->
                    Spacer(Modifier.height(7.dp))
                    Text(category.uppercase(), color = Gold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    settings.forEach { setting ->
                        WorkspaceSettingSwitch(setting.title, setting.description, advancedSettings[setting.key] ?: setting.defaultEnabled) { enabled ->
                            onAdvancedSettingChange(setting.key, enabled)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Black)) {
                    Text("SAVE AND CLOSE", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun WorkspaceSettingSwitch(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(description, color = Color.LightGray, fontSize = 10.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun RichResponseContent(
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
private fun SettingsChoiceRow(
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
private fun RowScope.SettingsSmallChoice(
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

// ---------------------------------------------------------
// MAIN ISAAC APPLICATION
// ---------------------------------------------------------

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun IsaacApp() {
    val context = LocalContext.current
    val compactSplitWindow = LocalConfiguration.current.screenHeightDp < 360
    val coroutineScope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val preferences = remember {
        context.getSharedPreferences(
            "isaac_workspace_preferences",
            Context.MODE_PRIVATE
        )
    }
    val advancedWorkspaceSettings = remember { mutableStateMapOf<String, Boolean>() }
    val messageReaderPreferences = remember { context.getSharedPreferences("isaac_message_reader", Context.MODE_PRIVATE) }
    val messageReaderMessages by IsaacMessageReaderStore.messages.collectAsState()
    val communicationBrain = remember { Brain() }
    var messageReaderEnabled by remember { mutableStateOf(messageReaderPreferences.getBoolean("message_reader_enabled", false)) }
    var messageAnnouncementsEnabled by remember { mutableStateOf(messageReaderPreferences.getBoolean("message_reader_announcements", true)) }
    var messageAutoAcknowledgeEnabled by remember { mutableStateOf(messageReaderPreferences.getBoolean("message_auto_ack_enabled", false)) }
    var notificationAccessGranted by remember { mutableStateOf(false) }
    var pendingMessageReply by remember { mutableStateOf<IsaacIncomingMessage?>(null) }
    var pendingMessageReplyText by remember { mutableStateOf("") }
    var selectedMessageMediaUri by remember { mutableStateOf("") }
    var pendingAppLaunch by remember { mutableStateOf<InstalledApp?>(null) }
    LaunchedEffect(Unit) {
        IsaacMessageReaderStore.initialize(context)
        while (true) {
            notificationAccessGranted = if (Build.VERSION.SDK_INT >= 27) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.isNotificationListenerAccessGranted(
                    ComponentName(context, IsaacNotificationListenerService::class.java)
                )
            } else false
            delay(1200L)
        }
    }
    LaunchedEffect(messageReaderEnabled, messageAnnouncementsEnabled, messageAutoAcknowledgeEnabled) {
        messageReaderPreferences.edit()
            .putBoolean("message_reader_enabled", messageReaderEnabled)
            .putBoolean("message_reader_announcements", messageAnnouncementsEnabled)
            .putBoolean("message_auto_ack_enabled", messageAutoAcknowledgeEnabled)
            .apply()
    }
    LaunchedEffect(Unit) {
        workspaceExtraSettings.forEach { setting ->
            advancedWorkspaceSettings[setting.key] = preferences.getBoolean(setting.key, setting.defaultEnabled)
        }
    }

    var workspaceSize by remember {
        mutableIntStateOf(preferences.getInt("workspace_size", 4).coerceIn(1, 20))
    }
    var workspaceBackgroundUri by remember { mutableStateOf(preferences.getString("workspace_background_uri", "") ?: "") }
    var workspaceBackgroundDim by remember { mutableFloatStateOf(preferences.getFloat("workspace_background_dim", 0.35f).coerceIn(0f, 0.75f)) }
    var workspaceDataSaver by remember { mutableStateOf(preferences.getBoolean("workspace_data_saver", true)) }
    var workspaceFocusMode by remember { mutableStateOf(preferences.getBoolean("workspace_focus_mode", false)) }
    var showLivingRoomPanel by remember { mutableStateOf(preferences.getBoolean("workspace_show_living_room", true)) }
    var workspaceRefreshInterval by remember { mutableStateOf(preferences.getString("workspace_refresh_interval", "Manual") ?: "Manual") }
    var workspaceAutoScrollResponses by remember { mutableStateOf(preferences.getBoolean("workspace_auto_scroll_responses", true)) }
    var workspaceKeepUpdatesOpen by remember { mutableStateOf(preferences.getBoolean("workspace_keep_updates_open", true)) }
    var workspaceShowCopyControls by remember { mutableStateOf(preferences.getBoolean("workspace_show_copy_controls", true)) }
    var workspaceShowResearchUpload by remember { mutableStateOf(preferences.getBoolean("workspace_show_research_upload", true)) }
    var workspaceExtendedScroll by remember { mutableStateOf(preferences.getBoolean("workspace_extended_scroll", true)) }

    val settingsPreferences = remember { context.getSharedPreferences("isaac_professional_settings", Context.MODE_PRIVATE) }
    var voiceSpeechRate by remember { mutableFloatStateOf(settingsPreferences.getFloat("voice_speech_rate", 0.76f).coerceIn(0.55f, 1.0f)) }
    var voiceInputLanguage by remember { mutableStateOf(settingsPreferences.getString("voice_input_language", "Auto") ?: "Auto") }
    var responseLanguage by remember { mutableStateOf(settingsPreferences.getString("response_language", "Automatic") ?: "Automatic") }
    var displayAccentName by remember { mutableStateOf(settingsPreferences.getString("display_accent_color", "Gold") ?: "Gold") }
    var displayBorderWidth by remember { mutableFloatStateOf(settingsPreferences.getFloat("display_border_width", 1f).coerceIn(0f, 5f)) }
    var displayCornerRadius by remember { mutableFloatStateOf(settingsPreferences.getFloat("display_corner_radius", 16f).coerceIn(0f, 28f)) }
    var displayShowWorkspaceBorder by remember { mutableStateOf(settingsPreferences.getBoolean("display_01", true)) }
    var displayShowChatBorder by remember { mutableStateOf(settingsPreferences.getBoolean("display_02", true)) }
    val displayAccentColor = when (displayAccentName) {
        "Cyan" -> Color(0xFF00D9FF)
        "Green" -> Color(0xFF00C853)
        "Purple" -> Color(0xFFB388FF)
        "Orange" -> Color(0xFFFF8C00)
        "White" -> Color.White
        else -> Gold
    }

    var workspaceBackground by remember {
        mutableStateOf(
            preferences.getString(
                "workspace_background",
                "Black and Gold"
            ) ?: "Black and Gold"
        )
    }

    var workspaceTextColor by remember {
        mutableStateOf(
            preferences.getString(
                "workspace_text_color",
                "According to AI's responses"
            ) ?: "According to AI's responses"
        )
    }

    var workspaceTextSize by remember {
        mutableIntStateOf(
            preferences.getInt("workspace_text_size", 16).coerceIn(12, 28)
        )
    }

    var workspaceTextStyle by remember {
        mutableStateOf(
            preferences.getString(
                "workspace_text_style",
                "According to AI's responses"
            ) ?: "According to AI's responses"
        )
    }

    var showWorkspaceSettings by remember { mutableStateOf(false) }
    var showDeviceCare by remember { mutableStateOf(false) }
    var showWorkspaceMenu by remember { mutableStateOf(false) }
    var showUpdatesPage by remember { mutableStateOf(false) }
    var workingSpaceResponseMode by remember { mutableStateOf(false) }

    LaunchedEffect(
        workspaceSize,
        workspaceBackground,
        workspaceTextColor,
        workspaceTextSize, workspaceTextStyle, workspaceBackgroundUri,
        workspaceBackgroundDim, workspaceDataSaver, workspaceFocusMode,
        showLivingRoomPanel, workspaceRefreshInterval,
        workspaceAutoScrollResponses, workspaceKeepUpdatesOpen,
        workspaceShowCopyControls, workspaceShowResearchUpload, workspaceExtendedScroll
    ) {
        preferences.edit()
            .putInt("workspace_size", workspaceSize)
            .putString("workspace_background", workspaceBackground)
            .putString("workspace_text_color", workspaceTextColor)
            .putInt("workspace_text_size", workspaceTextSize)
            .putString("workspace_text_style", workspaceTextStyle)
            .putString("workspace_background_uri", workspaceBackgroundUri)
            .putFloat("workspace_background_dim", workspaceBackgroundDim)
            .putBoolean("workspace_data_saver", workspaceDataSaver)
            .putBoolean("workspace_focus_mode", workspaceFocusMode)
            .putBoolean("workspace_show_living_room", showLivingRoomPanel)
            .putString("workspace_refresh_interval", workspaceRefreshInterval)
            .putBoolean("workspace_auto_scroll_responses", workspaceAutoScrollResponses)
            .putBoolean("workspace_keep_updates_open", workspaceKeepUpdatesOpen)
            .putBoolean("workspace_show_copy_controls", workspaceShowCopyControls)
            .putBoolean("workspace_show_research_upload", workspaceShowResearchUpload)
            .putBoolean("workspace_extended_scroll", workspaceExtendedScroll)
            .apply()
    }

    fun selectedWorkspaceBackground(): Color {
        return when (workspaceBackground) {
            "White" -> Color.White
            "Orange" -> Color(0xFFFF8C00)
            "Black" -> Color.Black
            else -> DarkBox
        }
    }

    fun selectedWorkspaceTextColor(isAi: Boolean = false): Color {
        return when (workspaceTextColor) {
            "Black" -> Color.Black
            "Green" -> Color(0xFF00C853)
            "Orange" -> Color(0xFFFF8C00)
            "White" -> Color.White
            else -> if (isAi) Gold else Color.White
        }
    }

    fun selectedWorkspaceFontWeight(): FontWeight {
        return when (workspaceTextStyle) {
            "Bold" -> FontWeight.Bold
            "Normal" -> FontWeight.Normal
            else -> FontWeight.Normal
        }
    }

    val groqClient = remember {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    var input by remember { mutableStateOf("") }

    var workspace by remember {
        mutableStateOf(
            preferences.getString("last_workspace", "HOME") ?: "HOME"
        )
    }

    var workspaceTitle by remember {
        mutableStateOf(
            preferences.getString("last_workspace_title", "") ?: ""
        )
    }

    var workspaceInfo by remember {
        mutableStateOf(
            preferences.getString("last_workspace_info", "") ?: ""
        )
    }

    var workspaceUrl by remember {
        mutableStateOf(
            preferences.getString("last_workspace_url", "") ?: ""
        )
    }

    LaunchedEffect(
        workspace,
        workspaceTitle,
        workspaceInfo,
        workspaceUrl
    ) {
        if (workspace != "LIVING_ROOM") {
            preferences.edit()
                .putString("last_workspace", workspace)
                .putString("last_workspace_title", workspaceTitle)
                .putString("last_workspace_info", workspaceInfo)
                .putString("last_workspace_url", workspaceUrl)
                .apply()
        }
    }

    var isThinking by remember { mutableStateOf(false) }
    var livingRoomMode by remember { mutableStateOf("CONVERSATION") }
    var aiRequestCount by remember { mutableIntStateOf(0) }
    var voiceEnabled by remember { mutableStateOf(true) }
    var voiceResearchMode by remember { mutableStateOf(false) }
    var isListening by remember { mutableStateOf(false) }
    var voiceTranscript by remember { mutableStateOf("") }
    var researchQuery by remember { mutableStateOf("") }
    var researchExplanation by remember { mutableStateOf("") }
    var isResearchExplaining by remember { mutableStateOf(false) }
    var lampOn by remember { mutableStateOf(true) }
    var tvOn by remember { mutableStateOf(false) }
    var fanOn by remember { mutableStateOf(false) }
    var roomAction by remember { mutableStateOf("STANDING") }
    var roomEmotion by remember { mutableStateOf("NEUTRAL") }
    var uploadedFileName by remember { mutableStateOf("") }
    var uploadedFileContext by remember { mutableStateOf("") }
    var uploadedFileUri by remember { mutableStateOf<Uri?>(null) }
    var uploadedFileMimeType by remember { mutableStateOf("") }
    var openMediaPickerRequested by remember { mutableStateOf(false) }

    val videoCaptureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val capturedUri = result.data?.data
            if (capturedUri != null) {
                uploadedFileName = "Recorded video"
                uploadedFileUri = capturedUri
                uploadedFileMimeType = "video/*"
                uploadedFileContext = "Video captured and returned by the camera: $capturedUri"
                Toast.makeText(context, "Video returned to the Editing Studio.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Camera closed. If the recording was saved to Gallery, choose it from Files.", Toast.LENGTH_LONG).show()
            }
        }
    }

    var ttsReady by remember { mutableStateOf(false) }

    val tts = remember(context) {
        TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
        }
    }

    LaunchedEffect(tts, ttsReady, voiceSpeechRate, responseLanguage) {
        if (ttsReady) {
            val requestedLocale = when (responseLanguage) {
                "Luganda" -> Locale("lg", "UG")
                "Bilingual" -> Locale("en", "UG")
                else -> Locale.US
            }
            val languageResult = tts.setLanguage(requestedLocale)
            if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                languageResult == TextToSpeech.LANG_NOT_SUPPORTED
            ) tts.language = Locale.US
            tts.setSpeechRate(voiceSpeechRate.coerceIn(0.55f, 1.0f))
            tts.setPitch(0.98f)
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
                "scared", "afraid", "frightened",
                "worried", "terrified"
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
    var adaptiveTaskActive by remember { mutableStateOf(false) }
    val adaptiveTaskHistory = remember { mutableStateListOf<String>() }
    val taskOrchestrator = remember { TaskOrchestrator(TaskCheckpointStore(context)) }
    LaunchedEffect(Unit) {
        val savedTask = taskOrchestrator.restore()
        if (savedTask != null && (savedTask.status == GoalTaskStatus.ACTIVE || savedTask.status == GoalTaskStatus.PAUSED)) {
            if (savedTask.status == GoalTaskStatus.ACTIVE) taskOrchestrator.pause()
            taskName = savedTask.goal
            adaptiveTaskActive = true
            taskPaused = true
            taskSteps.clear()
            taskSteps.add("Saved adaptive task — resume to continue")
            adaptiveTaskHistory.clear()
            adaptiveTaskHistory.addAll(savedTask.history.mapIndexed { index, item ->
                "Restored action ${index + 1}: ${item.action}; " +
                    (if (item.succeeded) "succeeded" else "failed") +
                    if (item.detail.isBlank()) "" else "; ${item.detail}"
            })
        }
    }
    var currentTime by remember { mutableStateOf("") }
    var currentDate by remember { mutableStateOf("") }

    var installedAppOpener: ((String) -> Boolean)? = null
    var installedAppPackageResolver: ((String) -> String?)? = null

    var accessibilityEnabled by remember {
        mutableStateOf(isIsaacAccessibilityEnabled(context))
    }

    var accessibilityConnected by remember {
        mutableStateOf(IsaacAccessibilityService.instance != null)
    }

    LaunchedEffect(Unit) {
        while (true) {
            accessibilityEnabled = isIsaacAccessibilityEnabled(context)
            accessibilityConnected = IsaacAccessibilityService.instance != null
            delay(750L)
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val now = Date()

            currentTime = SimpleDateFormat(
                "h:mm",
                Locale.getDefault()
            ).format(now)

            currentDate = SimpleDateFormat(
                "EEEE, dd MMMM yyyy",
                Locale.getDefault()
            ).format(now)

            delay(30_000L)
        }
    }

    LaunchedEffect(messages.size, isThinking, taskRunning, workspaceAutoScrollResponses, advancedWorkspaceSettings["ws_auto_scroll"]) {
        val lastIndex = if (isThinking || taskRunning) {
            messages.size
        } else {
            (messages.size - 1).coerceAtLeast(0)
        }

        if (workspaceAutoScrollResponses &&
            advancedWorkspaceSettings["ws_auto_scroll"] != false &&
            advancedWorkspaceSettings["ws_keep_scroll"] != true &&
            lastIndex >= 0
        ) {
            if (advancedWorkspaceSettings["ws_reduce_motion"] == true) {
                chatState.scrollToItem(lastIndex)
            } else {
                chatState.animateScrollToItem(lastIndex)
            }
        }
    }

    fun reply(message: String) {
        if (advancedWorkspaceSettings["ws_quiet_status"] == true &&
            AdaptiveActionContract.isRoutineProgressMessage(message)
        ) return
        messages.add(Msg(message, false))
        if (workingSpaceResponseMode && message.isNotBlank()) {
            workspace = "INFO"
            workspaceTitle = "ISAAC RESPONSE"
            workspaceInfo = message
            workingSpaceResponseMode = false
        }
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
    // GROQ CONNECTION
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
            // This endpoint is used for plain-text/JSON planning, not remote
            // function execution. Explicitly disable provider tool dispatch.
            .put("tool_choice", "none")
            .put("temperature", 0.2)
            .put("max_tokens", maxTokens)
            .toString()

        val request = Request.Builder()
            .url(GROQ_URL)
            .addHeader("Authorization", "Bearer " + apiKey)
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        var lastError: Exception? = null
        for (attempt in 1..3) {
            try {
                return withContext(Dispatchers.IO) {
                    groqClient.newCall(request).execute().use { response ->
                        val responseBody = response.body?.string().orEmpty()
                        val root = try {
                            JSONObject(responseBody)
                        } catch (_: Exception) {
                            JSONObject()
                        }

                        if (!response.isSuccessful) {
                            val providerMessage = root.optJSONObject("error")
                                ?.optString("message")
                                ?.takeIf { it.isNotBlank() }
                            throw IllegalStateException(
                                providerMessage ?: ("Groq returned HTTP " + response.code + ".")
                            )
                        }

                        val choices = root.optJSONArray("choices")
                        if (choices == null || choices.length() == 0) {
                            val providerMessage = root.optJSONObject("error")
                                ?.optString("message")
                                ?.takeIf { it.isNotBlank() }
                            throw IllegalStateException(
                                providerMessage ?: "Groq returned no response choices. Check the selected model and provider response."
                            )
                        }

                        val message = choices.optJSONObject(0)?.optJSONObject("message") ?: JSONObject()
                        val content = message.optString("content").trim()
                        if (content.isNotBlank() && content != "null") {
                            content
                        } else {
                            // Some compatible providers return structured tool arguments
                            // instead of message.content. Treat the arguments as planner
                            // data only; MainActivity still validates every Android action.
                            val calls = message.optJSONArray("tool_calls")
                            val arguments = calls?.optJSONObject(0)
                                ?.optJSONObject("function")
                                ?.optString("arguments")
                                ?.trim()
                                .orEmpty()
                            if (arguments.isNotBlank()) {
                                arguments
                            } else {
                                throw IllegalStateException(
                                    "Groq returned an empty message and no usable tool arguments."
                                )
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                lastError = error
                val detail = error.message.orEmpty()
                val retryable = error is IOException ||
                    detail.contains("HTTP 500") ||
                    detail.contains("HTTP 502") ||
                    detail.contains("HTTP 503") ||
                    detail.contains("HTTP 504")
                if (!retryable || attempt == 3) throw error
                delay(700L * attempt)
            }
        }
        throw lastError ?: IllegalStateException("Groq request failed without an error detail.")
    }

    fun openNotificationListenerSettings() {
        try {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Toast.makeText(context, "Notification access settings are unavailable on this device.", Toast.LENGTH_LONG).show()
        }
    }

    fun readIncomingMessage(message: IsaacIncomingMessage) {
        val content = message.text.ifBlank { "This notification from " + message.appName + " did not include a readable message preview." }
        val spoken = "Boss, a message from " + message.sender + " on " + message.appName + ". " + content
        reply(spoken)
        speakIsaac(spoken)
        IsaacMessageReaderStore.markRead(context, message.id)
    }

    fun explainIncomingMessage(message: IsaacIncomingMessage) {
        coroutineScope.launch {
            val source = message.text.ifBlank {
                "The notification from " + message.appName + " did not include a readable text preview."
            }
            val explanation = try {
                val request = JSONArray()
                    .put(JSONObject().put("role", "system").put("content", "Explain the supplied phone notification clearly and simply. Identify what it means, any requested action, dates or deadlines, and anything the user should be careful about. Do not invent details. Speak naturally and address the user as boss."))
                    .put(JSONObject().put("role", "user").put("content", "App: " + message.appName + "\\nSender: " + message.sender + "\\nNotification: " + source))
                requestGroqResponse(request, maxTokens = 520)
            } catch (_: Exception) {
                "I can read the notification, but I cannot generate a fuller explanation without an internet connection. The available information says: " + source
            }
            val spoken = "Boss, let me explain it. " + explanation
            reply(spoken)
            speakIsaac(spoken)
            IsaacMessageReaderStore.markRead(context, message.id)
            messageReaderPreferences.edit().remove("voice_context_message_id").apply()
        }
    }

    fun preparePoliteReply(target: IsaacIncomingMessage, userIntent: String) {
        coroutineScope.launch {
            val fallback = if (Regex("(?i)\\b(busy|occupied|cannot talk|can't talk|not free)\\b").containsMatchIn(userIntent)) {
                "Hello, I’m a little busy at the moment. I’ll get back to you as soon as I can. Thank you for understanding."
            } else {
                userIntent.trim().let { if (it.endsWith(".") || it.endsWith("!") || it.endsWith("?")) it else "$it." }
            }
            val draft = try {
                val request = JSONArray()
                    .put(JSONObject().put("role", "system").put("content", "Rewrite the user's intended reply as a concise, natural, polite message suitable for WhatsApp, Gmail, or another messaging app. Preserve the user's meaning and facts. Do not add promises, dates, explanations, or personal details that the user did not provide. Return only the message text."))
                    .put(JSONObject().put("role", "user").put("content", "Recipient: " + target.sender + "\\nUser's intended reply: " + userIntent))
                requestGroqResponse(request, maxTokens = 180).trim().trim('"').ifBlank { fallback }
            } catch (_: Exception) {
                fallback
            }
            pendingMessageReply = target
            pendingMessageReplyText = draft
            val prompt = "Boss, I prepared a polite reply to " + target.sender + ": " + draft +
                ". Say 'send it' to send, or 'cancel reply' to discard it."
            reply(prompt)
            speakIsaac(prompt)
        }
    }

    fun processCommunicationCommand(command: String) {
        coroutineScope.launch {
            val decision = communicationBrain.think(
                BrainRequest(
                    instruction = command,
                    lastMessages = messageReaderMessages.take(5).map {
                        it.appName + " / " + it.sender + ": " + it.text
                    }
                )
            )
            when (decision.intent) {
                BrainIntent.READ_MESSAGES -> {
                    val unread = IsaacMessageReaderStore.messages.value.filter { !it.isRead }
                    val targets = if (command.contains("all", true) || command.contains("messages", true)) unread.take(8)
                        else listOfNotNull(unread.firstOrNull() ?: IsaacMessageReaderStore.messages.value.firstOrNull())
                    if (targets.isEmpty()) {
                        val message = "Boss, you have no unread message previews at the moment."
                        reply(message)
                        speakIsaac(message)
                    } else {
                        val spokenMessages = targets.joinToString(". ") { item ->
                            "From " + item.sender + " on " + item.appName + ": " +
                                item.text.ifBlank { "No readable preview was supplied." }
                        }
                        val spoken = "Boss, here are your messages. " + spokenMessages
                        reply(spoken)
                        speakIsaac(spoken)
                        targets.forEach { IsaacMessageReaderStore.markRead(context, it.id) }
                        val remaining = (unread.size - targets.size).coerceAtLeast(0)
                        if (remaining > 0) {
                            val note = "Boss, I have read " + targets.size + " messages. You have " + remaining + " more unread messages."
                            reply(note)
                        }
                    }
                }
                BrainIntent.SUMMARIZE_MESSAGES -> {
                    val unread = IsaacMessageReaderStore.messages.value.filter { !it.isRead }.take(20)
                    if (unread.isEmpty()) {
                        val message = "Boss, there are no unread message previews to summarize."
                        reply(message)
                        speakIsaac(message)
                    } else {
                        val sourceText = unread.joinToString("\n") {
                            "App: " + it.appName + " | Sender: " + it.sender + " | Message: " + it.text
                        }
                        try {
                            val summaryRequest = JSONArray()
                                .put(JSONObject().put("role", "system").put("content", "Summarize the supplied phone notification previews accurately. Group by sender or app, identify questions and clear action items, do not invent missing context, and state when a notification has no message preview. Address the user as boss."))
                                .put(JSONObject().put("role", "user").put("content", sourceText))
                            val summary = requestGroqResponse(summaryRequest, maxTokens = 420)
                            reply(summary)
                            speakIsaac(summary)
                        } catch (_: Exception) {
                            val localSummary = "Boss, you have " + unread.size + " unread notification previews. " +
                                unread.take(5).joinToString(". ") { it.appName + ", " + it.sender + ": " + it.text.take(100) }
                            reply(localSummary)
                            speakIsaac(localSummary)
                        }
                    }
                }
                BrainIntent.REPLY_MESSAGE -> {
                    val target = IsaacMessageReaderStore.latestUnread()
                        ?: IsaacMessageReaderStore.messages.value.firstOrNull()
                    if (target == null) {
                        reply("Boss, I cannot find a recent message to reply to.")
                    } else if (!target.canReply) {
                        reply("Boss, " + target.appName + " did not provide a supported quick-reply action for this notification. I will not open the app or send anything without your direction.")
                    } else {
                        val draft = command.replace(
                            Regex("(?i)^(please\\s+)?(tell him|tell her|reply(?:\\s+to\\s+[^,]+)?|send him|send her)(?:\\s+that)?[,:; ]*"),
                            ""
                        ).trim()
                        pendingMessageReply = target
                        pendingMessageReplyText = draft
                        if (draft.isBlank()) {
                            reply("Boss, what would you like me to tell " + target.sender + "?")
                        } else {
                            val prompt = "Boss, I prepared this reply to " + target.sender + ": " + draft + ". Say 'send it' to send, or 'cancel reply' to discard it."
                            reply(prompt)
                            speakIsaac(prompt)
                        }
                    }
                }
                BrainIntent.PLAY_MEDIA -> {
                    val media = IsaacMessageReaderStore.latestWithMedia()
                    if (media == null) {
                        val message = "Boss, I cannot find a video attachment that Android has made available to Second Self. Some apps show only a video notification preview, not the actual video file."
                        reply(message)
                        speakIsaac(message)
                    } else {
                        selectedMessageMediaUri = media.mediaUri
                        workspace = "MESSAGE_MEDIA"
                        reply("Boss, I am opening the accessible video in your Working Space.")
                        speakIsaac("Boss, I am preparing the video in your Working Space.")
                    }
                }
                else -> Unit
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
                    You are MUTEBI ISAAC AI, a helpful and intelligent Android assistant created by Mutebi Isaac.
                    Speak naturally, clearly, respectfully and helpfully.
                    Give practical answers and remember the conversation context.
                    You are running inside an Android application.
                    You cannot directly see the phone screen unless the application provides screen text.
                    Never claim that you have seen an image, read a PDF, opened a page, clicked something or completed an action unless the application actually provides that information or confirms the action.
                    Understand natural language, different ways of expressing the same request, common spelling mistakes and voice recognition mistakes.
                    Understand words such as click, tap, press and select as possible ways of requesting a screen interaction.
                    If the user provides a file, use the supplied file information or extracted text when available.
                    If the application cannot read the contents of a particular image, PDF or file, explain that limitation honestly.
                    Do not pretend to have read it.
                    You are currently using a model that may have limitations.
                    Do the useful work that is possible.
                    Explain when a task needs capabilities that are not currently available.
                    The application can execute task-planner commands only when the user requests a task requiring multiple phone actions.
                    Do not return task commands for ordinary conversation.
                    The user's emotional state may be described as: $roomEmotion.
                    Respond with appropriate empathy without mentioning this internal label.
                    The app owner is Mutebi Isaac.
                    The application is called MUTEBI ISAAC AI.
                    """.trimIndent() + "\n" + when (responseLanguage) {
                        "Luganda" -> "Answer naturally in Luganda. For research, form accurate English search terms when useful, then explain the findings in Luganda."
                        "English" -> "Answer in clear English."
                        "Bilingual" -> "Use natural Luganda and English together when it helps the user understand."
                        else -> "Detect the language of the user's latest message and reply in that language. If the user speaks Luganda, research in English when useful and explain in Luganda."
                    }
                )
        )

        if (uploadedFileName.isNotBlank()) {
            conversation.put(
                JSONObject()
                    .put("role", "system")
                    .put(
                        "content",
                        "User-selected file: $uploadedFileName\nAvailable file information:\n$uploadedFileContext"
                    )
            )
        }

        messages.toList().takeLast(24).forEach { message ->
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
                message.contains("model does not exist", true) ||
                message.contains("invalid model", true) ->
                "The selected Groq AI model is unavailable. Please check the model ID in the application."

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
    // EXTERNAL APPLICATIONS AND PHONE ACTIONS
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
                val metrics = context.resources.displayMetrics
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                val splitBounds = if (metrics.heightPixels >= metrics.widthPixels) Rect(0, 0, metrics.widthPixels, metrics.heightPixels / 2) else Rect(metrics.widthPixels / 2, 0, metrics.widthPixels, metrics.heightPixels)
                val options = ActivityOptions.makeBasic().setLaunchBounds(splitBounds)
                context.startActivity(launchIntent, options.toBundle())
                reply("Asking Android to open $appName beside Isaac. Split-screen depends on Android and the app being opened.")
                true
            }
        } catch (e: Exception) {
            val fallbackIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (fallbackIntent != null) {
                try {
                    fallbackIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(fallbackIntent)
                    reply("Split-screen could not be started. Opened $appName normally; Isaac's Accessibility Service can still observe supported screen text and controls if enabled.")
                    true
                } catch (fallbackError: Exception) {
                    reply("There was a problem opening $appName: ${fallbackError.localizedMessage ?: "Unknown error"}")
                    false
                }
            } else {
                reply("There was a problem opening $appName: ${e.localizedMessage ?: "Unknown error"}")
                false
            }
        }
    }

    fun launchDiscoveredAppNow(app: InstalledApp): Boolean {
        return try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(app.packageName)
                ?: Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    component = app.componentName
                }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

            val metrics = context.resources.displayMetrics
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            val splitBounds = if (metrics.heightPixels >= metrics.widthPixels) Rect(0, 0, metrics.widthPixels, metrics.heightPixels / 2) else Rect(metrics.widthPixels / 2, 0, metrics.widthPixels, metrics.heightPixels)
                val options = ActivityOptions.makeBasic().setLaunchBounds(splitBounds)
            context.startActivity(launchIntent, options.toBundle())
            reply("Asking Android to open ${app.label} beside Isaac. Split-screen depends on Android and the app.")
            true
        } catch (e: Exception) {
            try {
                val fallbackIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    component = app.componentName
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
                reply("Split-screen could not be started. Opened ${app.label} normally; Isaac's Accessibility Service can still observe supported screen text and controls if enabled.")
                true
            } catch (fallbackError: Exception) {
                reply("There was a problem opening ${app.label}: ${fallbackError.localizedMessage ?: "Unknown error"}")
                false
            }
        }
    }

    fun openDiscoveredApp(app: InstalledApp): Boolean {
        if (advancedWorkspaceSettings["ws_confirm_launch"] == true) {
            pendingAppLaunch = app
            return true
        }
        return launchDiscoveredAppNow(app)
    }
    fun openChrome(
        url: String = "https://www.google.com"
    ): Boolean {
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
            reply(
                "Opening Accessibility Settings. Enable ISAAC-AI to give me Eyes and Hands."
            )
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

        val normalizedTarget = target.trim().lowercase()
        val sensitiveClickWords = listOf(
            "pay", "payment", "purchase", "buy", "checkout", "send",
            "submit", "confirm", "delete", "remove", "withdraw",
            "transfer", "publish", "post", "place order",
            "open trade", "close trade", "open position", "close position"
        )
        if (sensitiveClickWords.any { normalizedTarget == it || normalizedTarget.contains(it) }) {
            reply("I can locate that control, but I will not activate a destructive, financial, or publishing action without your explicit confirmation. Please perform that sensitive step yourself.")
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
            "SCROLL_DOWN" -> service.scrollIsaacScreen(true, workspaceExtendedScroll)
            "SCROLL_UP" -> service.scrollIsaacScreen(false, workspaceExtendedScroll)
            "SWIPE_LEFT" -> service.swipeIsaacScreen(true)
            "SWIPE_RIGHT" -> service.swipeIsaacScreen(false)
            "LONG_PRESS" -> service.longPressIsaacScreen()
            "BACK" -> service.performGlobalAction(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
            )
            else -> false
        }

        reply(
            if (success) {
                "I performed the $action action."
            } else {
                "I could not complete the $action action."
            }
        )

        return success
    }

    fun openCamera(): Boolean {
        val cameraIntents = listOf(
            Intent(MediaStore.ACTION_IMAGE_CAPTURE),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        )
        for (intent in cameraIntents) {
            try {
                if (intent.resolveActivity(context.packageManager) == null) continue
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                reply("Opening the camera.")
                return true
            } catch (_: Exception) {
                // Try the next standard Android camera entry point.
            }
        }
        reply("I could not find an available camera app on this phone.")
        return false
    }

    fun recordVideo(): Boolean {
        val intent = Intent(MediaStore.ACTION_VIDEO_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 1)
        }
        return try {
            if (intent.resolveActivity(context.packageManager) == null) {
                reply("I could not find a video camera app on this phone.")
                false
            } else {
                livingRoomMode = "EDITING"
                workspace = "LIVING_ROOM"
                videoCaptureLauncher.launch(intent)
                reply("Opening video recording. Stop the recording to return here.")
                true
            }
        } catch (e: Exception) {
            reply("I could not open video recording: ${e.localizedMessage ?: "unknown error"}")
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

    fun openWhatsAppBusiness(): Boolean =
        openExternalApp("com.whatsapp.w4b", "WHATSAPP BUSINESS")

    fun openGoogleKeep(): Boolean =
        openExternalApp("com.google.android.keep", "GOOGLE KEEP")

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
            Msg(
                "Your conversation has been cleared. How can I help you?",
                false
            )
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
        if (question.isBlank()) return

        roomEmotion = detectEmotion(question)
        aiRequestCount++
        isThinking = true

        val conversation = createChatConversation()
        val understanding = TaskUnderstandingEngine.analyze(question)
        conversation.optJSONObject(0)?.let { systemMessage ->
            systemMessage.put("content", systemMessage.optString("content") +
                "\n\nREQUEST ROUTING: ${understanding.route}. COMPLEXITY: ${understanding.complexity}. " +
                "REQUIRED CAPABILITIES: ${understanding.requiredCapabilities.joinToString(", ")}. " +
                "SUCCESS CRITERIA: ${understanding.successCriteria.joinToString("; ")}. " +
                "When evidence inspection is required, do not invent observations or claim external material was inspected unless supplied.")
        }
        val groqProvider = object : IntelligenceProvider {
            override val name: String = "Groq"
            override suspend fun complete(prompt: String): String = requestGroqResponse(JSONArray(prompt))
        }
        val intelligenceRouter = IntelligenceRouter(listOf(groqProvider))

        coroutineScope.launch {
            try {
                val result = intelligenceRouter.answer(conversation.toString())
                reply(result.answer)
                speakIsaac(result.answer)
            } catch (e: Exception) {
                val failureKind = IntelligenceRouter.classifyProviderFailure(e.message.orEmpty())
                val error = when (failureKind) {
                    ProviderFailureKind.QUOTA_OR_RATE_LIMIT -> "The configured AI provider has reached its usage limit. I have preserved the question, but no secondary AI provider is configured yet. Please try again when the limit resets."
                    ProviderFailureKind.AUTHENTICATION -> "The configured AI provider rejected its credentials. The provider connection needs to be corrected."
                    ProviderFailureKind.NETWORK -> "I cannot reach the configured AI provider. Check the internet connection and try again."
                    ProviderFailureKind.SERVICE_UNAVAILABLE -> "The configured AI service is temporarily unavailable. Please try again shortly."
                    else -> groqErrorMessage(e)
                }
                reply(error)
                speakIsaac(error)
            } finally {
                aiRequestCount = (aiRequestCount - 1).coerceAtLeast(0)
                isThinking = aiRequestCount > 0
            }
        }
    }

    fun explainResearchTopic() {
        val topic = researchQuery.trim()
        if (topic.isBlank() || isResearchExplaining) return
        isResearchExplaining = true
        aiRequestCount++
        isThinking = true
        coroutineScope.launch {
            try {
                val lessonMessages = JSONArray()
                    .put(JSONObject().put("role", "system").put(
                        "content",
                        "You are Second Self, a careful teacher. Prepare a clear, structured lesson for a learner. Explain the topic in simple language, define important terms, use numbered stages, give a practical example, and finish with a short recap and questions the learner can ask next. Separate established facts from uncertainty. Do not invent citations, claim you searched the web, or pretend this answer is verified by external sources. The learner can inspect web sources separately."
                    ))
                    .put(JSONObject().put("role", "user").put(
                        "content",
                        "Prepare a visual-presentation-ready lesson about: " + topic +
                            ". Use concise headings and clear paragraphs suitable for the Research Living Room presentation screen."
                    ))
                val lesson = requestGroqResponse(lessonMessages, 1600)
                researchExplanation = lesson
                livingRoomMode = "RESEARCH"
                workspace = "LIVING_ROOM"
                reply("I have prepared an AI-guided lesson about $topic. Open the LESSON tab on the presentation display. You can still inspect web sources separately.")
                speakIsaac("I have prepared your lesson. Open the Lesson tab and I will guide you through it.")
            } catch (e: Exception) {
                val message = groqErrorMessage(e)
                researchExplanation = "I could not prepare the lesson. $message"
                reply("I could not prepare the research lesson. $message")
                speakIsaac("I could not prepare the lesson. Please check the connection and try again.")
            } finally {
                isResearchExplaining = false
                aiRequestCount = (aiRequestCount - 1).coerceAtLeast(0)
                isThinking = aiRequestCount > 0
            }
        }
    }

    // -----------------------------------------------------
    // TASK SAFETY
    // -----------------------------------------------------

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

    fun isSensitiveClickTarget(target: String): Boolean {
        val value = target.trim().lowercase()

        val sensitiveTargets = listOf(
            "pay",
            "payment",
            "purchase",
            "buy",
            "checkout",
            "send",
            "submit",
            "confirm",
            "delete",
            "remove",
            "withdraw",
            "transfer",
            "publish",
            "post",
            "place order",
            "open trade",
            "close trade",
            "open position",
            "close position"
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

        val normalized = when {
            action.startsWith("TAP:", true) ->
                "CLICK:" + action.substringAfter(":")

            action.startsWith("PRESS:", true) ->
                "CLICK:" + action.substringAfter(":")

            action.startsWith("SELECT:", true) ->
                "CLICK:" + action.substringAfter(":")

            else -> action
        }

        val upper = normalized.uppercase()

        if (upper.startsWith("PAUSE_USER:")) {
            taskPaused = true
            skipCurrentStepOnContinue = true

            reply(
                "I NEED YOUR HELP:\n${normalized.substringAfter(":").trim()}\n\nWhen finished, say CONTINUE."
            )

            return false
        }

        if (isSensitiveTaskStep(normalized)) {
            taskPaused = true
            skipCurrentStepOnContinue = true

            reply(
                "SAFETY PAUSE:\nThis step may involve a sensitive action:\n$normalized\n\nPlease handle it yourself. After you finish, say CONTINUE."
            )

            return false
        }

        if (upper.startsWith("OPEN_APP:")) {
            val appName = normalized.substringAfter(":").trim()

            when {
                appName.contains("chrome", true) ||
                    appName.contains("browser", true) -> {
                    val opened = openExternalApp("com.android.chrome", "Chrome")
                    return if (opened) true else openChrome()
                }

                appName.contains("google keep", true) ||
                    appName.contains("google notes", true) ||
                    appName.equals("keep", true) ->
                    return openGoogleKeep()

                appName.contains("google", true) -> {
                    openGoogle()
                    return true
                }

                appName.contains("whatsapp business", true) ||
                    appName.contains("business whatsapp", true) ||
                    appName.equals("business wa", true) ->
                    return openWhatsAppBusiness()

                appName.contains("chatgpt", true) ->
                    return openExternalApp(
                        "com.openai.chatgpt",
                        "CHATGPT"
                    )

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

                appName.contains("youtube", true) -> {
                    val openedApp = installedAppOpener?.invoke("YouTube") ?: false
                    return if (openedApp) true else openChrome("https://www.youtube.com")
                }

                appName.contains("settings", true) -> {
                    openSettings()
                    return true
                }
            }

            val opener = installedAppOpener

            if (opener != null) {
                return opener.invoke(appName)
            }

            reply("The installed-app list is not ready yet.")
            return false
        }

        if (upper.startsWith("OPEN_URL:")) {
            val url = normalized.substringAfter(":").trim()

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
            val query = normalized.substringAfter(":").trim()

            if (query.isBlank()) {
                reply("The search words are missing.")
                return false
            }

            return openChrome(
                "https://www.google.com/search?q=${Uri.encode(query)}"
            )
        }

        if (upper == "SUBMIT_SEARCH") {
            val service = accessibilityService()
            if (service == null) {
                taskPaused = true
                reply(accessibilityUnavailableMessage())
                return false
            }
            val submitted = service.submitFocusedSearch()
            if (submitted) {
                reply("I submitted the text in the focused search field. I will inspect the results next.")
                delay(700L)
                return true
            }
            reply("I could not submit the focused search field. I will not pretend the search was submitted.")
            return false
        }

        if (upper == "CLICK_FIRST_RESULT") {
            val service = accessibilityService()
            if (service == null) {
                taskPaused = true
                reply(accessibilityUnavailableMessage())
                return false
            }
            val clicked = service.clickFirstSearchResult()
            if (clicked) {
                reply("I selected the first visible search result. I will inspect the resulting screen next.")
                delay(1000L)
                return true
            }
            reply("I could not identify a clickable first search result on this screen.")
            return false
        }

        if (upper.startsWith("TYPE_TEXT:")) {
            val textToEnter = normalized.substringAfter(":", "").trim()
            if (textToEnter.isBlank()) {
                reply("There is no text to enter.")
                return false
            }
            val service = accessibilityService()
            if (service == null) {
                taskPaused = true
                reply(accessibilityUnavailableMessage())
                return false
            }
            val entered = service.typeText(textToEnter)
            if (entered) {
                reply("I entered the requested text in the focused field. I will check the screen before continuing.")
                delay(500L)
                return true
            }
            reply("I could not safely enter text. Please focus a normal text field; password and protected fields are never filled automatically.")
            return false
        }

        if (upper.startsWith("CLICK:")) {
            val target = normalized.substringAfter(":").trim()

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

            val clicked = service.clickByText(target)

            if (!clicked) {
                reply(
                    "I could not find a clickable item matching '$target'."
                )
                return false
            }

            reply("I sent a click action for '$target'. Checking the screen.")

            delay(900L)

            val after = service.getScreenText()

            if (after.isBlank()) {
                reply(
                    "The click was sent. I cannot read the resulting screen, so I cannot verify what happened."
                )
            } else {
                reply(
                    "I checked the screen after clicking. Visible screen text:\n$after"
                )
            }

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
                reply(accessibilityUnavailableMessage())
                return false
            }

            val success = when (upper) {
                "SCROLL_DOWN" -> service.scrollIsaacScreen(true, workspaceExtendedScroll)
                "SCROLL_UP" -> service.scrollIsaacScreen(false, workspaceExtendedScroll)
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
                delay(500L)
                return true
            }

            reply("I could not complete $upper.")
            return false
        }

        if (upper.startsWith("DRAG:")) {
            val values = normalized.substringAfter(":")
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
                values[0],
                values[1],
                values[2],
                values[3]
            )

            if (success) {
                reply("I performed the drag gesture.")
                delay(500L)
                return true
            }

            reply("I could not perform the drag gesture.")
            return false
        }

        if (upper.startsWith("WAIT:")) {
            val seconds =
                normalized.substringAfter(":").trim().toIntOrNull() ?: 2

            val safeSeconds = seconds.coerceIn(1, 8)

            reply("Waiting $safeSeconds seconds.")
            delay(safeSeconds * 1000L)

            return true
        }

        reply("I do not understand this action, so I stopped:\n$normalized")
        return false
    }

    // -----------------------------------------------------
    // TASK EXECUTION
    // -----------------------------------------------------

    fun startTaskExecution() {
        if (
            taskRunning ||
            taskSteps.isEmpty() ||
            taskPaused ||
            taskStopRequested
        ) {
            return
        }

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

                    if (taskStopRequested || taskPaused) {
                        break
                    }

                    if (!success) {
                        taskPaused = true
                        skipCurrentStepOnContinue = false

                        reply(
                            "TASK PAUSED because this step could not be completed. You can say CONTINUE to retry it, or STOP TASK to cancel."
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
                    "The task stopped because of an error:\n${e.localizedMessage ?: "Unknown error"}"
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

    // -----------------------------------------------------
    // ORIGINAL FIXED-PLAN RUNNER PRESERVED AS A LEGACY FALLBACK
    // -----------------------------------------------------
    @Suppress("unused")
    fun runLongTaskLegacy(task: String) {
        if (taskRunning || (taskSteps.isNotEmpty() && !taskPaused)) {
            reply(
                "I am already working on a task. Finish or stop the current task first."
            )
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

        aiRequestCount++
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
                            Understand the user's natural-language goal.
                            Interpret synonyms, spelling errors and voice recognition errors.
                            Words such as click, tap, press and select can mean CLICK.
                            Understand the actual goal, not only exact phrases.
                            Create a short, ordered, practical action plan.
                            Include READ_SCREEN after important navigation actions so the assistant can inspect what is visible before deciding what to do next.
                            Do not assume a button or link exists unless the screen has been checked or its label is predictable.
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
                                     TYPE_TEXT:text for the focused non-sensitive search or text field
                            PAUSE_USER:explain what the user must do personally
                            Drag coordinates must be decimal screen percentages from 0.0 to 1.0.
                            Do not include explanations outside JSON.
                            Do not claim that actions have already happened.
                            SAFETY:
                            - Never plan actions involving passwords, passcodes, OTPs or private authentication details.
                            - Never plan payments, purchases, money transfers, deposits, withdrawals, trades, sending messages, sending emails, publishing, deleting or submitting orders.
                            - For sensitive actions, use PAUSE_USER and tell the user to perform the action themselves.
                            - If the task cannot be completed with supported commands, use PAUSE_USER to explain the limitation.
                            - Keep the plan concise.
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
                    .let {
                        if (it.isNotBlank()) "{$it" else ""
                    }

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
                        "\n\nSay CONTINUE to start. Sensitive actions will be paused for your safety."
                )
            } catch (e: Exception) {
                reply(
                    "I could not prepare the task plan.\n${groqErrorMessage(e)}"
                )
            } finally {
                aiRequestCount = (aiRequestCount - 1).coerceAtLeast(0)
                isThinking = aiRequestCount > 0
            }
        }
    }

    // -----------------------------------------------------
    // ADAPTIVE LONG-TASK ENGINE
    // Brain chooses ONE action, Hands executes it, Eyes observes,
    // then Brain replans from the real result.
    // -----------------------------------------------------

    fun normalizedScreenSnapshot(value: String): String =
        value.substringBefore("APP WINDOW: com.mutebi.isaacai")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun isSupportedAdaptiveAction(rawAction: String): Boolean {
        val action = rawAction.trim()
        val upper = action.uppercase(Locale.ROOT)
        val exactActions = setOf(
            "READ_SCREEN", "SCROLL_DOWN", "SCROLL_UP",
            "SWIPE_LEFT", "SWIPE_RIGHT", "BACK", "LONG_PRESS",
            "SUBMIT_SEARCH", "CLICK_FIRST_RESULT",
            "STOP_ALL_ACTIONS", "TASK_COMPLETE"
        )
        if (upper in exactActions) return true
        val prefixes = listOf(
            "OPEN_APP:", "OPEN_URL:", "SEARCH_WEB:", "CLICK:",
            "TYPE_TEXT:", "PAUSE_USER:", "DRAG:", "WAIT:"
        )
        return prefixes.any { upper.startsWith(it) && action.substringAfter(":").isNotBlank() }
    }

    fun alreadyOpenAppFollowUp(action: String, screen: String): String? {
        if (!action.startsWith("OPEN_APP:", true)) return null
        val app = action.substringAfter(":").trim()
        val lowerApp = app.lowercase(Locale.ROOT)
        val knownPackageName = when {
            lowerApp.contains("tiktok lite") -> "com.zhiliaoapp.musically.go"
            lowerApp.contains("tiktok") -> "com.zhiliaoapp.musically"
            lowerApp.contains("youtube") -> "com.google.android.youtube"
            lowerApp.contains("chrome") || lowerApp.contains("browser") -> "com.android.chrome"
            lowerApp.contains("whatsapp business") || lowerApp.contains("business whatsapp") || lowerApp == "business wa" -> "com.whatsapp.w4b"
            lowerApp.contains("whatsapp") -> "com.whatsapp"
            lowerApp.contains("google keep") || lowerApp.contains("google notes") || lowerApp == "keep" -> "com.google.android.keep"
            lowerApp.contains("metatrader") || lowerApp.contains("meta trader") || lowerApp == "mt5" -> "net.metaquotes.metatrader5"
            else -> null
        }
        // Resolve all other installed apps from their actual launcher label/package.
        val packageName = installedAppPackageResolver?.invoke(app) ?: knownPackageName ?: return null
        if (!screen.contains("APP WINDOW: " + packageName, ignoreCase = true)) return null
        AdaptiveActionContract.searchNextAction(screen)?.let { return it }
        val searchLabels = when (packageName) {
            "com.google.android.youtube" -> listOf("Search YouTube", "Search")
            "com.zhiliaoapp.musically", "com.zhiliaoapp.musically.go" -> listOf("Search")
            "com.android.chrome" -> listOf("Search or type URL", "Search", "Address bar")
            "com.whatsapp", "com.whatsapp.w4b" -> listOf("Search")
            else -> listOf("Search", "Find", "Search messages", "Search chats", "Search apps", "Search or type URL", "Address bar")
        }
        val visibleSearchLabel = searchLabels.firstOrNull { screen.contains(it, ignoreCase = true) }
        if (visibleSearchLabel != null) return "CLICK:$visibleSearchLabel"
        return "PAUSE_USER:${app.substringAfterLast(' ').replaceFirstChar { it.uppercase() }} is already open, but Android is not exposing a readable control for the next step. Please show the relevant control, then say CONTINUE."
    }

    suspend fun verifyAdaptiveCompletion(
        visibleScreen: String,
        history: List<String>
    ): Boolean {
        if (visibleScreen.isBlank()) return false

        val verificationConversation = JSONArray()
        verificationConversation.put(
            JSONObject()
                .put("role", "system")
                .put(
                    "content",
                    """
                    You are a strict task-completion verifier.
                    Decide whether the user's ORIGINAL GOAL has actually
                    been achieved based ONLY on the visible screen evidence
                    and execution history supplied.
                    Do not infer success from an attempted click or an
                    action being sent. If evidence is insufficient, return
                    verified=false.
                    Return ONLY JSON:
                    {"verified":false,"evidence":""}
                    If verified=true, evidence MUST be a short exact phrase
                    copied character-for-character from the visible screen.
                    """.trimIndent()
                )
        )
        verificationConversation.put(
            JSONObject()
                .put("role", "user")
                .put(
                    "content",
                    """
                    ORIGINAL GOAL:
                    ${taskName}

                    EXECUTION HISTORY:
                    ${history.takeLast(8).joinToString("\n")}

                    VISIBLE SCREEN:
                    ${visibleScreen.take(6000)}
                    """.trimIndent()
                )
        )

        return try {
            val response = requestGroqResponse(
                verificationConversation,
                maxTokens = 180
            )
            val json = response
                .substringAfter("{", "")
                .substringBeforeLast("}")
                .let { if (it.isNotBlank()) "{$it}" else "" }

            if (json.isBlank()) return false

            val result = JSONObject(json)
            val verified = result.optBoolean("verified", false)
            val evidence = result.optString("evidence").trim()

            verified &&
                evidence.length >= 4 &&
                visibleScreen.contains(evidence, ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    fun startAdaptiveTaskExecution() {
        if (
            taskRunning ||
            !adaptiveTaskActive ||
            taskStopRequested ||
            taskPaused
        ) {
            return
        }

        taskRunning = true

        coroutineScope.launch {
            try {
                val taskUnderstanding = TaskUnderstandingEngine.analyze(taskName)
                var plannerProviderFailure: Exception? = null
                var plannerProviderUnavailable = false
                val brain = Brain(
                    BrainPlanner { prompt ->
                        if (plannerProviderUnavailable) {
                            throw plannerProviderFailure
                                ?: IllegalStateException("The configured AI provider is unavailable for this task.")
                        }
                        val plannerConversation = JSONArray()
                        plannerConversation.put(
                            JSONObject()
                                .put("role", "system")
                                .put(
                                    "content",
                                    """
                                    You are the adaptive task planner for MUTEBI ISAAC AI.
                                    TASK ROUTE: ${taskUnderstanding.route}
                                    TASK COMPLEXITY: ${taskUnderstanding.complexity}
                                    REQUIRED CAPABILITIES: ${taskUnderstanding.requiredCapabilities.joinToString(", ")}
                                    SUCCESS CRITERIA: ${taskUnderstanding.successCriteria.joinToString("; ")}
                                    You must reason from the ORIGINAL GOAL, the latest
                                    visible phone screen, and the execution history.
                                    If this request needs evidence inspection, inspect the
                                    available titles, descriptions, captions or visible content.
                                    Never claim that a video or image was understood unless
                                    the relevant content was actually available to inspect.
                                    Understand both Luganda and English instructions.
                                    If the goal is in Luganda, interpret its meaning; form
                                    accurate English search terms when useful, but preserve
                                    the user's original intent and report in the selected language.

                                    IMPORTANT: choose ONLY ONE supported next action per response.
                                    This is a text-only planner request. Do not call tools, functions, or external actions.
                                    Do not emit tool_calls or function-call payloads. Put the requested JSON directly in the assistant message content.
                                    Never return GREETING, QUESTION, OPEN_APP by itself, or any other Brain intent as an action. Actions must use the exact supported formats below.
                                    Do not repeat OPEN_APP when the target package is already visible in the CURRENT SCREEN. If the requested app is already open, move to the next task step using its visible controls.
                                    Do not produce a multi-step list. For an in-app search, open the app only if it is not already visible, inspect it, click its visible search field, enter the user's exact search words with TYPE_TEXT, submit using the visible Search control, and inspect the results. If the user asks to play the first result, click the first visible matching result only after the results are displayed, then verify that the player is actually playing before reporting completion. If the user names YouTube or another installed app as the destination, use that app's own search interface instead of replacing it with a Google search. For research requests that explicitly say to use Isaac's Working Space, prefer SEARCH_WEB or OPEN_URL so pages open inside Isaac's embedded browser; do not launch external Chrome for that request. For note-taking tasks, use the requested notes app, create a new note, enter a clear title and the requested researched content, then verify the saved note is visible. For MetaTrader requests, open MetaTrader and navigate using the labels actually visible on its screen. After that action
                                    is executed, the phone screen will be observed again
                                    and you will receive another planning turn.

                                    Return ONLY valid JSON in this format:
                                    {"intent":"UNKNOWN","priority":"NORMAL","explanation":"Why this single action is next","actions":["SEARCH_WEB:exact search words"],"requiresConfirmation":false}

                                    Supported single actions:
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
                                     TYPE_TEXT:text for the focused non-sensitive search or text field
                                    SUBMIT_SEARCH
                                    CLICK_FIRST_RESULT
                                    PAUSE_USER:what the user must do
                                    STOP_ALL_ACTIONS
                                    TASK_COMPLETE

                                    Use TASK_COMPLETE only when the visible screen
                                    contains direct evidence that the ORIGINAL GOAL
                                    has been achieved. An action attempt is not proof.
                                    If a page is missing, a result is unavailable, or
                                    the route fails, inspect the screen and choose a
                                    sensible alternative rather than claiming success.
                                    Do not repeat a failed action without a reason.
                                    Do not invent shops, stock, messages, results, or
                                    screen contents.
                                    Never send messages, make calls, pay, purchase,
                                    transfer money, submit orders, publish, delete,
                                    or place/close trades. For any such action return
                                    PAUSE_USER with a clear explanation.
                                    Ask the user for help when a required permission,
                                    login, CAPTCHA, OTP, or private detail is needed.
                                    Do not claim an action happened before execution.
                                    """.trimIndent()
                                )
                        )
                        plannerConversation.put(
                            JSONObject()
                                .put("role", "user")
                                .put("content", prompt)
                        )
                        try {
                            requestGroqResponse(plannerConversation, maxTokens = 350)
                        } catch (error: Exception) {
                            plannerProviderFailure = error
                            plannerProviderUnavailable = true
                            throw error
                        }
                    }
                )

                val hands = Hands(
                    HandsExecutor { action ->
                        val command = AdaptiveActionContract.executorCommand(
                            actionName = action.name,
                            target = action.target
                        )

                        val executed = executeTaskAction(command)
                        when {
                            executed -> HandsOutcome(
                                HandsResult.DONE,
                                "Action was dispatched. The screen will be observed again."
                            )
                            taskPaused -> HandsOutcome(
                                HandsResult.NEED_CONFIRMATION,
                                "The action requires user assistance or confirmation."
                            )
                            else -> HandsOutcome(
                                HandsResult.FAILED,
                                "The action could not be completed."
                            )
                        }
                    }
                )

                var cycle = 0
                var finished = false
                var consecutivePlannerFailures = 0
                var consecutiveActionFailures = 0
                var consecutiveRepeatedActionBlocks = 0
                var lastSuccessfulClickAction = ""
                var lastClickScreenSnapshot = ""

                while (
                    cycle < 80 &&
                    !taskStopRequested &&
                    !taskPaused &&
                    !finished
                ) {
                    cycle++

                    val service = accessibilityService()
                    if (service == null) {
                        taskPaused = true
                        reply(
                            "TASK PAUSED: I need screen access to continue. " +
                                accessibilityUnavailableMessage()
                        )
                        break
                    }

                    val visibleScreen = service.getScreenText()
                    val unusableScreen = visibleScreen.isBlank() ||
                        visibleScreen.contains(
                            "I cannot access the current screen",
                            ignoreCase = true
                        ) ||
                        visibleScreen.contains(
                            "No readable text was found",
                            ignoreCase = true
                        )

                    if (unusableScreen) {
                        taskPaused = true
                        reply(
                            "TASK PAUSED: I cannot reliably read the current screen. " +
                                "Please open a readable screen and say CONTINUE."
                        )
                        break
                    }

                    val recentHistory = adaptiveTaskHistory.toList()
                    val request = BrainRequest(
                        instruction =
                            "ORIGINAL USER GOAL: $taskName. " +
                            "Continue toward this exact outcome. Choose exactly one safe next action based on the current screen.",
                        screenText = visibleScreen.take(6500),
                        appName = null,
                        lastMessages = listOf(
                            "ORIGINAL USER GOAL: ${taskName}"
                        ) + recentHistory.takeLast(4).map { it.take(900) }
                    )

                    reply("THINKING: checking the current screen and choosing the next action (cycle $cycle).")

                    var decision = brain.think(request)
                    var nextAction = decision.actions.firstOrNull()?.trim().orEmpty()

                    if (nextAction.isBlank() || !isSupportedAdaptiveAction(nextAction) || !decision.understood) {
                        if (plannerProviderUnavailable) {
                            taskPaused = true
                            taskOrchestrator.pause()
                            val failureKind = IntelligenceRouter.classifyProviderFailure(
                                plannerProviderFailure?.message.orEmpty()
                            )
                            val reason = when (failureKind) {
                                ProviderFailureKind.QUOTA_OR_RATE_LIMIT -> "The AI provider has reached its usage limit."
                                ProviderFailureKind.AUTHENTICATION -> "The AI provider rejected its credentials."
                                ProviderFailureKind.NETWORK -> "The AI provider cannot be reached."
                                ProviderFailureKind.SERVICE_UNAVAILABLE -> "The AI provider is temporarily unavailable."
                                else -> "The AI planner did not return a usable action."
                            }
                            reply("$reason I did not send repeated requests to the same unavailable provider. Your goal and progress are saved; say CONTINUE when the provider is available or the screen has changed.")
                            break
                        }
                        try {
                            val recoveryConversation = JSONArray()
                            recoveryConversation.put(
                                JSONObject()
                                    .put("role", "system")
                                    .put("content",
                                        """
                                        You are the one-action recovery planner for MUTEBI ISAAC AI.
                                        This is a text-only response. Never call tools or functions and never emit tool_calls.
                                        Put the requested JSON directly in the assistant message content.
                                        Return ONLY JSON: {"action":"SEARCH_WEB:search words","explanation":"short reason"}.
                                        Choose exactly ONE supported safe action: OPEN_APP:name, OPEN_URL:https://...,
                                        SEARCH_WEB:words, CLICK:visible label, READ_SCREEN, SCROLL_DOWN, SCROLL_UP,
                                        SWIPE_LEFT, SWIPE_RIGHT, BACK, LONG_PRESS, DRAG:x1,y1,x2,y2, WAIT:seconds
                                     TYPE_TEXT:text for the focused non-sensitive search or text field,
                                        SUBMIT_SEARCH, CLICK_FIRST_RESULT,
                                        PAUSE_USER:reason, STOP_ALL_ACTIONS, TASK_COMPLETE.
                                        Never return a list or tool call. Do not ask for clarification when the
                                        original goal is already clear. Use PAUSE_USER only for required login,
                                        CAPTCHA, OTP, permission, or genuinely sensitive actions.
                                        """.trimIndent()
                                    )
                            )
                            recoveryConversation.put(
                                JSONObject()
                                    .put("role", "user")
                                    .put("content",
                                        "ORIGINAL GOAL: " + taskName +
                                            "\nCURRENT SCREEN:\n" + visibleScreen.take(5500) +
                                            "\nRECENT ACTION HISTORY:\n" + recentHistory.takeLast(4).joinToString("\n") +
                                            "\nChoose the next single safe action."
                                    )
                            )
                            val recoveryText = requestGroqResponse(recoveryConversation, maxTokens = 250)
                            val recoveryJson = recoveryText.substringAfter("{", "").substringBeforeLast("}")
                                .let { if (it.isNotBlank()) "{$it}" else "" }
                            val recoveryObject = if (recoveryJson.isNotBlank()) JSONObject(recoveryJson) else JSONObject()
                            val recoveredAction = recoveryObject.optString("action").ifBlank {
                                recoveryObject.optJSONArray("actions")?.optString(0).orEmpty()
                            }.trim()
                            if (recoveredAction.isNotBlank() && isSupportedAdaptiveAction(recoveredAction)) {
                                nextAction = recoveredAction
                                decision = BrainDecision(
                                    intent = BrainIntent.MULTI_STEP_TASK,
                                    priority = BrainPriority.NORMAL,
                                    explanation = recoveryObject.optString("explanation", "Recovered a safe next action."),
                                    actions = listOf(nextAction),
                                    requiresConfirmation = false,
                                    understood = true
                                )
                                consecutivePlannerFailures = 0
                            }
                        } catch (_: Exception) {
                            // Retry temporary provider errors automatically.
                        }
                    }

                    if (nextAction.isBlank() || !isSupportedAdaptiveAction(nextAction)) {
                        consecutivePlannerFailures++
                        adaptiveTaskHistory.add("Cycle $cycle: invalid planner response; automatic retry $consecutivePlannerFailures.")
                        if (consecutivePlannerFailures >= 3) {
                            taskPaused = true
                            reply("The AI planner could not produce a valid next action after three automatic retries. Your original goal is saved. Check the AI connection; you do not need to type the task again.")
                            break
                        }
                        delay(1200L)
                        continue
                    }

                    val alreadyOpenFollowUp = alreadyOpenAppFollowUp(nextAction, visibleScreen)
                    if (alreadyOpenFollowUp != null) {
                        adaptiveTaskHistory.add(
                            "Cycle " + cycle + ": skipped duplicate app launch because the target is already visible. Next action: " + alreadyOpenFollowUp
                        )
                        nextAction = alreadyOpenFollowUp
                        decision = decision.copy(
                            explanation = "The requested app is already open, so I am using its current screen.",
                            actions = listOf(nextAction),
                            requiresConfirmation = false,
                            understood = true
                        )
                        reply("The requested app is already open. I am continuing from its current screen.")
                    }

                    if (
                        nextAction.startsWith("CLICK:", true) &&
                        nextAction.equals(lastSuccessfulClickAction, ignoreCase = true) &&
                        lastClickScreenSnapshot.isNotBlank() &&
                        normalizedScreenSnapshot(visibleScreen) == normalizedScreenSnapshot(lastClickScreenSnapshot)
                    ) {
                        val blockedClick = nextAction.substringAfter(":").trim()
                        nextAction = "PAUSE_USER:I already tried selecting '$blockedClick', but the visible screen did not change. Please tap that control yourself, then say CONTINUE so I can inspect the new screen."
                        decision = decision.copy(
                            explanation = "The same click produced no visible progress, so I am asking for help instead of repeating it.",
                            actions = listOf(nextAction),
                            requiresConfirmation = false,
                            understood = true
                        )
                        reply("I will not keep repeating a click that has not changed the screen. Please tap the requested control and say CONTINUE.")
                    }

                    if (!nextAction.equals("TASK_COMPLETE", true) &&
                        !nextAction.startsWith("PAUSE_USER:", true) &&
                        !nextAction.equals("STOP_ALL_ACTIONS", true) &&
                        !taskOrchestrator.canAttempt(nextAction, visibleScreen)
                    ) {
                        consecutiveRepeatedActionBlocks++
                        adaptiveTaskHistory.add("Cycle $cycle: blocked repeated failed action '$nextAction' because the visible screen has not changed. Choose a different strategy.")
                        if (consecutiveRepeatedActionBlocks >= 2) {
                            taskPaused = true
                            taskOrchestrator.pause()
                            reply("I stopped a repeated action that was failing on the same screen. Your goal and progress are saved. Please inspect the screen or say CONTINUE after changing it.")
                            break
                        }
                        delay(500L)
                        continue
                    }

                    decision = decision.copy(
                        actions = listOf(nextAction),
                        requiresConfirmation = false,
                        understood = true
                    )

                    if (nextAction.equals("TASK_COMPLETE", true)) {
                        if (plannerProviderUnavailable) {
                            taskPaused = true
                            taskOrchestrator.pause()
                            reply("I reached the apparent final step, but the AI provider is unavailable and I cannot complete the independent verification. I will not claim success without evidence. Your task is saved.")
                            break
                        }
                        val verified = verifyAdaptiveCompletion(
                            visibleScreen,
                            recentHistory
                        )
                        if (verified) {
                            reply(
                                "TASK COMPLETED AND VERIFIED: ${taskName}\n" +
                                    "I checked the visible screen for evidence of the result."
                            )
                            finished = true
                            taskOrchestrator.complete()
                            adaptiveTaskActive = false
                            taskPaused = false
                        } else {
                            adaptiveTaskHistory.add(
                                "Cycle $cycle: completion was not verified; continue checking."
                            )
                            reply(
                                "I cannot yet verify that the goal is complete. " +
                                    "I will continue checking instead of reporting success."
                            )
                        }
                        continue
                    }

                    val actionTarget = nextAction.substringAfter(":", "").trim()
                    val actionNeedsUser = isSensitiveTaskStep(nextAction) ||
                        (nextAction.startsWith("CLICK:", true) && isSensitiveClickTarget(actionTarget))
                    if (
                        nextAction.startsWith("PAUSE_USER:", true) ||
                        actionNeedsUser
                    ) {
                        taskPaused = true
                        taskOrchestrator.pause()
                        skipCurrentStepOnContinue = false
                        val reason = if (nextAction.startsWith("PAUSE_USER:", true)) {
                            nextAction.substringAfter(":").trim()
                        } else {
                            decision.explanation.ifBlank {
                                "This action needs your confirmation."
                            }
                        }
                        reply(
                            "SAFETY PAUSE:\n$reason\n\n" +
                                "Please handle or approve this step yourself. " +
                                "When ready, say CONTINUE and I will inspect the screen again."
                        )
                        break
                    }

                    if (
                        nextAction.equals("STOP_ALL_ACTIONS", true) ||
                        decision.intent == BrainIntent.STOP
                    ) {
                        taskStopRequested = true
                        break
                    }

                    reply(
                        "NEXT ACTION: $nextAction\n" +
                            "REASON: ${decision.explanation}"
                    )

                    val outcome = hands.doDecision(
                        decision = decision,
                        originalInstruction = taskName,
                        confirmed = false
                    )

                    when (outcome.result) {
                        HandsResult.DONE -> {
                            consecutiveActionFailures = 0
                            consecutiveRepeatedActionBlocks = 0
                            taskOrchestrator.record(nextAction, visibleScreen, true, outcome.message)
                            delay(1100L)
                            val afterScreen = accessibilityService()?.getScreenText().orEmpty()
                            if (nextAction.startsWith("CLICK:", true)) {
                                lastSuccessfulClickAction = nextAction
                                lastClickScreenSnapshot = afterScreen
                            } else {
                                lastSuccessfulClickAction = ""
                                lastClickScreenSnapshot = ""
                            }
                            adaptiveTaskHistory.add(
                                "Cycle $cycle action: $nextAction\n" +
                                    "Result: ${outcome.message}\n" +
                                    "Screen after action:\n${afterScreen.take(1800)}"
                            )
                            while (adaptiveTaskHistory.size > 24) {
                                adaptiveTaskHistory.removeAt(0)
                            }
                        }

                        HandsResult.NEED_CONFIRMATION -> {
                            taskPaused = true
                            taskOrchestrator.pause()
                            skipCurrentStepOnContinue = false
                            reply(
                                "SAFETY PAUSE: ${outcome.message}\n" +
                                    "Please handle this step yourself, then say CONTINUE."
                            )
                            break
                        }

                        HandsResult.FAILED -> {
                            consecutiveActionFailures++
                            taskOrchestrator.record(nextAction, visibleScreen, false, outcome.message)
                            adaptiveTaskHistory.add(
                                "Cycle $cycle action failed: $nextAction. ${outcome.message}"
                            )
                            if (consecutiveActionFailures >= 3) {
                                taskPaused = true
                                taskOrchestrator.pause()
                                skipCurrentStepOnContinue = false
                                reply("I tried three safe routes but this action is still failing. Your original goal and progress are saved. Please check the current screen or connection before resuming.")
                                break
                            }
                            reply("That action did not work. I am checking the screen and trying another safe route.")
                            delay(900L)
                        }

                        HandsResult.STOPPED -> {
                            taskStopRequested = true
                            break
                        }
                    }
                }

                if (
                    cycle >= 80 &&
                    !finished &&
                    !taskStopRequested &&
                    !taskPaused
                ) {
                    taskPaused = true
                    taskOrchestrator.pause()
                    reply(
                        "The task reached its 80-action safety limit. Your goal and progress are saved; resume when ready."
                    )
                }

                if (taskStopRequested) {
                    taskOrchestrator.cancel()
                    taskOrchestrator.clear()
                    reply("The adaptive task has been stopped.")
                }
            } catch (e: Exception) {
                taskPaused = true
                taskOrchestrator.pause()
                reply(
                    "The adaptive task encountered an error:\n" +
                        (e.localizedMessage ?: "Unknown error") +
                        "\nYour original goal and progress are saved. Check the connection or screen before resuming."
                )
            } finally {
                taskRunning = false
                if (taskStopRequested) {
                    adaptiveTaskActive = false
                    adaptiveTaskHistory.clear()
                    taskSteps.clear()
                    currentTaskStep = 0
                    skipCurrentStepOnContinue = false
                    taskStopRequested = false
                    taskPaused = false
                }
            }
        }
    }

    fun runLongTask(task: String) {
        if (taskRunning || (adaptiveTaskActive && !taskPaused)) {
            reply(
                "I am already working on a task. Finish or stop the current task first."
            )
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
        taskOrchestrator.start(cleanTask)
        taskSteps.clear()
        currentTaskStep = 0
        adaptiveTaskHistory.clear()
        adaptiveTaskActive = true
        taskPaused = false
        taskStopRequested = false
        skipCurrentStepOnContinue = false

        reply(
            "I understand your goal:\n$cleanTask\n\n" +
                "I will work adaptively: choose one action, perform it, " +
                "inspect the screen, and decide what to do next. " +
                "Sensitive actions will pause for your approval."
        )
        startAdaptiveTaskExecution()
    }

    fun continueLongTask() {
        if (adaptiveTaskActive) {
            if (taskRunning) {
                reply("I am already working through your task.")
                return
            }
            taskOrchestrator.resume()
            taskPaused = false
            taskStopRequested = false
            skipCurrentStepOnContinue = false
            reply("Resuming your original goal. I will inspect the current screen before choosing the next action.")
            startAdaptiveTaskExecution()
            return
        }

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

        reply(
            "Continuing your task from step ${currentTaskStep + 1}."
        )

        startTaskExecution()
    }

    fun stopLongTask() {
        taskStopRequested = true
        taskPaused = false

        if (!taskRunning) {
            taskOrchestrator.cancel()
            taskOrchestrator.clear()
            adaptiveTaskActive = false
            adaptiveTaskHistory.clear()
            taskSteps.clear()
            currentTaskStep = 0
            skipCurrentStepOnContinue = false
            taskStopRequested = false
        }

        reply("Your task has been cancelled.")
    }

    // -----------------------------------------------------
    // NATURAL-LANGUAGE GOAL ROUTING
    // -----------------------------------------------------

    fun isTaskFollowUpClarification(command: String): Boolean {
        if (!adaptiveTaskActive || !taskPaused) return false
        val value = command.lowercase(Locale.ROOT).trim()
        if (value in setOf(
                "yes", "yes please", "go ahead", "do that", "tap it",
                "play the first video", "play first video",
                "select the first result", "tap the first result"
            )
        ) return true
        return value.startsWith("yes ") &&
            listOf("tap", "play", "select", "first video", "first result")
                .any { value.contains(it) }
    }

    fun isAgentTaskRequest(command: String): Boolean {
        val value = command.lowercase(Locale.getDefault()).trim()
        val directCommands = setOf(
            "whatsapp", "open whatsapp", "open whatsapp business",
            "whatsapp business", "open business wa", "business wa",
            "open google keep", "google keep", "open google notes", "google notes",
            "open camera", "camera", "open chrome", "chrome",
            "open google", "google", "open settings", "settings",
            "open metatrader 5", "open meta trader 5", "mt5", "open tradingview"
        )
        if (value in directCommands) return false

        val goalVerb = Regex(
            "\\b(find|search|look for|watch|show me|bring|take me|navigate|see|check|read|reach|until|open|copy|paste|write|save|create|store|collect|gather|research|put|enter)\\b",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(value)
        val outcomeTarget = Regex(
            "\\b(video|videos|football|match|versus|vs|youtube|market|steps|link|website|page|results|live|news|messages|research|notes?|google keep|keep|information|article|document|browser|chrome|internet|science|study|studies)\\b",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(value)
        return goalVerb && outcomeTarget
    }

    // -----------------------------------------------------
    // COMMAND HANDLER
    // -----------------------------------------------------

    fun sendCommand(command: String) {
        val cmd = command.trim()

        if (cmd.isBlank()) return

        val lower = cmd.lowercase(Locale.getDefault())

        val contextualMessageId = messageReaderPreferences.getString("voice_context_message_id", "").orEmpty()
        val contextualMessage = contextualMessageId.takeIf { it.isNotBlank() }
            ?.let { IsaacMessageReaderStore.findById(it) }
        if (contextualMessage != null && lower in listOf("read it", "read that", "read this", "read it to me", "please read it")) {
            messages.add(Msg(cmd, true))
            readIncomingMessage(contextualMessage)
            messageReaderPreferences.edit().remove("voice_context_message_id").apply()
            input = ""
            return
        }
        if (contextualMessage != null && lower in listOf("explain it", "explain that", "explain this", "explain it to me", "please explain it", "what does it mean")) {
            messages.add(Msg(cmd, true))
            explainIncomingMessage(contextualMessage)
            input = ""
            return
        }

        val replyMode = messageReaderPreferences.getBoolean("voice_context_reply_mode", false)
        val replyLead = Regex("(?i)^(?:please\\s+)?(?:tell\\s+(?:him|her|them)|reply(?:\\s+to\\s+[^,]+)?|send\\s+(?:him|her|them)|message)(?:\\s+that)?\\s*[,;:]?\\s*")
        if (contextualMessage != null &&
            ((replyMode && lower !in listOf("cancel reply", "discard reply", "never mind")) ||
                replyLead.containsMatchIn(cmd))
        ) {
            val intendedReply = if (replyLead.containsMatchIn(cmd)) cmd.replaceFirst(replyLead, "").trim() else cmd
            messages.add(Msg(cmd, true))
            if (intendedReply.isBlank()) {
                val prompt = "Boss, what would you like me to tell " + contextualMessage.sender + "?"
                reply(prompt)
                speakIsaac(prompt)
            } else {
                preparePoliteReply(contextualMessage, intendedReply)
            }
            messageReaderPreferences.edit().remove("voice_context_reply_mode").apply()
            input = ""
            return
        }

        if (lower in listOf("stop task", "cancel task", "stop")) {
            messages.add(Msg(cmd, true))
            stopLongTask()
            input = ""
            return
        }

        if (
            lower in listOf(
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

        if (lower in listOf("cancel reply", "discard reply", "never mind")) {
            pendingMessageReply = null
            pendingMessageReplyText = ""
            messageReaderPreferences.edit()
                .remove("voice_context_reply_mode")
                .remove("voice_context_message_id")
                .apply()
            messages.add(Msg(cmd, true))
            reply("Okay boss, I discarded that reply. Nothing was sent.")
            input = ""
            return
        }

        if (lower in listOf("send it", "send the reply", "confirm send", "yes send")) {
            val target = pendingMessageReply
            val draft = pendingMessageReplyText
            messages.add(Msg(cmd, true))
            if (target == null || draft.isBlank()) {
                reply("Boss, there is no prepared message waiting to be sent.")
            } else if (IsaacMessageReaderStore.sendReply(context, target.id, draft)) {
                val sent = "Boss, your reply was handed to " + target.appName + " using its notification quick-reply action."
                reply(sent)
                speakIsaac(sent)
                pendingMessageReply = null
                pendingMessageReplyText = ""
                messageReaderPreferences.edit()
                    .remove("voice_context_reply_mode")
                    .remove("voice_context_message_id")
                    .apply()
            } else {
                reply("Boss, the quick-reply action is no longer available or this app does not support sending from its notification. Nothing was sent.")
            }
            input = ""
            return
        }

        if (pendingMessageReply != null && pendingMessageReplyText.isBlank() &&
            lower !in listOf("stop", "cancel", "cancel reply")
        ) {
            pendingMessageReplyText = cmd
            messages.add(Msg(cmd, true))
            val prompt = "Boss, I prepared this reply: " + cmd + ". Say 'send it' to send, or 'cancel reply' to discard it."
            reply(prompt)
            speakIsaac(prompt)
            input = ""
            return
        }

        if (lower in listOf("open message reader", "message reader", "open messages", "communication intelligence")) {
            messages.add(Msg(cmd, true))
            workspace = "MESSAGE_READER"
            reply("Boss, your Communication Intelligence workspace is ready.")
            input = ""
            return
        }

        if (listOf("read it", "read message", "read the message", "read my messages", "read messages", "read latest message", "read notification", "check my messages", "check messages", "any new messages", "unread messages", "what messages came in", "summarize my messages", "summarize messages", "summary of my messages", "play that video", "play the video", "play video", "tell him", "tell her", "reply to", "reply", "send him", "send her").any { lower.contains(it) }) {
            messages.add(Msg(cmd, true))
            processCommunicationCommand(cmd)
            input = ""
            return
        }

        messages.add(Msg(cmd, true))
        roomEmotion = detectEmotion(cmd)
        val asksForWorkingSpace = lower.contains("working space") &&
            !isAgentTaskRequest(cmd) &&
            listOf("use", "inside", "in the", "put", "write", "show", "answer").any { lower.contains(it) }
        if (asksForWorkingSpace) {
            workingSpaceResponseMode = true
            val actualQuestion = cmd
                .replace(Regex("(?i)[,; ]*(please )?(use|put|write|show|answer in) (the )?working space[.!?]*$"), "")
                .replace(Regex("(?i)^(please )?(use|open) (the )?working space[:, ]*"), "")
                .trim()
            if (actualQuestion.isBlank()) {
                reply("Working Space mode is ready. Your next answer will appear in the large reading area.")
            } else askIsaacAI(actualQuestion)
            input = ""
            return
        }

        when {
            lower in listOf("open my files", "open files", "open gallery", "choose media", "select a photo", "select a video") -> {
                livingRoomMode = "EDITING"
                workspace = "LIVING_ROOM"
                openMediaPickerRequested = true
                reply("Opening your selected media and files.")
                input = ""
                return
            }

            lower.contains("record video") || lower.contains("take a video") || lower.contains("start video recording") -> {
                recordVideo()
                input = ""
                return
            }

            lower in listOf("go to research room", "open research room", "research room", "research living room") -> {
                livingRoomMode = "RESEARCH"
                workspace = "LIVING_ROOM"
                reply("The Research Living Room is ready. Tell me what you would like to investigate.")
                speakIsaac("Welcome to the Research Living Room. What shall we investigate?")
                input = ""
                return
            }

            lower.startsWith("research ") ||
                lower.startsWith("make research ") ||
                lower.startsWith("do research on ") ||
                lower.contains("research about") -> {
                livingRoomMode = "RESEARCH"
                researchQuery = cmd
                researchExplanation = ""
                workspace = "LIVING_ROOM"
                reply("I have opened the Research Living Room and placed your topic on the large display.")
                speakIsaac("Let's research this together. I have opened the research display.")
                input = ""
                return
            }

            lower in listOf("go to editing room", "open editing room", "editing room", "creative editing room", "creative room") -> {
                livingRoomMode = "EDITING"
                workspace = "LIVING_ROOM"
                reply("The Creative Editing Room is ready.")
                speakIsaac("Welcome to the Creative Editing Room.")
                input = ""
                return
            }

            lower in listOf("go to conversation room", "open conversation room", "conversation room", "go to living room") -> {
                livingRoomMode = "CONVERSATION"
                workspace = "LIVING_ROOM"
                roomAction = "STANDING"
                reply("Welcome to the Conversation Living Room.")
                speakIsaac("Welcome back. I'm here with you.")
                input = ""
                return
            }

            lower in listOf(
                "open living room",
                "living room"
            ) -> {
                livingRoomMode = "CONVERSATION"
                workspace = "LIVING_ROOM"
                roomAction = "STANDING"
                reply("Welcome to the Living Room.")
                speakIsaac("Welcome to the Living Room.")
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

            lower in listOf("open youtube", "watch youtube", "launch youtube") -> {
                val openedApp = installedAppOpener?.invoke("YouTube") ?: false
                if (!openedApp) openChrome("https://www.youtube.com")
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
                hasSequenceWords ||
                isAgentTaskRequest(cmd)

        when {
            adaptiveTaskActive && taskPaused && isTaskFollowUpClarification(cmd) -> {
                taskName = taskName + "\nUSER CLARIFICATION: " + cmd
                taskOrchestrator.resume()
                taskPaused = false
                taskStopRequested = false
                skipCurrentStepOnContinue = false
                reply("I understand. I am adding that instruction to your original task and continuing from the current screen.")
                startAdaptiveTaskExecution()
            }

            isLongTask ->
                runLongTask(cmd)

            lower.contains("enable control") ||
                lower.contains("give you control") ||
                lower.contains("eyes and hands") ->
                openAccessibilitySettings()

            lower.contains("what do you see") ||
                lower.contains("what is on screen") ||
                lower.contains("read the screen") ->
                readPhoneScreen()

            lower.startsWith("click ") ||
                lower.startsWith("tap ") ||
                lower.startsWith("press ") ||
                lower.startsWith("select ") -> {
                val target = cmd.substringAfter(" ").trim()
                clickPhoneButton(target)
            }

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

            lower in listOf("open whatsapp business", "whatsapp business", "open business wa", "business wa") ->
                openWhatsAppBusiness()

            lower in listOf("open google keep", "google keep", "open google notes", "google notes") ->
                openGoogleKeep()

            lower == "open whatsapp" ||
                lower == "whatsapp" ->
                openWhatsApp()

            lower == "open camera" ||
                lower == "camera" ->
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

            lower == "open chatgpt" ||
                lower == "launch chatgpt" ->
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

            lower == "clear chat" ||
                lower == "clear history" ->
                clearChatHistory()

            else ->
                askIsaacAI(cmd)
        }

        input = ""
    }

    // -----------------------------------------------------
    // FILE UPLOAD
    // -----------------------------------------------------

    val backgroundImagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            workspaceBackgroundUri = uri.toString()
            reply("Working Space background image selected.")
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            coroutineScope.launch {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                    // Some providers do not support persistable permissions.
                }

                val fileName = try {
                    context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            cursor.getString(
                                cursor.getColumnIndexOrThrow(
                                    OpenableColumns.DISPLAY_NAME
                                )
                            )
                        } else {
                            null
                        }
                    } ?: uri.lastPathSegment ?: "Selected file"
                } catch (_: Exception) {
                    uri.lastPathSegment ?: "Selected file"
                }

                val mimeType =
                    context.contentResolver.getType(uri) ?: "unknown file type"

                uploadedFileUri = uri
                uploadedFileMimeType = mimeType
                uploadedFileName = fileName

                uploadedFileContext = withContext(Dispatchers.IO) {
                    try {
                        if (
                            mimeType.startsWith("text/") ||
                            fileName.endsWith(".txt", true) ||
                            fileName.endsWith(".csv", true) ||
                            fileName.endsWith(".json", true) ||
                            fileName.endsWith(".xml", true) ||
                            fileName.endsWith(".md", true)
                        ) {
                            context.contentResolver
                                .openInputStream(uri)
                                ?.bufferedReader()
                                ?.use { it.readText().take(40000) }
                                ?: "The file could not be read."
                        } else {
                            "File type: $mimeType. The file has been selected, but this version of the application does not extract its full contents automatically. The current text-only AI model may not be able to interpret this file's visual or PDF contents."
                        }
                    } catch (e: Exception) {
                        "The file was selected, but its contents could not be read: ${e.localizedMessage}"
                    }
                }

                reply(
                    "File selected: $fileName\nI will use the file information available to me. If this version cannot read its contents, I will tell you honestly."
                )
            }
        }
    }

    LaunchedEffect(openMediaPickerRequested) {
        if (openMediaPickerRequested) {
            openMediaPickerRequested = false
            filePickerLauncher.launch(arrayOf("*/*"))
        }
    }

    // -----------------------------------------------------
    // VOICE RECOGNITION
    // -----------------------------------------------------

    val speechRecognizer = remember(context) {
        try {
            if (SpeechRecognizer.isRecognitionAvailable(context)) {
                SpeechRecognizer.createSpeechRecognizer(context)
            } else null
        } catch (_: Exception) {
            null
        }
    }

    DisposableEffect(speechRecognizer) {
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
            }
            override fun onBeginningOfSpeech() {
                isListening = true
                voiceTranscript = ""
            }
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                isListening = false
            }
            override fun onError(error: Int) {
                isListening = false
                voiceResearchMode = false
                val message = when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "Microphone permission is missing. Please allow microphone access."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                        "Voice recognition is busy. Please try again."
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "Voice recognition could not connect. Check your internet and try again."
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        "I did not catch that. Please tap the microphone and speak again."
                    else -> "Voice recognition stopped. Please try again."
                }
                reply(message)
            }
            override fun onResults(results: Bundle?) {
                isListening = false
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (spoken.isNullOrBlank()) {
                    voiceResearchMode = false
                    reply("I did not receive any speech. Please try again.")
                    return
                }
                voiceTranscript = spoken
                if (voiceResearchMode) {
                    voiceResearchMode = false
                    livingRoomMode = "RESEARCH"
                    researchQuery = spoken
                    researchExplanation = ""
                    workspace = "LIVING_ROOM"
                    messages.add(Msg(spoken, true))
                    reply("I have opened the research results on the large display. Ask me to explain any part.")
                    speakIsaac("I have opened the research results for $spoken. What would you like me to explain?")
                    input = ""
                } else {
                    sendCommand(spoken)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                voiceTranscript = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        onDispose {
            try {
                speechRecognizer?.cancel()
                speechRecognizer?.destroy()
            } catch (_: Exception) {
                // Android may already have released the recognizer.
            }
        }
    }

    val microphonePermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (!granted) {
                voiceResearchMode = false
                reply("Microphone permission is required for voice commands.")
            } else if (speechRecognizer == null) {
                voiceResearchMode = false
                reply("No Android speech-recognition service is available on this phone.")
            } else {
                val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE,
                        when (voiceInputLanguage) {
                            "Luganda" -> Locale("lg", "UG")
                            "English" -> Locale("en", "UG")
                            else -> Locale.getDefault()
                        }
                    )
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to MUTEBI ISAAC AI")
                }
                try {
                    speechRecognizer.cancel()
                    speechRecognizer.startListening(speechIntent)
                    isListening = true
                    reply(if (voiceResearchMode) "Listening for your research query..." else "Listening...")
                } catch (_: Exception) {
                    isListening = false
                    voiceResearchMode = false
                    reply("I could not start voice recognition. Please try again.")
                }
            }
        }

    fun requestIsaacVoiceInput(researchMode: Boolean = false) {
        // Let the user interrupt spoken replies and take the next turn naturally.
        if (ttsReady) tts.stop()
        voiceResearchMode = researchMode
        microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    LaunchedEffect(Unit) {
        IsaacNotificationActionBus.pending.collect { pending ->
            if (pending != null) {
                IsaacNotificationActionBus.clear()
                IsaacMessageReaderStore.initialize(context)
                messageReaderPreferences.edit()
                    .putString("voice_context_message_id", pending.messageId)
                    .apply()
                val target = IsaacMessageReaderStore.findById(pending.messageId)
                target?.let { IsaacMessageReaderStore.cancelAutoAcknowledgement(it.id) }
                when (pending.action) {
                    IsaacNotificationListenerService.ACTION_READ -> {
                        if (target != null) {
                            IsaacMessageReaderStore.cancelAutoAcknowledgement(target.id)
                            readIncomingMessage(target)
                            messageReaderPreferences.edit().remove("voice_context_message_id").apply()
                        } else reply("Boss, I could not find that notification preview. It may have expired.")
                    }
                    IsaacNotificationListenerService.ACTION_EXPLAIN -> {
                        if (target != null) {
                            IsaacMessageReaderStore.cancelAutoAcknowledgement(target.id)
                            explainIncomingMessage(target)
                        } else reply("Boss, I could not find that notification preview to explain.")
                    }
                    IsaacNotificationListenerService.ACTION_REPLY -> {
                        if (target != null && target.canReply) {
                            IsaacMessageReaderStore.cancelAutoAcknowledgement(target.id)
                            messageReaderPreferences.edit().putBoolean("voice_context_reply_mode", true).apply()
                            val prompt = "Boss, what would you like me to tell " + target.sender + "?"
                            reply(prompt)
                            speakIsaac(prompt)
                            coroutineScope.launch {
                                delay(1500L)
                                requestIsaacVoiceInput()
                            }
                        } else {
                            reply("Boss, this app did not provide a supported quick-reply action for that message.")
                        }
                    }
                    IsaacNotificationListenerService.ACTION_TALK -> {
                        messageReaderPreferences.edit().remove("voice_context_reply_mode").apply()
                        requestIsaacVoiceInput()
                    }
                }
            }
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
                    reply(
                        "MUTEBI ISAAC AI is now selected as your Home app."
                    )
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
    // DISCOVER INSTALLED APPLICATIONS
    // -----------------------------------------------------

    val installedApps = remember(context) {
        val pm = context.packageManager

        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolvedActivities =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    launcherIntent,
                    PackageManager.ResolveInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(
                    launcherIntent,
                    0
                )
            }

        val discoveredApps = resolvedActivities.mapNotNull { resolveInfo ->
            val activityInfo =
                resolveInfo.activityInfo ?: return@mapNotNull null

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
                // Keep successfully discovered apps.
            }
        }

        // One installed package may publish several launcher activities.
        // Show one entry per app package to prevent duplicate app tiles.
        // Hide only apps that have a matching fixed launcher shortcut.
        // Keep other installed apps (including ChatGPT and native chart apps)
        // available in the installed-app drawer.
        val dockPackageNames = setOf(
            "com.whatsapp",
            "com.android.chrome",
            "net.metaquotes.metatrader5"
        )
        discoveredApps
            .distinctBy { it.packageName }
            .filterNot { app ->
                app.packageName in dockPackageNames ||
                    app.label.equals("Camera", ignoreCase = true)
            }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    installedAppPackageResolver = { requestedName ->
        val resolvedLabel = AdaptiveActionContract.resolveInstalledAppLabel(
            requestedName = requestedName,
            availableLabels = installedApps.map { it.label }
        )
        installedApps.firstOrNull { it.label.equals(resolvedLabel, ignoreCase = true) }?.packageName
    }

    installedAppOpener = { appName ->
        val resolvedLabel = AdaptiveActionContract.resolveInstalledAppLabel(
            requestedName = appName,
            availableLabels = installedApps.map { it.label }
        )
        val match = installedApps.firstOrNull {
            it.label.equals(resolvedLabel, ignoreCase = true)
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

    BackHandler(
        enabled = showDeviceCare || showWorkspaceSettings || showUpdatesPage || workspace != "HOME"
    ) {
        if (showDeviceCare) {
            showDeviceCare = false
            showWorkspaceSettings = true
        } else if (showWorkspaceSettings) {
            showWorkspaceSettings = false
        } else if (showUpdatesPage) {
            showUpdatesPage = false
        } else {
            workspace = "HOME"
        }
    }

    // -----------------------------------------------------
    // LIVING ROOM OR MAIN APPLICATION
    // -----------------------------------------------------

    if (workspace == "TRADING") {
        IsaacTradingWorkspace(onBack = { workspace = "HOME" })
    } else if (workspace == "LIVING_ROOM") {
        IsaacThreeRoomExperience(
            mode = livingRoomMode,
            onModeChange = { livingRoomMode = it },
            voiceEnabled = voiceEnabled,
            isListening = isListening,
            researchTranscript = voiceTranscript,
            researchQuery = researchQuery,
            researchExplanation = researchExplanation,
            isResearchExplaining = isResearchExplaining,
            action = roomAction,
            lampOn = lampOn,
            tvOn = tvOn,
            fanOn = fanOn,
            selectedMediaName = uploadedFileName,
            selectedMediaUri = uploadedFileUri,
            selectedMediaType = uploadedFileMimeType,
            onVoiceToggle = { toggleRoomVoice() },
            onVoiceInput = { requestIsaacVoiceInput(false) },
            onResearchVoiceInput = { requestIsaacVoiceInput(true) },
            onExplainResearch = { explainResearchTopic() },
            onCamera = { openCamera() },
            onRecordVideo = { recordVideo() },
            onChooseMedia = { filePickerLauncher.launch(arrayOf("*/*")) },
            onBack = { workspace = "HOME" },
            onSit = { setRoomAction("SITTING") },
            onStand = { setRoomAction("STANDING") },
            onWave = { setRoomAction("WAVING") },
            onDance = { setRoomAction("DANCING") },
            onTvToggle = {
                tvOn = !tvOn
                roomAction = if (tvOn) {
                    "TV TURNED ON"
                } else {
                    "TV TURNED OFF"
                }
            },
            onLightToggle = {
                lampOn = !lampOn
                roomAction = if (lampOn) {
                    "LIGHT TURNED ON"
                } else {
                    "LIGHT TURNED OFF"
                }
            },
            onFanToggle = {
                fanOn = !fanOn
                roomAction = if (fanOn) {
                    "FAN TURNED ON"
                } else {
                    "FAN TURNED OFF"
                }
            },
            onSofa = { setRoomAction("SITTING ON SOFA") }
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Black)
                .then(
                    if (advancedWorkspaceSettings["ws_page_swipe"] != false) Modifier.pointerInput(showUpdatesPage, workspace) {
                        var horizontalDistance = 0f
                        var startedAtWorkspaceLeftEdge = false
                        detectHorizontalDragGestures(
                            onDragStart = { start ->
                                startedAtWorkspaceLeftEdge =
                                    start.x <= size.width * 0.22f &&
                                    start.y <= size.height * 0.65f
                            },
                            onHorizontalDrag = { _, dragAmount -> horizontalDistance += dragAmount },
                            onDragEnd = {
                                if (!showUpdatesPage && startedAtWorkspaceLeftEdge && horizontalDistance > 70f) {
                                    workspace = "TRADING"
                                } else if (!showUpdatesPage && horizontalDistance < -70f) {
                                    showUpdatesPage = true
                                }
                                horizontalDistance = 0f
                                startedAtWorkspaceLeftEdge = false
                            }
                        )
                    } else Modifier
                )
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // -------------------------------------------------
            // WORKING SPACE PANEL
            // -------------------------------------------------

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(if (compactSplitWindow) 1.8f else if (workspace == "SETTINGS") 1f else workspaceSize * 0.5f)
                    .clip(RoundedCornerShape(displayCornerRadius.dp))
                    .background(selectedWorkspaceBackground())
                    .border(
                        if (displayShowWorkspaceBorder && (advancedWorkspaceSettings["ws_border"] ?: true)) displayBorderWidth.dp else 0.dp,
                        if (displayShowWorkspaceBorder && (advancedWorkspaceSettings["ws_border"] ?: true)) displayAccentColor else Color.Transparent,
                        RoundedCornerShape(if (advancedWorkspaceSettings["ws_rounding"] == false) 0.dp else displayCornerRadius.dp)
                    )
                    .combinedClickable(
                        onClick = {},
                        onLongClick = {
                            val copyText = when (workspace) {
                                "WEB" -> "$workspaceTitle\n$workspaceUrl"
                                "INFO" -> "$workspaceTitle\n\n$workspaceInfo"
                                "HOME" -> "MUTEBI ISAAC AI Working Space"
                                else -> workspaceTitle.ifBlank {
                                    workspace
                                }
                            }

                            clipboard.setText(AnnotatedString(copyText))

                            Toast.makeText(
                                context,
                                "Working Space information copied",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                    .padding(if (advancedWorkspaceSettings["ws_compact_padding"] == true) 4.dp else 10.dp)
            ) {
                if (workspaceBackgroundUri.isNotBlank()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx -> ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageURI(Uri.parse(workspaceBackgroundUri)) } },
                        update = { view -> view.setImageURI(Uri.parse(workspaceBackgroundUri)) }
                    )
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = workspaceBackgroundDim)))
                }
                when (workspace) {
                    "HOME" -> {
                        val hourOfDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                        val greeting = when {
                            hourOfDay < 12 -> "Good morning"
                            hourOfDay < 17 -> "Good afternoon"
                            else -> "Good evening"
                        }

                        Column(
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(3.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (advancedWorkspaceSettings["ws_home_brand"] != false) Row(
                                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        "MUTEBI ISAAC AI",
                                        color = Gold,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.4.sp
                                    )
                                    Text(
                                        "YOUR PERSONAL AI SPACE",
                                        color = Color.LightGray,
                                        fontSize = 9.sp,
                                        letterSpacing = 1.sp
                                    )
                                }
                                if (advancedWorkspaceSettings["ws_home_ready"] != false) Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Color(0xFF153526))
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        "●  READY",
                                        color = Color(0xFF8BE0AE),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            if (advancedWorkspaceSettings["ws_home_clock"] != false) Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(23.dp))
                                    .background(Color(0xFF101827))
                                    .border(1.dp, Color(0xFF263A56), RoundedCornerShape(23.dp))
                                    .padding(horizontal = 18.dp, vertical = 16.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        "LOCAL TIME",
                                        color = Color(0xFFB7C7DC),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.5.sp
                                    )
                                    Text(
                                        "✦  LIVE CLOCK",
                                        color = Color(0xFFFFD98A),
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    currentTime,
                                    color = Color.White,
                                    fontSize = 40.sp,
                                    lineHeight = 44.sp,
                                    fontWeight = FontWeight.Light,
                                    fontFamily = FontFamily.SansSerif
                                )
                                if (advancedWorkspaceSettings["ws_home_date"] != false) Text(
                                    currentDate,
                                    color = Color(0xFFB7C7DC),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.height(12.dp))
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(Color(0xFF293A50))
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    "A little more time for what matters.",
                                    color = Color(0xFFD6E0ED),
                                    fontSize = 11.sp
                                )
                            }

                            if (advancedWorkspaceSettings["ws_home_greeting"] != false) Row(
                                Modifier.fillMaxWidth().padding(horizontal = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier
                                        .size(54.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF242015))
                                        .border(1.5.dp, Gold, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("✧", color = Gold, fontSize = 31.sp)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        greeting,
                                        color = selectedWorkspaceTextColor(),
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        "Welcome back",
                                        color = selectedWorkspaceTextColor(true),
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "What would you like to get done today?",
                                        color = selectedWorkspaceTextColor(),
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            if (advancedWorkspaceSettings["ws_home_talk"] != false) Button(
                                onClick = {
                                    requestIsaacVoiceInput(false)
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(15.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Gold,
                                    contentColor = Black
                                )
                            ) {
                                Text("🎙   TALK TO ISAAC", fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            }

                            if (advancedWorkspaceSettings["ws_home_status"] != false) Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(15.dp))
                                        .background(Color(0xFF151D19))
                                        .border(1.dp, Color(0xFF284B37), RoundedCornerShape(15.dp))
                                        .padding(11.dp)
                                ) {
                                    Text("AI ASSISTANT", color = Color(0xFFB7C7DC), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(5.dp))
                                    Text("●  READY", color = Color(0xFF8BE0AE), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    Text("Ask, learn and create", color = Color.LightGray, fontSize = 9.sp)
                                }
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(15.dp))
                                        .background(Color(0xFF171B26))
                                        .border(1.dp, Color(0xFF303C59), RoundedCornerShape(15.dp))
                                        .padding(11.dp)
                                ) {
                                    Text("PHONE CONTROL", color = Color(0xFFB7C7DC), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        if (accessibilityEnabled) "●  ENABLED" else "○  SETUP NEEDED",
                                        color = if (accessibilityEnabled) Color(0xFF8BE0AE) else Color(0xFFFFC36A),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        if (accessibilityConnected) "Service connected" else "Accessibility service",
                                        color = Color.LightGray,
                                        fontSize = 9.sp
                                    )
                                }
                            }

                            if (advancedWorkspaceSettings["ws_home_tagline"] != false) Text(
                                "Your assistant. Your workspace. Your day.",
                                color = Color(0xFF9A9A9A),
                                fontSize = 10.sp,
                                letterSpacing = 0.3.sp,
                                modifier = Modifier.padding(top = 1.dp, bottom = 4.dp)
                            )
                        }
                    }

                    "WEB" -> {
                        Column(Modifier.fillMaxSize()) {
                            if (advancedWorkspaceSettings["ws_browser_controls"] != false) Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                if (advancedWorkspaceSettings["ws_page_title"] != false) Text(
                                    workspaceTitle,
                                    color = Gold,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                if (workspaceShowResearchUpload && advancedWorkspaceSettings["ws_research_upload"] != false) {
                                    Box(
                                        Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .border(1.dp, displayAccentColor, CircleShape)
                                            .background(GoldDark)
                                            .clickable { filePickerLauncher.launch(arrayOf("*/*")) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("+", color = displayAccentColor, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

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
                                color = selectedWorkspaceTextColor(true),
                                fontWeight = selectedWorkspaceFontWeight(),
                                fontSize = workspaceTextSize.sp
                            )

                            Spacer(Modifier.height(15.dp))

                            RichResponseContent(
                                content = workspaceInfo,
                                textColor = selectedWorkspaceTextColor(true),
                                fontSize = workspaceTextSize,
                                textWeight = selectedWorkspaceFontWeight(),
                                onCopy = { clipboard.setText(AnnotatedString(it)) }
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { clipboard.setText(AnnotatedString(workspaceInfo)) }, colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Black)) {
                                Text("COPY RESPONSE")
                            }
                            Spacer(Modifier.height(20.dp))

                            Text(
                                "Long-press this Working Space to copy its text.",
                                color = selectedWorkspaceTextColor(),
                                fontSize = 12.sp
                            )
                        }
                    }

                    "MESSAGE_READER" -> {
                        IsaacMessageReaderScreen(
                            messages = messageReaderMessages,
                            hasNotificationAccess = notificationAccessGranted,
                            enabled = messageReaderEnabled,
                            announcementsEnabled = messageAnnouncementsEnabled,
                            autoAcknowledgeEnabled = messageAutoAcknowledgeEnabled,
                            onEnabledChange = { messageReaderEnabled = it },
                            onAnnouncementsChange = { messageAnnouncementsEnabled = it },
                            onAutoAcknowledgeChange = { messageAutoAcknowledgeEnabled = it },
                            onOpenAccessSettings = { openNotificationListenerSettings() },
                            onRead = { readIncomingMessage(it) },
                            onExplain = { explainIncomingMessage(it) },
                            onReply = {
                                if (it.canReply) {
                                    IsaacMessageReaderStore.cancelAutoAcknowledgement(it.id)
                                    pendingMessageReply = it
                                    pendingMessageReplyText = ""
                                    reply("Boss, what would you like me to tell " + it.sender + "?")
                                }
                            },
                            onPlay = {
                                if (it.mediaUri.isNotBlank()) {
                                    selectedMessageMediaUri = it.mediaUri
                                    workspace = "MESSAGE_MEDIA"
                                }
                            },
                            onSummarize = { processCommunicationCommand("summarize my messages") }
                        )
                    }

                    "MESSAGE_MEDIA" -> {
                        IsaacMessageMediaScreen(
                            mediaUri = selectedMessageMediaUri,
                            onBack = { workspace = "MESSAGE_READER" },
                            onPlaybackError = {
                                Toast.makeText(context, "This app did not grant access to the video file.", Toast.LENGTH_LONG).show()
                            }
                        )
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
                                if (isThinking) {
                                    "ISAAC IS THINKING..."
                                } else {
                                    "Your AI conversation is active."
                                },
                                color = selectedWorkspaceTextColor(),
                                fontSize = workspaceTextSize.sp
                            )
                        }
                    }

                    "HISTORY" -> {
                        Column(Modifier.fillMaxSize()) {
                            Text(
                                "CONVERSATION HISTORY",
                                color = selectedWorkspaceTextColor(true),
                                fontWeight = FontWeight.Bold,
                                fontSize = workspaceTextSize.sp
                            )

                            Spacer(Modifier.height(8.dp))

                            LazyColumn(Modifier.fillMaxSize()) {
                                items(messages) { message ->
                                    Text(
                                        (if (message.isMe) "YOU: " else "ISAAC: ") +
                                            message.text,
                                        color = selectedWorkspaceTextColor(
                                            !message.isMe
                                        ),
                                        fontSize = workspaceTextSize.sp,
                                        modifier = Modifier.padding(6.dp)
                                    )
                                }
                            }
                        }
                    }

                    "SETTINGS" -> {
                        IsaacProfessionalSettingsScreen(
                            speechRate = voiceSpeechRate,
                            onSpeechRateChange = {
                                voiceSpeechRate = it
                                settingsPreferences.edit().putFloat("voice_speech_rate", it).apply()
                            },
                            inputLanguage = voiceInputLanguage,
                            onInputLanguageChange = {
                                voiceInputLanguage = it
                                settingsPreferences.edit().putString("voice_input_language", it).apply()
                            },
                            responseLanguage = responseLanguage,
                            onResponseLanguageChange = {
                                responseLanguage = it
                                settingsPreferences.edit().putString("response_language", it).apply()
                            },
                            accentColorName = displayAccentName,
                            onAccentColorChange = {
                                displayAccentName = it
                                settingsPreferences.edit().putString("display_accent_color", it).apply()
                            },
                            borderWidth = displayBorderWidth,
                            onBorderWidthChange = {
                                displayBorderWidth = it
                                settingsPreferences.edit().putFloat("display_border_width", it).apply()
                            },
                            cornerRadius = displayCornerRadius,
                            onCornerRadiusChange = {
                                displayCornerRadius = it
                                settingsPreferences.edit().putFloat("display_corner_radius", it).apply()
                            },
                            onDisplaySettingChanged = { key, enabled ->
                                when (key) {
                                    "display_01" -> displayShowWorkspaceBorder = enabled
                                    "display_02" -> displayShowChatBorder = enabled
                                }
                            },
                            onBack = { workspace = "HOME" },
                            onWorkingSpaceSettings = { showWorkspaceSettings = true },
                            onMakeHome = { requestIsaacHome() },
                            onClearHistory = { clearChatHistory() },
                            onOpenMetaTrader = { openMetaTrader() },
                            onOpenAccessibility = { openAccessibilitySettings() },
                            onTestEyes = { readPhoneScreen() },
                            onTestScroll = { performPhoneGesture("SCROLL_DOWN") }
                        )
                    }
                }

                if (advancedWorkspaceSettings["ws_menu"] != false) Box(Modifier.align(Alignment.TopEnd).padding(2.dp)) {
                    Text("⋮", color = Gold, fontSize = 27.sp, modifier = Modifier.clickable { showWorkspaceMenu = true }.padding(horizontal = 8.dp, vertical = 2.dp))
                    DropdownMenu(expanded = showWorkspaceMenu, onDismissRequest = { showWorkspaceMenu = false }, modifier = Modifier.background(Color(0xFF202020))) {
                        if (workspaceShowCopyControls && advancedWorkspaceSettings["ws_copy_controls"] != false) {
                            DropdownMenuItem(
                                text = { Text("Copy conversation", color = Color.White) },
                                onClick = {
                                    showWorkspaceMenu = false
                                    val conversationText = messages.joinToString("\n\n") {
                                        (if (it.isMe) "YOU: " else "ISAAC: ") + it.text
                                    }
                                    clipboard.setText(AnnotatedString(conversationText))
                                    Toast.makeText(context, "Conversation copied", Toast.LENGTH_SHORT).show()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Copy Working Space", color = Color.White) },
                                onClick = {
                                    showWorkspaceMenu = false
                                    val copyText = when (workspace) {
                                        "WEB" -> workspaceTitle + "\n" + workspaceUrl
                                        "INFO" -> workspaceTitle + "\n\n" + workspaceInfo
                                        else -> workspaceTitle.ifBlank { workspace }
                                    }
                                    clipboard.setText(AnnotatedString(copyText))
                                    Toast.makeText(context, "Working Space copied", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                        DropdownMenuItem(text = { Text("Message Reader", color = Color.White) }, onClick = { showWorkspaceMenu = false; workspace = "MESSAGE_READER" })
                        DropdownMenuItem(text = { Text("Working Space settings", color = Color.White) }, onClick = { showWorkspaceMenu = false; showWorkspaceSettings = true })
                        DropdownMenuItem(text = { Text("Updates and news", color = Color.White) }, onClick = { showWorkspaceMenu = false; showUpdatesPage = true })
                        DropdownMenuItem(text = { Text("Home workspace", color = Color.White) }, onClick = { showWorkspaceMenu = false; workspace = "HOME" })
                    }
                }

                // Task status remains visible without replacing the workspace.
                if ((taskRunning || taskPaused || isThinking) && advancedWorkspaceSettings["ws_task_status"] != false) {
                    Column(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color.Black.copy(alpha = 0.75f))
                            .padding(7.dp)
                    ) {
                        Text(
                            when {
                                taskRunning ->
                                    "ISAAC WORKING: ${currentTaskStep + 1}/${taskSteps.size}"

                                taskPaused ->
                                    "TASK PAUSED — SAY CONTINUE OR STOP TASK"

                                else ->
                                    "ISAAC IS THINKING..."
                            },
                            color = Gold,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(5.dp))

            // Settings are available from the Working Space three-dot menu.

            if (uploadedFileName.isNotBlank()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "ATTACHED: $uploadedFileName",
                        color = Gold,
                        fontSize = 10.sp,
                        modifier = Modifier.weight(1f)
                    )

                    Text(
                        "REMOVE",
                        color = Color.LightGray,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clickable {
                                uploadedFileName = ""
                                uploadedFileContext = ""
                            }
                            .padding(5.dp)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // -------------------------------------------------
            // LOWER CHAT AND LIVING ROOM PANELS
            // -------------------------------------------------

            if (workspace != "SETTINGS" && workspaceSize < 20) Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(if (compactSplitWindow) 0.5f else if (workspaceFocusMode) 0.55f else 0.88f),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1.25f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(18.dp))
                        .background(DarkBox)
                        .border(
                            if (displayShowChatBorder) 3.dp else 0.dp,
                            if (displayShowChatBorder) displayAccentColor else Color.Transparent,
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
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = if (message.isMe) {
                                    Arrangement.End
                                } else {
                                    Arrangement.Start
                                }
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(0.94f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (advancedWorkspaceSettings["ws_message_cards"] == false) Color.Transparent
                                            else if (message.isMe) GoldDark else Color(0xFF242424)
                                        )
                                        .border(
                                            0.7.dp,
                                            GoldDark,
                                            RoundedCornerShape(12.dp)
                                        )
                                        .padding(if (advancedWorkspaceSettings["ws_compact_messages"] == true) 5.dp else 9.dp)
                                ) {
                                    Column {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            if (advancedWorkspaceSettings["ws_sender_labels"] != false) Text(if (message.isMe) "YOU" else "ISAAC", color = Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            Text("COPY", color = Gold, fontSize = 10.sp, modifier = Modifier.clickable {
                                                clipboard.setText(AnnotatedString(message.text))
                                                Toast.makeText(context, "Message copied", Toast.LENGTH_SHORT).show()
                                            }.padding(4.dp))
                                        }
                                        Spacer(Modifier.height(5.dp))
                                        RichResponseContent(
                                            content = message.text,
                                            textColor = Color.White,
                                            fontSize = 12,
                                            textWeight = FontWeight.Normal,
                                            onCopy = { clipboard.setText(AnnotatedString(it)) }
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

                if (showLivingRoomPanel && !workspaceFocusMode && !compactSplitWindow && workspace != "SETTINGS" && workspaceSize < 20) Box(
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
                        .clickable {
                            workspace = "LIVING_ROOM"
                        }
                ) {
                    IsaacLivingRoomMiniPreview()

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
                        Modifier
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
                        Modifier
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

            if (!compactSplitWindow && workspace != "SETTINGS" && workspaceSize < 20 && advancedWorkspaceSettings["ws_dock"] != false) {
            Spacer(Modifier.height(8.dp))

            // -------------------------------------------------
            // APP DOCK
            // -------------------------------------------------

            val shortcuts = listOf(
                DockShortcut("settings", "⚙", "Settings") { openSettings() },
                DockShortcut("camera", "📷", "Camera") { openCamera() },
                DockShortcut("search", "🔍", "Search") {
                    openSearch(input.ifBlank { "ISAAC AI" })
                },
                DockShortcut("whatsapp", "💬", "WhatsApp") { openWhatsApp() },
                DockShortcut("marketing", "📢", "Marketing") { openMarketing() },
                DockShortcut("tradingview", "📈", "TradingView") { openTradingView() },
                DockShortcut("mt5", "MT5", "MetaTrader") { openMetaTrader() },
                DockShortcut("chrome", "🌐", "Chrome") { openChrome() },
                DockShortcut("google", "G", "Google") { openGoogle() }
            )

            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(shortcuts, key = { it.id }) { shortcut ->
                    LabeledDockButton(
                        icon = shortcut.icon,
                        label = shortcut.label,
                        onClick = shortcut.action
                    )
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

            }

            // -------------------------------------------------
            // MESSAGE INPUT
            // -------------------------------------------------

            if ((workspaceSize < 20 || workspace == "SETTINGS") && advancedWorkspaceSettings["ws_composer"] != false) Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = {
                        Text(
                            if (advancedWorkspaceSettings["ws_input_hint"] == false) "" else "Type here...",
                            color = Color.LightGray
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp, max = 144.dp)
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
                    singleLine = false,
                    minLines = 1,
                    maxLines = 5
                )

                Spacer(Modifier.width(5.dp))

                Box(
                    Modifier
                        .size(if (advancedWorkspaceSettings["ws_large_targets"] == true) 52.dp else 45.dp)
                        .clip(CircleShape)
                        .border(1.dp, Gold, CircleShape)
                        .background(GoldDark)
                        .clickable {
                            requestIsaacVoiceInput(true)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (isListening) "●" else "🎙", fontSize = 21.sp)
                }

                Spacer(Modifier.width(5.dp))

                Box(
                    Modifier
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

            if (!compactSplitWindow && workspace != "SETTINGS" && workspaceSize < 20 && advancedWorkspaceSettings["ws_bottom_nav"] != false) {
            // -------------------------------------------------
            // BOTTOM NAVIGATION
            // -------------------------------------------------

            Row(
                Modifier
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

    if (showUpdatesPage) {
        UpdatesNewsPage(dataSaver = workspaceDataSaver || advancedWorkspaceSettings["ws_pause_refresh"] == true, refreshInterval = workspaceRefreshInterval, keepOpen = workspaceKeepUpdatesOpen, browserZoom = advancedWorkspaceSettings["ws_browser_zoom"] != false, imagePreview = advancedWorkspaceSettings["ws_image_preview"] != false, mediaFit = advancedWorkspaceSettings["ws_media_fit"] != false, onBack = { showUpdatesPage = false })
    }

    // Dialog is drawn over the current screen; it does not replace the workspace.
    if (pendingMessageReply != null) {
        val target = pendingMessageReply!!
        AlertDialog(
            onDismissRequest = {
                pendingMessageReply = null
                pendingMessageReplyText = ""
            },
            title = { Text("Confirm reply to " + target.sender, color = Gold) },
            text = {
                Column {
                    Text("Review the reply before sending. You can type here if the main composer is hidden.", color = Color.LightGray)
                    Spacer(Modifier.height(8.dp))
                    TextField(
                        value = pendingMessageReplyText,
                        onValueChange = { pendingMessageReplyText = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Write your reply...") },
                        colors = TextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedContainerColor = Color(0xFF242424),
                            unfocusedContainerColor = Color(0xFF242424),
                            cursorColor = Gold
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = pendingMessageReplyText.isNotBlank(),
                    onClick = {
                    if (IsaacMessageReaderStore.sendReply(context, target.id, pendingMessageReplyText)) {
                        reply("Boss, your reply was handed to " + target.appName + " using its quick-reply action.")
                        speakIsaac("Reply sent, boss.")
                    } else {
                        reply("Boss, the app no longer exposes a quick-reply action. Nothing was sent.")
                    }
                    pendingMessageReply = null
                    pendingMessageReplyText = ""
                }) { Text("SEND REPLY", color = Gold) }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingMessageReply = null
                    pendingMessageReplyText = ""
                    reply("Reply cancelled. Nothing was sent.")
                }) { Text("CANCEL", color = Color.LightGray) }
            },
            containerColor = Color(0xFF171717)
        )
    }

    if (pendingAppLaunch != null) {
        val app = pendingAppLaunch!!
        AlertDialog(
            onDismissRequest = { pendingAppLaunch = null },
            title = { Text("Open ${app.label}?", color = Gold) },
            text = { Text("Allow MUTEBI ISAAC AI to open this installed application?", color = Color.White) },
            confirmButton = {
                TextButton(onClick = {
                    pendingAppLaunch = null
                    launchDiscoveredAppNow(app)
                }) { Text("OPEN", color = Gold) }
            },
            dismissButton = {
                TextButton(onClick = { pendingAppLaunch = null }) { Text("CANCEL", color = Color.LightGray) }
            },
            containerColor = Color(0xFF171717)
        )
    }

    if (showWorkspaceSettings) {
        WorkingSpaceSettingsDialog(
            size = workspaceSize,
            onSizeChange = { workspaceSize = it },
            backgroundName = workspaceBackground,
            onBackgroundChange = { workspaceBackground = it },
            textColorName = workspaceTextColor,
            onTextColorChange = { workspaceTextColor = it },
            textSize = workspaceTextSize,
            onTextSizeChange = { workspaceTextSize = it },
            textStyle = workspaceTextStyle,
            onTextStyleChange = { workspaceTextStyle = it },
            backgroundImageUri = workspaceBackgroundUri,
            onChooseBackgroundImage = { backgroundImagePickerLauncher.launch(arrayOf("image/*")) },
            onRemoveBackgroundImage = { workspaceBackgroundUri = "" },
            backgroundDim = workspaceBackgroundDim,
            onBackgroundDimChange = { workspaceBackgroundDim = it },
            dataSaver = workspaceDataSaver,
            onDataSaverChange = { workspaceDataSaver = it },
            focusMode = workspaceFocusMode,
            onFocusModeChange = { workspaceFocusMode = it },
            showLivingRoom = showLivingRoomPanel,
            onShowLivingRoomChange = { showLivingRoomPanel = it },
            refreshInterval = workspaceRefreshInterval,
            onRefreshIntervalChange = { workspaceRefreshInterval = it },
            autoScrollResponses = workspaceAutoScrollResponses,
            onAutoScrollResponsesChange = { workspaceAutoScrollResponses = it },
            keepUpdatesOpen = workspaceKeepUpdatesOpen,
            onKeepUpdatesOpenChange = { workspaceKeepUpdatesOpen = it },
            showCopyControls = workspaceShowCopyControls,
            onShowCopyControlsChange = { workspaceShowCopyControls = it },
            showResearchUpload = workspaceShowResearchUpload,
            onShowResearchUploadChange = { workspaceShowResearchUpload = it },
            extendedScroll = workspaceExtendedScroll,
            onExtendedScrollChange = { workspaceExtendedScroll = it },
            advancedSettings = advancedWorkspaceSettings,
            onAdvancedSettingChange = { key, enabled ->
                advancedWorkspaceSettings[key] = enabled
                preferences.edit().putBoolean(key, enabled).apply()
            },
            onOpenDeviceCare = {
                showWorkspaceSettings = false
                showDeviceCare = true
            },
            onDismiss = {
                showWorkspaceSettings = false
            }
        )
    }

    if (showDeviceCare) {
        DeviceCareScreen(
            onClose = {
                showDeviceCare = false
                showWorkspaceSettings = true
            }
        )
    }
}

@Composable
private fun UpdatesNewsPage(dataSaver: Boolean, refreshInterval: String, keepOpen: Boolean, browserZoom: Boolean, imagePreview: Boolean, mediaFit: Boolean, onBack: () -> Unit) {
    val categories = listOf("Top stories", "Uganda", "World", "Technology & AI", "Business", "Forex & Gold", "Sports", "Weather")
    var selectedCategory by remember { mutableStateOf("Top stories") }
    var selectedSource by remember { mutableStateOf("All sources") }
    var refreshKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(selectedCategory, dataSaver, refreshInterval) {
        val interval = when (refreshInterval) {
            "15 minutes" -> 15L * 60L * 1000L
            "30 minutes" -> 30L * 60L * 1000L
            "1 hour" -> 60L * 60L * 1000L
            else -> 0L
        }
        if (!dataSaver && interval > 0L) {
            while (true) {
                delay(interval)
                refreshKey++
            }
        }
    }
    val query = when (selectedCategory) {
        "Top stories" -> "Uganda world breaking news"
        "Uganda" -> "Uganda latest news"
        "World" -> "world breaking news"
        "Technology & AI" -> "technology artificial intelligence news"
        "Business" -> "business economy news"
        "Forex & Gold" -> "forex gold market news"
        "Sports" -> "sports news"
        else -> "Uganda weather forecast"
    }
    val sourceFilter = when (selectedSource) {
        "BBC News" -> "site:bbc.com"
        "Reuters" -> "site:reuters.com"
        "Daily Monitor" -> "site:monitor.co.ug"
        "New Vision" -> "site:newvision.co.ug"
        "TechCrunch" -> "site:techcrunch.com"
        "CNBC" -> "site:cnbc.com"
        else -> ""
    }
    val encoded = java.net.URLEncoder.encode("$query $sourceFilter", "UTF-8")
    val newsUrl = if (selectedCategory == "Weather") {
        "https://www.google.com/search?q=weather+in+Uganda"
    } else {
        "https://news.google.com/search?q=$encoded&hl=en-UG&gl=UG&ceid=UG:en"
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(Black)
            .then(
                if (keepOpen) Modifier else Modifier.pointerInput(Unit) {
                    var distance = 0f
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, delta -> distance += delta },
                        onDragEnd = { if (distance > 90f) onBack(); distance = 0f }
                    )
                }
            )
            .padding(10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("ISAAC LIVE UPDATES", color = Gold, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Row {
                Text("↻", color = Gold, fontSize = 23.sp, modifier = Modifier.clickable { refreshKey++ }.padding(7.dp))
                Text("✕", color = Gold, fontSize = 22.sp, modifier = Modifier.clickable { onBack() }.padding(7.dp))
            }
        }
        Text(if (dataSaver) "Data saver is on · Updates load when this page opens" else "Publisher and publication time appear with each result. Developing stories can change.", color = Color.LightGray, fontSize = 11.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            items(categories) { category ->
                Button(onClick = { selectedCategory = category; refreshKey++ }, colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedCategory == category) Gold else GoldDark,
                    contentColor = if (selectedCategory == category) Black else Gold
                ), contentPadding = PaddingValues(horizontal = 9.dp, vertical = 3.dp)) { Text(category, fontSize = 10.sp) }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            items(listOf("All sources", "BBC News", "Reuters", "Daily Monitor", "New Vision", "TechCrunch", "CNBC")) { source ->
                Button(onClick = { selectedSource = source; refreshKey++ }, colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedSource == source) Gold else Color(0xFF252525),
                    contentColor = if (selectedSource == source) Black else Gold
                ), contentPadding = PaddingValues(horizontal = 9.dp, vertical = 3.dp)) { Text(source, fontSize = 10.sp) }
            }
        }
        key(selectedCategory, selectedSource, refreshKey) {
            AndroidView(modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)), factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.builtInZoomControls = browserZoom
                    settings.displayZoomControls = false
                    settings.loadsImagesAutomatically = imagePreview
                    settings.loadWithOverviewMode = mediaFit
                    settings.useWideViewPort = mediaFit
                    webViewClient = WebViewClient()
                    loadUrl(newsUrl)
                }
            }, update = { view -> if (refreshKey > 0) view.reload() })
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
    Column(
        modifier = Modifier.width(54.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier
                .size(35.dp)
                .clip(CircleShape)
                .border(1.3.dp, Gold, CircleShape)
                .background(Black)
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = Modifier.size(24.dp),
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
        Text(
            text = app.label,
            color = Color.White,
            fontSize = 8.sp,
            maxLines = 1,
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LabeledDockButton(
    icon: String,
    label: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier.width(54.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier
                .size(35.dp)
                .clip(CircleShape)
                .border(1.3.dp, Gold, CircleShape)
                .background(Black)
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = icon,
                color = Gold,
                fontSize = if (icon == "MT5" || icon == "G") 11.sp else 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
        Text(
            text = label,
            color = Color.White,
            fontSize = 8.sp,
            maxLines = 1,
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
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
        Modifier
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
