import time
import unittest

from backend.demo_execution_coordinator import (
    DemoExecutionBlocked,
    DemoExecutionCoordinator,
    _REQUIRED_GATES,
)


class FakeJournal:
    def __init__(self):
        self.state = None
        self.events = []
        self.created = False
        self.metadata = {}
        self.risk_opened = []
        self.risk_closed = []
        self.reserved = None

    async def create_intent(self, intent_id, symbol, account_mode, idempotency_key, metadata):
        if self.created:
            return {"created": False, "intent_id": intent_id}
        self.created = True
        self.metadata = metadata
        self.state = "DISABLED"
        return {"created": True, "intent_id": intent_id}

    async def transition_intent(self, intent_id, state, evidence=None):
        self.state = state
        return {"state": state}

    async def append_event(self, event_id, intent_id, event_type, payload):
        self.events.append((event_type, payload))
        return {"recorded": True}

    async def record_trade_open(self, trade_id, opened_at_ms, volume):
        self.risk_opened.append((trade_id, opened_at_ms, volume))
        return {"recorded": True}

    async def read_automation_state(self):
        return {"state": "RUNNING", "execution_enabled": True, "order_submission_enabled": True}

    async def read_ai_state(self):
        return {"state": "RUNNING", "execution_enabled": True, "order_submission_enabled": True}

    async def reserve_open_slot(self, intent_id, broker_open_positions, max_positions=2):
        if broker_open_positions + (1 if self.reserved else 0) >= max_positions:
            return {"reserved": False}
        self.reserved = intent_id
        return {"reserved": True}

    async def release_open_slot(self, intent_id):
        self.reserved = None
        return {"released": True}

    async def mark_open_slot_uncertain(self, intent_id):
        return {"marked": True}

    async def schedule_position_monitoring(self, intent_id, position_id):
        return {"scheduled": True, "intent_id": intent_id, "position_id": position_id}

    async def record_trade_outcome(self, trade_id, closed_at_ms, net_profit):
        self.risk_closed.append((trade_id, closed_at_ms, net_profit))
        return {"recorded": True}

    async def get_intent(self, intent_id):
        return {"state": self.state, "metadata": self.metadata, "events": [
            {"event_type": name, "payload": payload} for name, payload in self.events
        ]}


class FakeTradingClient:
    def __init__(self):
        self.preflight = lambda _intent: True
        self.calls = []

    async def open_position(self, **kwargs):
        self.calls.append(kwargs)
        return {
            "status": "accepted",
            "operation_id": "123456789",
            "client_request_id": kwargs["idempotency_key"],
        }

    async def close_position(self, **kwargs):
        self.calls.append({"action": "close", **kwargs})
        return {"status": "accepted", "operation_id": "987654321",
                "client_request_id": kwargs["idempotency_key"]}


class DemoCoordinatorTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.journal = FakeJournal()
        self.trader = FakeTradingClient()
        self.plan = {
            "allowed": True, "symbol": "EURUSD", "account_mode": "DEMO",
            "side": "buy", "stop_loss": 1.08350, "take_profit_1": 1.08800, "take_profit_2": 1.09100,
            "strategy": "unit-test",
        }

        async def preflight(_intent):
            return {"passed": True, "source": "ISAAC_TRUSTED_PREFLIGHT",
                    "checked_at_ms": time.time_ns() // 1_000_000,
                    "open_eurusd_positions": 0,
                    "gates": {name: True for name in (*_REQUIRED_GATES, "position_verified", "partial_target_reached", "partial_volume_valid", "runner_protection_verified")}}

        async def wait_for_transaction(ack):
            state = "closed" if ack["client_request_id"].startswith("close-") else "open"
            return {
                "event_type": "transaction_event",
                "operation_id": ack["operation_id"],
                "client_request_id": ack["client_request_id"],
                "status": "success",
                "payload": {"positions": [{
                    "position_id": "20001", "direction": "buy",
                    "instrument": "EURUSD", "volume": "0.01", "state": state,
                }]},
            }

        async def verify_protection(position_id, _intent):
            return {
                "source": "EXNESS_SIGNED_TRADING_SNAPSHOT",
                "checked_at_ms": time.time_ns() // 1_000_000,
                "position_id": position_id, "stop_loss": True, "take_profit": True,
                "stop_loss_order_id": "30001", "take_profit_order_id": "30002",
                "stop_loss_price": "1.083500", "take_profit_price": "1.091000",
            }

        async def verify_closed(position_id, _event):
            return {
                "source": "EXNESS_SIGNED_TRADING_SNAPSHOT",
                "checked_at_ms": time.time_ns() // 1_000_000,
                "position_id": position_id, "position_absent": True,
                "realized_profit": "-0.50", "realized_profit_scope": "POSITION_LIFETIME_NET",
                "closed_at_ms": time.time_ns() // 1_000_000,
            }

        async def verify_remaining(position_id, _event):
            return {
                "source": "EXNESS_SIGNED_TRADING_SNAPSHOT",
                "checked_at_ms": time.time_ns() // 1_000_000,
                "position_id": position_id, "position_present": True,
                "remaining_volume": "0.005", "stop_loss": True, "take_profit": True,
                "stop_loss_price": "1.083500", "take_profit_price": "1.091000",
            }

        self.coordinator = DemoExecutionCoordinator(
            journal=self.journal, trading_client=self.trader,
            preflight=preflight, wait_for_transaction=wait_for_transaction,
            verify_protection=verify_protection, verify_closed=verify_closed,
            verify_remaining=verify_remaining, enabled=True,
        )

    async def test_stop_loss_outside_12_to_18_pips_is_rejected_before_broker(self):
        self.plan["stop_loss"] = 1.08381
        self.plan["take_profit_1"] = 1.08738
        self.plan["take_profit_2"] = 1.08976
        with self.assertRaisesRegex(DemoExecutionBlocked, "between 12 and 18 pips"):
            await self.coordinator.open_position(
                intent_id="intent-stop-range", idempotency_key="idem-stop-range",
                plan=self.plan, requested_volume="0.01",
                entry_price="1.08500", deviation="0",
            )
        self.assertEqual(self.trader.calls, [])

    async def test_disabled_coordinator_never_calls_broker(self):
        self.coordinator.enabled = False
        with self.assertRaises(DemoExecutionBlocked):
            await self.coordinator.open_position(
                intent_id="intent-0001", idempotency_key="idem-00001",
                plan=self.plan, requested_volume="0.01",
                entry_price="1.08500", deviation="0",
            )
        self.assertEqual(self.trader.calls, [])

    async def test_two_target_plan_opens_with_runner_target_and_persists_plan(self):
        result = await self.coordinator.open_position(
            intent_id="intent-0001", idempotency_key="idem-00001",
            plan=self.plan, requested_volume="0.01",
            entry_price="1.08500", deviation="0",
        )
        self.assertEqual(result["state"], "POSITION_MONITORING")
        self.assertEqual(self.trader.calls[0]["take_profit_price"], "1.091")
        self.assertEqual(self.journal.metadata["plan"]["take_profit_1"], 1.08800)
        self.assertEqual(len(self.journal.risk_opened), 1)

    async def test_manual_mode_uses_same_broker_payload_without_rule_controller(self):
        result = await self.coordinator.open_position(
            intent_id="intent-manual-01", idempotency_key="idem-manual-01",
            plan=self.plan, requested_volume="0.01",
            entry_price="1.08500", deviation="0", execution_mode="manual",
        )
        self.assertEqual(result["execution_mode"], "manual")
        self.assertEqual(self.journal.metadata["execution_mode"], "manual")
        self.assertNotIn("execution_mode", self.trader.calls[0])

    async def test_ai_mode_uses_same_broker_payload_and_internal_mode_metadata(self):
        result = await self.coordinator.open_position(
            intent_id="intent-ai-0001", idempotency_key="idem-ai-0001",
            plan=self.plan, requested_volume="0.01",
            entry_price="1.08500", deviation="0", execution_mode="ai",
        )
        self.assertEqual(result["execution_mode"], "ai")
        self.assertEqual(self.journal.metadata["execution_mode"], "ai")
        self.assertNotIn("execution_mode", self.trader.calls[0])

    async def test_missing_preflight_gate_blocks_before_journal_or_broker(self):
        async def fail_preflight(_intent):
            return {"passed": True, "source": "ISAAC_TRUSTED_PREFLIGHT",
                    "checked_at_ms": time.time_ns() // 1_000_000,
                    "gates": {"demo_account_verified": True}}

        self.coordinator.preflight = fail_preflight
        with self.assertRaises(DemoExecutionBlocked):
            await self.coordinator.open_position(
                intent_id="intent-0001", idempotency_key="idem-00001",
                plan=self.plan, requested_volume="0.01",
                entry_price="1.08500", deviation="0",
            )
        self.assertFalse(self.journal.created)
        self.assertEqual(self.trader.calls, [])

    async def test_full_demo_lifecycle_requires_fill_and_position_bound_protection(self):
        result = await self.coordinator.open_position(
            intent_id="intent-0001", idempotency_key="idem-00001",
            plan=self.plan, requested_volume="0.01",
            entry_price="1.08500", deviation="0",
        )
        self.assertEqual(result["state"], "POSITION_MONITORING")
        self.assertEqual(result["position_id"], "20001")
        self.assertEqual(self.journal.state, "POSITION_MONITORING")
        self.assertEqual([name for name, _ in self.journal.events], [
            "PREFLIGHT_RESULT", "BROKER_ACK", "BROKER_FILL", "PROTECTION_CONFIRMED",
        ])
        self.assertFalse(result["live_trading"])


    async def test_partial_close_at_1_to_2_preserves_runner_and_is_single_use(self):
        opened = await self.coordinator.open_position(
            intent_id="intent-0001", idempotency_key="idem-00001",
            plan=self.plan, requested_volume="0.01",
            entry_price="1.08500", deviation="0",
        )
        result = await self.coordinator.partial_close_position(
            intent_id="intent-0001", position_id=opened["position_id"],
            idempotency_key="partial-00001", partial_volume="0.005",
            close_price="1.08800", deviation="2",
        )
        self.assertEqual(result["remaining_volume"], "0.005")
        self.assertEqual(result["runner_target"], "1.091")
        self.assertEqual(self.journal.state, "POSITION_MONITORING")
        self.assertTrue(any(name == "PARTIAL_CLOSE_CONFIRMED" for name, _ in self.journal.events))
        self.assertEqual(self.trader.calls[-1]["volume"], "0.005")
        with self.assertRaisesRegex(DemoExecutionBlocked, "already been used"):
            await self.coordinator.partial_close_position(
                intent_id="intent-0001", position_id=opened["position_id"],
                idempotency_key="partial-00002", partial_volume="0.005",
                close_price="1.08800", deviation="2",
            )

    async def test_partial_close_rejects_anything_other_than_exactly_half(self):
        opened = await self.coordinator.open_position(
            intent_id="intent-0001", idempotency_key="idem-00001",
            plan=self.plan, requested_volume="0.01",
            entry_price="1.08500", deviation="0",
        )
        with self.assertRaisesRegex(DemoExecutionBlocked, "exactly 50%"):
            await self.coordinator.partial_close_position(
                intent_id="intent-0001", position_id=opened["position_id"],
                idempotency_key="partial-00003", partial_volume="0.004",
                close_price="1.08800", deviation="2",
            )
        self.assertEqual(len([call for call in self.trader.calls if call.get("action") == "close"]), 0)

    async def test_full_close_requires_correlated_ack_and_fresh_absent_snapshot(self):
        opened = await self.coordinator.open_position(
            intent_id="intent-0001", idempotency_key="idem-00001",
            plan=self.plan, requested_volume="0.01",
            entry_price="1.08500", deviation="0",
        )
        closed = await self.coordinator.close_position(
            intent_id="intent-0001", position_id=opened["position_id"],
            idempotency_key="close-00001", close_price="1.08600", deviation="2",
        )
        self.assertEqual(closed["state"], "CLOSED")
        self.assertEqual(self.journal.state, "CLOSED")
        self.assertIn(("CLOSE_CONFIRMED", {
            "closed": True, "position_id": "20001",
            "close_operation_id": "987654321", "client_request_id": "close-00001",
        }), self.journal.events)

    async def test_close_without_fresh_snapshot_confirmation_requires_reconciliation(self):
        await self.coordinator.open_position(
            intent_id="intent-0001", idempotency_key="idem-00001",
            plan=self.plan, requested_volume="0.01",
            entry_price="1.08500", deviation="0",
        )

        async def unverifiable(_position_id, _event):
            return {"source": "EXNESS_SIGNED_TRADING_SNAPSHOT",
                    "checked_at_ms": time.time_ns() // 1_000_000,
                    "position_id": "20001", "position_absent": False}

        self.coordinator.verify_closed = unverifiable
        with self.assertRaises(DemoExecutionBlocked):
            await self.coordinator.close_position(
                intent_id="intent-0001", position_id="20001",
                idempotency_key="close-00001", close_price="1.08600", deviation="2",
            )
        self.assertEqual(self.journal.state, "RECONCILIATION_REQUIRED")

    async def test_uncertain_submission_is_paused_for_reconciliation_not_retried(self):
        async def missing_event(_ack):
            raise TimeoutError("uncertain broker outcome")

        self.coordinator.wait_for_transaction = missing_event
        with self.assertRaises(DemoExecutionBlocked):
            await self.coordinator.open_position(
                intent_id="intent-0001", idempotency_key="idem-00001",
                plan=self.plan, requested_volume="0.01",
                entry_price="1.08500", deviation="0",
            )
        self.assertEqual(self.journal.state, "RECONCILIATION_REQUIRED")
        self.assertEqual(len(self.trader.calls), 1)


if __name__ == "__main__":
    unittest.main()
