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
}
