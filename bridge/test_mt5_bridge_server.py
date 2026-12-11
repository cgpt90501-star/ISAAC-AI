import unittest
from mt5_bridge_server import validate_snapshot


class SnapshotValidationTests(unittest.TestCase):
    def sample(self):
        return {
            "symbol": "EURUSD", "account_mode": "DEMO",
            "timestamp_ms": 1_000_000, "bid": 1.08500, "ask": 1.08510,
            "candles": [], "observations": ["fresh"],
        }

    def test_accepts_fresh_eurusd_demo_snapshot_and_fails_closed_without_context(self):
        result = validate_snapshot(self.sample(), now_ms=1_000_500)
        self.assertEqual(result["symbol"], "EURUSD")
        self.assertEqual(result["account_mode"], "DEMO")
        self.assertEqual(result["signal"]["label"], "NO TRADE")
        self.assertIn("Strategy context is not yet published", result["signal"]["reason"])

    def test_builds_market_observation_lines_from_indicator_snapshot(self):
        data = self.sample()
        data["indicators"] = {
            "ema50_h1": 1.086, "ema200_h1": 1.084,
            "ema50_h4": 1.087, "ema200_h4": 1.083,
            "rsi14_m15": 56.0, "adx14_h1": 28.0, "atr14_h1": 0.0015,
        }
        result = validate_snapshot(data, now_ms=1_000_500)
        joined = " ".join(result["observations"])
        self.assertIn("H1 EMA50/EMA200: bullish alignment", joined)
        self.assertIn("H4 EMA50/EMA200: bullish alignment", joined)
        self.assertIn("M15 RSI14: 56.0", joined)
        self.assertIn("H1 ADX14: 28.0", joined)

    def test_m5_candles_are_validated_and_preserved(self):
        data = self.sample()
        candle = {"time": 999900, "open": 1.085, "high": 1.086,
                  "low": 1.084, "close": 1.085}
        data["candles_m5"] = [candle, dict(candle, time=1_000_000)]
        result = validate_snapshot(data, now_ms=1_000_500)
        self.assertEqual(result["candles_m5"], data["candles_m5"])

    def test_m5_candles_reject_missing_timestamps(self):
        data = self.sample()
        data["candles_m5"] = [{"open": 1.085, "high": 1.086,
                               "low": 1.084, "close": 1.085}]
        with self.assertRaisesRegex(ValueError, "timestamp is required"):
            validate_snapshot(data, now_ms=1_000_500)

    def test_higher_timeframe_candles_require_valid_timestamps(self):
        data = self.sample()
        data["candles_h1"] = [{"open": 1.1, "high": 1.2, "low": 1.0, "close": 1.1}]
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

    def test_publisher_strategy_context_is_not_trusted_without_native_bars(self):
        data = self.sample()
        data["strategy_context"] = {"session_allowed": True, "news_clear": True}
        result = validate_snapshot(data, now_ms=1_000_500)
        self.assertNotIn("strategy_context", result)
        self.assertEqual(result["signal"]["label"], "NO TRADE")

    def test_rejects_non_demo_account(self):
        data = self.sample()
        data["account_mode"] = "REAL"
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

    def test_rejects_other_symbol(self):
        data = self.sample()
        data["symbol"] = "XAUUSD"
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

    def test_rejects_stale_snapshot(self):
        with self.assertRaises(ValueError):
            validate_snapshot(self.sample(), now_ms=1_020_001)

    def test_rejects_future_snapshot(self):
        with self.assertRaises(ValueError):
            validate_snapshot(self.sample(), now_ms=999_999)

    def test_rejects_ask_below_bid(self):
        data = self.sample()
        data["ask"] = 1.08490
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

    def test_rejects_boolean_quote(self):
        data = self.sample()
        data["bid"] = True
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

    def test_rejects_too_many_candles(self):
        data = self.sample()
        data["candles"] = [{}] * 61
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

    def test_rejects_out_of_order_primary_candles(self):
        data = self.sample()
        data["candles"] = [
            {"time": 999900, "open": 1.085, "high": 1.086, "low": 1.084, "close": 1.085},
            {"time": 999800, "open": 1.085, "high": 1.086, "low": 1.084, "close": 1.085},
        ]
        with self.assertRaisesRegex(ValueError, "strictly increasing"):
            validate_snapshot(data, now_ms=1_000_500)

    def test_rejects_duplicate_higher_timeframe_candle_times(self):
        data = self.sample()
        candle = {"time": 999000, "open": 1.085, "high": 1.086, "low": 1.084, "close": 1.085}
        data["candles_h1"] = [candle, dict(candle)]
        with self.assertRaisesRegex(ValueError, "strictly increasing"):
            validate_snapshot(data, now_ms=1_000_500)

    def test_requires_timestamps_on_primary_candles(self):
        data = self.sample()
        data["candles"] = [{"open": 1.085, "high": 1.086, "low": 1.084, "close": 1.085}]
        with self.assertRaisesRegex(ValueError, "timestamp is required"):
            validate_snapshot(data, now_ms=1_000_500)

    def test_rejects_invalid_candle_ohlc(self):
        data = self.sample()
        data["candles"] = [{"time": 999900, "open": 1.085, "high": 1.084,
                            "low": 1.083, "close": 1.085}]
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

    def test_rejects_invalid_rsi(self):
        data = self.sample()
        data["indicators"] = {"rsi14_m15": 120}
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

    def test_rejects_nonfinite_indicator(self):
        data = self.sample()
        data["indicators"] = {"ema50_h1": float("nan")}
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

    def test_rejects_non_list_observations(self):
        data = self.sample()
        data["observations"] = "not-a-list"
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

    def test_publisher_signal_cannot_override_engine_no_trade(self):
        data = self.sample()
        data["signal"] = {"label": "BUY", "buy_score": 100, "sell_score": 0}
        result = validate_snapshot(data, now_ms=1_000_500)
        self.assertEqual(result["signal"]["label"], "NO TRADE")


if __name__ == "__main__":
    unittest.main()
