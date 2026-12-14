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
            "https://gateway.example",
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
                    return b'{"access_point":"https://account.example","account_id":"123456"}'
                return b'{"account_id":"123456","currency":"USD"}'

            client = AsyncExnessReadOnlyClient(self.config, transport)
            account = await client.read_account()
            self.assertEqual(account["account_id"], "123456")
            self.assertEqual(len(calls), 2)
            self.assertTrue(all(c[0] == "GET" and c[3] is None for c in calls))
            self.assertTrue(all(c[4] == 3.0 for c in calls))
            self.assertIn("gateway.example/v1/trading/access-point?", calls[0][1])
            self.assertIn("account.example/v1/configuration/accounts/123456/account", calls[1][1])

        asyncio.run(scenario())

    def test_invalid_access_point_fails_closed(self):
        async def scenario():
            async def transport(*args):
                return b'{"access_point":"http://unsafe.example"}'

            client = AsyncExnessReadOnlyClient(self.config, transport)
            with self.assertRaises(ExnessApiError):
                await client.discover_access_point()

        asyncio.run(scenario())

    def test_discovery_rejects_mismatched_account_id(self):
        async def scenario():
            async def transport(*args):
                return b'{"access_point":"https://account.example","account_id":"999999"}'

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

    def test_no_order_methods_are_exposed(self):
        client = AsyncExnessReadOnlyClient(self.config)
        self.assertFalse(hasattr(client, "place_order"))
        self.assertFalse(hasattr(client, "modify_order"))
        self.assertFalse(hasattr(client, "close_position"))


if __name__ == "__main__":
    unittest.main()
