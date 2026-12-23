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
            "BOT B", "OPTION A", "v2.4 PRO", "FOREX · GOLD · XAUUSD",
            "◉ RSI", "IRS", "INTELLIGENT SIGNAL", "⌁ MA White", "⌁ MA Yellow",
            "BUY STRENGTH", "SELL STRENGTH", "▥ Market Data Info",
            "EUR/USD · LIVE CANDLES", "5 BARS",
            "LIVE DEMO RISK · POSITION HEALTH", "Free margin", "Daily loss", "Equity drawdown", "Position monitor",
            "MACD hist", "ATR14",
            "EUR/USD", "OPEN LONG", "OPEN SHORT", "LOT"
        ).forEach { label ->
            composeRule.onNodeWithText(label, substring = false).performScrollTo().assertIsDisplayed()
        }
        listOf("M5", "M15", "H1", "H4").forEach { frame ->
            composeRule.onNodeWithTag("isaac-timeframe-$frame").performScrollTo().assertIsDisplayed()
        }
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
        composeRule.onNodeWithText("MARKETS · XAUUSD", substring = false).assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-tab-STRATEGY").performClick()
        composeRule.onNodeWithText("APPROVED GOLD BASELINE", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("H1 EMA50", substring = false).assertIsDisplayed()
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
        composeRule.onNodeWithText("RULE-BASED AUTOMATION · DEMO").performScrollTo().assertIsDisplayed()
    }
}
