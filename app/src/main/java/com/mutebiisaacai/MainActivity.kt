package com.mutebi.isaacai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Gold = Color(0xFFFFD700)
private val Black = Color(0xFF050505)
private val DarkBox = Color(0xFF111111)

data class Msg(val text: String, val isMe: Boolean)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { IsaacApp() } }
    }
}

@Composable
fun IsaacApp() {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    var workspace by remember { mutableStateOf("HOME") }
    var messages by remember { mutableStateOf(listOf(Msg("Welcome Mutebi! I am connected now. Try me!", false))) }

    // ===== REAL FUNCTIONS - EACH BUTTON HAS ITS OWN! =====
    fun openRealSettings() {
        workspace = "SETTINGS"
        messages = messages + Msg("Opening REAL phone Settings...", false)
        try { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } catch(e: Exception) {}
    }
    fun openRealCamera() {
        workspace = "CAMERA"
        messages = messages + Msg("Opening REAL Camera...", false)
        try { context.startActivity(Intent(MediaStore.ACTION_IMAGE_CAPTURE)) } catch(e: Exception) {}
    }
    fun openRealSearch(query: String) {
        workspace = "SEARCH"
        messages = messages + Msg("Opening REAL Search for: $query", false)
        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query)))) } catch(e: Exception) {}
    }
    fun openWhatsApp() {
        workspace = "WHATSAPP"
        messages = messages + Msg("Opening WhatsApp...", false)
        try { context.startActivity(context.packageManager.getLaunchIntentForPackage("com.whatsapp")) } catch(e: Exception) { messages = messages + Msg("WhatsApp not found", false) }
    }
    fun openMarketing() {
        workspace = "MARKETING"
        messages = messages + Msg("MARKETING workspace OPENED. What business?", false)
    }
    fun openTrading() {
        workspace = "TRADING"
        messages = messages + Msg("TRADING workspace OPENED. Opening charts...", false)
        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.tradingview.com"))) } catch(e: Exception) {}
    }

    fun sendCommand(cmd: String) {
        if (cmd.isBlank()) return
        messages = messages + Msg(cmd, true)
        val lower = cmd.lowercase()
        when {
            lower.contains("setting") -> openRealSettings()
            lower.contains("camera") -> openRealCamera()
            lower.contains("whatsapp") -> openWhatsApp()
            lower.contains("market") -> openMarketing()
            lower.contains("trad") -> openTrading()
            lower.contains("search") || lower.contains("google") -> openRealSearch(cmd)
            lower.contains("hi") || lower.contains("hello") -> messages = messages + Msg("Hello! Tap a button or type: settings, camera, whatsapp, marketing, trading, search", false)
            else -> { workspace = "CHAT"; messages = messages + Msg("Working in workspace on: $cmd", false) }
        }
        input = ""
    }

    Column(Modifier.fillMaxSize().background(Black).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(10.dp))
        Text("🎙", fontSize = 38.sp)
        Text("Welcome", color = Gold, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text("Your AI Assistant is Ready - CONNECTED", color = Gold, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))

        // WORKSPACE - NOW CONNECTED!
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(15.dp)).border(1.dp, Gold, RoundedCornerShape(15.dp)).background(DarkBox).padding(12.dp)) {
            Column {
                Text("WORKSPACE: $workspace", color = Gold, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                when (workspace) {
                    "MARKETING" -> Text("📢 MARKETING\n\nTap below to create post\nType: 'create marketing post'", color = Gold, fontSize = 14.sp)
                    "TRADING" -> Text("📈 TRADING\n\nOpening TradingView...\nType: 'check BTC price'", color = Gold, fontSize = 14.sp)
                    "SEARCH" -> Text("🔍 SEARCH\n\nI opened Google for you!\nType: 'search business in Kampala'", color = Gold, fontSize = 14.sp)
                    "SETTINGS" -> Text("⚙️ SETTINGS\n\nI opened REAL Phone Settings!\nGo back to ISAAC to continue.", color = Gold, fontSize = 14.sp)
                    "CAMERA" -> Text("📷 CAMERA\n\nI opened REAL Camera!", color = Gold, fontSize = 14.sp)
                    "WHATSAPP" -> Text("💬 WHATSAPP\n\nI opened WhatsApp!", color = Gold, fontSize = 14.sp)
                    else -> LazyColumn { items(messages) { m -> Text(if (m.isMe) "YOU: ${m.text}" else "ISAAC: ${m.text}", color = if (m.isMe) Color.White else Gold, fontSize = 13.sp, modifier = Modifier.padding(vertical = 3.dp)) } }
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        // TOOL BUTTONS - EACH CONNECTED TO REAL FUNCTION!
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            ToolBtn("⚙️", { openRealSettings() })
            ToolBtn("📷", { openRealCamera() })
            ToolBtn("🔍", { openRealSearch(input.ifBlank { "ISAAC AI" }) })
            ToolBtn("💬", { openWhatsApp() })
            ToolBtn("📢", { openMarketing() })
            ToolBtn("📈", { openTrading() })
        }
        Spacer(Modifier.height(10.dp))

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextField(value = input, onValueChange = { input = it }, placeholder = { Text("Type here... settings, camera, whatsapp...", color = Color.LightGray, fontSize = 13.sp) }, modifier = Modifier.weight(1f).clip(RoundedCornerShape(30.dp)).border(1.dp, Gold, RoundedCornerShape(30.dp)), colors = TextFieldDefaults.colors(focusedContainerColor = Black, unfocusedContainerColor = Black, focusedTextColor = Color.White, unfocusedTextColor = Color.White), singleLine = true)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(50.dp).clip(CircleShape).background(Gold).clickable { sendCommand(input) }, contentAlignment = Alignment.Center) { Text("➤", color = Black, fontSize = 22.sp) }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
            Text("Home", color = Gold, modifier = Modifier.clickable { workspace = "HOME" })
            Text("Chat", color = Gold, modifier = Modifier.clickable { workspace = "CHAT" })
            Text("History", color = Gold, modifier = Modifier.clickable { workspace = "HISTORY" })
            Text("Settings", color = Gold, modifier = Modifier.clickable { openRealSettings() })
        }
    }
}

@Composable
fun ToolBtn(icon: String, onClick: () -> Unit) {
    Box(Modifier.size(42.dp).clip(CircleShape).border(1.dp, Gold, CircleShape).clickable { onClick() }, contentAlignment = Alignment.Center) { Text(icon, fontSize = 16.sp) }
}
