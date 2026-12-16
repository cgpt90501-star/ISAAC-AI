"""Regression tests for safe Exness account-verification diagnostics."""
import unittest
from unittest.mock import patch
from types import SimpleNamespace

from fastapi import HTTPException, Request
import backend.app as backend_app
from exness_api.read_only_client import ExnessApiError

class FakeClient:
    def __init__(self, discovery_error=None, account_error=None):
        self.discovery_error = discovery_error
        self.account_error = account_error
    async def discover_access_point(self):
        if self.discovery_error:
            raise self.discovery_error
        return "https://access-point.example"
    async def read_account(self):
        if self.account_error:
            raise self.account_error
        return {"account_id": "123456", "is_demo": True}

def make_request():
    return Request({
        "type": "http", "asgi": {"version": "3.0"}, "http_version": "1.1",
        "method": "GET", "scheme": "https", "path": "/v1/account/verification",
        "raw_path": b"/v1/account/verification", "query_string": b"",
        "headers": [], "client": ("127.0.0.1", 12345), "server": ("test", 443),
    })

class AccountVerificationDiagnosticsTests(unittest.IsolatedAsyncioTestCase):
    async def test_discovery_failure_has_safe_stage_detail(self):
        client = FakeClient(discovery_error=ExnessApiError("private upstream detail"))
        with patch.object(backend_app, "_require_config", return_value=SimpleNamespace(exness=SimpleNamespace(account_id="123456"))), patch.object(backend_app, "_read_only_client", return_value=client):
            with self.assertRaises(HTTPException) as caught:
                await backend_app.verify_demo_account(make_request(), "Bearer test")
        self.assertEqual(caught.exception.status_code, 502)
        self.assertIn("access-point discovery failed", caught.exception.detail)
        self.assertNotIn("private upstream detail", caught.exception.detail)

    async def test_account_failure_has_safe_stage_detail(self):
        client = FakeClient(account_error=ExnessApiError("private upstream detail"))
        with patch.object(backend_app, "_require_config", return_value=SimpleNamespace(exness=SimpleNamespace(account_id="123456"))), patch.object(backend_app, "_read_only_client", return_value=client):
            with self.assertRaises(HTTPException) as caught:
                await backend_app.verify_demo_account(make_request(), "Bearer test")
        self.assertEqual(caught.exception.status_code, 502)
        self.assertIn("account retrieval failed after access-point discovery", caught.exception.detail)
        self.assertNotIn("private upstream detail", caught.exception.detail)


    async def test_discovery_failure_exposes_only_safe_numeric_upstream_metadata(self):
        client = FakeClient(discovery_error=ExnessApiError(
            "private upstream detail", http_status=401, broker_code=1001
        ))
        with patch.object(backend_app, "_require_config", return_value=SimpleNamespace(exness=SimpleNamespace(account_id="123456"))), patch.object(backend_app, "_read_only_client", return_value=client):
            with self.assertRaises(HTTPException) as caught:
                await backend_app.verify_demo_account(make_request(), "Bearer test")
        self.assertIn("upstream HTTP 401", caught.exception.detail)
        self.assertIn("Exness error code 1001", caught.exception.detail)
        self.assertNotIn("private upstream detail", caught.exception.detail)

    async def test_demo_verification_remains_read_only(self):
        client = FakeClient()
        with patch.object(backend_app, "_require_config", return_value=SimpleNamespace(exness=SimpleNamespace(account_id="123456"))), patch.object(backend_app, "_read_only_client", return_value=client):
            result = await backend_app.verify_demo_account(make_request(), "Bearer test")
        self.assertTrue(result["account_verified"])
        self.assertEqual(result["account_mode"], "DEMO")
        self.assertFalse(result["order_execution_enabled"])

if __name__ == "__main__":
    unittest.main()
