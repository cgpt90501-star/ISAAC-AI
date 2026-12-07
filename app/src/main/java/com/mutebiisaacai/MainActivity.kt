package com.mutebi.isaacai

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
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
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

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

        setContent {
            MaterialTheme {
                IsaacApp()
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

@Composable
private fun IsaacLivingRoomScreen(
    voiceEnabled: Boolean,
    onVoiceToggle: () -> Unit,
    onBack: () -> Unit,
    onSit: () -> Unit,
    onStand: () -> Unit,
    onWave: () -> Unit,
    onDance: () -> Unit,
    onTvToggle: () -> Unit,
    onLightToggle: () -> Unit,
    onFanToggle: () -> Unit,
    onSofa: () -> Unit,
    onTradingView: () -> Unit,
    onYouTube: () -> Unit,
    lampOn: Boolean,
    tvOn: Boolean,
    fanOn: Boolean,
    action: String
) {
    val transition = rememberInfiniteTransition(label = "room_animation")

    val fanRotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "fan_rotation"
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(Black)
    ) {
        IsaacLivingRoomImage()

        if (!lampOn) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.48f))
            )
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RoomButton("← HOME", onBack)

                Text(
                    "MUTEBI ISAAC",
                    color = Gold,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                RoomButton(
                    if (voiceEnabled) "🔊" else "🔇",
                    onVoiceToggle
                )
            }

            Spacer(Modifier.weight(1f))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround
            ) {
                Text(
                    if (tvOn) "📺 TV ON" else "📺 TV OFF",
                    color = Gold
                )

                Text(
                    if (lampOn) "💡 LIGHT ON" else "💡 LIGHT OFF",
                    color = Gold
                )

                Text(
                    if (fanOn) "🌀 FAN ON" else "🌀 FAN OFF",
                    color = Gold,
                    modifier = Modifier.rotate(
                        if (fanOn) fanRotation else 0f
                    )
                )
            }

            Spacer(Modifier.height(10.dp))

            Text(
                "ISAAC: $action",
                color = Gold,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .background(
                        Color.Black.copy(alpha = 0.75f),
                        RoundedCornerShape(10.dp)
                    )
                    .padding(
                        horizontal = 12.dp,
                        vertical = 7.dp
                    )
            )

            Spacer(Modifier.height(12.dp))

            Text(
                "ISAAC'S ACTIONS",
                color = Gold,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(7.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RoomButton("SIT", onSit, Modifier.weight(1f))
                RoomButton("STAND", onStand, Modifier.weight(1f))
                RoomButton("WAVE", onWave, Modifier.weight(1f))
                RoomButton("DANCE", onDance, Modifier.weight(1f))
            }

            Spacer(Modifier.height(12.dp))

            Text(
                "ROOM CONTROLS",
                color = Gold,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(7.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RoomButton(
                    if (tvOn) "TV OFF" else "TV ON",
                    onTvToggle,
                    Modifier.weight(1f)
                )

                RoomButton(
                    if (lampOn) "LIGHT OFF" else "LIGHT ON",
                    onLightToggle,
                    Modifier.weight(1f)
                )

                RoomButton(
                    if (fanOn) "FAN OFF" else "FAN ON",
                    onFanToggle,
                    Modifier.weight(1f)
                )

                RoomButton("SOFA", onSofa, Modifier.weight(1f))
            }

            Spacer(Modifier.height(8.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RoomButton(
                    "OPEN YOUTUBE",
                    onYouTube,
                    Modifier.weight(1f)
                )

                RoomButton(
                    "TRADINGVIEW",
                    onTradingView,
                    Modifier.weight(1f)
                )
            }
        }
    }
}

// ---------------------------------------------------------
// COMPACT TOP-RIGHT WORKING SPACE SETTINGS POPUP (FIX 4 & 6)
// ---------------------------------------------------------

@Composable
private fun CompactWorkingSpaceSettingsPopup(
    size: Int,
    onSizeChange: (Int) -> Unit,
    paddingDp: Int,
    onPaddingChange: (Int) -> Unit,
    gridEnabled: Boolean,
    onGridToggle: (Boolean) -> Unit,
    backgroundName: String,
    onBackgroundChange: (String) -> Unit,
    textColorName: String,
    onTextColorChange: (String) -> Unit,
    textSize: Int,
    onTextSizeChange: (Int) -> Unit,
    textStyle: String,
    onTextStyleChange: (String) -> Unit,
    onSaveAndClose: () -> Unit,
    onDismiss: () -> Unit
) {
    Popup(
        alignment = Alignment.TopEnd,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Surface(
            modifier = Modifier
                .padding(top = 34.dp, end = 6.dp)
                .widthIn(min = 240.dp, max = 290.dp)
                .heightIn(max = 350.dp),
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF171717).copy(alpha = 0.96f),
            border = androidx.compose.foundation.BorderStroke(1.5.dp, Gold),
            shadowElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "SPACE SETTINGS",
                        color = Gold,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    Text(
                        "✕",
                        color = Gold,
                        fontSize = 15.sp,
                        modifier = Modifier
                            .clickable { onDismiss() }
                            .padding(horizontal = 4.dp)
                    )
                }

                // 1. Scale 1..6 (Default 2; 6 reaches ~6.6/7)
                Text(
                    "Size Scale: $size / 6 (Base 2)",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(GoldDark)
                            .clickable(enabled = size > 1) {
                                onSizeChange((size - 1).coerceAtLeast(1))
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("−", color = Gold, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }

                    Slider(
                        value = size.toFloat(),
                        onValueChange = {
                            onSizeChange(it.roundToInt().coerceIn(1, 6))
                        },
                        valueRange = 1f..6f,
                        steps = 4,
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = Gold,
                            activeTrackColor = Gold,
                            inactiveTrackColor = GoldDark
                        )
                    )

                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Gold)
                            .clickable(enabled = size < 6) {
                                onSizeChange((size + 1).coerceAtMost(6))
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("+", color = Black, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // 2. Padding
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Padding: ${paddingDp}dp",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(4, 10, 16).forEach { p ->
                            CompactChip(
                                label = "${p}dp",
                                selected = paddingDp == p,
                                onClick = { onPaddingChange(p) }
                            )
                        }
                    }
                }

                // 3. Grid overlay toggle
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Grid Overlay",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        CompactChip(
                            label = if (gridEnabled) "ON" else "OFF",
                            selected = gridEnabled,
                            onClick = { onGridToggle(!gridEnabled) }
                        )
                    }
                }

                // 4. Background Colour
                Text(
                    "Space Colour",
                    color = Gold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                CompactWrapChoices(
                    items = listOf("Black", "White", "Black and Gold", "Orange"),
                    selected = backgroundName,
                    onSelect = onBackgroundChange
                )

                // 5. Text Colour
                Text(
                    "Text Colour",
                    color = Gold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                CompactWrapChoices(
                    items = listOf("Black", "Green", "Orange", "White", "AI Auto"),
                    selected = textColorName,
                    onSelect = onTextColorChange
                )

                // 6. Text Size
                Text(
                    "Text Size: ${textSize}sp",
                    color = Gold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(12, 14, 16, 20, 24).forEach { s ->
                        CompactChip(
                            label = "$s",
                            selected = textSize == s,
                            onClick = { onTextSizeChange(s) }
                        )
                    }
                }

                // 7. Text Style
                Text(
                    "Text Style",
                    color = Gold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                CompactWrapChoices(
                    items = listOf("Bold", "Normal", "AI Auto"),
                    selected = textStyle,
                    onSelect = onTextStyleChange
                )

                Button(
                    onClick = onSaveAndClose,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Gold,
                        contentColor = Black
                    ),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    Text(
                        "SAVE",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) Gold else Color(0xFF262626))
            .border(
                0.7.dp,
                if (selected) Gold else GoldDark,
                RoundedCornerShape(6.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 7.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Black else Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompactWrapChoices(
    items: List<String>,
    selected: String,
    onSelect: (String) -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items.forEach { item ->
            CompactChip(
                label = item,
                selected = selected == item,
                onClick = { onSelect(item) }
            )
        }
    }
}

@Composable
private fun WorkingSpaceGridOverlay(
    modifier: Modifier = Modifier,
    lineColor: Color = Gold.copy(alpha = 0.16f)
) {
    Canvas(modifier = modifier) {
        val cols = 4
        val rows = 4
        val stepX = size.width / cols
        val stepY = size.height / rows

        for (c in 1 until cols) {
            val x = stepX * c
            drawLine(
                color = lineColor,
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = 1.dp.toPx()
            )
        }
        for (r in 1 until rows) {
            val y = stepY * r
            drawLine(
                color = lineColor,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.dp.toPx()
            )
        }
    }
}

// ---------------------------------------------------------
// MAIN ISAAC APPLICATION
// ---------------------------------------------------------

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun IsaacApp() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val preferences = remember {
        context.getSharedPreferences(
            "isaac_workspace_preferences",
            Context.MODE_PRIVATE
        )
    }

    // Default scale is 2; range is 1..6 (where 6 expands to ~6.6/7)
    var workspaceSize by remember {
        mutableIntStateOf(
            preferences.getInt("workspace_size", 2).coerceIn(1, 6)
        )
    }

    var workspacePadding by remember {
        mutableIntStateOf(
            preferences.getInt("workspace_padding", 10).coerceIn(0, 24)
        )
    }

    var workspaceGridEnabled by remember {
        mutableStateOf(
            preferences.getBoolean("workspace_grid_enabled", false)
        )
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
                "AI Auto"
            ) ?: "AI Auto"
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
                "AI Auto"
            ) ?: "AI Auto"
        )
    }

    var showWorkspaceSettings by remember {
        mutableStateOf(false)
    }

    fun persistWorkspacePrefs() {
        preferences.edit()
            .putInt("workspace_size", workspaceSize)
            .putInt("workspace_padding", workspacePadding)
            .putBoolean("workspace_grid_enabled", workspaceGridEnabled)
            .putString("workspace_background", workspaceBackground)
            .putString("workspace_text_color", workspaceTextColor)
            .putInt("workspace_text_size", workspaceTextSize)
            .putString("workspace_text_style", workspaceTextStyle)
            .apply()
    }

    LaunchedEffect(
        workspaceSize,
        workspacePadding,
        workspaceGridEnabled,
        workspaceBackground,
        workspaceTextColor,
        workspaceTextSize,
        workspaceTextStyle
    ) {
        persistWorkspacePrefs()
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

    // TextFieldValue supports native word highlight, drag handles, and Copy/Cut/Paste
    var inputField by remember { mutableStateOf(TextFieldValue("")) }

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
    var aiRequestCount by remember { mutableIntStateOf(0) }
    var voiceEnabled by remember { mutableStateOf(true) }
    var lampOn by remember { mutableStateOf(true) }
    var tvOn by remember { mutableStateOf(false) }
    var fanOn by remember { mutableStateOf(false) }
    var roomAction by remember { mutableStateOf("STANDING") }
    var roomEmotion by remember { mutableStateOf("NEUTRAL") }
    var uploadedFileName by remember { mutableStateOf("") }
    var uploadedFileContext by remember { mutableStateOf("") }

    var ttsReady by remember { mutableStateOf(false) }

    val tts = remember(context) {
        TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
        }
    }

    LaunchedEffect(tts, ttsReady) {
        if (ttsReady) {
            tts.language = Locale.US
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
    var currentTime by remember { mutableStateOf("") }
    var currentDate by remember { mutableStateOf("") }

    var installedAppOpener: ((String) -> Boolean)? = null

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
                "hh:mm:ss a",
                Locale.getDefault()
            ).format(now)

            currentDate = SimpleDateFormat(
                "EEEE, dd MMMM yyyy",
                Locale.getDefault()
            ).format(now)

            delay(1000L)
        }
    }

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
            .put("temperature", 0.7)
            .put("max_tokens", maxTokens)
            .toString()

        val request = Request.Builder()
            .url(GROQ_URL)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(
                payload.toRequestBody(
                    "application/json; charset=utf-8".toMediaType()
                )
            )
            .build()

        return withContext(Dispatchers.IO) {
            groqClient.newCall(request).execute().use { response ->
                val responseBody = response.body?.string().orEmpty()

                if (!response.isSuccessful) {
                    val errorMessage = try {
                        JSONObject(responseBody)
                            .optJSONObject("error")
                            ?.optString("message")
                            ?.takeIf { it.isNotBlank() }
                    } catch (_: Exception) {
                        null
                    }

                    throw IllegalStateException(
                        errorMessage ?: "Groq returned HTTP ${response.code}."
                    )
                }

                val content = JSONObject(responseBody)
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .optString("content")
                    .trim()

                if (content.isBlank()) {
                    throw IllegalStateException(
                        "Groq returned an empty answer."
                    )
                }

                content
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
                    """.trimIndent()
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
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                reply("Opening $appName.")
                true
            }
        } catch (e: Exception) {
            reply(
                "There was a problem opening $appName: ${e.localizedMessage ?: "Unknown error"}"
            )
            false
        }
    }

    fun openDiscoveredApp(app: InstalledApp): Boolean {
        return try {
            val launchIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = app.componentName
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            context.startActivity(launchIntent)
            reply("Opening ${app.label}.")
            true
        } catch (e: Exception) {
            reply(
                "There was a problem opening ${app.label}: ${e.localizedMessage ?: "Unknown error"}"
            )
            false
        }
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
        return try {
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)

            if (intent.resolveActivity(context.packageManager) == null) {
                reply("No camera application is available.")
                false
            } else {
                context.startActivity(
                    Intent.createChooser(intent, "Open Camera")
                )
                reply("Opening camera.")
                true
            }
        } catch (_: Exception) {
            reply("Unable to open camera.")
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

        coroutineScope.launch {
            try {
                val answer = requestGroqResponse(conversation)
                reply(answer)
                speakIsaac(answer)
            } catch (e: Exception) {
                val error = groqErrorMessage(e)
                reply(error)
                speakIsaac(error)
            } finally {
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
                    appName.contains("browser", true) ->
                    return openChrome()

                appName.contains("google", true) -> {
                    openGoogle()
                    return true
                }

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

                appName.contains("youtube", true) ->
                    return openChrome("https://www.youtube.com")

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
    // BRAIN + HANDS - AI INTELLIGENT REDIRECT
    // Brain.kt thinks + replies intelligently. Hands.kt works. MainActivity only redirects.
    // -----------------------------------------------------

    val brain = remember {
        Brain(
            planner = BrainPlanner { prompt ->
                try {
                    val conv = JSONArray()
                    conv.put(JSONObject().put("role", "system").put("content", "You are MUTEBI ISAAC AI Brain. You are AI intelligent. Understand slang, mistakes, and give intelligent replies. Return ONLY valid JSON."))
                    conv.put(JSONObject().put("role", "user").put("content", prompt))
                    requestGroqResponse(conv, maxTokens = 600)
                } catch (_: Exception) { null }
            }
        )
    }

    val hands = remember {
        Hands(
            executor = HandsExecutor { action ->
                val step = if (action.target.isNotBlank()) "${action.name}:${action.target}" else action.name
                val ok = try { executeTaskAction(step) } catch (_: Exception) { false }
                if (ok) HandsOutcome(HandsResult.DONE, "Done: ${action.name}")
                else HandsOutcome(HandsResult.FAILED, "Could not do: ${action.name} ${action.target}")
            }
        )
    }

    suspend fun runBrainAndHands(command: String, confirmed: Boolean = false): Boolean {
        val decision = brain.think(
            BrainRequest(
                instruction = command,
                screenText = "",
                appName = workspaceTitle.ifBlank { workspace },
                lastMessages = messages.toList().takeLast(5).map { it.text }
            )
        )
        if (!decision.understood) return false
        if (decision.intent == BrainIntent.STOP) {
            hands.stop()
            stopLongTask()
            reply("Stopped. I am listening.")
            return true
        }
        if (decision.requiresConfirmation && !confirmed) {
            reply("BRAIN: ${decision.explanation}\nThis is risky. Say YES to continue, or STOP to cancel.")
            return true
        }
        if (decision.intent == BrainIntent.GREETING || decision.intent == BrainIntent.QUESTION) return false
        val outcome = hands.doDecision(decision, command, confirmed = confirmed) { _ -> }
        reply("HANDS: ${outcome.message}")
        return true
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

    fun runLongTask(task: String) {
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

        reply(
            "Continuing your task from step ${currentTaskStep + 1}."
        )

        startTaskExecution()
    }

    fun stopLongTask() {
        hands.stop()
        taskStopRequested = true
        taskPaused = false

        if (!taskRunning) {
            taskSteps.clear()
            currentTaskStep = 0
            skipCurrentStepOnContinue = false
            taskStopRequested = false
        }

        reply("Your task has been cancelled.")
    }

    // -----------------------------------------------------
    // COMMAND HANDLER
    // -----------------------------------------------------

    private fun stopLongTask() {
    }
 fun sendCommand(command: String) {
        val cmd = command.trim()

        if (cmd.isBlank()) return

        val lower = cmd.lowercase(Locale.getDefault())

        if (lower in listOf("stop task", "cancel task", "stop")) {
            messages.add(Msg(cmd, true))
            stopLongTask()
            inputField = TextFieldValue("")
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
            inputField = TextFieldValue("")
            return
        }

        messages.add(Msg(cmd, true))
        roomEmotion = detectEmotion(cmd)

        when {
            lower in listOf(
                "open living room",
                "living room",
                "go to living room"
            ) -> {
                workspace = "LIVING_ROOM"
                roomAction = "STANDING"
                reply("Welcome to the Living Room.")
                speakIsaac("Welcome to the Living Room.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("sit down") || lower == "sit" -> {
                setRoomAction("SITTING")
                reply("Isaac is sitting down.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("stand up") || lower == "stand" -> {
                setRoomAction("STANDING")
                reply("Isaac is standing.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("wave") -> {
                setRoomAction("WAVING")
                reply("Isaac is waving hello.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("dance") -> {
                setRoomAction("DANCING")
                reply("Isaac is dancing.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("turn on the light") ||
                lower.contains("switch on the light") -> {
                lampOn = true
                workspace = "LIVING_ROOM"
                reply("The Living Room light is on.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("turn off the light") ||
                lower.contains("switch off the light") -> {
                lampOn = false
                workspace = "LIVING_ROOM"
                reply("The Living Room light is off.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("turn on the fan") ||
                lower.contains("switch on the fan") -> {
                fanOn = true
                workspace = "LIVING_ROOM"
                reply("The fan is on.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("turn off the fan") ||
                lower.contains("switch off the fan") -> {
                fanOn = false
                workspace = "LIVING_ROOM"
                reply("The fan is off.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("turn on the tv") ||
                lower.contains("switch on the tv") -> {
                tvOn = true
                workspace = "LIVING_ROOM"
                reply("The television is on.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("turn off the tv") ||
                lower.contains("switch off the tv") -> {
                tvOn = false
                workspace = "LIVING_ROOM"
                reply("The television is off.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("open youtube") ||
                lower.contains("watch youtube") -> {
                openChrome("https://www.youtube.com")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("explain trading") -> {
                setRoomAction("TEACHING")
                openTradingView()
                inputField = TextFieldValue("")
                return
            }

            lower.contains("joke") -> {
                setRoomAction("LAUGHING")
                askIsaacAI("Tell me a short, clean joke.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("pray") -> {
                setRoomAction("PRAYING")
                askIsaacAI("Please share a short, respectful prayer.")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("thumbs up") -> {
                setRoomAction("THUMBS UP")
                reply("Isaac gives you a thumbs up!")
                inputField = TextFieldValue("")
                return
            }

            lower.contains("sofa") -> {
                setRoomAction("SITTING")
                reply("Isaac is sitting on the sofa.")
                inputField = TextFieldValue("")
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
                hasSequenceWords

        when {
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

            else -> {
                coroutineScope.launch {
                    val handled = runBrainAndHands(cmd)
                    if (!handled) askIsaacAI(cmd)
                }
            }
        }

        inputField = TextFieldValue("")
    }

    // -----------------------------------------------------
    // FILE UPLOAD
    // -----------------------------------------------------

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

    // -----------------------------------------------------
    // VOICE RECOGNITION
    // -----------------------------------------------------

    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()

            if (!spoken.isNullOrBlank()) {
                sendCommand(spoken)
            }
        }
    }

    val microphonePermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                val speechIntent =
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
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
                            "Speak to MUTEBI ISAAC AI"
                        )
                    }

                try {
                    speechLauncher.launch(speechIntent)
                } catch (_: Exception) {
                    reply("No speech recognition service is available.")
                }
            } else {
                reply("Microphone permission is required for voice commands.")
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
                    PackageManager.ResolveInfoFlags.of(
                        PackageManager.MATCH_ALL.toLong()
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(
                    launcherIntent,
                    PackageManager.MATCH_ALL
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

        discoveredApps.distinctBy { it.componentName }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    installedAppOpener = { appName ->
        val match = installedApps.firstOrNull {
            it.label.equals(appName, true) ||
                it.label.contains(appName, true)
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
        enabled = showWorkspaceSettings || workspace != "HOME"
    ) {
        if (showWorkspaceSettings) {
            showWorkspaceSettings = false
        } else {
            workspace = "HOME"
        }
    }

    // Opposite scaling between Working Space (1..6, with 6 -> ~6.6/7)
    // and the lower Living Room + AI Conversation panel.
    val workingWeight = when (workspaceSize) {
        1 -> 1.15f
        2 -> 2.15f
        3 -> 3.15f
        4 -> 4.15f
        5 -> 5.25f
        6 -> 6.60f
        else -> 2.15f
    }
    val lowerPanelWeight = (7.0f - workingWeight).coerceAtLeast(0.40f)

    // -----------------------------------------------------
    // LIVING ROOM OR MAIN APPLICATION
    // -----------------------------------------------------

    if (workspace == "LIVING_ROOM") {
        IsaacLivingRoomScreen(
            voiceEnabled = voiceEnabled,
            onVoiceToggle = { toggleRoomVoice() },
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
            onSofa = { setRoomAction("SITTING ON SOFA") },
            onTradingView = { openTradingView() },
            onYouTube = { openChrome("https://www.youtube.com") },
            lampOn = lampOn,
            tvOn = tvOn,
            fanOn = fanOn,
            action = roomAction
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Black)
                .padding(if (workspaceSize == 6) 2.dp else 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // -------------------------------------------------
            // WORKING SPACE PANEL (FIX 1, 2, 4, 6)
            // -------------------------------------------------

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(workingWeight)
                    .clip(RoundedCornerShape(if (workspaceSize == 6) 6.dp else 16.dp))
                    .background(selectedWorkspaceBackground())
                    .border(
                        1.dp,
                        Gold,
                        RoundedCornerShape(if (workspaceSize == 6) 6.dp else 16.dp)
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(workspacePadding.dp)
                ) {
                    when (workspace) {
                        "HOME" -> {
                            SelectionContainer {
                                Column(
                                    Modifier.fillMaxSize(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        currentTime,
                                        color = selectedWorkspaceTextColor(true),
                                        fontSize = 34.sp,
                                        fontWeight = FontWeight.Bold
                                    )

                                    Text(
                                        currentDate,
                                        color = selectedWorkspaceTextColor(),
                                        fontSize = workspaceTextSize.sp
                                    )

                                    Spacer(Modifier.height(18.dp))

                                    Text("🎙", fontSize = 45.sp)

                                    Text(
                                        "Welcome",
                                        color = selectedWorkspaceTextColor(true),
                                        fontSize = 34.sp,
                                        fontWeight = FontWeight.Bold
                                    )

                                    Text(
                                        "Your AI Assistant is Ready",
                                        color = selectedWorkspaceTextColor(),
                                        fontSize = workspaceTextSize.sp
                                    )

                                    Spacer(Modifier.height(22.dp))

                                    Box(
                                        Modifier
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
                                        color = selectedWorkspaceTextColor(),
                                        fontSize = workspaceTextSize.sp
                                    )
                                }
                            }
                        }

                        "WEB" -> {
                            Column(Modifier.fillMaxSize()) {
                                SelectionContainer {
                                    Text(
                                        workspaceTitle,
                                        color = Gold,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        modifier = Modifier.padding(end = 36.dp)
                                    )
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
                            SelectionContainer {
                                Column(
                                    Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(end = 32.dp)
                                ) {
                                    Text(
                                        workspaceTitle,
                                        color = selectedWorkspaceTextColor(true),
                                        fontWeight = selectedWorkspaceFontWeight(),
                                        fontSize = workspaceTextSize.sp
                                    )

                                    Spacer(Modifier.height(15.dp))

                                    Text(
                                        workspaceInfo,
                                        color = selectedWorkspaceTextColor(true),
                                        fontSize = workspaceTextSize.sp,
                                        fontWeight = selectedWorkspaceFontWeight()
                                    )

                                    Spacer(Modifier.height(20.dp))

                                    Text(
                                        "Long-press any word to highlight, drag handles, and Copy, Paste, or Cut.",
                                        color = selectedWorkspaceTextColor(),
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }

                        "CHAT" -> {
                            SelectionContainer {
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
                        }

                        "HISTORY" -> {
                            Column(Modifier.fillMaxSize()) {
                                SelectionContainer {
                                    Text(
                                        "CONVERSATION HISTORY",
                                        color = selectedWorkspaceTextColor(true),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = workspaceTextSize.sp,
                                        modifier = Modifier.padding(end = 32.dp)
                                    )
                                }

                                Spacer(Modifier.height(8.dp))

                                SelectionContainer {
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
                        }

                        "SETTINGS" -> {
                            SelectionContainer {
                                Column(
                                    Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(end = 32.dp)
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
                                        fontWeight = FontWeight.Bold
                                    )

                                    Spacer(Modifier.height(8.dp))

                                    Text(
                                        "Name: MUTEBI ISAAC AI",
                                        color = Color.White
                                    )

                                    Text(
                                        "Owner: Mutebi Isaac",
                                        color = Color.White
                                    )

                                    Text(
                                        "Design: Black and Gold",
                                        color = Color.White
                                    )

                                    Spacer(Modifier.height(18.dp))
                                    HorizontalDivider(color = GoldDark)
                                    Spacer(Modifier.height(15.dp))

                                    Text(
                                        "Home Screen",
                                        color = Gold,
                                        fontWeight = FontWeight.Bold
                                    )

                                    Spacer(Modifier.height(8.dp))

                                    Text(
                                        "Choose Isaac as your Android Home app. Android will ask you to confirm this choice.",
                                        color = Color.White,
                                        fontSize = 13.sp
                                    )

                                    Spacer(Modifier.height(10.dp))

                                    Button(
                                        onClick = { requestIsaacHome() },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Gold,
                                            contentColor = Black
                                        )
                                    ) {
                                        Text("MAKE ISAAC MY HOME APP")
                                    }

                                    Spacer(Modifier.height(18.dp))
                                    HorizontalDivider(color = GoldDark)
                                    Spacer(Modifier.height(15.dp))

                                    Text(
                                        "Conversation",
                                        color = Gold,
                                        fontWeight = FontWeight.Bold
                                    )

                                    Spacer(Modifier.height(8.dp))

                                    Text(
                                        "You can clear the messages displayed in your current conversation.",
                                        color = Color.White,
                                        fontSize = 13.sp
                                    )

                                    Spacer(Modifier.height(10.dp))

                                    Button(
                                        onClick = { clearChatHistory() },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Gold,
                                            contentColor = Black
                                        )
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
                                        fontWeight = FontWeight.Bold
                                    )

                                    Spacer(Modifier.height(8.dp))

                                    Text(
                                        "MetaTrader 5 opens the actual trading application installed on your phone.",
                                        color = Color.White,
                                        fontSize = 13.sp
                                    )

                                    Spacer(Modifier.height(10.dp))

                                    Button(
                                        onClick = { openMetaTrader() },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Gold,
                                            contentColor = Black
                                        )
                                    ) {
                                        Text(
                                            "OPEN METATRADER 5",
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    Spacer(Modifier.height(18.dp))
                                    HorizontalDivider(color = GoldDark)
                                    Spacer(Modifier.height(15.dp))

                                    Text(
                                        "AI CONNECTION",
                                        color = Gold,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 17.sp
                                    )

                                    Spacer(Modifier.height(8.dp))

                                    Text(
                                        "Connected to Groq using the OpenAI GPT-OSS 20B model.",
                                        color = Color.White,
                                        fontSize = 13.sp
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
                                        when {
                                            accessibilityConnected ->
                                                "Accessibility: ENABLED AND CONNECTED"

                                            accessibilityEnabled ->
                                                "Accessibility: ENABLED — CONNECTING"

                                            else ->
                                                "Accessibility: DISABLED"
                                        },
                                        color = if (accessibilityEnabled) Gold else Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )

                                    Spacer(Modifier.height(8.dp))

                                    Text(
                                        "Allow Isaac to read visible screen text, tap buttons, scroll, swipe and use Android Back when you request it.",
                                        color = Color.White,
                                        fontSize = 13.sp
                                    )

                                    Spacer(Modifier.height(10.dp))

                                    Button(
                                        onClick = { openAccessibilitySettings() },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Gold,
                                            contentColor = Black
                                        )
                                    ) {
                                        Text("ENABLE ISAAC EYES + HANDS")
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
                                        onClick = {
                                            performPhoneGesture("SCROLL_DOWN")
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = GoldDark,
                                            contentColor = Gold
                                        )
                                    ) {
                                        Text("TEST SCROLL")
                                    }
                                }
                            }
                        }
                    }
                }

                if (workspaceGridEnabled) {
                    WorkingSpaceGridOverlay(
                        modifier = Modifier.fillMaxSize(),
                        lineColor = if (workspaceBackground == "White") {
                            Color.Black.copy(alpha = 0.14f)
                        } else {
                            Gold.copy(alpha = 0.16f)
                        }
                    )
                }

                // 3-DOT BUTTON ON TOP RIGHT CORNER OF WORKING SPACE (FIX 2)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.78f))
                        .border(1.dp, Gold, CircleShape)
                        .clickable {
                            showWorkspaceSettings = !showWorkspaceSettings
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "⋮",
                        color = Gold,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // COMPACT TOP-RIGHT POPUP ANCHORED OVER THE CORNER (FIX 6)
                if (showWorkspaceSettings) {
                    CompactWorkingSpaceSettingsPopup(
                        size = workspaceSize,
                        onSizeChange = { workspaceSize = it },
                        paddingDp = workspacePadding,
                        onPaddingChange = { workspacePadding = it },
                        gridEnabled = workspaceGridEnabled,
                        onGridToggle = { workspaceGridEnabled = it },
                        backgroundName = workspaceBackground,
                        onBackgroundChange = { workspaceBackground = it },
                        textColorName = workspaceTextColor,
                        onTextColorChange = { workspaceTextColor = it },
                        textSize = workspaceTextSize,
                        onTextSizeChange = { workspaceTextSize = it },
                        textStyle = workspaceTextStyle,
                        onTextStyleChange = { workspaceTextStyle = it },
                        onSaveAndClose = {
                            persistWorkspacePrefs()
                            showWorkspaceSettings = false
                        },
                        onDismiss = {
                            showWorkspaceSettings = false
                        }
                    )
                }

                // Task status remains visible without replacing the workspace.
                if (taskRunning || taskPaused || isThinking) {
                    Column(
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color.Black.copy(alpha = 0.75f))
                            .padding(horizontal = 8.dp, vertical = 5.dp)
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

            if (uploadedFileName.isNotBlank()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 3.dp, start = 4.dp, end = 4.dp),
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
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // -------------------------------------------------
            // LOWER CHAT AND LIVING ROOM PANELS (FIX 4)
            // -------------------------------------------------

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(lowerPanelWeight),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
                                            if (message.isMe) GoldDark
                                            else Color(0xFF242424)
                                        )
                                        .border(
                                            0.7.dp,
                                            GoldDark,
                                            RoundedCornerShape(12.dp)
                                        )
                                        .combinedClickable(
                                            onClick = {},
                                            onLongClick = {
                                                clipboard.setText(
                                                    AnnotatedString(message.text)
                                                )

                                                Toast.makeText(
                                                    context,
                                                    "Message copied",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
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
                        .clickable {
                            workspace = "LIVING_ROOM"
                        }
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

            Spacer(Modifier.height(8.dp))

            // -------------------------------------------------
            // APP DOCK
            // -------------------------------------------------

            val shortcuts = listOf(
                DockShortcut("settings", "⚙") { openSettings() },
                DockShortcut("camera", "📷") { openCamera() },
                DockShortcut("search", "🔍") {
                    openSearch(inputField.text.ifBlank { "ISAAC AI" })
                },
                DockShortcut("whatsapp", "💬") { openWhatsApp() },
                DockShortcut("marketing", "📢") { openMarketing() },
                DockShortcut("tradingview", "📈") { openTradingView() },
                DockShortcut("mt5", "MT5") { openMetaTrader() },
                DockShortcut("chrome", "🌐") { openChrome() },
                DockShortcut("google", "G") { openGoogle() }
            )

            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(shortcuts, key = { it.id }) { shortcut ->
                    ToolBtn(shortcut.icon, shortcut.action)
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

            // -------------------------------------------------
            // MESSAGE INPUT: [ Type here... ] [ + small ] [ Mic ] [ Send ]
            // GROWS UP TO 5 LINES & SCROLLS INTERNALLY (FIX 3 & 5)
            // -------------------------------------------------

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 46.dp, max = 118.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Black)
                        .border(1.dp, Gold, RoundedCornerShape(22.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (inputField.text.isEmpty()) {
                        Text(
                            "Type here...",
                            color = Color.LightGray,
                            fontSize = 14.sp
                        )
                    }

                    BasicTextField(
                        value = inputField,
                        onValueChange = { inputField = it },
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        ),
                        cursorBrush = SolidColor(Gold),
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    )
                }

                Spacer(Modifier.width(4.dp))

                // Small Upload button between Typing Box and Mic
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .border(1.dp, Gold, CircleShape)
                        .background(GoldDark)
                        .clickable {
                            filePickerLauncher.launch(arrayOf("*/*"))
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "＋",
                        color = Gold,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(Modifier.width(5.dp))

                Box(
                    Modifier
                        .size(45.dp)
                        .clip(CircleShape)
                        .border(1.dp, Gold, CircleShape)
                        .background(GoldDark)
                        .clickable {
                            microphonePermissionLauncher.launch(
                                Manifest.permission.RECORD_AUDIO
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("🎙", fontSize = 21.sp)
                }

                Spacer(Modifier.width(5.dp))

                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Gold)
                        .clickable {
                            sendCommand(inputField.text)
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

// ---------------------------------------------------------
// INSTALLED APP BUTTON
// ---------------------------------------------------------

@Composable
private fun InstalledAppButton(
    app: InstalledApp,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .size(43.dp)
            .clip(CircleShape)
            .border(1.3.dp, Gold, CircleShape)
            .background(Black)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier.size(27.dp),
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
