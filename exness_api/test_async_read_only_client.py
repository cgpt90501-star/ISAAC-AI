import asyncio
import unittest

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from exness_api.async_read_only_client import AsyncExnessReadOnlyClient
from exness_api.read_only_client import ExnessApiError, ExnessReadOnlyConfig


class AsyncExnessReadOnlyClientTests(unittest.TestCase):
    def setUp(self):
        self.config = ExnessReadOnlyConfig(
            "test-api-key",
            Ed25519PrivateKey.generate(),
            "123456",
            "https://api.exness.com",
            3.0,
        )

    def test_async_discovery_then_account_read_uses_signed_get_only(self):
        async def scenario():
            calls = []

            async def transport(method, url, headers, body, timeout):
                calls.append((method, url, headers, body, timeout))
                self.assertIn("EXN-SIGN", headers)
                self.assertIn("EXN-DATA", headers)
                if "access-point?" in url:
                    return b'{"access_point":"https://ap-f0933b56.exness.com","account_id":"123456"}'
                return b'{"account_id":"123456","currency":"USD"}'

            client = AsyncExnessReadOnlyClient(self.config, transport)
            account = await client.read_account()
            self.assertEqual(account["account_id"], "123456")
            self.assertEqual(len(calls), 2)
            self.assertTrue(all(c[0] == "GET" and c[3] is None for c in calls))
            self.assertTrue(all(c[4] == 3.0 for c in calls))
            self.assertIn("api.exness.com/v1/trading/access-point?", calls[0][1])
            self.assertIn("ap-f0933b56.exness.com/v1/configuration/accounts/123456/account", calls[1][1])

        asyncio.run(scenario())

    def test_invalid_access_point_fails_closed(self):
        async def scenario():
            async def transport(*args):
                return b'{"access_point":"https://attacker.example"}'

            client = AsyncExnessReadOnlyClient(self.config, transport)
            with self.assertRaises(ExnessApiError):
                await client.discover_access_point()

        asyncio.run(scenario())

    def test_discovery_rejects_mismatched_account_id(self):
        async def scenario():
            async def transport(*args):
                return b'{"access_point":"https://ap-f0933b56.exness.com","account_id":"999999"}'

            client = AsyncExnessReadOnlyClient(self.config, transport)
            with self.assertRaises(ExnessApiError):
                await client.discover_access_point()

        asyncio.run(scenario())

    def test_invalid_json_fails_closed(self):
        async def scenario():
            async def transport(*args):
                return b"not-json"

            client = AsyncExnessReadOnlyClient(self.config, transport)
            with self.assertRaises(ExnessApiError):
                await client.discover_access_point()

        asyncio.run(scenario())

    def test_signed_deal_history_uses_authenticated_get_and_bounded_query(self):
        async def scenario():
            calls = []

            async def transport(method, url, headers, body, timeout):
                calls.append((method, url, headers, body))
                self.assertIn("EXN-SIGN", headers)
                self.assertIn("EXN-DATA", headers)
                if "access-point?" in url:
                    return b'{"access_point":"https://ap-f0933b56.exness.com","account_id":"123456"}'
                return b'{"items":[{"event_time":"2026-12-18T10:00:00Z","deal":{"position_id":"123","instrument":"EURUSD","type":"close"}}],"next_cursor":null}'

            client = AsyncExnessReadOnlyClient(self.config, transport)
            result = await client.read_deals_history(
                from_time="2026-12-11T00:00:00Z", instrument="EURUSD", limit=200,
            )
            self.assertEqual(len(result["items"]), 1)
            self.assertEqual(len(calls), 2)
            self.assertTrue(all(call[0] == "GET" and call[3] is None for call in calls))
            self.assertIn("/v1/history/accounts/123456/deals?", calls[1][1])
            self.assertIn("instrument=EURUSD", calls[1][1])
            self.assertIn("limit=200", calls[1][1])

        asyncio.run(scenario())

    def test_deal_history_cursor_request_uses_only_cursor_and_limit(self):
        async def scenario():
            calls = []

            async def transport(method, url, headers, body, timeout):
                calls.append((method, url, headers, body))
                if "access-point?" in url:
                    return b'{"access_point":"https://ap-f0933b56.exness.com","account_id":"123456"}'
                return b'{"items":[],"has_more":false}'

            client = AsyncExnessReadOnlyClient(self.config, transport)
            await client.read_deals_history(cursor="opaque cursor + token", limit=200)
            request_url = calls[-1][1]
            self.assertIn("cursor=opaque+cursor+%2B+token", request_url)
            self.assertIn("limit=200", request_url)
            self.assertNotIn("from=", request_url)
            self.assertNotIn("instrument=", request_url)
            with self.assertRaises(ValueError):
                await client.read_deals_history(
                    cursor="opaque", from_time="2026-12-11T00:00:00Z",
                )

        asyncio.run(scenario())

    def test_deal_history_rejects_invalid_range_and_limit(self):
        async def scenario():
            client = AsyncExnessReadOnlyClient(self.config)
            with self.assertRaises(ValueError):
                await client.read_deals_history(
                    from_time="not-a-date", instrument="EURUSD", limit=200,
                )
            with self.assertRaises(ValueError):
                await client.read_deals_history(
                    from_time="2026-12-11T00:00:00Z", instrument="EURUSD", limit=201,
                )

        asyncio.run(scenario())

    def test_no_order_methods_are_exposed(self):
        client = AsyncExnessReadOnlyClient(self.config)
        self.assertFalse(hasattr(client, "place_order"))
        self.assertFalse(hasattr(client, "modify_order"))
        self.assertFalse(hasattr(client, "close_position"))


if __name__ == "__main__":
    unittest.main()
