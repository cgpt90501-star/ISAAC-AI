package com.mutebi.isaacai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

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
        // Android sends screen-change events here.
        // Isaac reads the screen when the AI requests it.
    }

    override fun onInterrupt() {
        // Android may interrupt the service temporarily.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    // READ: collect text currently exposed by the accessibility tree.
    fun getScreenText(): String {
        val root = rootInActiveWindow
            ?: return "I cannot read the screen right now. Make sure Isaac's Accessibility Service is enabled."

        val collected = linkedSetOf<String>()

        try {
            collectText(root, collected)
        } catch (_: Exception) {
            return "I had trouble reading this screen."
        } finally {
            recycleIfNeeded(root)
        }

        return collected
            .joinToString("\n")
            .take(12000)
            .ifBlank { "No readable text was found on this screen." }
    }

    private fun collectText(
        node: AccessibilityNodeInfo?,
        collected: MutableSet<String>
    ) {
        if (node == null) return

        try {
            if (node.isVisibleToUser) {
                val visibleText = node.text?.toString()?.trim()
                val description = node.contentDescription?.toString()?.trim()

                if (!visibleText.isNullOrBlank()) {
                    collected.add(visibleText)
                } else if (!description.isNullOrBlank()) {
                    collected.add(description)
                }
            }

            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                try {
                    collectText(child, collected)
                } finally {
                    recycleIfNeeded(child)
                }
            }
        } catch (_: Exception) {
            // A screen can change while Android is providing its nodes.
        }
    }

    // CLICK: try exact text first, then a partial text match.
    fun clickByText(targetText: String): Boolean {
        if (targetText.isBlank()) return false

        val root = rootInActiveWindow ?: return false

        try {
            if (findAndClick(root, targetText, exactOnly = true)) {
                return true
            }

            return findAndClick(root, targetText, exactOnly = false)
        } catch (_: Exception) {
            return false
        } finally {
            recycleIfNeeded(root)
        }
    }

    private fun findAndClick(
        node: AccessibilityNodeInfo?,
        targetText: String,
        exactOnly: Boolean
    ): Boolean {
        if (node == null) return false

        try {
            if (!node.isVisibleToUser || !node.isEnabled) {
                return false
            }

            val nodeText = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty()
            val target = targetText.trim()

            val matches = if (exactOnly) {
                nodeText.equals(target, ignoreCase = true) ||
                    description.equals(target, ignoreCase = true)
            } else {
                nodeText.contains(target, ignoreCase = true) ||
                    description.contains(target, ignoreCase = true)
            }

            if (matches) {
                // Prefer clicking the matching node or its nearest clickable parent.
                var candidate: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)

                repeat(6) {
                    val current = candidate ?: return@repeat

                    if (current.isVisibleToUser &&
                        current.isEnabled &&
                        current.isClickable
                    ) {
                        val clicked = current.performAction(
                            AccessibilityNodeInfo.ACTION_CLICK
                        )
                        recycleIfNeeded(current)
                        candidate = null

                        if (clicked) return true
                        return@repeat
                    }

                    val parent = current.parent
                    recycleIfNeeded(current)
                    candidate = parent
                }

                candidate?.let { recycleIfNeeded(it) }
            }

            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue

                val clicked = try {
                    findAndClick(child, targetText, exactOnly)
                } finally {
                    recycleIfNeeded(child)
                }

                if (clicked) return true
            }
        } catch (_: Exception) {
            return false
        }

        return false
    }

    // SCROLL: use the first visible scrollable area.
    fun scrollScreenForward(): Boolean {
        return performScroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    }

    fun scrollScreenBackward(): Boolean {
        return performScroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    private fun performScroll(action: Int): Boolean {
        val root = rootInActiveWindow ?: return false

        try {
            return scrollNode(root, action)
        } catch (_: Exception) {
            return false
        } finally {
            recycleIfNeeded(root)
        }
    }

    private fun scrollNode(
        node: AccessibilityNodeInfo?,
        action: Int
    ): Boolean {
        if (node == null) return false

        try {
            if (node.isVisibleToUser && node.isScrollable && node.isEnabled) {
                if (node.performAction(action)) return true
            }

            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue

                val scrolled = try {
                    scrollNode(child, action)
                } finally {
                    recycleIfNeeded(child)
                }

                if (scrolled) return true
            }
        } catch (_: Exception) {
            return false
        }

        return false
    }

    // NAVIGATION: go back or return to the Android home screen.
    fun pressBack(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun pressHome(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_HOME)
    }

    // GESTURES: swipe the screen when the accessibility tree cannot scroll it.
    fun swipeUp(): Boolean {
        return dispatchSwipe(
            startX = 500f,
            startY = 1500f,
            endX = 500f,
            endY = 500f
        )
    }

    fun swipeDown(): Boolean {
        return dispatchSwipe(
            startX = 500f,
            startY = 500f,
            endX = 500f,
            endY = 1500f
        )
    }

    private fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false

        return try {
            val path = Path().apply {
                moveTo(startX, startY)
                lineTo(endX, endY)
            }

            val gesture = GestureDescription.Builder()
                .addStroke(
                    GestureDescription.StrokeDescription(
                        path,
                        0,
                        350
                    )
                )
                .build()

            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    private fun recycleIfNeeded(node: AccessibilityNodeInfo?) {
        if (node != null && Build.VERSION.SDK_INT < 33) {
            try {
                node.recycle()
            } catch (_: Exception) {
                // Ignore nodes already released by Android.
            }
        }
    }
}
