import asyncio
import unittest
from types import SimpleNamespace

from exness_api.async_market_data import AsyncExnessMarketData
from exness_api.market_data import MarketDataValidationError


class _FakeAsyncClient:
    def __init__(self, responses):
        self.config = SimpleNamespace(account_id="123456")
        self._access_point = "https://account.example"
        self.responses = list(responses)
        self.calls = []

    async def discover_access_point(self):
        self._access_point = "https://account.example"
        return self._access_point

    async def _get_json(self, host, path):
        self.calls.append((host, path))
        if not self.responses:
            raise AssertionError("Unexpected broker request.")
        value = self.responses.pop(0)
        if isinstance(value, Exception):
            raise value
        return value


class AsyncExnessMarketDataTests(unittest.TestCase):
    def test_read_instruments_validates_broker_list(self):
        async def scenario():
            client = _FakeAsyncClient([{"instruments": ["EURUSD", "XAUUSDm"]}])
            result = await AsyncExnessMarketData(client).read_instruments()
            self.assertEqual(result, ["EURUSD", "XAUUSDm"])
            self.assertIn("/instruments", client.calls[0][1])

            invalid = _FakeAsyncClient([{"instruments": ["EUR/USD"]}])
            with self.assertRaises(MarketDataValidationError):
                await AsyncExnessMarketData(invalid).read_instruments()

        asyncio.run(scenario())

    def test_read_instrument_conditions_checks_precision_volume_and_mode(self):
        async def scenario():
            payload = {
                "instrument": "EURUSD",
                "point_digits": 5,
                "trade_mode": "enabled",
                "volume_min": "0.01",
                "volume_max": "50",
                "volume_step": "0.01",
                "trade_sessions": [{"trade_mode": "enabled"}],
            }
            client = _FakeAsyncClient([payload])
            result = await AsyncExnessMarketData(client).read_instrument_conditions("EURUSD")
            self.assertEqual(result["volume_step"], "0.01")

            invalid = dict(payload, volume_step="-0.01")
            with self.assertRaises(MarketDataValidationError):
                await AsyncExnessMarketData(_FakeAsyncClient([invalid])).read_instrument_conditions("EURUSD")

        asyncio.run(scenario())

    def test_read_candles_uses_broker_limit_and_validates_ohlc(self):
        async def scenario():
            limits = {"operations": [{
                "path": "/v1/market-data/accounts/{account_id}/candles",
                "limits": {"max_candles_per_request": 2},
            }]}
            candles = {"candles": [{
                "time": "2026-12-12T10:00:00Z",
                "open": 1.1, "high": 1.2, "low": 1.0, "close": 1.15,
                "volume": 10,
            }]}
            client = _FakeAsyncClient([limits, candles])
            result = await AsyncExnessMarketData(client).read_candles(
                instrument="EURUSD", timeframe="M15",
                from_time="2026-12-12T10:00:00Z", count=1,
            )
            self.assertEqual(len(result), 1)
            self.assertIn("/candles?", client.calls[1][1])

            too_many = _FakeAsyncClient([limits])
            with self.assertRaises(MarketDataValidationError):
                await AsyncExnessMarketData(too_many).read_candles(
                    instrument="EURUSD", timeframe="M15",
                    from_time="2026-12-12T10:00:00Z", count=3,
                )
            self.assertEqual(len(too_many.calls), 1)

            malformed = _FakeAsyncClient([limits, {"candles": [{
                "time": "2026-12-12T10:00:00Z",
                "open": 1.1, "high": 1.0, "low": 0.9, "close": 1.05,
                "volume": 10,
            }]}])
            with self.assertRaises(MarketDataValidationError):
                await AsyncExnessMarketData(malformed).read_candles(
                    instrument="EURUSD", timeframe="M15",
                    from_time="2026-12-12T10:00:00Z", count=1,
                )

        asyncio.run(scenario())

    def test_multiple_timeframes_reuse_one_market_limit_request(self):
        async def scenario():
            limits = {"operations": [{
                "path": "/v1/market-data/accounts/{account_id}/candles",
                "limits": {"max_candles_per_request": 10},
            }]}
            candle = {"candles": [{
                "time": "2026-12-12T10:00:00Z",
                "open": 1.1, "high": 1.2, "low": 1.0, "close": 1.15,
                "volume": 10,
            }]}
            client = _FakeAsyncClient([limits, candle, candle, candle])
            market = AsyncExnessMarketData(client)
            for frame in ("M15", "H1", "H4"):
                await market.read_candles(
                    instrument="EURUSD", timeframe=frame,
                    from_time="2026-12-12T10:00:00Z", count=1,
                )
            limit_calls = [path for _, path in client.calls if path.endswith("/limits")]
            candle_calls = [path for _, path in client.calls if "/candles?" in path]
            self.assertEqual(len(limit_calls), 1)
            self.assertEqual(len(candle_calls), 3)

        asyncio.run(scenario())

    def test_missing_candle_limit_fails_closed(self):
        async def scenario():
            client = _FakeAsyncClient([{"operations": []}])
            with self.assertRaises(MarketDataValidationError):
                await AsyncExnessMarketData(client).read_candles(
                    instrument="EURUSD", timeframe="M15",
                    from_time="2026-12-12T10:00:00Z", count=1,
                )
            self.assertEqual(len(client.calls), 1)

        asyncio.run(scenario())

    def test_invalid_request_is_rejected_before_network(self):
        async def scenario():
            client = _FakeAsyncClient([])
            with self.assertRaises(MarketDataValidationError):
                await AsyncExnessMarketData(client).read_candles(
                    instrument="EURUSD", timeframe="M15",
                    from_time="2026-12-12T10:00:00", count=1,
                )
            self.assertEqual(client.calls, [])

        asyncio.run(scenario())


if __name__ == "__main__":
    unittest.main()
