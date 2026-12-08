package com.mutebi.isaacai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskActionPolicyTest {

    @Test
    fun namedTikTokDestinationCannotBeReplacedByGoogleSearch() {
        assertFalse(
            TaskActionPolicy.isCompatibleWithGoal(
                "Open TikTok and search for cat videos",
                "SEARCH_WEB",
                "cat videos"
            )
        )
    }

    @Test
    fun plannerMustOpenTheAppNamedByTheUser() {
        assertFalse(
            TaskActionPolicy.isCompatibleWithGoal(
                "Open TikTok and play the first video",
                "OPEN_APP",
                "Chrome"
            )
        )
        assertTrue(
            TaskActionPolicy.isCompatibleWithGoal(
                "Open TikTok and play the first video",
                "OPEN_APP",
                "TikTok"
            )
        )
    }

    @Test
    fun exactQuotedSearchPhraseMustBePreserved() {
        assertTrue(
            TaskActionPolicy.isCompatibleWithGoal(
                """Search the web for "best Android automation tools" """.trim(),
                "SEARCH_WEB",
                "best Android automation tools"
            )
        )
        assertFalse(
            TaskActionPolicy.isCompatibleWithGoal(
                """Search the web for "best Android automation tools" """.trim(),
                "SEARCH_WEB",
                "Android automation apps"
            )
        )
    }

    @Test
    fun inAppSearchPhraseIsExtractedWithoutTheDestination() {
        assertTrue(
            TaskActionPolicy.isCompatibleWithGoal(
                "Open YouTube and search for beginner guitar lessons",
                "TYPE_TEXT",
                "beginner guitar lessons"
            )
        )
    }

    @Test
    fun explicitGoogleSearchIsAllowed() {
        assertTrue(
            TaskActionPolicy.isCompatibleWithGoal(
                "Search Google for weather tomorrow",
                "SEARCH_WEB",
                "weather tomorrow"
            )
        )
    }
    @Test
    fun webSearchAboutTikTokIsNotMistakenForAnInAppDestination() {
        assertTrue(
            TaskActionPolicy.isCompatibleWithGoal(
                "Search the web for TikTok trends",
                "SEARCH_WEB",
                "TikTok trends"
            )
        )
    }

    @Test
    fun searchForPhraseOnTikTokMustStayInsideTikTok() {
        assertFalse(
            TaskActionPolicy.isCompatibleWithGoal(
                "Search for cat videos on TikTok",
                "SEARCH_WEB",
                "cat videos"
            )
        )
        assertTrue(
            TaskActionPolicy.isCompatibleWithGoal(
                "Search for cat videos on TikTok",
                "TYPE_TEXT",
                "cat videos"
            )
        )
    }

    @Test
    fun unquotedWebSearchPhraseMustRemainExact() {
        assertTrue(
            TaskActionPolicy.isCompatibleWithGoal(
                "Search the web for TikTok trends",
                "SEARCH_WEB",
                "TikTok trends"
            )
        )
        assertFalse(
            TaskActionPolicy.isCompatibleWithGoal(
                "Search the web for TikTok trends",
                "SEARCH_WEB",
                "viral dance videos"
            )
        )
    }

    @Test
    fun videoTaskCannotDriftIntoSearchOrUnrequestedTyping() {
        val goal = "Open TikTok and play the first video"
        assertFalse(TaskActionPolicy.isCompatibleWithGoal(goal, "CLICK", "Search"))
        assertFalse(TaskActionPolicy.isCompatibleWithGoal(goal, "TYPE_TEXT", "viral videos"))
        assertTrue(TaskActionPolicy.isCompatibleWithGoal(goal, "CLICK", "For You"))
    }

    @Test
    fun unrequestedFollowAndLikeActionsAreRejected() {
        val goal = "Open TikTok and play the first video"
        assertFalse(TaskActionPolicy.isCompatibleWithGoal(goal, "CLICK", "Follow"))
        assertFalse(TaskActionPolicy.isCompatibleWithGoal(goal, "CLICK", "Like"))
    }

    @Test
    fun findAndLookForPhrasingCanUseTheNamedAppSearch() {
        assertTrue(
            TaskActionPolicy.isCompatibleWithGoal(
                "Open TikTok and look for cat videos",
                "CLICK",
                "Search"
            )
        )
        assertTrue(
            TaskActionPolicy.isCompatibleWithGoal(
                "Open TikTok and look for cat videos",
                "TYPE_TEXT",
                "cat videos"
            )
        )
    }

}
