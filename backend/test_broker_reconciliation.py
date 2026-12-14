import unittest

from backend.broker_reconciliation import (
    BrokerReconciliationError,
    extract_position_closed,
    extract_position_protection,
)


class BrokerSnapshotReconciliationTests(unittest.TestCase):
    NOW = 1_800_000_000_000

    def response(self, orders=None, positions=None, source="EXNESS_SIGNED_READ_ONLY"):
        return {
            "source": source,
            "snapshot": {
                "orders": list(orders or []),
                "positions": list(positions or []),
                "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"},
            },
        }

    def position(self):
        return {
            "position_id": "20001", "instrument": "EURUSD",
            "direction": "buy", "volume": "0.01", "state": "open",
        }

    def sltp(self, order_id="30001", sl="1.08000", tp="1.09000"):
        return {
            "order_id": order_id, "position_id": "20001",
            "order_type": "sltp", "state": "placed",
            "stop_loss_price": sl, "take_profit_price": tp,
        }

    def test_single_sltp_order_proves_both_protective_levels(self):
        proof = extract_position_protection(
            self.response([self.sltp()], [self.position()]), "20001",
            expected_instrument="EURUSD", expected_stop_loss="1.08",
            expected_take_profit="1.09000", checked_at_ms=self.NOW - 1000,
            now_ms=self.NOW,
        )
        self.assertTrue(proof["stop_loss"])
        self.assertTrue(proof["take_profit"])
        self.assertEqual(proof["stop_loss_order_id"], "30001")
        self.assertEqual(proof["take_profit_order_id"], "30001")

    def test_separate_sltp_orders_are_supported_when_unique(self):
        proof = extract_position_protection(
            self.response([
                self.sltp("30001", sl="1.08000", tp=None),
                self.sltp("30002", sl=None, tp="1.09000"),
            ], [self.position()]), "20001",
            expected_instrument="EURUSD", expected_stop_loss="1.08000",
            expected_take_profit="1.09000", checked_at_ms=self.NOW,
            now_ms=self.NOW,
        )
        self.assertEqual(proof["stop_loss_order_id"], "30001")
        self.assertEqual(proof["take_profit_order_id"], "30002")

    def test_protection_requires_exact_position_and_prices(self):
        cases = (
            self.response([self.sltp()], []),
            self.response([self.sltp("30001", sl="1.07900")], [self.position()]),
            self.response([self.sltp(), self.sltp("30002")], [self.position()]),
            self.response([self.sltp()], [dict(self.position(), state="closed")]),
            self.response([dict(self.sltp(), position_id="99999")], [self.position()]),
            self.response([dict(self.sltp(), state="pending_new")], [self.position()]),
        )
        for data in cases:
            with self.subTest(data=data), self.assertRaises(BrokerReconciliationError):
                extract_position_protection(
                    data, "20001", expected_instrument="EURUSD",
                    expected_stop_loss="1.08000", expected_take_profit="1.09000",
                    checked_at_ms=self.NOW, now_ms=self.NOW,
                )

    def test_protection_requires_signed_fresh_snapshot(self):
        with self.assertRaises(BrokerReconciliationError):
            extract_position_protection(
                self.response([self.sltp()], [self.position()], source="UNTRUSTED"),
                "20001", expected_instrument="EURUSD",
                expected_stop_loss="1.08000", expected_take_profit="1.09000",
                checked_at_ms=self.NOW, now_ms=self.NOW,
            )
        with self.assertRaises(BrokerReconciliationError):
            extract_position_protection(
                self.response([self.sltp()], [self.position()]), "20001",
                expected_instrument="EURUSD",
                expected_stop_loss="1.08000", expected_take_profit="1.09000",
                checked_at_ms=self.NOW - 10_001, now_ms=self.NOW,
            )

    def test_close_confirmation_requires_position_absent_from_fresh_snapshot(self):
        proof = extract_position_closed(
            self.response([], []), "20001",
            checked_at_ms=self.NOW, now_ms=self.NOW,
        )
        self.assertTrue(proof["position_absent"])
        with self.assertRaises(BrokerReconciliationError):
            extract_position_closed(
                self.response([], [self.position()]), "20001",
                checked_at_ms=self.NOW, now_ms=self.NOW,
            )


if __name__ == "__main__":
    unittest.main()
