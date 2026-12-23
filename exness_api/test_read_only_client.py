import base64
import os
import json
import unittest
from unittest.mock import patch

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from exness_api.read_only_client import (
    ExnessApiError, ExnessReadOnlyClient, ExnessReadOnlyConfig,
    _b64url, _load_private_key, _https_origin, signed_get_headers,
    signed_request_headers,
)


class ExnessReadOnlyClientTests(unittest.TestCase):
    def setUp(self):
        self.key = Ed25519PrivateKey.generate()
        seed = self.key.private_bytes(
            serialization.Encoding.Raw, serialization.PrivateFormat.Raw,
            serialization.NoEncryption())
        public = self.key.public_key().public_bytes(
            serialization.Encoding.Raw, serialization.PublicFormat.Raw)
        self.hex_key = (seed + public).hex()
        self.config = ExnessReadOnlyConfig(
            "exnsk-test-public-id", self.key, "123456",
            "https://api.exness.com", 2.0,
        )

    def test_signed_get_headers_match_documented_payload_and_signature(self):
        path = "/v1/configuration/accounts/123456/account"
        headers = signed_get_headers(self.config.api_key, self.key, path, 1773656070123)
        payload_bytes = base64.urlsafe_b64decode(headers["EXN-DATA"] + "==")
        payload = json.loads(payload_bytes)
        self.key.public_key().verify(
            base64.urlsafe_b64decode(headers["EXN-SIGN"] + "=="), payload_bytes)
        self.assertEqual(payload["method"], "GET")
        self.assertEqual(payload["path"], path)
        self.assertEqual(payload["idempotency_key"], "")
        self.assertEqual(payload["timestamp"], 1773656070123)
        self.assertEqual(headers["EXN-SIGN-VERSION"], "1")
        self.assertEqual(payload["body_hash"], _b64url(__import__("hashlib").sha256(b"").digest()))

    def test_signed_mutation_headers_bind_method_body_and_idempotency(self):
        path = "/v1/trading/accounts/123456/positions"
        body = b'{"instrument":"EURUSD","side":"buy","volume":"0.01"}'
        key = "isaac-demo-order-0001"
        headers = signed_request_headers(
            self.config.api_key, self.key, "POST", path, body, key, 1773656070123
        )
        payload_bytes = base64.urlsafe_b64decode(headers["EXN-DATA"] + "==")
        payload = json.loads(payload_bytes)
        self.key.public_key().verify(
            base64.urlsafe_b64decode(headers["EXN-SIGN"] + "=="), payload_bytes
        )
        self.assertEqual(payload["method"], "POST")
        self.assertEqual(payload["path"], path)
        self.assertEqual(payload["idempotency_key"], key)
        self.assertEqual(payload["body_hash"], _b64url(__import__("hashlib").sha256(body).digest()))
        self.assertEqual(headers["EXN-IDEMPOTENCY-KEY"], key)
        self.assertEqual(headers["Content-Type"], "application/json")

    def test_signed_mutations_reject_missing_or_malformed_idempotency_keys(self):
        for key in ("", "bad key", "x" * 129):
            with self.assertRaises(ValueError):
                signed_request_headers(
                    self.config.api_key, self.key, "POST",
                    "/v1/trading/accounts/123456/positions", b"{}", key,
                )

    def test_private_key_hex_integrity_is_checked(self):
        loaded = _load_private_key(self.hex_key)
        self.assertEqual(
            loaded.public_key().public_bytes(serialization.Encoding.Raw, serialization.PublicFormat.Raw),
            self.key.public_key().public_bytes(serialization.Encoding.Raw, serialization.PublicFormat.Raw),
        )
        bad = self.hex_key[:-2] + ("00" if self.hex_key[-2:] != "00" else "01")
        with self.assertRaises(ValueError):
            _load_private_key(bad)

    def test_base_url_must_be_https_origin(self):
        self.assertEqual(_https_origin("https://api.exness.com/"), "https://api.exness.com")
        for value in ("http://gateway.example", "https://user:pass@gateway.example",
                      "https://api.exness.com/path",
        "https://attacker.example", "https://api.exness.com/?x=1"):
            with self.assertRaises(ValueError):
                _https_origin(value)

    def test_read_only_flow_discovers_host_then_reads_account(self):
        calls = []
        def transport(method, url, headers, body, timeout):
            calls.append((method, url, headers, body, timeout))
            if "access-point?" in url:
                return b'{"access_point":"https://ap-f0933b56.exness.com","account_id":"123456"}'
            return b'{"account_id":"123456","currency":"USD","mode":"DEMO"}'
        client = ExnessReadOnlyClient(self.config, transport)
        result = client.read_account()
        self.assertEqual(result["account_id"], "123456")
        self.assertEqual(len(calls), 2)
        self.assertIn("api.exness.com/v1/trading/access-point?", calls[0][1])
        self.assertIn("ap-f0933b56.exness.com/v1/configuration/accounts/123456/account", calls[1][1])
        self.assertTrue(all(call[0] == "GET" and call[3] is None for call in calls))

    def test_environment_requires_matching_demo_account_id(self):
        env = {
            "EXN_API_KEY": "test-api-key",
            "EXN_PRIVATE_KEY": self.hex_key,
            "EXN_ACCOUNT_ID": "123456",
            "EXN_DEMO_ACCOUNT_ID": "123456",
            "EXN_DISCOVERY_BASE_URL": "https://api.exness.com",
        }
        with patch.dict(os.environ, env, clear=True):
            self.assertEqual(ExnessReadOnlyConfig.from_environment().account_id, "123456")
        env["EXN_DEMO_ACCOUNT_ID"] = "999999"
        with patch.dict(os.environ, env, clear=True):
            with self.assertRaises(ValueError):
                ExnessReadOnlyConfig.from_environment()

    def test_invalid_access_point_is_rejected(self):
        client = ExnessReadOnlyClient(
            self.config,
            lambda *args: b'{"access_point":"https://attacker.example"}',
        )
        with self.assertRaises(ExnessApiError):
            client.discover_access_point()

    def test_discovery_rejects_mismatched_account_id(self):
        client = ExnessReadOnlyClient(
            self.config,
            lambda *args: b'{"access_point":"https://ap-f0933b56.exness.com","account_id":"999999"}',
        )
        with self.assertRaises(ExnessApiError):
            client.discover_access_point()

    def test_no_order_methods_are_exposed(self):
        client = ExnessReadOnlyClient(self.config, lambda *args: b"{}")
        self.assertFalse(hasattr(client, "place_order"))
        self.assertFalse(hasattr(client, "modify_order"))
        self.assertFalse(hasattr(client, "close_position"))


if __name__ == "__main__":
    unittest.main()
