import unittest

from exness_api.stream_validation import (
    StreamValidationError, validate_tick, normalize_tick_quote, validate_trading_state_snapshot,
    validate_transaction_event, transaction_matches_ack,
    extract_confirmed_open_fill,
)


class ExnessStreamValidationTests(unittest.TestCase):
    def test_valid_tick_is_accepted_without_mutation(self):
        tick = {
            "instrument": "EURUSD", "bid": 1.08231, "ask": 1.08243,
            "timestamp": "2026-12-14T10:15:00.123Z",
        }
        self.assertEqual(validate_tick(tick, "EURUSD", now_ms=1797243300123), tick)
        quote = normalize_tick_quote(tick, "EURUSD", now_ms=1797243300123)
        self.assertEqual(quote["source"], "EXNESS_SIGNED_TICKS")
        self.assertEqual(quote["timestamp_ms"], 1797243300123)
        self.assertEqual(quote["bid"], tick["bid"])

    def test_tick_rejects_wrong_symbol_bad_prices_and_bad_time(self):
        valid = {
            "instrument": "EURUSD", "bid": 1.08231, "ask": 1.08243,
            "timestamp": "2026-12-14T10:15:00Z",
        }
        cases = (
            ({**valid, "instrument": "GBPUSD"}, "EURUSD"),
            ({**valid, "bid": 0}, "EURUSD"),
            ({**valid, "ask": float("nan")}, "EURUSD"),
            ({**valid, "ask": 1.0}, "EURUSD"),
            ({**valid, "timestamp": "2026-12-14T10:15:00"}, "EURUSD"),
            (valid, "EUR/USD"),
            (None, "EURUSD"),
        )
        for message, expected in cases:
            with self.subTest(message=message):
                with self.assertRaises(StreamValidationError):
                    validate_tick(message, expected, now_ms=1797243300000)

    def test_tick_rejects_stale_and_future_timestamps(self):
        tick = {
            "instrument": "EURUSD", "bid": 1.08231, "ask": 1.08243,
            "timestamp": "2026-12-14T10:15:00Z",
        }
        now_ms = 1797243300000
        with self.assertRaises(StreamValidationError):
            validate_tick(tick, "EURUSD", now_ms=now_ms + 3001)
        with self.assertRaises(StreamValidationError):
            validate_tick(tick, "EURUSD", now_ms=now_ms - 1)

    def test_snapshot_requires_expected_event_and_complete_state(self):
        snapshot = {
            "event_type": "trading_state_snapshot",
            "payload": {
                "orders": [],
                "positions": [{"position_id": "p-1"}],
                "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"},
            },
        }
        self.assertEqual(validate_trading_state_snapshot(snapshot), snapshot)
        invalid = (
            {"event_type": "transaction_event", "payload": {
                "orders": [], "positions": [], "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"}}},
            {"event_type": "trading_state_snapshot", "payload": {
                "orders": []}},
            {"event_type": "trading_state_snapshot", "payload": {
                "orders": [None], "positions": [], "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"}}},
            {"event_type": "trading_state_snapshot", "payload": None},
            {"event_type": "trading_state_snapshot", "payload": {
                "orders": [], "positions": []}},
            {"event_type": "trading_state_snapshot", "payload": {
                "orders": [], "positions": [], "account_state": {}}},
        )
        for bad in invalid:
            with self.subTest(bad=bad):
                with self.assertRaises(StreamValidationError):
                    validate_trading_state_snapshot(bad)

    def test_transaction_event_preserves_ack_correlation_and_matches(self):
        event = validate_transaction_event({
            "event_type": "transaction_event",
            "operation_id": "12345",
            "client_request_id": "idem-12345",
            "status": "success",
            "payload": {"positions": [{"position_id": "p-1"}]},
        })
        self.assertEqual(event["operation_id"], "12345")
        self.assertEqual(event["client_request_id"], "idem-12345")
        self.assertTrue(transaction_matches_ack(event, {
            "operation_id": "12345", "client_request_id": "idem-12345"
        }))
        self.assertFalse(transaction_matches_ack(event, {
            "operation_id": "99999", "client_request_id": "idem-12345"
        }))
        self.assertFalse(transaction_matches_ack(event, {
            "operation_id": "12345", "client_request_id": "other-12345"
        }))
        self.assertTrue(transaction_matches_ack(
            {"event_type": "transaction_event", "client_request_id": "idem-12345"},
            {"operation_id": "12345", "client_request_id": "idem-12345"},
        ))
        with self.assertRaises(StreamValidationError):
            validate_transaction_event({
                "event_type": "transaction_event", "status": "unknown", "payload": {}
            })

    def test_open_fill_extraction_requires_correlated_success_and_exact_position(self):
        ack = {"operation_id": "12345", "client_request_id": "idem-12345"}
        event = validate_transaction_event({
            "event_type": "transaction_event",
            "operation_id": "12345",
            "client_request_id": "idem-12345",
            "status": "success",
            "payload": {
                "orders": [{"order_id": "1001", "position_id": "2001", "state": "filled"}],
                "positions": [{
                    "position_id": "2001", "direction": "buy",
                    "instrument": "EURUSD", "volume": "0.01", "state": "open",
                }],
                "deals": [],
            },
        })
        proof = extract_confirmed_open_fill(
            event, ack, expected_instrument="EURUSD",
            expected_side="buy", expected_volume="0.01",
        )
        self.assertEqual(proof["position_id"], "2001")
        self.assertEqual(proof["filled_volume"], "0.01")
        self.assertTrue(proof["confirmed"])

    def test_open_fill_extraction_rejects_mismatch_partial_or_ambiguous_positions(self):
        ack = {"operation_id": "12345", "client_request_id": "idem-12345"}
        base = {
            "event_type": "transaction_event", "operation_id": "12345",
            "client_request_id": "idem-12345", "status": "success",
            "payload": {"positions": [{
                "position_id": "2001", "direction": "buy",
                "instrument": "EURUSD", "volume": "0.005", "state": "open",
            }]},
        }
        cases = (
            base,
            {**base, "status": "rejected"},
            {**base, "client_request_id": "wrong-12345"},
            {**base, "payload": {"positions": [
                base["payload"]["positions"][0],
                {**base["payload"]["positions"][0], "position_id": "2002", "volume": "0.01"},
            ]}},
        )
        for event in cases:
            with self.subTest(event=event), self.assertRaises(StreamValidationError):
                extract_confirmed_open_fill(
                    event, ack, expected_instrument="EURUSD",
                    expected_side="buy", expected_volume="0.01",
                )

    def test_transaction_event_is_a_delta_not_a_snapshot(self):
        event = {"event_type": "transaction_event", "payload": {"changed": []}}
        self.assertEqual(validate_transaction_event(event), event)
        with self.assertRaises(StreamValidationError):
            validate_transaction_event({
                "event_type": "trading_state_snapshot",
                "payload": {"orders": [], "positions": [], "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"}},
            })
        with self.assertRaises(StreamValidationError):
            validate_transaction_event({
                "event_type": "transaction_event", "payload": None,
            })


if __name__ == "__main__":
    unittest.main()
