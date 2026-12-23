"""ASGI-level tests for authenticated, read-only backend routes."""
import asyncio
import unittest
from types import SimpleNamespace
from unittest.mock import patch

import httpx

from backend import app as backend_module
from exness_api.market_data import MarketDataValidationError
from exness_api.read_only_client import ExnessApiError


TOKEN = "unit-test-backend-token-with-at-least-32-characters"


class _FakeAccountClient:
    async def discover_access_point(self):
        return "https://access-point.example"

    async def read_account(self):
        return {"account_id": "123456789", "is_demo": True, "currency": "USD"}

    async def read_trading_snapshot(self):
        return {
            "open_orders": [],
            "open_positions": [{"position_id": "p-1", "instrument": "EURUSD"}],
            "account_state": {"balance": "10.00"},
        }


class _FakeHistoryClient(_FakeAccountClient):
    async def read_deals_history(self, **kwargs):
        return {
            "items": [{
                "event_time": "2026-12-18T10:00:00Z",
                "deal": {
                    "deal_id": "d-1", "position_id": "123",
                    "instrument": "EURUSD", "type": "close",
                    "profit": {"amount": "2.50", "currency": "USD"},
                    "commission": "-0.10", "swap": "0",
                    "private_field": "must-not-leak",
                },
            }],
            "next_cursor": None,
        }


class _FakeMarketData:
    async def read_instruments(self):
        return ["EURUSD", "GBPUSD"]

    async def read_candles(self, **kwargs):
        return [{
            "time": "2026-12-12T10:00:00Z",
            "open": 1.1, "high": 1.2, "low": 1.0, "close": 1.15,
            "volume": 12,
        }]

    async def read_instrument_conditions(self, instrument):
        return {
            "instrument": instrument,
            "point_digits": 5,
            "trade_mode": "enabled",
            "volume_min": "0.01",
            "volume_max": "50",
            "volume_step": "0.01",
        }


class BackendReadOnlyRouteTests(unittest.TestCase):
    def setUp(self):
        self.config = SimpleNamespace(
            api_token=TOKEN,
            demo_account_verified=True,
            exness=SimpleNamespace(account_id="123456789"),
        )

    def request(self, method, path, **kwargs):
        async def scenario():
            transport = httpx.ASGITransport(app=backend_module.app)
            async with httpx.AsyncClient(
                transport=transport, base_url="https://isaac.test"
            ) as client:
                return await client.request(method, path, **kwargs)
        with patch.object(backend_module, "_request_environment", return_value={
            "ISAAC_WORKER_NAME": "isaac-ai-trusted-backend",
            "ISAAC_WORKER_MODE": "TRUSTED_DEMO_EXECUTION",
            "ISAAC_DEMO_EXECUTION_ENABLED": "true",
        }):
            return asyncio.run(scenario())

    def test_status_requires_bearer_and_does_not_claim_live_readiness(self):
        with patch.object(backend_module, "_load_config", return_value=self.config):
            missing = self.request("GET", "/v1/status")
            wrong = self.request(
                "GET", "/v1/status", headers={"Authorization": "Bearer wrong"}
            )
            valid = self.request(
                "GET", "/v1/status",
                headers={"Authorization": f"Bearer {TOKEN}"},
            )

        self.assertEqual(missing.status_code, 401)
        self.assertEqual(wrong.status_code, 401)
        self.assertEqual(valid.status_code, 200)
        payload = valid.json()
        self.assertFalse(payload["broker_connected"])
        self.assertFalse(payload["market_data_ready"])
        self.assertFalse(payload["automated_trading_enabled"])
        self.assertEqual(payload["account_mode"], "DEMO_ONLY")
        self.assertNotIn(TOKEN, valid.text)

    def test_status_reports_authoritative_news_clearance(self):
        async def diagnostic(request, authorization):
            return {
                "broker_demo_account_verified": True,
                "eurusd_instrument_ready": True,
                "signed_tick_probe_ready": True,
                "strategy_context_ready": True,
                "news_clearance_ready": True,
                "trusted_execution_runtime_ready": True,
                "automated_trading_enabled": False,
                "durable_journal_ready": True,
            }
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(backend_module, "automation_diagnostics", side_effect=diagnostic),
            patch.object(backend_module, "_request_environment", return_value={
                "ISAAC_WORKER_NAME": "isaac-ai-trusted-backend",
                "ISAAC_WORKER_MODE": "TRUSTED_DEMO_EXECUTION",
            }),
        ):
            response = self.request(
                "GET", "/v1/status",
                headers={"Authorization": f"Bearer {TOKEN}"},
            )
        self.assertEqual(response.status_code, 200)
        self.assertTrue(response.json()["news_clearance_ready"])

    def test_demo_order_route_is_disabled_by_default_and_sends_no_order(self):
        headers = {"Authorization": f"Bearer {TOKEN}"}
        payload = {
            "intent_id": "safe-test-0001",
            "idempotency_key": "safe-test-idem-0001",
            "plan": {"allowed": True, "symbol": "EURUSD", "account_mode": "DEMO"},
            "requested_volume": "0.01",
            "entry_price": "1.10000",
            "deviation": "2",
        }
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(backend_module, "_demo_execution_authorized", return_value=False),
        ):
            response = self.request(
                "POST", "/v1/demo/positions/open",
                headers=headers, json=payload,
            )

        self.assertEqual(response.status_code, 403)
        self.assertIn("no broker order was sent", response.json()["detail"].lower())


    def test_demo_order_route_requires_running_controller_even_when_deployment_flag_is_true(self):
        class Journal:
            async def read_automation_state(self):
                # Missing durable state is represented as the safe PAUSED state.
                return {
                    "state": "PAUSED", "execution_enabled": False,
                    "order_submission_enabled": False,
                }

        journal = Journal()
        headers = {"Authorization": f"Bearer {TOKEN}"}
        payload = {
            "intent_id": "safe-test-0002",
            "idempotency_key": "safe-test-idem-0002",
            "plan": {"allowed": True, "symbol": "EURUSD", "account_mode": "DEMO"},
            "requested_volume": "0.01",
            "entry_price": "1.10000",
            "deviation": "2",
        }
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(backend_module, "_request_environment", return_value={
                "ISAAC_WORKER_NAME": "isaac-ai-trusted-backend",
                "ISAAC_WORKER_MODE": "TRUSTED_DEMO_EXECUTION",
                "ISAAC_DEMO_EXECUTION_ENABLED": "true",
            }),
            patch.object(backend_module, "_execution_journal", return_value=journal),
            patch.object(backend_module, "_journal_ready", return_value=True),
        ):
            response = self.request(
                "POST", "/v1/demo/positions/open",
                headers=headers, json=payload,
            )

        self.assertEqual(response.status_code, 409)
        self.assertIn("stopped", response.json()["detail"].lower())
        self.assertIn("no broker order was sent", response.json()["detail"].lower())

    def test_account_verification_requires_broker_confirmed_demo_identity(self):
        headers = {"Authorization": f"Bearer {TOKEN}"}
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(backend_module, "_read_only_client", return_value=_FakeAccountClient()),
        ):
            denied = self.request("GET", "/v1/account/verification")
            allowed = self.request("GET", "/v1/account/verification", headers=headers)

        self.assertEqual(denied.status_code, 401)
        self.assertEqual(allowed.status_code, 200)
        self.assertEqual(allowed.json()["account_mode"], "DEMO")
        self.assertTrue(allowed.json()["account_verified"])
        self.assertFalse(allowed.json()["order_execution_enabled"])

    def test_account_verification_blocks_non_demo_and_malformed_identity(self):
        headers = {"Authorization": f"Bearer {TOKEN}"}

        class NonDemo:
            async def discover_access_point(self):
                return "https://access-point.example"

            async def read_account(self):
                return {"account_id": "123456789", "is_demo": False}

        class UnknownMode:
            async def discover_access_point(self):
                return "https://access-point.example"

            async def read_account(self):
                return {"account_id": "123456789"}

        for fake, expected in ((NonDemo(), 403), (UnknownMode(), 502)):
            with (
                patch.object(backend_module, "_load_config", return_value=self.config),
                patch.object(backend_module, "_read_only_client", return_value=fake),
            ):
                response = self.request("GET", "/v1/account/verification", headers=headers)
            self.assertEqual(response.status_code, expected)
            self.assertNotIn("currency", response.text)
            if expected == 502:
                self.assertIn("did not confirm DEMO", response.text)

    def test_trading_snapshot_requires_auth_and_returns_broker_snapshot(self):
        headers = {"Authorization": f"Bearer {TOKEN}"}
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(backend_module, "_read_only_client", return_value=_FakeAccountClient()),
        ):
            denied = self.request("GET", "/v1/trading/snapshot")
            allowed = self.request("GET", "/v1/trading/snapshot", headers=headers)

        self.assertEqual(denied.status_code, 401)
        self.assertEqual(allowed.status_code, 200)
        payload = allowed.json()
        self.assertEqual(payload["source"], "EXNESS_SIGNED_READ_ONLY")
        self.assertEqual(payload["snapshot"]["open_positions"][0]["instrument"], "EURUSD")

    def test_trading_history_is_authenticated_bounded_and_sanitized(self):
        headers = {"Authorization": f"Bearer {TOKEN}"}
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(backend_module, "_read_only_client", return_value=_FakeHistoryClient()),
        ):
            denied = self.request("GET", "/v1/trading/history")
            allowed = self.request("GET", "/v1/trading/history", headers=headers)

        self.assertEqual(denied.status_code, 401)
        self.assertEqual(allowed.status_code, 200)
        payload = allowed.json()
        self.assertEqual(payload["source"], "EXNESS_SIGNED_DEAL_HISTORY")
        self.assertEqual(payload["count"], 1)
        self.assertTrue(payload["history_complete"])
        self.assertFalse(payload["order_execution_enabled"])
        self.assertNotIn("private_field", allowed.text)

    def test_news_clearance_route_is_authenticated_and_never_enables_orders(self):
        class ClearCalendar:
            async def clearance(self, *, now_ms):
                return {
                    "status": "clear", "source": "trusted-calendar",
                    "checked_at_ms": now_ms - 1000,
                    "coverage_start_ms": now_ms - 3_600_000,
                    "coverage_end_ms": now_ms + 86_400_000,
                    "relevant_event_count": 0, "blocking_events": [],
                }

        headers = {"Authorization": f"Bearer {TOKEN}"}
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(backend_module, "_calendar_gate", return_value=ClearCalendar()),
        ):
            denied = self.request("GET", "/v1/news/clearance")
            allowed = self.request("GET", "/v1/news/clearance", headers=headers)

        self.assertEqual(denied.status_code, 401)
        self.assertEqual(allowed.status_code, 200)
        self.assertEqual(allowed.json()["status"], "clear")
        self.assertFalse(allowed.json()["order_execution_enabled"])

    def test_news_clearance_provider_failure_returns_no_clearance(self):
        class BrokenCalendar:
            async def clearance(self, *, now_ms):
                raise backend_module.CalendarProviderError("private provider detail")

        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(backend_module, "_calendar_gate", return_value=BrokenCalendar()),
        ):
            response = self.request(
                "GET", "/v1/news/clearance",
                headers={"Authorization": f"Bearer {TOKEN}"},
            )

        self.assertEqual(response.status_code, 503)
        self.assertIn("no-trade required", response.text)
        self.assertNotIn("private provider detail", response.text)

    def test_instruments_route_returns_only_authenticated_read_only_data(self):
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(
                backend_module, "_market_data_client",
                return_value=_FakeMarketData(),
            ) as make_client,
        ):
            denied = self.request("GET", "/v1/market-data/instruments")
            allowed = self.request(
                "GET", "/v1/market-data/instruments",
                headers={"Authorization": f"Bearer {TOKEN}"},
            )

        self.assertEqual(denied.status_code, 401)
        self.assertEqual(allowed.status_code, 200)
        self.assertEqual(allowed.json()["instruments"], ["EURUSD", "GBPUSD"])
        self.assertEqual(make_client.call_count, 1)

    def test_instrument_conditions_route_is_authenticated_and_read_only(self):
        headers = {"Authorization": f"Bearer {TOKEN}"}
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(
                backend_module, "_market_data_client",
                return_value=_FakeMarketData(),
            ) as make_client,
        ):
            denied = self.request("GET", "/v1/market-data/instruments/EURUSD/conditions")
            allowed = self.request(
                "GET", "/v1/market-data/instruments/EURUSD/conditions",
                headers=headers,
            )

        self.assertEqual(denied.status_code, 401)
        self.assertEqual(allowed.status_code, 200)
        payload = allowed.json()
        self.assertEqual(payload["instrument"], "EURUSD")
        self.assertEqual(payload["source"], "EXNESS_SIGNED_READ_ONLY")
        self.assertEqual(payload["conditions"]["volume_step"], "0.01")
        self.assertEqual(make_client.call_count, 1)

    def test_candles_route_validates_and_returns_broker_source(self):
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(
                backend_module, "_market_data_client",
                return_value=_FakeMarketData(),
            ),
        ):
            response = self.request(
                "GET",
                "/v1/market-data/candles?instrument=EURUSD&timeframe=M15&from_time=2026-12-12T10:00:00Z&count=1",
                headers={"Authorization": f"Bearer {TOKEN}"},
            )

        self.assertEqual(response.status_code, 200)
        payload = response.json()
        self.assertEqual(payload["source"], "EXNESS_SIGNED_READ_ONLY")
        self.assertEqual(payload["instrument"], "EURUSD")
        self.assertEqual(len(payload["candles"]), 1)

    def test_broker_validation_and_transport_errors_are_sanitized(self):
        class InvalidData:
            async def read_instruments(self):
                raise MarketDataValidationError("private broker response detail")

        class Unavailable:
            async def read_instruments(self):
                raise ExnessApiError("private transport detail")

        headers = {"Authorization": f"Bearer {TOKEN}"}
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(backend_module, "_market_data_client", return_value=InvalidData()),
        ):
            invalid = self.request(
                "GET", "/v1/market-data/instruments", headers=headers
            )
        with (
            patch.object(backend_module, "_load_config", return_value=self.config),
            patch.object(backend_module, "_market_data_client", return_value=Unavailable()),
        ):
            unavailable = self.request(
                "GET", "/v1/market-data/instruments", headers=headers
            )

        self.assertEqual(invalid.status_code, 502)
        self.assertEqual(unavailable.status_code, 502)
        self.assertNotIn("private broker response detail", invalid.text)
        self.assertNotIn("private transport detail", unavailable.text)


if __name__ == "__main__":
    unittest.main()
