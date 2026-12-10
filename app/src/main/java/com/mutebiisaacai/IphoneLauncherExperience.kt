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
    WALLPAPER, VOICE, LAYOUT
}

@Composable
internal fun IphoneLauncherExperience(
    apps: List<InstalledApp>,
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
    val scale = launcherScale.coerceIn(0.82f, 1.24f)
    val wallpaperBrush = launcherPresetBrush(wallpaperPreset)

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
                .width(104.dp)
                .height(29.dp)
                .clip(CircleShape)
                .background(Color(0xFF020307))
                .border(1.dp, Color.White.copy(alpha = 0.11f), CircleShape),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF293B51)))
            Spacer(Modifier.width(7.dp))
            Text("ISAAC", color = Color(0xFFB9C7DA), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Spacer(Modifier.width(7.dp))
            Box(Modifier.size(4.dp).clip(CircleShape).background(Color(0xFF5BC8FF)))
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
                    Text(currentDate, color = Color.White.copy(alpha = 0.72f), fontSize = 10.sp, modifier = Modifier.padding(start = 3.dp, top = 4.dp))
                }
                Text(currentTime, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Light)
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text("Your apps", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                    Text(visibleApps.size.toString() + " installed apps", color = Color.White.copy(alpha = 0.72f), fontSize = 10.sp)
                }
                Text("IPHONE STYLE", color = Color.White.copy(alpha = 0.76f), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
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
                        LauncherAppTile(app = app, scale = scale, onClick = { onLaunchApp(app) })
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                    .background(Color(0xCC10182A))
                    .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(22.dp))
                    .padding(horizontal = 6.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LauncherControlButton("🖼", "Wallpaper", Modifier.weight(1f)) { settingsPanel = LauncherSettingsPanel.WALLPAPER }
                LauncherControlButton("🎙", "Voice", Modifier.weight(1f)) { settingsPanel = LauncherSettingsPanel.VOICE }
                LauncherControlButton("⚙", "Layout", Modifier.weight(1f)) { settingsPanel = LauncherSettingsPanel.LAYOUT }
            }
        }
    }

    val openPanel = settingsPanel
    if (openPanel != null) {
        Dialog(onDismissRequest = { settingsPanel = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.92f).heightIn(max = 560.dp),
                shape = RoundedCornerShape(22.dp),
                color = Color(0xFF111827),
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
                                    LauncherSettingsPanel.WALLPAPER -> "WALLPAPER & APPEARANCE"
                                    LauncherSettingsPanel.VOICE -> "VOICE & SMART CONTROL"
                                    LauncherSettingsPanel.LAYOUT -> "LAUNCHER & DISPLAY"
                                },
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text("iPhone-style launcher settings", color = Color(0xFFABB9CC), fontSize = 10.sp)
                        }
                        Text("✕", color = Color.White, fontSize = 22.sp, modifier = Modifier.clickable { settingsPanel = null }.padding(4.dp))
                    }

                    when (openPanel) {
                        LauncherSettingsPanel.WALLPAPER -> {
                            Text("Choose a built-in wallpaper", color = Color.White, fontSize = 12.sp)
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
                                color = Color(0xFFB7C5D8),
                                fontSize = 10.sp
                            )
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
                            Text("Launcher size: " + (scale * 100f).toInt().toString() + "%", color = Color.White, fontSize = 12.sp)
                            Slider(value = scale, onValueChange = onLauncherScaleChange, valueRange = 0.82f..1.24f)
                            Text("App grid columns", color = Color.White, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = columns == 4, onClick = { onColumnsChange(4) }, label = { Text("4 columns") })
                                FilterChip(selected = columns == 5, onClick = { onColumnsChange(5) }, label = { Text("5 columns") })
                            }
                            Text(
                                "The wallpaper stays full-screen. This changes the app icon size and spacing inside it.",
                                color = Color(0xFFB7C5D8),
                                fontSize = 10.sp
                            )
                        }

                        null -> Unit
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
}

@Composable
private fun LauncherAppTile(app: InstalledApp, scale: Float, onClick: () -> Unit) {
    val iconSize = 46.dp * scale
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .clickable { onClick() }.padding(horizontal = 2.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(iconSize).clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.14f))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(16.dp)),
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
