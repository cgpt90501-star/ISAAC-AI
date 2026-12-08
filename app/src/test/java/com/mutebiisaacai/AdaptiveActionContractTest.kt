package com.mutebi.isaacai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdaptiveActionContractTest {

    @Test
    fun readScreenDoesNotReceiveTheOriginalTaskAsAnActionTarget() {
        assertEquals(
            "READ_SCREEN",
            AdaptiveActionContract.executorCommand(
                actionName = "READ_SCREEN",
                target = "open YouTube, search BMW and play the first video"
            )
        )
    }

    @Test
    fun normalActionsKeepTheirExplicitTarget() {
        assertEquals(
            "CLICK:Search YouTube",
            AdaptiveActionContract.executorCommand("CLICK", "Search YouTube")
        )
    }

    @Test
    fun fullInstructionTargetResolvesToTheLongestInstalledAppName() {
        assertEquals(
            "TikTok Lite",
            AdaptiveActionContract.resolveInstalledAppLabel(
                "tiktok lite and search BMW play the first video",
                listOf("TikTok", "TikTok Lite", "Chrome")
            )
        )
    }

    @Test
    fun exactInstalledAppNameIsPreserved() {
        assertEquals(
            "YouTube",
            AdaptiveActionContract.resolveInstalledAppLabel(
                "youtube",
                listOf("YouTube", "YouTube Music")
            )
        )
    }

    @Test
    fun unknownAppDoesNotInventAnInstalledMatch() {
        assertNull(
            AdaptiveActionContract.resolveInstalledAppLabel(
                "app that is not installed",
                listOf("Chrome", "YouTube")
            )
        )
    }
}
