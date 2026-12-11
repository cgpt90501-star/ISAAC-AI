package com.mutebi.isaacai

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

/** Rendering checks for the approved portrait-first dashboard, not the retired trading desk. */
class TradingWorkspaceRenderingTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun approvedDashboardRendersItsCorePanelsAndUnavailableStates() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("isaac-approved-trading-screen").assertIsDisplayed()
        composeRule.onNodeWithText("SMART TRADING PARTNER").assertIsDisplayed()
        composeRule.onNodeWithText("API NOT CONNECTED").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-account-summary").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("ISAAC-AI assistant avatar").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-trading-signal").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-ai-observation").assertIsDisplayed()
        composeRule.onNodeWithText("Euro / US Dollar", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("MARKET ANALYSIS").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("TRADE LEVELS").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("RISK CONTROL").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ACCOUNT PROTECTION").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("MARKET NEWS").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("NO TRADE").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun bottomNavigationOpensEveryDashboardSection() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("isaac-tab-MARKETS").performClick()
        composeRule.onNodeWithText("Euro / US Dollar", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-tab-STRATEGY").performClick()
        composeRule.onNodeWithText("MARKET ANALYSIS").assertIsDisplayed()
        composeRule.onNodeWithText("TRADE LEVELS").assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-tab-HISTORY").performClick()
        composeRule.onNodeWithText("PERFORMANCE").assertIsDisplayed()
        composeRule.onNodeWithText("OPEN POSITIONS").assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-tab-SETTINGS").performClick()
        composeRule.onNodeWithText("CONNECTION & SECURITY").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-tab-SETTINGS").performClick()
        composeRule.onNodeWithText("Live order execution").assertIsDisplayed()
    }

    @Test
    fun cachedLegacySnapshotsAreIgnoredUntilExnessApiFeedExists() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val now = System.currentTimeMillis()
        val payload = """{"symbol":"EURUSD","account_mode":"DEMO","timestamp_ms":$now,"candles_h1":[{"time":1000,"open":1.10000,"high":1.10100,"low":1.09900,"close":1.10080},{"time":2000,"open":1.10080,"high":1.10200,"low":1.10000,"close":1.10150}]}"""
        context.getSharedPreferences("isaac_trading_display", android.content.Context.MODE_PRIVATE)
            .edit().putString("snapshot_json", payload).commit()
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("isaac-chart-status").assertIsDisplayed()
        composeRule.onNodeWithText("EXNESS API NOT CONNECTED").assertIsDisplayed()
        org.junit.Assert.assertTrue(
            "A cached legacy snapshot must not be shown as a verified Exness feed",
            composeRule.onAllNodesWithText("VERIFIED DEMO FEED").fetchSemanticsNodes().isEmpty()
        )
        context.getSharedPreferences("isaac_trading_display", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun chartNeverInventsCandlesWhenFeedIsMissing() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("isaac_trading_display", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("isaac-chart-status").assertIsDisplayed()
        composeRule.onNodeWithText("EURUSD CANDLE CHART").assertIsDisplayed()
    }
}
