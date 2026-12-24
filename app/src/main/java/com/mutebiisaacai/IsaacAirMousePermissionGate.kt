package com.mutebi.isaacai

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat

internal object IsaacAirMousePermissionGate {
    fun toggle(context: Context) {
        if (IsaacAirMouseService.running) {
            context.stopService(Intent(context, IsaacAirMouseService::class.java))
            Toast.makeText(context, "Hand Control stopped", Toast.LENGTH_SHORT).show()
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(context, "Allow Camera permission, then tap Hand Control again.", Toast.LENGTH_LONG).show()
            if (context is Activity) context.requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_REQUEST)
            return
        }
        if (!Settings.canDrawOverlays(context)) {
            Toast.makeText(context, "Allow Display over other apps, then tap Hand Control again.", Toast.LENGTH_LONG).show()
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (!isAccessibilityEnabled(context)) {
            Toast.makeText(context, "Enable ISAAC Air Mouse Accessibility, then tap Hand Control again.", Toast.LENGTH_LONG).show()
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val start = Intent(context, IsaacAirMouseService::class.java)
        ContextCompat.startForegroundService(context, start)
        Toast.makeText(context, "Hand Control starting", Toast.LENGTH_SHORT).show()
    }

    private fun isAccessibilityEnabled(context: Context): Boolean {
        return try {
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val target = ComponentName(context, AirMouseAccessibilityService::class.java)
            enabled.split(':').mapNotNull(ComponentName::unflattenFromString).any { it == target }
        } catch (_: Exception) { false }
    }

    private const val CAMERA_REQUEST = 711
}
