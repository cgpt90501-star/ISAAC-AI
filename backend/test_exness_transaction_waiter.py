"""Tests for bounded, ACK-correlated Exness transaction event waiting."""
import asyncio
import unittest

from backend.exness_transaction_waiter import (
    TransactionWaitError,
    bind_transaction_stream,
    wait_for_transaction_event,
)


ACK = {
    "status": "accepted",
    "operation_id": "987654321",
    "client_request_id": "isaac-demo-request-0001",
}


class _Stream:
    def __init__(self, events, *, ready=True):
        self.events = list(events)
        self.calls = 0
        self.stream_kind = "events"
        self.ready_for_strategy = ready
        self.reconciliation_required = not ready

    async def receive_event(self, *, timeout_seconds):
        self.calls += 1
        if not self.events:
            raise asyncio.TimeoutError()
        return self.events.pop(0)


def _event(operation_id, request_id, status="success"):
    return {
        "event_type": "transaction_event",
        "operation_id": operation_id,
        "client_request_id": request_id,
        "status": status,
        "payload": {"positions": []},
    }


class TransactionWaiterTests(unittest.TestCase):
    def test_ignores_unrelated_events_and_returns_exact_matching_event(self):
        unrelated = _event("111111111", "other-request-0001")
        matching = _event(ACK["operation_id"], ACK["client_request_id"])
        stream = _Stream([
            {"event_type": "trading_state_snapshot", "payload": {}},
            unrelated,
            matching,
        ])
        result = asyncio.run(wait_for_transaction_event(stream, ACK))
        self.assertEqual(result, matching)
        self.assertEqual(stream.calls, 3)

    def test_matching_rejection_is_returned_for_coordinator_to_fail_closed(self):
        rejected = _event(ACK["operation_id"], ACK["client_request_id"], "rejected")
        result = asyncio.run(wait_for_transaction_event(_Stream([rejected]), ACK))
        self.assertEqual(result["status"], "rejected")

    def test_timeout_without_correlated_event_fails_closed(self):
        with self.assertRaises(TransactionWaitError):
            asyncio.run(wait_for_transaction_event(_Stream([]), ACK, timeout_seconds=1))

    def test_unreconciled_stream_is_rejected_before_reading_events(self):
        stream = _Stream([_event(ACK["operation_id"], ACK["client_request_id"])], ready=False)
        with self.assertRaisesRegex(TransactionWaitError, "not reconciled"):
            asyncio.run(wait_for_transaction_event(stream, ACK))
        self.assertEqual(stream.calls, 0)

    def test_bound_callback_matches_coordinator_ack_only_contract(self):
        matching = _event(ACK["operation_id"], ACK["client_request_id"])
        stream = _Stream([matching])
        callback = bind_transaction_stream(stream)
        result = asyncio.run(callback(dict(ACK)))
        self.assertEqual(result, matching)
        self.assertEqual(stream.calls, 1)

    def test_invalid_ack_is_rejected_before_reading_stream(self):
        stream = _Stream([])
        with self.assertRaises(TransactionWaitError):
            asyncio.run(wait_for_transaction_event(stream, {"status": "accepted"}))
        self.assertEqual(stream.calls, 0)

    def test_invalid_wait_bounds_are_rejected(self):
        with self.assertRaises(TransactionWaitError):
            asyncio.run(wait_for_transaction_event(_Stream([]), ACK, timeout_seconds=0))


if __name__ == "__main__":
    unittest.main()
