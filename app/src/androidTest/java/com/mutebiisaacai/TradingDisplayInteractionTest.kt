package com.mutebi.isaacai

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

/** Exercises the controls that actually exist on the approved dashboard. */
class TradingDisplayInteractionTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun renderDashboard() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun timeframeControlsChangeSelectionAndRemainInteractive() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-timeframe-H1").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-timeframe-M5").performClick()
        composeRule.onNodeWithTag("isaac-timeframe-M15").performClick()
        composeRule.onNodeWithTag("isaac-timeframe-H4").performClick()
        composeRule.onNodeWithTag("isaac-timeframe-H4").assertIsDisplayed()
    }

    @Test
    fun monitorStartPauseStopAndEmergencyLockRespectSafetyState() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-monitor-start").assertIsNotEnabled()
        composeRule.onNodeWithTag("isaac-monitor-pause").assertIsNotEnabled()

        composeRule.onNodeWithTag("isaac-emergency-lock").performScrollTo().performClick()
        composeRule.onNodeWithTag("isaac-monitor-start").assertIsEnabled()
        composeRule.onNodeWithTag("isaac-monitor-start").performScrollTo().performClick()
        composeRule.onNodeWithText("MONITORING REQUESTED · EXECUTION DISABLED").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-monitor-pause").performScrollTo().performClick()
        composeRule.onNodeWithText("MONITOR PAUSED").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-monitor-stop").performScrollTo().performClick()
        composeRule.onNodeWithText("ROBOT STOPPED").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-emergency-lock").performScrollTo().performClick()
        composeRule.onNodeWithTag("isaac-monitor-start").assertIsNotEnabled()
        composeRule.onNodeWithTag("isaac-tab-SETTINGS").performClick()
        composeRule.onNodeWithText("Live order execution").assertIsDisplayed()
    }

    @Test
    fun settingsAndBottomNavigationRemainAvailable() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-tab-SETTINGS").performClick()
        composeRule.onNodeWithText("CONNECTION & SECURITY").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-tab-HOME").performClick()
        composeRule.onNodeWithText("ROBOT CONTROL").performScrollTo().assertIsDisplayed()
    }
}
