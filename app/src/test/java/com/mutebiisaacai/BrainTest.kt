package com.mutebi.isaacai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainTest {

    @Test
    fun stopCommandAlwaysWinsWithoutOnlinePlanner() = runBlocking {
        val decision = Brain().think(BrainRequest("stop everything"))
        assertEquals(BrainIntent.STOP, decision.intent)
        assertEquals(listOf("STOP_ALL_ACTIONS"), decision.actions)
    }

    @Test
    fun paymentRequestRequiresConfirmationOffline() = runBlocking {
        val decision = Brain().think(BrainRequest("pay rent today"))
        assertEquals(BrainIntent.PAYMENT, decision.intent)
        assertTrue(decision.requiresConfirmation)
    }

    @Test
    fun unrecognisedInstructionIsNotPretendedToBeUnderstood() = runBlocking {
        val decision = Brain().think(BrainRequest("qwerty zzz"))
        assertEquals(BrainIntent.UNKNOWN, decision.intent)
        assertFalse(decision.understood)
    }

    @Test
    fun theWordThisDoesNotTriggerGreetingDuringTaskPlanning() = runBlocking {
        val decision = Brain().think(
            BrainRequest("ORIGINAL USER GOAL: Open YouTube. Continue toward this exact outcome.")
        )
        assertEquals(BrainIntent.OPEN_APP, decision.intent)
        assertEquals(listOf("OPEN_APP:YouTube"), decision.actions)
    }

    @Test
    fun youtubeGoalUsesTheVisibleAppSearchInsteadOfReopeningYouTube() = runBlocking {
        val decision = Brain().think(
            BrainRequest(
                instruction = "ORIGINAL USER GOAL: Find interesting videos on YouTube. Continue toward this exact outcome.",
                screenText = "APP WINDOW: com.google.android.youtube\nSearch YouTube"
            )
        )
        assertEquals(listOf("CLICK:Search YouTube"), decision.actions)
    }
    @Test
    fun howToQuestionIsNotMisclassifiedAsAnAppLaunch() = runBlocking {
        val decision = Brain().think(BrainRequest("How do I open WhatsApp?"))
        assertEquals(BrainIntent.QUESTION, decision.intent)
        assertEquals(listOf("QUESTION"), decision.actions)
    }
}
