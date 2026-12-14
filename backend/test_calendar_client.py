import unittest

from backend.calendar_client import CalendarProviderError, TrustedEconomicCalendar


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


if __name__ == "__main__":
    unittest.main()
