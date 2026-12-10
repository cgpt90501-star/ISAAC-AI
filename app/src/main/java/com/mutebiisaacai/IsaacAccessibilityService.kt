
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

/**
 * One visible, non-sensitive element exposed by Android Accessibility.
 * Bounds are absolute screen pixels from getBoundsInScreen().
 */
data class TradingScreenElement(
    val label: String,
    val text: String?,
    val description: String?,
    val className: String?,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
    val enabled: Boolean,
    val selected: Boolean,
    val focused: Boolean
)

class IsaacAccessibilityService : AccessibilityService() {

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
        // If the user opens the app that received a message, cancel its pending
        // automatic acknowledgement so ISAAC does not reply while the user is reading.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val foregroundPackage = event.packageName?.toString().orEmpty()
            if (foregroundPackage.isNotBlank() && foregroundPackage != packageName) {
                IsaacMessageReaderStore.noteForegroundPackage(foregroundPackage)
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

    @Suppress("DEPRECATION")
    private fun getApplicationWindowRoots(): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        val windowSnapshot = try {
            windows.toList()
        } catch (_: Exception) {
            emptyList()
        }
        try {
            windowSnapshot
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .forEach { window ->
                    try { window.root?.let { roots.add(it) } } catch (_: Exception) { }
                }
        } catch (_: Exception) {
            // A window may disappear while Android is updating the screen.
        } finally {
            // Window objects are snapshots too; release them after obtaining
            // independent root-node snapshots to avoid retaining stale windows.
            if (Build.VERSION.SDK_INT < 33) {
                windowSnapshot.forEach { window ->
                    try { window.recycle() } catch (_: Exception) { }
                }
            }
        }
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


    /**
     * Read visible, non-editable text for the trading WebTerminal only.
     * Editable fields are skipped so account login values and passwords are
     * never copied into ISAAC's trading observation panel.
     */
    fun getTradingScreenText(): String {
        val roots = getApplicationWindowRoots()
        if (roots.isEmpty()) return "No accessible terminal window is available."
        val collected = linkedSetOf<String>()
        try {
            roots.forEach { root -> collectTradingText(root, collected) }
        } catch (_: Exception) {
            return "I had trouble reading the visible trading information."
        } finally {
            roots.forEach { root -> releaseNode(root) }
        }
        return collected.joinToString("\n").take(5000).ifBlank {
            "The terminal has no readable text at the moment. Chart graphics may not be exposed to accessibility."
        }
    }

    private fun collectTradingText(
        node: AccessibilityNodeInfo?,
        collected: MutableSet<String>
    ) {
        if (node == null) return
        try {
            if (node.isVisibleToUser && !node.isEditable && !node.isPassword) {
                node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { collected.add(it) }
                node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { collected.add(it) }
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                try {
                    collectTradingText(child, collected)
                } finally {
                    releaseNode(child)
                }
            }
        } catch (_: Exception) {
            // The page can update while accessibility nodes are being traversed.
        }
    }

    /**
     * Return a bounded structural snapshot of ISAAC's own trading workspace.
     * The MT5 WebTerminal is embedded in this app, so its WebView accessibility
     * tree belongs to this package. Other application windows are deliberately
     * excluded to avoid reading unrelated apps into the trading display.
     *
     * Editable and password nodes are never copied. This is structural
     * Accessibility evidence only; it is not screenshot/chart vision.
     */
    fun getTradingScreenElements(maxElements: Int = 160): List<TradingScreenElement> {
        val roots = getApplicationWindowRoots()
        val ownRoots = mutableListOf<AccessibilityNodeInfo>()
        try {
            roots.forEach { root ->
                if (root.packageName?.toString() == packageName) {
                    ownRoots.add(root)
                } else {
                    releaseNode(root)
                }
            }
            if (ownRoots.isEmpty()) return emptyList()

            val elements = mutableListOf<TradingScreenElement>()
            ownRoots.forEach { root ->
                collectTradingElements(root, elements, maxElements.coerceIn(1, 300))
            }
            return elements.distinctBy {
                listOf(it.label, it.left, it.top, it.right, it.bottom, it.className).joinToString("|")
            }.take(maxElements.coerceIn(1, 300))
        } catch (_: Exception) {
            return emptyList()
        } finally {
            ownRoots.forEach { root -> releaseNode(root) }
        }
    }

    private fun collectTradingElements(
        node: AccessibilityNodeInfo?,
        output: MutableList<TradingScreenElement>,
        limit: Int
    ) {
        if (node == null || output.size >= limit) return
        try {
            if (node.isVisibleToUser && !node.isEditable && !node.isPassword) {
                val text = node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
                val description = node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }
                if (text != null || description != null || (node.isClickable && node.isEnabled)) {
                    val bounds = Rect()
                    node.getBoundsInScreen(bounds)
                    val className = node.className?.toString()
                    val label = text ?: description ?: className?.substringAfterLast('.') ?: "Interactive element"
                    if (bounds.width() > 0 && bounds.height() > 0) {
                        output.add(
                            TradingScreenElement(
                                label = label.take(160),
                                text = text?.take(300),
                                description = description?.take(300),
                                className = className?.take(160),
                                left = bounds.left,
                                top = bounds.top,
                                right = bounds.right,
                                bottom = bounds.bottom,
                                clickable = node.isClickable,
                                enabled = node.isEnabled,
                                selected = node.isSelected,
                                focused = node.isFocused
                            )
                        )
                    }
                }
            }
            for (index in 0 until node.childCount) {
                if (output.size >= limit) break
                val child = node.getChild(index) ?: continue
                try {
                    collectTradingElements(child, output, limit)
                } finally {
                    releaseNode(child)
                }
            }
        } catch (_: Exception) {
            // WebTerminal content can change while Android exposes its node tree.
        }
    }

    fun getScreenText(): String {
        // In split-screen mode Android can expose more than one interactive
        // window. Read every available window so Isaac can inspect the app
        // beside it, not only whichever pane currently has keyboard focus.
        val roots = getApplicationWindowRoots()

        if (roots.isEmpty()) return "I cannot access the current screen."

        val collected = linkedSetOf<String>()
        try {
            roots.forEach { root ->
                collected.add("APP WINDOW: ${root.packageName ?: "unknown"}")
                collectText(root, collected)
            }
        } catch (_: Exception) {
            return "I had trouble reading this screen."
        } finally {
            roots.forEach { root -> releaseNode(root) }
        }

        return collected.joinToString("\n").take(12000).ifBlank {
            "No readable text was found in the visible app windows."
        }
    }

    private fun collectText(
        node: AccessibilityNodeInfo?,
        collected: MutableSet<String>
    ) {
        if (node == null) return

        try {
            if (node.isVisibleToUser) {
                // Never copy values from editable fields or password nodes.
                // Hints and view IDs remain available so safe search controls
                // can still be identified without exposing typed content.
                if (!node.isEditable && !node.isPassword) {
                    val text = node.text?.toString()?.trim()
                    val description = node.contentDescription?.toString()?.trim()
                    if (!text.isNullOrBlank()) collected.add(text)
                    if (!description.isNullOrBlank()) collected.add(description)
                }

                // Expose useful accessibility metadata for controls whose
                // visible label is absent (common in browser/search fields).
                val hint = if (Build.VERSION.SDK_INT >= 26) {
                    node.hintText?.toString()?.trim()
                } else null
                if (!hint.isNullOrBlank()) {
                    collected.add("FIELD HINT: $hint")
                }

                val viewId = node.viewIdResourceName?.trim().orEmpty()
                if (viewId.isNotBlank()) {
                    collected.add("VIEW ID: $viewId")
                }

                if (node.isEditable && node.isVisibleToUser) {
                    val fieldState = buildString {
                        append("EDITABLE FIELD")
                        if (node.isFocused) append(" (FOCUSED)")
                        if (node.isPassword) {
                            append(" (PASSWORD - DO NOT READ OR TYPE)")
                        } else if (!node.text.isNullOrBlank()) {
                            // Reveal only whether a safe field contains text,
                            // never the typed value itself.
                            append(" (HAS TEXT)")
                        }
                    }
                    collected.add(fieldState)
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
        // When another app is open, never type into Isaac's own chat composer
        // just because it happens to retain keyboard focus.
        val targetRoots = externalRoots.ifEmpty { roots }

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

    /**
     * Submit the focused, visible, non-password field using its IME action.
     */
    fun submitFocusedSearch(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val roots = getApplicationWindowRoots()
        if (roots.isEmpty()) return false
        val externalRoots = roots.filter { it.packageName?.toString() != packageName }
        try {
            for (root in externalRoots) {
                val focused = try {
                    root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                } catch (_: Exception) {
                    null
                } ?: continue
                try {
                    if (focused.isVisibleToUser && focused.isEnabled &&
                        focused.isEditable && !focused.isPassword
                    ) {
                        return focused.performAction(
                            AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
                        )
                    }
                } finally {
                    releaseNode(focused)
                }
            }
        } finally {
            roots.forEach { releaseNode(it) }
        }
        return false
    }

    /**
     * Click the first visible clickable item inside a search-results container.
     * The container is identified by accessibility resource ID, not app name.
     */
    fun clickFirstSearchResult(): Boolean {
        val roots = getApplicationWindowRoots()
        if (roots.isEmpty()) return false
        try {
            for (root in roots) {
                if (clickFirstResultContainer(root)) return true
            }
        } finally {
            roots.forEach { releaseNode(it) }
        }
        return false
    }

    private fun isSearchResultsContainer(node: AccessibilityNodeInfo): Boolean {
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val listLike = id.contains("list") || id.contains("recycler") || id.contains("results")
        val resultLike = id.contains("result") || id.contains("search")
        return node.isVisibleToUser && listLike && resultLike
    }

    private fun clickFirstResultContainer(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        try {
            if (isSearchResultsContainer(node)) {
                for (index in 0 until node.childCount) {
                    val child = node.getChild(index) ?: continue
                    val clicked = try { clickFirstClickableDescendant(child) }
                    finally { releaseNode(child) }
                    if (clicked) return true
                }
                return false
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                val clicked = try { clickFirstResultContainer(child) }
                finally { releaseNode(child) }
                if (clicked) return true
            }
        } catch (_: Exception) {
            return false
        }
        return false
    }

    private fun clickFirstClickableDescendant(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        try {
            if (node.isVisibleToUser && node.isEnabled && node.isClickable) {
                if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                if (tapNodeCenter(node)) return true
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                val clicked = try {
                    clickFirstClickableDescendant(child)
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

                val matches = if (exactOnly) {
                    nodeText.equals(target, true) ||
                        description.equals(target, true)
                } else {
                    nodeText.contains(target, true) ||
                        description.contains(target, true)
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

                            if (clicked) return true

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
                    if (tapNodeCenter(node)) return true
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
