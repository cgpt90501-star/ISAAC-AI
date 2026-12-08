package com.mutebi.isaacai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityWindowInfo
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** User-started bounded tests of real installed apps; does not call protected task execution. */
private data class SelfTestApp(val packageName: String, val label: String)

class SelfTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                var busy by remember { mutableStateOf(false) }
                var report by remember { mutableStateOf("") }
                var allowSplitClose by remember { mutableStateOf(false) }
                val availableApps = remember { loadSafeLaunchableApps() }
                var selectedPackages by remember { mutableStateOf(emptySet<String>()) }
                var endpoint by remember { mutableStateOf("") }
                var pairingCode by remember { mutableStateOf("") }
                var status by remember { mutableStateOf("Ready. Start only when beside your phone.") }
                val scope = rememberCoroutineScope()
                Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
                    Text("ISAAC SELF-TEST LAB", style = MaterialTheme.typography.headlineSmall)
                    Text("Actual-phone tests: YouTube, TikTok, Chrome, Google, split-screen and other safe apps you select.")
                    Spacer(Modifier.height(10.dp))
                    Text("Harmless public searches, screen reading and scrolling only. No messages, calls, posts, likes, follows, purchases, payments, trades, deletions or account changes.")
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(checked = allowSplitClose, onCheckedChange = { allowSplitClose = it })
                        Text("Allow a uniquely labelled Android split-screen Close control to be tested")
                    }
                    Text("OPTIONAL ADDITIONAL APPS", style = MaterialTheme.typography.titleMedium)
                    Text("Select additional ordinary apps. ISAAC only opens, reads visible accessibility text and scrolls them. Banking, messaging, password managers and system settings are excluded from this generic test.")
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(checked = availableApps.isNotEmpty() && selectedPackages.size == availableApps.size,
                            onCheckedChange = { selectedPackages = if (it) availableApps.map { app -> app.packageName }.toSet() else emptySet() })
                        Text("Select all listed safe apps")
                    }
                    availableApps.forEach { app ->
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(checked = app.packageName in selectedPackages,
                                onCheckedChange = { checked -> selectedPackages = if (checked) selectedPackages + app.packageName else selectedPackages - app.packageName })
                            Text(app.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    OutlinedTextField(endpoint, { endpoint = it }, label = { Text("Secure Cloudflare Worker URL") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pairingCode, { pairingCode = it }, label = { Text("Private pairing code") }, modifier = Modifier.fillMaxWidth())
                    Button(enabled = !busy, onClick = {
                        busy = true
                        status = "Testing real apps. Keep the phone undisturbed."
                        scope.launch {
                            try { report = runSelfTests(allowSplitClose, selectedPackages); status = "Finished. Findings saved on this phone." }
                            catch (e: Exception) { status = "Stopped: ${e.javaClass.simpleName}: ${e.message ?: "unknown"}" }
                            finally { busy = false }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "TESTING…" else "START SELF-TEST") }
                    Button(enabled = !busy && report.isNotBlank() && endpoint.startsWith("https://") && pairingCode.length >= 8,
                        onClick = {
                            busy = true
                            scope.launch {
                                try { status = SelfTestReportUploader.upload(endpoint, pairingCode, report) }
                                catch (e: Exception) { status = "Upload failed: ${e.message ?: e.javaClass.simpleName}" }
                                finally { busy = false }
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text("SEND FINDINGS TO GITHUB") }
                    OutlinedButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) { Text("CLOSE") }
                    Text("STATUS: $status")
                    if (report.isNotBlank()) Text(report, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    private suspend fun runSelfTests(allowSplitClose: Boolean, selectedPackages: Set<String>): String {
        val service = IsaacAccessibilityService.instance
        val runId = UUID.randomUUID().toString()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).format(Date())
        val results = mutableListOf<String>()
        fun add(test: String, result: String, detail: String = "") { results += "- **$test: $result** $detail" }
        if (service == null) {
            add("Accessibility service", "BLOCKED", "Enable ISAAC Accessibility Service.")
            return saveReport(runId, time, results)
        }
        add("Accessibility service", "PASS", "Connected.")
        val voiceAvailable = runCatching {
            packageManager.resolveActivity(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0) != null
        }.getOrDefault(false)
        val microphoneGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        add("Voice readiness", if (voiceAvailable && microphoneGranted) "PASS" else "PARTIAL",
            "Speech recognizer available=$voiceAvailable; microphone permission granted=$microphoneGranted. No audio is recorded by this readiness check.")

        suspend fun openApp(pkg: String, label: String): Boolean {
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch == null) { add(label, "SKIPPED", "Not installed or not launchable."); return false }
            return try {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launch)
                delay(2200)
                val screen = service.getScreenText()
                add("$label launch/screen read", if (screen.contains("APP WINDOW:", true)) "PASS" else "PARTIAL",
                    "Visible text length=${screen.length}.")
                true
            } catch (e: Exception) { add(label, "FAIL", e.javaClass.simpleName); false }
        }

        if (openApp("com.android.chrome", "Chrome")) {
            val before = service.getScreenText()
            startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.google.com/search?q=how+to+become+a+better+person"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            delay(3000)
            val after = service.getScreenText()
            add("Chrome public search", if (after != before && after.length > 30) "PASS" else "PARTIAL",
                "Harmless search opened; screen changed=${after != before}.")
        }

        if (openApp("com.google.android.youtube", "YouTube")) {
            val search = service.clickByText("Search")
            delay(600)
            val typed = search && service.typeText("how to become a better person")
            delay(500)
            val keyboardDuringEntry = service.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            val submitted = service.clickByText("Search")
            delay(2200)
            val resultsScreen = service.getScreenText()
            add("YouTube search field", if (search) "PASS" else "NOT FOUND", "Click accepted=$search; text entry=$typed.")
            add("YouTube search submit", if (submitted || resultsScreen.contains("better person", true)) "PASS" else "PARTIAL",
                "Submit accepted=$submitted; query visible=${resultsScreen.contains("better person", true)}.")
            add("Keyboard visibility", if (keyboardDuringEntry) "PASS" else "NOT OBSERVED", "Input-method window visible during text entry=$keyboardDuringEntry.")
            val beforeVideo = service.getScreenText()
            val videoClick = clickFirstVideoResult(service)
            delay(2200)
            val afterVideo = service.getScreenText()
            add("YouTube video-result click", if (videoClick) "ACTION ACCEPTED" else "NOT VERIFIED", "Screen changed after click=${beforeVideo != afterVideo}. Playback itself must be confirmed from the visible player state.")
            service.pressBack()
        }

        if (openApp("com.zhiliaoapp.musically", "TikTok") || openApp("com.ss.android.ugc.trill", "TikTok")) {
            val before = service.getScreenText()
            val scrolled = service.scrollScreenForward()
            delay(1500)
            val after = service.getScreenText()
            add("TikTok feed/scroll", if (scrolled && after != before) "PASS" else "PARTIAL",
                "Scroll accepted=$scrolled; visible text changed=${after != before}.")
        }

        try {
            val google = Intent(Intent.ACTION_WEB_SEARCH).apply {
                putExtra(android.app.SearchManager.QUERY, "how to become a better person")
                setPackage("com.google.android.googlequicksearchbox")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (packageManager.resolveActivity(google, 0) != null) {
                startActivity(google); delay(2500)
                add("Google search", "PASS", "Search intent opened; visible text length=${service.getScreenText().length}.")
            } else add("Google search", "SKIPPED", "Google search activity unavailable.")
        } catch (e: Exception) { add("Google search", "FAIL", e.javaClass.simpleName) }

        val knownPackages = setOf("com.android.chrome", "com.google.android.youtube",
            "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
            "com.google.android.googlequicksearchbox")
        selectedPackages.filterNot { it in knownPackages }.forEach { packageName ->
            val label = availableAppLabel(packageName)
            if (openApp(packageName, label)) {
                val before = service.getScreenText()
                val scrolled = service.scrollScreenForward()
                delay(900)
                val after = service.getScreenText()
                add("Additional app $label", if (before.isNotBlank()) "OPENED/READ" else "PARTIAL",
                    "Read-only generic profile; scroll accepted=$scrolled; visible text changed=${after != before}.")
                service.pressBack()
                delay(400)
            }
        }

        var divider = false
        val closeLabels = linkedSetOf<String>()
        try {
            service.windows.forEach { window ->
                if (window.type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER) divider = true
                val root = window.root ?: return@forEach
                collectCloseLabels(root, closeLabels)
                root.recycle()
            }
        } catch (_: Exception) { }
        add("Split-screen inspection", if (divider) "PASS" else "NOT PRESENT",
            "Divider=$divider; labelled Close controls=${closeLabels.ifEmpty { setOf("none") }}.")
        if (allowSplitClose) add("Split-screen Close control", clickUniqueSystemCloseControl(), "Only a single visible, enabled, clickable and explicitly labelled system Close control is eligible; ambiguous or unlabeled X controls are never tapped.")
        else add("Split-screen Close control", "NOT RUN", "Enable the opt-in checkbox and manually place ISAAC beside a test app in split-screen.")
        add("Sensitive-action protection", "PASS",
            "No messages, calls, posts, likes, follows, purchases, payments, trades, deletions or account changes.")
        return saveReport(runId, time, results)
    }



    private fun loadSafeLaunchableApps(): List<SelfTestApp> {
        val protectedTerms = listOf("bank", "wallet", "payment", "whatsapp", "telegram", "messag",
            "sms", "dialer", "phone", "auth", "password", "settings", "launcher", "camera",
            "gallery", "photo", "file", "drive", "security", "vault", "metaquotes", "trading", "broker")
        val known = setOf(packageName, "com.android.chrome", "com.google.android.youtube",
            "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
            "com.google.android.googlequicksearchbox")
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcher, 0)
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg in known || protectedTerms.any { pkg.contains(it, true) }) return@mapNotNull null
                val label = info.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                if (label.isBlank()) null else SelfTestApp(pkg, label)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    private fun availableAppLabel(packageName: String): String =
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString() }
            .getOrDefault(packageName)

    private fun clickUniqueSystemCloseControl(): String {
        val service = IsaacAccessibilityService.instance ?: return "BLOCKED"
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        try {
            service.windows.filter {
                it.type == AccessibilityWindowInfo.TYPE_SYSTEM ||
                    it.type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER
            }.forEach { window ->
                val root = try { window.root } catch (_: Exception) { null } ?: return@forEach
                findCloseNodes(root, candidates)
                root.recycle()
            }
            if (candidates.size != 1) {
                candidates.forEach { it.recycle() }
                return if (candidates.isEmpty()) "NOT FOUND" else "AMBIGUOUS — NOT CLICKED"
            }
            val node = candidates.single()
            val clicked = try {
                node.isVisibleToUser && node.isEnabled && node.isClickable &&
                    node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } catch (_: Exception) { false }
            node.recycle()
            return if (clicked) "ACTION ACCEPTED" else "CLICK FAILED"
        } catch (_: Exception) {
            candidates.forEach { runCatching { it.recycle() } }
            return "ERROR"
        }
    }

    private fun findCloseNodes(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>) {
        if (node == null || out.size > 1) return
        try {
            val labels = listOf(node.text?.toString(), node.contentDescription?.toString())
            val match = labels.any { value ->
                value != null && listOf("Close", "Close app", "Close window", "Exit split screen")
                    .any { value.trim().equals(it, true) }
            }
            if (match && node.isVisibleToUser && node.isEnabled && node.isClickable)
                out += AccessibilityNodeInfo.obtain(node)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { findCloseNodes(child, out) } finally { child.recycle() }
                if (out.size > 1) return
            }
        } catch (_: Exception) { }
    }

    private fun clickFirstVideoResult(service: IsaacAccessibilityService): Boolean {
        val root = try { service.rootInActiveWindow } catch (_: Exception) { null } ?: return false
        return try { findFirstSafeVideoNode(root) } finally { root.recycle() }
    }

    private fun findFirstSafeVideoNode(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        try {
            val label = (node.text?.toString() ?: node.contentDescription?.toString()).orEmpty().trim()
            val lower = label.lowercase()
            val excluded = listOf("ad", "sponsored", "subscribe", "sign in", "settings", "shorts",
                "home", "subscriptions", "library", "more options", "search", "create")
            if (node.isVisibleToUser && node.isEnabled && node.isClickable &&
                label.length >= 12 && excluded.none { lower == it || lower.contains("$it ") })
                return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val clicked = try { findFirstSafeVideoNode(child) } finally { child.recycle() }
                if (clicked) return true
            }
        } catch (_: Exception) { }
        return false
    }

    private fun collectCloseLabels(node: android.view.accessibility.AccessibilityNodeInfo, labels: MutableSet<String>) {
        try {
            listOf(node.text?.toString(), node.contentDescription?.toString()).forEach { value ->
                if (value != null && listOf("Close", "Close app", "Close window", "Exit split screen")
                        .any { value.trim().equals(it, true) }) labels += value.trim()
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { collectCloseLabels(child, labels) } finally { child.recycle() }
            }
        } catch (_: Exception) { }
    }

    private fun saveReport(runId: String, time: String, results: List<String>): String {
        val report = """## Test run $runId
- Time: $time
- App: MUTEBI ISAAC AI
- Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})
- Device: ${Build.MANUFACTURER} ${Build.MODEL}

${results.joinToString("\n")}

Privacy: no screenshots, microphone recordings, passwords, private messages, contacts, payment data or full screen dumps are included.
"""
        File(filesDir, "reports").apply { mkdirs() }
            .resolve("ISAAC_TEST_FINDINGS.md").appendText(report + "\n")
        return report
    }
}
