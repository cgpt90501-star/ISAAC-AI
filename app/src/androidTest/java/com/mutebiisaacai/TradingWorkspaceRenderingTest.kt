package com.mutebi.isaacai

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

/** Rendering checks for the approved compact trading terminal. */
class TradingWorkspaceRenderingTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun approvedDashboardRendersReferenceLayoutAndHonestUnavailableStates() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("isaac-approved-trading-screen").assertIsDisplayed()
        composeRule.onNodeWithText("SMART TRADING ROBOT").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("NOT CONNECTED").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-account-summary").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("ISAAC-AI assistant avatar", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-market-chart").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-trading-signal").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-ai-observation").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Euro / US Dollar").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("MARKET ANALYSIS").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("TRADE LEVELS").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("RISK CONTROL").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("AUTOMATION CONTROL · DEMO").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("PERFORMANCE").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("OPEN POSITIONS").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ACCOUNT PROTECTION").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("MARKET NEWS").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-trading-signal").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-trade-levels").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun bottomNavigationSwitchesEveryDestination() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()

        listOf("MARKETS", "STRATEGY", "HISTORY", "SETTINGS", "HOME").forEach { tab ->
            composeRule.onNodeWithTag("isaac-tab-$tab").performClick()
            composeRule.onNodeWithTag("isaac-tab-$tab").assertIsDisplayed()
        }
        composeRule.onNodeWithTag("isaac-tab-SETTINGS").performClick()
        composeRule.onNodeWithText("CONNECTION & SECURITY").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Order permission").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun chartShowsWaitingStateInsteadOfFabricatedPrices() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("EURUSD CANDLE CHART").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-chart-status", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("WAITING FOR QUOTE").performScrollTo().assertIsDisplayed()
    }
}
