"""Strict economic-calendar evidence validation for EURUSD trading gates.

The provider-specific HTTP adapter is intentionally injected. A missing,
stale, incomplete, or malformed calendar can never produce a clear result.
The normalized payload contract is documented in this module's docstring.
"""
from __future__ import annotations


CURRENCIES = {"EUR", "USD"}
IMPACTS = {"low", "medium", "high"}
MAX_AGE_MS = 300_000
REQUIRED_LOOKAHEAD_MS = 86_400_000
REQUIRED_LOOKBACK_MS = 3_600_000


class CalendarEvidenceError(ValueError):
    """Economic calendar evidence is incomplete, stale, or invalid."""


def _timestamp_ms(value, field):
    if not isinstance(value, int) or isinstance(value, bool) or value <= 0:
        raise CalendarEvidenceError(f"Calendar {field} must be a positive UTC millisecond timestamp.")
    return value


def validate_calendar_clearance(payload, *, now_ms, expected_source,
                                 high_impact_minutes=30, medium_impact_minutes=15,
                                 max_age_ms=MAX_AGE_MS):
    """Validate normalized calendar data and derive a fail-closed EUR/USD blackout.

    Provider payload schema:
      source: stable provider identifier
      fetched_at_ms, coverage_start_ms, coverage_end_ms: UTC milliseconds
      events: [{event_id, currency, impact, scheduled_at_ms, title}]

    High-impact EUR/USD events block a 30-minute window on either side;
    medium-impact events block a 15-minute window. Low-impact and unrelated
    currencies are retained for audit but do not trigger this baseline gate.
    """
    if not isinstance(now_ms, int) or isinstance(now_ms, bool) or now_ms <= 0:
        raise CalendarEvidenceError("A trusted current timestamp is required.")
    if not isinstance(expected_source, str) or not expected_source.strip():
        raise CalendarEvidenceError("A configured calendar provider identity is required.")
    if not isinstance(payload, dict) or payload.get("source") != expected_source:
        raise CalendarEvidenceError("Calendar provider identity does not match configuration.")
    if (not isinstance(max_age_ms, int) or isinstance(max_age_ms, bool)
            or not 1 <= max_age_ms <= 3_600_000):
        raise CalendarEvidenceError("Economic calendar freshness policy is invalid.")
    fetched = _timestamp_ms(payload.get("fetched_at_ms"), "fetch time")
    coverage_start = _timestamp_ms(payload.get("coverage_start_ms"), "coverage start")
    coverage_end = _timestamp_ms(payload.get("coverage_end_ms"), "coverage end")
    if fetched > now_ms or now_ms - fetched > max_age_ms:
        raise CalendarEvidenceError("Economic calendar data is future-dated or stale.")
    if coverage_start > now_ms - REQUIRED_LOOKBACK_MS:
        raise CalendarEvidenceError("Economic calendar does not cover the recent past.")
    if coverage_end < now_ms + REQUIRED_LOOKAHEAD_MS:
        raise CalendarEvidenceError("Economic calendar does not cover the required forward window.")
    if coverage_start >= coverage_end:
        raise CalendarEvidenceError("Economic calendar coverage interval is invalid.")
    if (not isinstance(high_impact_minutes, int) or isinstance(high_impact_minutes, bool)
            or not 1 <= high_impact_minutes <= 180
            or not isinstance(medium_impact_minutes, int) or isinstance(medium_impact_minutes, bool)
            or not 1 <= medium_impact_minutes <= high_impact_minutes):
        raise CalendarEvidenceError("Economic-news blackout policy is invalid.")

    events = payload.get("events")
    if not isinstance(events, list) or len(events) > 500:
        raise CalendarEvidenceError("Economic calendar events are missing or exceed the safety limit.")
    seen = set()
    blocked = []
    relevant = 0
    for event in events:
        if not isinstance(event, dict):
            raise CalendarEvidenceError("Economic calendar contains a malformed event.")
        event_id = event.get("event_id")
        currency = event.get("currency")
        impact = event.get("impact")
        scheduled = _timestamp_ms(event.get("scheduled_at_ms"), "event time")
        title = event.get("title")
        if (not isinstance(event_id, str) or not event_id.strip() or len(event_id) > 128
                or event_id in seen or not isinstance(currency, str)
                or len(currency) != 3 or not currency.isalpha() or currency != currency.upper()
                or impact not in IMPACTS or not isinstance(title, str)
                or not title.strip() or len(title) > 256):
            raise CalendarEvidenceError("Economic calendar event fields are invalid or duplicated.")
        seen.add(event_id)
        if scheduled < coverage_start or scheduled > coverage_end:
            raise CalendarEvidenceError("Economic event falls outside the declared coverage interval.")
        if currency not in CURRENCIES:
            continue
        relevant += 1
        window_minutes = high_impact_minutes if impact == "high" else (
            medium_impact_minutes if impact == "medium" else 0
        )
        if window_minutes and abs(scheduled - now_ms) <= window_minutes * 60_000:
            blocked.append({
                "event_id": event_id, "currency": currency,
                "impact": impact, "scheduled_at_ms": scheduled,
            })

    if blocked:
        return {
            "status": "blocked", "source": expected_source,
            "checked_at_ms": fetched, "coverage_start_ms": coverage_start,
            "coverage_end_ms": coverage_end, "relevant_event_count": relevant,
            "blocking_events": blocked,
            "fetched_at_ms": fetched, "events": events,
        }
    return {
        "status": "clear", "source": expected_source,
        "checked_at_ms": fetched, "coverage_start_ms": coverage_start,
        "coverage_end_ms": coverage_end, "relevant_event_count": relevant,
        "blocking_events": [],
        "fetched_at_ms": fetched, "events": events,
    }


class EconomicCalendarGate:
    """Provider-neutral adapter around an injected authenticated async fetcher."""

    def __init__(self, fetch_payload, *, source, max_age_ms=MAX_AGE_MS):
        if not callable(fetch_payload):
            raise ValueError("An authenticated economic-calendar fetcher is required.")
        if not isinstance(source, str) or not source.strip():
            raise ValueError("A stable configured calendar source is required.")
        if (not isinstance(max_age_ms, int) or isinstance(max_age_ms, bool)
                or not 1 <= max_age_ms <= 3_600_000):
            raise ValueError("A valid calendar freshness limit is required.")
        self.fetch_payload = fetch_payload
        self.source = source
        self.max_age_ms = max_age_ms

    async def clearance(self, *, now_ms):
        try:
            payload = self.fetch_payload()
            if hasattr(payload, "__await__"):
                payload = await payload
            return validate_calendar_clearance(
                payload, now_ms=now_ms, expected_source=self.source,
                max_age_ms=self.max_age_ms,
            )
        except CalendarEvidenceError:
            raise
        except Exception:
            raise CalendarEvidenceError(
                "Configured economic calendar could not be retrieved; no-trade required."
            ) from None
