package com.mutebi.isaacai

import android.content.Context
import android.content.ComponentName
import android.provider.Settings
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private val BridgeGold = Color(0xFFFFD700)
private val BridgeDark = Color(0xFF111111)
private data class BridgeSession(val token: String, val expiresAt: Long)

private object IsaacDiagnosticBridge {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(35, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun start(baseUrl: String, pairingCode: String): BridgeSession = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(baseUrl.trimEnd('/') + "/v1/session/start")
            .header("X-ISAAC-Pairing", pairingCode)
            .post(JSONObject().put("client", "ISAAC Android").toString().toRequestBody(jsonType)).build()
        val response = client.newCall(request).execute()
        response.use {
            val payload = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw IllegalStateException("Bridge connection failed (${it.code}). ${payload.take(240)}")
            val data = JSONObject(payload)
            BridgeSession(data.getString("session_token"), data.getLong("expires_at"))
        }
    }

    suspend fun diagnose(baseUrl: String, session: BridgeSession, report: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(baseUrl.trimEnd('/') + "/v1/diagnose")
            .header("Authorization", "Bearer ${session.token}")
            .post(JSONObject().put("diagnostic_report", report).toString().toRequestBody(jsonType)).build()
        val response = client.newCall(request).execute()
        response.use {
            val payload = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw IllegalStateException("Diagnosis request failed (${it.code}). ${payload.take(240)}")
            JSONObject(payload).optString("advice").ifBlank { "The AI service returned an empty diagnosis." }
        }
    }

    suspend fun end(baseUrl: String, session: BridgeSession) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(baseUrl.trimEnd('/') + "/v1/session/end")
            .header("Authorization", "Bearer ${session.token}")
            .post("{}".toRequestBody(jsonType)).build()
        runCatching { client.newCall(request).execute().close() }
    }
}

/** Sends only an explicit, limited diagnostic report. This version does not capture screens or execute actions. */
@Composable
fun LiveDiagnosticBridgeDialog(context: Context, onDismiss: () -> Unit) {
    val prefs = remember { context.getSharedPreferences("isaac_live_diagnostic_bridge", Context.MODE_PRIVATE) }
    var endpoint by remember { mutableStateOf(prefs.getString("endpoint", "") ?: "") }
    var pairingCode by remember { mutableStateOf("") }
    var session by remember { mutableStateOf<BridgeSession?>(null) }
    var remaining by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Not connected") }
    var diagnosis by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(false) }
    val accessibilityEnabled = remember { isIsaacBridgeAccessibilityEnabled(context) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(session) {
        val active = session ?: return@LaunchedEffect
        while (session?.token == active.token) {
            remaining = (((active.expiresAt - System.currentTimeMillis()) / 1000L).toInt()).coerceAtLeast(0)
            if (remaining <= 0) {
                session = null
                status = "Session expired. Sharing has stopped."
                break
            }
            kotlinx.coroutines.delay(1000L)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BridgeDark,
        title = { Text("CHATGPT LIVE DIAGNOSTICS", color = BridgeGold, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                Text("A temporary five-minute diagnostic link. This uses an OpenAI API connection through your own secured bridge, not your ChatGPT app login.", color = Color.White, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value = endpoint, onValueChange = {
                    endpoint = it.trim()
                    prefs.edit().putString("endpoint", endpoint).apply()
                }, label = { Text("Secure bridge URL (https://...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = pairingCode, onValueChange = {
                    pairingCode = it
                }, label = { Text("Private pairing code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = consent, onCheckedChange = { consent = it }, colors = CheckboxDefaults.colors(checkedColor = BridgeGold))
                    Text("I agree to send the diagnostic report described below.", color = Color.White, fontSize = 11.sp)
                }
                Text("Shared: app name, Android version, accessibility status and connection errors. Not shared: screenshots, passwords, messages or other app contents.", color = Color.LightGray, fontSize = 10.sp)
                Spacer(Modifier.height(10.dp))
                Text("ACCESSIBILITY: ${if (accessibilityEnabled) "ENABLED" else "DISABLED"}", color = if (accessibilityEnabled) Color(0xFF65D98A) else Color(0xFFFFB45C), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text("STATUS: $status", color = Color.White, fontSize = 11.sp)
                if (session != null) Text("TIME REMAINING: ${remaining / 60}:${(remaining % 60).toString().padStart(2, '0')}", color = BridgeGold, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                if (diagnosis.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text("AI DIAGNOSIS", color = BridgeGold, fontWeight = FontWeight.Bold)
                    Text(diagnosis, color = Color.White, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Column {
                if (session == null) {
                    Button(enabled = !busy && consent && endpoint.startsWith("https://") && pairingCode.length >= 8, onClick = {
                        busy = true
                        status = "Connecting securely…"
                        scope.launch {
                            try {
                                session = IsaacDiagnosticBridge.start(endpoint, pairingCode)
                                status = "Connected. Five-minute session active."
                                diagnosis = ""
                            } catch (error: Exception) {
                                status = error.message ?: "Could not connect."
                            } finally { busy = false }
                        }
                    }, colors = ButtonDefaults.buttonColors(containerColor = BridgeGold, contentColor = Color.Black)) {
                        Text(if (busy) "CONNECTING…" else "CONNECT FOR 5 MINUTES")
                    }
                } else {
                    Button(enabled = !busy, onClick = {
                        val active = session ?: return@Button
                        busy = true
                        val report = """
                            ISAAC LIVE DIAGNOSTIC REPORT
                            App: MUTEBI ISAAC AI
                            Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})
                            Accessibility service enabled: $accessibilityEnabled
                            User report: User initiated a connection test and requests diagnosis of app readiness and accessibility status.
                            Safety boundary: No screenshot, password, message content or phone action is included. Diagnose only.
                        """.trimIndent()
                        scope.launch {
                            try {
                                diagnosis = IsaacDiagnosticBridge.diagnose(endpoint, active, report)
                                status = "Report analysed successfully."
                            } catch (error: Exception) {
                                status = error.message ?: "Diagnosis failed."
                            } finally { busy = false }
                        }
                    }, colors = ButtonDefaults.buttonColors(containerColor = BridgeGold, contentColor = Color.Black)) {
                        Text(if (busy) "ANALYSING…" else "SEND DIAGNOSTIC REPORT")
                    }
                    TextButton(onClick = {
                        val active = session
                        session = null
                        status = "Disconnected by user."
                        if (active != null) scope.launch { IsaacDiagnosticBridge.end(endpoint, active) }
                    }) { Text("DISCONNECT NOW", color = Color(0xFFFF8A80)) }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CLOSE", color = Color.LightGray) } }
    )
}

private fun isIsaacBridgeAccessibilityEnabled(context: Context): Boolean {
    return try {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val expected = ComponentName(context, IsaacAccessibilityService::class.java)
        enabled.split(':').mapNotNull { ComponentName.unflattenFromString(it.trim()) }.any { it == expected }
    } catch (_: Exception) { false }
}
