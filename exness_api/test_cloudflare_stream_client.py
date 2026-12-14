import asyncio
import base64
import json
import unittest
from datetime import datetime, timezone
from types import SimpleNamespace

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from exness_api.cloudflare_stream_client import CloudflareExnessStream, CloudflareStreamError


class FakeProxy:
    def __init__(self, callback):
        self.callback = callback
        self.destroyed = False

    def __call__(self, event):
        self.callback(event)

    def destroy(self):
        self.destroyed = True


class FakeSocket:
    def __init__(self):
        self.listeners = {}
        self.sent = []
        self.accepted = False
        self.closed = False

    def accept(self):
        self.accepted = True

    def addEventListener(self, name, callback):
        self.listeners[name] = callback

    def send(self, value):
        self.sent.append(json.loads(value))

    def close(self):
        self.closed = True
        self.listeners = {}

    def emit(self, name, data=None):
        event = SimpleNamespace(data=data)
        self.listeners[name](event)


class CloudflareExnessStreamTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.socket = FakeSocket()
        self.calls = []
        private_key = Ed25519PrivateKey.from_private_bytes(bytes([7]) * 32)
        self.client = SimpleNamespace(
            config=SimpleNamespace(
                account_id="123456789",
                api_key="test-api-key",
                private_key=private_key,
            ),
            _access_point="https://access.example.test",
            discover_access_point=lambda: "https://access.example.test",
        )

        async def fetch(url, init):
            self.calls.append((url, init))
            return SimpleNamespace(webSocket=self.socket)

        self.stream = CloudflareExnessStream(
            self.client, fetch_impl=fetch,
            proxy_factory=lambda callback: FakeProxy(callback),
            to_js=lambda value: value,
        )

    async def test_signed_fetch_upgrade_and_tick_subscription(self):
        await self.stream.connect_ticks(("EURUSD",))
        url, init = self.calls[0]
        self.assertEqual(
            url, "https://access.example.test/v1/server-events/accounts/123456789/ws/ticks"
        )
        self.assertEqual(init["headers"]["Upgrade"], "websocket")
        self.assertEqual(init["redirect"], "manual")
        self.assertEqual(init["cache"], "no-store")
        self.assertEqual(init["headers"]["User-Agent"], "ISAAC-AI-Cloudflare-Stream/1.0")
        signed = json.loads(base64.urlsafe_b64decode(
            init["headers"]["EXN-DATA"] + "=" * (-len(init["headers"]["EXN-DATA"]) % 4)
        ))
        self.assertEqual(signed["method"], "GET")
        self.assertEqual(signed["path"], "/v1/server-events/accounts/123456789/ws/ticks")
        self.assertTrue(self.socket.accepted)
        self.assertEqual(self.socket.sent[0]["subscribe"], {
            "event": "ticks", "instruments": ["EURUSD"]
        })

    async def test_tick_message_is_validated(self):
        await self.stream.connect_ticks()
        self.socket.emit("message", json.dumps({
            "instrument": "EURUSD", "bid": 1.08231, "ask": 1.08243,
            "timestamp": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
        }))
        quote = await self.stream.receive_strategy_quote()
        self.assertEqual(quote["source"], "EXNESS_SIGNED_TICKS")
        self.assertEqual(quote["bid"], 1.08231)
        self.assertIsInstance(quote["timestamp_ms"], int)

    async def test_transaction_delta_blocks_strategy_until_rest_reconciliation(self):
        await self.stream.connect_events(("transactions", "account_state"))
        snapshot = {
            "event_type": "trading_state_snapshot",
            "payload": {"orders": [], "positions": [], "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"}},
        }
        self.socket.emit("message", json.dumps(snapshot))
        await self.stream.receive_event()
        self.assertFalse(self.stream.ready_for_strategy)
        await self.stream.mark_reconciled({"source": "EXNESS_SIGNED_READ_ONLY", "snapshot": snapshot["payload"]})
        self.assertTrue(self.stream.ready_for_strategy)

        self.socket.emit("message", json.dumps({
            "event_type": "account_state_event", "payload": {"equity": "100.00"}
        }))
        await self.stream.receive_event()
        self.assertFalse(self.stream.ready_for_strategy)
        await self.stream.mark_reconciled({"source": "EXNESS_SIGNED_READ_ONLY", "snapshot": snapshot["payload"]})

        self.socket.emit("message", json.dumps({
            "event_type": "transaction_event", "status": "success", "payload": {}
        }))
        await self.stream.receive_event()
        self.assertFalse(self.stream.ready_for_strategy)

        await self.stream.mark_reconciled(snapshot["payload"])
        self.assertTrue(self.stream.ready_for_strategy)

    async def test_stream_queue_is_bounded_and_overflow_forces_reconnect(self):
        await self.stream.connect_events(("transactions",))
        for index in range(513):
            self.socket.emit("message", json.dumps({"index": index}))
        self.assertEqual(self.stream._queue.maxsize, 512)
        self.assertEqual(self.stream._queue.qsize(), 512)
        for _ in range(511):
            await self.stream.receive_json()
        with self.assertRaises(CloudflareStreamError):
            await self.stream.receive_json()
        self.assertFalse(self.stream.ready_for_strategy)

    async def test_receive_timeout_closes_socket_and_invalidates_state(self):
        await self.stream.connect_events(("transactions",))
        with self.assertRaises(CloudflareStreamError):
            await self.stream.receive_json(timeout_seconds=0.001)
        self.assertTrue(self.socket.closed)
        self.assertFalse(self.stream.ready_for_strategy)

    async def test_handshake_without_websocket_fails_closed(self):
        async def rejected_fetch(_url, _init):
            return SimpleNamespace(webSocket=None)

        self.stream.fetch_impl = rejected_fetch
        with self.assertRaises(CloudflareStreamError):
            await self.stream.connect_ticks()
        self.assertFalse(self.stream.ready_for_strategy)

    async def test_close_releases_callbacks_and_blocks_readiness(self):
        await self.stream.connect_events(("transactions",))
        proxies = list(self.stream._proxies)
        await self.stream.close()
        self.assertTrue(self.socket.closed)
        self.assertTrue(all(proxy.destroyed for proxy in proxies))
        self.assertFalse(self.stream.ready_for_strategy)

    async def test_tick_reconnect_requires_a_new_fresh_quote(self):
        await self.stream.connect_ticks()
        await self.stream.close()

        async def emit_after_reconnect():
            while "message" not in self.socket.listeners:
                await asyncio.sleep(0)
            self.socket.emit("message", json.dumps({
                "instrument": "EURUSD", "bid": 1.08231, "ask": 1.08243,
                "timestamp": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
            }))

        sender = asyncio.create_task(emit_after_reconnect())
        quote = await self.stream.reconnect_ticks(attempts=1)
        await sender
        self.assertEqual(quote["source"], "EXNESS_SIGNED_TICKS")
        self.assertTrue(quote["timestamp_ms"] > 0)

    async def test_reconnect_requires_fresh_snapshot_and_reconciliation(self):
        await self.stream.connect_events(("transactions", "account_state"))
        await self.stream.close()
        snapshot = {
            "event_type": "trading_state_snapshot",
            "payload": {"orders": [], "positions": [], "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"}},
        }
        async def emit_after_reconnect():
            while "message" not in self.socket.listeners:
                await asyncio.sleep(0)
            self.socket.emit("message", json.dumps(snapshot))

        sender = asyncio.create_task(emit_after_reconnect())
        restored = await self.stream.reconnect_events(
            reconcile=lambda state: state["event_type"] == "trading_state_snapshot",
            attempts=1,
        )
        await sender
        self.assertEqual(restored["event_type"], "trading_state_snapshot")
        self.assertTrue(self.stream.ready_for_strategy)

    async def test_reconnect_without_journal_approval_stays_blocked(self):
        await self.stream.connect_events(("transactions",))
        await self.stream.close()
        snapshot = {
            "event_type": "trading_state_snapshot",
            "payload": {"orders": [], "positions": [], "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"}},
        }

        async def emit_after_reconnect():
            while "message" not in self.socket.listeners:
                await asyncio.sleep(0)
            self.socket.emit("message", json.dumps(snapshot))

        sender = asyncio.create_task(emit_after_reconnect())
        with self.assertRaises(CloudflareStreamError):
            await self.stream.reconnect_events(
                reconcile=lambda _state: False, attempts=1,
            )
        await sender
        self.assertFalse(self.stream.ready_for_strategy)

    async def test_invalid_subscription_is_rejected_before_network(self):
        with self.assertRaises(CloudflareStreamError):
            await self.stream.connect_ticks(("EUR/USD",))
        self.assertEqual(self.calls, [])


if __name__ == "__main__":
    unittest.main()
