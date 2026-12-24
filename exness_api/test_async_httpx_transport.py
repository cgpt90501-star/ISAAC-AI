import asyncio
import unittest
from unittest.mock import patch

import httpx

from exness_api.async_read_only_client import _https_transport
from exness_api.read_only_client import ExnessApiError


class _FakeResponse:
    def __init__(self, status_code, content=b'{"ok":true}', headers=None):
        self.status_code = status_code
        self.content = content
        self.headers = headers or {}


class _FakeAsyncClient:
    instances = []
    response = _FakeResponse(200)

    def __init__(self, **kwargs):
        self.kwargs = kwargs
        self.calls = []
        self.__class__.instances.append(self)

    async def __aenter__(self):
        return self

    async def __aexit__(self, *args):
        return False

    async def request(self, method, url, **kwargs):
        self.calls.append((method, url, kwargs))
        return self.response


class AsyncHttpxTransportTests(unittest.TestCase):
    def setUp(self):
        _FakeAsyncClient.instances.clear()
        _FakeAsyncClient.response = _FakeResponse(200)

    def test_uses_async_client_without_redirects_or_environment_proxy(self):
        async def scenario():
            with patch.object(httpx, "AsyncClient", _FakeAsyncClient):
                body = await _https_transport(
                    "GET",
                    "https://account.example/v1/account",
                    {"EXN-SIGN": "test-signature"},
                    None,
                    4.0,
                )
            self.assertEqual(body, b'{"ok":true}')
            client = _FakeAsyncClient.instances[-1]
            self.assertFalse(client.kwargs["follow_redirects"])
            self.assertFalse(client.kwargs["trust_env"])
            self.assertEqual(client.calls[0][0], "GET")
            self.assertIsNone(client.calls[0][2]["content"])
            self.assertEqual(client.kwargs["timeout"], 4.0)

        asyncio.run(scenario())

    def test_non_2xx_status_is_sanitized(self):
        async def scenario():
            _FakeAsyncClient.response = _FakeResponse(
                429, b'{"code":1003,"error_message":"private upstream detail","retry_after":37}'
            )
            with patch.object(httpx, "AsyncClient", _FakeAsyncClient):
                with self.assertRaises(ExnessApiError) as raised:
                    await _https_transport(
                        "GET", "https://account.example/path",
                        {"EXN-SIGN": "secret"}, None, 2.0
                    )
            self.assertIn("HTTP 429", str(raised.exception))
            self.assertEqual(raised.exception.http_status, 429)
            self.assertEqual(raised.exception.broker_code, 1003)
            self.assertEqual(raised.exception.retry_after_seconds, 37)
            self.assertNotIn("private upstream detail", str(raised.exception))
            self.assertNotIn("secret", str(raised.exception))

        asyncio.run(scenario())

    def test_httpx_network_error_is_sanitized(self):
        class BrokenClient(_FakeAsyncClient):
            async def request(self, *args, **kwargs):
                raise httpx.ConnectError("private-url-and-headers")

        async def scenario():
            with patch.object(httpx, "AsyncClient", BrokenClient):
                with self.assertRaises(ExnessApiError) as raised:
                    await _https_transport(
                        "GET", "https://account.example/path",
                        {"EXN-SIGN": "secret"}, None, 2.0
                    )
            self.assertNotIn("private-url", str(raised.exception))
            self.assertNotIn("secret", str(raised.exception))

        asyncio.run(scenario())


if __name__ == "__main__":
    unittest.main()
