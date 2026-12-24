"""Short-lived shared Exness read cache for concurrent trading controllers.

The cache deduplicates overlapping read-only calls made by the AI and
rule-based controllers inside one Worker isolate. It never caches order
submission, close operations, or execution acknowledgements.
"""
from __future__ import annotations

import asyncio
import copy
import time
from typing import Awaitable, Callable, TypeVar

T = TypeVar("T")
_CACHE: dict[tuple, tuple[float, object]] = {}
_LOCKS: dict[tuple, asyncio.Lock] = {}
_BACKOFF_UNTIL: dict[tuple, float] = {}
_BACKOFF_ATTEMPTS: dict[tuple, int] = {}


def _rate_limit_scope(key: tuple) -> tuple:
    # All read endpoints for one account share the same 429 cooldown.
    return ("account", key[1]) if len(key) > 1 and isinstance(key[1], str) else key


class ExnessRateLimitCooldown(RuntimeError):
    """Raised locally while a previous Exness 429 response is cooling down."""


async def cached_read(key: tuple, ttl_seconds: float,
                      loader: Callable[[], Awaitable[T]]) -> T:
    """Return a defensive copy of a fresh value, coalescing concurrent loads."""
    now = time.monotonic()
    cooldown_scope = _rate_limit_scope(key)
    if now < _BACKOFF_UNTIL.get(cooldown_scope, 0.0):
        raise ExnessRateLimitCooldown("Exness rate limit cooldown active; no new request was sent.")
    entry = _CACHE.get(key)
    if entry is not None and now < entry[0]:
        return copy.deepcopy(entry[1])
    lock = _LOCKS.setdefault(key, asyncio.Lock())
    async with lock:
        now = time.monotonic()
        if now < _BACKOFF_UNTIL.get(cooldown_scope, 0.0):
            raise ExnessRateLimitCooldown("Exness rate limit cooldown active; no new request was sent.")
        entry = _CACHE.get(key)
        if entry is not None and now < entry[0]:
            return copy.deepcopy(entry[1])
        try:
            value = await loader()
        except Exception as error:
            response = getattr(error, "response", None)
            status = (
                getattr(error, "http_status", None)
                or getattr(error, "status_code", None)
                or getattr(error, "status", None)
                or getattr(response, "status_code", None)
                or getattr(response, "status", None)
            )
            try:
                status = int(status)
            except (TypeError, ValueError):
                status = None
            if status == 429:
                # Honor Exness Retry-After/retry_after when supplied. If absent,
                # use bounded exponential backoff instead of a rapid retry loop.
                requested = getattr(error, "retry_after_seconds", None)
                if (not isinstance(requested, int) or isinstance(requested, bool)
                        or requested < 1 or requested > 86400):
                    attempts = min(_BACKOFF_ATTEMPTS.get(cooldown_scope, 0) + 1, 5)
                    _BACKOFF_ATTEMPTS[cooldown_scope] = attempts
                    requested = min(10 * (2 ** (attempts - 1)), 300)
                now = time.monotonic()
                _BACKOFF_UNTIL[cooldown_scope] = max(
                    _BACKOFF_UNTIL.get(cooldown_scope, 0.0),
                    now + requested,
                )
            raise
        # A successful endpoint must not erase an active account-wide cooldown
        # imposed by a different endpoint. Expired cooldown state is discarded
        # only after its deadline has passed.
        if time.monotonic() >= _BACKOFF_UNTIL.get(cooldown_scope, 0.0):
            _BACKOFF_UNTIL.pop(cooldown_scope, None)
            _BACKOFF_ATTEMPTS.pop(cooldown_scope, None)
        _CACHE[key] = (time.monotonic() + max(0.0, ttl_seconds), copy.deepcopy(value))
        return copy.deepcopy(value)


def clear_shared_exness_cache() -> None:
    """Test-only reset; production code must never clear cache during a trade."""
    _CACHE.clear()
    _LOCKS.clear()
    _BACKOFF_UNTIL.clear()
    _BACKOFF_ATTEMPTS.clear()


async def read_account(client, account_id: str) -> dict:
    return await cached_read(("account", account_id), 5.0, client.read_account)


async def read_instruments(market, account_id: str) -> list[str]:
    return await cached_read(("instruments", account_id), 5.0, market.read_instruments)


async def read_instrument_conditions(market, account_id: str, instrument: str) -> dict:
    return await cached_read(
        ("conditions", account_id, instrument), 5.0,
        lambda: market.read_instrument_conditions(instrument),
    )


async def read_trading_snapshot(client, account_id: str) -> dict:
    # A very short window coalesces simultaneous AI/rule scans while keeping
    # broker preflight responsible for obtaining its own fresh execution proof.
    return await cached_read(("snapshot", account_id), 0.75, client.read_trading_snapshot)


async def read_candles(market, account_id: str, *, instrument: str,
                       timeframe: str, from_time: str, count: int,
                       price_type: str = "bid") -> list[dict]:
    # Closed-bar history changes far less often than tick quotes. Reuse the
    # same recent history across concurrent strategy consumers for 12 seconds.
    return await cached_read(
        ("candles", account_id, instrument, timeframe, from_time, count, price_type),
        12.0,
        lambda: market.read_candles(
            instrument=instrument, timeframe=timeframe, from_time=from_time,
            count=count, price_type=price_type,
        ),
    )

async def read_signed_quote(client, account_id: str, instrument: str) -> dict:
    """Coalesce simultaneous short-lived tick probes into one signed stream read."""
    async def load():
        from exness_api.cloudflare_stream_client import CloudflareExnessStream
        stream = CloudflareExnessStream(client)
        try:
            await stream.connect_ticks((instrument,))
            return await stream.receive_strategy_quote(instrument, timeout_seconds=5)
        finally:
            await stream.close()

    return await cached_read(("tick", account_id, instrument), 0.35, load)
