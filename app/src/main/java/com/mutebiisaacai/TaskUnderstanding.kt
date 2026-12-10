package com.mutebi.isaacai

enum class TaskComplexity { SIMPLE, MODERATE, DEEP }
enum class TaskRoute { PHONE_CONTROL, KNOWLEDGE, RESEARCH, MULTIMODAL }
enum class TaskCapability { PHONE_CONTROL, CLOUD_REASONING, WEB_RESEARCH, IMAGE_UNDERSTANDING, VIDEO_UNDERSTANDING }

data class TaskUnderstanding(
    val route: TaskRoute,
    val complexity: TaskComplexity,
    val requiresEvidenceInspection: Boolean,
    val successCriteria: List<String>,
    val requiredCapabilities: Set<TaskCapability>
)

/**
 * Lightweight intent/capability routing only. This does not itself search the
 * web or inspect media; it tells the planner which capabilities are required.
 */
object TaskUnderstandingEngine {
    fun analyze(request: String): TaskUnderstanding {
        val text = SpokenLanguageDictionary.normalize(request)
        val research = listOf("research", "compare sources", "latest", "current information", "find evidence")
            .any { text.contains(it) }
        val video = listOf("video", "watch", "make me laugh").any { text.contains(it) }
        val image = listOf("image", "picture", "photo").any { text.contains(it) }
        val interactiveGame = listOf("game", "chess", "puzzle", "board game").any { text.contains(it) }
        val media = video || image
        val phoneAction = Regex(
            """^(?:(?:please|kindly|can you|could you|would you|help me|i want you to|i need you to)\s+)*(?:open|launch|start|tap|click|press|select|send|play|edit|search|scroll|swipe|type|write|save|create|read|check|find|navigate|go to|take me to)\b"""
        ).containsMatchIn(text)
        val actionVerbCount = Regex(
            """\b(open|launch|start|tap|click|press|select|send|play|edit|search|scroll|swipe|type|write|save|create|read|check|find|navigate)\b"""
        ).findAll(text).count()
        val question = text.startsWith("what ") || text.startsWith("how ") ||
            text.startsWith("why ") || text.startsWith("explain ") ||
            text.startsWith("teach me ") || text.startsWith("design ")
        val multiStepPhoneTask = phoneAction && (
            actionVerbCount > 1 ||
                listOf(" then ", " and then ", " after that ", " next ", " finally ")
                    .any { text.contains(it) }
            )

        val route = when {
            media -> TaskRoute.MULTIMODAL
            research -> TaskRoute.RESEARCH
            phoneAction -> TaskRoute.PHONE_CONTROL
            else -> TaskRoute.KNOWLEDGE
        }
        val complexity = when {
            research || media || interactiveGame || text.contains("engineer") || text.contains("design") -> TaskComplexity.DEEP
            multiStepPhoneTask -> TaskComplexity.DEEP
            phoneAction -> TaskComplexity.MODERATE
            else -> TaskComplexity.SIMPLE
        }
        val needsEvidence = research || media || interactiveGame || text.contains("compare") || text.contains("best ")
        val capabilities = buildSet {
            if (phoneAction || interactiveGame) add(TaskCapability.PHONE_CONTROL)
            if (question || !phoneAction || complexity == TaskComplexity.DEEP) add(TaskCapability.CLOUD_REASONING)
            if (research) add(TaskCapability.WEB_RESEARCH)
            if (image) add(TaskCapability.IMAGE_UNDERSTANDING)
            if (video) add(TaskCapability.VIDEO_UNDERSTANDING)
        }
        val criteria = buildList {
            add("Preserve the user's intended outcome.")
            if (needsEvidence) add("Inspect available evidence before selecting or reporting a result.")
            if (route == TaskRoute.PHONE_CONTROL) add("Verify the requested state on the device.")
            if (route == TaskRoute.KNOWLEDGE || route == TaskRoute.RESEARCH) add("Distinguish established facts from uncertainty.")
            if (media) add("Do not claim media content was understood unless accessible content was actually inspected.")
            if (interactiveGame) add("Use only game controls and board information exposed by Android accessibility; pause if the board is not readable.")
        }
        return TaskUnderstanding(route, complexity, needsEvidence, criteria, capabilities)
    }
}
