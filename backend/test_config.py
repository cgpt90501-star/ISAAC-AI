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
        "ISAAC_APP_BEARER_TOKEN": "test-token-that-is-long-enough-123456",
        "ISAAC_WORKER_NAME": "isaac-ai-trusted-backend",
        "ISAAC_WORKER_MODE": "TRUSTED_DEMO_EXECUTION",
        "EXN_API_KEY": "test-api-key",
        "EXN_PRIVATE_KEY": private_pem,
        "EXN_ACCOUNT_ID": "123456789",
        "EXN_DEMO_ACCOUNT_ID": "123456789",
        "EXN_DISCOVERY_BASE_URL": "https://mainapi.exness.com",
    }


class BackendConfigTests(unittest.TestCase):
    def test_accepts_matching_operator_demo_binding(self):
        config = BackendConfig.from_environment(_environment())
        self.assertTrue(config.demo_account_verified)
        self.assertEqual(config.exness.account_id, "123456789")
        self.assertEqual(config.exness.discovery_base_url, "https://mainapi.exness.com")

    def test_both_worker_roles_accept_the_same_single_app_token(self):
        shared = "one-shared-app-token-for-both-workers-123456"
        for name, mode in (
            ("isaac-exness-diagnostics", "READ_ONLY_DEMO_DIAGNOSTICS"),
            ("isaac-ai-trusted-backend", "TRUSTED_DEMO_EXECUTION"),
        ):
            with self.subTest(worker=name):
                env = _environment()
                env["ISAAC_WORKER_NAME"] = name
                env["ISAAC_WORKER_MODE"] = mode
                env["ISAAC_APP_BEARER_TOKEN"] = shared
                config = BackendConfig.from_environment(env)
                self.assertEqual(config.api_token, shared)

    def test_rejects_legacy_per_worker_tokens_without_shared_token(self):
        env = _environment()
        env.pop("ISAAC_APP_BEARER_TOKEN")
        env["ISAAC_DIAGNOSTIC_TOKEN"] = "old-diagnostic-token-that-is-long-123"
        env["ISAAC_BACKEND_BEARER_TOKEN"] = "old-backend-token-that-is-long-enough-123"
        with self.assertRaises(ValueError):
            BackendConfig.from_environment(env)

    def test_rejects_unknown_or_mismatched_worker_identity(self):
        env = _environment()
        env.pop("ISAAC_WORKER_NAME")
        with self.assertRaises(ValueError):
            BackendConfig.from_environment(env)
        env = _environment()
        env["ISAAC_WORKER_MODE"] = "READ_ONLY_DEMO_DIAGNOSTICS"
        with self.assertRaises(ValueError):
            BackendConfig.from_environment(env)

    def test_accepts_alternative_dns_widget_gateway(self):
        env = _environment()
        env["EXN_DISCOVERY_BASE_URL"] = "https://AlternativeAPI.Exness-API.com"
        config = BackendConfig.from_environment(env)
        self.assertEqual(
            config.exness.discovery_base_url,
            "https://alternativeapi.exness-api.com",
        )

    def test_accepts_exness_confirmed_main_dns_widget_gateway(self):
        env = _environment()
        env["EXN_DISCOVERY_BASE_URL"] = "https://api.exness.com"
        config = BackendConfig.from_environment(env)
        self.assertEqual(config.exness.discovery_base_url, "https://api.exness.com")

    def test_accepts_exness_confirmed_alternative_dns_widget_gateway(self):
        env = _environment()
        env["EXN_DISCOVERY_BASE_URL"] = "https://api.exness-api.com"
        config = BackendConfig.from_environment(env)
        self.assertEqual(config.exness.discovery_base_url, "https://api.exness-api.com")

    def test_rejects_missing_or_short_backend_token(self):
        env = _environment()
        env["ISAAC_APP_BEARER_TOKEN"] = "short"
        with self.assertRaises(ValueError):
            BackendConfig.from_environment(env)

    def test_rejects_demo_account_mismatch(self):
        env = _environment()
        env["EXN_DEMO_ACCOUNT_ID"] = "987654321"
        with self.assertRaises(ValueError):
            BackendConfig.from_environment(env)

    def test_rejects_http_discovery_endpoint(self):
        env = _environment()
        env["EXN_DISCOVERY_BASE_URL"] = "http://mainapi.exness.com"
        with self.assertRaises(ValueError):
            BackendConfig.from_environment(env)

    def test_rejects_non_exness_and_lookalike_gateway_hosts(self):
        for host in (
            "https://api.example.test",
            "https://exness.com",
            "https://exness-api.com",
            "https://api.exness.com.evil.test",
            "https://api.exness-api.com.evil.test",
            "https://notexness.com",
        ):
            with self.subTest(host=host):
                env = _environment()
                env["EXN_DISCOVERY_BASE_URL"] = host
                with self.assertRaises(ValueError):
                    BackendConfig.from_environment(env)

    def test_rejects_credentials_and_paths_in_gateway_url(self):
        for host in (
            "https://user:pass@mainapi.exness.com",
            "https://mainapi.exness.com/untrusted/path",
            "https://mainapi.exness.com:8443",
        ):
            with self.subTest(host=host):
                env = _environment()
                env["EXN_DISCOVERY_BASE_URL"] = host
                with self.assertRaises(ValueError):
                    BackendConfig.from_environment(env)


if __name__ == "__main__":
    unittest.main()
