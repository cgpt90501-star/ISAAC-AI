package com.mutebi.isaacai

import android.Manifest
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.Locale

private const val CHARGING_CHANNEL_ID = "isaac_charging_guidance"
private const val CHARGING_NOTIFICATION_ID = 74110

@Composable
fun DeviceCareScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    var refreshKey by remember { mutableIntStateOf(0) }
    var chargingConnected by remember { mutableStateOf(isDeviceCharging(context)) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshKey++
        Toast.makeText(
            context,
            if (granted) "Permission granted." else "Permission was not granted. You can enable it later in Android settings.",
            Toast.LENGTH_LONG
        ).show()
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                chargingConnected = intent?.action == Intent.ACTION_POWER_CONNECTED
                refreshKey++
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        onDispose {
            try { context.unregisterReceiver(receiver) } catch (_: Exception) { }
        }
    }

    val batteryIntent = remember(refreshKey) {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }
    val batteryLevel = batteryIntent?.let {
        val level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level >= 0 && scale > 0) (level * 100) / scale else -1
    } ?: -1
    val temperature = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
    val temperatureText = if (temperature >= 0) String.format(Locale.getDefault(), "%.1f°C", temperature / 10f) else "Unavailable"
    val freeStorageMb = remember(refreshKey) {
        try {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes / (1024L * 1024L)
        } catch (_: Exception) { -1L }
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF050505))
            .verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("DEVICE CARE", color = Color(0xFFFFD700), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("ISAAC · PHONE PROTECTION AND SETTINGS", color = Color.LightGray, fontSize = 10.sp)
            }
            Button(onClick = onClose, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) {
                Text("BACK")
            }
        }

        DeviceCareCard(
            "Battery Guardian",
            "Battery level: " + if (batteryLevel >= 0) "$batteryLevel%" else "Unavailable",
            "Battery temperature: $temperatureText. ISAAC can report information exposed by Android; this is not a full Samsung hardware health test."
        )
        DeviceCareCard(
            "Smart Charging Assistant",
            if (chargingConnected || isDeviceCharging(context)) "Charger connected" else "No charger detected",
            "When charging is detected, ISAAC can show a small notification with safe charging advice. It cannot increase the electrical power supported by your charger or phone."
        )
        DeviceCareAction(
            "Smart App Sleep",
            "Open Android app-usage settings and Samsung app controls. ISAAC cannot force another app into Samsung Sleeping Apps without privileged system access.",
            "OPEN APP USAGE SETTINGS"
        ) {
            openDeviceCareSettings(context, Settings.ACTION_USAGE_ACCESS_SETTINGS, "Settings → Apps → Special access → Usage data access")
        }

        PermissionNavigatorSection(
            context = context,
            onRefresh = { refreshKey++ },
            onRequestPermission = { permission -> permissionLauncher.launch(permission) }
        )

        DeviceCareAction(
            "ISAAC Data Saver",
            "Open Android data-usage controls. The existing Workspace Data Saver can reduce optional refreshes; this shortcut opens system data controls.",
            "OPEN DATA USAGE SETTINGS"
        ) {
            openDeviceCareSettings(context, Settings.ACTION_DATA_USAGE_SETTINGS, "Settings → Connections → Data usage")
        }
        DeviceCareAction(
            "Performance Guardian",
            "ISAAC app storage available: " + if (freeStorageMb >= 0) "$freeStorageMb MB" else "Unavailable" +
                ". ISAAC can monitor its own storage and guide you through Android app controls; it cannot terminate or repair other apps freely.",
            "OPEN ISAAC APP SETTINGS"
        ) {
            openDeviceCareSettings(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "Settings → Apps → ISAAC", Uri.parse("package:" + context.packageName))
        }
        DeviceCareAction(
            "Connectivity Recovery Assistant",
            "Open Android wireless settings to investigate Wi-Fi and Bluetooth. This does not bypass Samsung firmware or hardware faults.",
            "OPEN WI-FI SETTINGS"
        ) {
            openDeviceCareSettings(context, Settings.ACTION_WIFI_SETTINGS, "Settings → Connections → Wi-Fi")
        }
        DeviceCareAction(
            "Bluetooth Diagnostics",
            "Open Bluetooth settings to inspect whether Android allows the wireless radio to be enabled.",
            "OPEN BLUETOOTH SETTINGS"
        ) {
            openDeviceCareSettings(context, Settings.ACTION_BLUETOOTH_SETTINGS, "Settings → Connections → Bluetooth")
        }

        Button(
            onClick = { refreshKey++; chargingConnected = isDeviceCharging(context) },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))
        ) { Text("CHECK DEVICE AGAIN") }

        Text(
            "Android remains in control of protected permissions. ISAAC checks access, explains why it is needed, opens the appropriate system screen or requests a normal permission, and lets you check again.",
            color = Color.LightGray,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun DeviceCareCard(title: String, status: String, description: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF171717))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Color(0xFFFFD700), fontWeight = FontWeight.Bold)
            Text(status, color = Color.White, fontSize = 13.sp)
            Text(description, color = Color.LightGray, fontSize = 10.sp)
        }
    }
}

@Composable
private fun DeviceCareAction(title: String, description: String, buttonLabel: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF171717))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = Color(0xFFFFD700), fontWeight = FontWeight.Bold)
            Text(description, color = Color.LightGray, fontSize = 10.sp)
            Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))) {
                Text(buttonLabel, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun PermissionNavigatorSection(
    context: Context,
    onRefresh: () -> Unit,
    onRequestPermission: (String) -> Unit
) {
    val normalPermissions = buildList {
        add(Triple("Microphone", Manifest.permission.RECORD_AUDIO, "Voice commands and hands-free listening"))
        add(Triple("Camera", Manifest.permission.CAMERA, "Camera-based assistant features"))
        if (Build.VERSION.SDK_INT >= 33) {
            add(Triple("Notifications", Manifest.permission.POST_NOTIFICATIONS, "Show charging and assistant notifications"))
        }
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF171717))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("PERMISSION NAVIGATOR", color = Color(0xFFFFD700), fontWeight = FontWeight.Bold)
            Text("Normal permissions can be requested here. Special Android access opens its own system settings page.", color = Color.LightGray, fontSize = 10.sp)
            normalPermissions.forEach { item ->
                val granted = item.first == "Notifications" && Build.VERSION.SDK_INT < 33 ||
                    ContextCompat.checkSelfPermission(context, item.second) == PackageManager.PERMISSION_GRANTED
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.first + if (granted) " · Granted" else " · Not granted", color = if (granted) Color(0xFF70D890) else Color.White, fontSize = 12.sp)
                        Text(item.third, color = Color.LightGray, fontSize = 10.sp)
                    }
                    Button(
                        onClick = {
                            if (!granted) onRequestPermission(item.second)
                            else Toast.makeText(context, item.first + " access is already granted.", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))
                    ) { Text(if (granted) "READY" else "ENABLE", fontSize = 10.sp) }
                }
            }
            val specialAccess = listOf(
                Triple("Notification access", "Read supported notification previews", Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                Triple("Accessibility service", "Approved screen reading and interaction", Settings.ACTION_ACCESSIBILITY_SETTINGS),
                Triple("Usage access", "App usage checks for Smart App Sleep guidance", Settings.ACTION_USAGE_ACCESS_SETTINGS),
                Triple("Display over other apps", "Floating ISAAC avatar permission", Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
                Triple("Battery optimization", "Review background battery restrictions", Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                Triple("Default assistant", "Choose ISAAC as assistant if Android offers it", Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            )
            specialAccess.forEach { item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val status = specialAccessStatus(context, item.first)
                        Text(item.first + " · " + status, color = if (status == "Granted" || status == "Available") Color(0xFF70D890) else Color.White, fontSize = 12.sp)
                        Text(item.second, color = Color.LightGray, fontSize = 10.sp)
                    }
                    Button(
                        onClick = {
                            openDeviceCareSettings(context, item.third, "Android special app access → " + item.first)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = Color(0xFFFFD700))
                    ) { Text("OPEN", fontSize = 10.sp) }
                }
            }
            Button(onClick = onRefresh, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242424), contentColor = Color.White)) {
                Text("RECHECK PERMISSIONS")
            }
        }
    }
}

private fun specialAccessStatus(context: Context, label: String): String {
    return try {
        when (label) {
            "Notification access" -> {
                val component = ComponentName(context, IsaacNotificationListenerService::class.java)
                val enabled = if (Build.VERSION.SDK_INT >= 27) {
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    manager.isNotificationListenerAccessGranted(component)
                } else {
                    val raw = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
                    raw.split(":").any { ComponentName.unflattenFromString(it) == component }
                }
                if (enabled) "Granted" else "Not granted"
            }
            "Accessibility service" -> {
                val raw = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                val component = ComponentName(context, IsaacAccessibilityService::class.java)
                if (raw.split(":").any { ComponentName.unflattenFromString(it) == component }) "Granted" else "Not granted"
            }
            "Usage access" -> {
                val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
                val mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
                if (mode == AppOpsManager.MODE_ALLOWED) "Granted" else "Not granted"
            }
            "Display over other apps" -> {
                if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context)) "Granted" else "Not granted"
            }
            "Battery optimization" -> {
                val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                if (Build.VERSION.SDK_INT < 23 || power.isIgnoringBatteryOptimizations(context.packageName)) "Granted" else "Restricted"
            }
            "Default assistant" -> {
                if (Build.VERSION.SDK_INT >= 29) {
                    val roles = context.getSystemService(Context.ROLE_SERVICE) as RoleManager
                    if (!roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) "Unavailable on this Android version"
                    else if (roles.isRoleHeld(RoleManager.ROLE_ASSISTANT)) "Granted" else "Not selected"
                } else "Check Android support"
            }
            else -> "Check in Android"
        }
    } catch (_: Exception) {
        "Could not verify"
    }
}

private fun openDeviceCareSettings(context: Context, action: String, fallbackPath: String, data: Uri? = null) {
    try {
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (data != null) intent.data = data
        context.startActivity(intent)
    } catch (_: Exception) {
        try {
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(fallback)
            Toast.makeText(context, "Open Android Settings → " + fallbackPath, Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(context, "Could not open settings. Open Android Settings → " + fallbackPath, Toast.LENGTH_LONG).show()
        }
    }
}

private fun isDeviceCharging(context: Context): Boolean {
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
}

class IsaacChargingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_POWER_CONNECTED) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHARGING_CHANNEL_ID, "ISAAC Charging Assistant", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val openApp = PendingIntent.getActivity(
            context,
            CHARGING_NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHARGING_CHANNEL_ID) else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(R.drawable.ic_isaac_launcher)
            .setContentTitle("ISAAC · Charging detected")
            .setContentText("Keep the phone cool and use a suitable charger and cable.")
            .setStyle(Notification.BigTextStyle().bigText("Charging has started. Use a suitable charger and cable, avoid heavy use if the phone becomes hot, and keep the phone ventilated. ISAAC cannot increase the hardware charging limit."))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        try { manager.notify(CHARGING_NOTIFICATION_ID, notification) } catch (_: SecurityException) { }
    }
}
