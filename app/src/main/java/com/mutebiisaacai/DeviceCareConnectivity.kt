package com.mutebi.isaacai

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

private val isaacGold = Color(0xFFFFD700)
private val isaacPanel = Color(0xFF171717)

@SuppressLint("MissingPermission")
@Composable
fun DeviceCareConnectivitySection() {
    val context = LocalContext.current
    val wifiManager = remember(context) {
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }
    val bluetoothAdapter = remember { BluetoothAdapter.getDefaultAdapter() }
    var wifiStatus by remember { mutableStateOf("Not checked yet") }
    var bluetoothStatus by remember { mutableStateOf("Not checked yet") }
    var wifiScanStatus by remember { mutableStateOf("No scan performed") }
    var bluetoothScanStatus by remember { mutableStateOf("No scan performed") }
    var wifiNames by remember { mutableStateOf(emptyList<String>()) }
    val bluetoothDevices = remember { mutableStateListOf<BluetoothDevice>() }
    var permissionStatus by remember { mutableStateOf("") }
    var selectedWifi by remember { mutableStateOf("") }

    fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun locationServicesEnabled(): Boolean {
        return try {
            val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            if (Build.VERSION.SDK_INT >= 28) manager.isLocationEnabled
            else {
                @Suppress("DEPRECATION")
                manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }
        } catch (_: Exception) { false }
    }

    fun wifiPermissions(): Array<String> {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) permissions += Manifest.permission.NEARBY_WIFI_DEVICES
        return permissions.distinct().toTypedArray()
    }

    fun bluetoothPermissions(): Array<String> {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            permissions += Manifest.permission.BLUETOOTH_SCAN
            permissions += Manifest.permission.BLUETOOTH_CONNECT
        } else {
            permissions += Manifest.permission.ACCESS_FINE_LOCATION
        }
        return permissions.toTypedArray()
    }

    fun allConnectivityPermissions(): Array<String> =
        (wifiPermissions().toList() + bluetoothPermissions().toList()).distinct().toTypedArray()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.all { it }
        permissionStatus = if (granted) "Required nearby-device permissions granted." else
            "Some permissions were declined. Scanning needs the relevant permission and, on Android 11, Location services enabled."
    }

    DisposableEffect(context, wifiManager) {
        val wifiReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != WifiManager.SCAN_RESULTS_AVAILABLE_ACTION) return
                if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    !hasPermission(Manifest.permission.ACCESS_WIFI_STATE)
                ) {
                    wifiScanStatus = "Wi-Fi scan permission is no longer available. Grant it again before scanning."
                    return
                }
                val successful = intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)
                try {
                    val results = wifiManager?.scanResults.orEmpty()
                    wifiNames = results
                        .mapNotNull { result ->
                            val name = result.SSID?.trim().orEmpty()
                            if (name.isBlank() || name == "<unknown ssid>") null
                            else "$name  ·  ${result.level} dBm"
                        }
                        .distinct()
                        .take(30)
                    wifiScanStatus = when {
                        !successful -> "Android returned cached results or throttled this scan. Showing any results it made available."
                        wifiNames.isEmpty() -> "Scan completed, but Android returned no visible network names."
                        else -> "Scan completed. ${wifiNames.size} network(s) found."
                    }
                } catch (e: SecurityException) {
                    wifiScanStatus = "Wi-Fi scan permission was denied by Android."
                } catch (_: Exception) {
                    wifiScanStatus = "Android could not return Wi-Fi scan results."
                }
            }
        }
        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(wifiReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(wifiReceiver, filter)
            }
        } catch (_: Exception) { }
        onDispose {
            try { context.unregisterReceiver(wifiReceiver) } catch (_: Exception) { }
        }
    }

    DisposableEffect(context, bluetoothAdapter) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        try {
                            val device = if (Build.VERSION.SDK_INT >= 33) {
                                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                            } else {
                                @Suppress("DEPRECATION")
                                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                            }
                            if (device != null && bluetoothDevices.none { it.address == device.address }) {
                                bluetoothDevices.add(device)
                            }
                        } catch (_: SecurityException) {
                            bluetoothScanStatus = "Android denied access to Bluetooth device details."
                        }
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        bluetoothScanStatus = "Bluetooth discovery finished. ${bluetoothDevices.size} device(s) found."
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, filter)
            }
        } catch (_: Exception) { }
        onDispose {
            try {
                if (bluetoothAdapter?.isDiscovering == true && (Build.VERSION.SDK_INT < 31 || hasPermission(Manifest.permission.BLUETOOTH_SCAN))) {
                    bluetoothAdapter.cancelDiscovery()
                }
            } catch (_: Exception) { }
            try { context.unregisterReceiver(receiver) } catch (_: Exception) { }
        }
    }

    fun diagnose() {
        wifiStatus = try {
            when (wifiManager?.wifiState) {
                WifiManager.WIFI_STATE_ENABLED -> "Wi-Fi radio is ON and Android reports it enabled."
                WifiManager.WIFI_STATE_DISABLED -> "Wi-Fi radio is OFF. ISAAC cannot force it on; use the Android approval panel below."
                WifiManager.WIFI_STATE_ENABLING -> "Android reports Wi-Fi is still trying to turn on."
                WifiManager.WIFI_STATE_DISABLING -> "Android reports Wi-Fi is turning off."
                else -> "Wi-Fi service did not report a normal radio state. This may indicate a system-service or driver problem."
            }
        } catch (_: Exception) { "ISAAC could not read Wi-Fi radio state. Android may be restricting the service." }

        bluetoothStatus = try {
            when (bluetoothAdapter?.state) {
                null -> "No Bluetooth adapter was exposed to Android on this device."
                BluetoothAdapter.STATE_ON -> "Bluetooth radio is ON and Android reports it enabled."
                BluetoothAdapter.STATE_OFF -> "Bluetooth radio is OFF. ISAAC can request Android's enable approval."
                BluetoothAdapter.STATE_TURNING_ON -> "Android reports Bluetooth is still trying to turn on."
                BluetoothAdapter.STATE_TURNING_OFF -> "Android reports Bluetooth is turning off."
                else -> "Bluetooth service returned an unknown state. A system-service or driver issue is possible."
            }
        } catch (_: SecurityException) {
            "Android requires Bluetooth permission before ISAAC can inspect the adapter."
        } catch (_: Exception) { "ISAAC could not read Bluetooth state." }
    }

    fun startWifiScan() {
        if (wifiPermissions().any { !hasPermission(it) }) {
            permissionStatus = "ISAAC needs Wi-Fi scan permissions before it can scan."
            permissionLauncher.launch(wifiPermissions())
            return
        }
        if (!locationServicesEnabled()) {
            wifiScanStatus = "Turn on Android Location services to allow Wi-Fi scanning on this phone's Android version."
            return
        }
        val manager = wifiManager
        if (manager == null) {
            wifiScanStatus = "Android did not expose its Wi-Fi system service to ISAAC."
            return
        }
        if (!manager.isWifiEnabled) {
            wifiScanStatus = "Wi-Fi radio is OFF. Request Android to switch it on first."
            return
        }
        wifiScanStatus = "Asking Android to scan…"
        try {
            val accepted = manager.startScan()
            if (!accepted) {
                val cached = manager.scanResults.orEmpty()
                wifiNames = cached.mapNotNull { r ->
                    val name = r.SSID?.trim().orEmpty()
                    if (name.isBlank() || name == "<unknown ssid>") null else "$name  ·  ${r.level} dBm"
                }.distinct().take(30)
                wifiScanStatus = "Android did not start a fresh scan (possibly rate-limited). Showing ${wifiNames.size} cached result(s), if available."
            }
        } catch (_: SecurityException) {
            wifiScanStatus = "Permission denied while requesting a Wi-Fi scan."
        } catch (_: Exception) {
            wifiScanStatus = "The Android Wi-Fi scanning service did not respond."
        }
    }

    fun startBluetoothScan() {
        if (bluetoothPermissions().any { !hasPermission(it) }) {
            permissionStatus = "ISAAC needs Bluetooth discovery permissions before it can scan."
            permissionLauncher.launch(bluetoothPermissions())
            return
        }
        if (Build.VERSION.SDK_INT <= 30 && !locationServicesEnabled()) {
            bluetoothScanStatus = "Turn on Android Location services to allow Bluetooth discovery on this Android version."
            return
        }
        if (bluetoothAdapter == null) {
            bluetoothScanStatus = "Android does not expose a Bluetooth adapter. Check device hardware or firmware."
            return
        }
        if (!bluetoothAdapter.isEnabled) {
            bluetoothScanStatus = "Bluetooth is OFF. Use ENABLE BLUETOOTH to request Android's approval first."
            return
        }
        try {
            bluetoothDevices.clear()
            bluetoothScanStatus = "Searching for nearby discoverable Bluetooth devices…"
            bluetoothAdapter.cancelDiscovery()
            val started = bluetoothAdapter.startDiscovery()
            if (!started) bluetoothScanStatus = "Android refused to start Bluetooth discovery. Check permissions, radio state, and system service."
        } catch (_: SecurityException) {
            bluetoothScanStatus = "Android denied Bluetooth scan permission."
        } catch (_: Exception) {
            bluetoothScanStatus = "Bluetooth discovery could not start."
        }
    }

    val bluetoothEnableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (bluetoothAdapter?.isEnabled == true) {
            bluetoothStatus = "Bluetooth is switched on. ISAAC is starting a nearby-device scan."
            startBluetoothScan()
        } else {
            bluetoothStatus = "Bluetooth was not enabled. Android did not approve or complete the request."
        }
    }

    val wifiPanelLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (wifiManager?.isWifiEnabled == true) {
            wifiScanStatus = "Wi-Fi is enabled. ISAAC is starting a network scan."
            startWifiScan()
        } else {
            wifiScanStatus = "Wi-Fi is still off. Android did not complete the enable request."
        }
    }

    LaunchedEffect(Unit) { diagnose() }

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Text("CONNECTIVITY RECOVERY", color = isaacGold, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(
            "ISAAC checks the wireless radios themselves. If a radio does not respond, it reports that instead of pretending a settings shortcut repaired it.",
            color = Color.LightGray, fontSize = 10.sp
        )

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = isaacPanel)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("WI-FI SYSTEM CHECK", color = isaacGold, fontWeight = FontWeight.Bold)
                Text(wifiStatus, color = Color.White, fontSize = 12.sp)
                Text(wifiScanStatus, color = Color.LightGray, fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Button(onClick = { diagnose() }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = isaacGold)) { Text("CHECK RADIO", fontSize = 10.sp) }
                    Button(onClick = { startWifiScan() }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = isaacGold)) { Text("SCAN WI-FI", fontSize = 10.sp) }
                }
                Button(
                    onClick = {
                        try {
                            val intent = if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_WIFI)
                                else Intent(Settings.ACTION_WIFI_SETTINGS)
                            wifiPanelLauncher.launch(intent)
                        } catch (_: Exception) {
                            try { wifiPanelLauncher.launch(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (_: Exception) {
                                wifiScanStatus = "Android could not open its Wi-Fi control panel."
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242424), contentColor = Color.White)
                ) { Text("REQUEST WI-FI ENABLE PANEL", fontSize = 10.sp) }
                if (wifiNames.isNotEmpty()) {
                    Text("NETWORKS DETECTED", color = isaacGold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    wifiNames.forEach { item ->
                        Button(
                            onClick = {
                                selectedWifi = item.substringBefore("  ·  ")
                                try {
                                    val intent = if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_WIFI)
                                        else Intent(Settings.ACTION_WIFI_SETTINGS)
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                    try { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (_: Exception) { }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242424), contentColor = Color.White)
                        ) { Text(item + "  ·  SELECT", fontSize = 10.sp) }
                    }
                    if (selectedWifi.isNotBlank()) {
                        Text("Selected: $selectedWifi. Complete the connection in Android's Wi-Fi panel; ISAAC does not collect or store your Wi-Fi password.", color = Color.LightGray, fontSize = 10.sp)
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = isaacPanel)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("BLUETOOTH SYSTEM CHECK", color = isaacGold, fontWeight = FontWeight.Bold)
                Text(bluetoothStatus, color = Color.White, fontSize = 12.sp)
                Text(bluetoothScanStatus, color = Color.LightGray, fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Button(onClick = { diagnose() }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = isaacGold)) { Text("CHECK RADIO", fontSize = 10.sp) }
                    Button(onClick = { startBluetoothScan() }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = isaacGold)) { Text("SCAN DEVICES", fontSize = 10.sp) }
                }
                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 31 && !hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
                            permissionLauncher.launch(bluetoothPermissions())
                        } else {
                            try { bluetoothEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                            catch (_: Exception) { bluetoothStatus = "Android could not show its Bluetooth approval dialog." }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242424), contentColor = Color.White)
                ) { Text("ENABLE BLUETOOTH WITH ANDROID APPROVAL", fontSize = 10.sp) }

                bluetoothDevices.forEach { device ->
                    val displayName = try {
                        val name = device.name
                        if (name.isNullOrBlank()) "Unnamed device" else name
                    } catch (_: SecurityException) { "Bluetooth device" }
                    val bonded = try { device.bondState == BluetoothDevice.BOND_BONDED } catch (_: Exception) { false }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(displayName, color = Color.White, fontSize = 12.sp)
                            Text(device.address, color = Color.LightGray, fontSize = 9.sp)
                            Text(if (bonded) "Already paired" else "Not paired", color = if (bonded) Color(0xFF70D890) else Color.LightGray, fontSize = 9.sp)
                        }
                        Button(
                            onClick = {
                                try {
                                    if (!bonded) {
                                        val started = device.createBond()
                                        bluetoothScanStatus = if (started) "Pairing request sent. Complete any Android confirmation shown on screen."
                                            else "Android could not start pairing with this device."
                                    } else {
                                        bluetoothScanStatus = "This device is paired. Actual connection depends on its Bluetooth profile; ISAAC cannot force unsupported profiles to connect."
                                    }
                                } catch (_: SecurityException) {
                                    bluetoothScanStatus = "Android denied Bluetooth pairing permission."
                                } catch (_: Exception) {
                                    bluetoothScanStatus = "Pairing failed. The device may be out of range or reject pairing."
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF332A13), contentColor = isaacGold)
                        ) { Text(if (bonded) "PAIRED" else "PAIR", fontSize = 10.sp) }
                    }
                }
            }
        }

        if (permissionStatus.isNotBlank()) {
            Text(permissionStatus, color = Color(0xFFFFD27A), fontSize = 10.sp)
        }
        Text(
            "Important diagnosis limit: Android apps cannot repair a damaged Wi-Fi/Bluetooth chip, radio firmware, or protected system driver. A scan failure alone does not prove hardware damage. ISAAC reports the evidence it can read; a technician may still need to test firmware and hardware.",
            color = Color.LightGray, fontSize = 10.sp
        )
        Button(
            onClick = { permissionLauncher.launch(allConnectivityPermissions()) },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242424), contentColor = Color.White)
        ) { Text("CHECK / REQUEST CONNECTIVITY PERMISSIONS") }
    }
}
