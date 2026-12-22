import unittest

from exness_api.economic_calendar import (
    CalendarEvidenceError,
    EconomicCalendarGate,
    validate_calendar_clearance,
)


class EconomicCalendarTests(unittest.IsolatedAsyncioTestCase):
    NOW = 1_800_000_000_000

    def payload(self, events=()):
        return {
            "source": "trusted-calendar",
            "fetched_at_ms": self.NOW - 30_000,
            "coverage_start_ms": self.NOW - 3_600_000,
            "coverage_end_ms": self.NOW + 86_400_000,
            "events": list(events),
        }

    def event(self, event_id="event-1", currency="EUR", impact="high", minutes=90):
        return {
            "event_id": event_id,
            "currency": currency,
            "impact": impact,
            "scheduled_at_ms": self.NOW + minutes * 60_000,
            "title": "Central bank announcement",
        }

    def test_clear_requires_fresh_complete_provider_coverage(self):
        result = validate_calendar_clearance(
            self.payload([self.event(impact="low")]),
            now_ms=self.NOW,
            expected_source="trusted-calendar",
        )
        self.assertEqual(result["status"], "clear")
        self.assertEqual(result["blocking_events"], [])
        self.assertEqual(result["fetched_at_ms"], self.NOW - 30_000)
        self.assertEqual(result["events"], self.payload([self.event(impact="low")])["events"])
        revalidated = validate_calendar_clearance(
            result, now_ms=self.NOW, expected_source="trusted-calendar",
        )
        self.assertEqual(revalidated["status"], "clear")

    def test_high_and_medium_impact_events_apply_distinct_blackouts(self):
        high = validate_calendar_clearance(
            self.payload([self.event(minutes=20)]),
            now_ms=self.NOW, expected_source="trusted-calendar",
        )
        medium = validate_calendar_clearance(
            self.payload([self.event(impact="medium", minutes=10)]),
            now_ms=self.NOW, expected_source="trusted-calendar",
        )
        self.assertEqual(high["status"], "blocked")
        self.assertEqual(medium["status"], "blocked")

    def test_unrelated_currency_does_not_block_eurusd(self):
        result = validate_calendar_clearance(
            self.payload([self.event(currency="GBP", minutes=1)]),
            now_ms=self.NOW, expected_source="trusted-calendar",
        )
        self.assertEqual(result["status"], "clear")
        self.assertEqual(result["relevant_event_count"], 0)

    def test_stale_future_dated_or_short_coverage_is_rejected(self):
        for patch in (
            {"fetched_at_ms": self.NOW - 300_001},
            {"fetched_at_ms": self.NOW + 1},
            {"coverage_end_ms": self.NOW + 86_399_999},
            {"coverage_start_ms": self.NOW - 3_599_999},
        ):
            data = {**self.payload(), **patch}
            with self.subTest(patch=patch), self.assertRaises(CalendarEvidenceError):
                validate_calendar_clearance(
                    data, now_ms=self.NOW, expected_source="trusted-calendar",
                )

    def test_source_mismatch_and_malformed_or_duplicate_events_fail_closed(self):
        cases = (
            ({**self.payload(), "source": "other"}, "trusted-calendar"),
            (self.payload([self.event(), self.event()]), "trusted-calendar"),
            (self.payload([{"event_id": "x", "currency": "EUR"}]), "trusted-calendar"),
        )
        for data, source in cases:
            with self.subTest(data=data), self.assertRaises(CalendarEvidenceError):
                validate_calendar_clearance(data, now_ms=self.NOW, expected_source=source)

    async def test_gate_requires_fetcher_and_wraps_provider_failure(self):
        gate = EconomicCalendarGate(lambda: self.payload(), source="trusted-calendar")
        result = await gate.clearance(now_ms=self.NOW)
        self.assertEqual(result["status"], "clear")

        async def fail():
            raise RuntimeError("secret provider detail")

        broken = EconomicCalendarGate(fail, source="trusted-calendar")
        with self.assertRaisesRegex(CalendarEvidenceError, "no-trade required"):
            await broken.clearance(now_ms=self.NOW)


if __name__ == "__main__":
    unittest.main()
