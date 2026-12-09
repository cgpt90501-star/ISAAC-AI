package com.mutebi.isaacai

import java.util.Locale

/**
 * Shared boundary rules between the adaptive planner, installed-app router,
 * and the Hands executor. Keep action names separate from task context.
 */
internal object AdaptiveActionContract {

    /**
     * Select the next YouTube action from accessibility evidence, avoiding
     * repeated clicks on a focused search field and distinguishing suggestions
     * from submitted results.
     */
    fun youtubeNextAction(screenText: String): String? {
        if (!screenText.contains("APP WINDOW: com.google.android.youtube", ignoreCase = true)) {
            return null
        }
        val lines = screenText.lines()
        val hasResultsList = screenText.contains(
            "VIEW ID: com.google.android.youtube:id/results_recycler_view",
            ignoreCase = true
        )
        val hasSuggestions = screenText.contains(
            "VIEW ID: com.google.android.youtube:id/edit_suggestion",
            ignoreCase = true
        )
        val searchFieldVisible = screenText.contains(
            "VIEW ID: com.google.android.youtube:id/search_edit_text",
            ignoreCase = true
        )
        val searchFieldFocused = screenText.contains(
            "EDITABLE FIELD (FOCUSED)",
            ignoreCase = true
        )
        if (hasResultsList && !hasSuggestions && !searchFieldFocused) {
            return "CLICK_FIRST_YOUTUBE_RESULT"
        }
        if (searchFieldVisible && searchFieldFocused) {
            val hintIndex = lines.indexOfFirst {
                it.trim().equals("FIELD HINT: Search YouTube", ignoreCase = true)
            }
            val previous = if (hintIndex > 0) lines[hintIndex - 1].trim() else ""
            val queryPresent = previous.isNotBlank() &&
                !previous.startsWith("VIEW ID:", ignoreCase = true) &&
                !previous.startsWith("FIELD HINT:", ignoreCase = true) &&
                !previous.startsWith("APP WINDOW:", ignoreCase = true) &&
                !previous.startsWith("EDITABLE FIELD", ignoreCase = true) &&
                !previous.equals("Clear", ignoreCase = true)
            if (queryPresent) return "SUBMIT_SEARCH"
            return null
        }
        if (searchFieldVisible && !hasResultsList) return "CLICK:Search YouTube"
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
