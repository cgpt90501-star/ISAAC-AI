package com.mutebi.isaacai

import android.content.Intent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TradingDisplayInteractionTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun clearTradingDisplaySettings() {
        // The Compose rule launches MainActivity before @Before. Reset its
        // persisted trading state, then recreate the Activity so remember{}
        // reads the clean values rather than stale values from the previous test.
        val activity = composeRule.activity
        activity.stopService(Intent(activity, IsaacTradingMonitorService::class.java))
        activity.getSharedPreferences("isaac_trading_display", 0).edit().clear().commit()
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()
    }

    private fun waitForText(text: String, timeoutMillis: Long = 10_000L) {
        composeRule.waitUntil(timeoutMillis) {
            composeRule.onAllNodesWithText(text, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun mt5LoadsInsideUpperChartWorkspaceWithoutReplacingTradingDesk() {
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { swipeRight(startX = 80f, endX = 330f, durationMillis = 450) }
        composeRule.onNodeWithText("ISAAC-AI  /  TRADING DESK").fetchSemanticsNode()

        // Open the official login in the upper chart area, then load that same
        // WebView into its working presentation without replacing the desk.
        composeRule.onNodeWithText("OPEN OFFICIAL METATRADER 5 WEBSITE").performScrollTo().performClick()
        composeRule.onNodeWithText("01  ·  MT5 EURUSD WORKING SPACE").fetchSemanticsNode()
        composeRule.onNodeWithText("LOAD TERMINAL TO WORKING SPACE").performClick()
        waitForText("MT5 IS IN THE WORKING SPACE")

        // Verify real finger gestures still move the parent desk after the
        // WebView is loaded. A semantics scrollTo alone would not catch a
        // WebView that captures every touch and traps the outer workspace.
        composeRule.onNodeWithTag("trading-workspace-scroll").performTouchInput {
            swipeUp(startY = height * 0.85f, endY = height * 0.25f, durationMillis = 500)
        }
        composeRule.onNodeWithText("02  ·  ISAAC EYES — SCREEN & MARKET OBSERVATION").assertIsDisplayed()

        // The same outer surface must also return to its header with a
        // downward finger gesture, without closing or recreating the terminal.
        composeRule.onNodeWithTag("trading-workspace-scroll").performTouchInput {
            swipeDown(startY = height * 0.25f, endY = height * 0.85f, durationMillis = 500)
        }
        composeRule.onNodeWithText("ISAAC-AI  /  TRADING DESK").assertIsDisplayed()
        composeRule.onNodeWithText("02  ·  ISAAC EYES — SCREEN & MARKET OBSERVATION").performScrollTo().fetchSemanticsNode()

        // Starting Eyes with the terminal open must start terminal observation
        // without requiring a separate MT5 bridge configuration.
        composeRule.onNodeWithTag("trading-start-stop").performScrollTo().performClick()
        waitForText("SCREEN OBSERVATION ONLY · NO MARKET FEED")
        composeRule.onNodeWithTag("trading-start-stop").performScrollTo().performClick()

        // Back changes the presentation only; the terminal stays open in the
        // same chart area and the setup controls become available again.
        composeRule.runOnIdle {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        waitForText("LOAD TERMINAL TO WORKING SPACE")
        composeRule.onNodeWithTag("trading-back").performScrollTo().performClick()
    }

    @Test
    fun swipeStartStopSettingsAndBackControlsWork() {
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { swipeRight(startX = 80f, endX = 330f, durationMillis = 450) }
        composeRule.onNodeWithText("ISAAC-AI  /  TRADING DESK").fetchSemanticsNode()

        composeRule.onNodeWithTag("trading-bridge-settings").performScrollTo().performClick()
        composeRule.onNodeWithText("TRADING DISPLAY SETTINGS").fetchSemanticsNode()
        waitForText("CANCEL")
        composeRule.onNodeWithText("CANCEL", useUnmergedTree = true).performScrollTo().performClick()

        // Start without a bridge must open settings, not pretend to monitor.
        composeRule.onNodeWithTag("trading-start-stop").performScrollTo().performClick()
        waitForText("CANCEL")
        composeRule.onNodeWithText("CANCEL", useUnmergedTree = true).performScrollTo().performClick()

        // Configure a test endpoint and token, then verify Start and Stop.
        composeRule.onNodeWithTag("trading-bridge-settings").performScrollTo().performClick()
        composeRule.onNodeWithTag("trading-test-connection").assertIsNotEnabled()
        composeRule.onNodeWithTag("trading-bridge-url").performTextInput("https://127.0.0.1:8765")
        composeRule.onNodeWithTag("trading-bridge-token").performTextInput("12345678901234567890123456789012")
        composeRule.onNodeWithTag("trading-test-connection").assertIsEnabled()
        composeRule.onNodeWithTag("trading-bridge-save").assertIsEnabled()
        composeRule.onNodeWithText("SAVE").performScrollTo().performClick()
        composeRule.onNodeWithText("START").performScrollTo().performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("STOP", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("trading-start-stop").performScrollTo().performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("START", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("BACK").performScrollTo().performClick()
    }
}
