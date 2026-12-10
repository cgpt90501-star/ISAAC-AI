import unittest
from mt5_bridge_server import validate_snapshot

class SnapshotValidationTests(unittest.TestCase):
    def sample(self):
        return {
            "symbol": "EURUSD",
            "account_mode": "DEMO",
            "timestamp_ms": 1_000_000,
            "bid": 1.08500,
            "ask": 1.08510,
            "candles": [],
            "observations": ["fresh"],
        }

    def test_accepts_fresh_eurusd_demo_snapshot(self):
        result = validate_snapshot(self.sample(), now_ms=1_000_500)
        self.assertEqual(result["symbol"], "EURUSD")
        self.assertEqual(result["account_mode"], "DEMO")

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

    def test_rejects_ask_below_bid(self):
        data = self.sample()
        data["ask"] = 1.08490
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

    def test_rejects_too_many_candles(self):
        data = self.sample()
        data["candles"] = [{}] * 61
        with self.assertRaises(ValueError):
            validate_snapshot(data, now_ms=1_000_500)

if __name__ == "__main__":
    unittest.main()