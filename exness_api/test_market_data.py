import unittest
from exness_api.market_data import (
    ExnessMarketData, MarketDataValidationError, _find_candle_limit,
    _validate_candle_response,
)


class FakeConfig:
    account_id = "123456"


class FakeClient:
    def __init__(self, responses):
        self.config = FakeConfig()
        self._access_point = "https://account-ap.example"
        self.responses = list(responses)
        self.paths = []

    def discover_access_point(self):
        self._access_point = "https://account-ap.example"
        return self._access_point

    def _get_json(self, host, path):
        self.paths.append(path)
        value = self.responses.pop(0)
        if isinstance(value, Exception):
            raise value
        return value


class ExnessMarketDataTests(unittest.TestCase):
    def test_limit_is_read_from_matching_candle_operation(self):
        payload = {"methods": [
            {"path": "/v1/market-data/accounts/:account_id/candles",
             "limits": {"max_candles_per_request": 750}}
        ]}
        self.assertEqual(_find_candle_limit(payload), 750)

    def test_unrelated_or_missing_limit_is_not_treated_as_unlimited(self):
        self.assertIsNone(_find_candle_limit({"methods": [
            {"path": "/v1/market-data/accounts/:account_id/ticks",
             "limits": {"max_candles_per_request": 999}}
        ]}))
        self.assertIsNone(_find_candle_limit({"methods": []}))

    def test_read_instruments_validates_broker_payload(self):
        client = FakeClient([{"instruments": ["EURUSD", "GBPUSDm"]}])
        self.assertEqual(ExnessMarketData(client).read_instruments(),
                         ["EURUSD", "GBPUSDm"])
        bad = FakeClient([{"instruments": ["EUR/USD"]}])
        with self.assertRaises(MarketDataValidationError):
            ExnessMarketData(bad).read_instruments()

    def test_read_instrument_conditions_validates_account_specific_rules(self):
        conditions = {
            "instrument": "EURUSD", "point_digits": 5, "trade_mode": "enabled",
            "volume_min": "0.01", "volume_max": "100", "volume_step": "0.01",
            "trade_sessions": [{"trade_mode": "enabled"}],
        }
        client = FakeClient([conditions])
        self.assertEqual(ExnessMarketData(client).read_instrument_conditions("EURUSD"), conditions)
        self.assertIn("/instruments/EURUSD/conditions", client.paths[0])

    def test_instrument_conditions_fail_closed_on_mismatch_or_partial_volume_rules(self):
        api = ExnessMarketData(FakeClient([{
            "instrument": "GBPUSD", "point_digits": 5, "trade_mode": "enabled"
        }]))
        with self.assertRaises(MarketDataValidationError):
            api.read_instrument_conditions("EURUSD")

        api = ExnessMarketData(FakeClient([{
            "instrument": "EURUSD", "point_digits": 5, "trade_mode": "enabled",
            "volume_min": "0.01", "volume_max": "100"
        }]))
        with self.assertRaises(MarketDataValidationError):
            api.read_instrument_conditions("EURUSD")

    def test_instrument_conditions_reject_invalid_volume_and_precision(self):
        for patch in (
            {"volume_min": "0", "volume_max": "100", "volume_step": "0.01"},
            {"volume_min": "0.1", "volume_max": "0.01", "volume_step": "0.01"},
            {"point_digits": True},
            {"trade_mode": "unknown"},
        ):
            base = {"instrument": "EURUSD", "point_digits": 5, "trade_mode": "enabled",
                    "volume_min": "0.01", "volume_max": "100", "volume_step": "0.01"}
            base.update(patch)
            with self.assertRaises(MarketDataValidationError):
                ExnessMarketData(FakeClient([base])).read_instrument_conditions("EURUSD")

    def test_candle_request_uses_dynamic_limit_and_escaped_query(self):
        limits = {"methods": [
            {"path": "/v1/market-data/accounts/:account_id/candles",
             "limits": {"max_candles_per_request": 500}}
        ]}
        candles = {"candles": [{
            "time": "2026-12-12T10:00:00+00:00",
            "open": 1.1, "high": 1.2, "low": 1.0, "close": 1.15,
            "volume": 12
        }]}
        client = FakeClient([limits, candles])
        result = ExnessMarketData(client).read_candles(
            instrument="EURUSD", timeframe="M15",
            from_time="2026-12-12T10:00:00+00:00", count=500)
        self.assertEqual(len(result), 1)
        self.assertIn("count=500", client.paths[-1])
        self.assertIn("from=2026-12-12T10%3A00%3A00%2B00%3A00", client.paths[-1])

    def test_missing_dynamic_limit_fails_closed_before_candle_request(self):
        client = FakeClient([{"methods": []}])
        with self.assertRaises(MarketDataValidationError):
            ExnessMarketData(client).read_candles(
                instrument="EURUSD", timeframe="M15",
                from_time="2026-12-12T10:00:00Z", count=100)
        self.assertEqual(len(client.paths), 1)

    def test_rejects_invalid_query_parameters(self):
        client = FakeClient([])
        api = ExnessMarketData(client)
        for kwargs in (
            {"instrument": "EUR/USD", "timeframe": "M15", "from_time": "2026-12-12T10:00:00Z", "count": 10},
            {"instrument": "EURUSD", "timeframe": "TICK", "from_time": "2026-12-12T10:00:00Z", "count": 10},
            {"instrument": "EURUSD", "timeframe": "M15", "from_time": "2026-12-12T10:00:00", "count": 10},
            {"instrument": "EURUSD", "timeframe": "M15", "from_time": "2026-12-12T10:00:00Z", "count": 0},
            {"instrument": "EURUSD", "timeframe": "M15", "from_time": "2026-12-12T10:00:00Z", "count": True},
        ):
            with self.assertRaises(MarketDataValidationError):
                api.read_candles(**kwargs)
        self.assertEqual(client.paths, [])

    def test_count_above_broker_limit_is_rejected(self):
        limits = {"methods": [
            {"path": "/v1/market-data/accounts/:account_id/candles",
             "limits": {"max_candles_per_request": 20}}
        ]}
        client = FakeClient([limits])
        with self.assertRaises(MarketDataValidationError):
            ExnessMarketData(client).read_candles(
                instrument="EURUSD", timeframe="M15",
                from_time="2026-12-12T10:00:00Z", count=21)

    def test_malformed_or_unsorted_candles_are_rejected(self):
        base = {"open": 1.1, "high": 1.2, "low": 1.0, "close": 1.15, "volume": 1}
        malformed = {"candles": [{"time": "2026-12-12T10:00:00Z", **base},
                                  {"time": "2026-12-12T09:00:00Z", **base}]}
        with self.assertRaises(MarketDataValidationError):
            _validate_candle_response(malformed)
        bad_price = {"candles": [{"time": "2026-12-12T10:00:00Z",
                                  **{**base, "high": float("nan")}}]}
        with self.assertRaises(MarketDataValidationError):
            _validate_candle_response(bad_price)

    def test_bid_ask_candle_shape_is_validated(self):
        payload = {"candles": [{
            "time": "2026-12-12T10:00:00Z",
            "bid": {"open": 1.1, "high": 1.2, "low": 1.0, "close": 1.15},
            "ask": {"open": 1.11, "high": 1.21, "low": 1.01, "close": 1.16},
            "volume": 3
        }]}
        self.assertEqual(len(_validate_candle_response(payload)["candles"]), 1)


if __name__ == "__main__":
    unittest.main()
