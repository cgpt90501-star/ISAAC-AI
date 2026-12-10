package com.mutebi.isaacai

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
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
        composeRule.activity.getSharedPreferences("isaac_trading_display", 0).edit().clear().commit()
    }

    @Test
    fun embeddedMt5TerminalAndAutomaticEyesPanelAreAvailableWithoutBridge() {
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { swipeRight(startX = 5f, endX = 400f, durationMillis = 450) }
        composeRule.onNodeWithText("ISAAC-AI  /  TRADING DESK").fetchSemanticsNode()

        // The phone-only WebTerminal route must be available without a VPS bridge.
        composeRule.onNodeWithText("OPEN MT5 SETUP IN THIS WORKSPACE").fetchSemanticsNode()
        composeRule.onNodeWithText("OPEN MT5 WEBTERMINAL IN THIS WORKSPACE").performClick()
        composeRule.onNodeWithText("METATRADER 5 · OFFICIAL WEBTERMINAL").fetchSemanticsNode()
        composeRule.onNodeWithText("ISAAC EYES · AUTOMATIC SCREEN READING").fetchSemanticsNode()
        composeRule.onNodeWithText("LOAD TERMINAL TO WORKING SPACE").fetchSemanticsNode()
        // Loading changes only the presentation; Android Back returns to setup on the same WebView.
        composeRule.onNodeWithText("LOAD TERMINAL TO WORKING SPACE").performClick()
        composeRule.onNodeWithText("ISAAC EYES · AUTOMATIC SCREEN READING").assertDoesNotExist()
        composeRule.runOnIdle {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.onNodeWithText("ISAAC EYES · AUTOMATIC SCREEN READING").fetchSemanticsNode()
        composeRule.onNodeWithText("BACK TO DESK").performClick()
        composeRule.onNodeWithText("OPEN MT5 WEBTERMINAL IN THIS WORKSPACE").fetchSemanticsNode()
    }

    @Test
    fun swipeStartStopSettingsAndBackControlsWork() {
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { swipeRight(startX = 5f, endX = 400f, durationMillis = 450) }
        composeRule.onNodeWithText("ISAAC-AI  /  TRADING DESK").fetchSemanticsNode()

        composeRule.onNodeWithText("SETTINGS").performClick()
        composeRule.onNodeWithText("TRADING DISPLAY SETTINGS").fetchSemanticsNode()
        composeRule.onNodeWithText("CANCEL").performClick()

        // Start without a bridge must open settings, not pretend to monitor.
        composeRule.onNodeWithText("START OBSERVING", substring = true).performClick()
        composeRule.onNodeWithText("CANCEL").performClick()

        // Configure a test endpoint and token, then verify Start and Stop.
        composeRule.onNodeWithText("SETTINGS").performClick()
        composeRule.onNodeWithTag("trading-bridge-url").performTextInput("https://127.0.0.1:8765")
        composeRule.onNodeWithTag("trading-bridge-token").performTextInput("12345678901234567890123456789012")
        composeRule.onNodeWithText("SAVE").performClick()
        composeRule.onNodeWithText("START OBSERVING", substring = true).performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("STOP OBSERVING", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("STOP OBSERVING", substring = true).performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("START OBSERVING", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("BACK").performClick()
    }
}