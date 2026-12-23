import unittest
from datetime import datetime, timezone

from backend.broker_reconciliation import (
    BrokerReconciliationError,
    ExnessBrokerSnapshotVerifier,
    DurableSnapshotReconciler,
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



class BrokerSnapshotVerifierTests(unittest.IsolatedAsyncioTestCase):
    async def test_signed_client_verifier_builds_protection_and_close_proofs(self):
        now = int(datetime.now(timezone.utc).timestamp() * 1000)
        snapshot = {
            "orders": [{
                "order_id": "30001", "position_id": "20001",
                "order_type": "sltp", "state": "placed",
                "stop_loss_price": "1.08000", "take_profit_price": "1.09000",
            }],
            "positions": [{
                "position_id": "20001", "instrument": "EURUSD",
                "direction": "buy", "volume": "0.01", "state": "open",
            }],
            "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"},
        }

        class FakeReadOnly:
            async def read_trading_snapshot(self):
                return snapshot

            async def read_account(self):
                return {"is_demo": True, "settings": {"currency": "USD"}}

            async def read_deals_history(self, **_kwargs):
                stamp = datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")
                return {"items": [
                    {"event_time": stamp, "deal": {
                        "deal_id": "10001", "position_id": "20001", "instrument": "EURUSD", "type": "open",
                        "profit": {"amount": "0", "currency": "USD"},
                        "commission": "0", "swap": "0",
                    }},
                    {"event_time": stamp, "deal": {
                        "deal_id": "10002", "position_id": "20001", "instrument": "EURUSD", "type": "close",
                        "profit": {"amount": "2.50", "currency": "USD"},
                        "commission": "0", "swap": "0",
                    }},
                ]}

        class FakeMarket:
            async def read_limits(self):
                return {"limits": {"rest": {"methods": [{
                    "api_operation_id": "getDealsHistory",
                    "limits": {"history_age_days": 90, "history_range_days": 30},
                }]}}}

        verifier = ExnessBrokerSnapshotVerifier(
            FakeReadOnly(), market_client=FakeMarket(), clock_ms=lambda: now,
        )
        protection = await verifier.verify_protection("20001", {
            "instrument": "EURUSD", "stop_loss_price": "1.08000",
            "take_profit_price": "1.09000",
        })
        self.assertTrue(protection["stop_loss"])
        self.assertTrue(protection["take_profit"])

        snapshot["positions"] = []
        closed = await verifier.verify_closed("20001", {
            "status": "success", "opened_at_ms": now - 60_000,
        })
        self.assertTrue(closed["position_absent"])
        self.assertEqual(closed["realized_profit"], "2.50")
        self.assertEqual(closed["realized_profit_scope"], "POSITION_LIFETIME_NET")


    async def test_signed_close_reconciliation_follows_history_cursor_pages(self):
        now = int(datetime.now(timezone.utc).timestamp() * 1000)
        stamp = datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")
        snapshot = {"orders": [], "positions": [], "account_state": {
            "balance": "100.00", "equity": "100.00", "used_margin": "0",
        }}

        class FakeMarket:
            async def read_limits(self):
                return {"limits": {"rest": {"methods": [{
                    "api_operation_id": "getDealsHistory",
                    "limits": {"history_age_days": 90, "history_range_days": 30},
                }]}}}

        class FakeReadOnly:
            def __init__(self):
                self.calls = []
            async def read_trading_snapshot(self):
                return snapshot
            async def read_account(self):
                return {"is_demo": True, "settings": {"currency": "USD"}}
            async def read_deals_history(self, **kwargs):
                self.calls.append(kwargs)
                if "cursor" in kwargs:
                    return {"items": [{"event_time": stamp, "deal": {
                        "deal_id": "20002-close", "position_id": "20002", "instrument": "EURUSD", "type": "close",
                        "profit": {"amount": "2.50", "currency": "USD"},
                        "commission": "0", "swap": "0",
                    }}], "has_more": False}
                return {"items": [{"event_time": stamp, "deal": {
                    "deal_id": "20002-open", "position_id": "20002", "instrument": "EURUSD", "type": "open",
                    "profit": {"amount": "0", "currency": "USD"},
                    "commission": "0", "swap": "0",
                }}], "next_cursor": "opaque-next-page", "has_more": True}

        client = FakeReadOnly()
        verifier = ExnessBrokerSnapshotVerifier(
            client, market_client=FakeMarket(), clock_ms=lambda: now,
        )
        closed = await verifier.verify_closed("20002", {"opened_at_ms": now - 60_000})
        self.assertEqual(closed["realized_profit"], "2.50")
        self.assertEqual(len(client.calls), 2)
        self.assertEqual(client.calls[1], {"cursor": "opaque-next-page", "limit": 200})

    async def test_signed_close_reconciliation_splits_history_by_broker_range_limit(self):
        now = int(datetime.now(timezone.utc).timestamp() * 1000)
        opened = now - 86_400_000 - 10_000
        old_stamp = datetime.fromtimestamp((opened - 10_000) / 1000, tz=timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")
        close_stamp = datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")
        snapshot = {"orders": [], "positions": [], "account_state": {
            "balance": "100.00", "equity": "100.00", "used_margin": "0",
        }}

        class FakeMarket:
            async def read_limits(self):
                return {"limits": {"rest": {"methods": [{
                    "api_operation_id": "getDealsHistory",
                    "limits": {"history_age_days": 90, "history_range_days": 1},
                }]}}}

        class FakeReadOnly:
            def __init__(self):
                self.calls = []
            async def read_trading_snapshot(self):
                return snapshot
            async def read_account(self):
                return {"is_demo": True, "settings": {"currency": "USD"}}
            async def read_deals_history(self, **kwargs):
                self.calls.append(kwargs)
                if kwargs.get("to_time"):
                    return {"items": [{"event_time": old_stamp, "deal": {
                        "deal_id": "20003-open", "position_id": "20003", "instrument": "EURUSD", "type": "open",
                        "profit": {"amount": "0", "currency": "USD"},
                        "commission": "0", "swap": "0",
                    }}], "has_more": False}
                return {"items": [{"event_time": close_stamp, "deal": {
                    "deal_id": "20003-close", "position_id": "20003", "instrument": "EURUSD", "type": "close",
                    "profit": {"amount": "1.25", "currency": "USD"},
                    "commission": "0", "swap": "0",
                }}], "has_more": False}

        client = FakeReadOnly()
        verifier = ExnessBrokerSnapshotVerifier(
            client, market_client=FakeMarket(), clock_ms=lambda: now,
        )
        closed = await verifier.verify_closed("20003", {"opened_at_ms": opened})
        self.assertEqual(closed["realized_profit"], "1.25")
        self.assertEqual(len(client.calls), 2)
        self.assertIsNotNone(client.calls[0].get("to_time"))
        self.assertNotIn("to_time", client.calls[1])

    async def test_position_lifetime_net_includes_position_linked_swap_fee_without_instrument(self):
        now = int(datetime.now(timezone.utc).timestamp() * 1000)
        stamps = [
            datetime.fromtimestamp((now - 30_000) / 1000, tz=timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z"),
            datetime.fromtimestamp((now - 10_000) / 1000, tz=timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z"),
            datetime.fromtimestamp((now - 1_000) / 1000, tz=timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z"),
        ]
        snapshot = {"orders": [], "positions": [], "account_state": {
            "balance": "100.00", "equity": "100.00", "used_margin": "0",
        }}

        class FakeMarket:
            async def read_limits(self):
                return {"limits": {"rest": {"methods": [{
                    "api_operation_id": "getDealsHistory",
                    "limits": {"history_age_days": 90, "history_range_days": 30},
                }]}}}

        class FakeReadOnly:
            async def read_trading_snapshot(self):
                return snapshot
            async def read_account(self):
                return {"is_demo": True, "settings": {"currency": "USD"}}
            async def read_deals_history(self, **kwargs):
                return {"items": [
                    {"event_time": stamps[0], "deal": {
                        "deal_id": "20004-open", "position_id": "20004", "instrument": "EURUSD", "type": "open",
                        "profit": {"amount": "0", "currency": "USD"}, "commission": "0",
                    }},
                    {"event_time": stamps[1], "deal": {
                        "deal_id": "20004-swap", "position_id": "20004", "type": "swap_fee",
                        "profit": {"amount": "-0.30", "currency": "USD"},
                    }},
                    {"event_time": stamps[2], "deal": {
                        "deal_id": "20004-close", "position_id": "20004", "instrument": "EURUSD", "type": "close",
                        "profit": {"amount": "1.00", "currency": "USD"}, "commission": "0",
                    }},
                ], "has_more": False}

        verifier = ExnessBrokerSnapshotVerifier(
            FakeReadOnly(), market_client=FakeMarket(), clock_ms=lambda: now,
        )
        closed = await verifier.verify_closed("20004", {"opened_at_ms": now - 60_000})
        self.assertEqual(closed["realized_profit"], "0.70")


if __name__ == "__main__":
    unittest.main()



class DurableSnapshotReconcilerTests(unittest.IsolatedAsyncioTestCase):
    async def test_matching_snapshots_are_persisted_as_idempotent_receipt(self):
        now = 1_800_000_000_000
        snapshot = {
            "orders": [],
            "positions": [],
            "account_state": {"balance": "100.00", "equity": "100.00", "used_margin": "0"},
        }

        class Journal:
            def __init__(self):
                self.intents = []
                self.events = []

            async def create_intent(self, *args):
                self.intents.append(args)
                return {"created": True}

            async def append_event(self, *args):
                self.events.append(args)
                return {"recorded": True, "event_id": args[0]}

        journal = Journal()
        reconcile = DurableSnapshotReconciler(journal, clock_ms=lambda: now)
        event = {"event_type": "trading_state_snapshot", "payload": snapshot}
        self.assertIs(await reconcile(event, snapshot), True)
        self.assertEqual(len(journal.intents), 1)
        self.assertEqual(len(journal.events), 1)
        self.assertEqual(journal.events[0][2], "RECONCILIATION")
        self.assertTrue(journal.events[0][3]["stream_rest_match"])
        self.assertEqual(journal.events[0][3]["positions_count"], 0)

        # Replaying the same initial snapshot uses stable IDs and remains safe.
        self.assertIs(await reconcile(event, snapshot), True)
        self.assertEqual(journal.intents[0][0], journal.intents[1][0])
        self.assertEqual(journal.events[0][0], journal.events[1][0])

    async def test_mismatched_or_invalid_snapshot_is_not_persisted(self):
        class Journal:
            def __init__(self):
                self.calls = 0
            async def create_intent(self, *args):
                self.calls += 1
            async def append_event(self, *args):
                self.calls += 1

        journal = Journal()
        reconcile = DurableSnapshotReconciler(
            journal, clock_ms=lambda: 1_800_000_000_000,
        )
        stream = {
            "event_type": "trading_state_snapshot",
            "payload": {
                "orders": [], "positions": [],
                "account_state": {"balance": "100", "equity": "100", "used_margin": "0"},
            },
        }
        different = dict(stream["payload"])
        different["account_state"] = {
            "balance": "99", "equity": "99", "used_margin": "0",
        }
        with self.assertRaises(BrokerReconciliationError):
            await reconcile(stream, different)
        with self.assertRaises(BrokerReconciliationError):
            await reconcile(stream, {"orders": [], "positions": []})
        self.assertEqual(journal.calls, 0)


if __name__ == "__main__":
    unittest.main()
