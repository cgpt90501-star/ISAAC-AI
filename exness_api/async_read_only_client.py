"""Async Exness read-only client for runtimes without blocking urllib transports.

The signing format and validation rules are shared with read_only_client.py.
This client exposes discovery and account reads only; it has no order methods.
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
    """Use httpx's async transport; redirects are deliberately disabled."""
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
