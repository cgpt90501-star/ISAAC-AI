"""Tests for bounded, ACK-correlated Exness transaction event waiting."""
import asyncio
import unittest

from backend.exness_transaction_waiter import (
    TransactionWaitError,
    bind_transaction_stream,
    connect_reconciled_transaction_stream,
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
        self.closed = False

    async def connect_events(self, events):
        self.stream_kind = "events"
        self.ready_for_strategy = False
        self.reconciliation_required = True

    async def mark_reconciled(self, rest_snapshot):
        self.ready_for_strategy = True
        self.reconciliation_required = False

    async def close(self):
        self.closed = True
        self.ready_for_strategy = False
        self.reconciliation_required = True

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


class _ReadClient:
    def __init__(self, snapshot):
        self.snapshot = snapshot

    async def read_trading_snapshot(self):
        return self.snapshot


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

    def test_stream_delta_invalidates_readiness_and_stops_wait(self):
        class InvalidatingStream(_Stream):
            async def receive_event(self, *, timeout_seconds):
                self.calls += 1
                self.ready_for_strategy = False
                self.reconciliation_required = True
                return _event("111111111", "unrelated-request-0001")
        stream = InvalidatingStream([])
        with self.assertRaisesRegex(TransactionWaitError, "state changed"):
            asyncio.run(wait_for_transaction_event(stream, ACK))
        self.assertEqual(stream.calls, 1)

    def test_connect_requires_matching_stream_and_rest_snapshots(self):
        snapshot = {"orders": [], "positions": [],
                    "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0.00"}}
        stream = _Stream([{"event_type": "trading_state_snapshot", "payload": snapshot}])
        accepted = []
        async def reconcile(stream_state, rest_state):
            accepted.append((stream_state, rest_state))
            return True
        callback = asyncio.run(connect_reconciled_transaction_stream(
            stream, _ReadClient(snapshot), reconcile,
        ))
        self.assertTrue(callable(callback))
        self.assertTrue(stream.ready_for_strategy)
        self.assertEqual(len(accepted), 1)

    def test_connect_closes_stream_when_rest_snapshot_disagrees(self):
        first = {"orders": [], "positions": [],
                 "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0.00"}}
        second = {"orders": [], "positions": [],
                  "account_state": {"balance": "99.00", "equity": "99.00", "used_margin": "0.00"}}
        stream = _Stream([{"event_type": "trading_state_snapshot", "payload": first}])
        with self.assertRaisesRegex(TransactionWaitError, "disagree"):
            asyncio.run(connect_reconciled_transaction_stream(
                stream, _ReadClient(second), lambda *_: True,
            ))
        self.assertTrue(stream.closed)
        self.assertFalse(stream.ready_for_strategy)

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
