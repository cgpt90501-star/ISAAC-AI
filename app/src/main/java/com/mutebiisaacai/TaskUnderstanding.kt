package com.mutebi.isaacai

enum class TaskComplexity { SIMPLE, MODERATE, DEEP }
enum class TaskRoute { PHONE_CONTROL, KNOWLEDGE, RESEARCH, MULTIMODAL }

data class TaskUnderstanding(
    val route: TaskRoute,
    val complexity: TaskComplexity,
    val requiresEvidenceInspection: Boolean,
    val successCriteria: List<String>
)

/** Lightweight routing only; it never claims to have understood external content. */
object TaskUnderstandingEngine {
    fun analyze(request: String): TaskUnderstanding {
        val text = request.lowercase().trim()
        val research = listOf("research", "compare sources", "latest", "current information", "find evidence")
            .any { text.contains(it) }
        val media = listOf("video", "image", "picture", "photo", "audio", "make me laugh", "watch")
            .any { text.contains(it) }
        val phoneAction = listOf("open ", "tap ", "click ", "send ", "play ", "search ", "scroll ")
            .any { text.startsWith(it) }
        val question = text.startsWith("what ") || text.startsWith("how ") ||
            text.startsWith("why ") || text.startsWith("explain ") ||
            text.startsWith("teach me ") || text.startsWith("design ")

        val route = when {
            media -> TaskRoute.MULTIMODAL
            research -> TaskRoute.RESEARCH
            phoneAction -> TaskRoute.PHONE_CONTROL
            question -> TaskRoute.KNOWLEDGE
            else -> TaskRoute.KNOWLEDGE
        }
        val complexity = when {
            research || media || text.contains("engineer") || text.contains("design") -> TaskComplexity.DEEP
            phoneAction && (text.contains(" then ") || text.contains(" after that ")) -> TaskComplexity.DEEP
            phoneAction -> TaskComplexity.MODERATE
            else -> TaskComplexity.SIMPLE
        }
        val needsEvidence = research || media || text.contains("compare") || text.contains("best ")
        val criteria = buildList {
            add("Preserve the user's intended outcome.")
            if (needsEvidence) add("Inspect available evidence before selecting or reporting a result.")
            if (route == TaskRoute.PHONE_CONTROL) add("Verify the requested state on the device.")
            if (route == TaskRoute.KNOWLEDGE || route == TaskRoute.RESEARCH) add("Distinguish established facts from uncertainty.")
        }
        return TaskUnderstanding(route, complexity, needsEvidence, criteria)
    }
}
