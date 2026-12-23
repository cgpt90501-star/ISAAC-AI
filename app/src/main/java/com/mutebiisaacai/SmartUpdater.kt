package com.mutebi.isaacai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val REPOSITORY = "cgpt90501-star/ISAAC-AI"
private const val UPDATE_BRANCH = "isaac-reliable-agent-dev-2026-12-09"
private const val RELEASE_API = "https://api.github.com/repos/$REPOSITORY/releases/latest"
private const val COMMITS_API = "https://api.github.com/repos/$REPOSITORY/commits?sha=$UPDATE_BRANCH&per_page=8"
private const val MAX_FEATURE_PACK_DOWNLOAD = 256L * 1024L
private const val MAX_FEATURE_METADATA_DOWNLOAD = 64L * 1024L
private const val RELEASE_ASSET_PREFIX = "https://github.com/cgpt90501-star/ISAAC-AI/releases/download/"

private val updateHttp = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(45, TimeUnit.SECONDS)
    .callTimeout(60, TimeUnit.SECONDS)
    .build()

private data class SmartChange(
    val title: String,
    val summary: String,
    val shortSha: String,
    val date: String,
    val url: String
)

private data class FeatureRelease(
    val version: Int,
    val minAppVersionCode: Int,
    val notes: String,
    val publishedAt: String,
    val jarUrl: String,
    val jarSize: Long,
    val featureNames: List<String>
)

private data class SmartUpdateSnapshot(
    val changes: List<SmartChange>,
    val featureRelease: FeatureRelease?
)

private fun githubRequest(url: String): Request = Request.Builder()
    .url(url)
    .header("Accept", "application/vnd.github+json")
    .header("X-GitHub-Api-Version", "2022-11-28")
    .header("User-Agent", "MIAI-InApp-Feature-Updater")
    .build()

private suspend fun fetchSmartUpdateSnapshot(): SmartUpdateSnapshot = withContext(Dispatchers.IO) {
    val changes = mutableListOf<SmartChange>()
    updateHttp.newCall(githubRequest(COMMITS_API)).execute().use { response ->
        if (!response.isSuccessful) throw IOException("Update history check failed (HTTP ${response.code}).")
        val items = JSONArray(response.body?.string() ?: "[]")
        for (i in 0 until minOf(items.length(), 8)) {
            val item = items.optJSONObject(i) ?: continue
            val commit = item.optJSONObject("commit") ?: continue
            val message = commit.optString("message").trim()
            changes += SmartChange(
                title = message.lineSequence().firstOrNull().orEmpty().ifBlank { "ISAAC update" }.take(140),
                summary = message.lineSequence().drop(1).joinToString(" ").trim().take(240),
                shortSha = item.optString("sha").take(7),
                date = commit.optJSONObject("author")?.optString("date")?.take(10).orEmpty(),
                url = item.optString("html_url")
            )
        }
    }

    var featureRelease: FeatureRelease? = null
    updateHttp.newCall(githubRequest(RELEASE_API)).execute().use { response ->
        if (!response.isSuccessful && response.code != 404) {
            throw IOException("Feature update check failed (HTTP ${response.code}).")
        }
        if (response.isSuccessful) {
            val release = JSONObject(response.body?.string() ?: "{}")
            val assets = release.optJSONArray("assets") ?: JSONArray()
            var metadataAsset: JSONObject? = null
            var jarAsset: JSONObject? = null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                when (asset.optString("name")) {
                    "feature-pack.json" -> metadataAsset = asset
                    "feature-pack.jar" -> jarAsset = asset
                }
            }
            if (metadataAsset != null && jarAsset != null) {
                val metadataUrl = metadataAsset.optString("browser_download_url")
                val jarUrl = jarAsset.optString("browser_download_url")
                if (metadataUrl.startsWith(RELEASE_ASSET_PREFIX) && jarUrl.startsWith(RELEASE_ASSET_PREFIX)) {
                    val metadataSize = metadataAsset.optLong("size", 0L)
                    if (metadataSize !in 1..MAX_FEATURE_METADATA_DOWNLOAD) throw IOException("Feature update metadata size is invalid.")
                    val metadata = updateHttp.newCall(githubRequest(metadataUrl)).execute().use { metaResponse ->
                        if (!metaResponse.isSuccessful) throw IOException("Feature update metadata could not be read.")
                        val body = metaResponse.body ?: throw IOException("Feature update metadata was empty.")
                        if (body.contentLength() > MAX_FEATURE_METADATA_DOWNLOAD) throw IOException("Feature update metadata exceeded the size limit.")
                        val raw = body.string()
                        if (raw.toByteArray(Charsets.UTF_8).size.toLong() != metadataSize) throw IOException("Feature update metadata size did not match GitHub release metadata.")
                        JSONObject(raw)
                    }
                    val features = metadata.optJSONArray("features") ?: JSONArray()
                    val names = buildList {
                        for (i in 0 until features.length()) {
                            val feature = features.optJSONObject(i) ?: continue
                            if (feature.optBoolean("enabled", false)) add(feature.optString("title"))
                        }
                    }
                    val version = metadata.optInt("version", 0)
                    val minApp = metadata.optInt("minAppVersionCode", Int.MAX_VALUE)
                    if (version > 0 && names.isNotEmpty() && jarAsset.optLong("size", 0L) in 1..MAX_FEATURE_PACK_DOWNLOAD) {
                        featureRelease = FeatureRelease(
                            version = version,
                            minAppVersionCode = minApp,
                            notes = metadata.optString("releaseNotes").ifBlank { release.optString("body") },
                            publishedAt = release.optString("published_at").take(10),
                            jarUrl = jarUrl,
                            jarSize = jarAsset.optLong("size", 0L),
                            featureNames = names
                        )
                    }
                }
            }
        }
    }
    SmartUpdateSnapshot(changes, featureRelease)
}

private suspend fun downloadAndApplyFeaturePack(
    context: Context,
    release: FeatureRelease,
    onProgress: suspend (Int) -> Unit
): IsaacFeaturePackInfo = withContext(Dispatchers.IO) {
    if (!release.jarUrl.startsWith(RELEASE_ASSET_PREFIX)) throw IOException("Feature pack URL is not an ISAAC GitHub release asset.")
    val folder = File(context.filesDir, "feature-updates").apply { mkdirs() }
    val partial = File(folder, "feature-pack.part")
    val complete = File(folder, "feature-pack.jar")
    partial.delete()
    val request = Request.Builder()
        .url(release.jarUrl)
        .header("User-Agent", "MIAI-InApp-Feature-Updater")
        .get()
        .build()
    updateHttp.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IOException("Feature download failed (HTTP ${response.code}).")
        val body = response.body ?: throw IOException("Feature download was empty.")
        val total = body.contentLength()
        if (total <= 0L || total > MAX_FEATURE_PACK_DOWNLOAD || total != release.jarSize) {
            throw IOException("Feature pack size is invalid.")
        }
        body.byteStream().use { input ->
            partial.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var copied = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    copied += count
                    if (copied > MAX_FEATURE_PACK_DOWNLOAD) throw IOException("Feature pack exceeded the size limit.")
                    output.write(buffer, 0, count)
                    val percent = ((copied * 100L) / total).toInt().coerceIn(0, 99)
                    withContext(Dispatchers.Main) { onProgress(percent) }
                }
            }
        }
        if (partial.length() != total) throw IOException("Feature pack download was incomplete.")
    }
    if (complete.exists() && !complete.delete()) throw IOException("The previous temporary feature pack could not be replaced.")
    if (!partial.renameTo(complete)) throw IOException("The downloaded feature pack could not be finalized.")
    val applied = IsaacFeaturePackStore.applySignedPack(context, complete, expectedVersion = release.version)
    withContext(Dispatchers.Main) { onProgress(100) }
    applied
}

internal suspend fun smartUpdaterDailyCheck(context: Context) {
    val prefs = context.getSharedPreferences("isaac_smart_updater", Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    val last = prefs.getLong("last_silent_check_ms", 0L)
    if (now - last < 24L * 60L * 60L * 1000L) return
    try {
        val snapshot = fetchSmartUpdateSnapshot()
        prefs.edit().putLong("last_silent_check_ms", now).apply()
        val latest = snapshot.featureRelease ?: return
        if (latest.version <= IsaacFeaturePackStore.currentVersion(context)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel("isaac_feature_updates", "ISAAC feature updates", NotificationManager.IMPORTANCE_DEFAULT)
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
        manager.notify(
            6104,
            NotificationCompat.Builder(context, "isaac_feature_updates")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("ISAAC feature update available")
                .setContentText("Feature pack ${latest.version} is available inside Smart Updater.")
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
        )
    } catch (_: Exception) {
        // Best-effort check only; never interrupt app startup.
    }
}

@Composable
internal fun SmartUpdaterScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<SmartUpdateSnapshot?>(null) }
    var checking by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("Check for new ISAAC features. Updates are applied inside this app.") }
    var installedVersion by remember { mutableIntStateOf(IsaacFeaturePackStore.currentVersion(context)) }
    var installedNames by remember { mutableStateOf(IsaacFeaturePackStore.currentInfo(context)?.featureNames.orEmpty()) }

    suspend fun checkLatest() {
        checking = true
        message = "Checking for new feature packs…"
        try {
            snapshot = fetchSmartUpdateSnapshot()
            val latest = snapshot?.featureRelease
            message = when {
                latest == null -> "No in-app feature pack is published yet. The app remains unchanged."
                latest.version > installedVersion -> "New features are ready to update inside ISAAC."
                else -> "Your in-app features are up to date."
            }
        } catch (error: Exception) {
            message = error.message ?: "Could not check for feature updates."
        } finally {
            checking = false
        }
    }

    LaunchedEffect(Unit) { checkLatest() }

    Column(
        Modifier.fillMaxSize().background(Black).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("SMART UPDATER", color = Gold, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back", color = Gold) }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Installed feature pack: ${if (installedVersion > 0) "v$installedVersion" else "Default app features"}", color = Color.White)
            if (installedNames.isNotEmpty()) Text("ACTIVE FEATURES: ${installedNames.joinToString(" · ")}", color = Gold)
            Text(message, color = Color.LightGray)
            Text(
                "UPDATE installs the signed feature pack inside ISAAC. Android engine, screen and security-code changes arrive through a normal app release.",
                color = Color.Gray,
                style = MaterialTheme.typography.bodySmall
            )
            if (checking) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Gold)
            snapshot?.let { state ->
                Text("LATEST REPOSITORY CHANGES", color = Gold, style = MaterialTheme.typography.titleMedium)
                if (state.changes.isEmpty()) {
                    Text("No recent changes were returned.", color = Color.LightGray)
                } else {
                    state.changes.forEach { change ->
                        Divider(color = Gold.copy(alpha = 0.25f))
                        Text(change.title, color = Color.White)
                        if (change.summary.isNotBlank()) Text(change.summary, color = Color.LightGray)
                        Text("${change.date} · ${change.shortSha}", color = Gold, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Divider(color = Gold.copy(alpha = 0.45f))
                Text("IN-APP FEATURE UPDATE", color = Gold, style = MaterialTheme.typography.titleMedium)
                val release = state.featureRelease
                if (release == null) {
                    Text("No signed feature pack is attached to the latest release yet.", color = Color.LightGray)
                } else {
                    Text("Available feature pack: v${release.version}", color = Color.White)
                    Text("Release date: ${release.publishedAt.ifBlank { "Not provided" }}", color = Color.White)
                    Text("Features included: ${release.featureNames.joinToString(" · ")}", color = Color.LightGray)
                    Text(release.notes, color = Color.LightGray)
                    when {
                        release.minAppVersionCode > runCatching {
                            @Suppress("DEPRECATION")
                            context.packageManager.getPackageInfo(context.packageName, 0).versionCode
                        }.getOrDefault(0) -> Text("This feature pack requires a newer core app version.", color = Color.LightGray)
                        release.version <= installedVersion -> Text("These features are already installed.", color = Color.LightGray)
                        else -> Button(
                            enabled = !applying && !checking,
                            onClick = {
                                scope.launch {
                                    applying = true
                                    progress = 0
                                    message = "Downloading and verifying the signed feature pack…"
                                    try {
                                        val result = downloadAndApplyFeaturePack(context, release) { progress = it }
                                        installedVersion = result.version
                                        installedNames = result.featureNames
                                        message = "Update complete. Signed feature settings and assistant guidance are now installed. No APK reinstall is required for this feature-pack update."
                                    } catch (error: Exception) {
                                        message = error.message ?: "Feature update failed. Your previous features remain active."
                                    } finally {
                                        applying = false
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color.Black)
                        ) { Text(if (applying) "Updating…" else "Update") }
                    }
                    if (applying) {
                        LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth(), color = Gold)
                        Text("Feature update: $progress%", color = Color.White)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { scope.launch { checkLatest() } }, enabled = !checking && !applying) {
                Text("Check now", color = Gold)
            }
            TextButton(onClick = onBack) { Text("Later", color = Gold) }
        }
    }
}
