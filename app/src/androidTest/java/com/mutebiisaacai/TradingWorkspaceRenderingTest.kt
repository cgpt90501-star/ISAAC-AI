package com.mutebi.isaacai

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.setContent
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
        composeRule.onNodeWithText("SIGNAL & RISK PANEL", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("NO VERIFIED SIGNAL", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("No orders can be placed from this screen.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("OPEN MT5 LOGIN IN THE WORKING SPACE").assertIsDisplayed()
    }
}
