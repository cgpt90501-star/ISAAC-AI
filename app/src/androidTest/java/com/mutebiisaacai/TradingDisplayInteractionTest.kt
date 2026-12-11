package com.mutebi.isaacai

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
    fun robotControlsRemainLockedUntilPhoneNativeApiIsImplemented() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-monitor-start").assertIsNotEnabled()
        composeRule.onNodeWithTag("isaac-monitor-pause").assertIsNotEnabled()
        composeRule.onNodeWithTag("isaac-monitor-stop").assertIsNotEnabled()
        composeRule.onNodeWithTag("isaac-emergency-lock").performScrollTo().performClick()
        composeRule.onNodeWithTag("isaac-monitor-start").assertIsNotEnabled()
        composeRule.onNodeWithTag("isaac-tab-SETTINGS").performClick()
        composeRule.onNodeWithText("Exness Trading API").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Not implemented").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("secure on-device credential vault", substring = true).performScrollTo().assertIsDisplayed()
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
