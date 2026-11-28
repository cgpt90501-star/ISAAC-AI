
package com.mutebi.isaacai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Gold = Color(0xFFFFD700)
private val Black = Color(0xFF050505)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme {
                IsaacScreen()
            }
        }
    }
}

@Composable
fun IsaacScreen() {

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
            .padding(12.dp),

        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        Spacer(Modifier.height(30.dp))

        Text("🎙", fontSize = 48.sp)

        Text(
            "Welcome",
            color = Gold,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            "Your AI Assistant is Ready",
            color = Gold,
            fontSize = 15.sp
        )

        Spacer(Modifier.height(25.dp))

        Box(
            modifier = Modifier
                .size(75.dp)
                .clip(CircleShape)
                .border(2.dp, Gold, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text("★", color = Gold, fontSize = 35.sp)
        }

        Spacer(Modifier.height(20.dp))

        Text(
            "Ready to assist you anytime, 24/7",
            color = Color.White
        )

        Spacer(Modifier.height(25.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(190.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .border(1.dp, Gold, RoundedCornerShape(15.dp))
                    .background(Color(0xFF111111))
                    .padding(10.dp)
            ) {
                Text(
                    "AI CONVERSATION\n\nWelcome! How can I help you?",
                    color = Gold,
                    fontSize = 14.sp
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(190.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .border(1.dp, Gold, RoundedCornerShape(15.dp))
                    .background(Color(0xFF21180F),

                    ),
                contentAlignment = Alignment.Center
            ) {
                Text("🤵🏿\nMutebi Isaac", color = Gold, fontSize = 25.sp)
            }
        }

        Spacer(Modifier.height(20.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("👥", "◉", "➤", "◎", "✎", "◈", "℗")
                .forEach { symbol ->

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .border(1.dp, Gold, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(symbol, color = Gold, fontSize = 18.sp)
                    }
                }
        }

        Spacer(Modifier.weight(1f))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(55.dp)
                .clip(RoundedCornerShape(30.dp))
                .border(1.dp, Gold, RoundedCornerShape(30.dp))
                .padding(15.dp)
        ) {
            Text("Type here...", color = Color.LightGray)
        }

        Spacer(Modifier.height(15.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            listOf("Home", "Chart", "History", "Settings")
                .forEach {
                    Text(it, color = Gold, fontSize = 13.sp)
                }
        }

        Spacer(Modifier.height(10.dp))
    }
}
