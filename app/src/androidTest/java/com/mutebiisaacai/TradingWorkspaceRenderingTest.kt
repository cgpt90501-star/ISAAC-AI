package com.mutebi.isaacai

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

/** Verifies BOT B rendering, verified-only signals, refreshed market timeframes and DEMO risk telemetry. */
class TradingWorkspaceRenderingTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun botBReferenceScreenRendersItsRequiredPanelsWithoutCandles() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("isaac-approved-trading-screen").assertIsDisplayed()
        listOf(
            "BOT B", "OPTION A", "v2.4 PRO", "FOREX · EUR/USD",
            "◉ RSI", "IRS", "INTELLIGENT SIGNAL", "⌁ MA White", "⌁ MA Yellow",
            "BUY STRENGTH", "SELL STRENGTH", "▥ Market Data Info",
            "EUR/USD", "OPEN LONG", "OPEN SHORT", "LOT"
        ).forEach { label ->
            composeRule.onNodeWithText(label, substring = false).performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithTag("isaac-market-strength").performScrollTo().assertIsDisplayed()
        check(composeRule.onAllNodesWithTag("isaac-candlestick-chart").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun bottomTabsNavigateToTheirOwnContent() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("isaac-tab-MARKETS").performClick()
        composeRule.onNodeWithText("MARKETS · EURUSD", substring = false).assertIsDisplayed()
        listOf("M5 candles", "M15 candles", "H1 candles", "H4 candles").forEach { label ->
            composeRule.onNodeWithText(label, substring = false).performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithTag("isaac-tab-STRATEGY").performClick()
        composeRule.onNodeWithText("APPROVED EURUSD BASELINE", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("H1 EMA50", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("LIVE DEMO RISK & POSITION HEALTH", substring = false).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Free margin", substring = false).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Weekly loss", substring = false).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Consecutive losses", substring = false).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Position monitor", substring = false).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Position capacity", substring = false).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Risk authorization", substring = false).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-tab-HISTORY").performClick()
        composeRule.onNodeWithText("HISTORY · BROKER-VERIFIED RECORDS", substring = false).assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-tab-HOME").performClick()
        composeRule.onNodeWithTag("isaac-approved-trading-screen").assertIsDisplayed()
    }

    @Test
    fun settingsRemainAccessibleAndTradingModesStaySeparate() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("isaac-tab-SETTINGS").performClick()
        composeRule.onNodeWithText("BOT B · CONNECTION & SETTINGS", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Connect Everything", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Start Automatic", substring = false).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("INDEPENDENT AI TRADER").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("AI TRADER · STOPPED", substring = false).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("RULE-BASED AUTOMATION · DEMO").performScrollTo().assertIsDisplayed()
    }
}
