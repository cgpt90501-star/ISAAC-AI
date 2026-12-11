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
        composeRule.onNodeWithText("SMART TRADING ROBOT").assertIsDisplayed()
        composeRule.onNodeWithText("NOT CONNECTED").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-account-summary").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("ISAAC-AI assistant avatar").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-market-chart").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-trading-signal").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-ai-observation").assertIsDisplayed()
        composeRule.onNodeWithText("Euro / US Dollar").assertIsDisplayed()
        composeRule.onNodeWithText("MARKET ANALYSIS").assertIsDisplayed()
        composeRule.onNodeWithText("TRADE LEVELS").assertIsDisplayed()
        composeRule.onNodeWithText("RISK CONTROL").assertIsDisplayed()
        composeRule.onNodeWithText("ROBOT CONTROL").assertIsDisplayed()
        composeRule.onNodeWithText("PERFORMANCE").assertIsDisplayed()
        composeRule.onNodeWithText("OPEN POSITIONS").assertIsDisplayed()
        composeRule.onNodeWithText("ACCOUNT PROTECTION").assertIsDisplayed()
        composeRule.onNodeWithText("MARKET NEWS").assertIsDisplayed()
        composeRule.onNodeWithText("NO TRADE").assertIsDisplayed()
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
        composeRule.onNodeWithText("CONNECTION & SECURITY").assertIsDisplayed()
        composeRule.onNodeWithText("Order permission").assertIsDisplayed()
    }

    @Test
    fun chartShowsWaitingStateInsteadOfFabricatedPrices() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("EURUSD CANDLE CHART").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-chart-status").assertIsDisplayed()
        composeRule.onNodeWithText("WAITING FOR QUOTE").assertIsDisplayed()
    }
}
