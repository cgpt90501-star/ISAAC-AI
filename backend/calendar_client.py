"""Economic-calendar adapters: paid normalized feed and a no-key public fallback.

The public adapter uses ShowMyTrades' EUR/USD high/medium-impact feed. It has
no API key or subscription requirement. Because it is a third-party feed with
no SLA, every response is strictly checked and any uncertainty means NO TRADE.
"""
from __future__ import annotations

import json
from datetime import datetime
from urllib.parse import urlsplit

from exness_api.economic_calendar import EconomicCalendarGate


class CalendarProviderError(RuntimeError):
    """Sanitized provider transport or configuration failure."""


PUBLIC_CALENDAR_SOURCE = "showmytrades-free-public"
PUBLIC_CALENDAR_URL = (
    "https://showmytrades.com/api/public/calendar/v1"
    "?currency=EUR%2CUSD&impact=high%2Cmedium&days=2&format=json"
)
PUBLIC_CALENDAR_MAX_AGE_MS = 15 * 60 * 1000
PUBLIC_CLOCK_MAX_SKEW_MS = 5 * 60 * 1000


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


async def _fetch_json(url, token=None):
    headers = {"Accept": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    try:
        from workers import fetch as worker_fetch
    except ImportError:
        worker_fetch = None

    if worker_fetch is not None:
        try:
            response = await worker_fetch(
                url, method="GET", headers=headers,
                redirect="manual", cache="no-store",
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


async def _fetch_normalized_payload(url, token):
    return await _fetch_json(url, token)


def _utc_iso_ms(value, field):
    if not isinstance(value, str) or not value.strip():
        raise CalendarProviderError(f"Economic calendar {field} is missing.")
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
        if parsed.tzinfo is None:
            raise ValueError("timezone required")
        return int(parsed.timestamp() * 1000)
    except (TypeError, ValueError, OverflowError):
        raise CalendarProviderError(f"Economic calendar {field} is invalid.") from None


def normalize_public_calendar(payload, *, now_ms):
    """Convert the documented public JSON format to ISAAC's strict schema.

    The feed's server clock must be current, the calendar body no older than
    15 minutes, and every EUR/USD event must have corroborated timing. A
    tentative, single-source, disputed, duplicated or malformed event blocks
    clearance rather than being silently ignored.
    """
    if not isinstance(payload, dict):
        raise CalendarProviderError("Economic calendar response is invalid.")
    server_time = payload.get("server_time")
    if (not isinstance(server_time, int) or isinstance(server_time, bool)
            or server_time <= 0):
        raise CalendarProviderError("Economic calendar server clock is missing.")
    server_ms = server_time * 1000
    if (server_ms > now_ms + 60_000
            or now_ms - server_ms > PUBLIC_CLOCK_MAX_SKEW_MS):
        raise CalendarProviderError("Economic calendar server clock is stale or inconsistent.")

    generated_ms = _utc_iso_ms(payload.get("generated_at"), "generation time")
    if (generated_ms > server_ms
            or server_ms - generated_ms > PUBLIC_CALENDAR_MAX_AGE_MS
            or now_ms - generated_ms > PUBLIC_CALENDAR_MAX_AGE_MS):
        raise CalendarProviderError("Economic calendar schedule is stale; no-trade required.")

    coverage_start = _utc_iso_ms(payload.get("from"), "coverage start")
    coverage_end = _utc_iso_ms(payload.get("to"), "coverage end")
    raw_events = payload.get("events")
    count = payload.get("count")
    if (not isinstance(raw_events, list) or len(raw_events) > 500
            or not isinstance(count, int) or isinstance(count, bool)
            or count < 1 or count != len(raw_events)):
        raise CalendarProviderError("Economic calendar event list is incomplete or invalid.")

    events = []
    seen = set()
    for item in raw_events:
        if not isinstance(item, dict):
            raise CalendarProviderError("Economic calendar contains a malformed event.")
        event_id = item.get("id")
        currency = item.get("currency")
        impact = item.get("impact")
        title = item.get("title")
        timestamp = item.get("ts")
        confidence = item.get("confidence")
        status = item.get("status")
        if (not isinstance(event_id, str) or not event_id.strip() or len(event_id) > 128
                or event_id in seen or currency not in {"EUR", "USD"}
                or impact not in {"high", "medium", "low"}
                or not isinstance(title, str) or not title.strip() or len(title) > 256
                or not isinstance(timestamp, int) or isinstance(timestamp, bool) or timestamp <= 0
                or confidence not in {"official", "sources_agree"}
                or status not in {"scheduled", "moved"}):
            raise CalendarProviderError(
                "Economic calendar contains an uncorroborated or invalid EUR/USD event."
            )
        event_ms = timestamp * 1000
        if item.get("time") and abs(_utc_iso_ms(item["time"], "event time") - event_ms) > 1000:
            raise CalendarProviderError("Economic calendar event timestamp fields disagree.")
        if event_ms < coverage_start or event_ms > coverage_end:
            raise CalendarProviderError("Economic calendar event falls outside its coverage.")
        seen.add(event_id)
        events.append({
            "event_id": event_id,
            "currency": currency,
            "impact": impact,
            "scheduled_at_ms": event_ms,
            "title": title.strip(),
        })

    return {
        "source": PUBLIC_CALENDAR_SOURCE,
        "fetched_at_ms": generated_ms,
        "coverage_start_ms": coverage_start,
        "coverage_end_ms": coverage_end,
        "events": events,
    }


class PublicEconomicCalendar:
    """No-key EUR/USD economic calendar; unavailable or stale means NO TRADE."""

    async def clearance(self, *, now_ms):
        async def fetch_payload():
            raw = await _fetch_json(PUBLIC_CALENDAR_URL)
            return normalize_public_calendar(raw, now_ms=now_ms)

        gate = EconomicCalendarGate(\n            fetch_payload, source=PUBLIC_CALENDAR_SOURCE,\n            max_age_ms=PUBLIC_CALENDAR_MAX_AGE_MS,\n        )
        try:
            return await gate.clearance(now_ms=now_ms)
        except Exception:
            raise CalendarProviderError(
                "Free economic calendar clearance is unavailable; no-trade required."
            ) from None


class TrustedEconomicCalendar:
    """Reads a separately configured authenticated normalized calendar feed."""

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
