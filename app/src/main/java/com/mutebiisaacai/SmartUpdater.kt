package com.mutebi.isaacai

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import android.Manifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val RELEASE_API = "https://api.github.com/repos/cgpt90501-star/ISAAC-AI/releases/latest"
private const val UPDATE_PACKAGE = "com.mutebi.isaacai.diagnostic"
private val updateHttp = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(25, TimeUnit.SECONDS)
    .build()

private data class SmartRelease(
    val versionCode: Int,
    val versionName: String,
    val notes: String,
    val publishedAt: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long
)

private suspend fun fetchSmartRelease(): SmartRelease = withContext(Dispatchers.IO) {
    val request = Request.Builder().url(RELEASE_API)
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "ISAAC-Smart-Updater").build()
    updateHttp.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IllegalStateException(
            if (response.code == 404) "No published ISAAC update is available yet."
            else "Update check failed (HTTP ${response.code})."
        )
        val release = JSONObject(response.body?.string() ?: throw IllegalStateException("Empty release response."))
        val assets = release.getJSONArray("assets")
        var apk: JSONObject? = null
        var manifest: JSONObject? = null
        for (i in 0 until assets.length()) {
            val item = assets.getJSONObject(i)
            val name = item.optString("name")
            if (name.endsWith(".apk", true) && (apk == null || name.contains("diagnostic", true))) apk = item
            if (name.equals("update.json", true)) manifest = item
        }
        val selected = apk ?: throw IllegalStateException("The latest release has no APK file.")
        val manifestData = manifest?.let { asset ->
            val req = Request.Builder().url(asset.getString("browser_download_url"))
                .header("User-Agent", "ISAAC-Smart-Updater").build()
            updateHttp.newCall(req).execute().use { r ->
                if (!r.isSuccessful) null else JSONObject(r.body?.string() ?: "")
            }
        }
        val tagVersion = release.optString("tag_name").removePrefix("v")
        val parts = tagVersion.split(".", "-", "+")
        val fallbackCode = parts.take(3).fold(0) { acc, part ->
            acc * 1000 + (part.toIntOrNull() ?: 0)
        }
        val code = manifestData?.optInt("versionCode", 0)?.takeIf { it > 0 } ?: fallbackCode
        val versionName = manifestData?.optString("versionName")?.takeIf { it.isNotBlank() }
            ?: release.optString("name").ifBlank { release.optString("tag_name") }
        SmartRelease(
            versionCode = code,
            versionName = versionName,
            notes = release.optString("body").ifBlank { "Release notes were not provided." },
            publishedAt = release.optString("published_at"),
            apkName = selected.getString("name"),
            apkUrl = selected.getString("browser_download_url"),
            apkSize = selected.optLong("size", 0L)
        )
    }
}


internal suspend fun smartUpdaterDailyCheck(context: Context) {
    val prefs = context.getSharedPreferences("isaac_smart_updater", Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    val last = prefs.getLong("last_silent_check_ms", 0L)
    if (now - last < 24L * 60L * 60L * 1000L) return
    try {
        val latest = fetchSmartRelease()
        prefs.edit().putLong("last_silent_check_ms", now).apply()
        val installed = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        val currentCode = installed.versionCode
        if (latest.versionCode <= currentCode) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel("isaac_smart_updates", "ISAAC updates", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val openApp = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pending = openApp?.let {
            android.app.PendingIntent.getActivity(
                context, 6104, it,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 23) android.app.PendingIntent.FLAG_IMMUTABLE else 0)
            )
        }
        val notification = NotificationCompat.Builder(context, "isaac_smart_updates")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("ISAAC update available")
            .setContentText("Version ${latest.versionName} is ready. Open Smart Updater to review it.")
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        manager.notify(6104, notification)
    } catch (_: Exception) {
        // Update checks are best-effort and must never interrupt app startup.
    }
}

@Composable
internal fun SmartUpdaterScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val updaterScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("isaac_smart_updater", Context.MODE_PRIVATE) }
    var release by remember { mutableStateOf<SmartRelease?>(null) }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Check for the latest ISAAC release.") }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var downloadId by remember { mutableLongStateOf(prefs.getLong("download_id", -1L)) }
    var downloadedFile by remember { mutableStateOf<File?>(null) }
    val installedVersion = remember {
        try { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "Unknown" }
        catch (_: Exception) { "Unknown" }
    }
    val installedCode = remember {
        try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionCode
        } catch (_: Exception) { 0 }
    }

    suspend fun checkLatest() {
        checking = true
        message = "Checking GitHub Releases…"
        try {
            release = fetchSmartRelease()
            val latest = release!!
            message = if (latest.versionCode > installedCode) "A new version is available."
                else "Your ISAAC app is up to date."
            prefs.edit().putLong("last_check_ms", System.currentTimeMillis()).apply()
        } catch (e: Exception) {
            message = e.message ?: "Could not check for updates."
        } finally { checking = false }
    }

    LaunchedEffect(Unit) {
        val last = prefs.getLong("last_check_ms", 0L)
        if (System.currentTimeMillis() - last >= 24L * 60L * 60L * 1000L || release == null) checkLatest()
    }

    LaunchedEffect(downloadId, downloading) {
        if (downloadId >= 0L && downloading) {
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            while (true) {
                val query = DownloadManager.Query().setFilterById(downloadId)
                val cursor = manager.query(query)
                var finished = false
                cursor?.use {
                    if (it.moveToFirst()) {
                        val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        val soFar = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        if (total > 0) progress = ((soFar * 100) / total).toInt().coerceIn(0, 100)
                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            val uriString = it.getString(it.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
                            downloadedFile = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "isaac-smart-update.apk")
                            message = "Download complete. Review and install the update."
                            downloading = false
                            finished = true
                        } else if (status == DownloadManager.STATUS_FAILED) {
                            message = "Download failed. Please try again."
                            downloading = false
                            finished = true
                        }
                    } else {
                        message = "The saved download is no longer available. Please download again."
                        downloading = false
                        finished = true
                    }
                }
                if (finished) break
                delay(700)
            }
        }
    }

    fun startDownload(item: SmartRelease) {
        try {
            val request = DownloadManager.Request(Uri.parse(item.apkUrl))
                .setTitle("ISAAC AI update ${item.versionName}")
                .setDescription("Downloading the official ISAAC APK")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, "isaac-smart-update.apk")
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            downloadId = manager.enqueue(request)
            prefs.edit().putLong("download_id", downloadId).apply()
            progress = 0
            downloading = true
            downloadedFile = null
            message = "Downloading update…"
        } catch (e: Exception) { message = e.message ?: "Could not start the download." }
    }

    fun installDownloaded() {
        val file = downloadedFile ?: File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "isaac-smart-update.apk")
        if (!file.exists()) { message = "Downloaded APK could not be found. Download it again."; return }
        try {
            @Suppress("DEPRECATION")
            val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)
            if (archive?.packageName != UPDATE_PACKAGE) {
                message = "Safety check blocked installation: this APK is not the ISAAC diagnostic app."
                return
            }
            @Suppress("DEPRECATION")
            val installed = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            @Suppress("DEPRECATION")
            val candidate = archive.signatures?.map { it.toCharsString() }?.toSet()
            @Suppress("DEPRECATION")
            val current = installed.signatures?.map { it.toCharsString() }?.toSet()
            if (candidate.isNullOrEmpty() || current.isNullOrEmpty() || candidate != current) {
                message = "Safety check blocked installation: the APK signing certificate does not match this installed app."
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                message = "Allow ISAAC to install updates in Android settings, then return and tap Install."
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.smartupdates", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
        } catch (e: Exception) { message = e.message ?: "Could not open Android's installer." }
    }

    Column(
        Modifier.fillMaxSize().background(Black).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("SMART UPDATER", color = Gold, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back", color = Gold) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Installed version: $installedVersion (build $installedCode)", color = Color.White)
            Text(message, color = Color.LightGray)
            if (checking) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Gold)
            release?.let { item ->
                Divider(color = Gold.copy(alpha = 0.45f))
                Text("Latest version: ${item.versionName} (build ${item.versionCode})", color = Gold)
                Text("Release date: ${item.publishedAt.take(10).ifBlank { "Not provided" }}", color = Color.White)
                Text("APK size: ${if (item.apkSize > 0) String.format(Locale.US, "%.1f MB", item.apkSize / 1048576.0) else "Not listed"}", color = Color.White)
                Text("Release notes", color = Gold)
                Text(item.notes, color = Color.LightGray)
                if (item.versionCode > installedCode) {
                    Button(onClick = { startDownload(item) }, enabled = !downloading, colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color.Black)) {
                        Text(if (downloading) "Downloading…" else "Update")
                    }
                } else {
                    Text("No newer release is available.", color = Color.LightGray)
                }
            }
            if (downloading) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth(), color = Gold)
                Text("Download progress: $progress%", color = Color.White)
            }
            if (downloadedFile?.exists() == true) {
                Button(onClick = { installDownloaded() }, colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color.Black)) { Text("Install update") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { updaterScope.launch { checkLatest() } }, enabled = !checking) { Text("Check now", color = Gold) }
            TextButton(onClick = onBack) { Text("Later", color = Gold) }
        }
    }
}
