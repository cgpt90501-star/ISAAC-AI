"""Validation tests for the independent server-side DEMO AI trader."""
import unittest
from unittest.mock import patch
from decimal import Decimal
from types import SimpleNamespace
from backend.ai_trading_controller import _ask_groq, _execution_authorized, _validated_ai_decision, run_ai_trading_tick

class AiDecisionValidationTests(unittest.IsolatedAsyncioTestCase):
    def test_buy_decision_requires_plain_lot_and_approved_stop_distance(self):
        result = _validated_ai_decision({"decision":"BUY","confidence":82,"lot_size":"0.02","stop_loss_pips":15,"reason":"Evidence is aligned."})
        self.assertEqual(result["decision"], "BUY")
        self.assertEqual(result["lot_size"], "0.02")
        self.assertEqual(result["stop_loss_pips"], Decimal("15"))

    def test_sell_decision_accepts_boundary_stop_distances(self):
        for stop in (12,18):
            self.assertEqual(_validated_ai_decision({"decision":"SELL","confidence":70,"lot_size":"0.01","stop_loss_pips":stop,"reason":"Evidence supports a short."})["decision"],"SELL")

    def test_no_trade_does_not_require_a_lot(self):
        result = _validated_ai_decision({"decision":"NO_TRADE","confidence":95,"reason":"Evidence incomplete."})
        self.assertEqual(result["decision"],"NO_TRADE")
        self.assertNotIn("lot_size",result)

    def test_invalid_or_non_decimal_lots_fail_closed(self):
        for lot in ("1e-2","+0.01"," 0.01","NaN","Infinity","0","-0.01"):
            with self.subTest(lot=lot), self.assertRaises(ValueError):
                _validated_ai_decision({"decision":"BUY","confidence":80,"lot_size":lot,"stop_loss_pips":15,"reason":"Proposed setup."})

    def test_confidence_and_stop_distance_are_bounded(self):
        for confidence,stop in ((True,15),(101,15),(70,11),(70,19)):
            with self.subTest(confidence=confidence,stop=stop), self.assertRaises(ValueError):
                _validated_ai_decision({"decision":"BUY","confidence":confidence,"lot_size":"0.01","stop_loss_pips":stop,"reason":"Proposed setup."})


    async def test_ai_analysis_receives_verified_account_settings_and_currency(self):
        captured = {}

        class _Response:
            def raise_for_status(self):
                return None
            def json(self):
                return {"choices": [{"message": {"content": '{"decision":"NO_TRADE","confidence":80,"reason":"Wait for stronger evidence."}'}}]}

        class _Client:
            def __init__(self, *args, **kwargs):
                pass
            async def __aenter__(self):
                return self
            async def __aexit__(self, *args):
                return None
            async def post(self, url, *, headers, json):
                captured.update(json)
                return _Response()

        account = {
            "account_state": {"equity": "1000.00"},
            "settings": {"currency": "USD"},
        }
        with patch("backend.ai_trading_controller.httpx.AsyncClient", _Client):
            await _ask_groq(
                "test-key", context={}, quote={}, account=account,
                conditions={}, candles={},
            )
        market = captured["messages"][1]["content"]
        self.assertIn('"account_currency":"USD"', market)
        self.assertIn('"account_equity":"1000.00"', market)

    def test_read_only_diagnostics_worker_cannot_authorize_ai_ticks(self):
        self.assertFalse(_execution_authorized({
            "ISAAC_DEMO_EXECUTION_ENABLED": "true",
            "ISAAC_WORKER_NAME": "isaac-exness-diagnostics",
            "ISAAC_WORKER_MODE": "READ_ONLY_DEMO_DIAGNOSTICS",
        }))
        self.assertTrue(_execution_authorized({
            "ISAAC_DEMO_EXECUTION_ENABLED": "true",
            "ISAAC_WORKER_NAME": "isaac-ai-trusted-backend",
            "ISAAC_WORKER_MODE": "TRUSTED_DEMO_EXECUTION",
        }))
        self.assertFalse(_execution_authorized({"ISAAC_DEMO_EXECUTION_ENABLED": "true"}))

    async def test_ai_tick_is_locked_without_explicit_demo_authorization(self):
        self.assertEqual((await run_ai_trading_tick({},SimpleNamespace()))["state"],"LOCKED")

    async def test_ai_tick_is_locked_without_server_side_provider_key(self):
        self.assertEqual((await run_ai_trading_tick({"ISAAC_DEMO_EXECUTION_ENABLED":"true"},SimpleNamespace()))["state"],"LOCKED")

if __name__ == "__main__":
    unittest.main()
