"""API tests for independent manual and rule-based DEMO execution controls."""
import unittest
from types import SimpleNamespace
from unittest.mock import patch
import httpx
import backend.app as backend_module

TOKEN = "a" * 48

class _Journal:
    def __init__(self, automation_state="STOPPED"):
        self.automation_state = automation_state
        self.read_control_calls = 0
    async def read_automation_state(self):
        self.read_control_calls += 1
        return {"state":self.automation_state,
                "execution_enabled":self.automation_state=="RUNNING",
                "order_submission_enabled":self.automation_state=="RUNNING"}

class _Coordinator:
    def __init__(self): self.calls = []
    async def open_position(self, **kwargs):
        self.calls.append(kwargs)
        return {"state":"POSITION_MONITORING","execution_mode":kwargs["execution_mode"]}

class DemoPositionRouteTests(unittest.IsolatedAsyncioTestCase):
    async def _request(self, payload, *, journal=None):
        journal = journal or _Journal()
        coordinator = _Coordinator()
        async def runtime_factory(**kwargs): return {"coordinator":coordinator,"stream":None}
        transport = httpx.ASGITransport(app=backend_module.app)
        async with httpx.AsyncClient(transport=transport,base_url="https://isaac.test") as client:
            with (
                patch.object(backend_module,"_require_config",return_value=SimpleNamespace()),
                patch.object(backend_module,"_request_environment",return_value={"ISAAC_DEMO_EXECUTION_ENABLED":"true","ISAAC_WORKER_NAME":"isaac-ai-trusted-backend","ISAAC_WORKER_MODE":"TRUSTED_DEMO_EXECUTION"}),
                patch.object(backend_module,"_execution_journal",return_value=journal),
                patch.object(backend_module,"_journal_ready",return_value=True),
                patch("backend.demo_runtime.create_demo_execution_coordinator",runtime_factory),
            ):
                response=await client.post("/v1/demo/positions/open",
                    headers={"Authorization":f"Bearer {TOKEN}"},json=payload)
        return response,coordinator

    def _payload(self, **updates):
        payload={"intent_id":"manual-intent-0001","idempotency_key":"manual-idem-0001",
                 "execution_mode":"manual","operator_confirmed_demo":True,
                 "plan":{"allowed":True,"symbol":"EURUSD","account_mode":"DEMO","side":"buy"},
                 "requested_volume":"0.01","entry_price":"1.08500","deviation":"20"}
        payload.update(updates)
        return payload

    async def test_manual_order_is_allowed_while_rule_based_controller_is_stopped(self):
        journal=_Journal("STOPPED")
        response,coordinator=await self._request(self._payload(),journal=journal)
        self.assertEqual(response.status_code,200)
        self.assertEqual(response.json()["execution_mode"],"manual")
        self.assertEqual(len(coordinator.calls),1)
        self.assertEqual(coordinator.calls[0]["execution_mode"],"manual")
        self.assertEqual(journal.read_control_calls,0)

    async def test_manual_order_requires_explicit_demo_confirmation(self):
        response,coordinator=await self._request(self._payload(operator_confirmed_demo=False))
        self.assertEqual(response.status_code,403)
        self.assertEqual(coordinator.calls,[])

    async def test_ai_mode_cannot_be_submitted_through_manual_http_route(self):
        response,coordinator=await self._request(self._payload(execution_mode="ai"))
        self.assertEqual(response.status_code,400)
        self.assertEqual(coordinator.calls,[])

    async def test_rule_based_order_requires_persistent_running_state(self):
        journal=_Journal("STOPPED")
        response,coordinator=await self._request(
            self._payload(execution_mode="automated",operator_confirmed_demo=False),journal=journal)
        self.assertEqual(response.status_code,409)
        self.assertEqual(coordinator.calls,[])
        self.assertEqual(journal.read_control_calls,1)

if __name__=="__main__":
    unittest.main()
