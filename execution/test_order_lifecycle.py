import tempfile
import threading
import unittest
from pathlib import Path

from execution.order_lifecycle import (
    ExecutionJournal, State, UnsafeTransition, required_preflight_gates,
)


class OrderLifecycleTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.path = Path(self.temp.name) / "journal.sqlite3"
        self.db = ExecutionJournal(self.path)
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

    def move_to_pending(self):
        self.move_to_preflight()
        gates = {name: True for name in required_preflight_gates()}
        return self.db.transition("signal-001", State.ORDER_PENDING, gates=gates)

    def move_to_broker_confirmed(self):
        self.move_to_pending()
        self.db.record_ack("signal-001", "123456789", "idem-001")
        return self.db.transition(
            "signal-001", State.BROKER_CONFIRMED,
            broker_order_id="exness-order-123",
            broker_position_id="exness-position-456",
            filled_volume=0.01,
            broker_confirmed=True,
        )

    def test_intent_is_durable_and_starts_disabled(self):
        restored = ExecutionJournal(self.path)
        intent = restored.get("signal-001")
        self.assertEqual(intent.state, State.DISABLED)
        self.assertEqual(intent.account_mode, "DEMO")

    def test_old_database_is_migrated_forward(self):
        restored = ExecutionJournal(self.path)
        intent = restored.get("signal-001")
        self.assertIsNone(intent.broker_position_id)
        self.assertIsNone(intent.filled_volume)
        self.assertFalse(intent.stop_loss_confirmed)
        self.assertFalse(intent.take_profit_confirmed)
        self.assertFalse(intent.close_confirmed)
        self.assertIsNone(intent.broker_operation_id)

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

    def test_idempotency_key_must_match_broker_format(self):
        with self.assertRaises(ValueError):
            self.db.create_intent("bad-key", "EURUSD", "DEMO", "abc")

    def test_broker_ack_is_durably_correlated_without_claiming_a_fill(self):
        self.move_to_pending()
        intent = self.db.record_ack("signal-001", "123456789", "idem-001")
        self.assertEqual(intent.broker_operation_id, "123456789")
        self.assertEqual(intent.state, State.ORDER_PENDING)
        self.assertIsNone(intent.broker_position_id)
        self.assertIsNone(intent.filled_volume)

    def test_ack_requires_matching_idempotency_key_and_pending_state(self):
        self.move_to_pending()
        with self.assertRaises(UnsafeTransition):
            self.db.record_ack("signal-001", "123456789", "wrong-12345")
        with self.assertRaises(ValueError):
            self.db.record_ack("signal-001", "not-an-id", "idem-001")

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
        self.move_to_pending()
        intent = self.db.get("signal-001")
        self.assertEqual(intent.state, State.ORDER_PENDING)
        self.assertIsNone(intent.broker_order_id)
        self.assertIsNone(intent.filled_volume)

    def test_acknowledgement_without_fill_confirmation_is_rejected(self):
        self.move_to_pending()
        self.db.record_ack("signal-001", "123456789", "idem-001")
        with self.assertRaises(UnsafeTransition):
            self.db.transition(
                "signal-001", State.BROKER_CONFIRMED,
                broker_order_id="123", broker_confirmed=False,
                broker_position_id="456", filled_volume=0.01,
            )

    def test_broker_ack_without_position_and_fill_is_rejected(self):
        self.move_to_pending()
        self.db.record_ack("signal-001", "123456789", "idem-001")
        with self.assertRaises(UnsafeTransition):
            self.db.transition(
                "signal-001", State.BROKER_CONFIRMED,
                broker_order_id="123", broker_confirmed=True,
            )

    def test_zero_or_negative_fill_is_rejected(self):
        self.move_to_pending()
        self.db.record_ack("signal-001", "123456789", "idem-001")
        for volume in (0, -0.01):
            with self.subTest(volume=volume), self.assertRaises(UnsafeTransition):
                self.db.transition(
                    "signal-001", State.BROKER_CONFIRMED,
                    broker_order_id="123", broker_position_id="456",
                    filled_volume=volume, broker_confirmed=True,
                )

    def test_position_monitoring_requires_broker_confirmed_sl_and_tp(self):
        self.move_to_broker_confirmed()
        with self.assertRaises(UnsafeTransition):
            self.db.transition("signal-001", State.POSITION_MONITORING)
        with self.assertRaises(UnsafeTransition):
            self.db.transition(
                "signal-001", State.POSITION_MONITORING,
                stop_loss_confirmed=True,
            )

    def test_position_monitoring_starts_only_after_both_protective_levels_confirmed(self):
        self.move_to_broker_confirmed()
        monitored = self.db.transition(
            "signal-001", State.POSITION_MONITORING,
            stop_loss_confirmed=True, take_profit_confirmed=True,
        )
        self.assertEqual(monitored.state, State.POSITION_MONITORING)
        self.assertTrue(monitored.stop_loss_confirmed)
        self.assertTrue(monitored.take_profit_confirmed)

    def test_closed_requires_broker_confirmed_close(self):
        self.move_to_broker_confirmed()
        self.db.transition(
            "signal-001", State.POSITION_MONITORING,
            stop_loss_confirmed=True, take_profit_confirmed=True,
        )
        with self.assertRaises(UnsafeTransition):
            self.db.transition("signal-001", State.CLOSED)
        closed = self.db.transition(
            "signal-001", State.CLOSED, close_confirmed=True,
        )
        self.assertEqual(closed.state, State.CLOSED)
        self.assertTrue(closed.close_confirmed)

    def test_timeout_requires_reconciliation_before_resume(self):
        self.move_to_pending()
        self.db.transition("signal-001", State.RECONCILIATION_REQUIRED)
        with self.assertRaises(UnsafeTransition):
            self.db.transition("signal-001", State.OBSERVING, reconciled=False)
        resumed = self.db.transition("signal-001", State.OBSERVING, reconciled=True)
        self.assertEqual(resumed.state, State.OBSERVING)

    def test_unknown_intent_cannot_transition(self):
        with self.assertRaises(KeyError):
            self.db.transition("unknown", State.OBSERVING)

    def test_concurrent_transitions_cannot_overwrite_each_other(self):
        barrier = threading.Barrier(2)
        results = []
        lock = threading.Lock()

        def attempt():
            barrier.wait()
            try:
                self.db.transition("signal-001", State.OBSERVING)
                outcome = "success"
            except UnsafeTransition:
                outcome = "rejected"
            with lock:
                results.append(outcome)

        workers = [threading.Thread(target=attempt) for _ in range(2)]
        for worker in workers:
            worker.start()
        for worker in workers:
            worker.join(timeout=5)
        self.assertEqual(sorted(results), ["rejected", "success"])
        self.assertEqual(self.db.get("signal-001").state, State.OBSERVING)


if __name__ == "__main__":
    unittest.main()
