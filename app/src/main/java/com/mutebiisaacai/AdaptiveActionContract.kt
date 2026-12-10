package com.mutebi.isaacai

import java.util.Locale

/**
 * Shared boundary rules between the adaptive planner, installed-app router,
 * and the Hands executor. Keep action names separate from task context.
 */
internal object AdaptiveActionContract {

    /**
     * Select a safe next search action from accessibility evidence.
     * Package-agnostic for installed apps exposing search/results semantics.
     */
    fun searchNextAction(screenText: String): String? {
        val lines = screenText.lines()
        val appWindows = lines.filter { it.startsWith("APP WINDOW:", ignoreCase = true) }
        if (appWindows.none { !it.contains("com.mutebi.isaacai", ignoreCase = true) }) return null
        val hasResultsList = lines.any { line ->
            if (!line.startsWith("VIEW ID:", ignoreCase = true)) return@any false
            val id = line.substringAfter(":").lowercase(Locale.ROOT)
            val listLike = id.contains("list") || id.contains("recycler") || id.contains("results")
            val resultLike = id.contains("result") || id.contains("search")
            listLike && resultLike
        }
        val hasSuggestions = lines.any {
            it.startsWith("VIEW ID:", ignoreCase = true) && it.contains("suggestion", ignoreCase = true)
        }
        if (hasResultsList && !hasSuggestions) return "CLICK_FIRST_RESULT"
        val focusedIndex = lines.indexOfFirst {
            it.contains("EDITABLE FIELD (FOCUSED)", ignoreCase = true)
        }
        if (focusedIndex >= 0) {
            val hintIndex = (focusedIndex - 1 downTo 0).firstOrNull { index ->
                lines[index].startsWith("FIELD HINT:", ignoreCase = true) &&
                    Regex("search|find|address|url", RegexOption.IGNORE_CASE).containsMatchIn(lines[index])
            } ?: return null
            // Accessibility reports only whether a safe search field contains
            // text; it never exposes the typed value to the planner.
            if (lines[focusedIndex].contains("HAS TEXT", ignoreCase = true)) return "SUBMIT_SEARCH"
            val previous = if (hintIndex > 0) lines[hintIndex - 1].trim() else ""
            val queryPresent = previous.isNotBlank() &&
                !previous.startsWith("VIEW ID:", ignoreCase = true) &&
                !previous.startsWith("FIELD HINT:", ignoreCase = true) &&
                !previous.startsWith("APP WINDOW:", ignoreCase = true) &&
                !previous.startsWith("EDITABLE FIELD", ignoreCase = true) &&
                !previous.equals("Clear", ignoreCase = true)
            return if (queryPresent) "SUBMIT_SEARCH" else null
        }
        return null
    }

    /**
     * READ_SCREEN is a command with no payload. The original user goal is
     * context for planning, not an executor argument.
     */
    fun executorCommand(actionName: String, target: String): String {
        val name = actionName.trim().uppercase(Locale.ROOT)
        if (name == "READ_SCREEN") return name
        return if (target.isBlank()) name else "$name:$target"
    }

    /**
     * Messages that describe internal progress rather than a result or a
     * blocker. They can be hidden by the existing Quiet status setting.
     */
    fun isRoutineProgressMessage(message: String): Boolean {
        val value = message.trim()
        val prefixes = listOf(
            "TASK IN PROGRESS",
            "TASK STEP",
            "Opening",
            "Asking Android",
            "THINKING:",
            "NEXT ACTION:",
            "CURRENT SCREEN:",
            "I sent a click action for",
            "I checked the screen after clicking",
            "I entered the requested text",
            "I performed ",
            "Waiting "
        )
        return prefixes.any { value.startsWith(it, ignoreCase = true) }
    }

    /**
     * Resolve a requested app against labels Android actually discovered.
     * This also recovers when an offline planner mistakenly returns the
     * complete instruction as the OPEN_APP target.
     */
    fun resolveInstalledAppLabel(
        requestedName: String,
        availableLabels: List<String>
    ): String? {
        val request = requestedName.trim()
        if (request.isBlank()) return null

        availableLabels.firstOrNull {
            it.isNotBlank() && it.equals(request, ignoreCase = true)
        }?.let { return it }

        // Prefer the longest real installed label contained in the request.
        // Example: "TikTok Lite and search BMW" resolves to "TikTok Lite".
        availableLabels
            .filter { it.isNotBlank() && request.contains(it, ignoreCase = true) }
            .maxByOrNull { it.length }
            ?.let { return it }

        // Preserve the existing partial-name behaviour for short app names.
        return availableLabels
            .filter { it.isNotBlank() && it.contains(request, ignoreCase = true) }
            .maxByOrNull { it.length }
    }
}
