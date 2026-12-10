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
    @Test fun politeMultiActionCommandsUseDeepPhoneControlRoute() {
        val result = TaskUnderstandingEngine.analyze("Please open WhatsApp and search for Kevin")
        assertEquals(TaskRoute.PHONE_CONTROL, result.route)
        assertEquals(TaskComplexity.DEEP, result.complexity)
        assertTrue(result.requiredCapabilities.contains(TaskCapability.PHONE_CONTROL))
    }

    @Test fun howToQuestionsAreNotMistakenForPhoneActions() {
        val result = TaskUnderstandingEngine.analyze("How do I open WhatsApp?")
        assertEquals(TaskRoute.KNOWLEDGE, result.route)
        assertFalse(result.requiredCapabilities.contains(TaskCapability.PHONE_CONTROL))
    }
    @Test fun helpMePlayChessUsesDeepPhoneControlAndVisibleEvidence() {
        val result = TaskUnderstandingEngine.analyze("Can you help me play chess?")
        assertEquals(TaskRoute.PHONE_CONTROL, result.route)
        assertEquals(TaskComplexity.DEEP, result.complexity)
        assertTrue(result.requiresEvidenceInspection)
        assertTrue(result.requiredCapabilities.contains(TaskCapability.PHONE_CONTROL))
    }

    @Test fun brokenEnglishWhatsAppCommandIsUnderstood() {
        val result = TaskUnderstandingEngine.analyze("Can you go and open for me Whats App")
        assertEquals(TaskRoute.PHONE_CONTROL, result.route)
    }

    @Test fun commonSpokenPhrasesNormalizeWithoutChangingReplyContent() {
        assertEquals("open whatsapp", SpokenLanguageDictionary.normalize("Please can you go inside Whats App for me"))
        assertEquals("read message", SpokenLanguageDictionary.normalize("What did he say"))
        assertEquals("check isaac app", SpokenLanguageDictionary.normalize("Check my Isaac app"))
        assertEquals("open whatsapp", SpokenLanguageDictionary.normalize("You open for me Whats App"))
    }

    @Test fun helpMeEditVideoUsesMultimodalAndPhoneControlCapabilities() {
        val result = TaskUnderstandingEngine.analyze("Help me edit this video in CapCut")
        assertEquals(TaskRoute.MULTIMODAL, result.route)
        assertTrue(result.requiredCapabilities.contains(TaskCapability.PHONE_CONTROL))
        assertTrue(result.requiredCapabilities.contains(TaskCapability.VIDEO_UNDERSTANDING))
    }

}
