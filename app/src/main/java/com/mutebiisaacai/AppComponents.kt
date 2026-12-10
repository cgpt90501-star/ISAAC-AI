package com.mutebi.isaacai

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

@Composable
fun UpdatesNewsPage(dataSaver: Boolean, refreshInterval: String, keepOpen: Boolean, browserZoom: Boolean, imagePreview: Boolean, mediaFit: Boolean, onBack: () -> Unit) {
    val categories = listOf("Top stories", "Uganda", "World", "Technology & AI", "Business", "Forex & Gold", "Sports", "Weather")
    var selectedCategory by remember { mutableStateOf("Top stories") }
    var selectedSource by remember { mutableStateOf("All sources") }
    var refreshKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(selectedCategory, dataSaver, refreshInterval) {
        val interval = when (refreshInterval) {
            "15 minutes" -> 15L * 60L * 1000L
            "30 minutes" -> 30L * 60L * 1000L
            "1 hour" -> 60L * 60L * 1000L
            else -> 0L
        }
        if (!dataSaver && interval > 0L) {
            while (true) {
                delay(interval)
                refreshKey++
            }
        }
    }
    val query = when (selectedCategory) {
        "Top stories" -> "Uganda world breaking news"
        "Uganda" -> "Uganda latest news"
        "World" -> "world breaking news"
        "Technology & AI" -> "technology artificial intelligence news"
        "Business" -> "business economy news"
        "Forex & Gold" -> "forex gold market news"
        "Sports" -> "sports news"
        else -> "Uganda weather forecast"
    }
    val sourceFilter = when (selectedSource) {
        "BBC News" -> "site:bbc.com"
        "Reuters" -> "site:reuters.com"
        "Daily Monitor" -> "site:monitor.co.ug"
        "New Vision" -> "site:newvision.co.ug"
        "TechCrunch" -> "site:techcrunch.com"
        "CNBC" -> "site:cnbc.com"
        else -> ""
    }
    val encoded = java.net.URLEncoder.encode("$query $sourceFilter", "UTF-8")
    val newsUrl = if (selectedCategory == "Weather") {
        "https://www.google.com/search?q=weather+in+Uganda"
    } else {
        "https://news.google.com/search?q=$encoded&hl=en-UG&gl=UG&ceid=UG:en"
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(Black)
            .then(
                if (keepOpen) Modifier else Modifier.pointerInput(Unit) {
                    var distance = 0f
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, delta -> distance += delta },
                        onDragEnd = { if (distance > 90f) onBack(); distance = 0f }
                    )
                }
            )
            .padding(10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("ISAAC LIVE UPDATES", color = Gold, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Row {
                Text("↻", color = Gold, fontSize = 23.sp, modifier = Modifier.clickable { refreshKey++ }.padding(7.dp))
                Text("✕", color = Gold, fontSize = 22.sp, modifier = Modifier.clickable { onBack() }.padding(7.dp))
            }
        }
        Text(if (dataSaver) "Data saver is on · Updates load when this page opens" else "Publisher and publication time appear with each result. Developing stories can change.", color = Color.LightGray, fontSize = 11.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            items(categories) { category ->
                Button(onClick = { selectedCategory = category; refreshKey++ }, colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedCategory == category) Gold else GoldDark,
                    contentColor = if (selectedCategory == category) Black else Gold
                ), contentPadding = PaddingValues(horizontal = 9.dp, vertical = 3.dp)) { Text(category, fontSize = 10.sp) }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            items(listOf("All sources", "BBC News", "Reuters", "Daily Monitor", "New Vision", "TechCrunch", "CNBC")) { source ->
                Button(onClick = { selectedSource = source; refreshKey++ }, colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedSource == source) Gold else Color(0xFF252525),
                    contentColor = if (selectedSource == source) Black else Gold
                ), contentPadding = PaddingValues(horizontal = 9.dp, vertical = 3.dp)) { Text(source, fontSize = 10.sp) }
            }
        }
        key(selectedCategory, selectedSource, refreshKey) {
            AndroidView(modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)), factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.builtInZoomControls = browserZoom
                    settings.displayZoomControls = false
                    settings.loadsImagesAutomatically = imagePreview
                    settings.loadWithOverviewMode = mediaFit
                    settings.useWideViewPort = mediaFit
                    webViewClient = WebViewClient()
                    loadUrl(newsUrl)
                }
            }, update = { view -> if (refreshKey > 0) view.reload() })
        }
    }
}

// ---------------------------------------------------------
// INSTALLED APP BUTTON
// ---------------------------------------------------------

@Composable
internal fun InstalledAppButton(
    app: InstalledApp,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier.width(62.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .border(1.3.dp, Gold, CircleShape)
                .background(Black)
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = Modifier.size(29.dp),
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageDrawable(app.icon)
                        contentDescription = app.label
                    }
                },
                update = {
                    it.setImageDrawable(app.icon)
                    it.contentDescription = app.label
                }
            )
        }
        Text(
            text = app.label,
            color = Color.White,
            fontSize = 9.sp,
            maxLines = 1,
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

@Composable
fun LabeledDockButton(
    icon: String,
    label: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier.width(54.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier
                .size(35.dp)
                .clip(CircleShape)
                .border(1.3.dp, Gold, CircleShape)
                .background(Black)
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = icon,
                color = Gold,
                fontSize = if (icon == "MT5" || icon == "G") 12.sp else 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
        Text(
            text = label,
            color = Color.White,
            fontSize = 8.sp,
            maxLines = 1,
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

// ---------------------------------------------------------
// DOCK SHORTCUT BUTTON
// ---------------------------------------------------------

@Composable
fun ToolBtn(
    icon: String,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .size(43.dp)
            .clip(CircleShape)
            .border(1.3.dp, Gold, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = icon,
            color = Gold,
            fontSize = if (icon == "MT5") 11.sp else 19.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
