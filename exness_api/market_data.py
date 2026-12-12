"""Validated, read-only Exness market-data REST operations.

All requests are signed by the existing trusted-backend client. No trading
operations are exposed here. Candle request sizes are read from the broker's
current account limits; missing limits fail closed.
"""
from __future__ import annotations

import math
import re
from decimal import Decimal, InvalidOperation
from datetime import datetime
from urllib.parse import urlencode


_ALLOWED_TIMEFRAMES = {"S1", "S5", "S15", "M1", "M3", "M5", "M10",
                       "M15", "M30", "H1", "H2", "H4", "D1", "W1", "MN"}
_ALLOWED_PRICE_TYPES = {"bid", "ask", "both"}
_INSTRUMENT = re.compile(r"^[A-Za-z0-9._-]{1,11}$")


class MarketDataValidationError(ValueError):
    """Invalid or unsafe market-data request/response."""


def _utc_datetime(value: str) -> datetime:
    if not isinstance(value, str) or not value:
        raise MarketDataValidationError("A timezone-aware ISO-8601 datetime is required.")
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        raise MarketDataValidationError("Datetime must be valid ISO-8601.") from None
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise MarketDataValidationError("Datetime must include a timezone offset.")
    return parsed


def _find_candle_limit(value: object) -> int | None:
    """Find the limit only on the documented REST operation whose path is candles."""
    if isinstance(value, dict):
        path = value.get("path")
        limits = value.get("limits")
        if (isinstance(path, str) and path.rstrip("/").endswith("/candles")
                and isinstance(limits, dict)):
            limit = limits.get("max_candles_per_request")
            if isinstance(limit, int) and not isinstance(limit, bool) and limit > 0:
                return limit
        for child in value.values():
            found = _find_candle_limit(child)
            if found is not None:
                return found
    elif isinstance(value, list):
        for child in value:
            found = _find_candle_limit(child)
            if found is not None:
                return found
    return None


def _validate_candle_response(payload: dict) -> dict:
    candles = payload.get("candles")
    if not isinstance(candles, list):
        raise MarketDataValidationError("Broker candle response has no candles array.")
    previous_time = None
    for candle in candles:
        if not isinstance(candle, dict):
            raise MarketDataValidationError("Broker returned a malformed candle.")
        stamp = candle.get("time")
        if not isinstance(stamp, str):
            raise MarketDataValidationError("Candle timestamp is missing.")
        current_time = _utc_datetime(stamp)
        if previous_time is not None and current_time <= previous_time:
            raise MarketDataValidationError("Candle timestamps are not strictly ascending.")
        previous_time = current_time
        if "bid" in candle or "ask" in candle:
            sides = [candle.get(side) for side in ("bid", "ask") if side in candle]
            if not sides:
                raise MarketDataValidationError("Bid/ask candle is empty.")
            for side in sides:
                _validate_ohlc(side)
        else:
            _validate_ohlc(candle)
        volume = candle.get("volume")
        if not _finite_nonnegative(volume):
            raise MarketDataValidationError("Candle volume is invalid.")
    return payload


def _finite_nonnegative(value: object) -> bool:
    return (isinstance(value, (int, float)) and not isinstance(value, bool)
            and math.isfinite(value) and value >= 0)


def _validate_ohlc(side: object) -> None:
    if not isinstance(side, dict):
        raise MarketDataValidationError("Candle price side is malformed.")
    values = [side.get(key) for key in ("open", "high", "low", "close")]
    if any(not isinstance(v, (int, float)) or isinstance(v, bool)
           or not math.isfinite(v) or v <= 0 for v in values):
        raise MarketDataValidationError("Candle OHLC values must be finite positive prices.")
    opened, high, low, closed = values
    if high < max(opened, closed, low) or low > min(opened, closed, high):
        raise MarketDataValidationError("Candle OHLC range is inconsistent.")


class ExnessMarketData:
    """Read-only market-data methods layered on ExnessReadOnlyClient."""

    def __init__(self, client):
        self.client = client

    def read_limits(self) -> dict:
        host = self.client._access_point or self.client.discover_access_point()
        account = self.client.config.account_id
        return self.client._get_json(
            host, f"/v1/configuration/accounts/{account}/limits"
        )

    def read_instruments(self) -> list[str]:
        host = self.client._access_point or self.client.discover_access_point()
        account = self.client.config.account_id
        result = self.client._get_json(
            host, f"/v1/configuration/accounts/{account}/instruments"
        )
        instruments = result.get("instruments")
        if not isinstance(instruments, list) or any(
            not isinstance(item, str) or not _INSTRUMENT.fullmatch(item)
            for item in instruments
        ):
            raise MarketDataValidationError("Broker returned an invalid instrument list.")
        return instruments

    def read_instrument_conditions(self, instrument: str) -> dict:
        """Read and validate account-specific conditions; never infer missing limits."""
        if not isinstance(instrument, str) or not _INSTRUMENT.fullmatch(instrument):
            raise MarketDataValidationError("Instrument name is invalid.")
        host = self.client._access_point or self.client.discover_access_point()
        account = self.client.config.account_id
        result = self.client._get_json(
            host, f"/v1/configuration/accounts/{account}/instruments/{instrument}/conditions"
        )
        if not isinstance(result, dict) or result.get("instrument") != instrument:
            raise MarketDataValidationError("Broker instrument conditions do not match the requested instrument.")

        digits = result.get("point_digits")
        if not isinstance(digits, int) or isinstance(digits, bool) or digits < 0:
            raise MarketDataValidationError("Broker price precision is missing or invalid.")
        trade_mode = result.get("trade_mode")
        if trade_mode not in ("enabled", "trading_disabled"):
            raise MarketDataValidationError("Broker instrument trade mode is missing or invalid.")

        volume_fields = ("volume_min", "volume_max", "volume_step")
        present = [field in result and result[field] is not None for field in volume_fields]
        if any(present) and not all(present):
            raise MarketDataValidationError("Broker volume constraints are incomplete.")
        if all(present):
            parsed = []
            for field in volume_fields:
                value = result[field]
                if not isinstance(value, str) or not re.fullmatch(r"[+]?(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)", value):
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
                if not isinstance(session, dict) or session.get("trade_mode") not in ("enabled", "trading_disabled"):
                    raise MarketDataValidationError("Broker trading session is malformed.")

        # Preserve the broker's original decimal strings and optional fields.
        return result

    def read_candles(self, *, instrument: str, timeframe: str, from_time: str,
                     count: int, price_type: str = "bid") -> list[dict]:
        if not isinstance(instrument, str) or not _INSTRUMENT.fullmatch(instrument):
            raise MarketDataValidationError("Instrument name is invalid.")
        if timeframe not in _ALLOWED_TIMEFRAMES:
            raise MarketDataValidationError("Unsupported Exness candle timeframe.")
        if price_type not in _ALLOWED_PRICE_TYPES:
            raise MarketDataValidationError("Unsupported candle price type.")
        _utc_datetime(from_time)
        if not isinstance(count, int) or isinstance(count, bool) or count == 0:
            raise MarketDataValidationError("Candle count must be a non-zero integer.")

        limits = self.read_limits()
        max_count = _find_candle_limit(limits)
        if max_count is None:
            raise MarketDataValidationError(
                "Broker candle limit is unavailable; refusing to request history."
            )
        if abs(count) > max_count:
            raise MarketDataValidationError(
                "Requested candle count exceeds the current broker limit."
            )

        host = self.client._access_point or self.client.discover_access_point()
        account = self.client.config.account_id
        query = urlencode({
            "instrument": instrument,
            "timeframe": timeframe,
            "from": from_time,
            "count": str(count),
            "price_type": price_type,
        })
        path = f"/v1/market-data/accounts/{account}/candles?{query}"
        result = self.client._get_json(host, path)
        return _validate_candle_response(result)["candles"]
