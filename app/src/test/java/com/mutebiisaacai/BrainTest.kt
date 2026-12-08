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
        val decision = Brain().think(BrainRequest("please pay this bill"))
        assertEquals(BrainIntent.PAYMENT, decision.intent)
        assertTrue(decision.requiresConfirmation)
    }

    @Test
    fun unrecognisedInstructionIsNotPretendedToBeUnderstood() = runBlocking {
        val decision = Brain().think(BrainRequest("qwerty zzz"))
        assertEquals(BrainIntent.UNKNOWN, decision.intent)
        assertFalse(decision.understood)
    }
}
