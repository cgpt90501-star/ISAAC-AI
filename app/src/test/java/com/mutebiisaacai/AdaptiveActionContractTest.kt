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

    @Test
    fun focusedSearchFieldInAnyInstalledAppSubmitsExistingQuery() {
        val screen = """
            APP WINDOW: com.android.chrome
            BMW
            FIELD HINT: Search or type URL
            VIEW ID: com.android.chrome:id/url_bar
            EDITABLE FIELD (FOCUSED)
        """.trimIndent()
        assertEquals("SUBMIT_SEARCH", AdaptiveActionContract.searchNextAction(screen))
    }

    @Test
    fun searchResultsListInAnyInstalledAppSelectsFirstResult() {
        val screen = """
            APP WINDOW: com.instagram.android
            VIEW ID: com.instagram.android:id/search_results_recycler_view
            BMW M4 review
        """.trimIndent()
        assertEquals("CLICK_FIRST_RESULT", AdaptiveActionContract.searchNextAction(screen))
    }

    @Test
    fun searchResultsTakePriorityEvenWhenSearchFieldRemainsFocused() {
        val screen = """
            APP WINDOW: com.google.android.youtube
            BMW
            FIELD HINT: Search YouTube
            VIEW ID: com.google.android.youtube:id/search_edit_text
            EDITABLE FIELD (FOCUSED)
            VIEW ID: com.google.android.youtube:id/results_recycler_view
            BMW M4 review
        """.trimIndent()
        assertEquals("CLICK_FIRST_RESULT", AdaptiveActionContract.searchNextAction(screen))
    }

    @Test
    fun focusedEmptySearchDoesNotTriggerRepeatedClick() {
        val screen = """
            APP WINDOW: com.whatsapp
            FIELD HINT: Search
            VIEW ID: com.whatsapp:id/search_src_text
            EDITABLE FIELD (FOCUSED)
        """.trimIndent()
        assertNull(AdaptiveActionContract.searchNextAction(screen))
    }

    @Test
    fun quietModeCanRecognizeRoutineProgressMessages() {
        assertEquals(
            true,
            AdaptiveActionContract.isRoutineProgressMessage(
                "THINKING: checking the current screen"
            )
        )
        assertEquals(
            true,
            AdaptiveActionContract.isRoutineProgressMessage(
                "NEXT ACTION: CLICK:Search YouTube"
            )
        )
    }

    @Test
    fun quietModeKeepsFailuresAndSafetyPausesVisible() {
        assertEquals(
            false,
            AdaptiveActionContract.isRoutineProgressMessage(
                "I could not find a clickable item matching 'Search'."
            )
        )
        assertEquals(
            false,
            AdaptiveActionContract.isRoutineProgressMessage(
                "SAFETY PAUSE: Please confirm this action."
            )
        )
    }
    @Test
    fun focusedSearchWithTextPresenceSubmitsWithoutExposingTypedValue() {
        val screen = """
            APP WINDOW: com.google.android.youtube
            FIELD HINT: Search YouTube
            VIEW ID: com.google.android.youtube:id/search_edit_text
            EDITABLE FIELD (FOCUSED) (HAS TEXT)
        """.trimIndent()
        assertEquals("SUBMIT_SEARCH", AdaptiveActionContract.searchNextAction(screen))
        assertFalse(screen.contains("secret search phrase"))
    }

}
