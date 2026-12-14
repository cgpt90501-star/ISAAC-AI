"""Async Exness read-only client for Cloudflare Workers and local CPython.

Cloudflare Python Workers use the platform fetch API through workers-runtime-sdk;
local CPython uses httpx. Redirects are never followed and all reads remain GET.
"""
from __future__ import annotations

import json
from typing import Awaitable, Callable

from exness_api.read_only_client import (
    ExnessApiError,
    ExnessReadOnlyConfig,
    _https_origin,
)
from exness_api.webcrypto_signing import async_signed_get_headers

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
                raise ExnessApiError(
                    f"Exness request failed with HTTP {response.status}."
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
                    f"Exness request failed with HTTP {response.status_code}."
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
