import base64
import hashlib
import json
import unittest
from types import SimpleNamespace

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from exness_api.trading_client import (
    ExnessTradingClient, TradingDisabled, signed_request_headers,
)


class FakeReadClient:
    def __init__(self):
        self.private_key = Ed25519PrivateKey.from_private_bytes(bytes([9]) * 32)
        self.config = SimpleNamespace(
            account_id="123456789", api_key="test-api-key",
            private_key=self.private_key, timeout_seconds=3.0,
        )
        self._access_point = "https://access.example.test"
        self.market_requests = []

    def discover_access_point(self):
        return self._access_point

    def read_account(self):
        return {
            "account_id": self.config.account_id,
            "is_demo": True,
            "settings": {"trade_mode": "enabled", "account_status": "active"},
        }

    def _get_json(self, host, path):
        self.market_requests.append(path)
        if path.endswith("/instruments/EURUSD/conditions"):
            return {
                "instrument": "EURUSD", "point_digits": 5,
                "trade_mode": "enabled", "volume_min": "0.01",
                "volume_max": "10", "volume_step": "0.01",
            }
        raise AssertionError("Unexpected fake REST path")


class FakeTransport:
    def __init__(self, response=None):
        self.calls = []
        self.response = response or {
            "operation_id": "987654321", "client_request_id": "idem-12345",
            "status": "accepted",
        }

    def __call__(self, method, url, headers, body, timeout):
        self.calls.append((method, url, headers, body, timeout))
        return json.dumps(self.response).encode("utf-8")


class ExnessTradingClientTests(unittest.TestCase):
    def setUp(self):
        self.read = FakeReadClient()
        self.transport = FakeTransport()
        self.client = ExnessTradingClient(
            self.read, demo_account_id="123456789",
            preflight=lambda intent: True, transport=self.transport,
        )

    def test_signed_post_covers_exact_path_body_and_idempotency(self):
        body = b'{"instrument":"EURUSD"}'
        headers = signed_request_headers(
            "test-api-key", self.read.private_key, "POST",
            "/v1/trading/accounts/123456789/positions", body,
            "idem-12345", timestamp_ms=1770000000000,
        )
        payload = json.loads(base64.urlsafe_b64decode(
            headers["EXN-DATA"] + "=" * (-len(headers["EXN-DATA"]) % 4)
        ))
        self.assertEqual(payload["method"], "POST")
        self.assertEqual(payload["path"], "/v1/trading/accounts/123456789/positions")
        self.assertEqual(payload["idempotency_key"], "idem-12345")
        expected_hash = base64.urlsafe_b64encode(hashlib.sha256(body).digest()).decode().rstrip("=")
        self.assertEqual(payload["body_hash"], expected_hash)
        signature = base64.urlsafe_b64decode(
            headers["EXN-SIGN"] + "=" * (-len(headers["EXN-SIGN"]) % 4)
        )
        self.read.private_key.public_key().verify(signature, base64.urlsafe_b64decode(
            headers["EXN-DATA"] + "=" * (-len(headers["EXN-DATA"]) % 4)
        ))

    def test_missing_or_mismatched_demo_binding_never_sends_request(self):
        client = ExnessTradingClient(
            self.read, demo_account_id="987654321",
            preflight=lambda intent: True, transport=self.transport,
        )
        with self.assertRaises(TradingDisabled):
            client.open_position(
                side="buy", volume="0.01", stop_loss_price="1.08000",
                take_profit_price="1.09000", idempotency_key="idem-12345",
            )
        self.assertEqual(self.transport.calls, [])

    def test_broker_account_disabled_blocks_mutation_before_transport(self):
        self.read.read_account = lambda: {
            "account_id": self.read.config.account_id,
            "is_demo": True,
            "settings": {"trade_mode": "trading_disabled", "account_status": "active"},
        }
        with self.assertRaises(TradingDisabled):
            self.client.open_position(
                side="buy", volume="0.01", stop_loss_price="1.08000",
                take_profit_price="1.09000", idempotency_key="idem-12345",
            )
        self.assertEqual(self.transport.calls, [])


    def test_real_account_is_blocked_even_if_operator_demo_binding_matches(self):
        self.read.read_account = lambda: {
            "account_id": self.read.config.account_id,
            "is_demo": False,
            "settings": {"trade_mode": "enabled", "account_status": "active"},
        }
        with self.assertRaises(TradingDisabled):
            self.client.open_position(
                side="buy", volume="0.01", stop_loss_price="1.08000",
                take_profit_price="1.09000", idempotency_key="idem-12345",
            )
        self.assertEqual(self.transport.calls, [])

    def test_missing_preflight_never_sends_request(self):
        client = ExnessTradingClient(
            self.read, demo_account_id="123456789", transport=self.transport,
        )
        with self.assertRaises(TradingDisabled):
            client.open_position(
                side="buy", volume="0.01", stop_loss_price="1.08000",
                take_profit_price="1.09000", idempotency_key="idem-12345",
            )
        self.assertEqual(self.transport.calls, [])

    def test_open_position_uses_broker_conditions_and_signed_idempotent_post(self):
        result = self.client.open_position(
            side="buy", volume="0.01", stop_loss_price="1.08000",
            take_profit_price="1.09000", idempotency_key="idem-12345",
        )
        self.assertEqual(result["status"], "accepted")
        method, url, headers, body, timeout = self.transport.calls[0]
        self.assertEqual(method, "POST")
        self.assertTrue(url.endswith("/v1/trading/accounts/123456789/positions"))
        payload = json.loads(body)
        self.assertEqual(payload["instrument"], "EURUSD")
        self.assertEqual(payload["side"], "buy")
        self.assertEqual(payload["volume"], "0.01")
        self.assertEqual(payload["stop_loss_price"], "1.08000")
        self.assertEqual(headers["EXN-IDEMPOTENCY-KEY"], "idem-12345")
        self.assertIn("/instruments/EURUSD/conditions", self.read.market_requests[0])

    def test_invalid_volume_step_is_rejected_before_mutating_transport(self):
        self.read._get_json = lambda host, path: {
            "instrument": "EURUSD", "point_digits": 5, "trade_mode": "enabled",
            "volume_min": "0.01", "volume_max": "10", "volume_step": "0.01",
        }
        with self.assertRaises(TradingDisabled):
            self.client.open_position(
                side="buy", volume="0.015", stop_loss_price="1.08000",
                take_profit_price="1.09000", idempotency_key="idem-12345",
            )
        self.assertEqual(self.transport.calls, [])

    def test_modify_order_uses_patch_and_exact_supported_fields(self):
        self.client.modify_order(
            order_id="12345", idempotency_key="idem-12345",
            stop_loss_price="1.08000", take_profit_price="1.09000",
        )
        method, url, headers, body, timeout = self.transport.calls[0]
        self.assertEqual(method, "PATCH")
        self.assertTrue(url.endswith("/orders/12345"))
        self.assertEqual(json.loads(body), {
            "stop_loss_price": "1.08000", "take_profit_price": "1.09000"
        })

    def test_close_position_signs_exact_query_and_bodyless_delete(self):
        self.client.close_position(
            position_id="45678", idempotency_key="idem-12345", volume="0.01"
        )
        method, url, headers, body, timeout = self.transport.calls[0]
        self.assertEqual(method, "DELETE")
        self.assertTrue(url.endswith("/positions/45678?volume=0.01"))
        self.assertIsNone(body)
        signed = json.loads(base64.urlsafe_b64decode(
            headers["EXN-DATA"] + "=" * (-len(headers["EXN-DATA"]) % 4)
        ))
        self.assertEqual(signed["path"], "/v1/trading/accounts/123456789/positions/45678?volume=0.01")

    def test_zero_partial_close_volume_is_rejected(self):
        with self.assertRaises(ValueError):
            self.client.close_position(
                position_id="45678", idempotency_key="idem-12345", volume="0"
            )
        self.assertEqual(self.transport.calls, [])

    def test_operation_status_requires_terminal_or_pending_schema(self):
        self.transport.response = {
            "operation_id": "987654321", "status": "confirmed",
            "created_at": "2026-12-12T10:00:00Z",
            "updated_at": "2026-12-12T10:00:01Z",
        }
        result = self.client.read_operation_status("987654321")
        self.assertEqual(result["status"], "confirmed")
        self.assertEqual(self.transport.calls[0][0], "GET")
        self.assertEqual(self.transport.calls[0][2]["EXN-IDEMPOTENCY-KEY"], "")

    def test_rest_snapshot_reconciles_events_stream_before_ready(self):
        self.transport.response = {
            "orders": [], "positions": [], "account_state": {
                "balance": "1000.00", "equity": "1000.00", "used_margin": "0"
            }
        }

        class FakeStream:
            last_stream_kind = "events"
            ready_for_strategy = False

            def mark_reconciled(self, snapshot):
                self.snapshot = snapshot
                self.ready_for_strategy = True

        stream = FakeStream()
        snapshot = self.client.reconcile_stream_state(stream)
        self.assertEqual(snapshot["event_type"], "trading_state_snapshot")
        self.assertTrue(stream.ready_for_strategy)
        self.assertEqual(stream.snapshot["payload"]["orders"], [])

    def test_ack_must_contain_valid_operation_id_and_accepted_status(self):
        self.transport.response = {"operation_id": "not-an-id", "status": "accepted"}
        with self.assertRaises(Exception):
            self.client.open_position(
                side="buy", volume="0.01", stop_loss_price="1.08000",
                take_profit_price="1.09000", idempotency_key="idem-12345",
            )


if __name__ == "__main__":
    unittest.main()
