package com.mutebi.isaacai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val ConnectionCyan = Color(0xFF24C8FF)
private val ConnectionGold = Color(0xFFFFD33D)
private val ConnectionRed = Color(0xFFFF263C)
private val ConnectionGreen = Color(0xFF16F36B)
private val ConnectionMuted = Color(0xFFB7C9DF)

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun IsaacTradingConnectionPanel(
    timeframe: String = "M15",
    onReadOnlyVerified: (String, List<BrokerCandle>) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val vault = remember(context) { IsaacDiagnosticTokenVault(context) }
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(vault.read().orEmpty()) }
    var status by remember { mutableStateOf("Diagnostic connection has not been tested.") }
    var report by remember { mutableStateOf("No account diagnostic has been run.") }
    var healthVerified by remember { mutableStateOf(false) }
    var demoVerified by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Keep the established settings section title for existing navigation and UI tests.
        Text("CONNECTION & SECURITY", color = ConnectionGold, fontSize = 12.sp)
        Text("ISAAC EXNESS DIAGNOSTIC · READ ONLY", color = ConnectionCyan, fontSize = 12.sp)
        Text(
            "This separate app connects only to the new diagnostic Worker. It cannot place, edit, or close trades. Exness API credentials stay in Cloudflare.",
            color = ConnectionMuted, fontSize = 9.sp
        )
        Text("Diagnostic Worker", color = ConnectionGold, fontSize = 9.sp)
        Text(IsaacDiagnosticWorkerClient.DEFAULT_BASE_URL, color = ConnectionMuted, fontSize = 8.sp)
        Text("Cloudflare token secret: ISAAC_DIAGNOSTIC_TOKEN", color = ConnectionGold, fontSize = 9.sp)
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Diagnostic bearer token") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(enabled = !busy, onClick = {
                try {
                    token = vault.generateAndSaveToken()
                    status = "New diagnostic token generated and encrypted on this phone. Update the Cloudflare secret to match."
                    demoVerified = false
                } catch (_: Exception) {
                    status = "Secure token generation failed on this device."
                }
            }) { Text("GENERATE TOKEN", fontSize = 9.sp) }
            Button(enabled = !busy && IsaacDiagnosticTokenVault.isValidToken(token), onClick = {
                try {
                    vault.save(token)
                    status = "Diagnostic token saved securely on this phone."
                } catch (_: Exception) {
                    status = "Token invalid or secure storage unavailable."
                }
            }) { Text("SAVE TOKEN", fontSize = 9.sp) }
        }
        Button(
            enabled = !busy && IsaacDiagnosticTokenVault.isValidToken(token),
            onClick = {
                clipboard.setText(AnnotatedString(token))
                status = "Token copied. Paste it only into the Cloudflare secret ISAAC_DIAGNOSTIC_TOKEN."
            }
        ) { Text("COPY TOKEN FOR CLOUDFLARE", fontSize = 9.sp) }

        Button(enabled = !busy, onClick = {
            scope.launch {
                busy = true
                healthVerified = false
                status = "Checking the diagnostic Worker…"
                try {
                    val health = IsaacDiagnosticWorkerClient().checkHealth()
                    healthVerified = health.identityVerified
                    status = health.message
                } catch (error: Exception) {
                    status = error.message?.take(160) ?: "Worker health check failed."
                } finally {
                    busy = false
                }
            }
        }) { Text(if (busy) "CHECKING…" else "CHECK WORKER", fontSize = 9.sp) }

        Button(
            enabled = !busy && healthVerified && IsaacDiagnosticTokenVault.isValidToken(token),
            onClick = {
                scope.launch {
                    busy = true
                    demoVerified = false
                    status = "Running signed, read-only DEMO diagnostics…"
                    try {
                        vault.save(token)
                        val result = IsaacDiagnosticWorkerClient(bearerToken = vault.read()).diagnose()
                        demoVerified = IsaacDiagnosticWorkerClient.isVerifiedDemoReport(result)
                        report = result.toString(2)
                        status = if (demoVerified) {
                            "ALL CHECKS PASSED · DEMO account confirmed · no trading actions available."
                        } else {
                            "Diagnostic completed, but DEMO verification did not pass. Treat the account as NOT VERIFIED."
                        }
                    } catch (error: Exception) {
                        status = error.message?.take(180) ?: "Read-only diagnostic failed."
                    } finally {
                        busy = false
                    }
                }
            }
        ) { Text("RUN READ-ONLY DEMO DIAGNOSTIC", fontSize = 9.sp) }

        Text("Worker status: $status", color = ConnectionMuted, fontSize = 9.sp)
        Text(
            if (healthVerified) "WORKER IDENTITY VERIFIED" else "WORKER NOT VERIFIED",
            color = if (healthVerified) ConnectionGreen else ConnectionGold, fontSize = 9.sp
        )
        Text(
            if (demoVerified) "DEMO ACCOUNT VERIFIED · READ ONLY" else "DEMO ACCOUNT NOT VERIFIED",
            color = if (demoVerified) ConnectionGreen else ConnectionRed, fontSize = 9.sp
        )
        Text("DIAGNOSTIC REPORT", color = ConnectionGold, fontSize = 10.sp)
        Text(report, color = ConnectionMuted, fontSize = 8.sp)
        Text("ORDER EXECUTION: DISABLED", color = ConnectionRed, fontSize = 10.sp)
        Text("No order, position, market-data, or account-modification endpoint is called by this app.", color = ConnectionMuted, fontSize = 8.sp)
    }
}
