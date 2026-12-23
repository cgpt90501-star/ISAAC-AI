package com.mutebi.isaacai

import androidx.activity.ComponentActivity
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

/** Exercises the visible BOT B reference terminal and its settings entry. */
class TradingDisplayInteractionTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun renderDashboard() {
        IsaacBackendTokenVault(
            ApplicationProvider.getApplicationContext<Context>()
        ).clear()
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun referenceTerminalShowsManualDemoControlsAndPassiveMarketPanel() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-approved-trading-screen").assertIsDisplayed()
        composeRule.onNodeWithText("▲ LONG", substring = false).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("▼ SHORT", substring = false).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Market Data Info", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("DISPLAY ONLY", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("OPEN LONG").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("OPEN SHORT").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun settingsAreAvailableWithoutReplacingTheReferenceTerminal() {
        renderDashboard()
        composeRule.onNodeWithText("SETTINGS", substring = true).performScrollTo().performClick()
        composeRule.onNodeWithText("BOT B · CONNECTION & SETTINGS", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("CONNECTION & SECURITY").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("INDEPENDENT AI TRADER").performScrollTo().assertIsDisplayed()
    }
}
