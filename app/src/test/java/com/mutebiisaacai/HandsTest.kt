package com.mutebi.isaacai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandsTest {

    @Test
    fun sensitiveDecisionIsNotExecutedWithoutConfirmation() = runBlocking {
        var executorCalled = false
        val hands = Hands(
            HandsExecutor {
                executorCalled = true
                HandsOutcome(HandsResult.DONE, "Executed")
            }
        )
        val decision = BrainDecision(
            intent = BrainIntent.PAYMENT,
            priority = BrainPriority.CRITICAL,
            explanation = "A payment was requested.",
            actions = listOf("PAYMENT:send money"),
            requiresConfirmation = true
        )

        val outcome = hands.doDecision(
            decision = decision,
            originalInstruction = "send money",
            confirmed = false
        )

        assertEquals(HandsResult.NEED_CONFIRMATION, outcome.result)
        assertFalse("Sensitive actions must not reach the executor without confirmation.", executorCalled)
    }

    @Test
    fun ununderstoodDecisionIsNotExecuted() = runBlocking {
        var executorCalled = false
        val hands = Hands(
            HandsExecutor {
                executorCalled = true
                HandsOutcome(HandsResult.DONE, "Executed")
            }
        )
        val decision = BrainDecision(
            intent = BrainIntent.UNKNOWN,
            priority = BrainPriority.NORMAL,
            explanation = "The instruction was not understood.",
            actions = listOf("UNKNOWN"),
            understood = false
        )

        val outcome = hands.doDecision(
            decision = decision,
            originalInstruction = "unrecognised command"
        )

        assertEquals(HandsResult.FAILED, outcome.result)
        assertFalse("Ununderstood instructions must not reach the executor.", executorCalled)
    }
    @Test
    fun handsDoesNotTreatAnUnverifiedDispatchAsCompletion() = runBlocking {
        val hands = Hands(
            HandsExecutor {
                HandsOutcome(HandsResult.DONE, "Tap was dispatched.")
            }
        )

        val outcome = hands.doActions(
            actions = listOf("CLICK:Search"),
            originalInstruction = "Open the app and search"
        )

        assertEquals(HandsResult.FAILED, outcome.result)
        assertFalse(outcome.eyesVerified)
    }

    @Test
    fun handsAcceptsCompletionWhenEyesProvidesEvidence() = runBlocking {
        val hands = Hands(
            HandsExecutor {
                HandsOutcome(
                    HandsResult.DONE,
                    "Search results are visible.",
                    eyesVerified = true,
                    evidence = "Search results"
                )
            }
        )

        val outcome = hands.doActions(
            actions = listOf("CLICK:Search"),
            originalInstruction = "Open the app and search"
        )

        assertEquals(HandsResult.DONE, outcome.result)
        assertTrue(outcome.eyesVerified)
        assertEquals("Search results", outcome.evidence)
    }

    @Test
    fun handsExtractsTheNamedAppWhenOpenAppTargetIsOmitted() = runBlocking {
        var receivedTarget = ""
        val hands = Hands(
            HandsExecutor { action ->
                receivedTarget = action.target
                HandsOutcome(HandsResult.NEED_CONFIRMATION, "Waiting for app launch.")
            }
        )

        hands.doActions(
            actions = listOf("OPEN_APP"),
            originalInstruction = "Open TikTok and play the first video"
        )

        assertEquals("TikTok", receivedTarget)
    }

}
