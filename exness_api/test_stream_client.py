import base64
import json
import unittest
from datetime import datetime, timezone
from types import SimpleNamespace

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from exness_api.stream_client import ExnessWebSocketClient, StreamConnectionError


class FakeSocket:
    def __init__(self, messages=()):
        self.messages = list(messages)
        self.sent = []
        self.closed = False

    def send(self, message):
        self.sent.append(json.loads(message))

    def recv(self):
        if not self.messages:
            raise TimeoutError("empty fake socket")
        return json.dumps(self.messages.pop(0))

    def close(self):
        self.closed = True


class ExnessWebSocketClientTests(unittest.TestCase):
    def setUp(self):
        self.fake = FakeSocket()
        self.calls = []
        self.private_key = Ed25519PrivateKey.from_private_bytes(bytes([7]) * 32)
        config = SimpleNamespace(
            account_id="123456789",
            api_key="test-api-key",
            private_key=self.private_key,
            timeout_seconds=4.0,
        )
        self.client = SimpleNamespace(
            config=config,
            _access_point="https://access.example.test",
            discover_access_point=lambda: "https://access.example.test",
        )

        def factory(url, **kwargs):
            self.calls.append((url, kwargs))
            return self.fake

        self.stream = ExnessWebSocketClient(self.client, socket_factory=factory)

    def test_ticks_use_dedicated_signed_get_path_and_subscription(self):
        self.stream.connect_ticks(("EURUSD",))
        url, kwargs = self.calls[0]
        self.assertEqual(
            url, "wss://access.example.test/v1/server-events/accounts/123456789/ws/ticks"
        )
        headers = dict(line.split(": ", 1) for line in kwargs["header"])
        signed = json.loads(base64.urlsafe_b64decode(
            headers["EXN-DATA"] + "=" * (-len(headers["EXN-DATA"]) % 4)
        ))
        self.assertEqual(signed["method"], "GET")
        self.assertEqual(signed["path"], "/v1/server-events/accounts/123456789/ws/ticks")
        self.assertEqual(headers["User-Agent"], "ISAAC-AI-Exness-ReadOnly/1.0")
        self.assertEqual(self.fake.sent[0]["subscribe"], {
            "event": "ticks", "instruments": ["EURUSD"]
        })

    def test_tick_is_validated_after_subscription(self):
        self.stream.connect_ticks(("EURUSD",))
        self.fake.messages.append({
            "instrument": "EURUSD", "bid": 1.08231, "ask": 1.08243,
            "timestamp": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
        })
        self.assertEqual(self.stream.receive_tick()["instrument"], "EURUSD")

    def test_events_wait_for_snapshot_and_transaction_delta_blocks_strategy(self):
        self.stream.connect_events(("transactions", "account_state"))
        snapshot = {
            "event_type": "trading_state_snapshot",
            "payload": {"orders": [], "positions": [], "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"}},
        }
        self.fake.messages.extend([
            snapshot,
            {"event_type": "transaction_event", "status": "success", "payload": {}},
        ])
        self.assertTrue(self.stream.receive_event()["event_type"] == "trading_state_snapshot")
        self.assertFalse(self.stream.ready_for_strategy)
        self.stream.mark_reconciled(snapshot["payload"])
        self.assertTrue(self.stream.ready_for_strategy)
        self.assertEqual(self.stream.receive_event()["event_type"], "transaction_event")
        self.assertFalse(self.stream.ready_for_strategy)
        self.stream.mark_reconciled(snapshot["payload"])
        self.assertTrue(self.stream.ready_for_strategy)

    def test_invalid_hmr_or_instrument_subscriptions_fail_closed(self):
        with self.assertRaises(StreamConnectionError):
            self.stream.connect_events(("hmr",))
        with self.assertRaises(StreamConnectionError):
            self.stream.connect_ticks(("EUR/USD",))

    def test_events_reconnect_after_socket_close_and_requires_reconciliation(self):
        self.stream.connect_events(("transactions", "account_state"))
        self.stream.close()
        self.fake.messages.append({
            "event_type": "trading_state_snapshot",
            "payload": {"orders": [], "positions": [], "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"}},
        })
        snapshot = self.stream.reconnect_events(
            reconcile=lambda state: state["event_type"] == "trading_state_snapshot",
            attempts=1,
        )
        self.assertEqual(snapshot["event_type"], "trading_state_snapshot")
        self.assertTrue(self.stream.ready_for_strategy)
        self.assertEqual(self.stream.stream_kind, "events")

    def test_transaction_event_before_initial_snapshot_does_not_enable_strategy(self):
        self.stream.connect_events(("transactions",))
        self.fake.messages.append({
            "event_type": "transaction_event", "status": "success", "payload": {}
        })
        event = self.stream.receive_event()
        self.assertEqual(event["event_type"], "transaction_event")
        self.assertFalse(self.stream.ready_for_strategy)


if __name__ == "__main__":
    unittest.main()
