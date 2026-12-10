package com.mutebi.isaacai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun IsaacProfessionalSettingsScreen(
    speechRate: Float,
    onSpeechRateChange: (Float) -> Unit,
    inputLanguage: String,
    onInputLanguageChange: (String) -> Unit,
    responseLanguage: String,
    onResponseLanguageChange: (String) -> Unit,
    accentColorName: String,
    onAccentColorChange: (String) -> Unit,
    borderWidth: Float,
    onBorderWidthChange: (Float) -> Unit,
    cornerRadius: Float,
    onCornerRadiusChange: (Float) -> Unit,
    onDisplaySettingChanged: (String, Boolean) -> Unit,
    onBack: () -> Unit,
    onWorkingSpaceSettings: () -> Unit,
    onMakeHome: () -> Unit,
    onClearHistory: () -> Unit,
    onOpenMetaTrader: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onTestEyes: () -> Unit,
    onTestScroll: () -> Unit
) {
    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.74f),
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFF111111),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFD700))
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("ISAAC-AI SETTINGS", color = Color(0xFFFFD700), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text("Essential controls only", color = Color.LightGray, fontSize = 11.sp)
                    }
                    Button(
                        onClick = onBack,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))
                    ) { Text("CLOSE") }
                }
                HorizontalDivider(color = Color(0xFF66551F), modifier = Modifier.padding(vertical = 9.dp))

                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text("VOICE & LANGUAGE", color = Color(0xFFFFD700), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("Speech speed · ${"%.2f".format(speechRate)}", color = Color.White, fontSize = 12.sp)
                    Slider(value = speechRate, onValueChange = onSpeechRateChange, valueRange = 0.55f..1.0f)
                    Text("Voice input language", color = Color.LightGray, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("Auto", "English", "Luganda").forEach { choice ->
                            FilterChip(selected = inputLanguage == choice, onClick = { onInputLanguageChange(choice) }, label = { Text(choice) })
                        }
                    }
                    Text("Response language", color = Color.LightGray, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("Automatic", "English", "Luganda", "Bilingual").forEach { choice ->
                            FilterChip(selected = responseLanguage == choice, onClick = { onResponseLanguageChange(choice) }, label = { Text(choice) })
                        }
                    }
                    Text("Language availability depends on the speech service and voices installed on this phone.", color = Color.LightGray, fontSize = 10.sp)
                    HorizontalDivider(color = Color(0xFF332A13), modifier = Modifier.padding(vertical = 4.dp))
                    Text("QUICK ACCESS", color = Color(0xFFFFD700), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Button(onClick = onMakeHome, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("HOME APP", fontSize = 10.sp) }
                        Button(onClick = onOpenMetaTrader, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("MT5", fontSize = 10.sp) }
                    }
                    Button(onClick = onOpenAccessibility, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("EYES + HANDS ACCESSIBILITY") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Button(onClick = onTestEyes, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("TEST EYES", fontSize = 10.sp) }
                        Button(onClick = onTestScroll, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) { Text("TEST SCROLL", fontSize = 10.sp) }
                    }
                    Text("Working Space and Trading Display settings remain in their existing locations.", color = Color.LightGray, fontSize = 10.sp)
                }
            }
        }
    }
}
