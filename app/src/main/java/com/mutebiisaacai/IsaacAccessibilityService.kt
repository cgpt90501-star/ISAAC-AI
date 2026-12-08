package com.mutebi.isaacai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * ISAAC EYES + HANDS
 *
 * Reads the active window immediately before acting. It deliberately refuses
 * ambiguous text matches instead of tapping an arbitrary repeated label.
 */
class IsaacAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: IsaacAccessibilityService? = null
            private set
        private val screenRevision = AtomicLong(0L)
    }

    @Volatile private var lastEventPackage: String = ""
    @Volatile private var lastEventType: Int = 0

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        screenRevision.incrementAndGet()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        lastEventPackage = event.packageName?.toString().orEmpty()
        lastEventType = event.eventType
        screenRevision.incrementAndGet()
    }

    override fun onInterrupt() { }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun releaseNode(node: AccessibilityNodeInfo?) {
        if (node != null && Build.VERSION.SDK_INT < 33) {
            try { node.recycle() } catch (_: Exception) { }
        }
    }

    @Suppress("DEPRECATION")
    private fun releaseWindow(window: AccessibilityWindowInfo?) {
        if (window != null && Build.VERSION.SDK_INT < 33) {
            try { window.recycle() } catch (_: Exception) { }
        }
    }

    fun getActivePackageName(): String {
        val root = try { rootInActiveWindow } catch (_: Exception) { null }
        if (root != null) {
            val name = root.packageName?.toString().orEmpty()
            releaseNode(root)
            if (name.isNotBlank()) return name
        }
        return lastEventPackage
    }

    fun isPackageInForeground(vararg packageNames: String): Boolean {
        val active = getActivePackageName()
        return active.isNotBlank() && packageNames.any {
            active.equals(it, ignoreCase = true)
        }
    }

    /** Monotonic revision used to detect whether Android reported a screen change. */
    fun getScreenRevision(): Long = screenRevision.get()

    /**
     * A compact accessibility snapshot across all retrievable interactive windows.
     * This lets ISAAC inspect both sides of split-screen and visible system/IME
     * windows instead of reading only rootInActiveWindow.
     */
    fun getScreenSnapshot(): String {
        val lines = linkedSetOf<String>()
        var inspectedWindows = 0

        try {
            val visibleWindows = try {
                windows.sortedWith(
                    compareByDescending<AccessibilityWindowInfo> { it.isActive }
                        .thenByDescending { it.isFocused }
                )
            } catch (_: Exception) {
                emptyList()
            }

            for (window in visibleWindows) {
                try {
                    val root = try { window.root } catch (_: Exception) { null }
                        ?: continue
                    try {
                        val packageName = root.packageName?.toString().orEmpty()
                            .ifBlank { "unknown" }
                        lines.add(
                            "WINDOW id=${window.id} type=${window.type} " +
                                "active=${window.isActive} focused=${window.isFocused} " +
                                "PACKAGE: $packageName"
                        )
                        collectSnapshot(root, lines, 0)
                        inspectedWindows++
                    } finally {
                        releaseNode(root)
                    }
                } finally {
                    releaseWindow(window)
                }
                if (lines.sumOf { it.length } >= 16000) break
            }
        } catch (_: Exception) {
            lines.add("SCREEN_CHANGED_DURING_INSPECTION")
        }

        // Some OEMs return no window list even when the active root is available.
        if (inspectedWindows == 0) {
            val root = try { rootInActiveWindow } catch (_: Exception) { null }
                ?: return "ACTIVE_WINDOW_UNAVAILABLE"
            try {
                lines.add("ACTIVE WINDOW PACKAGE: ${root.packageName ?: "unknown"}")
                collectSnapshot(root, lines, 0)
            } catch (_: Exception) {
                lines.add("SCREEN_CHANGED_DURING_INSPECTION")
            } finally {
                releaseNode(root)
            }
        }

        return lines.joinToString("\n").take(16000)
            .ifBlank { "NO_ACCESSIBLE_ELEMENTS" }
    }

    fun getScreenText(): String = getScreenSnapshot()

    private fun collectSnapshot(
        node: AccessibilityNodeInfo?,
        lines: MutableSet<String>,
        depth: Int
    ) {
        if (node == null || depth > 24) return
        try {
            if (node.isVisibleToUser) {
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val id = node.viewIdResourceName.orEmpty()
                if (text.isNotBlank() || desc.isNotBlank() || node.isClickable ||
                    node.isEditable || node.isScrollable
                ) {
                    val bounds = Rect()
                    node.getBoundsInScreen(bounds)
                    val label = listOf(text, desc).filter { it.isNotBlank() }
                        .distinct().joinToString(" | ")
                    lines.add(
                        "${"  ".repeat(depth.coerceAtMost(8))}" +
                            "ELEMENT label='${label.take(180)}' " +
                            "id='${id.take(120)}' " +
                            "clickable=${node.isClickable} editable=${node.isEditable} " +
                            "focused=${node.isFocused} enabled=${node.isEnabled} " +
                            "scrollable=${node.isScrollable} bounds=${bounds.flattenToString()}"
                    )
                }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { collectSnapshot(child, lines, depth + 1) }
                finally { releaseNode(child) }
            }
        } catch (_: Exception) { }
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /**
     * Click only a unique best match. Exact labels outrank partial labels;
     * clickable/focusable elements outrank decorative text.
     */
    fun clickByText(targetText: String): Boolean {
        val target = normalize(targetText)
        if (target.isBlank()) return false
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return false
        try {
            val candidates = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()
            collectClickCandidates(root, target, candidates)
            if (candidates.isEmpty()) return false
            val bestScore = candidates.maxOf { it.first }
            val best = candidates.filter { it.first == bestScore }
            if (best.size != 1) return false
            return best[0].second.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } finally {
            candidatesRelease(root)
            releaseNode(root)
        }
    }

    private fun candidatesRelease(root: AccessibilityNodeInfo) {
        // Candidate nodes are retained as obtain() clones and released here.
        // A fresh traversal is intentionally avoided after the action.
        synchronized(candidateNodes) {
            candidateNodes.forEach { releaseNode(it) }
            candidateNodes.clear()
        }
    }

    private val candidateNodes = mutableListOf<AccessibilityNodeInfo>()

    private fun collectClickCandidates(
        node: AccessibilityNodeInfo?,
        target: String,
        output: MutableList<Pair<Int, AccessibilityNodeInfo>>
    ) {
        if (node == null) return
        try {
            if (node.isVisibleToUser && node.isEnabled) {
                val label = normalize(
                    listOf(node.text?.toString(), node.contentDescription?.toString())
                        .filterNotNull().joinToString(" ")
                )
                if (label.isNotBlank() &&
                    (label == target || label.contains(target) || target.contains(label))
                ) {
                    var clickable: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)
                    var depth = 0
                    while (clickable != null && depth <= 8 && !clickable.isClickable) {
                        val parent = try { clickable.parent } catch (_: Exception) { null }
                        releaseNode(clickable)
                        clickable = parent
                        depth++
                    }
                    if (clickable != null && clickable.isClickable && clickable.isEnabled) {
                        val exact = if (label == target) 1000 else 500
                        val concise = (100 - label.length.coerceAtMost(100))
                        val score = exact + concise + if (node.isFocusable) 20 else 0
                        synchronized(candidateNodes) { candidateNodes.add(clickable) }
                        output.add(score to clickable)
                    } else {
                        releaseNode(clickable)
                    }
                }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { collectClickCandidates(child, target, output) }
                finally { releaseNode(child) }
            }
        } catch (_: Exception) { }
    }

    /** Enter text only into the currently focused editable field. */
    fun typeIntoFocusedField(value: String): Boolean {
        if (value.isEmpty()) return false
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return false
        try {
            val focused = findFocusedEditable(root) ?: return false
            return try {
                val args = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        value
                    )
                }
                focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            } finally { releaseNode(focused) }
        } finally { releaseNode(root) }
    }

    private fun findFocusedEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        try {
            if (node.isVisibleToUser && node.isEnabled && node.isEditable && node.isFocused) {
                return AccessibilityNodeInfo.obtain(node)
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val found = try { findFocusedEditable(child) } finally { releaseNode(child) }
                if (found != null) return found
            }
        } catch (_: Exception) { }
        return null
    }

    /** Prefer the actual visible keyboard action; do not guess a screen coordinate. */
    fun pressKeyboardSearch(): Boolean {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return false
        try {
            // Prefer Android's semantic IME action on the focused editor.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val focused = findFocusedEditable(root)
                if (focused != null) {
                    try {
                        val imeAction = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
                        if (focused.actionList.any { it.id == imeAction } &&
                            focused.performAction(imeAction)
                        ) return true
                    } finally { releaseNode(focused) }
                }
            }
            // Older keyboards expose a clickable Search/Go/Done key in the tree.
            val labels = setOf("search", "go", "done", "next", "send", "enter")
            return clickUniqueKeyboardAction(root, labels)
        } finally { releaseNode(root) }
    }

    private fun clickUniqueKeyboardAction(
        node: AccessibilityNodeInfo?,
        labels: Set<String>
    ): Boolean {
        if (node == null) return false
        val found = mutableListOf<AccessibilityNodeInfo>()
        try {
            collectKeyboardActions(node, labels, found)
            if (found.size != 1) return false
            return found[0].performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } finally {
            found.forEach { releaseNode(it) }
        }
    }

    private fun collectKeyboardActions(
        node: AccessibilityNodeInfo?,
        labels: Set<String>,
        found: MutableList<AccessibilityNodeInfo>
    ) {
        if (node == null) return
        try {
            if (node.isVisibleToUser && node.isEnabled && node.isClickable) {
                val label = normalize(
                    listOf(node.text?.toString(), node.contentDescription?.toString())
                        .filterNotNull().joinToString(" ")
                )
                if (label in labels) found.add(AccessibilityNodeInfo.obtain(node))
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { collectKeyboardActions(child, labels, found) }
                finally { releaseNode(child) }
            }
        } catch (_: Exception) { }
    }

    fun scrollScreenForward(): Boolean = performScroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    fun scrollScreenBackward(): Boolean = performScroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)

    private fun performScroll(action: Int): Boolean {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return false
        try { return scrollNode(root, action) } finally { releaseNode(root) }
    }

    private fun scrollNode(node: AccessibilityNodeInfo?, action: Int): Boolean {
        if (node == null) return false
        try {
            if (node.isVisibleToUser && node.isEnabled && node.isScrollable &&
                node.performAction(action)
            ) return true
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val success = try { scrollNode(child, action) } finally { releaseNode(child) }
                if (success) return true
            }
        } catch (_: Exception) { }
        return false
    }

    fun pressBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun pressHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    fun swipeUp(): Boolean = swipe(0.50f, 0.78f, 0.50f, 0.30f)
    fun swipeDown(): Boolean = swipe(0.50f, 0.30f, 0.50f, 0.78f)
    fun swipeLeft(): Boolean = swipe(0.82f, 0.50f, 0.18f, 0.50f)
    fun swipeRight(): Boolean = swipe(0.18f, 0.50f, 0.82f, 0.50f)

    fun longPressScreen(): Boolean = gesture(0.5f, 0.5f, 0.5f, 0.5f, 1000L)

    fun dragScreen(x1: Float, y1: Float, x2: Float, y2: Float): Boolean =
        gesture(x1, y1, x2, y2, 900L)

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean =
        gesture(x1, y1, x2, y2, 450L)

    private fun gesture(
        x1: Float, y1: Float, x2: Float, y2: Float, duration: Long
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        return try {
            val path = Path().apply {
                moveTo(w * x1.coerceIn(0f, 1f), h * y1.coerceIn(0f, 1f))
                lineTo(w * x2.coerceIn(0f, 1f), h * y2.coerceIn(0f, 1f))
            }
            val description = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
                .build()
            dispatchGesture(description, null, null)
        } catch (_: Exception) { false }
    }

    // Compatibility methods used by existing MainActivity.
    fun scrollIsaacScreen(down: Boolean): Boolean =
        if (down) swipeDown() else swipeUp()
    fun swipeIsaacScreen(left: Boolean): Boolean =
        if (left) swipeLeft() else swipeRight()
    fun longPressIsaacScreen(): Boolean = longPressScreen()
    fun dragIsaacScreen(x1: Float, y1: Float, x2: Float, y2: Float): Boolean =
        dragScreen(x1, y1, x2, y2)
}
