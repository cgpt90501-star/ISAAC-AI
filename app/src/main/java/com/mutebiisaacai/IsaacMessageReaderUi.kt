package com.mutebi.isaacai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val MessageGold = Color(0xFFFFD700)
private val MessageBlack = Color(0xFF080808)
private val MessagePanel = Color(0xFF171717)

@Composable
fun IsaacMessageReaderScreen(
    messages: List<IsaacIncomingMessage>,
    hasNotificationAccess: Boolean,
    enabled: Boolean,
    announcementsEnabled: Boolean,
    autoAcknowledgeEnabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onAnnouncementsChange: (Boolean) -> Unit,
    onAutoAcknowledgeChange: (Boolean) -> Unit,
    onOpenAccessSettings: () -> Unit,
    onRead: (IsaacIncomingMessage) -> Unit,
    onExplain: (IsaacIncomingMessage) -> Unit,
    onReply: (IsaacIncomingMessage) -> Unit,
    onPlay: (IsaacIncomingMessage) -> Unit,
    onSummarize: () -> Unit
) {
    val context = LocalContext.current
    var handsFreeEnabled by remember {
        mutableStateOf(context.getSharedPreferences("isaac_message_reader", Context.MODE_PRIVATE)
            .getBoolean("hands_free_enabled", false))
    }
    val microphonePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            context.getSharedPreferences("isaac_message_reader", Context.MODE_PRIVATE)
                .edit().putBoolean("hands_free_enabled", true).apply()
            handsFreeEnabled = true
            val serviceIntent = Intent(context, IsaacHandsFreeService::class.java).apply {
                action = IsaacHandsFreeService.ACTION_ENABLE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(serviceIntent)
            else context.startService(serviceIntent)
        } else {
            handsFreeEnabled = false
        }
    }
    val unreadCount = messages.count { !it.isRead }
    Column(
        Modifier.fillMaxSize().background(MessageBlack).padding(10.dp)
    ) {
        Text("COMMUNICATION INTELLIGENCE", color = MessageGold, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text("SECOND SELF · MESSAGE READER", color = Color.LightGray, fontSize = 10.sp)
        Spacer(Modifier.height(10.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = MessagePanel),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    if (hasNotificationAccess) "● NOTIFICATION ACCESS CONNECTED" else "○ NOTIFICATION ACCESS REQUIRED",
                    color = if (hasNotificationAccess) Color(0xFF8BE0AE) else Color(0xFFFFC36A),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Second Self reads only information that other apps expose in Android notifications. Hidden previews and private in-app history remain unavailable.",
                    color = Color.LightGray,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 5.dp)
                )
                Button(
                    onClick = onOpenAccessSettings,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MessageGold, contentColor = MessageBlack)
                ) { Text(if (hasNotificationAccess) "MANAGE NOTIFICATION ACCESS" else "GRANT NOTIFICATION ACCESS") }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Message monitoring", color = Color.White, fontSize = 12.sp)
                Text("Collect available notification previews", color = Color.LightGray, fontSize = 9.sp)
            }
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Gentle voice announcements", color = Color.White, fontSize = 12.sp)
                Text("Announce the app, not the private message", color = Color.LightGray, fontSize = 9.sp)
            }
            Switch(checked = announcementsEnabled, onCheckedChange = onAnnouncementsChange, enabled = enabled)
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("One-minute polite auto-acknowledgement", color = Color.White, fontSize = 12.sp)
                Text(
                    "Optional. After one minute, sends only ISAAC’s fixed busy notice when a message appears to need a response and offers quick reply. Opening that app or reading/replying through ISAAC cancels it. Requires ISAAC accessibility and notification access.",
                    color = Color.LightGray,
                    fontSize = 9.sp
                )
            }
            Switch(
                checked = autoAcknowledgeEnabled,
                onCheckedChange = onAutoAcknowledgeChange,
                enabled = enabled
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Hands-Free Mode", color = Color.White, fontSize = 12.sp)
                Text(
                    "Keep ISAAC's Android foreground hands-free service active. Android speech recognition listens in short sessions and automatically restarts after each result, including after reading or replying, until you switch Hands-Free Mode off. The microphone privacy indicator appears while a session is active; continued use can consume battery and data.",
                    color = Color.LightGray, fontSize = 9.sp
                )
            }
            Switch(
                checked = handsFreeEnabled,
                onCheckedChange = { enabled ->
                    if (enabled) {
                        microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        handsFreeEnabled = false
                        context.getSharedPreferences("isaac_message_reader", Context.MODE_PRIVATE)
                            .edit().putBoolean("hands_free_enabled", false).apply()
                        context.stopService(Intent(context, IsaacHandsFreeService::class.java))
                    }
                },
                enabled = enabled
            )
        }
        Divider(color = Color(0xFF49412A), modifier = Modifier.padding(vertical = 6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("UNREAD: $unreadCount", color = MessageGold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Button(
                onClick = onSummarize,
                enabled = unreadCount > 0,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = MessageGold)
            ) { Text("SUMMARIZE", fontSize = 10.sp) }
        }
        Text(
            "Privacy: notification previews are kept in this app's private storage. When you request a summary, up to 20 unread previews are sent to your configured Groq AI provider.",
            color = Color.LightGray,
            fontSize = 9.sp,
            modifier = Modifier.padding(bottom = 5.dp)
        )
        if (messages.isEmpty()) {
            Text("No notifications have been collected yet.", color = Color.LightGray, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                items(messages, key = { it.id }) { message ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MessagePanel),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(message.sender.ifBlank { message.appName }, color = MessageGold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text(if (message.isRead) "READ" else message.priority, color = if (message.isRead) Color.Gray else Color(0xFF8BE0AE), fontSize = 9.sp)
                            }
                            Text(message.appName + " · " + SimpleDateFormat("dd MMM, h:mm a", Locale.getDefault()).format(Date(message.timestamp)), color = Color.LightGray, fontSize = 9.sp)
                            Text(message.text.ifBlank { "This notification does not include a readable text preview." }, color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(top = 5.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Button(onClick = { onRead(message) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = MessageGold)) { Text("READ", fontSize = 9.sp) }
                                Button(onClick = { onExplain(message) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF202B3C), contentColor = Color(0xFFB7C7DC))) { Text("EXPLAIN", fontSize = 9.sp) }
                                Button(onClick = { onReply(message) }, enabled = message.canReply, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF24352B), contentColor = Color(0xFF8BE0AE))) { Text("REPLY", fontSize = 9.sp) }
                                if (message.mediaUri.isNotBlank() && message.mediaMimeType.startsWith("video/", true)) {
                                    Button(onClick = { onPlay(message) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF202B3C), contentColor = Color(0xFFB7C7DC))) { Text("PLAY VIDEO", fontSize = 9.sp) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun IsaacMessageMediaScreen(
    mediaUri: String,
    onBack: () -> Unit,
    onPlaybackError: () -> Unit
) {
    var player by remember { mutableStateOf<VideoView?>(null) }
    DisposableEffect(mediaUri) {
        onDispose {
            try { player?.stopPlayback() } catch (_: Exception) { }
            player = null
        }
    }
    Column(Modifier.fillMaxSize().background(MessageBlack).padding(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("MESSAGE VIDEO", color = MessageGold, fontWeight = FontWeight.Bold)
            Button(onClick = onBack, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = MessageGold)) { Text("BACK") }
        }
        Spacer(Modifier.height(8.dp))
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                VideoView(context).apply {
                    tag = mediaUri
                    player = this
                    setMediaController(MediaController(context).also { it.setAnchorView(this) })
                    setOnErrorListener { _, _, _ ->
                        onPlaybackError()
                        true
                    }
                    try {
                        setVideoURI(Uri.parse(mediaUri))
                        start()
                    } catch (_: Exception) {
                        onPlaybackError()
                    }
                }
            },
            update = { view ->
                if (view.tag != mediaUri) {
                    view.tag = mediaUri
                    try {
                        view.setVideoURI(Uri.parse(mediaUri))
                        view.start()
                    } catch (_: Exception) {
                        onPlaybackError()
                    }
                }
            }
        )
    }
}
