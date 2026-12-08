package com.mutebi.isaacai

/**
 * Guards the executor against planner actions that drift away from the
 * user's original app or exact search phrase. This does not interpret
 * commands; it only rejects obvious destination/query mismatches.
 */
internal object TaskActionPolicy {

    private val knownApps = listOf(
        "tiktok", "youtube", "whatsapp", "instagram",
        "facebook", "telegram", "chrome", "google"
    )

    fun isCompatibleWithGoal(
        originalGoal: String,
        actionName: String,
        actionTarget: String
    ): Boolean {
        val goal = originalGoal.trim()
        val action = actionName.trim().uppercase()
        val target = actionTarget.trim()

        if (goal.isBlank() || action.isBlank() || target.isBlank()) return false

        val mentionedApp = knownApps.filter {
            Regex("\\b" + Regex.escape(it) + "\\b", RegexOption.IGNORE_CASE)
                .containsMatchIn(goal)
        }.minByOrNull { goal.indexOf(it, ignoreCase = true) }

        if (action == "OPEN_APP" && mentionedApp != null &&
            !target.contains(mentionedApp, ignoreCase = true)
        ) {
            return false
        }

        val explicitlyRequestsWeb = listOf(
            "search the web", "search online", "web search",
            "in the browser", "using the browser", "google search",
            "search google", "on google"
        ).any { goal.contains(it, ignoreCase = true) }

        if (action == "SEARCH_WEB" &&
            mentionedApp != null &&
            mentionedApp !in listOf("google", "chrome") &&
            !explicitlyRequestsWeb
        ) {
            return false
        }

        val exactQuery = extractSearchQuery(goal)
        if (exactQuery != null &&
            action in listOf("SEARCH_WEB", "TYPE_TEXT") &&
            !target.equals(exactQuery, ignoreCase = true)
        ) {
            return false
        }

        return true
    }

    internal fun extractSearchQuery(goal: String): String? {
        val quoted = Regex(
            """(?is)\b(?:search|look\s+for|find)\s+(?:for\s+)?["“'‘](.+?)["”'’]"""
        ).find(goal)?.groupValues?.getOrNull(1)?.trim()

        if (!quoted.isNullOrBlank()) return quoted

        val plain = Regex(
            """(?is)\b(?:search|look\s+for|find)\s+for\s+(.+?)(?=\s+(?:in|on|using)\s+(?:the\s+)?(?:tiktok|youtube|google|chrome|whatsapp|instagram|facebook|telegram)\b|\s+and\s+(?:then\s+)?(?:play|open|watch|click|scroll|tap)\b|[.!?]|$)"""
        ).find(goal)?.groupValues?.getOrNull(1)?.trim()

        return plain?.takeIf { it.isNotBlank() }
    }
}
