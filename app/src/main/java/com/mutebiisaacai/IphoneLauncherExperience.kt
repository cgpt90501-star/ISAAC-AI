package com.mutebi.isaacai

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LauncherSettingsPanel {
    WALLPAPER, APPEARANCE, DISPLAY, NAVIGATION, VOICE, SMART_CONTROL, LAYOUT
}

@Composable
internal fun IphoneLauncherExperience(
    apps: List<InstalledApp>,
    launcherStyle: String,
    wallpaperUri: String,
    wallpaperPreset: String,
    onWallpaperPresetChange: (String) -> Unit,
    onPickWallpaper: () -> Unit,
    launcherScale: Float,
    onLauncherScaleChange: (Float) -> Unit,
    columns: Int,
    onColumnsChange: (Int) -> Unit,
    voiceCommandsEnabled: Boolean,
    onVoiceCommandsEnabledChange: (Boolean) -> Unit,
    voiceCanOpenApps: Boolean,
    onVoiceCanOpenAppsChange: (Boolean) -> Unit,
    speechOutputEnabled: Boolean,
    onSpeechOutputEnabledChange: (Boolean) -> Unit,
    onVoiceCommand: () -> Unit,
    onLaunchApp: (InstalledApp) -> Unit,
    onBackToWorkspace: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }

    DisposableEffect(activity) {
        val window = activity?.window
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (window != null) {
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                controller.show(WindowInsetsCompat.Type.systemBars())
                WindowCompat.setDecorFitsSystemWindows(window, true)
            }
        }
    }

    var searchQuery by remember { mutableStateOf("") }
    var currentTime by remember { mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())) }
    var currentDate by remember { mutableStateOf(SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date())) }
    var settingsPanel by remember { mutableStateOf<LauncherSettingsPanel?>(null) }
    val stylePrefs = remember(context) { context.getSharedPreferences("isaac_launcher_style_preferences", Context.MODE_PRIVATE) }
    val styleKey = launcherStyle.uppercase(Locale.ROOT)
    var darkAppearance by remember(styleKey) { mutableStateOf(stylePrefs.getBoolean("${styleKey}_dark", true)) }
    var iconAppearance by remember(styleKey) { mutableStateOf(stylePrefs.getString("${styleKey}_icons", "Default") ?: "Default") }
    var accentAppearance by remember(styleKey) { mutableStateOf(stylePrefs.getString("${styleKey}_accent", "Blue") ?: "Blue") }
    var floatingControlEnabled by remember(styleKey) { mutableStateOf(stylePrefs.getBoolean("${styleKey}_floating_control", false)) }
    var floatingControlOpacity by remember(styleKey) { mutableFloatStateOf(stylePrefs.getFloat("${styleKey}_floating_opacity", 0.82f)) }
    var edgePanelEnabled by remember(styleKey) { mutableStateOf(stylePrefs.getBoolean("${styleKey}_edge_panel", launcherStyle == "SAMSUNG")) }
    var navigationMode by remember(styleKey) { mutableStateOf(stylePrefs.getString("${styleKey}_navigation", "Gestures") ?: "Gestures") }
    var pageIndicatorsEnabled by remember(styleKey) { mutableStateOf(stylePrefs.getBoolean("${styleKey}_page_indicators", true)) }
    var assistiveMenuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(styleKey, darkAppearance, iconAppearance, accentAppearance, floatingControlEnabled, floatingControlOpacity, edgePanelEnabled, navigationMode, pageIndicatorsEnabled) {
        stylePrefs.edit()
            .putBoolean("${styleKey}_dark", darkAppearance)
            .putString("${styleKey}_icons", iconAppearance)
            .putString("${styleKey}_accent", accentAppearance)
            .putBoolean("${styleKey}_floating_control", floatingControlEnabled)
            .putFloat("${styleKey}_floating_opacity", floatingControlOpacity)
            .putBoolean("${styleKey}_edge_panel", edgePanelEnabled)
            .putString("${styleKey}_navigation", navigationMode)
            .putBoolean("${styleKey}_page_indicators", pageIndicatorsEnabled)
            .apply()
    }
    val scale = launcherScale.coerceIn(0.82f, 1.24f)
    val wallpaperBrush = launcherPresetBrush(wallpaperPreset)
    val isSamsung = styleKey == "SAMSUNG"
    val isPixel = styleKey == "PIXEL"
    val styleTitle = when (styleKey) { "SAMSUNG" -> "SAMSUNG ONE UI"; "PIXEL" -> "GOOGLE PIXEL"; else -> "IPHONE STYLE" }
    val accentColor = when (accentAppearance) {
        "Violet" -> Color(0xFFB69CFF)
        "Green" -> Color(0xFF79D6B0)
        "Gold" -> Color(0xFFE8C56B)
        else -> if (isSamsung) Color(0xFF8CB8FF) else if (isPixel) Color(0xFFB9C7FF) else Color(0xFF7DD3FC)
    }
    val panelBackground = if (darkAppearance) Color(0xFF111827) else Color(0xFFF2F5FA)
    val panelText = if (darkAppearance) Color.White else Color(0xFF182235)

    LaunchedEffect(Unit) {
        while (true) {
            val now = Date()
            currentTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
            currentDate = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now)
            delay(30_000L)
        }
    }

    val visibleApps = remember(apps, searchQuery) {
        if (searchQuery.isBlank()) apps
        else apps.filter { it.label.contains(searchQuery.trim(), ignoreCase = true) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(wallpaperBrush)
    ) {
        if (wallpaperUri.isNotBlank()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageURI(Uri.parse(wallpaperUri))
                    }
                },
                update = { imageView ->
                    imageView.setImageURI(Uri.parse(wallpaperUri))
                }
            )
        }

        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(Color(0x55030A20), Color(0x33101A3A), Color(0x66020B1D))
                )
            )
        )

        // Software Dynamic Island-style capsule; it cannot change the device's
        // physical camera cut-out, but visually gives the screen the requested style.
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 7.dp)
                .width(if (isPixel) 112.dp else 104.dp)
                .height(29.dp)
                .clip(if (isPixel) RoundedCornerShape(10.dp) else CircleShape)
                .background(if (isPixel) Color(0xFFE6EAF4) else Color(0xFF020307))
                .border(1.dp, Color.White.copy(alpha = 0.16f), if (isPixel) RoundedCornerShape(10.dp) else CircleShape),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(if (isPixel) Color(0xFF4285F4) else accentColor))
            Spacer(Modifier.width(7.dp))
            Text(if (isSamsung) "ONE UI" else if (isPixel) "GOOGLE" else "ISAAC", color = if (isPixel) Color(0xFF28354A) else Color(0xFFB9C7DA), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Spacer(Modifier.width(7.dp))
            Box(Modifier.size(4.dp).clip(CircleShape).background(if (isPixel) Color(0xFF34A853) else accentColor))
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 17.dp)
                .padding(top = 43.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "⋮",
                            color = Color.White,
                            fontSize = 27.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.16f))
                                .clickable { settingsPanel = LauncherSettingsPanel.WALLPAPER }
                                .padding(horizontal = 12.dp, vertical = 1.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "‹  WORKING SPACE",
                            color = Color.White.copy(alpha = 0.94f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White.copy(alpha = 0.13f))
                                .clickable { onBackToWorkspace() }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                    Text(currentDate, color = Color.White.copy(alpha = 0.72f), fontSize = 10.sp, modifier = Modifier.padding(start = 3.dp, top = 4.dp))
                }
                Text(currentTime, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Light)
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text("Your apps", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                    Text(visibleApps.size.toString() + " installed apps", color = Color.White.copy(alpha = 0.72f), fontSize = 10.sp)
                }
                Text(styleTitle, color = Color.White.copy(alpha = 0.76f), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            }

            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp))
                    .background(Color.White.copy(alpha = 0.17f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(17.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    modifier = Modifier.weight(1f),
                    decorationBox = { innerTextField ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("⌕", color = Color.White, fontSize = 21.sp)
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.weight(1f)) {
                                if (searchQuery.isBlank()) Text("Search apps", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
                                innerTextField()
                            }
                            if (searchQuery.isNotBlank()) {
                                Text("×", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable { searchQuery = "" }.padding(horizontal = 3.dp))
                            }
                        }
                    }
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "🎙",
                    color = if (voiceCommandsEnabled) Color.White else Color.White.copy(alpha = 0.35f),
                    fontSize = 20.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = if (voiceCommandsEnabled) 0.15f else 0.06f))
                        .clickable(enabled = voiceCommandsEnabled) { onVoiceCommand() }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            if (visibleApps.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        if (apps.isEmpty()) "Android did not report any launchable apps." else "No apps match this search.",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns.coerceIn(4, 5)),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(top = 5.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(visibleApps, key = { it.packageName }) { app ->
                        LauncherAppTile(app = app, scale = scale, iconAppearance = iconAppearance, accentColor = accentColor, onClick = { onLaunchApp(app) })
                    }
                }
            }

            if (navigationMode == "Buttons") {
                Text(
                    "‹  BACK TO WORKING SPACE",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White.copy(alpha = 0.16f))
                        .clickable { onBackToWorkspace() }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            if (pageIndicatorsEnabled) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    Text("●  ○  ○", color = Color.White.copy(alpha = 0.72f), fontSize = 9.sp)
                }
            }
        }
    }

        if (edgePanelEnabled) {
            Box(
                Modifier.align(Alignment.CenterEnd).padding(end = 1.dp)
                    .width(15.dp).height(72.dp)
                    .clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
                    .background(Color(0xCC10182A))
                    .clickable { settingsPanel = LauncherSettingsPanel.NAVIGATION },
                contentAlignment = Alignment.Center
            ) {
                Text("⋮", color = Color.White, fontSize = 12.sp)
            }
        }
    }

    val openPanel = settingsPanel
    if (openPanel != null) {
        Dialog(onDismissRequest = { settingsPanel = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.92f).heightIn(max = 560.dp),
                shape = RoundedCornerShape(22.dp),
                color = panelBackground,
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
            ) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(17.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                when (openPanel) {
                                    LauncherSettingsPanel.WALLPAPER -> "WALLPAPER"
                                    LauncherSettingsPanel.APPEARANCE -> "APPEARANCE & ICONS"
                                    LauncherSettingsPanel.DISPLAY -> "DISPLAY"
                                    LauncherSettingsPanel.NAVIGATION -> "NAVIGATION & PANELS"
                                    LauncherSettingsPanel.VOICE -> "VOICE CONTROL"
                                    LauncherSettingsPanel.SMART_CONTROL -> "FLOATING SMART CONTROL"
                                    LauncherSettingsPanel.LAYOUT -> "APP GRID & LAYOUT"
                                },
                                color = panelText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text("$styleTitle settings · saved separately", color = if (darkAppearance) Color(0xFFABB9CC) else Color(0xFF516078), fontSize = 10.sp)
                        }
                        Text("✕", color = panelText, fontSize = 22.sp, modifier = Modifier.clickable { settingsPanel = null }.padding(4.dp))
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(
                            LauncherSettingsPanel.WALLPAPER to "Wall",
                            LauncherSettingsPanel.APPEARANCE to "Icons",
                            LauncherSettingsPanel.DISPLAY to "Display",
                            LauncherSettingsPanel.NAVIGATION to "Nav",
                            LauncherSettingsPanel.VOICE to "Voice",
                            LauncherSettingsPanel.SMART_CONTROL to "Assist",
                            LauncherSettingsPanel.LAYOUT to "Grid"
                        ).forEach { (panel, label) ->
                            Text(
                                label,
                                color = if (openPanel == panel) Color(0xFF102033) else panelText,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                                    .background(if (openPanel == panel) accentColor else Color.White.copy(alpha = 0.08f))
                                    .clickable { settingsPanel = panel }
                                    .padding(vertical = 8.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    when (openPanel) {
                        LauncherSettingsPanel.WALLPAPER -> {
                            Text("Choose a built-in wallpaper", color = panelText, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                LauncherWallpaperPreset("Aurora", wallpaperPreset, Modifier.weight(1f)) { onWallpaperPresetChange("Aurora") }
                                LauncherWallpaperPreset("Midnight", wallpaperPreset, Modifier.weight(1f)) { onWallpaperPresetChange("Midnight") }
                                LauncherWallpaperPreset("Ocean", wallpaperPreset, Modifier.weight(1f)) { onWallpaperPresetChange("Ocean") }
                            }
                            Button(
                                onClick = onPickWallpaper,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF315C92), contentColor = Color.White)
                            ) { Text("CHOOSE WALLPAPER FROM GALLERY") }
                            Text(
                                if (wallpaperUri.isNotBlank()) "A personal photo is selected. Choose a built-in style to switch back."
                                else "The selected built-in wallpaper fills the whole launcher screen.",
                                color = if (darkAppearance) Color(0xFFB7C5D8) else Color(0xFF516078),
                                fontSize = 10.sp
                            )
                        }

                        LauncherSettingsPanel.APPEARANCE -> {
                            LauncherSettingSwitch("Dark appearance", "Use a dark or light surface for this launcher style's settings.", darkAppearance) { darkAppearance = it }
                            Text("App icon appearance", color = panelText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                listOf("Default", "Light", "Dark", "Clear", "Tinted").forEach { choice ->
                                    FilterChip(selected = iconAppearance == choice, onClick = { iconAppearance = choice }, label = { Text(choice, fontSize = 9.sp) })
                                }
                            }
                            Text("Accent colour", color = panelText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("Blue", "Violet", "Green", "Gold").forEach { choice ->
                                    FilterChip(selected = accentAppearance == choice, onClick = { accentAppearance = choice }, label = { Text(choice, fontSize = 9.sp) })
                                }
                            }
                        }

                        LauncherSettingsPanel.DISPLAY -> {
                            Text("Display size: ${(scale * 100f).toInt()}%", color = panelText, fontSize = 12.sp)
                            Slider(value = scale, onValueChange = onLauncherScaleChange, valueRange = 0.82f..1.24f)
                            LauncherSettingSwitch("Show page indicators", "Show the launcher page position below the app grid.", pageIndicatorsEnabled) { pageIndicatorsEnabled = it }
                            Text(
                                when (styleKey) {
                                    "SAMSUNG" -> "One UI-style display: clear spacing, rounded app tiles and a compact status capsule."
                                    "PIXEL" -> "Pixel-style display: clean surfaces, Material-inspired accent colours and simple spacing."
                                    else -> "iPhone-style display: full-screen wallpaper, rounded icons and a Dynamic Island-inspired capsule."
                                },
                                color = if (darkAppearance) Color(0xFFB7C5D8) else Color(0xFF516078), fontSize = 10.sp
                            )
                        }

                        LauncherSettingsPanel.NAVIGATION -> {
                            Text("Navigation behaviour", color = panelText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                FilterChip(selected = navigationMode == "Gestures", onClick = { navigationMode = "Gestures" }, label = { Text("Gestures") })
                                FilterChip(selected = navigationMode == "Buttons", onClick = { navigationMode = "Buttons" }, label = { Text("Buttons") })
                            }
                            LauncherSettingSwitch(
                                if (isSamsung) "Show Edge Panel handle" else "Show side shortcut handle",
                                "Displays a launcher-side shortcut handle. It does not replace Android's native system navigation.",
                                edgePanelEnabled
                            ) { edgePanelEnabled = it }
                            Text(
                                if (navigationMode == "Gestures") "Swipe up from the bottom area to return to Working Space; use Android's own system gestures for Recents and Back."
                                else "Use the visible Working Space control to leave this launcher. Android Back remains available from the system.",
                                color = if (darkAppearance) Color(0xFFB7C5D8) else Color(0xFF516078), fontSize = 10.sp
                            )
                        }

                        LauncherSettingsPanel.SMART_CONTROL -> {
                            LauncherSettingSwitch(
                                if (styleKey == "IPHONE") "AssistiveTouch-style floating control" else "Floating accessibility shortcut",
                                "Show a movable-style shortcut bubble on this launcher. It opens quick actions without claiming to control protected Android system panels.",
                                floatingControlEnabled
                            ) { floatingControlEnabled = it }
                            Text("Bubble opacity: ${(floatingControlOpacity * 100f).toInt()}%", color = panelText, fontSize = 12.sp)
                            Slider(value = floatingControlOpacity, onValueChange = { floatingControlOpacity = it }, valueRange = 0.25f..1f)
                            Text("Quick actions include returning to Working Space and opening this launcher's settings.", color = if (darkAppearance) Color(0xFFB7C5D8) else Color(0xFF516078), fontSize = 10.sp)
                        }

                        LauncherSettingsPanel.VOICE -> {
                            LauncherSettingSwitch("Voice commands in launcher", "Enable the microphone button beside app search.", voiceCommandsEnabled, onVoiceCommandsEnabledChange)
                            LauncherSettingSwitch(
                                "Allow voice to open installed apps",
                                "When disabled, spoken app-launch commands are blocked while the launcher is open. Typed chat is unchanged.",
                                voiceCanOpenApps,
                                onVoiceCanOpenAppsChange
                            )
                            LauncherSettingSwitch(
                                "Speak Isaac's responses",
                                "Use the app's existing text-to-speech voice.",
                                speechOutputEnabled,
                                onSpeechOutputEnabledChange
                            )
                        }

                        LauncherSettingsPanel.LAYOUT -> {
                            Text("Launcher size: " + (scale * 100f).toInt().toString() + "%", color = panelText, fontSize = 12.sp)
                            Slider(value = scale, onValueChange = onLauncherScaleChange, valueRange = 0.82f..1.24f)
                            Text("App grid columns", color = panelText, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = columns == 4, onClick = { onColumnsChange(4) }, label = { Text("4 columns") })
                                FilterChip(selected = columns == 5, onClick = { onColumnsChange(5) }, label = { Text("5 columns") })
                            }
                            Text(
                                "The wallpaper stays full-screen. This changes the app icon size and spacing inside it.",
                                color = if (darkAppearance) Color(0xFFB7C5D8) else Color(0xFF516078),
                                fontSize = 10.sp
                            )
                        }

                    }

                    Button(
                        onClick = { settingsPanel = null },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF263C59), contentColor = Color.White)
                    ) { Text("DONE") }
                }
            }
        }
    }

    if (floatingControlEnabled) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
            Text(
                "●",
                color = Color.White.copy(alpha = floatingControlOpacity),
                fontSize = 24.sp,
                modifier = Modifier
                    .padding(end = 7.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC17243A).copy(alpha = floatingControlOpacity))
                    .border(1.dp, Color.White.copy(alpha = 0.32f), CircleShape)
                    .clickable { assistiveMenuOpen = true }
                    .padding(13.dp)
            )
        }
    }

    if (assistiveMenuOpen) {
        Dialog(onDismissRequest = { assistiveMenuOpen = false }) {
            Surface(shape = RoundedCornerShape(20.dp), color = Color(0xFF111827)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("QUICK CONTROL", color = Color.White, fontWeight = FontWeight.Bold)
                    Button(onClick = { assistiveMenuOpen = false; settingsPanel = LauncherSettingsPanel.WALLPAPER }, modifier = Modifier.fillMaxWidth()) { Text("Launcher settings") }
                    Button(onClick = { assistiveMenuOpen = false; onBackToWorkspace() }, modifier = Modifier.fillMaxWidth()) { Text("Return to Working Space") }
                    Button(onClick = { assistiveMenuOpen = false }, modifier = Modifier.fillMaxWidth()) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun LauncherAppTile(
    app: InstalledApp,
    scale: Float,
    iconAppearance: String,
    accentColor: Color,
    onClick: () -> Unit
) {
    val iconSize = 46.dp * scale
    val tileColor = when (iconAppearance) {
        "Light" -> Color.White.copy(alpha = 0.92f)
        "Dark" -> Color(0xFF172033).copy(alpha = 0.96f)
        "Clear" -> Color.White.copy(alpha = 0.07f)
        "Tinted" -> accentColor.copy(alpha = 0.32f)
        else -> Color.White.copy(alpha = 0.14f)
    }
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .clickable { onClick() }.padding(horizontal = 2.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(iconSize).clip(RoundedCornerShape(16.dp))
                .background(tileColor)
                .border(1.dp, accentColor.copy(alpha = 0.30f), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = Modifier.size(iconSize * 0.82f),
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
        Spacer(Modifier.height(4.dp))
        Text(
            app.label,
            color = Color.White,
            fontSize = (9.5f * scale).sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun LauncherControlButton(icon: String, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(17.dp)).clickable { onClick() }.padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(icon, color = Color.White, fontSize = 19.sp)
        Text(label, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun LauncherWallpaperPreset(name: String, selected: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val selectedNow = selected.equals(name, ignoreCase = true)
    Column(
        modifier = modifier.clip(RoundedCornerShape(12.dp))
            .border(if (selectedNow) 2.dp else 1.dp, if (selectedNow) Color(0xFF7DD3FC) else Color.White.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
            .clickable { onClick() }.padding(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.fillMaxWidth().height(55.dp).clip(RoundedCornerShape(8.dp))
                .background(launcherPresetBrush(name))
        )
        Text(name, color = Color.White, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
    }
}

@Composable
private fun LauncherSettingSwitch(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f)).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
            Text(description, color = Color(0xFFB6C3D6), fontSize = 9.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun launcherPresetBrush(name: String): Brush {
    return when (name.lowercase(Locale.getDefault())) {
        "midnight" -> Brush.linearGradient(listOf(Color(0xFF060A1C), Color(0xFF142650), Color(0xFF080D21)))
        "ocean" -> Brush.linearGradient(listOf(Color(0xFF06283F), Color(0xFF0A6670), Color(0xFF081B39)))
        else -> Brush.linearGradient(listOf(Color(0xFF15153D), Color(0xFF49316F), Color(0xFF082C55)))
    }
}

private tailrec fun Context.findHostActivity(): Activity? {
    return when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findHostActivity()
        else -> null
    }
}
