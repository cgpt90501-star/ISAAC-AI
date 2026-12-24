package com.mutebi.isaacai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs
import kotlin.math.max

/**
 * Gesture dispatcher for Air Mouse. All state and dispatchGesture calls are serialized
 * on the accessibility service main thread. Continuing strokes preserve a held contact.
 */
class AirMouseAccessibilityService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var activeStroke: GestureDescription.StrokeDescription? = null
    private var strokeX = 0f
    private var strokeY = 0f
    private var strokeBusy = false
    private var strokeEndRequested = false
    private var pendingStrokePoint: Pair<Float, Float>? = null

    private var multiA: GestureDescription.StrokeDescription? = null
    private var multiB: GestureDescription.StrokeDescription? = null
    private var multiAX = 0f
    private var multiAY = 0f
    private var multiBX = 0f
    private var multiBY = 0f
    private var multiBusy = false
    private var multiEndRequested = false
    private var pendingMulti: FloatArray? = null

    // Scroll gestures are serialized and coalesced; dispatchGesture cancels an
    // in-flight gesture if another one is submitted too early.
    private var scrollBusy = false
    private var pendingScrollDelta = 0f
    private var pendingScrollX = 0f
    private var pendingScrollY = 0f

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {
        pendingScrollDelta = 0f
        endStrokeOnMain()
        endMultiOnMain()
    }
    override fun onDestroy() {
        pendingScrollDelta = 0f
        endStrokeOnMain()
        endMultiOnMain()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun dispatchOne(stroke: GestureDescription.StrokeDescription, completed: () -> Unit) {
        val accepted = try {
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(),
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { completed() }
                    override fun onCancelled(gestureDescription: GestureDescription?) { completed() }
                }, null)
        } catch (_: Exception) { false }
        if (!accepted) completed()
    }

    private fun beginStrokeOnMain(x: Float, y: Float) {
        if (scrollBusy || pendingScrollDelta != 0f) {
            pumpScroll()
            main.postDelayed({ beginStrokeOnMain(x, y) }, 90L)
            return
        }
        if (multiA != null || multiB != null || multiBusy) {
            endMultiOnMain()
            main.postDelayed({ beginStrokeOnMain(x, y) }, 100L)
            return
        }
        if (activeStroke != null) return
        val path = Path().apply { moveTo(x, y); lineTo(x + 0.01f, y + 0.01f) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 40L, true)
        activeStroke = stroke
        strokeX = x + 0.01f
        strokeY = y + 0.01f
        strokeEndRequested = false
        strokeBusy = true
        dispatchOne(stroke) { strokeBusy = false; pumpStroke() }
    }

    private fun moveStrokeOnMain(x: Float, y: Float) {
        if (activeStroke == null) { beginStrokeOnMain(x, y); return }
        pendingStrokePoint = x to y
        pumpStroke()
    }

    private fun endStrokeOnMain() {
        if (activeStroke == null) return
        strokeEndRequested = true
        pendingStrokePoint = null
        pumpStroke()
    }

    private fun releaseStrokeBestEffort(stroke: GestureDescription.StrokeDescription, x: Float, y: Float) {
        val releasePath = Path().apply { moveTo(x, y); lineTo(x + 0.01f, y + 0.01f) }
        val release = try { stroke.continueStroke(releasePath, 0L, 40L, false) } catch (_: Exception) { null }
        if (release != null) dispatchOne(release) {}
    }

    private fun nonZeroGesturePath(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float
    ): Path = Path().apply {
        moveTo(startX, startY)
        if (isStationaryGestureSegment(startX, startY, endX, endY)) {
            // Keep a held contact alive with a tiny out-and-back path instead
            // of submitting a zero-length segment that Android may reject.
            lineTo(startX + 0.5f, startY)
            lineTo(startX, startY)
        } else {
            lineTo(endX, endY)
        }
    }

    private fun pumpStroke() {
        if (strokeBusy) return
        val previous = activeStroke ?: return
        val next = pendingStrokePoint
        val finish = strokeEndRequested && next == null
        if (next == null && !finish) return
        val x = next?.first ?: strokeX
        val y = next?.second ?: strokeY
        val path = nonZeroGesturePath(strokeX, strokeY, x, y)
        val continued = try { previous.continueStroke(path, 0L, 40L, !finish) }
            catch (_: Exception) { null }
        if (continued == null) {
            // A failed continuation must not silently abandon a held contact.
            // Make one final best-effort release from the last confirmed endpoint.
            releaseStrokeBestEffort(previous, strokeX, strokeY)
            activeStroke = null
            strokeEndRequested = false
            pendingStrokePoint = null
            pumpScroll()
            return
        }
        activeStroke = if (finish) null else continued
        strokeX = x
        strokeY = y
        if (next != null) pendingStrokePoint = null
        if (finish) strokeEndRequested = false
        strokeBusy = true
        dispatchOne(continued) {
            strokeBusy = false
            if (activeStroke == null) {
                strokeEndRequested = false
                pendingStrokePoint = null
                pumpScroll()
            } else pumpStroke()
        }
    }

    private fun dispatchMulti(a: GestureDescription.StrokeDescription, b: GestureDescription.StrokeDescription, done: () -> Unit) {
        val accepted = try {
            dispatchGesture(GestureDescription.Builder().addStroke(a).addStroke(b).build(),
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { done() }
                    override fun onCancelled(gestureDescription: GestureDescription?) { done() }
                }, null)
        } catch (_: Exception) { false }
        if (!accepted) done()
    }

    private fun beginMultiOnMain(ax: Float, ay: Float, bx: Float, by: Float) {
        if (scrollBusy || pendingScrollDelta != 0f) {
            pumpScroll()
            main.postDelayed({ beginMultiOnMain(ax, ay, bx, by) }, 90L)
            return
        }
        if (activeStroke != null || strokeBusy) {
            endStrokeOnMain()
            main.postDelayed({ beginMultiOnMain(ax, ay, bx, by) }, 50L)
            return
        }
        if (multiA != null || multiB != null) return
        val pa = Path().apply { moveTo(ax, ay); lineTo(ax + 0.01f, ay + 0.01f) }
        val pb = Path().apply { moveTo(bx, by); lineTo(bx + 0.01f, by + 0.01f) }
        val a = GestureDescription.StrokeDescription(pa, 0L, 40L, true)
        val b = GestureDescription.StrokeDescription(pb, 0L, 40L, true)
        multiA = a; multiB = b
        multiAX = ax + 0.01f; multiAY = ay + 0.01f
        multiBX = bx + 0.01f; multiBY = by + 0.01f
        multiEndRequested = false
        multiBusy = true
        dispatchMulti(a, b) { multiBusy = false; pumpMulti() }
    }

    private fun moveMultiOnMain(ax: Float, ay: Float, bx: Float, by: Float) {
        if (multiA == null || multiB == null) { beginMultiOnMain(ax, ay, bx, by); return }
        pendingMulti = floatArrayOf(ax, ay, bx, by)
        pumpMulti()
    }

    private fun endMultiOnMain() {
        if (multiA == null || multiB == null) return
        multiEndRequested = true
        pendingMulti = null
        pumpMulti()
    }

    private fun releaseMultiBestEffort(
        a: GestureDescription.StrokeDescription,
        b: GestureDescription.StrokeDescription,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float
    ) {
        // Both finger releases must be submitted in ONE gesture. Separate
        // dispatchGesture calls cancel one another on Android.
        val releaseA = try {
            a.continueStroke(Path().apply { moveTo(ax, ay); lineTo(ax + 0.01f, ay + 0.01f) }, 0L, 40L, false)
        } catch (_: Exception) { null }
        val releaseB = try {
            b.continueStroke(Path().apply { moveTo(bx, by); lineTo(bx + 0.01f, by + 0.01f) }, 0L, 40L, false)
        } catch (_: Exception) { null }
        if (releaseA == null && releaseB == null) return
        val builder = GestureDescription.Builder()
        releaseA?.let { builder.addStroke(it) }
        releaseB?.let { builder.addStroke(it) }
        try { dispatchGesture(builder.build(), null, null) } catch (_: Exception) {}
    }

    private fun pumpMulti() {
        if (multiBusy) return
        val oldA = multiA ?: return
        val oldB = multiB ?: return
        val next = pendingMulti
        val finish = multiEndRequested && next == null
        if (next == null && !finish) return
        val ax = next?.get(0) ?: multiAX
        val ay = next?.get(1) ?: multiAY
        val bx = next?.get(2) ?: multiBX
        val by = next?.get(3) ?: multiBY
        val pa = nonZeroGesturePath(multiAX, multiAY, ax, ay)
        val pb = nonZeroGesturePath(multiBX, multiBY, bx, by)
        val a = try { oldA.continueStroke(pa, 0L, 40L, !finish) } catch (_: Exception) { null }
        val b = try { oldB.continueStroke(pb, 0L, 40L, !finish) } catch (_: Exception) { null }
        if (a == null || b == null) {
            // If only one finger continuation failed, release both contacts independently.
            // This avoids leaving the other finger logically held after a partial failure.
            releaseMultiBestEffort(
                a ?: oldA, b ?: oldB,
                if (a != null) ax else multiAX, if (a != null) ay else multiAY,
                if (b != null) bx else multiBX, if (b != null) by else multiBY
            )
            multiA = null; multiB = null; multiEndRequested = false; pendingMulti = null
            pumpScroll()
            return
        }
        multiA = if (finish) null else a
        multiB = if (finish) null else b
        multiAX = ax; multiAY = ay; multiBX = bx; multiBY = by
        if (next != null) pendingMulti = null
        if (finish) multiEndRequested = false
        multiBusy = true
        dispatchMulti(a, b) {
            multiBusy = false
            if (multiA == null || multiB == null) {
                multiA = null; multiB = null; pendingMulti = null; multiEndRequested = false
                pumpScroll()
            } else pumpMulti()
        }
    }

    private fun enqueueScrollOnMain(x: Float, y: Float, delta: Float) {
        if (!delta.isFinite() || delta == 0f) return
        pendingScrollX = x
        pendingScrollY = y
        val maxPending = resources.displayMetrics.heightPixels * 0.8f
        pendingScrollDelta = (pendingScrollDelta + delta).coerceIn(-maxPending, maxPending)
        pumpScroll()
    }

    private fun pumpScroll() {
        if (scrollBusy || activeStroke != null || strokeBusy ||
            multiA != null || multiB != null || multiBusy) return
        val delta = pendingScrollDelta
        if (abs(delta) < 0.5f) {
            pendingScrollDelta = 0f
            return
        }
        pendingScrollDelta = 0f
        val x = pendingScrollX
        val y = pendingScrollY
        val metrics = resources.displayMetrics
        val distance = (abs(delta) * 2.2f).coerceIn(8f, metrics.heightPixels * 0.22f)
        val endY = if (delta > 0) y - distance else y + distance
        val path = Path().apply { moveTo(x, y); lineTo(x, endY) }
        val stroke = GestureDescription.StrokeDescription(
            path, 0L, (65L + abs(delta).toLong()).coerceIn(65L, 180L)
        )
        scrollBusy = true
        dispatchOne(stroke) {
            scrollBusy = false
            pumpScroll()
        }
    }

    companion object {
        @Volatile private var instance: AirMouseAccessibilityService? = null

        fun beginStroke(x: Float, y: Float) {
            val service = instance ?: return
            service.main.post { service.beginStrokeOnMain(x, y) }
        }
        fun continueStroke(x: Float, y: Float) {
            val service = instance ?: return
            service.main.post { service.moveStrokeOnMain(x, y) }
        }
        fun endStroke() {
            val service = instance ?: return
            service.main.post { service.endStrokeOnMain() }
        }
        fun tap(x: Float, y: Float) {
            beginStroke(x, y)
            endStroke()
        }
        fun longPress(x: Float, y: Float) {
            beginStroke(x, y)
        }
        fun scrollAt(x: Float, y: Float, delta: Float) {
            val service = instance ?: return
            service.main.post { service.enqueueScrollOnMain(x, y, delta) }
        }
        fun beginMultiTouch(ax: Float, ay: Float, bx: Float, by: Float) {
            val service = instance ?: return
            service.main.post { service.beginMultiOnMain(ax, ay, bx, by) }
        }
        fun continueMultiTouch(ax: Float, ay: Float, bx: Float, by: Float) {
            val service = instance ?: return
            service.main.post { service.moveMultiOnMain(ax, ay, bx, by) }
        }
        fun endMultiTouch() {
            val service = instance ?: return
            service.main.post { service.endMultiOnMain() }
        }
        fun cancelActive() {
            val service = instance ?: return
            service.main.post {
                service.pendingScrollDelta = 0f
                service.endStrokeOnMain()
                service.endMultiOnMain()
            }
        }
    }
}
