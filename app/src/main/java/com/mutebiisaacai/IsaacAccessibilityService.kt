
package com.mutebi.isaacai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class IsaacScreenSnapshot(
    val activePackage: String?,
    val visiblePackages: List<String>,
    val text: String,
    val activeAppText: String,
    val focusedField: String,
    val revision: Long,
    val fingerprint: String
)

class IsaacAccessibilityService : AccessibilityService() {

    @Volatile
    private var lastActivePackage: String? = null

    @Volatile
    private var lastInteractedPackage: String? = null

    private val packageRevisions = ConcurrentHashMap<String, AtomicLong>()

    companion object {
        @Volatile
        var instance: IsaacAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val eventPackage = event.packageName?.toString()
        if (!eventPackage.isNullOrBlank() && eventPackage != packageName) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                lastActivePackage = eventPackage
                if (lastInteractedPackage != null &&
                    lastInteractedPackage != eventPackage
                ) {
                    lastInteractedPackage = null
                }
            } else if (lastActivePackage == null) {
                lastActivePackage = eventPackage
            }
        }

        if (!eventPackage.isNullOrBlank() && eventPackage != packageName) {
            when (event.eventType) {
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_SCROLLED,
                AccessibilityEvent.TYPE_VIEW_FOCUSED,
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                    packageRevisions
                        .computeIfAbsent(eventPackage) { AtomicLong(0L) }
                        .incrementAndGet()
                }
            }
        }
    }

    override fun onInterrupt() {
        // Android temporarily interrupted the service.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    // Safely release accessibility nodes on older Android versions.
    @Suppress("DEPRECATION")
    private fun releaseNode(node: AccessibilityNodeInfo?) {
        if (node != null && Build.VERSION.SDK_INT < 33) {
            try {
                node.recycle()
            } catch (_: Exception) {
                // Ignore already released nodes.
            }
        }
    }

    private fun getApplicationWindowRoots(): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        try {
            windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .forEach { window ->
                    try { window.root?.let { roots.add(it) } } catch (_: Exception) { }
                }
        } catch (_: Exception) { }
        if (roots.isEmpty()) {
            try { rootInActiveWindow?.let { roots.add(it) } } catch (_: Exception) { }
        }
        // Prefer other apps before Isaac's own window so commands issued
        // from Isaac can still target the companion app in split-screen.
        return roots.sortedBy { it.packageName?.toString() == packageName }
    }

    // =========================================================
    // ISAAC EYES: READ THE CURRENT PHONE SCREEN
    // =========================================================

    fun captureSnapshot(): IsaacScreenSnapshot {
        val roots = getApplicationWindowRoots()
        if (roots.isEmpty()) {
            val unavailable = "I cannot access the current screen."
            return IsaacScreenSnapshot(
                activePackage = null,
                visiblePackages = emptyList(),
                text = unavailable,
                activeAppText = "",
                focusedField = "",
                revision = 0L,
                fingerprint = unavailable.hashCode().toString()
            )
        }

        val packages = roots.mapNotNull {
            it.packageName?.toString()?.takeIf { name -> name.isNotBlank() }
        }.distinct()

        val collected = linkedSetOf<String>()
        val textByPackage = linkedMapOf<String, LinkedHashSet<String>>()
        val focusByPackage = linkedMapOf<String, String>()
        try {
            roots.forEach { root ->
                val windowPackage = root.packageName?.toString().orEmpty()
                val windowText = textByPackage.getOrPut(windowPackage) {
                    linkedSetOf<String>()
                }
                windowText.add("APP WINDOW: ${windowPackage.ifBlank { "unknown" }}")
                collectText(root, windowText)
                collected.addAll(windowText)

                describeFocusedField(root).takeIf { it.isNotBlank() }?.let {
                    focusByPackage[windowPackage] = it
                }
            }
        } catch (_: Exception) {
            // A window can be replaced while Android is exposing its tree.
        } finally {
            roots.forEach { root -> releaseNode(root) }
        }

        val visibleText = collected.joinToString("\n").take(12000).ifBlank {
            "No readable text was found in the visible app windows."
        }
        val activePackage = lastActivePackage?.takeIf { it in packages }
            ?: packages.firstOrNull { it != packageName }
            ?: packages.firstOrNull()
        val activeLines = activePackage?.let { active ->
            textByPackage[active]
                ?.filterNot { it.startsWith("APP WINDOW:", true) }
                .orEmpty()
        }.orEmpty()
        val activeAppText = if (activeLines.isEmpty()) {
            ""
        } else {
            (listOf("APP WINDOW: $activePackage") + activeLines)
                .joinToString("\n")
                .take(10000)
        }
        val focusedField = activePackage?.let { focusByPackage[it] }.orEmpty()
        val revision = activePackage?.let {
            packageRevisions[it]?.get() ?: 0L
        } ?: 0L
        // Fingerprint only the app ISAAC is currently operating. Updates to
        // ISAAC's own chat pane must never count as progress in another app.
        val fingerprint = (
            (activePackage ?: "") + "|" + activeAppText + "|" + focusedField
            ).hashCode().toString()

        return IsaacScreenSnapshot(
            activePackage = activePackage,
            visiblePackages = packages,
            text = visibleText,
            activeAppText = activeAppText,
            focusedField = focusedField,
            revision = revision,
            fingerprint = fingerprint
        )
    }

    private fun describeFocusedField(root: AccessibilityNodeInfo): String {
        val focused = try {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        } catch (_: Exception) {
            null
        } ?: return ""

        return try {
            val hint = if (Build.VERSION.SDK_INT >= 26) {
                focused.hintText?.toString().orEmpty()
            } else {
                ""
            }
            listOf(
                focused.packageName?.toString().orEmpty(),
                focused.viewIdResourceName.orEmpty(),
                hint,
                focused.text?.toString().orEmpty(),
                focused.contentDescription?.toString().orEmpty()
            ).map { it.trim() }.filter { it.isNotBlank() }
                .joinToString(" ")
        } catch (_: Exception) {
            ""
        } finally {
            releaseNode(focused)
        }
    }

    fun getScreenText(): String = captureSnapshot().text

    fun preferIsaacWindowForTask() {
        lastActivePackage = packageName
        lastInteractedPackage = packageName
    }

    private fun collectText(
        node: AccessibilityNodeInfo?,
        collected: MutableSet<String>
    ) {
        if (node == null) return

        try {
            if (node.isVisibleToUser) {
                val text = node.text?.toString()?.trim()
                val description =
                    node.contentDescription?.toString()?.trim()

                if (!text.isNullOrBlank()) {
                    collected.add(text)
                }

                if (!description.isNullOrBlank()) {
                    collected.add(description)
                }

                val hint = if (Build.VERSION.SDK_INT >= 26) {
                    node.hintText?.toString()?.trim().orEmpty()
                } else {
                    ""
                }
                val stateDescription = if (Build.VERSION.SDK_INT >= 30) {
                    node.stateDescription?.toString()?.trim().orEmpty()
                } else {
                    ""
                }
                if (node.isClickable || node.isEditable || node.isCheckable ||
                    node.isSelected || stateDescription.isNotBlank()
                ) {
                    val state = listOf(
                        node.className?.toString().orEmpty(),
                        node.viewIdResourceName.orEmpty(),
                        hint,
                        stateDescription,
                        if (node.isEnabled) "enabled" else "disabled",
                        if (node.isSelected) "selected" else "",
                        if (node.isCheckable && node.isChecked) "checked" else "",
                        text.orEmpty(),
                        description.orEmpty()
                    ).map { it.trim() }.filter { it.isNotBlank() }
                    if (state.isNotEmpty()) {
                        collected.add("UI STATE: " + state.joinToString(" "))
                    }
                }
            }

            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue

                try {
                    collectText(child, collected)
                } finally {
                    releaseNode(child)
                }
            }
        } catch (_: Exception) {
            // The screen may change while being inspected.
        }
    }

    // =========================================================
    // ISAAC HANDS: FIND AND CLICK SCREEN ELEMENTS
    // =========================================================

    /**
     * Enter text only into the currently focused, visible, non-password
     * editable field. Isaac never guesses which field should receive text.
     */
    fun typeText(value: String): Boolean {
        if (value.isBlank()) return false
        val roots = getApplicationWindowRoots()
        if (roots.isEmpty()) return false

        val externalRoots = roots.filter {
            it.packageName?.toString() != packageName
        }
        // Keep typing inside the app whose control was most recently selected.
        // If no target was selected, use the active external app only when it
        // is unambiguous. Never guess between multiple app windows.
        val preferredPackage = lastInteractedPackage ?: lastActivePackage
        val preferredRoots = preferredPackage?.let { expected ->
            roots.filter { it.packageName?.toString() == expected }
        }.orEmpty()
        val targetRoots = when {
            preferredRoots.isNotEmpty() -> preferredRoots
            externalRoots.size == 1 -> externalRoots
            externalRoots.isEmpty() -> roots
            else -> emptyList()
        }
        if (targetRoots.isEmpty()) {
            roots.forEach { releaseNode(it) }
            return false
        }

        try {
            for (windowRoot in targetRoots) {
                val focused = try {
                    windowRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                } catch (_: Exception) {
                    null
                }

                if (focused != null) {
                    try {
                        if (focused.isVisibleToUser && focused.isEnabled &&
                            focused.isEditable && !focused.isPassword
                        ) {
                            val arguments = Bundle().apply {
                                putCharSequence(
                                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                    value
                                )
                            }
                            return focused.performAction(
                                AccessibilityNodeInfo.ACTION_SET_TEXT,
                                arguments
                            )
                        }
                        if (focused.isPassword) return false
                    } catch (_: Exception) {
                        return false
                    } finally {
                        releaseNode(focused)
                    }
                }

                val editable = findFocusedEditable(windowRoot) ?: continue
                try {
                    if (editable.isPassword) return false
                    val arguments = Bundle().apply {
                        putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                            value
                        )
                    }
                    return editable.performAction(
                        AccessibilityNodeInfo.ACTION_SET_TEXT,
                        arguments
                    )
                } catch (_: Exception) {
                    return false
                } finally {
                    releaseNode(editable)
                }
            }
        } finally {
            roots.forEach { releaseNode(it) }
        }
        return false
    }

    private fun findFocusedEditable(
        node: AccessibilityNodeInfo?
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        try {
            if (node.isVisibleToUser && node.isEnabled &&
                node.isEditable && node.isFocused
            ) {
                return AccessibilityNodeInfo.obtain(node)
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                val found = try {
                    findFocusedEditable(child)
                } finally {
                    releaseNode(child)
                }
                if (found != null) return found
            }
        } catch (_: Exception) {
            return null
        }
        return null
    }

    fun clickByText(targetText: String): Boolean {
        val target = targetText.trim()

        if (target.isBlank()) return false

        val roots = getApplicationWindowRoots()
        if (roots.isEmpty()) return false
        try {
            if (roots.any { findAndClick(it, target, true) }) return true
            return roots.any { findAndClick(it, target, false) }
        } catch (_: Exception) {
            return false
        } finally {
            roots.forEach { root -> releaseNode(root) }
        }
    }

    /**
     * Task-mode click: exact visible label only, in the active external app
     * (or the only external app window). It deliberately does not use a
     * fuzzy substring fallback that could select a different control.
     */
    fun clickByTextExact(targetText: String): Boolean {
        val target = targetText.trim()
        if (target.isBlank()) return false

        val roots = getApplicationWindowRoots()
        if (roots.isEmpty()) return false

        val externalRoots = roots.filter {
            it.packageName?.toString() != packageName
        }
        val preferredPackage = lastActivePackage
        val activeRoots = preferredPackage?.let { active ->
            roots.filter { it.packageName?.toString() == active }
        }.orEmpty()
        val targetRoots = when {
            activeRoots.isNotEmpty() -> activeRoots
            externalRoots.size == 1 -> externalRoots
            externalRoots.isEmpty() -> roots
            else -> emptyList()
        }

        return try {
            targetRoots.any { findAndClick(it, target, true) }
        } catch (_: Exception) {
            false
        } finally {
            roots.forEach { root -> releaseNode(root) }
        }
    }

    private fun findAndClick(
        node: AccessibilityNodeInfo?,
        target: String,
        exactOnly: Boolean
    ): Boolean {
        if (node == null) return false

        try {
            if (node.isVisibleToUser) {

                val nodeText =
                    node.text?.toString()?.trim().orEmpty()

                val description =
                    node.contentDescription?.toString()
                        ?.trim().orEmpty()
                val hint = if (Build.VERSION.SDK_INT >= 26) {
                    node.hintText?.toString()?.trim().orEmpty()
                } else {
                    ""
                }

                val matches = if (exactOnly) {
                    nodeText.equals(target, true) ||
                        description.equals(target, true) ||
                        hint.equals(target, true)
                } else {
                    nodeText.contains(target, true) ||
                        description.contains(target, true) ||
                        hint.contains(target, true)
                }

                if (matches && node.isEnabled) {

                    var candidate =
                        AccessibilityNodeInfo.obtain(node)

                    for (depth in 0..8) {
                        val current = candidate ?: break

                        if (current.isVisibleToUser &&
                            current.isEnabled &&
                            current.isClickable
                        ) {
                            val clicked = try {
                                current.performAction(
                                    AccessibilityNodeInfo.ACTION_CLICK
                                )
                            } catch (_: Exception) {
                                false
                            }

                            releaseNode(current)
                            candidate = null

                            if (clicked) {
                                lastInteractedPackage = node.packageName?.toString()
                                return true
                            }

                            break
                        }

                        val parent = try {
                            current.parent
                        } catch (_: Exception) {
                            null
                        }

                        releaseNode(current)
                        candidate = parent
                    }

                    candidate?.let { releaseNode(it) }

                    // Some apps expose text nodes but do not expose a clickable
                    // accessibility action. A bounded tap at the visible node's
                    // centre is the fallback; the task coordinator verifies the
                    // resulting screen before continuing.
                    if (tapNodeCenter(node)) {
                        lastInteractedPackage = node.packageName?.toString()
                        return true
                    }
                }
            }

            // Continue searching even when a parent is disabled.
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue

                val clicked = try {
                    findAndClick(child, target, exactOnly)
                } finally {
                    releaseNode(child)
                }

                if (clicked) return true
            }

        } catch (_: Exception) {
            return false
        }

        return false
    }

    private fun tapNodeCenter(node: AccessibilityNodeInfo): Boolean {
        return try {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.width() <= 0 || bounds.height() <= 0) {
                false
            } else {
                val screenWidth = resources.displayMetrics.widthPixels
                val screenHeight = resources.displayMetrics.heightPixels
                val x = bounds.centerX().coerceIn(1, (screenWidth - 1).coerceAtLeast(1))
                val y = bounds.centerY().coerceIn(1, (screenHeight - 1).coerceAtLeast(1))
                val path = Path().apply {
                    moveTo(x.toFloat(), y.toFloat())
                }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, 100L))
                    .build()
                dispatchGesture(gesture, null, null)
            }
        } catch (_: Exception) {
            false
        }
    }

    // =========================================================
    // ISAAC HANDS: ACCESSIBILITY SCROLLING
    // =========================================================

    fun scrollScreenForward(): Boolean {
        return performScroll(
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        )
    }

    fun scrollScreenBackward(): Boolean {
        return performScroll(
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        )
    }

    private fun performScroll(action: Int): Boolean {
        val roots = getApplicationWindowRoots()
        if (roots.isEmpty()) return false
        try {
            return roots.any { root -> scrollNode(root, action) }
        } catch (_: Exception) {
            return false
        } finally {
            roots.forEach { root -> releaseNode(root) }
        }
    }

    private fun scrollNode(
        node: AccessibilityNodeInfo?,
        action: Int
    ): Boolean {
        if (node == null) return false

        try {
            if (node.isVisibleToUser &&
                node.isEnabled &&
                node.isScrollable
            ) {
                if (node.performAction(action)) {
                    return true
                }
            }

            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue

                val success = try {
                    scrollNode(child, action)
                } finally {
                    releaseNode(child)
                }

                if (success) return true
            }

        } catch (_: Exception) {
            return false
        }

        return false
    }

    // =========================================================
    // ISAAC HANDS: ANDROID NAVIGATION
    // =========================================================

    fun pressBack(): Boolean {
        return try {
            performGlobalAction(GLOBAL_ACTION_BACK)
        } catch (_: Exception) {
            false
        }
    }

    fun pressHome(): Boolean {
        return try {
            performGlobalAction(GLOBAL_ACTION_HOME)
        } catch (_: Exception) {
            false
        }
    }

    // =========================================================
    // ISAAC HANDS: SCREEN GESTURES
    // =========================================================

    fun swipeUp(): Boolean {
        val height = resources.displayMetrics.heightPixels.toFloat()
        val width = resources.displayMetrics.widthPixels.toFloat()

        return dispatchSwipe(
            width * 0.50f,
            height * 0.92f,
            width * 0.50f,
            height * 0.08f
        )
    }

    fun swipeDown(): Boolean {
        val height = resources.displayMetrics.heightPixels.toFloat()
        val width = resources.displayMetrics.widthPixels.toFloat()

        return dispatchSwipe(
            width * 0.50f,
            height * 0.08f,
            width * 0.50f,
            height * 0.92f
        )
    }

    fun swipeLeft(): Boolean {
        val height = resources.displayMetrics.heightPixels.toFloat()
        val width = resources.displayMetrics.widthPixels.toFloat()

        return dispatchSwipe(
            width * 0.82f,
            height * 0.50f,
            width * 0.18f,
            height * 0.50f
        )
    }

    fun swipeRight(): Boolean {
        val height = resources.displayMetrics.heightPixels.toFloat()
        val width = resources.displayMetrics.widthPixels.toFloat()

        return dispatchSwipe(
            width * 0.18f,
            height * 0.50f,
            width * 0.82f,
            height * 0.50f
        )
    }

    fun longPressScreen(): Boolean {
        val width = resources.displayMetrics.widthPixels.toFloat()
        val height = resources.displayMetrics.heightPixels.toFloat()

        return try {
            val path = Path().apply {
                moveTo(width * 0.50f, height * 0.50f)
            }

            val gesture = GestureDescription.Builder()
                .addStroke(
                    GestureDescription.StrokeDescription(
                        path,
                        0L,
                        1000L
                    )
                )
                .build()

            dispatchGesture(gesture, null, null)

        } catch (_: Exception) {
            false
        }
    }

    fun dragScreen(
        x1Percent: Float,
        y1Percent: Float,
        x2Percent: Float,
        y2Percent: Float
    ): Boolean {
        val width = resources.displayMetrics.widthPixels.toFloat()
        val height = resources.displayMetrics.heightPixels.toFloat()

        return dispatchSwipe(
            width * x1Percent.coerceIn(0f, 1f),
            height * y1Percent.coerceIn(0f, 1f),
            width * x2Percent.coerceIn(0f, 1f),
            height * y2Percent.coerceIn(0f, 1f),
            900L
        )
    }

    private fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        duration: Long = 450L
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return false
        }

        return try {
            val path = Path().apply {
                moveTo(startX, startY)
                lineTo(endX, endY)
            }

            val gesture = GestureDescription.Builder()
                .addStroke(
                    GestureDescription.StrokeDescription(
                        path,
                        0L,
                        duration.coerceIn(100L, 2000L)
                    )
                )
                .build()

            dispatchGesture(gesture, null, null)

        } catch (_: Exception) {
            false
        }
    }
}
