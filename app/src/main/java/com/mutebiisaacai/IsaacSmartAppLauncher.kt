package com.mutebi.isaacai

import android.content.Context
import android.net.Uri
import android.widget.ImageView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.*

private data class SmartDisplayStyle(val id: String, val title: String, val description: String, val symbol: String)

private val smartDisplayStyles = listOf(
    SmartDisplayStyle("SPHERE", "3D App Sphere", "Rotate a globe of applications in every direction.", "◎"),
    SmartDisplayStyle("HONEYCOMB", "Honeycomb", "A smartwatch-inspired hexagonal app field.", "⬡"),
    SmartDisplayStyle("WHEEL", "Circular Wheel", "A circular wheel of selectable applications.", "◉"),
    SmartDisplayStyle("CAROUSEL", "Curved 3D Carousel", "Apps curve into focus from both sides.", "◌"),
    SmartDisplayStyle("LIST", "Smart App List", "A clear searchable list of installed apps.", "☷"),
    SmartDisplayStyle("ORBIT", "Orbiting Rings", "Applications travel around glowing orbital rings.", "◎"),
    SmartDisplayStyle("GLASS", "Floating Glass Tiles", "Layered translucent app cards with depth.", "◇"),
    SmartDisplayStyle("GALAXY", "Galaxy Constellation", "A constellation of glowing application stars.", "✧"),
    SmartDisplayStyle("HELIX", "3D Helix", "Applications follow a rotating vertical spiral.", "〰"),
    SmartDisplayStyle("TUNNEL", "Prism Tunnel", "Move through a perspective tunnel of apps.", "◈"),
    SmartDisplayStyle("BELTS", "Dual Rectangular Belts + Clock", "Two rotating app tracks around a large live clock.", "▤")
)

private val smartGold = Color(0xFFE8C56B)
private val smartInk = Color(0xFF070A12)

@Composable
internal fun IsaacSmartAppLauncher(
    apps: List<InstalledApp>,
    selectedStyle: String,
    onStyleSelected: (String) -> Unit,
    wallpaperUri: String,
    wallpaperPreset: String,
    onWallpaperPresetChange: (String) -> Unit,
    onPickWallpaper: () -> Unit,
    onLaunchApp: (InstalledApp) -> Unit,
    onBackToWorkspace: () -> Unit
) {
    val context = LocalContext.current
    var chooser by remember { mutableStateOf<String?>(null) }
    var nextLongPress by remember { mutableStateOf("STYLE") }
    var search by remember { mutableStateOf("") }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var currentTime by remember { mutableStateOf(DateFormat.getTimeFormat(context).format(Date())) }
    var currentDate by remember { mutableStateOf(SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date())) }
    val visibleApps = remember(apps, search) {
        if (search.isBlank()) apps else apps.filter { it.label.contains(search.trim(), ignoreCase = true) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val now = Date()
            currentTime = DateFormat.getTimeFormat(context).format(now)
            currentDate = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(now)
            delay(1000L)
        }
    }

    LaunchedEffect(selectedStyle) {
        if (selectedStyle == "SPHERE") {
            while (true) {
                dragX += 0.0035f
                delay(50L)
            }
        }
    }

    val backgroundBrush = when (wallpaperPreset.lowercase(Locale.ROOT)) {
        "midnight" -> Brush.linearGradient(listOf(Color(0xFF050816), Color(0xFF1B2448), Color(0xFF080C1D)))
        "ocean glass" -> Brush.linearGradient(listOf(Color(0xFF041B2A), Color(0xFF07566A), Color(0xFF071326)))
        "emerald palace" -> Brush.linearGradient(listOf(Color(0xFF061B18), Color(0xFF174B3D), Color(0xFF07120F)))
        "royal violet" -> Brush.linearGradient(listOf(Color(0xFF130B28), Color(0xFF52316F), Color(0xFF0A1024)))
        "sunset bronze" -> Brush.linearGradient(listOf(Color(0xFF24100B), Color(0xFF794322), Color(0xFF100B13)))
        "aurora" -> Brush.linearGradient(listOf(Color(0xFF10183B), Color(0xFF3D316B), Color(0xFF063A49)))
        else -> Brush.linearGradient(listOf(Color(0xFF080D18), Color(0xFF25213A), Color(0xFF101827)))
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(backgroundBrush)
    ) {
        val compact = maxHeight < 520.dp || maxWidth < 360.dp
        if (wallpaperUri.isNotBlank()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx -> ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageURI(Uri.parse(wallpaperUri)) } },
                update = { it.setImageURI(Uri.parse(wallpaperUri)) }
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)))
        } else {
            Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0x223D5D91), Color.Transparent, Color(0x99000000)))))
        }

        Column(Modifier.fillMaxSize().padding(horizontal = if (compact) 9.dp else 15.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("‹  WORKING SPACE", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.12f))
                        .clickable { onBackToWorkspace() }.padding(horizontal = 12.dp, vertical = 8.dp))
                Text("ISAAC • SMART APPS", color = smartGold, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.3.sp)
                Text("⋮", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.12f))
                        .clickable { chooser = "MENU" }.padding(horizontal = 11.dp, vertical = 1.dp))
            }
            Spacer(Modifier.height(7.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(smartDisplayStyles.firstOrNull { it.id == selectedStyle }?.title ?: "3D App Sphere",
                        color = Color.White, fontSize = if (compact) 16.sp else 19.sp, fontWeight = FontWeight.Bold)
                    Text("${visibleApps.size} installed applications", color = Color.White.copy(alpha = 0.70f), fontSize = 9.sp)
                }
                Text("HOLD 4 SEC • CHANGE STYLE / BACKGROUND", color = smartGold.copy(alpha = 0.9f), fontSize = 7.sp, textAlign = TextAlign.End)
            }
            if (selectedStyle == "LIST") {
                Column(Modifier.weight(1f).fillMaxWidth().onFourSecondHold {
                    chooser = if (nextLongPress == "STYLE") "STYLES" else "BACKGROUNDS"
                }) {
                    OutlinedTextField(value = search, onValueChange = { search = it }, modifier = Modifier.fillMaxWidth(),
                        singleLine = true, label = { Text("Find an application") })
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(visibleApps, key = { it.packageName + it.componentName.className }) { app ->
                            SmartAppListItem(app) { onLaunchApp(app) }
                        }
                    }
                }
            } else if (selectedStyle == "BELTS") {
                Box(Modifier.weight(1f).fillMaxWidth().onFourSecondHold {
                    chooser = if (nextLongPress == "STYLE") "STYLES" else "BACKGROUNDS"
                }) {
                    DualRectangularClockBelts(visibleApps, currentTime, currentDate, compact, onLaunchApp)
                }
            } else {
                Box(
                    Modifier.weight(1f).fillMaxWidth()
                        .pointerInput(selectedStyle) {
                            detectDragGestures(
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragX += amount.x / 170f
                                    dragY += amount.y / 170f
                                }
                            )
                        }
                        .onFourSecondHold {
                            chooser = if (nextLongPress == "STYLE") "STYLES" else "BACKGROUNDS"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    SmartDisplayScene(
                        apps = visibleApps,
                        style = selectedStyle,
                        dragX = dragX,
                        dragY = dragY,
                        compact = compact,
                        onLaunchApp = onLaunchApp
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                SmartActionChip("DISPLAY STYLES", Modifier.weight(1f)) { chooser = "STYLES" }
                SmartActionChip("BACKGROUNDS", Modifier.weight(1f)) { chooser = "BACKGROUNDS" }
                SmartActionChip("BACK", Modifier.weight(0.55f)) { onBackToWorkspace() }
            }
        }
    }

    if (chooser == "STYLES") {
        SmartSelectionDialog(
            title = "Choose your app display",
            subtitle = "Preview and select one of eleven premium layouts.",
            onDismiss = { chooser = null }
        ) {
            smartDisplayStyles.forEach { style ->
                SmartStyleRow(style, selectedStyle == style.id) {
                    onStyleSelected(style.id)
                    chooser = null
                    nextLongPress = "BACKGROUND"
                    dragX = 0f; dragY = 0f
                }
            }
        }
    } else if (chooser == "BACKGROUNDS") {
        SmartSelectionDialog(
            title = "Choose your background",
            subtitle = "Professional wallpapers, or choose a picture from your phone.",
            onDismiss = { chooser = null }
        ) {
            listOf("Aurora", "Midnight", "Ocean Glass", "Emerald Palace", "Royal Violet", "Sunset Bronze", "Custom").forEach { preset ->
                SmartWallpaperRow(preset, wallpaperPreset == preset) {
                    if (preset == "Custom") onPickWallpaper() else onWallpaperPresetChange(preset)
                    chooser = null
                    nextLongPress = "STYLE"
                }
            }
            SmartActionChip("CHOOSE FROM GALLERY / FILES", Modifier.fillMaxWidth()) {
                onPickWallpaper()
                chooser = null
                nextLongPress = "STYLE"
            }
        }
    } else if (chooser == "MENU") {
        SmartSelectionDialog("Launcher controls", "Choose a display or background.", onDismiss = { chooser = null }) {
            SmartActionChip("Choose display style", Modifier.fillMaxWidth()) { chooser = "STYLES" }
            SmartActionChip("Choose background", Modifier.fillMaxWidth()) { chooser = "BACKGROUNDS" }
            SmartActionChip("Return to Working Space", Modifier.fillMaxWidth()) { chooser = null; onBackToWorkspace() }
        }
    }
}

@Composable
private fun SmartDisplayScene(
    apps: List<InstalledApp>,
    style: String,
    dragX: Float,
    dragY: Float,
    compact: Boolean,
    onLaunchApp: (InstalledApp) -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val count = apps.size
        val radiusX = maxWidth.value * if (compact) 0.34f else 0.36f
        val radiusY = maxHeight.value * if (compact) 0.31f else 0.34f
        val positions = (0 until count).map { i ->
            val n = max(1, count).toFloat()
            val angle = i * 2.3999632f + dragX
            val fraction = (i + 0.5f) / n
            val latitude = (acos((1f - 2f * fraction).coerceIn(-1f, 1f)) + dragY).coerceIn(0.02f, Math.PI.toFloat() - 0.02f)
            var depth = cos(latitude)
            val x: Float
            val y: Float
            when (style) {
                "SPHERE" -> {
                    // True spherical projection: X/Y locate the icon on the globe,
                    // while Z controls perspective size and front/back draw order.
                    x = sin(latitude) * cos(angle) * radiusX
                    y = cos(latitude) * radiusY
                    depth = sin(latitude) * sin(angle)
                }
                "HONEYCOMB" -> { val col = i % 5; val row = i / 5; x = (col - 2f) * 66f + if (row % 2 == 0) 0f else 32f; y = (row - 2f) * 62f }
                "WHEEL" -> { x = cos(angle) * radiusX; y = sin(angle) * radiusY }
                "CAROUSEL" -> { x = (i - (count - 1) / 2f) * 58f; y = (abs(i - (count - 1) / 2f) * 8f) }
                "ORBIT" -> { val ring = (i % 3 + 1) / 3f; x = cos(angle) * radiusX * ring; y = sin(angle) * radiusY * ring }
                "GLASS" -> { x = ((i % 4) - 1.5f) * 76f; y = ((i / 4) - 2f) * 78f }
                "GALAXY" -> { val r = (0.18f + (i % 9) / 10f); x = cos(angle) * radiusX * r; y = sin(angle * 1.13f) * radiusY * r }
                "HELIX" -> { x = cos(angle) * radiusX * 0.72f; y = (i - (count - 1) / 2f) * 28f }
                "TUNNEL" -> { val z = (i % 6 + 1) / 6f; x = cos(angle) * radiusX * z; y = sin(angle) * radiusY * z }
                else -> { x = cos(angle) * radiusX; y = sin(angle) * radiusY }
            }
            val scale = when (style) {
                "SPHERE" -> 0.55f + ((depth + 1f) / 2f) * 0.48f
                "WHEEL", "ORBIT" -> 0.72f + 0.28f * ((depth + 1f) / 2f)
                "TUNNEL" -> 0.45f + (i % 6 + 1) / 6f * 0.62f
                else -> 0.9f
            }
            Triple(x, y, scale)
        }
        val ordered = if (style == "SPHERE" || style == "ORBIT" || style == "TUNNEL") positions.indices.sortedBy { positions[it].third } else positions.indices.toList()
        ordered.forEach { index ->
            val app = apps[index]
            val (x, y, scale) = positions[index]
            SmartAppBubble(
                app = app,
                scale = scale,
                glass = style == "GLASS",
                glow = style == "GALAXY" || style == "ORBIT",
                modifier = Modifier.offset(x = x.dp, y = y.dp).align(Alignment.Center),
                onClick = { onLaunchApp(app) }
            )
        }
        if (apps.isEmpty()) Text("No launchable applications found", color = Color.White, modifier = Modifier.align(Alignment.Center))
        Text("SWIPE TO EXPLORE", color = smartGold.copy(alpha = 0.65f), fontSize = 8.sp, letterSpacing = 2.sp,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 9.dp))
    }
}

@Composable
private fun SmartAppBubble(
    app: InstalledApp,
    scale: Float,
    glass: Boolean,
    glow: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val iconSize = (if (glass) 51f else 46f) * scale.coerceIn(0.5f, 1.35f)
    Column(
        modifier = modifier.width((if (glass) 76f else 68f).dp)
            .clip(RoundedCornerShape(if (glass) 18.dp else 22.dp))
            .background(if (glass) Brush.linearGradient(listOf(Color.White.copy(alpha = 0.22f), Color(0x223B567C))) else Brush.linearGradient(listOf(Color(0xCC172337), Color(0xCC070B14))))
            .border(1.dp, if (glow) smartGold.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.18f), RoundedCornerShape(if (glass) 18.dp else 22.dp))
            .clickable { onClick() }.padding(horizontal = 4.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(iconSize.dp).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            AndroidView(modifier = Modifier.size((iconSize * 0.82f).dp), factory = { ctx -> ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setImageDrawable(app.icon); contentDescription = app.label } },
                update = { it.setImageDrawable(app.icon); it.contentDescription = app.label })
        }
        Text(app.label, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SmartAppListItem(app: InstalledApp, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.12f))
        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp)).clickable { onClick() }.padding(9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AndroidView(modifier = Modifier.size(38.dp), factory = { ctx -> ImageView(ctx).apply { setImageDrawable(app.icon); scaleType = ImageView.ScaleType.FIT_CENTER } }, update = { it.setImageDrawable(app.icon) })
        Text(app.label, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("OPEN  ›", color = smartGold, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DualRectangularClockBelts(
    apps: List<InstalledApp>,
    time: String,
    date: String,
    compact: Boolean,
    onLaunchApp: (InstalledApp) -> Unit
) {
    val upperState = rememberLazyListState()
    val lowerState = rememberLazyListState()
    val duplicated = remember(apps) { apps + apps + apps }
    LaunchedEffect(apps) {
        if (apps.isNotEmpty()) {
            upperState.scrollToItem(apps.size)
            lowerState.scrollToItem(apps.size)
        }
    }
    LaunchedEffect(duplicated.size) {
        if (duplicated.isNotEmpty()) while (true) {
            delay(1450L)
            val next = upperState.firstVisibleItemIndex + 1
            if (next < duplicated.size - 1) upperState.animateScrollToItem(next)
            else upperState.scrollToItem(apps.size.coerceAtMost(duplicated.lastIndex))
        }
    }
    LaunchedEffect(duplicated.size) {
        if (duplicated.isNotEmpty()) while (true) {
            delay(1750L)
            val next = lowerState.firstVisibleItemIndex + 1
            if (next < duplicated.size - 1) lowerState.animateScrollToItem(next)
            else lowerState.scrollToItem(apps.size.coerceAtMost(duplicated.lastIndex))
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
        RectangularAppBelt(duplicated, upperState, compact, onLaunchApp, reverse = false)
        Column(
            Modifier.fillMaxWidth().padding(vertical = if (compact) 3.dp else 8.dp)
                .clip(RoundedCornerShape(25.dp))
                .background(Brush.linearGradient(listOf(Color(0xEE080D18), Color(0xCC202B42), Color(0xEE080D18))))
                .border(1.2.dp, smartGold.copy(alpha = 0.65f), RoundedCornerShape(25.dp))
                .padding(vertical = if (compact) 12.dp else 20.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(time, color = Color.White, fontSize = if (compact) 49.sp else 68.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-3).sp, maxLines = 1)
            Text(date.uppercase(Locale.getDefault()), color = smartGold, fontSize = if (compact) 10.sp else 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, textAlign = TextAlign.Center)
            Text("MUTEBI ISAAC  •  ISAAC", color = Color.White.copy(alpha = 0.50f), fontSize = 7.sp, letterSpacing = 2.sp, modifier = Modifier.padding(top = 5.dp))
        }
        RectangularAppBelt(duplicated, lowerState, compact, onLaunchApp, reverse = true)
        if (apps.isEmpty()) Text("Install apps to populate the belts", color = Color.White)
    }
}

@Composable
private fun RectangularAppBelt(
    apps: List<InstalledApp>,
    state: androidx.compose.foundation.lazy.LazyListState,
    compact: Boolean,
    onLaunchApp: (InstalledApp) -> Unit,
    reverse: Boolean
) {
    LazyRow(
        state = state,
        reverseLayout = reverse,
        modifier = Modifier.fillMaxWidth().height(if (compact) 103.dp else 126.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xCC111B2A), Color(0xEE05080F), Color(0xCC202B3B))))
            .border(1.2.dp, smartGold.copy(alpha = 0.42f), RoundedCornerShape(24.dp))
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        contentPadding = PaddingValues(horizontal = 13.dp)
    ) {
        items(apps, key = { it.packageName + it.componentName.className + if (reverse) "lower" else "upper" }) { app ->
            Column(
                Modifier.width(if (compact) 64.dp else 76.dp).fillMaxHeight().clip(RoundedCornerShape(15.dp))
                    .background(Color.White.copy(alpha = 0.09f)).clickable { onLaunchApp(app) }.padding(5.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
            ) {
                AndroidView(modifier = Modifier.size(if (compact) 38.dp else 48.dp), factory = { ctx -> ImageView(ctx).apply { setImageDrawable(app.icon); scaleType = ImageView.ScaleType.FIT_CENTER } }, update = { it.setImageDrawable(app.icon) })
                Text(app.label, color = Color.White, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SmartActionChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(label, color = smartGold, fontSize = 8.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        modifier = modifier.clip(RoundedCornerShape(13.dp)).background(Color.White.copy(alpha = 0.10f))
            .border(1.dp, smartGold.copy(alpha = 0.32f), RoundedCornerShape(13.dp)).clickable { onClick() }.padding(horizontal = 6.dp, vertical = 10.dp))
}

@Composable
private fun SmartSelectionDialog(title: String, subtitle: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101827),
        title = { Text(title, color = Color.White, fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(subtitle, color = Color(0xFFB7C5D8), fontSize = 11.sp)
                content()
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("CLOSE", color = smartGold) } }
    )
}

@Composable
private fun SmartStyleRow(style: SmartDisplayStyle, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .background(if (selected) Color(0x443F3420) else Color.White.copy(alpha = 0.06f))
        .border(1.dp, if (selected) smartGold else Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
        .clickable { onClick() }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(style.symbol, color = smartGold, fontSize = 25.sp, modifier = Modifier.width(42.dp), textAlign = TextAlign.Center)
        Column(Modifier.weight(1f)) {
            Text(style.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text(style.description, color = Color(0xFFB7C5D8), fontSize = 9.sp)
        }
        if (selected) Text("ACTIVE", color = smartGold, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SmartWallpaperRow(name: String, selected: Boolean, onClick: () -> Unit) {
    val brush = when (name) {
        "Midnight" -> Brush.linearGradient(listOf(Color(0xFF050816), Color(0xFF1B2448)))
        "Ocean Glass" -> Brush.linearGradient(listOf(Color(0xFF041B2A), Color(0xFF087C8C)))
        "Emerald Palace" -> Brush.linearGradient(listOf(Color(0xFF061B18), Color(0xFF1B7555)))
        "Royal Violet" -> Brush.linearGradient(listOf(Color(0xFF130B28), Color(0xFF70418D)))
        "Sunset Bronze" -> Brush.linearGradient(listOf(Color(0xFF24100B), Color(0xFFB56A37)))
        "Custom" -> Brush.linearGradient(listOf(Color(0xFF263247), Color(0xFF607B9E)))
        else -> Brush.linearGradient(listOf(Color(0xFF10183B), Color(0xFF3D316B), Color(0xFF063A49)))
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .background(Color.White.copy(alpha = 0.07f))
        .border(1.dp, if (selected) smartGold else Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
        .clickable { onClick() }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp, 36.dp).clip(RoundedCornerShape(8.dp)).background(brush))
        Text(name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 10.dp))
        if (selected) Text("SELECTED", color = smartGold, fontSize = 8.sp)
    }
}

private fun Modifier.onFourSecondHold(onHeld: () -> Unit): Modifier = pointerInput(onHeld) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        val completed = withTimeoutOrNull(4000L) {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.none { it.pressed }) return@withTimeoutOrNull false
            }
            false
        } ?: true
        if (completed) {
            onHeld()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}
