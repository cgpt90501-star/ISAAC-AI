package com.mutebi.isaacai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
