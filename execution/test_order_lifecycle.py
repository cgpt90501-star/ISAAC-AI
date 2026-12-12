import tempfile
import unittest
from pathlib import Path

from execution.order_lifecycle import (
    ExecutionJournal, State, UnsafeTransition, required_preflight_gates,
)


class OrderLifecycleTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.db = ExecutionJournal(Path(self.temp.name) / "journal.sqlite3")
        self.assertTrue(self.db.create_intent(
            "signal-001", "EURUSD", "DEMO", "idem-001",
            {"strategy": "H1_H4_TREND_M15_BREAKOUT_RETEST"},
        ))

    def tearDown(self):
        self.temp.cleanup()

    def move_to_preflight(self):
        self.db.transition("signal-001", State.OBSERVING)
        self.db.transition("signal-001", State.SETUP_CANDIDATE)
        self.db.transition("signal-001", State.PREFLIGHT)

    def test_intent_is_durable_and_starts_disabled(self):
        restored = ExecutionJournal(Path(self.temp.name) / "journal.sqlite3")
        intent = restored.get("signal-001")
        self.assertEqual(intent.state, State.DISABLED)
        self.assertEqual(intent.account_mode, "DEMO")

    def test_duplicate_intent_or_idempotency_key_is_rejected(self):
        self.assertFalse(self.db.create_intent(
            "signal-001", "EURUSD", "DEMO", "idem-002"))
        self.assertFalse(self.db.create_intent(
            "signal-002", "EURUSD", "DEMO", "idem-001"))

    def test_non_eurusd_or_live_intent_is_rejected(self):
        with self.assertRaises(UnsafeTransition):
            self.db.create_intent("gold", "XAUUSD", "DEMO", "idem-gold")
        with self.assertRaises(UnsafeTransition):
            self.db.create_intent("live", "EURUSD", "REAL", "idem-live")

    def test_invalid_state_transition_is_rejected(self):
        with self.assertRaises(UnsafeTransition):
            self.db.transition("signal-001", State.ORDER_PENDING)

    def test_order_pending_requires_every_preflight_gate(self):
        self.move_to_preflight()
        gates = {name: True for name in required_preflight_gates()}
        gates["stop_loss_valid"] = False
        with self.assertRaises(UnsafeTransition):
            self.db.transition("signal-001", State.ORDER_PENDING, gates=gates)

    def test_all_preflight_gates_allow_pending_but_do_not_claim_fill(self):
        self.move_to_preflight()
        gates = {name: True for name in required_preflight_gates()}
        intent = self.db.transition("signal-001", State.ORDER_PENDING, gates=gates)
        self.assertEqual(intent.state, State.ORDER_PENDING)
        self.assertIsNone(intent.broker_order_id)

    def test_acknowledgement_without_broker_confirmation_is_rejected(self):
        self.move_to_preflight()
        gates = {name: True for name in required_preflight_gates()}
        self.db.transition("signal-001", State.ORDER_PENDING, gates=gates)
        with self.assertRaises(UnsafeTransition):
            self.db.transition("signal-001", State.BROKER_CONFIRMED,
                               broker_order_id="123", broker_confirmed=False)

    def test_broker_confirmation_requires_real_broker_order_id(self):
        self.move_to_preflight()
        gates = {name: True for name in required_preflight_gates()}
        self.db.transition("signal-001", State.ORDER_PENDING, gates=gates)
        confirmed = self.db.transition("signal-001", State.BROKER_CONFIRMED,
                                       broker_order_id="exness-order-123",
                                       broker_confirmed=True)
        self.assertEqual(confirmed.state, State.BROKER_CONFIRMED)
        self.assertEqual(confirmed.broker_order_id, "exness-order-123")

    def test_timeout_requires_reconciliation_before_resume(self):
        self.move_to_preflight()
        gates = {name: True for name in required_preflight_gates()}
        self.db.transition("signal-001", State.ORDER_PENDING, gates=gates)
        self.db.transition("signal-001", State.RECONCILIATION_REQUIRED)
        with self.assertRaises(UnsafeTransition):
            self.db.transition("signal-001", State.OBSERVING, reconciled=False)
        resumed = self.db.transition("signal-001", State.OBSERVING, reconciled=True)
        self.assertEqual(resumed.state, State.OBSERVING)

    def test_unknown_intent_cannot_transition(self):
        with self.assertRaises(KeyError):
            self.db.transition("unknown", State.OBSERVING)


if __name__ == "__main__":
    unittest.main()
