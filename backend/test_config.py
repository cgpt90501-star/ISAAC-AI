"""Security configuration tests; no real credentials or network calls."""
import unittest

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from backend.config import BackendConfig


def _environment():
    key = Ed25519PrivateKey.generate()
    private_pem = key.private_bytes(
        serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,
        serialization.NoEncryption(),
    ).decode("ascii")
    return {
        "ISAAC_BACKEND_BEARER_TOKEN": "test-token-that-is-long-enough-123456",
        "EXN_API_KEY": "test-api-key",
        "EXN_PRIVATE_KEY": private_pem,
        "EXN_ACCOUNT_ID": "123456789",
        "EXN_DEMO_ACCOUNT_ID": "123456789",
        "EXN_DISCOVERY_BASE_URL": "https://example.invalid",
    }


class BackendConfigTests(unittest.TestCase):
    def test_accepts_matching_operator_demo_binding(self):
        config = BackendConfig.from_environment(_environment())
        self.assertTrue(config.demo_account_verified)
        self.assertEqual(config.exness.account_id, "123456789")

    def test_rejects_missing_or_short_backend_token(self):
        env = _environment()
        env["ISAAC_BACKEND_BEARER_TOKEN"] = "short"
        with self.assertRaises(ValueError):
            BackendConfig.from_environment(env)

    def test_rejects_demo_account_mismatch(self):
        env = _environment()
        env["EXN_DEMO_ACCOUNT_ID"] = "987654321"
        with self.assertRaises(ValueError):
            BackendConfig.from_environment(env)

    def test_rejects_http_discovery_endpoint(self):
        env = _environment()
        env["EXN_DISCOVERY_BASE_URL"] = "http://example.invalid"
        with self.assertRaises(ValueError):
            BackendConfig.from_environment(env)


if __name__ == "__main__":
    unittest.main()
