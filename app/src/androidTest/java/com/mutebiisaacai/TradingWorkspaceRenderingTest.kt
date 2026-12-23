package com.mutebi.isaacai

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

/** Verifies the BOT B Option A reference-led trading terminal. */
class TradingWorkspaceRenderingTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun botBReferenceScreenRendersItsRequiredPanels() {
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
            "EUR/USD · LIVE CANDLES", "5 BARS",
            "LIVE DEMO RISK · POSITION HEALTH", "Free margin", "Daily loss", "Equity drawdown", "Position monitor",
            "H1 EMA50", "H1 EMA200", "H4 EMA50", "H4 EMA200", "MACD hist", "ATR14", "H1 support", "H1 resistance",
            "EUR/USD", "OPEN LONG", "OPEN SHORT", "LOT"
        ).forEach { label ->
            composeRule.onNodeWithText(label, substring = false).performScrollTo().assertIsDisplayed()
        }
        listOf("M5", "M15", "H1", "H4").forEach { frame ->
            composeRule.onNodeWithTag("isaac-timeframe-$frame").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun settingsRemainAccessibleAndTradingModesStaySeparate() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("SETTINGS", substring = true).performScrollTo().performClick()
        composeRule.onNodeWithText("BOT B · CONNECTION & SETTINGS", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("INDEPENDENT AI TRADER").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("RULE-BASED AUTOMATION · DEMO").performScrollTo().assertIsDisplayed()
    }
}
