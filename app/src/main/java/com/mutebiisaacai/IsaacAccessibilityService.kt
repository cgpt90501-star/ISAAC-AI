package com.mutebi.isaacai

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class IsaacAccessibilityService : AccessibilityService() {

    companion object {
        var instance: IsaacAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Runs when the screen changes
    }

    override fun onInterrupt() {
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    // 1. EYES: Reads all visible text on the current phone screen
    fun readScreenText(): String {
        val rootNode = rootInActiveWindow ?: return "Cannot see screen right now."
        val textList = mutableListOf<String>()
        collectText(rootNode, textList)
        return textList.joinToString("\n")
    }

    private fun collectText(node: AccessibilityNodeInfo?, list: MutableList<String>) {
        if (node == null) return
        val text = node.text?.toString() ?: node.contentDescription?.toString()
        if (!text.isNullOrBlank()) {
            list.add(text)
        }
        for (i in 0 until node.childCount) {
            collectText(node.getChild(i), list)
        }
    }

    // 2. HANDS: Finds a button or link matching the given word and clicks it
    fun clickButtonByText(targetText: String): Boolean {
        val rootNode = rootInActiveWindow ?: return false
        return findAndClick(rootNode, targetText)
    }

    private fun findAndClick(node: AccessibilityNodeInfo?, targetText: String): Boolean {
        if (node == null) return false
        val nodeText = node.text?.toString() ?: node.contentDescription?.toString() ?: ""
        if (nodeText.contains(targetText, ignoreCase = true)) {
            var currentNode: AccessibilityNodeInfo? = node
            while (currentNode != null) {
                if (currentNode.isClickable) {
                    return currentNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                currentNode = currentNode.parent
            }
            return false
        }
        for (i in 0 until node.childCount) {
            if (findAndClick(node.getChild(i), targetText)) {
                return true
            }
        }
        return false
    }
}
