package com.mutebi.isaacai

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MessageReaderInteractionTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun resetLauncherForMessageReaderTest() {
        val activity = composeRule.activity
        activity.getSharedPreferences("isaac_workspace_preferences", 0).edit()
            .putBoolean("iphone_launcher_active", false)
            .commit()
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()
    }

    @Test
    fun messageReaderWorkspaceOpensAndShowsVoiceControls() {
        composeRule.waitForIdle()
        composeRule.onNodeWithText("⋮").performClick()
        composeRule.onNodeWithText("Message Reader").performClick()
        composeRule.onNodeWithText("COMMUNICATION INTELLIGENCE").assertExists()
        composeRule.onNodeWithText("Hands-Free Mode").assertExists()
        composeRule.onNodeWithText("NOTIFICATION ACCESS", substring = true).assertExists()
    }

    @Test
    fun explicitCheckupWritesPrivateReportWithoutTouchingTradingPreferences() {
        val activity = composeRule.activity
        val tradingPrefs = activity.getSharedPreferences("isaac_trading_display", 0)
        tradingPrefs.edit().putString("message_reader_checkup_test_marker", "unchanged").commit()

        val result = IsaacMessageReaderDiagnostics.run(activity)

        assertTrue(result.report.contains("ISAAC-AI QUICK CHECKUP"))
        assertTrue(result.report.contains("Trading Display settings and trading behaviour were not inspected or changed."))
        assertTrue(result.report.contains("GitHub sync: not configured"))
        val log = File(activity.filesDir, result.logFileName)
        assertTrue(log.exists())
        assertTrue(log.readText().contains("APP_CHECKUP_REPORT"))
        assertTrue(log.readText().contains("Notification access"))
        assertEquals("unchanged", tradingPrefs.getString("message_reader_checkup_test_marker", null))
    }
}
