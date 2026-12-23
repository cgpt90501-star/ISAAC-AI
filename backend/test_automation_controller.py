"""Tests for the fail-closed persistent DEMO automation controller."""
import asyncio
import unittest
from decimal import Decimal
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

from backend.automation_controller import _execution_authorized, calculate_demo_volume, run_automation_tick


class AutomationControllerTests(unittest.TestCase):
    def setUp(self):
        self.account = {
            "account_id": "123456789", "is_demo": True,
            "settings": {"account_status": "active", "trade_mode": "enabled",
                         "currency": "USD", "leverage": "200"},
        }
        self.conditions = {
            "instrument": "EURUSD", "trade_mode": "enabled", "exec_mode": "instant",
            "point_digits": 5, "calc_mode": "forex", "quote_currency": "USD",
            "margin_currency": "EUR", "contract_size": "100000",
            "volume_min": "0.01", "volume_max": "100", "volume_step": "0.01",
            "commission_settings": {"commission_type": "undefined"},
        }
        self.snapshot = {
            "orders": [], "positions": [],
            "account_state": {"balance": "1000", "equity": "1000", "used_margin": "0"},
        }
        self.plan = {
            "allowed": True, "symbol": "EURUSD", "account_mode": "DEMO",
            "side": "buy", "entry_reference": 1.08000, "stop_loss": 1.07850,
            "take_profit_1": 1.08300, "take_profit_2": 1.08600,
        }
        self.quote = {"source": "EXNESS_SIGNED_TICKS", "timestamp_ms": 1000,
                      "bid": 1.07990, "ask": 1.08000}

    def test_read_only_diagnostics_worker_cannot_authorize_automation_ticks(self):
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

    def test_volume_is_broker_step_valid_and_within_one_percent(self):
        volume = calculate_demo_volume(
            account=self.account, conditions=self.conditions, snapshot=self.snapshot,
            plan=self.plan, quote=self.quote,
        )
        self.assertIsNotNone(volume)
        value = Decimal(volume)
        self.assertGreaterEqual(value, Decimal("0.01"))
        self.assertEqual((value - Decimal("0.01")) % Decimal("0.01"), 0)
        half = value / Decimal("2")
        self.assertGreaterEqual(half, Decimal("0.01"))
        self.assertEqual((half - Decimal("0.01")) % Decimal("0.01"), 0)
        buffered_loss = value * Decimal("100000") * (
            Decimal("0.00150") + Decimal("0.00022")
        )
        self.assertLessEqual(buffered_loss, Decimal("10"))

    def test_minimum_lot_over_one_percent_fails_closed(self):
        small = {**self.snapshot, "account_state": {
            "balance": "100", "equity": "100", "used_margin": "0",
        }}
        self.assertIsNone(calculate_demo_volume(
            account=self.account, conditions=self.conditions, snapshot=small,
            plan=self.plan, quote=self.quote,
        ))

    def test_unsupported_account_currency_fails_closed(self):
        account = {**self.account, "settings": {
            **self.account["settings"], "currency": "UGX",
        }}
        self.assertIsNone(calculate_demo_volume(
            account=account, conditions=self.conditions, snapshot=self.snapshot,
            plan=self.plan, quote=self.quote,
        ))

    def test_unknown_commission_mode_fails_closed(self):
        conditions = {**self.conditions, "commission_settings": {
            "commission_type": "unknown",
        }}
        self.assertIsNone(calculate_demo_volume(
            account=self.account, conditions=conditions, snapshot=self.snapshot,
            plan=self.plan, quote=self.quote,
        ))

    def test_execution_flag_off_never_connects_to_broker(self):
        async def run():
            journal = SimpleNamespace()
            result = await run_automation_tick(
                {"ISAAC_DEMO_EXECUTION_ENABLED": "false"}, journal,
            )
            self.assertEqual(result["state"], "LOCKED")
        asyncio.run(run())


if __name__ == "__main__":
    unittest.main()
