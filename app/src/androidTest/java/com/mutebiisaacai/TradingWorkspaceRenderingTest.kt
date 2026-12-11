package com.mutebi.isaacai

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Render the trading desk in a clean Compose host. MainActivity owns its
 * content in onCreate, so replacing that content from an AndroidComposeRule
 * is invalid and was causing a false-negative instrumentation failure.
 */
class TradingWorkspaceRenderingTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun clearTradingDisplayPreferences() {
        composeRule.activity.getSharedPreferences("isaac_trading_display", 0).edit()
            .clear().commit()
    }

    @Test
    fun tradingWorkspaceShowsReadOnlyPanelsWhenNoBridgeIsConfigured() {
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacTradingWorkspace(onBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("ISAAC-AI  /  TRADING DESK").assertIsDisplayed()
        composeRule.onNodeWithText("EURUSD ONLY  ·  DEMO MODE").assertIsDisplayed()
        composeRule.onNodeWithTag("mt5-candle-chart").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("SIGNAL & RISK PANEL", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("trading-signal-reason").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Current capability: observe the terminal and analyse verified demo-feed data.", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("trading-open-mt5").performScrollTo().assertIsDisplayed()
    }
}
