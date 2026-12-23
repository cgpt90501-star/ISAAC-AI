"""Trusted DEMO risk telemetry endpoint tests; no broker mutations are permitted."""
import unittest
from types import SimpleNamespace
from unittest.mock import patch
import httpx
import backend.app as backend_module
from backend.shared_exness_cache import clear_shared_exness_cache

TOKEN = "b" * 48

class _ReadOnlyClient:
    async def read_account(self):
        return {"account_id":"123456789","is_demo":True}
    async def read_trading_snapshot(self):
        return {"snapshot":{
            "account_state":{"balance":"10000.00","equity":"9900.00",
                             "free_margin":"9500.00","margin":"400.00"},
            "positions":[{"instrument":"EURUSD","state":"open","position_id":"20001"}],
        }}

class _Journal:
    def __init__(self): self.recorded=None; self.risk_args=None
    async def record_account_snapshot(self,*args): self.recorded=args; return {"recorded":True}
    async def get_risk_state(self,**kwargs):
        self.risk_args=kwargs
        return {"allowed":True,"daily_loss_pct":0.5,"daily_profit_pct":0.0,
                "weekly_loss_pct":0.5,"drawdown_pct":1.0,"trades_today":1,
                "daily_losses":0,"consecutive_losses":0,"open_positions":kwargs["open_positions"],
                "max_open_positions":2,"risk_percent":kwargs["risk_percent"],"reasons":[]}

class RiskStateRouteTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        clear_shared_exness_cache()

    async def asyncTearDown(self):
        clear_shared_exness_cache()

    async def _request(self, *, enabled=True):
        journal=_Journal()
        config=SimpleNamespace(exness=SimpleNamespace(account_id="123456789"))
        transport=httpx.ASGITransport(app=backend_module.app)
        async with httpx.AsyncClient(transport=transport,base_url="https://isaac.test") as client:
            with (
                patch.object(backend_module,"_require_config",return_value=config),
                patch.object(backend_module,"_request_environment",return_value={
                    "ISAAC_DEMO_EXECUTION_ENABLED":"true" if enabled else "false",
                    "ISAAC_WORKER_NAME":"isaac-ai-trusted-backend" if enabled else "isaac-exness-diagnostics",
                    "ISAAC_WORKER_MODE":"TRUSTED_DEMO_EXECUTION" if enabled else "READ_ONLY_DEMO_DIAGNOSTICS"}),
                patch.object(backend_module,"_execution_journal",return_value=journal),
                patch.object(backend_module,"_journal_ready",return_value=True),
                patch.object(backend_module,"_read_only_client",return_value=_ReadOnlyClient()),
                patch("exness_api.stream_validation.validate_trading_state_snapshot",return_value=True),
            ):
                response=await client.get("/v1/risk/state?proposed_volume=0.02",
                    headers={"Authorization":f"Bearer {TOKEN}"})
        return response,journal

    async def test_risk_snapshot_is_demo_only_and_records_live_metrics(self):
        response,journal=await self._request(enabled=True)
        self.assertEqual(response.status_code,200)
        body=response.json()
        self.assertTrue(body["read_only"])
        self.assertTrue(body["demo_account_verified"])
        self.assertEqual(body["account_mode"],"DEMO_ONLY")
        self.assertEqual(body["free_margin"],"9500.00")
        self.assertEqual(body["open_eurusd_positions"],1)
        self.assertTrue(journal.recorded)
        self.assertEqual(journal.risk_args["proposed_volume"],"0.02")
        self.assertEqual(journal.risk_args["risk_percent"],1.0)

    async def test_diagnostics_worker_cannot_write_or_expose_trusted_risk_state(self):
        response,journal=await self._request(enabled=False)
        self.assertEqual(response.status_code,404)
        self.assertIsNone(journal.recorded)
        self.assertIsNone(journal.risk_args)

if __name__=="__main__":
    unittest.main()
