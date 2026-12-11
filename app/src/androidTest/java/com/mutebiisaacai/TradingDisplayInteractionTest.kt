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
import androidx.compose.ui.test.performTextInput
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
    fun monitorRequiresSavedCredentialsAndEmergencyLockStopsIt() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        // Isolate this test from any credentials left by a previous emulator run.
        runCatching { IsaacTradingConnectionVault.clear(context) }
        renderDashboard()

        composeRule.onNodeWithTag("isaac-monitor-start").assertIsNotEnabled()
        composeRule.onNodeWithTag("isaac-monitor-pause").assertIsNotEnabled()

        // Unlocking controls alone must never bypass the credential requirement.
        composeRule.onNodeWithTag("isaac-emergency-lock").performScrollTo().performClick()
        composeRule.onNodeWithTag("isaac-monitor-start").assertIsNotEnabled()

        // A syntactically valid DEMO bridge config is required before START is enabled.
        composeRule.onNodeWithTag("isaac-tab-SETTINGS").performClick()
        composeRule.onNodeWithTag("isaac-bridge-url").performScrollTo().performTextInput("https://example.com")
        composeRule.onNodeWithTag("isaac-bridge-token").performScrollTo()
            .performTextInput("test-read-only-demo-token-0123456789")
        composeRule.onNodeWithTag("isaac-bridge-save").performScrollTo().performClick()
        composeRule.onNodeWithText("Encrypted DEMO connection details saved on this device.").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-tab-HOME").performClick()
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

        // Do not leave test credentials on the emulator.
        composeRule.onNodeWithTag("isaac-bridge-clear").performScrollTo().performClick()
        runCatching { IsaacTradingConnectionVault.clear(context) }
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
