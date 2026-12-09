package com.mutebi.isaacai

import android.net.Uri
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    var avatarExpanded by remember { mutableStateOf(false) }
    var presentationMode by remember { mutableStateOf(if (researchQuery.isBlank()) "BOARD" else "WEB") }
    var currentStroke by remember { mutableStateOf(listOf<Offset>()) }
    val strokes = remember { mutableStateListOf<List<Offset>>() }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("RESEARCH LIVING ROOM", color = WorkspaceGold, fontSize = 11.sp, fontWeight = FontWeight.Black)
                Text("Research · teach · draw · explore", color = Color.LightGray, fontSize = 9.sp)
            }
            Button(onClick = { avatarExpanded = !avatarExpanded }, colors = ButtonDefaults.buttonColors(containerColor = WorkspacePanel), contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp)) {
                Text(if (avatarExpanded) "− SMALL AI" else "+ ENLARGE AI", color = Color.White, fontSize = 9.sp)
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(if (avatarExpanded) 82.dp else 46.dp).animateContentSize().clip(CircleShape).background(WorkspaceBlue.copy(alpha = 0.16f)).border(1.dp, WorkspaceBlue.copy(alpha = 0.7f), CircleShape), contentAlignment = Alignment.Center) {
                Text("AI", color = WorkspaceBlue, fontSize = if (avatarExpanded) 25.sp else 15.sp, fontWeight = FontWeight.Black)
            }
            Column(Modifier.weight(1f).padding(start = 9.dp)) {
                Text("SECOND SELF · " + (if (isListening) "LISTENING" else "PRESENTER"), color = if (isListening) Color(0xFFFF8795) else WorkspaceBlue, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text(if (avatarExpanded) "Presenter enlarged." else "Presenter compact to leave room for the lesson.", color = Color.LightGray, fontSize = 9.sp)
            }
            Text("● LIVE", color = Color(0xFF8BE3BD), fontSize = 8.sp)
        }

        Card(Modifier.fillMaxWidth().weight(1f, fill = false).height(if (displayExpanded) 310.dp else 154.dp).animateContentSize(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF081827)), border = androidx.compose.foundation.BorderStroke(1.dp, WorkspaceBlue.copy(alpha = 0.65f))) {
            Column(Modifier.fillMaxSize().padding(9.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("PRESENTATION DISPLAY", color = WorkspaceBlue, fontSize = 10.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                    Text(if (displayExpanded) "− COLLAPSE" else "+ ENLARGE", color = WorkspaceGold, fontSize = 9.sp, modifier = Modifier.clickable { displayExpanded = !displayExpanded }.padding(5.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("WEB", "BOARD", "GRAPH", "LESSON").forEach { tab ->
                        val selected = presentationMode == tab
                        Text(tab, color = if (selected) Color(0xFF101820) else Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(if (selected) WorkspaceGold else WorkspacePanel).clickable { presentationMode = tab }.padding(horizontal = 12.dp, vertical = 7.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    if (presentationMode == "BOARD") Text("CLEAR", color = Color(0xFFFFA4A4), fontSize = 8.sp, modifier = Modifier.clickable { strokes.clear(); currentStroke = emptyList() }.padding(5.dp))
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(10.dp)).background(Color(0xFF0D2032))) {
                    when (presentationMode) {
                        "WEB" -> {
                            if (researchQuery.isBlank()) {
                                Text("Your research sources will appear here after you start a topic.", color = Color.LightGray, fontSize = 11.sp, modifier = Modifier.align(Alignment.Center).padding(14.dp), textAlign = TextAlign.Center)
                            } else {
                                AndroidView(factory = { context ->
                                    WebView(context).apply {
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
                            }
                        }
                        "LESSON" -> {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                                Text("AI-GUIDED LESSON", color = WorkspaceGold, fontSize = 11.sp, fontWeight = FontWeight.Black)
                                Spacer(Modifier.height(8.dp))
                                Text(researchQuery.ifBlank { "Your research topic" }, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    researchExplanation.ifBlank { if (isResearchExplaining) "Second Self is preparing your lesson…" else "Choose EXPLAIN TOPIC below to prepare a spoken and written lesson. Use WEB to inspect external sources; this AI explanation is not a substitute for source verification." },
                                    color = Color(0xFFE1EAF2), fontSize = 11.sp, lineHeight = 17.sp
                                )
                            }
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
                                        val path = Path().apply { moveTo(points.first().x, points.first().y); points.drop(1).forEach { lineTo(it.x, it.y) } }
                                        drawPath(path, WorkspaceGold, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
                                    }
                                }
                            }
                            if (strokes.isEmpty() && currentStroke.isEmpty()) Text("Touch and draw here\nInteractive whiteboard", color = Color.LightGray, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center))
                        }
                        else -> {
                            Canvas(Modifier.fillMaxSize()) {
                                val baseY = size.height * 0.82f
                                drawLine(WorkspaceBlue, Offset(18f, 12f), Offset(18f, baseY), 2.dp.toPx())
                                drawLine(WorkspaceBlue, Offset(18f, baseY), Offset(size.width - 12f, baseY), 2.dp.toPx())
                                listOf(0.35f, 0.62f, 0.48f, 0.82f, 0.7f).forEachIndexed { index, value ->
                                    val gap = size.width / 8f
                                    val left = gap * (index + 1)
                                    val top = baseY - (baseY - 18f) * value
                                    drawRoundRect(WorkspaceGold, Offset(left, top), androidx.compose.ui.geometry.Size(gap * 0.55f, baseY - top), cornerRadius = androidx.compose.ui.geometry.CornerRadius(7f, 7f))
                                }
                            }
                            Text("SAMPLE GRAPH · Awaiting researched data", color = Color.LightGray, fontSize = 8.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(5.dp))
                        }
                    }
                }
            }
        }
        if (researchTranscript.isNotBlank()) Text("LIVE CAPTION · $researchTranscript", color = WorkspaceBlue, fontSize = 9.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 5.dp))
        Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Button(onClick = onResearchVoiceInput, modifier = Modifier.weight(1f).height(46.dp), colors = ButtonDefaults.buttonColors(containerColor = WorkspaceGold, contentColor = Color(0xFF101820))) {
                Text(if (isListening) "LISTENING…" else "🎙 RESEARCH", fontSize = 9.sp, fontWeight = FontWeight.Black)
            }
            Button(onClick = onExplainResearch, enabled = !isResearchExplaining, modifier = Modifier.weight(1f).height(46.dp), colors = ButtonDefaults.buttonColors(containerColor = WorkspaceBlue, contentColor = Color(0xFF101820))) {
                Text(if (isResearchExplaining) "PREPARING…" else "EXPLAIN TOPIC", fontSize = 8.sp, fontWeight = FontWeight.Black)
            }
            Button(onClick = onVoiceInput, modifier = Modifier.weight(1f).height(46.dp), colors = ButtonDefaults.buttonColors(containerColor = WorkspacePanel, contentColor = Color.White)) {
                Text("ASK", fontSize = 9.sp, fontWeight = FontWeight.Bold)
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
    val tools = listOf("MEDIA", "CROP", "ADJUST", "FILTER", "TEXT", "LAYERS", "VIDEO", "AUDIO")
    val symbols = listOf("▣", "⌗", "☼", "✦", "T", "▤", "✂", "♫")

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("CREATIVE STUDIO", color = WorkspaceGold, fontSize = 11.sp, fontWeight = FontWeight.Black)
                Text("Preview first · original stays untouched", color = Color.LightGray, fontSize = 8.sp)
            }
            Text("RESET", color = Color(0xFFFFA4A4), fontSize = 8.sp, modifier = Modifier.clickable { brightness = 0f; saturation = 1f; rotation = 0f; flipped = false }.padding(6.dp))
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
                        AndroidView(factory = { context -> ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER } }, modifier = Modifier.fillMaxSize().padding(5.dp).graphicsLayer(rotationZ = rotation, scaleX = if (flipped) -1f else 1f), update = { image ->
                            if (image.tag != selectedMediaUri.toString()) { image.tag = selectedMediaUri.toString(); image.setImageURI(selectedMediaUri) }
                            val matrix = ColorMatrix().apply { setSaturation(saturation) }
                            val lift = brightness
                            matrix.postConcat(ColorMatrix(floatArrayOf(1f,0f,0f,0f,lift, 0f,1f,0f,0f,lift, 0f,0f,1f,0f,lift, 0f,0f,0f,1f,0f)))
                            image.colorFilter = ColorMatrixColorFilter(matrix)
                        })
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
                }
                Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("PHOTO" to onCamera, "VIDEO" to onRecordVideo, "FILES" to onChooseMedia).forEach { (label, action) ->
                        Button(onClick = action, modifier = Modifier.weight(1f).height(37.dp), contentPadding = PaddingValues(2.dp), colors = ButtonDefaults.buttonColors(containerColor = WorkspacePanel, contentColor = Color.White)) { Text(label, fontSize = 8.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth().padding(top = 7.dp), colors = CardDefaults.cardColors(containerColor = WorkspacePanel), shape = RoundedCornerShape(11.dp)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)) {
                Text("$selectedTool TOOLS", color = WorkspaceGold, fontSize = 9.sp, fontWeight = FontWeight.Black)
                when (selectedTool) {
                    "CROP" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StudioAction("ROTATE −90", { rotation -= 90f }, Modifier.weight(1f))
                        StudioAction("ROTATE +90", { rotation += 90f }, Modifier.weight(1f))
                        StudioAction("FLIP", { flipped = !flipped }, Modifier.weight(1f))
                    }
                    "ADJUST", "FILTER" -> {
                        Text("Brightness", color = Color.White, fontSize = 8.sp)
                        Slider(value = brightness, onValueChange = { brightness = it }, valueRange = -80f..80f)
                        Text("Saturation", color = Color.White, fontSize = 8.sp)
                        Slider(value = saturation, onValueChange = { saturation = it }, valueRange = 0f..2f)
                    }
                    "MEDIA" -> Text("Choose a photo, record video or open a selected file.", color = Color.LightGray, fontSize = 9.sp)
                    "TEXT" -> Text("Text overlays and captions are a next-stage editing engine feature.", color = Color.LightGray, fontSize = 9.sp)
                    "LAYERS" -> Text("Layer stack for images, text and graphics is planned next.", color = Color.LightGray, fontSize = 9.sp)
                    "VIDEO" -> Text("Video trim, split, speed and timeline editing are next-stage features.", color = Color.LightGray, fontSize = 9.sp)
                    "AUDIO" -> Text("Audio tracks, voiceover and music controls are next-stage features.", color = Color.LightGray, fontSize = 9.sp)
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
