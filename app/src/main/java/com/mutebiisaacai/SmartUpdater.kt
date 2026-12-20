package com.mutebi.isaacai

import android.Manifest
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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val REPOSITORY = "cgpt90501-star/ISAAC-AI"
private const val UPDATE_BRANCH = "isaac-reliable-agent-dev-2026-12-09"
private const val RELEASE_API = "https://api.github.com/repos/$REPOSITORY/releases/latest"
private const val COMMITS_API =
    "https://api.github.com/repos/$REPOSITORY/commits?sha=$UPDATE_BRANCH&per_page=8"
private val updateHttp = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

private data class SmartChange(
    val title: String,
    val summary: String,
    val shortSha: String,
    val date: String,
    val url: String
)

private data class SmartRelease(
    val packageName: String,
    val versionCode: Int,
    val versionName: String,
    val notes: String,
    val publishedAt: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val sha256: String
)

private data class SmartUpdateSnapshot(
    val changes: List<SmartChange>,
    val release: SmartRelease?
)

private fun githubRequest(url: String): Request = Request.Builder()
    .url(url)
    .header("Accept", "application/vnd.github+json")
    .header("X-GitHub-Api-Version", "2022-11-28")
    .header("User-Agent", "MIAI-Smart-Updater")
    .build()

private suspend fun fetchSmartUpdateSnapshot(): SmartUpdateSnapshot = withContext(Dispatchers.IO) {
    val changes = mutableListOf<SmartChange>()
    updateHttp.newCall(githubRequest(COMMITS_API)).execute().use { response ->
        if (!response.isSuccessful) {
            throw IllegalStateException("GitHub update history check failed (HTTP ${response.code}).")
        }
        val items = JSONArray(response.body?.string() ?: "[]")
        for (i in 0 until minOf(items.length(), 8)) {
            val item = items.optJSONObject(i) ?: continue
            val commit = item.optJSONObject("commit") ?: continue
            val message = commit.optString("message").trim()
            val firstLine = message.lineSequence().firstOrNull().orEmpty()
            val date = commit.optJSONObject("author")?.optString("date")
                ?.takeIf { !it.isNullOrBlank() }.orEmpty()
            changes += SmartChange(
                title = firstLine.ifBlank { "GitHub update" }.take(140),
                summary = message.lineSequence().drop(1).joinToString(" ").trim().take(280),
                shortSha = item.optString("sha").take(7),
                date = date.take(10).ifBlank { "Date not provided" },
                url = item.optString("html_url")
            )
        }
    }

    var latestRelease: SmartRelease? = null
    updateHttp.newCall(githubRequest(RELEASE_API)).execute().use { response ->
        when {
            response.code == 404 -> Unit // No published APK release yet; commit history is still useful.
            !response.isSuccessful ->
                throw IllegalStateException("GitHub release check failed (HTTP ${response.code}).")
            else -> {
                val release = JSONObject(response.body?.string() ?: "{}")
                val assets = release.optJSONArray("assets") ?: JSONArray()
                var apk: JSONObject? = null
                var manifest: JSONObject? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    if (name.endsWith(".apk", true)) apk = asset
                    if (name.equals("update.json", true)) manifest = asset
                }
                val manifestData = manifest?.let { asset ->
                    val url = asset.optString("browser_download_url")
                    if (url.isBlank()) null else runCatching {
                        updateHttp.newCall(githubRequest(url)).execute().use { manifestResponse ->
                            if (!manifestResponse.isSuccessful) null
                            else JSONObject(manifestResponse.body?.string() ?: "{}")
                        }
                    }.getOrNull()
                }
                if (apk != null && manifestData != null) {
                    val apkName = manifestData.optString("apkFile")
                    val selected = if (apkName.isNotBlank()) {
                        (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
                            .firstOrNull { it.optString("name") == apkName }
                    } else apk
                    val packageName = manifestData.optString("packageName")
                    val versionCode = manifestData.optInt("versionCode", 0)
                    val digest = manifestData.optString("sha256").removePrefix("sha256:").lowercase(Locale.US)
                    if (selected != null && packageName.isNotBlank() && versionCode > 0 &&
                        digest.matches(Regex("[a-f0-9]{64}"))) {
                        latestRelease = SmartRelease(
                            packageName = packageName,
                            versionCode = versionCode,
                            versionName = manifestData.optString("versionName")
                                .ifBlank { release.optString("name", release.optString("tag_name")) },
                            notes = release.optString("body").ifBlank { "Release notes were not provided." },
                            publishedAt = release.optString("published_at"),
                            apkName = selected.optString("name"),
                            apkUrl = selected.optString("browser_download_url"),
                            apkSize = selected.optLong("size", 0L),
                            sha256 = digest
                        )
                    }
                }
            }
        }
    }
    SmartUpdateSnapshot(changes, latestRelease)
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal suspend fun smartUpdaterDailyCheck(context: Context) {
    val prefs = context.getSharedPreferences("isaac_smart_updater", Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    val last = prefs.getLong("last_silent_check_ms", 0L)
    if (now - last < 24L * 60L * 60L * 1000L) return
    try {
        val snapshot = fetchSmartUpdateSnapshot()
        prefs.edit().putLong("last_silent_check_ms", now).apply()
        val latest = snapshot.release ?: return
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
                NotificationChannel("isaac_smart_updates", "MIAI updates", NotificationManager.IMPORTANCE_DEFAULT)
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
            .setContentTitle("MIAI update available")
            .setContentText("Version ${latest.versionName} is ready to review in Smart Updater.")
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
    var snapshot by remember { mutableStateOf<SmartUpdateSnapshot?>(null) }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Check GitHub for the latest MIAI changes.") }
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
        message = "Checking GitHub changes and published releases…"
        try {
            snapshot = fetchSmartUpdateSnapshot()
            val latest = snapshot?.release
            message = when {
                latest == null -> "GitHub changes were checked. No verified installable release is published yet."
                latest.versionCode > installedCode -> "A new verified release is available to review."
                else -> "Your installed app is up to date. Recent GitHub changes are shown below."
            }
            prefs.edit().putLong("last_check_ms", System.currentTimeMillis()).apply()
        } catch (e: Exception) {
            message = e.message ?: "Could not check GitHub for updates."
        } finally { checking = false }
    }

    LaunchedEffect(Unit) {
        val last = prefs.getLong("last_check_ms", 0L)
        if (System.currentTimeMillis() - last >= 24L * 60L * 60L * 1000L || snapshot == null) checkLatest()
    }

    LaunchedEffect(downloadId, downloading) {
        if (downloadId >= 0L && downloading) {
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            while (true) {
                val cursor = manager.query(DownloadManager.Query().setFilterById(downloadId))
                var finished = false
                cursor?.use {
                    if (it.moveToFirst()) {
                        val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        val soFar = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        if (total > 0) progress = ((soFar * 100) / total).toInt().coerceIn(0, 100)
                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            downloadedFile = File(
                                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                                "miai-smart-update.apk"
                            )
                            message = "Download complete. The file will be verified before installation."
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
            if (item.apkUrl.isBlank()) {
                message = "The release does not contain a valid APK download link."
                return
            }
            val destination = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                "miai-smart-update.apk"
            )
            destination.parentFile?.mkdirs()
            destination.delete()
            val request = DownloadManager.Request(Uri.parse(item.apkUrl))
                .setTitle("MIAI update ${item.versionName}")
                .setDescription("Downloading the verified MIAI application update")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, "miai-smart-update.apk")
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            downloadId = manager.enqueue(request)
            prefs.edit().putLong("download_id", downloadId).apply()
            progress = 0
            downloading = true
            downloadedFile = null
            message = "Downloading update…"
        } catch (e: Exception) { message = e.message ?: "Could not start the download." }
    }

    fun installDownloaded(item: SmartRelease) {
        val file = downloadedFile ?: File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            "miai-smart-update.apk"
        )
        if (!file.exists()) { message = "Downloaded APK could not be found. Download it again."; return }
        try {
            if (sha256(file) != item.sha256) {
                message = "Safety check blocked installation: the downloaded file failed its SHA-256 check."
                file.delete()
                downloadedFile = null
                return
            }
            @Suppress("DEPRECATION")
            val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)
            if (item.packageName != context.packageName || archive?.packageName != item.packageName) {
                message = "This update is for a different app package. Your installed app was not changed."
                return
            }
            @Suppress("DEPRECATION")
            val installed = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            @Suppress("DEPRECATION")
            val candidate = archive.signatures?.map { it.toCharsString() }?.toSet()
            @Suppress("DEPRECATION")
            val current = installed.signatures?.map { it.toCharsString() }?.toSet()
            if (candidate.isNullOrEmpty() || current.isNullOrEmpty() || candidate != current) {
                message = "Safety check blocked installation: the signing certificate does not match this installed app."
                return
            }
            @Suppress("DEPRECATION")
            val candidateVersion = archive.versionCode
            if (candidateVersion <= installedCode) {
                message = "This package is not a newer version of the installed app."
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                message = "Allow MIAI to install updates in Android settings, then return and tap Install update."
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.smartupdates", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
        } catch (e: Exception) { message = e.message ?: "Could not verify or open the Android installer." }
    }

    // Once the download completes, immediately run the existing integrity,
    // package, signing-certificate and version checks and open Android's installer.
    // If Android first requires unknown-source permission, the same Update button
    // resumes installation after the user returns from Settings.
    LaunchedEffect(downloadedFile, snapshot?.release) {
        val file = downloadedFile
        val item = snapshot?.release
        if (file != null && file.exists() && !downloading && item != null) {
            installDownloaded(item)
        }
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

            snapshot?.let { state ->
                Text("LATEST GITHUB CHANGES", color = Gold, style = MaterialTheme.typography.titleMedium)
                if (state.changes.isEmpty()) {
                    Text("No recent commits were returned by GitHub.", color = Color.LightGray)
                } else {
                    state.changes.forEach { change ->
                        Divider(color = Gold.copy(alpha = 0.25f))
                        Text(change.title, color = Color.White)
                        if (change.summary.isNotBlank()) Text(change.summary, color = Color.LightGray)
                        Text("${change.date}  •  ${change.shortSha}", color = Gold, style = MaterialTheme.typography.labelSmall)
                        if (change.url.startsWith("https://github.com/")) {
                            TextButton(onClick = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(change.url)))
                            }) { Text("View change on GitHub", color = Gold) }
                        }
                    }
                }
                Divider(color = Gold.copy(alpha = 0.45f))
                Text("PUBLISHED APP UPDATE", color = Gold, style = MaterialTheme.typography.titleMedium)
                val item = state.release
                if (item == null) {
                    Text("GitHub changes are visible above. An installable app update will appear here after a verified APK and update.json are published.", color = Color.LightGray)
                } else {
                    Text("Latest version: ${item.versionName} (build ${item.versionCode})", color = Color.White)
                    Text("Release date: ${item.publishedAt.take(10).ifBlank { "Not provided" }}", color = Color.White)
                    Text("APK size: ${if (item.apkSize > 0) String.format(Locale.US, "%.1f MB", item.apkSize / 1048576.0) else "Not listed"}", color = Color.White)
                    Text("Release notes", color = Gold)
                    Text(item.notes, color = Color.LightGray)
                    if (item.packageName != context.packageName) {
                        Text("This release is for a different app installation and cannot update this copy of MIAI.", color = Color.LightGray)
                    } else if (item.versionCode > installedCode) {
                        Button(
                            onClick = {
                                val existingFile = downloadedFile ?: File(
                                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                                    "miai-smart-update.apk"
                                )
                                if (existingFile.exists()) {
                                    downloadedFile = existingFile
                                    installDownloaded(item)
                                } else {
                                    startDownload(item)
                                }
                            },
                            enabled = !downloading && !checking,
                            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color.Black)
                        ) {
                            Text(if (downloading) "Updating…" else "Update")
                        }
                    } else {
                        Text("No newer app release is available.", color = Color.LightGray)
                    }
                    if (downloading) {
                        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth(), color = Gold)
                        Text("Update download: $progress%", color = Color.White)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { updaterScope.launch { checkLatest() } }, enabled = !checking) { Text("Check now", color = Gold) }
            TextButton(onClick = onBack) { Text("Later", color = Gold) }
        }
    }
}
