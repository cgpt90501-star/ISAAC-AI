package com.mutebi.isaacai

import org.junit.Assert.*
import org.junit.Test

class TaskUnderstandingTest {
    @Test fun engineeringQuestionUsesKnowledgeRoute() {
        val result = TaskUnderstandingEngine.analyze("How would you engineer a car?")
        assertEquals(TaskRoute.KNOWLEDGE, result.route)
        assertEquals(TaskComplexity.DEEP, result.complexity)
    }

    @Test fun findFunnyVideoRequiresMultimodalEvidence() {
        val result = TaskUnderstandingEngine.analyze("Find a video that can make me laugh until I cry")
        assertEquals(TaskRoute.MULTIMODAL, result.route)
        assertTrue(result.requiresEvidenceInspection)
        assertTrue(result.requiredCapabilities.contains(TaskCapability.VIDEO_UNDERSTANDING))
        assertTrue(result.requiredCapabilities.contains(TaskCapability.CLOUD_REASONING))
    }

    @Test fun simpleAppLaunchUsesPhoneRoute() {
        val result = TaskUnderstandingEngine.analyze("open WhatsApp")
        assertEquals(TaskRoute.PHONE_CONTROL, result.route)
    }
}
