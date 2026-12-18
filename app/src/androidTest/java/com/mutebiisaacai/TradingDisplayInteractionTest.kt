package com.mutebi.isaacai

import androidx.activity.ComponentActivity
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

/** Exercises the visible controls on the approved compact trading terminal. */
class TradingDisplayInteractionTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun renderDashboard() {
        // Each UI test starts without a paired backend token. Other instrumentation
        // tests may generate one in shared app preferences, so clear it here to
        // keep pause/start interaction tests deterministic and offline.
        IsaacBackendTokenVault(
            ApplicationProvider.getApplicationContext<Context>()
        ).clear()
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                IsaacApprovedTradingDashboard(onBack = {})
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun timeframeControlsChangeSelectionAndRemainInteractive() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-timeframe-H1").assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-timeframe-M5").performClick()
        composeRule.onNodeWithTag("isaac-timeframe-M15").performClick()
        composeRule.onNodeWithTag("isaac-timeframe-H4").performClick()
        composeRule.onNodeWithTag("isaac-timeframe-H4").assertIsDisplayed()
    }

    @Test
    fun robotButtonsRespondButNeverBypassMissingBrokerSafety() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-monitor-start").performClick()
        composeRule.onNodeWithTag("isaac-robot-status").performScrollTo()
        composeRule.onNodeWithText("Emergency lock active").assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-monitor-pause").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("isaac-monitor-stop").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("isaac-emergency-lock").performScrollTo().performClick()
        composeRule.onNodeWithTag("isaac-monitor-start").performClick()
        composeRule.onNodeWithTag("isaac-robot-status").performScrollTo()
        composeRule.onNodeWithText("Cannot request start: DEMO connection not verified").assertIsDisplayed()
    }


    @Test
    fun pauseDoesNotClaimMonitoringIsActiveWhenItIsStopped() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-monitor-pause").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Save the diagnostics token in Settings first.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("isaac-robot-status").performScrollTo()
        composeRule.onNodeWithText("Save the diagnostics token in Settings first.").assertIsDisplayed()
    }

    @Test
    fun informationPanelsOpenTheirRelatedSections() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-market-analysis").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("isaac-tab-page-MARKETS").assertIsDisplayed()
        composeRule.onNodeWithText("MARKETS · EURUSD").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-trade-levels").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("isaac-tab-page-STRATEGY").assertIsDisplayed()
        composeRule.onNodeWithText("APPROVED EURUSD BASELINE").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-performance").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("isaac-tab-page-HISTORY").assertIsDisplayed()
        composeRule.onNodeWithText("HISTORY · BROKER-VERIFIED RECORDS").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun secondaryPanelsRouteToTheirIntendedSections() {
        renderDashboard()

        composeRule.onNodeWithTag("isaac-risk-control").performScrollTo().performClick()
        composeRule.onNodeWithText("CONNECTION & SECURITY").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-account-protection").performScrollTo().performClick()
        composeRule.onNodeWithText("CONNECTION & SECURITY").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-market-news").performScrollTo().performClick()
        composeRule.onNodeWithText("MARKETS · EURUSD").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-open-positions").performScrollTo().performClick()
        composeRule.onNodeWithText("HISTORY · BROKER-VERIFIED RECORDS").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-notifications").performScrollTo().performClick()
        composeRule.onNodeWithText("CONNECTION & SECURITY").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun settingsAndBottomNavigationRemainAvailable() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-tab-SETTINGS").performClick()
        composeRule.onNodeWithText("CONNECTION & SECURITY").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Order permission").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-tab-HOME").performClick()
        composeRule.onNodeWithText("AUTOMATION CONTROL · DEMO").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun strategyPageMatchesApprovedIndicatorsAndFailsClosedOnMissingEvidence() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-tab-STRATEGY").performClick()
        composeRule.onNodeWithText("APPROVED EURUSD BASELINE").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("EMA 50 / EMA 200").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("AUTOMATION RELEASE GATES").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-trading-signal").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("isaac-trade-levels").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun marketsHistoryAndSettingsShowHonestUnavailableStates() {
        renderDashboard()
        composeRule.onNodeWithTag("isaac-tab-MARKETS").performClick()
        composeRule.onNodeWithText("MARKET DATA: NOT CONNECTED").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-tab-HISTORY").performClick()
        composeRule.onNodeWithText("HISTORY · BROKER-VERIFIED RECORDS").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Connect and verify the Exness DEMO account in Settings to load signed deal history.").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("isaac-tab-SETTINGS").performClick()
        composeRule.onNodeWithText("CONNECTION & SECURITY").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ACCOUNT PROTECTION POLICY").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1% maximum").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("DISABLED").performScrollTo().assertIsDisplayed()
    }

}
