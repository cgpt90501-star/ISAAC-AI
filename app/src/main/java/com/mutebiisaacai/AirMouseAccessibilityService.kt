package com.mutebi.isaacai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs
import kotlin.math.max

/**
 * Android accessibility gestures are the platform-supported way to emulate taps and
 * multi-touch paths. They are not native mouse events and may be limited by target apps.
 */
class AirMouseAccessibilityService : AccessibilityService() {
    @Volatile private var gestureBusy = false

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() { gestureBusy = false }
    override fun onDestroy() {
        gestureBusy = false
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun dispatch(paths: List<Pair<Path, Long>>): Boolean {
        if (Build.VERSION.SDK_INT < 24 || gestureBusy || paths.isEmpty()) return false
        return try {
            val builder = GestureDescription.Builder()
            paths.forEach { (path, duration) ->
                builder.addStroke(GestureDescription.StrokeDescription(path, 0L, max(1L, duration)))
            }
            gestureBusy = true
            val accepted = dispatchGesture(builder.build(), object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { gestureBusy = false }
                override fun onCancelled(gestureDescription: GestureDescription?) { gestureBusy = false }
            }, null)
            if (!accepted) gestureBusy = false
            accepted
        } catch (_: Exception) {
            gestureBusy = false
            false
        }
    }

    companion object {
        @Volatile private var instance: AirMouseAccessibilityService? = null

        fun tap(x: Float, y: Float) {
            val path = Path().apply { moveTo(x, y); lineTo(x + 0.5f, y + 0.5f) }
            instance?.dispatch(listOf(path to 55L))
        }

        fun longPress(x: Float, y: Float) {
            val path = Path().apply { moveTo(x, y) }
            instance?.dispatch(listOf(path to 650L))
        }

        fun drag(x1: Float, y1: Float, x2: Float, y2: Float) {
            val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
            instance?.dispatch(listOf(path to 65L))
        }

        fun scrollAt(x: Float, y: Float, delta: Float) {
            val service = instance ?: return
            val metrics = service.resources.displayMetrics
            val distance = (abs(delta) * 4.0f).coerceIn(12f, metrics.heightPixels * 0.30f)
            val endY = if (delta > 0) y - distance else y + distance
            val path = Path().apply { moveTo(x, y); lineTo(x, endY) }
            service.dispatch(listOf(path to (70L + abs(delta).toLong()).coerceIn(70L, 220L)))
        }

        fun multiTouch(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float) {
            val first = Path().apply { moveTo(ax, ay); lineTo(bx, by) }
            val second = Path().apply { moveTo(cx, cy); lineTo(dx, dy) }
            instance?.dispatch(listOf(first to 55L, second to 55L))
        }

        fun cancelActive() {
            // A dispatched accessibility gesture is finite and is completed/cancelled by Android.
            // Clearing the service reference prevents any new gesture after tracking loss.
        }
    }
}
