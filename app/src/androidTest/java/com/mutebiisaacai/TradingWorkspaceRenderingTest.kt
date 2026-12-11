package com.mutebi.isaacai

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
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
        composeRule.onNodeWithTag("mt5-candle-chart").assertIsDisplayed()
        // Exercise the real phone swipe on the workspace's vertical scroller.
        composeRule.onNodeWithTag("trading-workspace-scroll").performTouchInput { swipeUp() }
        composeRule.onNodeWithTag("trading-workspace-scroll").performTouchInput { swipeUp() }
        composeRule.onNodeWithText("SIGNAL & RISK PANEL", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("trading-workspace-scroll").performTouchInput { swipeUp() }
        composeRule.onNodeWithTag("trading-open-mt5").assertIsDisplayed()
    }
}
