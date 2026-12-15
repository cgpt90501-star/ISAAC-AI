"""Read-only automation diagnostics route tests."""
import asyncio
import unittest
from types import SimpleNamespace
from unittest.mock import patch

import httpx
from backend import app as backend_module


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
    async def read_instruments(self):
        return ["EURUSD"]

    async def read_instrument_conditions(self, instrument):
        return {
            "instrument": instrument, "trade_mode": "enabled",
            "exec_mode": "instant", "point_digits": 5,
        }



class _TickStream:
    def __init__(self, client):
        self.closed = False

    async def connect_ticks(self, instruments):
        assert instruments == ("EURUSD",)

    async def receive_strategy_quote(self, instrument, timeout_seconds):
        assert instrument == "EURUSD"
        return {
            "source": "EXNESS_SIGNED_TICKS", "instrument": "EURUSD",
            "timestamp_ms": __import__("time").time_ns() // 1_000_000,
            "bid": 1.08000, "ask": 1.08010,
        }

    async def close(self):
        self.closed = True


class AutomationDiagnosticsTests(unittest.TestCase):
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

        with (
            patch.object(backend_module, "_load_config", return_value=config),
            patch.object(backend_module, "_read_only_client", return_value=_ReadClient()),
            patch.object(backend_module, "_market_data_client", return_value=_MarketClient()),
            patch.object(backend_module, "_journal_ready", return_value=True),
            patch("exness_api.cloudflare_stream_client.CloudflareExnessStream", _TickStream),
        ):
            response = asyncio.run(request())

        self.assertEqual(response.status_code, 200)
        result = response.json()
        self.assertTrue(result["broker_demo_account_verified"])
        self.assertTrue(result["broker_snapshot_ready"])
        self.assertTrue(result["eurusd_instrument_ready"])
        self.assertTrue(result["signed_tick_probe_ready"])
        self.assertIsInstance(result["signed_tick_timestamp_ms"], int)
        self.assertTrue(result["durable_journal_ready"])
        self.assertFalse(result["order_execution_enabled"])
        self.assertFalse(result["automated_trading_enabled"])
        self.assertIn("signed_tick_and_transaction_event_runtime_not_wired", result["blockers"])
        self.assertNotIn(TOKEN, response.text)


if __name__ == "__main__":
    unittest.main()
