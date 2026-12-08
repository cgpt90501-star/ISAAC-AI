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

        val destinationApp = findDestinationApp(goal)

        if (action == "OPEN_APP" && destinationApp != null &&
            !target.contains(destinationApp, ignoreCase = true)
        ) {
            return false
        }

        val explicitlyRequestsWeb = listOf(
            "search the web", "search online", "web search",
            "in the browser", "using the browser", "google search",
            "search google", "on google"
        ).any { goal.contains(it, ignoreCase = true) }

        if (action == "SEARCH_WEB" &&
            destinationApp != null &&
            destinationApp !in listOf("google", "chrome") &&
            !explicitlyRequestsWeb
        ) {
            return false
        }

        val exactQuery = extractSearchQuery(goal)
        val hasSearchIntent = listOf("search", "look for", "find").any {
            goal.contains(it, ignoreCase = true)
        }

        if (action == "TYPE_TEXT") {
            val explicitTextIntent = hasSearchIntent || listOf(
                "type", "enter", "write", "message",
                "reply", "send", "fill", "comment"
            ).any { goal.contains(it, ignoreCase = true) }
            if (!explicitTextIntent) return false
            if (hasSearchIntent && exactQuery == null) return false
        }

        if (action == "CLICK") {
            val guardedTargets = listOf(
                "search", "like", "share", "comment", "follow",
                "subscribe", "download", "delete", "buy", "purchase"
            )
            val guardedTarget = guardedTargets.firstOrNull {
                target.contains(it, ignoreCase = true)
            }
            val targetWasRequested = when (guardedTarget) {
                "search" -> hasSearchIntent
                "buy", "purchase" -> goal.contains("buy", true) ||
                    goal.contains("purchase", true)
                else -> guardedTarget?.let { goal.contains(it, true) } ?: true
            }
            if (guardedTarget != null && !targetWasRequested) return false

            if (target.contains("send", true) &&
                !listOf("send", "reply", "message").any {
                    goal.contains(it, ignoreCase = true)
                }
            ) {
                return false
            }
        }

        if (exactQuery != null &&
            action in listOf("SEARCH_WEB", "TYPE_TEXT") &&
            !target.equals(exactQuery, ignoreCase = true)
        ) {
            return false
        }

        return true
    }

    private fun findDestinationApp(goal: String): String? {
        val destinations = knownApps.filter { app ->
            val escaped = Regex.escape(app)
            val patterns = listOf(
                """(?i)\b(?:open|launch|start|go\s+to|switch\s+to)\s+(?:the\s+)?$escaped\b""",
                """(?i)\b(?:in|on|using|through)\s+(?:the\s+)?$escaped\b""",
                """(?i)\bsearch\s+(?:in|on)\s+(?:the\s+)?$escaped\b""",
                """(?i)\bsearch\s+$escaped\s+for\b"""
            )
            patterns.any { Regex(it).containsMatchIn(goal) }
        }
        return destinations.minByOrNull { goal.indexOf(it, ignoreCase = true) }
    }

    internal fun extractSearchQuery(goal: String): String? {
        val webQuoted = Regex(
            """(?is)\bsearch\s+(?:the\s+)?(?:web|internet|online|google)\s+for\s+["“'‘](.+?)["”'’]"""
        ).find(goal)?.groupValues?.getOrNull(1)?.trim()

        if (!webQuoted.isNullOrBlank()) return webQuoted

        val appQuoted = Regex(
            """(?is)\bsearch\s+(?:in\s+|on\s+)?(?:tiktok|youtube|google|chrome|whatsapp|instagram|facebook|telegram)\s+for\s+["“'‘](.+?)["”'’]"""
        ).find(goal)?.groupValues?.getOrNull(1)?.trim()

        if (!appQuoted.isNullOrBlank()) return appQuoted

        val quoted = Regex(
            """(?is)\b(?:search|look\s+for|find)\s+(?:for\s+)?["“'‘](.+?)["”'’]"""
        ).find(goal)?.groupValues?.getOrNull(1)?.trim()

        if (!quoted.isNullOrBlank()) return quoted

        val webSearch = Regex(
            """(?is)\bsearch\s+(?:the\s+)?(?:web|internet|online|google)\s+for\s+(.+?)(?=[.!?]|$)"""
        ).find(goal)?.groupValues?.getOrNull(1)?.trim()

        if (!webSearch.isNullOrBlank()) return webSearch

        val appSearch = Regex(
            """(?is)\bsearch\s+(?:in\s+|on\s+)?(?:tiktok|youtube|google|chrome|whatsapp|instagram|facebook|telegram)\s+for\s+(.+?)(?=\s+and\s+(?:then\s+)?(?:play|open|watch|click|scroll|tap)\b|[.!?]|$)"""
        ).find(goal)?.groupValues?.getOrNull(1)?.trim()

        if (!appSearch.isNullOrBlank()) return appSearch

        val plain = Regex(
            """(?is)\b(?:search\s+for|look\s+for|find)\s+(.+?)(?=\s+(?:in|on|using)\s+(?:the\s+)?(?:tiktok|youtube|google|chrome|whatsapp|instagram|facebook|telegram)\b|\s+on\s+(?:the\s+)?(?:web|internet)\b|\s+and\s+(?:then\s+)?(?:play|open|watch|click|scroll|tap)\b|[.!?]|$)"""
        ).find(goal)?.groupValues?.getOrNull(1)?.trim()

        return plain?.takeIf { it.isNotBlank() }
    }
}
