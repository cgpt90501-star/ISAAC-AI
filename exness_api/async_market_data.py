"""Async, read-only Exness market-data operations for Python Workers.

This adapter uses the async signed GET client and shares the same strict
response validators as the synchronous market-data layer. It exposes no
trading methods.
"""
from __future__ import annotations

import asyncio
import re
import time
from decimal import Decimal, InvalidOperation
from urllib.parse import urlencode

from exness_api.market_data import (
    _ALLOWED_PRICE_TYPES,
    _ALLOWED_TIMEFRAMES,
    _INSTRUMENT,
    _find_candle_limit,
    _utc_datetime,
    _validate_candle_response,
    MarketDataValidationError,
)


class AsyncExnessMarketData:
    """Read-only market-data methods layered on AsyncExnessReadOnlyClient."""

    LIMITS_CACHE_TTL_SECONDS = 300.0

    def __init__(self, client):
        self.client = client
        self._limits_cache: dict | None = None
        self._limits_cached_at = 0.0
        self._limits_lock = asyncio.Lock()

    async def read_limits(self) -> dict:
        """Reuse validated account limits for five minutes within a market-data session.

        Candle requests for multiple timeframes share the same broker limit
        metadata; asking Exness for that identical configuration before every
        timeframe creates needless request volume.
        """
        now = time.monotonic()
        if self._limits_cache is not None and now - self._limits_cached_at < self.LIMITS_CACHE_TTL_SECONDS:
            return dict(self._limits_cache)
        async with self._limits_lock:
            now = time.monotonic()
            if self._limits_cache is not None and now - self._limits_cached_at < self.LIMITS_CACHE_TTL_SECONDS:
                return dict(self._limits_cache)
            host = self.client._access_point or await self.client.discover_access_point()
            account = self.client.config.account_id
            result = await self.client._get_json(
                host, f"/v1/configuration/accounts/{account}/limits"
            )
            if not isinstance(result, dict):
                raise MarketDataValidationError("Broker market-data limits are malformed.")
            self._limits_cache = dict(result)
            self._limits_cached_at = time.monotonic()
            return dict(result)

    async def read_instruments(self) -> list[str]:
        host = self.client._access_point or await self.client.discover_access_point()
        account = self.client.config.account_id
        result = await self.client._get_json(
            host, f"/v1/configuration/accounts/{account}/instruments"
        )
        instruments = result.get("instruments")
        if not isinstance(instruments, list) or any(
            not isinstance(item, str) or not _INSTRUMENT.fullmatch(item)
            for item in instruments
        ):
            raise MarketDataValidationError("Broker returned an invalid instrument list.")
        return instruments

    async def read_instrument_conditions(self, instrument: str) -> dict:
        if not isinstance(instrument, str) or not _INSTRUMENT.fullmatch(instrument):
            raise MarketDataValidationError("Instrument name is invalid.")
        host = self.client._access_point or await self.client.discover_access_point()
        account = self.client.config.account_id
        result = await self.client._get_json(
            host, f"/v1/configuration/accounts/{account}/instruments/{instrument}/conditions"
        )
        if not isinstance(result, dict) or result.get("instrument") != instrument:
            raise MarketDataValidationError(
                "Broker instrument conditions do not match the requested instrument."
            )

        digits = result.get("point_digits")
        if not isinstance(digits, int) or isinstance(digits, bool) or digits < 0:
            raise MarketDataValidationError("Broker price precision is missing or invalid.")
        if result.get("trade_mode") not in ("enabled", "trading_disabled"):
            raise MarketDataValidationError("Broker instrument trade mode is missing or invalid.")

        fields = ("volume_min", "volume_max", "volume_step")
        present = [field in result and result[field] is not None for field in fields]
        if any(present) and not all(present):
            raise MarketDataValidationError("Broker volume constraints are incomplete.")
        if all(present):
            parsed = []
            for field in fields:
                value = result[field]
                if not isinstance(value, str) or not re.fullmatch(
                    r"[+]?(?:[0-9]+(?:\.[0-9]+)?|\.[0-9]+)", value
                ):
                    raise MarketDataValidationError(f"Broker {field} is malformed.")
                try:
                    number = Decimal(value)
                except InvalidOperation:
                    raise MarketDataValidationError(f"Broker {field} is malformed.") from None
                if not number.is_finite() or number <= 0:
                    raise MarketDataValidationError(f"Broker {field} must be finite and positive.")
                parsed.append(number)
            minimum, maximum, step = parsed
            if minimum > maximum:
                raise MarketDataValidationError("Broker volume minimum exceeds maximum.")
            if step <= 0:
                raise MarketDataValidationError("Broker volume step must be positive.")

        sessions = result.get("trade_sessions")
        if sessions is not None and not isinstance(sessions, list):
            raise MarketDataValidationError("Broker trading sessions are malformed.")
        if isinstance(sessions, list):
            for session in sessions:
                if not isinstance(session, dict) or session.get("trade_mode") not in (
                    "enabled", "trading_disabled"
                ):
                    raise MarketDataValidationError("Broker trading session is malformed.")
        return result

    async def read_candles(
        self, *, instrument: str, timeframe: str, from_time: str,
        count: int, price_type: str = "bid"
    ) -> list[dict]:
        if not isinstance(instrument, str) or not _INSTRUMENT.fullmatch(instrument):
            raise MarketDataValidationError("Instrument name is invalid.")
        if timeframe not in _ALLOWED_TIMEFRAMES:
            raise MarketDataValidationError("Unsupported Exness candle timeframe.")
        if price_type not in _ALLOWED_PRICE_TYPES:
            raise MarketDataValidationError("Unsupported candle price type.")
        _utc_datetime(from_time)
        if not isinstance(count, int) or isinstance(count, bool) or count == 0:
            raise MarketDataValidationError("Candle count must be a non-zero integer.")

        limits = await self.read_limits()
        max_count = _find_candle_limit(limits)
        if max_count is None:
            raise MarketDataValidationError(
                "Broker candle limit is unavailable; refusing to request history."
            )
        if abs(count) > max_count:
            raise MarketDataValidationError(
                "Requested candle count exceeds the current broker limit."
            )

        host = self.client._access_point or await self.client.discover_access_point()
        account = self.client.config.account_id
        query = urlencode({
            "instrument": instrument,
            "timeframe": timeframe,
            "from": from_time,
            "count": str(count),
            "price_type": price_type,
        })
        path = f"/v1/market-data/accounts/{account}/candles?{query}"
        result = await self.client._get_json(host, path)
        return _validate_candle_response(result)["candles"]
