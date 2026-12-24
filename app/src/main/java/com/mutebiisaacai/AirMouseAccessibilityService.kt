package com.mutebi.isaacai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import kotlin.math.max

class AirMouseAccessibilityService : AccessibilityService() {
    @Volatile private var busy = false

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() { busy = false }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    private fun dispatch(paths: List<Pair<Path, Long>>): Boolean {
        if (Build.VERSION.SDK_INT < 24 || busy || paths.isEmpty()) return false
        return try {
            val builder = GestureDescription.Builder()
            paths.forEach { (path, duration) ->
                builder.addStroke(GestureDescription.StrokeDescription(path, 0L, max(1L, duration)))
            }
            busy = true
            dispatchGesture(builder.build(), object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { busy = false }
                override fun onCancelled(gestureDescription: GestureDescription?) { busy = false }
            }, null)
        } catch (_: Exception) {
            busy = false
            false
        }
    }

    companion object {
        @Volatile private var instance: AirMouseAccessibilityService? = null

        fun tap(x: Float, y: Float) {
            val path = Path().apply { moveTo(x, y); lineTo(x + 1f, y + 1f) }
            instance?.dispatch(listOf(path to 65L))
        }

        fun longPress(x: Float, y: Float) {
            val path = Path().apply { moveTo(x, y) }
            instance?.dispatch(listOf(path to 720L))
        }

        fun drag(x1: Float, y1: Float, x2: Float, y2: Float) {
            val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
            instance?.dispatch(listOf(path to 70L))
        }

        fun scroll(delta: Float) {
            val service = instance ?: return
            val metrics = service.resources.displayMetrics
            val x = metrics.widthPixels * 0.5f
            val height = metrics.heightPixels.toFloat()
            val distance = (kotlin.math.abs(delta) * 3f).coerceIn(18f, height * 0.38f)
            val center = height * 0.5f
            val startY = if (delta > 0) center + distance * 0.5f else center - distance * 0.5f
            val endY = if (delta > 0) center - distance * 0.5f else center + distance * 0.5f
            val path = Path().apply { moveTo(x, startY); lineTo(x, endY) }
            service.dispatch(listOf(path to (90L + (kotlin.math.abs(delta) * 1.2f).toLong()).coerceIn(90L, 320L)))
        }

        fun twoFinger(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float) {
            val first = Path().apply { moveTo(ax, ay); lineTo(bx, by) }
            val second = Path().apply { moveTo(cx, cy); lineTo(dx, dy) }
            instance?.dispatch(listOf(first to 50L, second to 50L))
        }
    }
}
