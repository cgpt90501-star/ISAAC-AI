import unittest
from datetime import datetime, timezone
from unittest.mock import AsyncMock, patch

from backend.calendar_client import (
    CalendarProviderError, PublicEconomicCalendar, PUBLIC_CALENDAR_SOURCE,
    PUBLIC_CALENDAR_URL, TrustedEconomicCalendar, normalize_public_calendar,
)


NOW = 1_800_000_000_000


def _iso(timestamp_ms):
    return datetime.fromtimestamp(timestamp_ms / 1000, timezone.utc).isoformat().replace("+00:00", "Z")


def _public_payload(*, generated_at_ms=NOW, confidence="sources_agree", status="scheduled"):
    event_ms = NOW + 2 * 60 * 60 * 1000
    return {
        "server_time": NOW // 1000,
        "generated_at": _iso(generated_at_ms),
        "from": _iso(NOW - 6 * 60 * 60 * 1000),
        "to": _iso(NOW + 2 * 24 * 60 * 60 * 1000),
        "count": 1,
        "events": [{
            "ts": event_ms // 1000,
            "time": _iso(event_ms),
            "currency": "USD",
            "impact": "high",
            "title": "US inflation release",
            "id": "usd-cpi.20300101T1200",
            "status": status,
            "confidence": confidence,
        }],
    }


class TrustedEconomicCalendarConfigTests(unittest.TestCase):
    def test_requires_https_endpoint_token_and_source(self):
        with self.assertRaises(CalendarProviderError):
            TrustedEconomicCalendar(
                url="http://calendar.example.test/feed",
                token="a-long-enough-test-token",
                source="provider",
            )
        with self.assertRaises(CalendarProviderError):
            TrustedEconomicCalendar(
                url="https://calendar.example.test/feed",
                token="short",
                source="provider",
            )
        with self.assertRaises(CalendarProviderError):
            TrustedEconomicCalendar(
                url="https://calendar.example.test/feed",
                token="a-long-enough-test-token",
                source="",
            )

    def test_rejects_url_credentials_and_fragments(self):
        for url in (
            "https://user:password@calendar.example.test/feed",
            "https://calendar.example.test/feed#fragment",
        ):
            with self.subTest(url=url), self.assertRaises(CalendarProviderError):
                TrustedEconomicCalendar(
                    url=url,
                    token="a-long-enough-test-token",
                    source="provider",
                )


class PublicEconomicCalendarTests(unittest.IsolatedAsyncioTestCase):
    def test_normalizes_corroborated_eur_usd_feed(self):
        normalized = normalize_public_calendar(_public_payload(), now_ms=NOW)
        self.assertEqual(normalized["source"], PUBLIC_CALENDAR_SOURCE)
        self.assertEqual(normalized["fetched_at_ms"], NOW)
        self.assertEqual(len(normalized["events"]), 1)
        self.assertEqual(normalized["events"][0]["currency"], "USD")
        self.assertEqual(normalized["events"][0]["impact"], "high")

    def test_rejects_stale_or_unreliable_public_calendar(self):
        cases = (
            {"generated_at_ms": NOW - 16 * 60 * 1000},
            {"confidence": "single_source"},
            {"confidence": "sources_disagree"},
            {"status": "tentative"},
        )
        for patch_values in cases:
            with self.subTest(patch_values=patch_values):
                with self.assertRaises(CalendarProviderError):
                    normalize_public_calendar(_public_payload(**patch_values), now_ms=NOW)

    def test_rejects_empty_public_feed(self):
        payload = _public_payload()
        payload["events"] = []
        payload["count"] = 0
        with self.assertRaises(CalendarProviderError):
            normalize_public_calendar(payload, now_ms=NOW)

    def test_rejects_disagreeing_event_timestamps_and_duplicate_ids(self):
        payload = _public_payload()
        payload["events"][0]["time"] = _iso(NOW + 3 * 60 * 60 * 1000)
        with self.assertRaises(CalendarProviderError):
            normalize_public_calendar(payload, now_ms=NOW)

        payload = _public_payload()
        payload["events"].append(dict(payload["events"][0]))
        payload["count"] = 2
        with self.assertRaises(CalendarProviderError):
            normalize_public_calendar(payload, now_ms=NOW)

    async def test_public_provider_needs_no_token_and_uses_strict_blackout_gate(self):
        payload = _public_payload()
        with patch(
            "backend.calendar_client._fetch_json",
            new=AsyncMock(return_value=payload),
        ) as fetch:
            result = await PublicEconomicCalendar().clearance(now_ms=NOW)
        fetch.assert_awaited_once_with(PUBLIC_CALENDAR_URL)
        self.assertEqual(result["source"], PUBLIC_CALENDAR_SOURCE)
        self.assertEqual(result["status"], "clear")

    async def test_high_impact_event_inside_blackout_blocks_trading(self):
        payload = _public_payload()
        event_ms = NOW + 10 * 60 * 1000
        payload["events"][0]["ts"] = event_ms // 1000
        payload["events"][0]["time"] = _iso(event_ms)
        with patch(
            "backend.calendar_client._fetch_json",
            new=AsyncMock(return_value=payload),
        ):
            result = await PublicEconomicCalendar().clearance(now_ms=NOW)
        self.assertEqual(result["status"], "blocked")
        self.assertEqual(len(result["blocking_events"]), 1)


if __name__ == "__main__":
    unittest.main()
