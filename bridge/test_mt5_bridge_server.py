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