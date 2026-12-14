"""Authenticated normalized economic-calendar fetcher for the trusted backend."""
from __future__ import annotations

import json
from urllib.parse import urlsplit

from exness_api.economic_calendar import EconomicCalendarGate


class CalendarProviderError(RuntimeError):
    """Sanitized provider transport or configuration failure."""


def _validate_provider_config(url, token, source):
    clean_url = url.strip() if isinstance(url, str) else ""
    parsed = urlsplit(clean_url)
    if (parsed.scheme != "https" or not parsed.hostname or parsed.username
            or parsed.password or parsed.fragment):
        raise CalendarProviderError("Economic calendar endpoint must be a valid HTTPS URL.")
    if (not isinstance(token, str) or len(token) < 16 or len(token) > 512
            or any(ch.isspace() for ch in token)):
        raise CalendarProviderError("Economic calendar authentication is not configured.")
    if not isinstance(source, str) or not source.strip() or len(source) > 128:
        raise CalendarProviderError("Economic calendar provider identity is not configured.")
    return clean_url, token, source.strip()


async def _fetch_normalized_payload(url, token):
    headers = {"Authorization": f"Bearer {token}", "Accept": "application/json"}
    try:
        from workers import fetch as worker_fetch
    except ImportError:
        worker_fetch = None

    if worker_fetch is not None:
        try:
            response = await worker_fetch(
                url,
                method="GET",
                headers=headers,
                redirect="manual",
                cache="no-store",
            )
            if response.status != 200:
                raise CalendarProviderError("Economic calendar provider returned a non-success status.")
            raw = await response.text()
            if len(raw.encode("utf-8")) > 1_048_576:
                raise CalendarProviderError("Economic calendar response exceeded the safety limit.")
            payload = json.loads(raw)
        except CalendarProviderError:
            raise
        except Exception:
            raise CalendarProviderError("Economic calendar provider could not be reached.") from None
    else:
        try:
            import httpx
            async with httpx.AsyncClient(
                timeout=8.0, follow_redirects=False, trust_env=False,
            ) as client:
                response = await client.get(url, headers=headers)
                if response.status_code != 200:
                    raise CalendarProviderError(
                        "Economic calendar provider returned a non-success status."
                    )
                if len(response.content) > 1_048_576:
                    raise CalendarProviderError(
                        "Economic calendar response exceeded the safety limit."
                    )
                payload = response.json()
        except CalendarProviderError:
            raise
        except Exception:
            raise CalendarProviderError("Economic calendar provider could not be reached.") from None

    if not isinstance(payload, dict):
        raise CalendarProviderError("Economic calendar provider returned an invalid payload.")
    return payload


class TrustedEconomicCalendar:
    """Reads a normalized provider feed and derives the EUR/USD blackout result."""

    def __init__(self, *, url, token, source):
        self.url, self.token, self.source = _validate_provider_config(url, token, source)

    async def clearance(self, *, now_ms):
        async def fetch_payload():
            return await _fetch_normalized_payload(self.url, self.token)

        gate = EconomicCalendarGate(fetch_payload, source=self.source)
        try:
            return await gate.clearance(now_ms=now_ms)
        except Exception:
            raise CalendarProviderError(
                "Economic calendar clearance is unavailable; no-trade required."
            ) from None
