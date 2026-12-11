package com.mutebi.isaacai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TradingFeedValidationTest {
    private fun valid(
        symbol: String = "EURUSD",
        mode: String = "DEMO",
        bid: Double = 1.08000,
        ask: Double = 1.08010,
        timestamp: Long = 100_000L,
        now: Long = 100_000L
    ) = TradingFeedValidation.isFreshDemoSnapshot(
        symbol, mode, bid, ask, timestamp, now
    )

    @Test fun acceptsFreshEurUsdDemoSnapshot() {
        assertTrue(valid(timestamp = 99_999L, now = 100_000L))
    }

    @Test fun rejectsFutureTimestampEvenWithinTenSeconds() {
        assertFalse(valid(timestamp = 100_001L, now = 100_000L))
    }

    @Test fun rejectsSnapshotOlderThanTenSeconds() {
        assertFalse(valid(timestamp = 89_999L, now = 100_000L))
    }

    @Test fun acceptsSnapshotAtMaximumAgeBoundary() {
        assertTrue(valid(timestamp = 90_000L, now = 100_000L))
    }

    @Test fun rejectsNonDemoAccount() {
        assertFalse(valid(mode = "REAL"))
    }

    @Test fun rejectsOtherSymbols() {
        assertFalse(valid(symbol = "XAUUSD"))
    }

    @Test fun rejectsInvalidQuotes() {
        assertFalse(valid(bid = Double.NaN))
        assertFalse(valid(ask = Double.POSITIVE_INFINITY))
        assertFalse(valid(ask = 1.07999))
        assertFalse(valid(bid = 0.0))
    }

    @Test fun rejectsInvalidClockAndAgeConfiguration() {
        assertFalse(valid(timestamp = 0L, now = 100_000L))
        assertFalse(
            TradingFeedValidation.isFreshDemoSnapshot(
                "EURUSD", "DEMO", 1.08, 1.081, 99_999L, 100_000L, 0L
            )
        )
    }
    @Test fun acceptsOnlyConsistentDirectionalSignals() {
        assertTrue(TradingFeedValidation.isValidSignal("BUY SETUP", 100, 0))
        assertTrue(TradingFeedValidation.isValidSignal("SELL SETUP", 0, 100))
        assertTrue(TradingFeedValidation.isValidSignal("NO TRADE", null, null))
    }

    @Test fun rejectsContradictoryOrUnscoredDirectionalSignals() {
        assertFalse(TradingFeedValidation.isValidSignal("BUY SETUP", 0, 100))
        assertFalse(TradingFeedValidation.isValidSignal("SELL SETUP", 70, 70))
        assertFalse(TradingFeedValidation.isValidSignal("BUY SETUP", null, null))
        assertFalse(TradingFeedValidation.isValidSignal("NO TRADE", 0, 0))
        assertFalse(TradingFeedValidation.isValidSignal("UNKNOWN", 50, 0))
        assertFalse(TradingFeedValidation.isValidSignal("BUY SETUP", 101, 0))
    }


    @Test fun bridgeConfigurationRequiresHttpsHostAndStrongToken() {
        val token = "12345678901234567890123456789012"
        assertTrue(TradingFeedValidation.isValidBridgeConfiguration("https://bridge.example.com", token))
        assertTrue(TradingFeedValidation.isValidBridgeConfiguration("https://127.0.0.1:8765/", token))
        assertFalse(TradingFeedValidation.isValidBridgeConfiguration("http://bridge.example.com", token))
        assertFalse(TradingFeedValidation.isValidBridgeConfiguration("https:///missing-host", token))
        assertFalse(TradingFeedValidation.isValidBridgeConfiguration("https://user:pass@bridge.example.com", token))
        assertFalse(TradingFeedValidation.isValidBridgeConfiguration("https://bridge.example.com?token=secret", token))
        assertFalse(TradingFeedValidation.isValidBridgeConfiguration("https://bridge.example.com", "short"))
        assertFalse(TradingFeedValidation.isValidBridgeConfiguration("https://bridge.example.com", "1234567890123456789012345678901 2"))
    }
}
