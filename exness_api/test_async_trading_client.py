import base64
import hashlib
import json
import unittest
from types import SimpleNamespace

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from exness_api.async_trading_client import (
    AsyncExnessTradingClient, AsyncTradingDisabled,
)


class FakeReadClient:
    def __init__(self, *, is_demo=True, trade_mode="enabled", account_status="active"):
        self.key = Ed25519PrivateKey.from_private_bytes(bytes([7]) * 32)
        self.config = SimpleNamespace(
            account_id="123456789", api_key="test-api-key",
            private_key=self.key, timeout_seconds=3.0,
        )
        self._access_point = "https://access.example.test"
        self.account = {
            "account_id": self.config.account_id,
            "is_demo": is_demo,
            "settings": {
                "trade_mode": trade_mode,
                "account_status": account_status,
            },
        }
        self.market_paths = []

    async def discover_access_point(self):
        return self._access_point

    async def read_account(self):
        return self.account

    async def _get_json(self, host, path):
        self.market_paths.append(path)
        if path.endswith("/instruments/EURUSD/conditions"):
            return {
                "instrument": "EURUSD",
                "point_digits": 5,
                "exec_mode": "instant",
                "trade_mode": "enabled",
                "volume_min": "0.001",
                "volume_max": "10",
                "volume_step": "0.001",
            }
        raise AssertionError("Unexpected market-data path")


class FakeTransport:
    def __init__(self, response=None):
        self.calls = []
        self.response = response or {
            "operation_id": "987654321",
            "client_request_id": "idem-12345",
            "status": "accepted",
        }

    async def __call__(self, method, url, headers, body, timeout):
        self.calls.append((method, url, headers, body, timeout))
        return json.dumps(self.response).encode("utf-8")


class AsyncExnessTradingClientTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.read = FakeReadClient()
        self.transport = FakeTransport()
        self.client = AsyncExnessTradingClient(
            self.read,
            demo_account_id="123456789",
            preflight=lambda intent: True,
            transport=self.transport,
        )

    async def _open(self, **overrides):
        values = {
            "side": "buy",
            "volume": "0.01",
            "price": "1.08500",
            "deviation": "2",
            "stop_loss_price": "1.08000",
            "take_profit_price": "1.09000",
            "idempotency_key": "idem-12345",
        }
        values.update(overrides)
        return await self.client.open_position(**values)

    async def test_open_uses_signed_post_and_returns_ack_not_fill(self):
        result = await self._open()
        self.assertEqual(result["status"], "accepted")
        self.assertEqual(len(self.transport.calls), 1)
        method, url, headers, body, timeout = self.transport.calls[0]
        self.assertEqual(method, "POST")
        self.assertTrue(url.endswith("/v1/trading/accounts/123456789/positions"))
        payload = json.loads(body)
        self.assertEqual(payload["instrument"], "EURUSD")
        self.assertEqual(payload["side"], "buy")
        self.assertEqual(payload["volume"], "0.01")
        self.assertEqual(payload["price"], "1.08500")
        self.assertEqual(payload["deviation"], "2")
        self.assertEqual(headers["EXN-IDEMPOTENCY-KEY"], "idem-12345")
        signed = json.loads(base64.urlsafe_b64decode(
            headers["EXN-DATA"] + "=" * (-len(headers["EXN-DATA"]) % 4)
        ))
        expected_hash = base64.urlsafe_b64encode(
            hashlib.sha256(body).digest()
        ).decode("ascii").rstrip("=")
        self.assertEqual(signed["method"], "POST")
        self.assertEqual(signed["path"], "/v1/trading/accounts/123456789/positions")
        self.assertEqual(signed["body_hash"], expected_hash)
        self.read.key.public_key().verify(
            base64.urlsafe_b64decode(
                headers["EXN-SIGN"] + "=" * (-len(headers["EXN-SIGN"]) % 4)
            ),
            base64.urlsafe_b64decode(
                headers["EXN-DATA"] + "=" * (-len(headers["EXN-DATA"]) % 4)
            ),
        )

    async def test_real_account_is_blocked_before_mutation(self):
        self.read.account["is_demo"] = False
        with self.assertRaises(AsyncTradingDisabled):
            await self._open()
        self.assertEqual(self.transport.calls, [])

    async def test_mismatched_demo_allowlist_is_blocked(self):
        self.client.demo_account_id = "987654321"
        with self.assertRaises(AsyncTradingDisabled):
            await self._open()
        self.assertEqual(self.transport.calls, [])

    async def test_disabled_or_close_only_account_cannot_open(self):
        for field, value in (("trade_mode", "trading_disabled"),
                             ("account_status", "close_only")):
            self.read.account["settings"][field] = value
            with self.assertRaises(AsyncTradingDisabled):
                await self._open()
            self.read.account["settings"][field] = (
                "enabled" if field == "trade_mode" else "active"
            )
        self.assertEqual(self.transport.calls, [])

    async def test_missing_or_negative_preflight_blocks_mutation(self):
        self.client.preflight = None
        with self.assertRaises(AsyncTradingDisabled):
            await self._open()
        self.client.preflight = lambda intent: False
        with self.assertRaises(AsyncTradingDisabled):
            await self._open()
        self.assertEqual(self.transport.calls, [])

    async def test_invalid_volume_step_blocks_mutation(self):
        with self.assertRaises(AsyncTradingDisabled):
            await self._open(volume="0.0155")
        self.assertEqual(self.transport.calls, [])

    async def test_open_is_blocked_when_half_volume_cannot_meet_broker_minimum(self):
        async def minimum_lot_conditions(host, path):
            return {
                "instrument": "EURUSD", "point_digits": 5,
                "exec_mode": "instant", "trade_mode": "enabled",
                "volume_min": "0.01", "volume_max": "10", "volume_step": "0.01",
            }
        self.read._get_json = minimum_lot_conditions
        with self.assertRaisesRegex(AsyncTradingDisabled, "50/50 partial close"):
            await self._open(volume="0.01")
        self.assertEqual(self.transport.calls, [])

    async def test_market_execution_without_enforceable_deviation_is_blocked(self):
        self.transport.calls.clear()
        self.read._get_json = self._market_conditions_market_mode
        with self.assertRaises(AsyncTradingDisabled):
            await self._open()
        self.assertEqual(self.transport.calls, [])

    async def _market_conditions_market_mode(self, host, path):
        return {
            "instrument": "EURUSD", "point_digits": 5,
            "exec_mode": "market", "trade_mode": "enabled",
            "volume_min": "0.001", "volume_max": "10", "volume_step": "0.001",
        }

    async def test_entry_price_and_deviation_are_mandatory_and_precision_checked(self):
        with self.assertRaises(ValueError):
            await self._open(price="1.085001")
        with self.assertRaises(ValueError):
            await self._open(deviation="-1")
        self.assertEqual(self.transport.calls, [])

    async def test_bad_ack_is_not_accepted_as_a_valid_order(self):
        self.transport.response = {
            "operation_id": "not-numeric",
            "client_request_id": "idem-12345",
            "status": "accepted",
        }
        with self.assertRaises(Exception):
            await self._open()


    async def test_modify_order_uses_signed_patch_and_requires_preflight(self):
        result = await self.client.modify_order(
            order_id="12345", idempotency_key="idem-12345",
            stop_loss_price="1.08100",
        )
        self.assertEqual(result["status"], "accepted")
        method, url, headers, body, timeout = self.transport.calls[-1]
        self.assertEqual(method, "PATCH")
        self.assertTrue(url.endswith("/orders/12345"))
        self.assertEqual(json.loads(body)["stop_loss_price"], "1.08100")
        self.assertEqual(headers["EXN-IDEMPOTENCY-KEY"], "idem-12345")

    async def test_cancel_order_uses_signed_delete_and_close_only_account(self):
        self.read.account["settings"]["account_status"] = "close_only"
        result = await self.client.cancel_order(
            order_id="12345", idempotency_key="idem-12345",
        )
        self.assertEqual(result["status"], "accepted")
        method, url, headers, body, timeout = self.transport.calls[-1]
        self.assertEqual(method, "DELETE")
        self.assertTrue(url.endswith("/orders/12345"))
        self.assertIsNone(body)

    async def test_close_position_supports_partial_close_and_requires_price_for_deviation(self):
        result = await self.client.close_position(
            position_id="12345", idempotency_key="idem-12345",
            volume="0.01", price="1.08500", deviation="2",
        )
        self.assertEqual(result["status"], "accepted")
        method, url, headers, body, timeout = self.transport.calls[-1]
        self.assertEqual(method, "DELETE")
        self.assertIn("/positions/12345?", url)
        self.assertIn("volume=0.01", url)
        self.assertIn("price=1.08500", url)
        self.assertIn("deviation=2", url)
        self.assertIsNone(body)
        with self.assertRaises(ValueError):
            await self.client.close_position(
                position_id="12345", idempotency_key="idem-12345",
                deviation="2",
            )

    async def test_capped_close_requires_instant_execution(self):
        self.read._get_json = self._market_conditions_market_mode
        with self.assertRaises(AsyncTradingDisabled):
            await self.client.close_position(
                position_id="12345", idempotency_key="idem-12345",
                price="1.08500", deviation="2",
            )
        self.assertEqual(self.transport.calls, [])

    async def test_close_rejects_negative_deviation_and_excess_price_precision(self):
        with self.assertRaises(ValueError):
            await self.client.close_position(
                position_id="12345", idempotency_key="idem-12345",
                price="1.08500", deviation="-1",
            )
        with self.assertRaises(ValueError):
            await self.client.close_position(
                position_id="12345", idempotency_key="idem-12345",
                price="1.085001", deviation="2",
            )
        self.assertEqual(self.transport.calls, [])

    async def test_modify_order_is_blocked_for_close_only_account(self):
        self.read.account["settings"]["account_status"] = "close_only"
        with self.assertRaises(AsyncTradingDisabled):
            await self.client.modify_order(
                order_id="12345", idempotency_key="idem-12345",
                stop_loss_price="1.08100",
            )
        self.assertEqual(self.transport.calls, [])

    async def test_operation_status_is_signed_get_and_validated(self):
        self.transport.response = {
            "operation_id": "987654321",
            "client_request_id": "idem-12345",
            "status": "confirmed",
        }
        result = await self.client.read_operation_status(
            "987654321", expected_client_request_id="idem-12345"
        )
        self.assertEqual(result["status"], "confirmed")
        method, url, headers, body, timeout = self.transport.calls[0]
        self.assertEqual(method, "GET")
        self.assertTrue(url.endswith("/operations/987654321"))
        self.assertIsNone(body)
        self.assertEqual(headers["EXN-IDEMPOTENCY-KEY"], "")

    async def test_invalid_operation_status_is_rejected(self):
        self.transport.response = {
            "operation_id": "987654321",
            "status": "filled",
        }
        with self.assertRaises(Exception):
            await self.client.read_operation_status(
                "987654321", expected_client_request_id="idem-12345"
            )

    async def test_operation_status_must_match_original_request_id(self):
        self.transport.response = {
            "operation_id": "987654321",
            "client_request_id": "different-request",
            "status": "confirmed",
        }
        with self.assertRaises(Exception):
            await self.client.read_operation_status(
                "987654321", expected_client_request_id="idem-12345"
            )


if __name__ == "__main__":
    unittest.main()
