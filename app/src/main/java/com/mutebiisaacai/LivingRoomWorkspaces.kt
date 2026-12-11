package com.mutebi.isaacai

import android.net.Uri
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val WorkspaceGold = Color(0xFFFFD36A)
private val WorkspaceBlue = Color(0xFF63C7FF)
private val WorkspacePanel = Color(0xFF10243A)

private data class StudioEditSnapshot(
    val brightness: Float, val saturation: Float, val rotation: Float, val flipped: Boolean,
    val contrast: Float, val warmth: Float, val zoom: Float, val cropAspect: Float,
    val overlayText: String, val overlayScale: Float, val tint: Float, val vignette: Float,
    val jpegQuality: Float
)

@Composable
internal fun ResearchRoomWorkspace(
    isListening: Boolean,
    researchTranscript: String,
    researchQuery: String,
    researchExplanation: String,
    isResearchExplaining: Boolean,
    onResearchVoiceInput: () -> Unit,
    onExplainResearch: () -> Unit,
    onVoiceInput: () -> Unit
) {
    var displayExpanded by remember { mutableStateOf(true) }
    var presentationMode by remember { mutableStateOf(if (researchQuery.isBlank()) "BOARD" else "WEB") }
    var robotLift by remember { mutableFloatStateOf(18f) }
    var robotDepth by remember { mutableFloatStateOf(0.12f) }
    var robotSide by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current.density
    val robotIdleTransition = rememberInfiniteTransition(label = "research_robot_idle")
    val robotBob by robotIdleTransition.animateFloat(
        initialValue = -3f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(animation = tween(1800), repeatMode = RepeatMode.Reverse),
        label = "research_robot_bob"
    )
    var currentStroke by remember { mutableStateOf(listOf<Offset>()) }
    val strokes = remember { mutableStateListOf<List<Offset>>() }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("RESEARCH LIVING ROOM", color = WorkspaceGold, fontSize = 11.sp, fontWeight = FontWeight.Black)
                Text("Transparent stage · spatial presenter · interactive lesson", color = Color.LightGray, fontSize = 8.sp)
            }
            Text(if (displayExpanded) "− FOCUS" else "+ EXPAND", color = WorkspaceGold, fontSize = 9.sp,
                modifier = Modifier.clickable { displayExpanded = !displayExpanded }.padding(7.dp))
        }

        Card(
            Modifier.fillMaxWidth().weight(1f, fill = false)
                .height(if (displayExpanded) 300.dp else 205.dp).animateContentSize(),
            shape = RoundedCornerShape(17.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0x66102030)),
            border = androidx.compose.foundation.BorderStroke(1.dp, WorkspaceBlue.copy(alpha = 0.72f))
        ) {
            Column(Modifier.fillMaxSize().padding(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("HOLOGRAPHIC PRESENTATION SPACE", color = WorkspaceBlue, fontSize = 9.sp,
                        fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                    Text("GLASS · DEPTH · MOTION", color = Color(0xFF9FE7D0), fontSize = 7.sp)
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("WEB", "BOARD", "GRAPH", "LESSON").forEach { tab ->
                        val selected = presentationMode == tab
                        Text(tab, color = if (selected) Color(0xFF101820) else Color.White,
                            fontSize = 8.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(7.dp))
                                .background(if (selected) WorkspaceGold else WorkspacePanel)
                                .clickable { presentationMode = tab }
                                .padding(horizontal = 11.dp, vertical = 7.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    if (presentationMode == "BOARD") Text("CLEAR", color = Color(0xFFFFA4A4), fontSize = 8.sp,
                        modifier = Modifier.clickable { strokes.clear(); currentStroke = emptyList() }.padding(5.dp))
                }

                Box(
                    Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(11.dp))
                        .background(Color(0x333A8BAA)).border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(11.dp))
                ) {
                    // The content is intentionally translucent: the presenter occupies the same
                    // spatial stage and can move in front of or visually behind this glass plane.
                    when (presentationMode) {
                        "WEB" -> {
                            if (researchQuery.isBlank()) {
                                Text("Your research topic and source pages will appear on this glass display.",
                                    color = Color.White, fontSize = 10.sp, textAlign = TextAlign.Center,
                                    modifier = Modifier.align(Alignment.Center).padding(12.dp))
                            } else {
                                AndroidView(factory = { context ->
                                    WebView(context).apply {
                                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        settings.loadWithOverviewMode = true
                                        settings.useWideViewPort = true
                                        webViewClient = WebViewClient()
                                        val url = "https://www.google.com/search?q=" + Uri.encode(researchQuery)
                                        tag = url
                                        loadUrl(url)
                                    }
                                }, modifier = Modifier.fillMaxSize(), update = { view ->
                                    val url = "https://www.google.com/search?q=" + Uri.encode(researchQuery)
                                    if (view.tag != url) { view.tag = url; view.loadUrl(url) }
                                })
                                Text(
                                    "SOURCE CHECK · publisher · author · date · original evidence",
                                    color = Color.White,
                                    fontSize = 7.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.align(Alignment.TopStart)
                                        .padding(5.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(0xDD0A1420))
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                        }
                        "LESSON" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp)) {
                            Text("AI-GUIDED LESSON", color = WorkspaceGold, fontSize = 10.sp, fontWeight = FontWeight.Black)
                            Text(researchQuery.ifBlank { "Your research topic" }, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 5.dp))
                            Text(researchExplanation.ifBlank {
                                if (isResearchExplaining) "Second Self is preparing your lesson…"
                                else "Choose EXPLAIN TOPIC to prepare a lesson. Open WEB to inspect external sources; this AI explanation is not itself source verification."
                            }, color = Color(0xFFE1EAF2), fontSize = 10.sp, lineHeight = 15.sp,
                                modifier = Modifier.padding(top = 6.dp))
                        }
                        "BOARD" -> {
                            Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { currentStroke = listOf(it) },
                                    onDrag = { change, _ -> currentStroke = currentStroke + change.position; change.consume() },
                                    onDragEnd = { if (currentStroke.isNotEmpty()) strokes.add(currentStroke); currentStroke = emptyList() }
                                )
                            }) {
                                (strokes.toList() + listOf(currentStroke)).forEach { points ->
                                    if (points.size > 1) {
                                        val path = Path().apply {
                                            moveTo(points.first().x, points.first().y)
                                            points.drop(1).forEach { lineTo(it.x, it.y) }
                                        }
                                        drawPath(path, WorkspaceGold, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
                                    }
                                }
                            }
                            if (strokes.isEmpty() && currentStroke.isEmpty()) Text("Touch to draw directly on the transparent board",
                                color = Color.White, fontSize = 10.sp, textAlign = TextAlign.Center,
                                modifier = Modifier.align(Alignment.Center))
                        }
                        else -> {
                            Canvas(Modifier.fillMaxSize()) {
                                val baseY = size.height * 0.82f
                                drawLine(WorkspaceBlue, Offset(12f, 8f), Offset(12f, baseY), 2.dp.toPx())
                                drawLine(WorkspaceBlue, Offset(12f, baseY), Offset(size.width - 8f, baseY), 2.dp.toPx())
                                listOf(0.35f, 0.62f, 0.48f, 0.82f, 0.7f).forEachIndexed { index, value ->
                                    val gap = size.width / 8f
                                    val left = gap * (index + 1)
                                    val top = baseY - (baseY - 12f) * value
                                    drawRoundRect(WorkspaceGold, Offset(left, top),
                                        androidx.compose.ui.geometry.Size(gap * 0.52f, baseY - top),
                                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f))
                                }
                            }
                            Text("SAMPLE ONLY · replace with researched data", color = Color.White, fontSize = 7.sp,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(4.dp))
                        }
                    }

                    // Stylized spatial robot presenter: screen-space translation, depth scaling
                    // and perspective rotation provide controllable 2.5D movement on Android.
                    Canvas(
                        Modifier.align(Alignment.CenterEnd).padding(end = 3.dp).size(112.dp, 174.dp)
                            .pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    robotSide = (robotSide + dragAmount.x / density).coerceIn(-55f, 55f)
                                    robotLift = (robotLift - dragAmount.y / density).coerceIn(-25f, 90f)
                                }
                            }
                            .graphicsLayer {
                                val depthScale = 1f - (robotDepth * 0.30f)
                                translationX = robotSide.dp.toPx()
                                translationY = (-robotLift + robotBob).dp.toPx()
                                scaleX = depthScale
                                scaleY = depthScale
                                rotationY = robotSide * 0.18f
                                cameraDistance = 18f * density
                            }
                    ) {
                        val sx = size.width / 112f
                        val sy = size.height / 174f
                        fun point(x: Float, y: Float) = Offset(x * sx, y * sy)
                        val metal = Color(0xFFB9D7E8)
                        val darkMetal = Color(0xFF36536A)
                        val glow = Color(0xFF61D9FF)
                        drawCircle(Color(0x5561D9FF), 37f * sx, point(56f, 37f))
                        drawRoundRect(darkMetal, point(35f, 16f), androidx.compose.ui.geometry.Size(42f * sx, 43f * sy),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(13f * sx, 13f * sy))
                        drawRoundRect(metal, point(39f, 20f), androidx.compose.ui.geometry.Size(34f * sx, 35f * sy),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f * sx, 10f * sy))
                        drawRoundRect(Color(0xFF142B40), point(43f, 31f), androidx.compose.ui.geometry.Size(26f * sx, 12f * sy),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f * sx, 5f * sy))
                        drawCircle(glow, 3.3f * sx, point(50f, 37f))
                        drawCircle(glow, 3.3f * sx, point(62f, 37f))
                        drawRoundRect(darkMetal, point(32f, 66f), androidx.compose.ui.geometry.Size(48f * sx, 48f * sy),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f * sx, 12f * sy))
                        drawRoundRect(metal, point(37f, 70f), androidx.compose.ui.geometry.Size(38f * sx, 39f * sy),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(9f * sx, 9f * sy))
                        drawCircle(glow, 4f * sx, point(56f, 88f))
                        drawLine(metal, point(34f, 76f), point(17f, 111f), 8f * sx, cap = StrokeCap.Round)
                        drawLine(metal, point(78f, 76f), point(95f, 111f), 8f * sx, cap = StrokeCap.Round)
                        drawLine(darkMetal, point(46f, 111f), point(41f, 151f), 10f * sx, cap = StrokeCap.Round)
                        drawLine(darkMetal, point(66f, 111f), point(72f, 151f), 10f * sx, cap = StrokeCap.Round)
                        drawRoundRect(glow.copy(alpha = 0.75f), point(31f, 151f), androidx.compose.ui.geometry.Size(22f * sx, 8f * sy),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f * sx, 4f * sy))
                        drawRoundRect(glow.copy(alpha = 0.75f), point(64f, 151f), androidx.compose.ui.geometry.Size(22f * sx, 8f * sy),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f * sx, 4f * sy))
                    }
                    Text("SECOND SELF", color = Color.White.copy(alpha = 0.78f), fontSize = 6.sp,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 3.dp))
                }
            }
        }

        Text("ROBOT POSITION · drag the robot or use the controls to move around the glass screen", color = WorkspaceBlue, fontSize = 8.sp,
            fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Button(onClick = { robotLift = (robotLift + 16f).coerceAtMost(90f) },
                modifier = Modifier.weight(1f), contentPadding = PaddingValues(3.dp),
                colors = ButtonDefaults.buttonColors(containerColor = WorkspacePanel, contentColor = Color.White)) { Text("↑ RISE", fontSize = 8.sp) }
            Button(onClick = { robotLift = (robotLift - 16f).coerceAtLeast(-25f) },
                modifier = Modifier.weight(1f), contentPadding = PaddingValues(3.dp),
                colors = ButtonDefaults.buttonColors(containerColor = WorkspacePanel, contentColor = Color.White)) { Text("↓ LOWER", fontSize = 8.sp) }
            Button(onClick = { robotDepth = (robotDepth + 0.18f).coerceAtMost(1f) },
                modifier = Modifier.weight(1f), contentPadding = PaddingValues(3.dp),
                colors = ButtonDefaults.buttonColors(containerColor = WorkspacePanel, contentColor = Color.White)) { Text("↗ BACK", fontSize = 8.sp) }
            Button(onClick = { robotDepth = (robotDepth - 0.18f).coerceAtLeast(0f) },
                modifier = Modifier.weight(1f), contentPadding = PaddingValues(3.dp),
                colors = ButtonDefaults.buttonColors(containerColor = WorkspacePanel, contentColor = Color.White)) { Text("↙ FRONT", fontSize = 8.sp) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("DEPTH", color = Color.LightGray, fontSize = 7.sp)
            Slider(value = robotDepth, onValueChange = { robotDepth = it }, modifier = Modifier.weight(1f))
            Text("SIDE", color = Color.LightGray, fontSize = 7.sp)
            Slider(value = robotSide, onValueChange = { robotSide = it }, valueRange = -55f..55f, modifier = Modifier.weight(1f))
        }

        if (researchTranscript.isNotBlank()) Text("LIVE CAPTION · $researchTranscript", color = WorkspaceBlue, fontSize = 8.sp,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 3.dp))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = onResearchVoiceInput, modifier = Modifier.weight(1f).height(42.dp),
                colors = ButtonDefaults.buttonColors(containerColor = WorkspaceGold, contentColor = Color(0xFF101820))) {
                Text(if (isListening) "LISTENING…" else "🎙 RESEARCH", fontSize = 8.sp, fontWeight = FontWeight.Black)
            }
            Button(onClick = onExplainResearch, enabled = !isResearchExplaining, modifier = Modifier.weight(1f).height(42.dp),
                colors = ButtonDefaults.buttonColors(containerColor = WorkspaceBlue, contentColor = Color(0xFF101820))) {
                Text(if (isResearchExplaining) "PREPARING…" else "EXPLAIN TOPIC", fontSize = 8.sp, fontWeight = FontWeight.Black)
            }
            Button(onClick = onVoiceInput, modifier = Modifier.weight(1f).height(42.dp),
                colors = ButtonDefaults.buttonColors(containerColor = WorkspacePanel, contentColor = Color.White)) {
                Text("ASK", fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
internal fun EditingStudioWorkspace(
    selectedMediaName: String,
    selectedMediaUri: Uri?,
    selectedMediaType: String,
    onCamera: () -> Unit,
    onRecordVideo: () -> Unit,
    onChooseMedia: () -> Unit,
    onVoiceInput: () -> Unit
) {
    var selectedTool by remember { mutableStateOf("ADJUST") }
    var brightness by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    var rotation by remember { mutableFloatStateOf(0f) }
    var flipped by remember { mutableStateOf(false) }
    var contrast by remember { mutableFloatStateOf(1f) }
    var warmth by remember { mutableFloatStateOf(0f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var cropAspect by remember { mutableFloatStateOf(0f) }
    var previewOriginal by remember { mutableStateOf(false) }
    var overlayText by remember { mutableStateOf("") }
    var overlayScale by remember { mutableFloatStateOf(0.055f) }
    var tint by remember { mutableFloatStateOf(0f) }
    var vignette by remember { mutableFloatStateOf(0f) }
    var jpegQuality by remember { mutableFloatStateOf(94f) }
    var undoStack by remember { mutableStateOf(emptyList<StudioEditSnapshot>()) }
    var redoStack by remember { mutableStateOf(emptyList<StudioEditSnapshot>()) }
    var adjustmentGestureActive by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun captureEdit() = StudioEditSnapshot(brightness, saturation, rotation, flipped, contrast, warmth,
        zoom, cropAspect, overlayText, overlayScale, tint, vignette, jpegQuality)
    fun applyEdit(state: StudioEditSnapshot) {
        brightness = state.brightness; saturation = state.saturation; rotation = state.rotation
        flipped = state.flipped; contrast = state.contrast; warmth = state.warmth; zoom = state.zoom
        cropAspect = state.cropAspect; overlayText = state.overlayText; overlayScale = state.overlayScale
        tint = state.tint; vignette = state.vignette; jpegQuality = state.jpegQuality
    }
    fun recordEdit() { undoStack = (undoStack + captureEdit()).takeLast(40); redoStack = emptyList() }
    fun beginAdjustment() { if (!adjustmentGestureActive) { recordEdit(); adjustmentGestureActive = true } }
    fun finishAdjustment() { adjustmentGestureActive = false }
    fun undoEdit() {
        val previous = undoStack.lastOrNull() ?: return
        redoStack = (redoStack + captureEdit()).takeLast(40)
        undoStack = undoStack.dropLast(1)
        applyEdit(previous)
    }
    fun redoEdit() {
        val next = redoStack.lastOrNull() ?: return
        undoStack = (undoStack + captureEdit()).takeLast(40)
        redoStack = redoStack.dropLast(1)
        applyEdit(next)
    }
    fun saveEditedPhoto() {
        val uri = selectedMediaUri
        if (uri == null || !selectedMediaType.startsWith("image/")) {
            Toast.makeText(context, "Choose a photo before saving.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val source = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: throw IllegalStateException("The selected photo could not be opened.")
            val transform = Matrix().apply {
                postRotate(rotation)
                postScale(if (flipped) -zoom else zoom, zoom, source.width / 2f, source.height / 2f)
            }
            val transformed = Bitmap.createBitmap(source, 0, 0, source.width, source.height, transform, true)
            val cropped = if (cropAspect > 0f) {
                val currentRatio = transformed.width.toFloat() / transformed.height.toFloat()
                if (currentRatio > cropAspect) {
                    val cropWidth = (transformed.height * cropAspect).toInt().coerceAtLeast(1)
                    Bitmap.createBitmap(transformed, (transformed.width - cropWidth) / 2, 0, cropWidth, transformed.height)
                } else {
                    val cropHeight = (transformed.width / cropAspect).toInt().coerceAtLeast(1)
                    Bitmap.createBitmap(transformed, 0, (transformed.height - cropHeight) / 2, transformed.width, cropHeight)
                }
            } else transformed
            val output = Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888)
            val matrix = ColorMatrix().apply { setSaturation(saturation) }
            val c = contrast
            val offset = 128f * (1f - c) + brightness
            matrix.postConcat(ColorMatrix(floatArrayOf(c,0f,0f,0f,offset, 0f,c,0f,0f,offset, 0f,0f,c,0f,offset, 0f,0f,0f,1f,0f)))
            val warm = warmth / 100f
            matrix.postConcat(ColorMatrix(floatArrayOf(1f + warm,0f,0f,0f,0f, 0f,1f,0f,0f,0f, 0f,0f,1f - warm,0f,0f, 0f,0f,0f,1f,0f)))
            matrix.postConcat(ColorMatrix(floatArrayOf(1f,0f,0f,0f,tint, 0f,1f,0f,0f,-tint * 0.65f, 0f,0f,1f,0f,tint, 0f,0f,0f,1f,0f)))
            if (vignette > 0f) {
                val radius = kotlin.math.hypot(output.width / 2f, output.height / 2f)
                val edgeShade = (vignette * 220f).toInt().coerceIn(0, 220)
                val vignettePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(output.width / 2f, output.height / 2f, radius,
                        intArrayOf(android.graphics.Color.TRANSPARENT, android.graphics.Color.argb(edgeShade, 0, 0, 0)),
                        floatArrayOf(0.42f, 1f), Shader.TileMode.CLAMP)
                }
                android.graphics.Canvas(output).drawRect(0f, 0f, output.width.toFloat(), output.height.toFloat(), vignettePaint)
            }
            android.graphics.Canvas(output).drawBitmap(
                cropped, 0f, 0f,
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(matrix)
                }
            )
            if (overlayText.isNotBlank()) {
                val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE
                    textSize = (output.width * overlayScale).coerceIn(24f, 180f)
                    typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                    textAlign = android.graphics.Paint.Align.CENTER
                    setShadowLayer(5f, 2f, 2f, android.graphics.Color.BLACK)
                }
                android.graphics.Canvas(output).drawText(overlayText.take(80), output.width / 2f, output.height * 0.90f, textPaint)
            }
            source.recycle()
            if (transformed !== source) transformed.recycle()
            if (cropped !== transformed && cropped !== source) cropped.recycle()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                output.recycle()
                throw IllegalStateException("Saving edited copies requires Android 10 or newer.")
            }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "ISAAC_EDITED_${System.currentTimeMillis()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ISAAC Studio")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val savedUri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Android could not create the image file.")
            context.contentResolver.openOutputStream(savedUri)?.use { stream ->
                if (!output.compress(Bitmap.CompressFormat.JPEG, jpegQuality.toInt().coerceIn(70, 100), stream)) {
                    throw IllegalStateException("The edited image could not be encoded.")
                }
            } ?: throw IllegalStateException("Android could not open the output file.")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            context.contentResolver.update(savedUri, values, null, null)
            output.recycle()
            Toast.makeText(context, "Edited copy saved in Pictures / ISAAC Studio.", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            Toast.makeText(context, "Could not save photo: ${error.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
        }
    }
    val tools = listOf("MEDIA", "CROP", "ADJUST", "FILTER", "TEXT", "LAYERS", "VIDEO", "AUDIO", "EXPORT")
    val symbols = listOf("▣", "⌗", "☼", "✦", "T", "▤", "✂", "♫", "⇧")

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("CREATIVE STUDIO", color = WorkspaceGold, fontSize = 11.sp, fontWeight = FontWeight.Black)
                Text("Preview first · original stays untouched", color = Color.LightGray, fontSize = 8.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("↶", color = if (undoStack.isEmpty()) Color.Gray else WorkspaceGold, fontSize = 18.sp,
                    modifier = Modifier.clickable(enabled = undoStack.isNotEmpty()) { undoEdit() }.padding(horizontal = 5.dp))
                Text("↷", color = if (redoStack.isEmpty()) Color.Gray else WorkspaceGold, fontSize = 18.sp,
                    modifier = Modifier.clickable(enabled = redoStack.isNotEmpty()) { redoEdit() }.padding(horizontal = 5.dp))
                Text("RESET", color = Color(0xFFFFA4A4), fontSize = 8.sp, modifier = Modifier.clickable {
                    recordEdit(); brightness = 0f; saturation = 1f; rotation = 0f; flipped = false
                    contrast = 1f; warmth = 0f; zoom = 1f; cropAspect = 0f; previewOriginal = false
                    overlayText = ""; overlayScale = 0.055f; tint = 0f; vignette = 0f; jpegQuality = 94f
                }.padding(6.dp))
            }
        }
        Row(Modifier.fillMaxWidth().weight(1f).padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Column(Modifier.width(48.dp).clip(RoundedCornerShape(11.dp)).background(WorkspacePanel).padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                tools.forEachIndexed { index, tool ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp)).background(if (selectedTool == tool) WorkspaceGold.copy(alpha = 0.22f) else Color.Transparent).clickable { selectedTool = tool }.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(symbols[index], color = if (selectedTool == tool) WorkspaceGold else Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(tool, color = if (selectedTool == tool) WorkspaceGold else Color.LightGray, fontSize = 6.sp)
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF0A1420)).border(1.dp, Color(0xFFB68AFF).copy(alpha = 0.5f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                    if (selectedMediaUri != null && selectedMediaType.startsWith("image/")) {
                        AndroidView(factory = { context -> ImageView(context).apply { scaleType = if (cropAspect > 0f) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER } }, modifier = Modifier.fillMaxSize().padding(5.dp).graphicsLayer(rotationZ = rotation, scaleX = (if (flipped) -1f else 1f) * zoom, scaleY = zoom), update = { image ->
                            if (image.tag != selectedMediaUri.toString()) { image.tag = selectedMediaUri.toString(); image.setImageURI(selectedMediaUri) }
                            if (previewOriginal) {
                                image.colorFilter = null
                            } else {
                                val matrix = ColorMatrix().apply { setSaturation(saturation) }
                                val c = contrast
                                val offset = 128f * (1f - c) + brightness
                                matrix.postConcat(ColorMatrix(floatArrayOf(c,0f,0f,0f,offset, 0f,c,0f,0f,offset, 0f,0f,c,0f,offset, 0f,0f,0f,1f,0f)))
                                val warm = warmth / 100f
                                matrix.postConcat(ColorMatrix(floatArrayOf(1f + warm,0f,0f,0f,0f, 0f,1f,0f,0f,0f, 0f,0f,1f - warm,0f,0f, 0f,0f,0f,1f,0f)))
                                matrix.postConcat(ColorMatrix(floatArrayOf(1f,0f,0f,0f,tint, 0f,1f,0f,0f,-tint * 0.65f, 0f,0f,1f,0f,tint, 0f,0f,0f,1f,0f)))
                                image.colorFilter = ColorMatrixColorFilter(matrix)
                            }
                        })
                        if (!previewOriginal && vignette > 0f) {
                            Box(Modifier.fillMaxSize().background(Brush.radialGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = vignette.coerceIn(0f, 0.86f))),
                                radius = 900f
                            )))
                        }
                    } else if (selectedMediaUri != null && selectedMediaType.startsWith("video/")) {
                        AndroidView(factory = { context -> VideoView(context).apply { setMediaController(MediaController(context)); setVideoURI(selectedMediaUri) } }, modifier = Modifier.fillMaxSize().graphicsLayer(rotationZ = rotation), update = { view ->
                            if (view.tag != selectedMediaUri.toString()) { view.tag = selectedMediaUri.toString(); view.setVideoURI(selectedMediaUri) }
                        })
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("▣", color = WorkspaceBlue, fontSize = 38.sp)
                            Text(if (selectedMediaName.isBlank()) "Choose a photo or video" else selectedMediaName, color = Color.White, fontSize = 11.sp, textAlign = TextAlign.Center)
                            Text("Your media preview appears here", color = Color.LightGray, fontSize = 8.sp)
                        }
                    }
                    if (selectedMediaType.startsWith("image/") && overlayText.isNotBlank() && !previewOriginal) {
                        Text(overlayText.take(80), color = Color.White, fontSize = (overlayScale * 180f).coerceIn(14f, 34f).sp,
                            fontWeight = FontWeight.Black, textAlign = TextAlign.Center,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 22.dp)
                                )
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("PHOTO" to onCamera, "VIDEO" to onRecordVideo, "FILES" to onChooseMedia).forEach { (label, action) ->
                        Button(onClick = action, modifier = Modifier.weight(1f).height(37.dp), contentPadding = PaddingValues(2.dp), colors = ButtonDefaults.buttonColors(containerColor = WorkspacePanel, contentColor = Color.White)) { Text(label, fontSize = 8.sp, fontWeight = FontWeight.Bold) }
                    }
                }
                if (selectedMediaType.startsWith("image/")) {
                    Button(onClick = { previewOriginal = !previewOriginal }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(30.dp),
                        contentPadding = PaddingValues(2.dp), colors = ButtonDefaults.buttonColors(containerColor = if (previewOriginal) Color(0xFF34566B) else WorkspacePanel, contentColor = Color.White)) {
                        Text(if (previewOriginal) "SHOW EDITED PREVIEW" else "SHOW ORIGINAL", fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (selectedMediaType.startsWith("image/")) {
                    Button(onClick = { saveEditedPhoto() }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(34.dp),
                        contentPadding = PaddingValues(2.dp), colors = ButtonDefaults.buttonColors(containerColor = WorkspaceGold, contentColor = Color(0xFF101820))) {
                        Text("SAVE EDITED COPY TO GALLERY", fontSize = 8.sp, fontWeight = FontWeight.Black)
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth().padding(top = 7.dp), colors = CardDefaults.cardColors(containerColor = WorkspacePanel), shape = RoundedCornerShape(11.dp)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)) {
                Text("$selectedTool TOOLS", color = WorkspaceGold, fontSize = 9.sp, fontWeight = FontWeight.Black)
                when (selectedTool) {
                    "CROP" -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            StudioAction("ORIGINAL", { recordEdit(); cropAspect = 0f }, Modifier.weight(1f))
                            StudioAction("1:1 SQUARE", { recordEdit(); cropAspect = 1f }, Modifier.weight(1f))
                            StudioAction("4:5 PORTRAIT", { recordEdit(); cropAspect = 0.8f }, Modifier.weight(1f))
                            StudioAction("16:9 WIDE", { recordEdit(); cropAspect = 16f / 9f }, Modifier.weight(1f))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            StudioAction("3:2", { recordEdit(); cropAspect = 3f / 2f }, Modifier.weight(1f))
                            StudioAction("3:4", { recordEdit(); cropAspect = 3f / 4f }, Modifier.weight(1f))
                            StudioAction("9:16", { recordEdit(); cropAspect = 9f / 16f }, Modifier.weight(1f))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioAction("ROTATE −90", { recordEdit(); rotation -= 90f }, Modifier.weight(1f))
                            StudioAction("ROTATE +90", { recordEdit(); rotation += 90f }, Modifier.weight(1f))
                            StudioAction("FLIP", { recordEdit(); flipped = !flipped }, Modifier.weight(1f))
                        }
                        Text("Selected crop: ${if (cropAspect == 0f) "Original" else when (cropAspect) { 1f -> "Square 1:1"; 0.8f -> "Portrait 4:5"; 16f / 9f -> "Wide 16:9"; 1.5f -> "Photo 3:2"; 0.75f -> "Portrait 3:4"; 9f / 16f -> "Story 9:16"; else -> "Custom" }}", color = Color.LightGray, fontSize = 8.sp)
                    }
                    "ADJUST" -> {
                        Text("Brightness", color = Color.White, fontSize = 8.sp)
                        Slider(value = brightness, onValueChange = { beginAdjustment(); brightness = it }, onValueChangeFinished = { finishAdjustment() }, valueRange = -80f..80f)
                        Text("Saturation", color = Color.White, fontSize = 8.sp)
                        Slider(value = saturation, onValueChange = { beginAdjustment(); saturation = it }, onValueChangeFinished = { finishAdjustment() }, valueRange = 0f..2f)
                        Text("Contrast", color = Color.White, fontSize = 8.sp)
                        Slider(value = contrast, onValueChange = { beginAdjustment(); contrast = it }, onValueChangeFinished = { finishAdjustment() }, valueRange = 0.5f..1.8f)
                        Text("Warm / cool tone", color = Color.White, fontSize = 8.sp)
                        Slider(value = warmth, onValueChange = { beginAdjustment(); warmth = it }, onValueChangeFinished = { finishAdjustment() }, valueRange = -35f..35f)
                        Text("Tint · green ↔ magenta", color = Color.White, fontSize = 8.sp)
                        Slider(value = tint, onValueChange = { beginAdjustment(); tint = it }, onValueChangeFinished = { finishAdjustment() }, valueRange = -45f..45f)
                        Text("Vignette · darken image edges", color = Color.White, fontSize = 8.sp)
                        Slider(value = vignette, onValueChange = { beginAdjustment(); vignette = it }, onValueChangeFinished = { finishAdjustment() }, valueRange = 0f..0.86f)
                        Text("Preview zoom", color = Color.White, fontSize = 8.sp)
                        Slider(value = zoom, onValueChange = { beginAdjustment(); zoom = it }, onValueChangeFinished = { finishAdjustment() }, valueRange = 0.65f..2f)
                    }
                    "FILTER" -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("ONE-TOUCH LOOKS · preview and export use the selected look", color = Color.LightGray, fontSize = 8.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            StudioAction("NATURAL", { recordEdit(); brightness = 0f; saturation = 1f; contrast = 1f; warmth = 0f; tint = 0f; vignette = 0f }, Modifier.weight(1f))
                            StudioAction("VIVID", { recordEdit(); brightness = 3f; saturation = 1.35f; contrast = 1.15f; warmth = 2f; tint = 0f; vignette = 0.12f }, Modifier.weight(1f))
                            StudioAction("WARM", { recordEdit(); brightness = 4f; saturation = 1.12f; contrast = 1.05f; warmth = 24f; tint = 4f; vignette = 0.08f }, Modifier.weight(1f))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            StudioAction("COOL", { recordEdit(); brightness = 0f; saturation = 1.08f; contrast = 1.08f; warmth = -22f; tint = -4f; vignette = 0f }, Modifier.weight(1f))
                            StudioAction("MONO", { recordEdit(); brightness = 0f; saturation = 0f; contrast = 1.18f; warmth = 0f; tint = 0f; vignette = 0.15f }, Modifier.weight(1f))
                            StudioAction("FADE", { recordEdit(); brightness = 8f; saturation = 0.78f; contrast = 0.82f; warmth = 4f; tint = 0f; vignette = 0f }, Modifier.weight(1f))
                        }
                    }
                    "MEDIA" -> Text("Choose a photo, record video or open a selected file.", color = Color.LightGray, fontSize = 9.sp)
                    "TEXT" -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Add a caption to the photo. It is burned into the saved JPEG copy.", color = Color.LightGray, fontSize = 8.sp)
                        BasicTextField(value = overlayText, onValueChange = { overlayText = it.take(80) },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp)).background(Color(0xFF0A1420)).padding(9.dp),
                            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 11.sp),
                            decorationBox = { inner -> if (overlayText.isEmpty()) Text("Type a caption…", color = Color.Gray, fontSize = 10.sp); inner() })
                        Text("Caption size", color = Color.White, fontSize = 8.sp)
                        Slider(value = overlayScale, onValueChange = { overlayScale = it }, valueRange = 0.025f..0.10f)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioAction("CLEAR TEXT", { recordEdit(); overlayText = "" }, Modifier.weight(1f))
                            StudioAction("RESET SIZE", { recordEdit(); overlayScale = 0.055f }, Modifier.weight(1f))
                        }
                    }
                    "LAYERS" -> Text("Layer stack for images, text and graphics is planned next.", color = Color.LightGray, fontSize = 9.sp)
                    "VIDEO" -> Text("Video trim, split, speed and timeline editing are next-stage features.", color = Color.LightGray, fontSize = 9.sp)
                    "AUDIO" -> Text("Audio tracks, voiceover and music controls are next-stage features.", color = Color.LightGray, fontSize = 9.sp)
                    "EXPORT" -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("JPEG EXPORT QUALITY", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Text("${jpegQuality.toInt()}% · Higher quality usually creates a larger file.", color = Color.LightGray, fontSize = 8.sp)
                        Slider(value = jpegQuality, onValueChange = { beginAdjustment(); jpegQuality = it },
                            onValueChangeFinished = { finishAdjustment() }, valueRange = 70f..100f)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            StudioAction("SMALL FILE · 75%", { recordEdit(); jpegQuality = 75f }, Modifier.weight(1f))
                            StudioAction("BALANCED · 90%", { recordEdit(); jpegQuality = 90f }, Modifier.weight(1f))
                            StudioAction("HIGH · 98%", { recordEdit(); jpegQuality = 98f }, Modifier.weight(1f))
                        }
                        Text("The original photo remains unchanged. Saving creates a separate JPEG copy.", color = Color.LightGray, fontSize = 8.sp)
                    }
                }
            }
        }
        Button(onClick = onVoiceInput, modifier = Modifier.fillMaxWidth().padding(top = 5.dp).height(39.dp), colors = ButtonDefaults.buttonColors(containerColor = WorkspaceGold, contentColor = Color(0xFF101820))) {
            Text("🎙 GIVE SECOND SELF AN EDITING COMMAND", fontSize = 9.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun StudioAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(onClick = onClick, modifier = modifier.height(35.dp), contentPadding = PaddingValues(3.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF20364D), contentColor = Color.White)) {
        Text(label, fontSize = 7.sp, fontWeight = FontWeight.Bold)
    }
}
