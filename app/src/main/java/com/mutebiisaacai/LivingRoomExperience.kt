package com.mutebi.isaacai

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LivingGold = Color(0xFFFFD36A)
private val LivingBlue = Color(0xFF63C7FF)
private val LivingBackground = Color(0xFF07111F)
private val LivingPanel = Color(0xD9162638)

@Composable
// This composable is the single replacement UI mounted at the existing LIVING_ROOM route.
fun IsaacThreeRoomExperience(
    mode: String,
    onModeChange: (String) -> Unit,
    voiceEnabled: Boolean,
    isListening: Boolean,
    researchTranscript: String,
    researchQuery: String,
    researchExplanation: String,
    isResearchExplaining: Boolean,
    action: String,
    lampOn: Boolean,
    tvOn: Boolean,
    fanOn: Boolean,
    selectedMediaName: String,
    selectedMediaUri: Uri?,
    selectedMediaType: String,
    onBack: () -> Unit,
    onVoiceToggle: () -> Unit,
    onVoiceInput: () -> Unit,
    onResearchVoiceInput: () -> Unit,
    onExplainResearch: () -> Unit,
    onCamera: () -> Unit,
    onRecordVideo: () -> Unit,
    onChooseMedia: () -> Unit,
    onSit: () -> Unit,
    onStand: () -> Unit,
    onWave: () -> Unit,
    onDance: () -> Unit,
    onTvToggle: () -> Unit,
    onLightToggle: () -> Unit,
    onFanToggle: () -> Unit,
    onSofa: () -> Unit
) {
    val activeMode = mode.uppercase().takeIf {
        it == "CONVERSATION" || it == "RESEARCH" || it == "EDITING"
    } ?: "CONVERSATION"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF10243A), LivingBackground, Color(0xFF03070D))
                )
            )
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            RoomActionButton("← HOME", onBack)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("SECOND SELF", color = LivingGold, fontSize = 17.sp, fontWeight = FontWeight.Black, letterSpacing = 1.5.sp)
                Text("YOUR LIVING ENVIRONMENT", color = Color.LightGray, fontSize = 8.sp, letterSpacing = 1.2.sp)
            }
            RoomActionButton(if (voiceEnabled) "VOICE ON" else "MUTED", onVoiceToggle)
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            RoomTab("LIVING", "CONVERSATION", activeMode, onModeChange, Modifier.weight(1f))
            RoomTab("RESEARCH", "RESEARCH", activeMode, onModeChange, Modifier.weight(1f))
            RoomTab("STUDIO", "EDITING", activeMode, onModeChange, Modifier.weight(1f))
        }

        Spacer(Modifier.height(10.dp))

        Box(modifier = Modifier.weight(1f)) {
            when (activeMode) {
                "RESEARCH" -> ResearchRoomWorkspace(
                    isListening = isListening,
                    researchTranscript = researchTranscript,
                    researchQuery = researchQuery,
                    researchExplanation = researchExplanation,
                    isResearchExplaining = isResearchExplaining,
                    onResearchVoiceInput = onResearchVoiceInput,
                    onExplainResearch = onExplainResearch,
                    onVoiceInput = onVoiceInput
                )
                "EDITING" -> EditingStudioWorkspace(
                    selectedMediaName = selectedMediaName,
                    selectedMediaUri = selectedMediaUri,
                    selectedMediaType = selectedMediaType,
                    onCamera = onCamera,
                    onRecordVideo = onRecordVideo,
                    onChooseMedia = onChooseMedia,
                    onVoiceInput = onVoiceInput
                )
                else -> ConversationRoom(
                    isListening = isListening,
                    action = action,
                    lampOn = lampOn,
                    tvOn = tvOn,
                    fanOn = fanOn,
                    onVoiceInput = onVoiceInput,
                    onSit = onSit,
                    onStand = onStand,
                    onWave = onWave,
                    onDance = onDance,
                    onTvToggle = onTvToggle,
                    onLightToggle = onLightToggle,
                    onFanToggle = onFanToggle,
                    onSofa = onSofa
                )
            }
        }
    }
}

@Composable
private fun RoomTab(
    label: String,
    value: String,
    activeMode: String,
    onModeChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val selected = activeMode == value
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) LivingGold else LivingPanel)
            .border(1.dp, if (selected) LivingGold else Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
            .clickable { onModeChange(value) }
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (selected) Color(0xFF101820) else Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
    }
}

@Composable
private fun ConversationRoom(
    isListening: Boolean,
    action: String,
    lampOn: Boolean,
    tvOn: Boolean,
    fanOn: Boolean,
    onVoiceInput: () -> Unit,
    onSit: () -> Unit,
    onStand: () -> Unit,
    onWave: () -> Unit,
    onDance: () -> Unit,
    onTvToggle: () -> Unit,
    onLightToggle: () -> Unit,
    onFanToggle: () -> Unit,
    onSofa: () -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        IsaacLivingRoomImage()
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x220A1A2A), Color.Transparent, Color(0x9903070D)))))
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
        Text("YOUR PERSONAL CONVERSATION SPACE", color = LivingGold, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.height(8.dp))
        AvatarPresence(isListening = isListening, subtitle = if (isListening) "Listening carefully…" else "Here with you · Ready to talk", action = action)
        Spacer(Modifier.height(8.dp))
        Text("“Good to see you, Boss. Take your time. I'm listening.”", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        Text("Speak naturally. You can interrupt, ask questions, learn, laugh or simply talk.", color = Color.LightGray, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
        Text("Try saying: “Help me practise English”, “Teach me step by step”, or “Let’s plan something together.”", color = LivingBlue, fontSize = 9.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 14.dp, vertical = 3.dp))
        Button(
            onClick = onVoiceInput,
            colors = ButtonDefaults.buttonColors(containerColor = if (isListening) Color(0xFFB43C54) else LivingGold, contentColor = Color(0xFF101820)),
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth(0.72f).height(52.dp)
        ) {
            Text(if (isListening) "●  LISTENING — SPEAK NOW" else "🎙  TALK TO SECOND SELF", fontSize = 12.sp, fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.height(14.dp))
        SectionLabel("HUMAN-LIKE ACTIONS")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RoomActionButton("SIT", onSit, Modifier.weight(1f))
            RoomActionButton("STAND", onStand, Modifier.weight(1f))
            RoomActionButton("WAVE", onWave, Modifier.weight(1f))
            RoomActionButton("DANCE", onDance, Modifier.weight(1f))
        }
        Text("Current avatar action: $action", color = LivingBlue, fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(12.dp))
        SectionLabel("ROOM OBJECTS")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ObjectTile(if (tvOn) "📺" else "📺", if (tvOn) "TV ON" else "TV OFF", onTvToggle, Modifier.weight(1f))
            ObjectTile("💡", if (lampOn) "LIGHT ON" else "LIGHT OFF", onLightToggle, Modifier.weight(1f))
            ObjectTile("🌀", if (fanOn) "FAN ON" else "FAN OFF", onFanToggle, Modifier.weight(1f))
            ObjectTile("🛋️", "SOFA", onSofa, Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Text("More room objects can be connected to real actions as their controls are implemented.", color = Color.Gray, fontSize = 9.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ResearchRoom(
    isListening: Boolean,
    researchTranscript: String,
    researchQuery: String,
    onResearchVoiceInput: () -> Unit,
    onVoiceInput: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("RESEARCH & DISCOVERY STUDIO", color = LivingGold, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.height(10.dp))
        AvatarPresence(isListening = isListening, subtitle = "Your research partner")
        Spacer(Modifier.height(10.dp))
        Card(
            modifier = Modifier.fillMaxWidth().heightIn(min = 190.dp),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF0B1A2B)),
            border = androidx.compose.foundation.BorderStroke(1.dp, LivingBlue.copy(alpha = 0.55f))
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("RESEARCH DISPLAY", color = LivingBlue, fontSize = 11.sp, fontWeight = FontWeight.Black)
                    Text("● READY", color = Color(0xFF77E0B2), fontSize = 9.sp)
                }
                Spacer(Modifier.height(12.dp))
                if (researchQuery.isBlank()) {
                    Text("Your topic will appear here", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Speak a research topic and its web results will appear on this large display.", color = Color.LightGray, fontSize = 11.sp, lineHeight = 17.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ResearchChip("WEB SOURCES")
                        ResearchChip("IMAGES")
                        ResearchChip("EXPLANATIONS")
                    }
                } else {
                    Text(researchQuery, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(270.dp),
                        factory = { viewContext ->
                            WebView(viewContext).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.loadWithOverviewMode = true
                                settings.useWideViewPort = true
                                webViewClient = WebViewClient()
                                val searchUrl = "https://www.google.com/search?q=" + Uri.encode(researchQuery)
                                tag = searchUrl
                                loadUrl(searchUrl)
                            }
                        },
                        update = { webView ->
                            val searchUrl = "https://www.google.com/search?q=" + Uri.encode(researchQuery)
                            if (webView.tag != searchUrl) {
                                webView.tag = searchUrl
                                webView.loadUrl(searchUrl)
                            }
                        }
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = onResearchVoiceInput, modifier = Modifier.fillMaxWidth().height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = Color(0xFF101820)), shape = RoundedCornerShape(14.dp)) {
            Text(if (isListening) "LISTENING TO YOUR RESEARCH TOPIC…" else "🎙  START VOICE RESEARCH", fontWeight = FontWeight.Black, fontSize = 12.sp)
        }
        if (researchTranscript.isNotBlank()) {
            Text("LIVE VOICE CAPTION  ·  $researchTranscript", color = LivingBlue, fontSize = 10.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp))
        }
        RoomActionButton("ASK A FOLLOW-UP QUESTION", onVoiceInput, Modifier.fillMaxWidth())
        Text("You speak first; the small transcript is only a support, never a requirement to type.", color = Color.Gray, fontSize = 10.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun EditingRoom(
    selectedMediaName: String,
    selectedMediaUri: Uri?,
    selectedMediaType: String,
    onCamera: () -> Unit,
    onRecordVideo: () -> Unit,
    onChooseMedia: () -> Unit,
    onVoiceInput: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("CREATIVE EDITING STUDIO", color = LivingGold, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.height(10.dp))
        AvatarPresence(isListening = false, subtitle = "Your photo & video assistant")
        Spacer(Modifier.height(10.dp))
        Card(
            modifier = Modifier.fillMaxWidth().heightIn(min = 170.dp),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF101D2C)),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB68AFF).copy(alpha = 0.55f))
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("MEDIA PREVIEW", color = Color(0xFFD0B0FF), fontSize = 11.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(15.dp))
                if (selectedMediaUri != null && selectedMediaType.startsWith("image/")) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(190.dp),
                        factory = { viewContext -> ImageView(viewContext).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                        update = { imageView ->
                            if (imageView.tag != selectedMediaUri.toString()) {
                                imageView.tag = selectedMediaUri.toString()
                                imageView.setImageURI(selectedMediaUri)
                            }
                        }
                    )
                } else if (selectedMediaUri != null && selectedMediaType.startsWith("video/")) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(190.dp),
                        factory = { viewContext ->
                            VideoView(viewContext).apply {
                                setMediaController(MediaController(viewContext))
                                setVideoURI(selectedMediaUri)
                            }
                        },
                        update = { videoView ->
                            if (videoView.tag != selectedMediaUri.toString()) {
                                videoView.tag = selectedMediaUri.toString()
                                videoView.setVideoURI(selectedMediaUri)
                            }
                        }
                    )
                } else {
                    Text(if (selectedMediaName.isBlank()) "▣" else "📄", color = Color.White, fontSize = 38.sp)
                    Text(if (selectedMediaName.isBlank()) "No photo or video selected" else selectedMediaName, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text("Selected file is ready for the next editing step.", color = Color.LightGray, fontSize = 10.sp, textAlign = TextAlign.Center)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RoomActionButton("📷 PHOTO", onCamera, Modifier.weight(1f))
            RoomActionButton("● VIDEO", onRecordVideo, Modifier.weight(1f))
            RoomActionButton("▣ FILES", onChooseMedia, Modifier.weight(1f))
        }
        RoomActionButton("🎙  GIVE AN EDITING COMMAND", onVoiceInput, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        SectionLabel("EDITING WORKBENCH")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ResearchChip("TRIM")
            ResearchChip("CROP")
            ResearchChip("LIGHT")
            ResearchChip("BACKGROUND")
        }
        Text("Editing controls are planned as non-destructive steps: preview first, preserve the original, then export only when you approve.", color = Color.Gray, fontSize = 10.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
fun IsaacLivingRoomMiniPreview() {
    Box(
        modifier = Modifier.fillMaxSize().background(LivingBackground),
        contentAlignment = Alignment.Center
    ) {
        AvatarPresence(isListening = false, subtitle = "Tap to open your Living Room")
    }
}

@Composable
private fun AvatarPresence(
    isListening: Boolean,
    subtitle: String,
    action: String = "STANDING"
) {
    val transition = rememberInfiniteTransition(label = "avatar_presence")
    val breathe by transition.animateFloat(
        initialValue = 0.985f,
        targetValue = 1.015f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "avatar_breathing"
    )
    val glow by transition.animateFloat(
        initialValue = 0.18f,
        targetValue = 0.48f,
        animationSpec = infiniteRepeatable(animation = tween(1400), repeatMode = RepeatMode.Reverse),
        label = "avatar_glow"
    )
    val danceMotion by transition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(420), repeatMode = RepeatMode.Reverse),
        label = "avatar_dance_motion"
    )
    val waveMotion by transition.animateFloat(
        initialValue = -0.18f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(animation = tween(520), repeatMode = RepeatMode.Reverse),
        label = "avatar_wave_motion"
    )
    val pose = action.uppercase()
    val isSitting = pose.contains("SIT")
    val isDancing = pose.contains("DANCE")
    val isWaving = pose.contains("WAVE")
    val motion = if (isDancing) danceMotion else 0f
    val wave = if (isWaving) waveMotion else 0f

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(210.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(width = 190.dp, height = 154.dp)
        ) {
            Box(
                Modifier.size(142.dp).scale(breathe).clip(CircleShape)
                    .background(LivingBlue.copy(alpha = glow * 0.18f))
            )
            Canvas(Modifier.fillMaxSize()) {
                val sx = size.width / 190f
                val sy = size.height / 154f
                fun p(x: Float, y: Float) = Offset(x * sx, y * sy)
                fun limb(fromX: Float, fromY: Float, toX: Float, toY: Float, color: Color, width: Float) {
                    drawLine(
                        color = color,
                        start = p(fromX, fromY),
                        end = p(toX, toY),
                        strokeWidth = width * sx,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                }
                val skin = Color(0xFF98583F)
                val shirt = Color(0xFF183B5C)
                val trousers = Color(0xFF172536)
                val shoe = Color(0xFFF1F4F7)
                val sway = motion * 4f
                val shoulderY = if (isSitting) 78f else 72f
                val hipY = if (isSitting) 112f else 111f
                val headX = 95f + sway
                val headY = if (isSitting) 35f else 31f

                // Legs are drawn behind the torso and visibly fold in the seated pose.
                if (isSitting) {
                    limb(83f + sway, hipY, 57f + sway, 132f, trousers, 13f)
                    limb(107f + sway, hipY, 132f + sway, 132f, trousers, 13f)
                    limb(57f + sway, 132f, 82f + sway, 135f, shoe, 8f)
                    limb(132f + sway, 132f, 151f + sway, 135f, shoe, 8f)
                } else {
                    limb(86f + sway, hipY, 82f + sway, 140f + motion * 2f, trousers, 13f)
                    limb(104f + sway, hipY, 108f + sway, 140f - motion * 2f, trousers, 13f)
                    limb(82f + sway, 140f + motion * 2f, 72f + sway, 143f, shoe, 8f)
                    limb(108f + sway, 140f - motion * 2f, 120f + sway, 143f, shoe, 8f)
                }

                // Arms animate independently; WAVE raises one arm and moves its hand.
                limb(78f + sway, shoulderY, 61f + sway, if (isWaving) 40f - wave * 16f else 99f, shirt, 14f)
                limb(112f + sway, shoulderY, 130f + sway, if (isDancing) 48f + motion * 8f else 99f, shirt, 14f)
                limb(61f + sway, if (isWaving) 40f - wave * 16f else 99f, 56f + sway, if (isWaving) 24f - wave * 19f else 109f, skin, 9f)
                limb(130f + sway, if (isDancing) 48f + motion * 8f else 99f, 137f + sway, if (isDancing) 60f - motion * 12f else 109f, skin, 9f)

                drawRoundRect(
                    color = shirt,
                    topLeft = p(73f + sway, shoulderY - 4f),
                    size = androidx.compose.ui.geometry.Size(44f * sx, 45f * sy),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(13f * sx, 13f * sy)
                )
                drawRoundRect(
                    color = skin,
                    topLeft = p(headX - 15f, headY - 16f),
                    size = androidx.compose.ui.geometry.Size(30f * sx, 34f * sy),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f * sx, 10f * sy)
                )
            }
            Box(
                modifier = Modifier.offset(y = (-49).dp).size(43.dp, 49.dp),
                contentAlignment = Alignment.Center
            ) {
                PixelVoxelAvatarFace()
            }
        }
        Text(
            if (isListening) "● LISTENING" else if (isDancing) "● MOVING" else "● PRESENT",
            color = if (isListening) Color(0xFFFF7D8D) else Color(0xFF8BE3BD),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold
        )
        Text(subtitle, color = Color.LightGray, fontSize = 9.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun PixelVoxelAvatarFace() {
    // The face is deliberately isolated from the body so a portrait/face asset can be
    // replaced later without changing the pose renderer or its movement controls.
    val pixels = listOf(
        ".....HHH.....",
        "....HHHHH....",
        "...HHHHHHH...",
        "..HHHHHHHHH..",
        "..HSSSSSSSH..",
        ".HSSSSSSSSSH.",
        ".HSESSSSSESH.",
        ".HSSSSSSSSSH.",
        "..HSSMMSSSH..",
        "...HSSSSSH...",
        "....SSSSS....",
        "....BBBBB....",
        "...BBBBBBB...",
        "..BBBBBBBBB..",
        "..BB.....BB.."
    )
    val colors = mapOf(
        'H' to Color(0xFF17131A),
        'S' to Color(0xFF9B573C),
        'E' to Color(0xFF171019),
        'M' to Color(0xFF54252A),
        'B' to Color(0xFF183A5A)
    )
    Canvas(Modifier.size(width = 43.dp, height = 49.dp)) {
        val cell = minOf(size.width / 13f, size.height / 15f)
        pixels.forEachIndexed { row, line ->
            val left = (size.width - line.length * cell) / 2f
            line.forEachIndexed { column, pixel ->
                val color = colors[pixel]
                if (color != null) {
                    drawRect(
                        color = color,
                        topLeft = Offset(left + column * cell, row * cell),
                        size = androidx.compose.ui.geometry.Size(cell - 0.35f, cell - 0.35f)
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, color = LivingGold, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 7.dp))
}

@Composable
private fun ResearchChip(text: String) {
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFF20364D)).padding(horizontal = 8.dp, vertical = 7.dp)) {
        Text(text, color = Color(0xFFBBDCF5), fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ObjectTile(icon: String, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(LivingPanel).clickable(onClick = onClick).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(icon, fontSize = 20.sp)
        Text(label, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RoomActionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 42.dp),
        shape = RoundedCornerShape(11.dp),
        colors = ButtonDefaults.buttonColors(containerColor = LivingPanel, contentColor = Color.White),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp)
    ) {
        Text(label, fontSize = 9.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}
