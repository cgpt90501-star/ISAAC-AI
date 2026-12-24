"""Async Exness read-only client for Cloudflare Workers and local CPython.

Cloudflare Python Workers use the platform fetch API through workers-runtime-sdk;
local CPython uses httpx. Redirects are never followed and all reads remain GET.
"""
from __future__ import annotations

import json
import math
from datetime import datetime, timezone
from email.utils import parsedate_to_datetime
from urllib.parse import urlencode
from typing import Awaitable, Callable

from exness_api.read_only_client import (
    ExnessApiError,
    ExnessReadOnlyConfig,
    _https_origin,
)
from exness_api.webcrypto_signing import async_signed_get_headers

def _safe_broker_error_code(raw: bytes) -> int | None:
    """Extract only Exness numeric error code; never surface response text."""
    try:
        value = json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError, TypeError):
        return None
    if not isinstance(value, dict):
        return None
    code = value.get("code")
    return code if isinstance(code, int) and not isinstance(code, bool) else None


def _safe_retry_after_seconds(header_value, raw: bytes) -> int | None:
    """Read only a bounded Retry-After/retry_after delay; never expose body text."""
    candidates = [header_value]
    try:
        value = json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError, TypeError):
        value = None
    if isinstance(value, dict):
        candidates.extend((value.get("retry_after"), value.get("retryAfter")))
    for candidate in candidates:
        if isinstance(candidate, bool) or candidate is None:
            continue
        try:
            seconds = float(candidate)
            if math.isfinite(seconds) and 0 <= seconds <= 86400:
                return max(1, math.ceil(seconds))
        except (TypeError, ValueError, OverflowError):
            pass
        if isinstance(candidate, str):
            try:
                retry_at = parsedate_to_datetime(candidate)
                if retry_at.tzinfo is None:
                    retry_at = retry_at.replace(tzinfo=timezone.utc)
                seconds = (retry_at - datetime.now(timezone.utc)).total_seconds()
                if 0 <= seconds <= 86400:
                    return max(1, math.ceil(seconds))
            except (TypeError, ValueError, OverflowError):
                pass
    return None


def _response_header(response, name: str):
    try:
        headers = response.headers
        getter = getattr(headers, "get", None)
        return getter(name) if callable(getter) else None
    except Exception:
        return None


AsyncTransport = Callable[
    [str, str, dict[str, str], bytes | None, float], Awaitable[bytes]
]


async def _https_transport(
    method: str,
    url: str,
    headers: dict[str, str],
    body: bytes | None,
    timeout: float,
) -> bytes:
    """Use native Workers fetch in Pyodide, otherwise httpx in local Python."""
    try:
        from workers import fetch as worker_fetch
        from js import Uint8Array
    except ImportError:
        worker_fetch = None

    if worker_fetch is not None:
        try:
            options = {
                "method": method,
                "headers": headers,
                "redirect": "manual",
                "cache": "no-store",
            }
            if body is not None:
                options["body"] = body
            response = await worker_fetch(url, **options)
            if response.status < 200 or response.status >= 300:
                error_body = await response.text()
                error_bytes = error_body.encode("utf-8")
                raise ExnessApiError(
                    f"Exness request failed with HTTP {response.status}.",
                    http_status=response.status,
                    broker_code=_safe_broker_error_code(error_bytes),
                    retry_after_seconds=_safe_retry_after_seconds(
                        _response_header(response, "Retry-After"), error_bytes,
                    ),
                )
            raw_buffer = await response.arrayBuffer()
            return bytes(Uint8Array.new(raw_buffer).to_py())
        except ExnessApiError:
            raise
        except Exception:
            raise ExnessApiError(
                "Exness request failed or timed out; reconcile before retrying."
            ) from None

    try:
        import httpx
    except ImportError:
        raise ExnessApiError("Async HTTP transport dependency is unavailable.") from None

    try:
        async with httpx.AsyncClient(
            timeout=timeout,
            follow_redirects=False,
            trust_env=False,
        ) as client:
            response = await client.request(method, url, headers=headers, content=body)
            if response.status_code < 200 or response.status_code >= 300:
                raise ExnessApiError(
                    f"Exness request failed with HTTP {response.status_code}.",
                    http_status=response.status_code,
                    broker_code=_safe_broker_error_code(response.content),
                    retry_after_seconds=_safe_retry_after_seconds(
                        _response_header(response, "Retry-After"), response.content,
                    ),
                )
            return response.content
    except ExnessApiError:
        raise
    except httpx.RequestError:
        raise ExnessApiError(
            "Exness request failed or timed out; reconcile before retrying."
        ) from None


class AsyncExnessReadOnlyClient:
    """Async equivalent of ExnessReadOnlyClient; GET discovery/account only."""

    def __init__(
        self,
        config: ExnessReadOnlyConfig,
        transport: AsyncTransport = _https_transport,
    ):
        self.config = config
        self._transport = transport
        self._access_point: str | None = None

    async def _get_json(self, host: str, path: str) -> dict:
        headers = await async_signed_get_headers(
            self.config.api_key, self.config.private_key, path
        )
        try:
            raw = await self._transport(
                "GET",
                host + path,
                headers,
                None,
                self.config.timeout_seconds,
            )
            value = json.loads(raw.decode("utf-8"))
        except ExnessApiError:
            raise
        except (UnicodeDecodeError, json.JSONDecodeError, TypeError):
            raise ExnessApiError(
                "Exness returned an invalid JSON response."
            ) from None
        if not isinstance(value, dict):
            raise ExnessApiError("Exness returned an unexpected response shape.")
        return value

    async def discover_access_point(self) -> str:
        path = (
            f"/v1/trading/access-point?account_id={self.config.account_id}"
        )
        result = await self._get_json(self.config.discovery_base_url, path)
        access_point = result.get("access_point")
        if (not isinstance(result.get("account_id"), str)
                or result.get("account_id") != self.config.account_id):
            raise ExnessApiError(
                "Access Point discovery did not confirm the requested account ID."
            )
        if not isinstance(access_point, str):
            raise ExnessApiError(
                "Access Point discovery did not return a valid host."
            )
        try:
            self._access_point = _https_origin(access_point)
        except ValueError:
            raise ExnessApiError(
                "Access Point discovery returned an invalid HTTPS host."
            ) from None
        return self._access_point

    async def read_account(self) -> dict:
        host = self._access_point or await self.discover_access_point()
        path = (
            f"/v1/configuration/accounts/{self.config.account_id}/account"
        )
        return await self._get_json(host, path)

    async def read_trading_snapshot(self) -> dict:
        """Read current open orders, open positions and account state."""
        host = self._access_point or await self.discover_access_point()
        path = f"/v1/trading/accounts/{self.config.account_id}/snapshot"
        return await self._get_json(host, path)

    async def read_deals_history(self, *, from_time: str | None = None,
                                 to_time: str | None = None,
                                 instrument: str | None = None,
                                 limit: int = 200,
                                 cursor: str | None = None) -> dict:
        """Read one bounded page of signed historical deals.

        Exness continuation cursors are opaque and cannot be combined with
        time or instrument filters. The first page carries those filters;
        continuation pages carry only cursor and limit.
        """
        if not isinstance(limit, int) or isinstance(limit, bool) or not 1 <= limit <= 200:
            raise ValueError("Deal history request limit must be between 1 and 200.")
        if cursor is not None:
            if (not isinstance(cursor, str) or not cursor or len(cursor) > 8192
                    or from_time is not None or to_time is not None or instrument is not None):
                raise ValueError("Deal history cursor requests cannot include filters.")
            query_values = {"cursor": cursor, "limit": str(limit)}
        else:
            if (not isinstance(from_time, str) or not from_time
                    or (to_time is not None and not isinstance(to_time, str))
                    or (instrument is not None and (
                        not isinstance(instrument, str) or not instrument or len(instrument) > 11
                    ))):
                raise ValueError("Deal history request parameters are invalid.")
            try:
                start = datetime.fromisoformat(from_time.replace("Z", "+00:00"))
                end = (datetime.fromisoformat(to_time.replace("Z", "+00:00"))
                       if to_time is not None else None)
            except ValueError:
                raise ValueError("Deal history timestamps must be ISO-8601.") from None
            if (start.tzinfo is None or
                    (end is not None and (end.tzinfo is None or end <= start
                                          or end > datetime.now().astimezone()))):
                raise ValueError("Deal history time range is invalid.")
            query_values = {"from": from_time, "limit": str(limit)}
            if instrument is not None:
                query_values["instrument"] = instrument
            if to_time is not None:
                query_values["to"] = to_time
        host = self._access_point or await self.discover_access_point()
        query = urlencode(query_values)
        path = f"/v1/history/accounts/{self.config.account_id}/deals?{query}"
        return await self._get_json(host, path)
