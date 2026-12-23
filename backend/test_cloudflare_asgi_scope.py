"""Cloudflare-style ASGI binding smoke tests with fake secrets only.

These tests exercise the request.scope["env"] integration through the actual
FastAPI ASGI app. They do not start the Cloudflare runtime or contact Exness.
"""
import asyncio
import unittest
import sys
from types import ModuleType
from unittest.mock import patch

import httpx
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from backend.app import app


TOKEN = "fake-cloudflare-token-long-enough-for-unit-tests"


def _fake_bindings():
    key = Ed25519PrivateKey.generate()
    private_pem = key.private_bytes(
        serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,
        serialization.NoEncryption(),
    ).decode("ascii")
    return {
        "ISAAC_WORKER_NAME": "isaac-exness-diagnostics",
        "ISAAC_WORKER_MODE": "READ_ONLY_DEMO_DIAGNOSTICS",
        "ISAAC_DIAGNOSTIC_TOKEN": TOKEN,
        "EXN_API_KEY": "fake-api-key",
        "EXN_PRIVATE_KEY": private_pem,
        "EXN_ACCOUNT_ID": "123456789",
        "EXN_DEMO_ACCOUNT_ID": "123456789",
        "EXN_DISCOVERY_BASE_URL": "https://test-gateway.exness.com",
        "UNRELATED_SECRET": "must-never-be-copied",
    }


class _FakeJournalStub:
    async def health(self):
        return {"ready": True, "storage": "SQLITE", "mode": "DEMO_ONLY"}


class _FakeJournalNamespace:
    def idFromName(self, name):
        return name

    def get(self, object_id):
        return _FakeJournalStub()


class _CloudflareScope:
    def __init__(self, bindings):
        for name, value in bindings.items():
            setattr(self, name, value)


class CloudflareAsgiBindingSmokeTests(unittest.TestCase):
    def request(self, method, path, bindings, **kwargs):
        async def scenario():
            async def cloudflare_style_app(scope, receive, send):
                if scope["type"] == "http":
                    scope = dict(scope)
                    scope["env"] = _CloudflareScope(bindings)
                await app(scope, receive, send)

            transport = httpx.ASGITransport(app=cloudflare_style_app)
            async with httpx.AsyncClient(
                transport=transport, base_url="https://isaac-worker.test"
            ) as client:
                return await client.request(method, path, **kwargs)

        return asyncio.run(scenario())

    def test_health_reads_fake_cloudflare_bindings(self):
        response = self.request("GET", "/health", _fake_bindings())
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["status"], "configured")
        self.assertNotIn("fake-api-key", response.text)
        self.assertNotIn(TOKEN, response.text)

    def test_authenticated_status_uses_cloudflare_scope_environment(self):
        response = self.request(
            "GET",
            "/v1/status",
            _fake_bindings(),
            headers={"Authorization": f"Bearer {TOKEN}"},
        )
        self.assertEqual(response.status_code, 200)
        payload = response.json()
        self.assertTrue(payload["backend_configured"])
        self.assertTrue(payload["demo_account_binding_configured"])
        self.assertFalse(payload["broker_connected"])
        self.assertFalse(payload["market_data_ready"])
        self.assertFalse(payload["automated_trading_enabled"])
        self.assertNotIn("UNRELATED_SECRET", response.text)
        self.assertNotIn("fake-api-key", response.text)
        self.assertNotIn(TOKEN, response.text)

    def test_health_reads_global_python_worker_env_when_scope_env_is_empty(self):
        fake_worker_module = ModuleType("workers")
        fake_worker_module.env = type("GlobalEnv", (), _fake_bindings())()
        with patch.dict(sys.modules, {"workers": fake_worker_module}):
            response = self.request("GET", "/health", {})
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["status"], "configured")
        self.assertNotIn("fake-api-key", response.text)
        self.assertNotIn(TOKEN, response.text)

    def test_missing_cloudflare_binding_fails_closed(self):
        response = self.request("GET", "/health", {})
        self.assertEqual(response.status_code, 503)
        self.assertEqual(response.json()["status"], "not_configured")
        self.assertFalse(response.json()["journal_ready"])

    def test_health_reports_safe_reason_for_invalid_backend_token(self):
        bindings = _fake_bindings()
        bindings["ISAAC_BACKEND_BEARER_TOKEN"] = "too-short"
        response = self.request("GET", "/health", bindings)
        self.assertEqual(response.status_code, 503)
        self.assertEqual(
            response.json()["configuration_issue"],
            "backend_bearer_token_too_short",
        )
        self.assertNotIn("too-short", response.text)
        self.assertNotIn("fake-api-key", response.text)

    def test_health_checks_durable_sqlite_journal_binding(self):
        bindings = _fake_bindings()
        bindings["ISAAC_EXECUTION_JOURNAL"] = _FakeJournalNamespace()
        response = self.request("GET", "/health", bindings)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["status"], "configured")
        self.assertTrue(response.json()["journal_ready"])

    def test_authenticated_status_reports_journal_readiness(self):
        bindings = _fake_bindings()
        bindings["ISAAC_EXECUTION_JOURNAL"] = _FakeJournalNamespace()
        response = self.request(
            "GET", "/v1/status", bindings,
            headers={"Authorization": f"Bearer {TOKEN}"},
        )
        self.assertEqual(response.status_code, 200)
        self.assertTrue(response.json()["durable_journal_ready"])
        self.assertFalse(response.json()["automated_trading_enabled"])


if __name__ == "__main__":
    unittest.main()
