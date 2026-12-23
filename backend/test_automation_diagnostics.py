"""Read-only automation diagnostics route tests."""
import asyncio
import unittest
from types import SimpleNamespace
from unittest.mock import patch

import httpx
from backend import app as backend_module
from exness_api.read_only_client import ExnessApiError
from backend.shared_exness_cache import clear_shared_exness_cache


TOKEN = "unit-test-backend-token-with-at-least-32-characters"


class _ReadClient:
    async def read_account(self):
        return {
            "account_id": "123456789", "is_demo": True,
            "settings": {"account_status": "active", "trade_mode": "enabled"},
        }

    async def read_trading_snapshot(self):
        return {
            "orders": [], "positions": [],
            "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"},
        }


class _MarketClient:
    def __init__(self):
        self.candle_requests = []

    async def read_instruments(self):
        return ["EURUSD"]

    async def read_instrument_conditions(self, instrument):
        return {
            "instrument": instrument, "trade_mode": "enabled",
            "exec_mode": "instant", "point_digits": 5,
        }

    async def read_candles(self, *, instrument, timeframe, from_time, count, price_type):
        self.candle_requests.append((instrument, timeframe, count, price_type))
        now = __import__("time").time_ns() // 1_000_000
        interval = {"M15": 15, "H1": 60, "H4": 240}[timeframe] * 60_000
        last_open = now - interval - 60_000
        return [{
            "time": __import__("datetime").datetime.fromtimestamp(
                (last_open - (count - index - 1) * interval) / 1000,
                tz=__import__("datetime").timezone.utc,
            ).isoformat().replace("+00:00", "Z"),
            "bid": {"open": 1.08, "high": 1.081, "low": 1.079, "close": 1.08},
            "volume": 1,
        } for index in range(count)]



class _TickStream:
    def __init__(self, client):
        self.closed = False
        self.stream_kind = None
        self.snapshot_ready = False
        self.reconciliation_required = True
        self.ready_for_strategy = False

    async def connect_ticks(self, instruments):
        assert instruments == ("EURUSD",)
        self.stream_kind = "ticks"

    async def receive_strategy_quote(self, instrument, timeout_seconds):
        assert instrument == "EURUSD"
        return {
            "source": "EXNESS_SIGNED_TICKS",
            "timestamp_ms": __import__("time").time_ns() // 1_000_000,
            "bid": 1.08000, "ask": 1.08010,
        }

    async def connect_events(self, events):
        assert events == ("transactions", "account_state")
        self.stream_kind = "events"

    async def receive_event(self, timeout_seconds):
        return {
            "event_type": "trading_state_snapshot",
            "payload": {
                "orders": [], "positions": [],
                "account_state": {
                    "balance": "100.00", "equity": "100.00", "used_margin": "0",
                },
            },
        }

    async def mark_reconciled(self, snapshot):
        self.snapshot_ready = True
        self.reconciliation_required = False
        self.ready_for_strategy = True

    async def close(self):
        self.closed = True


class _Calendar:
    async def clearance(self, *, now_ms):
        return {"status":"clear","source":"test-calendar","checked_at_ms":now_ms,
                "fetched_at_ms":now_ms,"coverage_start_ms":now_ms-3_600_000,
                "coverage_end_ms":now_ms+86_400_000,"relevant_event_count":0,
                "blocking_events":[],"events":[]}


class AutomationDiagnosticsTests(unittest.TestCase):
    def setUp(self):
        clear_shared_exness_cache()

    def tearDown(self):
        clear_shared_exness_cache()

    def test_health_reports_worker_demo_authorization_without_exposing_secrets(self):
        config = SimpleNamespace(api_token=TOKEN, exness=SimpleNamespace(account_id="123456789"))
        request = backend_module.Request({
            "type": "http", "asgi": {"version": "3.0"}, "http_version": "1.1",
            "method": "GET", "scheme": "https", "path": "/health",
            "raw_path": b"/health", "query_string": b"",
            "headers": [], "client": ("127.0.0.1", 12345), "server": ("test", 443),
        })
        with (
            patch.object(backend_module, "_load_config", return_value=config),
            patch.object(backend_module, "_journal_ready", return_value=True),
            patch.object(backend_module, "_request_environment", return_value={
                "ISAAC_WORKER_NAME": "isaac-exness-diagnostics",
                "ISAAC_WORKER_MODE": "READ_ONLY_DEMO_DIAGNOSTICS",
                "ISAAC_DEMO_EXECUTION_ENABLED": "true",
                "ISAAC_DIAGNOSTIC_TOKEN": TOKEN,
            }),
        ):
            response = asyncio.run(backend_module.health(request))
        self.assertEqual(response.status_code, 200)
        payload = response.body.decode("utf-8")
        self.assertIn('"demo_execution_authorized":false', payload)
        self.assertNotIn(TOKEN, payload)

    def test_diagnostics_probes_read_only_dependencies_but_never_enables_execution(self):
        config = SimpleNamespace(
            api_token=TOKEN,
            exness=SimpleNamespace(account_id="123456789"),
        )

        async def request():
            transport = httpx.ASGITransport(app=backend_module.app)
            async with httpx.AsyncClient(transport=transport, base_url="https://isaac.test") as client:
                return await client.get(
                    "/v1/automation/diagnostics",
                    headers={"Authorization": f"Bearer {TOKEN}"},
                )

        class _Journal:
            async def create_intent(self, *args):
                return {"created": True}
            async def append_event(self, event_id, *args):
                return {"recorded": True, "event_id": event_id}

        class _ReconciledStream:
            ready_for_strategy = True
            reconciliation_required = False
            async def close(self):
                self.closed = True

        runtime_calls = []
        runtime_streams = []
        async def runtime_factory(**_kwargs):
            runtime_calls.append(True)
            stream = _ReconciledStream()
            runtime_streams.append(stream)
            return {
                "source": "ISAAC_TRUSTED_DEMO_RUNTIME",
                "execution_enabled": False,
                "coordinator": SimpleNamespace(enabled=False),
                "stream": stream,
            }

        market_client = _MarketClient()
        with (
            patch.object(backend_module, "_load_config", return_value=config),
            patch.object(backend_module, "_read_only_client", return_value=_ReadClient()),
            patch.object(backend_module, "_market_data_client", return_value=market_client),
            patch.object(backend_module, "_journal_ready", return_value=True),
            patch.object(backend_module, "_execution_journal", return_value=_Journal()),
            patch.object(backend_module, "_calendar_gate", return_value=_Calendar()),
            patch("backend.demo_runtime.create_demo_execution_coordinator", runtime_factory),
            patch("exness_api.cloudflare_stream_client.CloudflareExnessStream", _TickStream),
        ):
            response = asyncio.run(request())

        self.assertEqual(response.status_code, 200)
        result = response.json()
        self.assertTrue(result["demo_account_identity_verified"])
        self.assertTrue(result["account_trading_enabled"])
        self.assertEqual(result["broker_account_status"], "active")
        self.assertEqual(result["broker_trade_mode"], "enabled")
        self.assertTrue(result["broker_demo_account_verified"])
        self.assertTrue(result["broker_snapshot_ready"])
        self.assertTrue(result["eurusd_instrument_ready"])
        self.assertTrue(result["signed_tick_probe_ready"])
        self.assertIsInstance(result["signed_tick_timestamp_ms"], int)
        self.assertEqual(result["signed_bid"], 1.08000)
        self.assertEqual(result["signed_ask"], 1.08010)
        self.assertEqual(
            [(frame, count) for _symbol, frame, count, _price in market_client.candle_requests],
            [("M15", 60), ("H1", 205), ("H4", 205)],
        )
        self.assertTrue(result["strategy_context_ready"])
        self.assertEqual(
            {frame: len(result["market_candles"][frame]) for frame in ("M15", "H1", "H4")},
            {"M15": 60, "H1": 205, "H4": 205},
        )
        self.assertNotIn("M5", result["market_candles"])
        self.assertTrue(result["news_clearance_ready"])
        self.assertEqual(result["strategy_context"]["data_quality_ok"], True)
        self.assertIn("ema50_h1", result["strategy_context"])
        self.assertIn("ema200_h4", result["strategy_context"])
        self.assertIn("h1_support", result["strategy_context"])
        self.assertIn("h1_resistance", result["strategy_context"])
        self.assertIn("m15_pattern", result["strategy_context"])
        self.assertTrue(result["strategy_context"]["execution_price_valid"])
        self.assertEqual(result["strategy_signal"]["label"], "NO TRADE")
        self.assertFalse(result["strategy_signal_ready"])
        self.assertFalse(result["trade_plan"]["allowed"])
        self.assertIn("reason", result["trade_plan"])
        self.assertTrue(result["durable_journal_ready"])
        self.assertTrue(result["transaction_stream_reconciliation_ready"])
        self.assertEqual(len(runtime_calls), 1)
        self.assertTrue(runtime_streams[0].closed)
        self.assertFalse(result["order_execution_enabled"])
        self.assertFalse(result["automated_trading_enabled"])
        self.assertNotIn("durable_transaction_stream_reconciliation_unavailable", result["blockers"])
        self.assertFalse(result["automation_controller_ready"])
        self.assertIn("persistent_automation_controller_unavailable", result["blockers"])
        self.assertNotIn(TOKEN, response.text)


    def test_diagnostics_never_auto_starts_and_does_not_require_its_own_position_monitor(self):
        config = SimpleNamespace(api_token=TOKEN, exness=SimpleNamespace(account_id="123456789"))
        class _Journal:
            def __init__(self): self.write_calls = 0
            async def create_intent(self, *args): return {"created": True}
            async def append_event(self, event_id, *args): return {"recorded": True, "event_id": event_id}
            async def monitor_health(self): return {"scheduler_ready": False}
            async def read_automation_state(self):
                return {"state":"STOPPED","execution_enabled":False,"order_submission_enabled":False}
            async def write_automation_state(self, *args, **kwargs):
                self.write_calls += 1
                raise AssertionError("Diagnostics must never start trading.")
        journal = _Journal()
        async def request():
            transport = httpx.ASGITransport(app=backend_module.app)
            async with httpx.AsyncClient(transport=transport, base_url="https://isaac.test") as client:
                return await client.get("/v1/automation/diagnostics",
                    headers={"Authorization":f"Bearer {TOKEN}"})
        class ReconciledRuntimeStream:
            ready_for_strategy = True
            reconciliation_required = False
            async def close(self):
                self.closed = True
        async def runtime_factory(**kwargs):
            return {"source":"ISAAC_TRUSTED_DEMO_RUNTIME","execution_enabled":False,
                    "coordinator":SimpleNamespace(enabled=False),
                    "stream":ReconciledRuntimeStream()}
        with (
            patch.object(backend_module,"_load_config",return_value=config),
            patch.object(backend_module,"_read_only_client",return_value=_ReadClient()),
            patch.object(backend_module,"_market_data_client",return_value=_MarketClient()),
            patch.object(backend_module,"_journal_ready",return_value=True),
            patch.object(backend_module,"_execution_journal",return_value=journal),
            patch.object(backend_module,"_calendar_gate",return_value=_Calendar()),
            patch.object(backend_module,"_request_environment",return_value={
                "ISAAC_DEMO_EXECUTION_ENABLED":"true","ISAAC_DIAGNOSTIC_TOKEN":TOKEN,
                 "ISAAC_WORKER_NAME":"isaac-exness-diagnostics","ISAAC_WORKER_MODE":"READ_ONLY_DEMO_DIAGNOSTICS"}),
            patch("exness_api.cloudflare_stream_client.CloudflareExnessStream",_TickStream),
            patch("backend.demo_runtime.create_demo_execution_coordinator",runtime_factory),
        ):
            response = asyncio.run(request())
        self.assertEqual(response.status_code,200)
        result=response.json()
        self.assertTrue(result["readiness_passed"])
        self.assertFalse(result["persistent_position_monitor_scheduler_ready"])
        self.assertNotIn("durable_position_monitor_scheduler_unavailable", result["blockers"])
        self.assertFalse(result["auto_started_after_readiness"])
        self.assertEqual(result["controller_state"],"STOPPED")
        self.assertFalse(result["automated_trading_enabled"])
        self.assertEqual(journal.write_calls,0)

    def test_demo_identity_is_distinguished_from_disabled_trading_permission(self):
        config = SimpleNamespace(
            api_token=TOKEN,
            exness=SimpleNamespace(account_id="123456789"),
        )

        class DisabledTradeClient(_ReadClient):
            async def read_account(self):
                return {
                    "account_id": "123456789", "is_demo": True,
                    "settings": {"account_status": "active", "trade_mode": "trading_disabled"},
                }

        async def request():
            transport = httpx.ASGITransport(app=backend_module.app)
            async with httpx.AsyncClient(transport=transport, base_url="https://isaac.test") as client:
                return await client.get(
                    "/v1/automation/diagnostics",
                    headers={"Authorization": f"Bearer {TOKEN}"},
                )

        class _Journal:
            async def monitor_health(self):
                return {"scheduler_ready": True}

        with (
            patch.object(backend_module, "_load_config", return_value=config),
            patch.object(backend_module, "_read_only_client", return_value=DisabledTradeClient()),
            patch.object(backend_module, "_market_data_client", return_value=_MarketClient()),
            patch.object(backend_module, "_journal_ready", return_value=True),
            patch.object(backend_module, "_execution_journal", return_value=_Journal()),
            patch("exness_api.cloudflare_stream_client.CloudflareExnessStream", _TickStream),
        ):
            response = asyncio.run(request())

        self.assertEqual(response.status_code, 200)
        result = response.json()
        self.assertTrue(result["demo_account_identity_verified"])
        self.assertFalse(result["account_trading_enabled"])
        self.assertFalse(result["broker_demo_account_verified"])
        self.assertEqual(result["broker_trade_mode"], "trading_disabled")

    def test_probe_errors_include_safe_upstream_status_and_code(self):
        config = SimpleNamespace(
            api_token=TOKEN,
            exness=SimpleNamespace(account_id="123456789"),
        )

        class FailingReadClient(_ReadClient):
            async def read_account(self):
                raise ExnessApiError("Private key must not appear", http_status=401, broker_code=1001)

        async def request():
            transport = httpx.ASGITransport(app=backend_module.app)
            async with httpx.AsyncClient(transport=transport, base_url="https://isaac.test") as client:
                return await client.get(
                    "/v1/automation/diagnostics",
                    headers={"Authorization": f"Bearer {TOKEN}"},
                )

        class _Journal:
            async def monitor_health(self):
                return {"scheduler_ready": True}

        with (
            patch.object(backend_module, "_load_config", return_value=config),
            patch.object(backend_module, "_read_only_client", return_value=FailingReadClient()),
            patch.object(backend_module, "_market_data_client", return_value=_MarketClient()),
            patch.object(backend_module, "_journal_ready", return_value=True),
            patch.object(backend_module, "_execution_journal", return_value=_Journal()),
            patch("exness_api.cloudflare_stream_client.CloudflareExnessStream", _TickStream),
        ):
            response = asyncio.run(request())

        self.assertEqual(response.status_code, 200)
        detail = response.json()["probe_errors"]["demo_account"]
        self.assertEqual(detail["upstream_http_status"], 401)
        self.assertEqual(detail["exness_error_code"], 1001)
        self.assertEqual(detail["safe_message"], "Private key must not appear")
        self.assertNotIn(TOKEN, response.text)


if __name__ == "__main__":
    unittest.main()
