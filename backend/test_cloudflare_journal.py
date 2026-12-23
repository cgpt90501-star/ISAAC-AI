"""Local safety tests for the Cloudflare Durable Object execution journal."""
import sqlite3
import tempfile
import time
import unittest
from pathlib import Path
from types import SimpleNamespace

# The backend unit-test job intentionally installs only FastAPI/crypto dependencies.
# Stub the Durable Object base class so journal logic can be tested with SQLite locally.
import sys
import types

if "workers" not in sys.modules:
    workers_stub = types.ModuleType("workers")
    class _DurableObject:
        def __init__(self, ctx, env):
            pass
    workers_stub.DurableObject = _DurableObject
    sys.modules["workers"] = workers_stub

from backend.cloudflare_journal import IsaacExecutionJournal, _verified_monitor_protection, _CLOSE_GATES, _demo_execution_authorized


class _Rows:
    def __init__(self, rows):
        self._rows = [SimpleNamespace(**dict(row)) for row in rows]

    def one(self):
        if not self._rows:
            raise AssertionError("Expected one SQL row.")
        return self._rows[0]

    def toArray(self):
        return self._rows


class _Cursor:
    def __init__(self, cursor):
        self.rowsWritten = max(cursor.rowcount, 0)


class _Sql:
    def __init__(self, path):
        self.db = sqlite3.connect(path)
        self.db.row_factory = sqlite3.Row

    def exec(self, query, *args):
        cursor = self.db.execute(query, args)
        self.db.commit()
        if query.lstrip().upper().startswith(("SELECT", "PRAGMA")):
            return _Rows(cursor.fetchall())
        return _Cursor(cursor)


class CloudflareJournalTests(unittest.IsolatedAsyncioTestCase):
    def test_read_only_diagnostics_worker_never_authorizes_journal_execution(self):
        self.assertFalse(_demo_execution_authorized({
            "ISAAC_DEMO_EXECUTION_ENABLED": "true",
            "ISAAC_WORKER_NAME": "isaac-exness-diagnostics",
            "ISAAC_WORKER_MODE": "READ_ONLY_DEMO_DIAGNOSTICS",
        }))
        self.assertFalse(_demo_execution_authorized(SimpleNamespace(
            ISAAC_DEMO_EXECUTION_ENABLED="true",
            ISAAC_WORKER_NAME="isaac-exness-diagnostics",
            ISAAC_WORKER_MODE="TRUSTED_DEMO_EXECUTION",
        )))
        self.assertTrue(_demo_execution_authorized({
            "ISAAC_DEMO_EXECUTION_ENABLED": "true",
            "ISAAC_WORKER_NAME": "isaac-ai-trusted-backend",
            "ISAAC_WORKER_MODE": "TRUSTED_DEMO_EXECUTION",
        }))
        self.assertFalse(_demo_execution_authorized({"ISAAC_DEMO_EXECUTION_ENABLED": "true"}))
        self.assertFalse(_demo_execution_authorized({
            "ISAAC_DEMO_EXECUTION_ENABLED": "false",
            "ISAAC_WORKER_MODE": "TRUSTED_DEMO_EXECUTION",
        }))

    async def asyncSetUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.journal = object.__new__(IsaacExecutionJournal)
        self.journal.sql = _Sql(Path(self.temp.name) / "journal.sqlite")
        self.journal.sql.exec("""
            CREATE TABLE execution_intents (
                intent_id TEXT PRIMARY KEY,
                symbol TEXT NOT NULL CHECK(symbol = 'EURUSD'),
                account_mode TEXT NOT NULL CHECK(account_mode = 'DEMO'),
                state TEXT NOT NULL,
                idempotency_key TEXT NOT NULL UNIQUE,
                metadata_json TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
        """)
        self.journal.sql.exec("""
            CREATE TABLE execution_events (
                sequence INTEGER PRIMARY KEY AUTOINCREMENT,
                event_id TEXT NOT NULL UNIQUE,
                intent_id TEXT NOT NULL,
                event_type TEXT NOT NULL,
                payload_json TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL
            )
        """)

        self.journal.sql.exec("""
            CREATE TABLE risk_account_state (
                singleton INTEGER PRIMARY KEY CHECK(singleton = 1),
                day_key TEXT NOT NULL, week_key TEXT NOT NULL,
                day_start_equity TEXT NOT NULL, week_start_equity TEXT NOT NULL,
                peak_equity TEXT NOT NULL, balance TEXT NOT NULL, equity TEXT NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
        """)
        self.journal.sql.exec("""
            CREATE TABLE risk_account_snapshots (
                snapshot_id TEXT PRIMARY KEY, timestamp_ms INTEGER NOT NULL,
                balance TEXT NOT NULL, equity TEXT NOT NULL
            )
        """)
        self.journal.sql.exec("""
            CREATE TABLE risk_trade_ledger (
                trade_id TEXT PRIMARY KEY, opened_at_ms INTEGER NOT NULL,
                opened_day_key TEXT NOT NULL,
                status TEXT NOT NULL CHECK(status IN ('OPEN', 'CLOSED')),
                closed_at_ms INTEGER, net_profit TEXT, opened_volume TEXT
            )
        """)
        self.journal.sql.exec("""
            CREATE TABLE execution_reservations (
                intent_id TEXT PRIMARY KEY,
                state TEXT NOT NULL CHECK(state IN ('RESERVED', 'RECONCILIATION_REQUIRED')),
                broker_open_positions INTEGER NOT NULL CHECK(broker_open_positions >= 0),
                reservation_nonce TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL
            )
        """)
        self.journal.sql.exec("""
            CREATE TABLE position_monitor_tasks (
                intent_id TEXT PRIMARY KEY,
                position_id TEXT NOT NULL,
                state TEXT NOT NULL,
                next_check_ms INTEGER NOT NULL,
                last_check_ms INTEGER,
                last_error TEXT
            )
        """)
        await self.journal.create_intent(
            "intent-001", "EURUSD", "DEMO", "idem-00001", {"strategy": "EURUSD"}
        )

    async def asyncTearDown(self):
        self.journal.sql.db.close()
        self.temp.cleanup()

    async def _to_preflight(self):
        await self.journal.transition_intent("intent-001", "OBSERVING")
        await self.journal.transition_intent("intent-001", "SETUP_CANDIDATE")
        await self.journal.transition_intent("intent-001", "PREFLIGHT")

    async def _pass_preflight(self):
        await self.journal.append_event(
            "event-preflight", "intent-001", "PREFLIGHT_RESULT", {"action": "open", "passed": True}
        )
        gates = {
            "demo_account_verified", "account_permission_verified", "symbol_verified",
            "market_data_fresh", "strategy_signal_valid", "session_allowed",
            "spread_within_limit", "price_within_slippage", "risk_limits_passed", "no_martingale",
            "volume_matches_broker_step", "margin_sufficient", "stop_loss_valid",
            "take_profit_valid", "news_clearance_passed",
            "no_conflicting_open_position", "broker_state_reconciled",
        }
        return {"gates": {name: True for name in gates}}

    async def test_atomic_position_reservations_enforce_two_position_limit(self):
        first = await self.journal.reserve_open_slot("reserve-0001", 0, 2)
        second = await self.journal.reserve_open_slot("reserve-0002", 0, 2)
        third = await self.journal.reserve_open_slot("reserve-0003", 0, 2)
        self.assertTrue(first["reserved"])
        self.assertTrue(second["reserved"])
        self.assertFalse(third["reserved"])
        duplicate = await self.journal.reserve_open_slot("reserve-0001", 0, 2)
        self.assertFalse(duplicate["reserved"])
        await self.journal.release_open_slot("reserve-0001")
        retry = await self.journal.reserve_open_slot("reserve-0003", 0, 2)
        self.assertTrue(retry["reserved"])
        await self.journal.mark_open_slot_uncertain("reserve-0002")
        blocked = await self.journal.reserve_open_slot("reserve-0004", 0, 2)
        self.assertFalse(blocked["reserved"])

    async def test_broker_and_ledger_position_counts_are_combined_conservatively(self):
        stamp = time.time_ns() // 1_000_000
        await self.journal.record_account_snapshot("snapshot-reserve", stamp, "100", "100")
        await self.journal.record_trade_open("position-reserve", stamp, "0.01")
        first = await self.journal.reserve_open_slot("reserve-0005", 0, 2)
        second = await self.journal.reserve_open_slot("reserve-0006", 0, 2)
        self.assertTrue(first["reserved"])
        self.assertFalse(second["reserved"])

    async def test_managed_position_list_preserves_internal_execution_mode(self):
        self.journal.sql.exec("""
            CREATE TABLE IF NOT EXISTS position_monitor_tasks (
                intent_id TEXT PRIMARY KEY, position_id TEXT NOT NULL,
                state TEXT NOT NULL, next_check_ms INTEGER NOT NULL,
                last_check_ms INTEGER, last_error TEXT
            )
        """)
        self.journal.sql.exec(
            "UPDATE execution_intents SET state = 'POSITION_MONITORING', metadata_json = ? WHERE intent_id = ?",
            '{"execution_mode":"ai"}', "intent-001",
        )
        await self.journal.append_event(
            "event-fill-ai", "intent-001", "BROKER_FILL",
            {"confirmed": True, "position_id": "20001"},
        )
        self.journal.sql.exec(
            """INSERT INTO position_monitor_tasks
               (intent_id, position_id, state, next_check_ms)
               VALUES (?, ?, 'ACTIVE', ?)""",
            "intent-001", "20001", time.time_ns() // 1_000_000,
        )
        result = await self.journal.list_managed_positions()
        self.assertEqual(result["count"], 1)
        self.assertEqual(result["positions"][0]["execution_mode"], "ai")
        self.assertEqual(result["positions"][0]["position_id"], "20001")

    async def test_close_pending_transition_locks_out_duplicate_close_requests(self):
        self.journal.sql.exec(
            "UPDATE execution_intents SET state = 'POSITION_MONITORING' WHERE intent_id = ?",
            "intent-001",
        )
        await self.journal.append_event(
            "event-fill-close", "intent-001", "BROKER_FILL",
            {"confirmed": True, "position_id": "20001", "filled_volume": "0.01",
             "operation_id": "12345", "client_request_id": "idem-00001"},
        )
        await self.journal.append_event(
            "event-protection-close", "intent-001", "PROTECTION_CONFIRMED",
            {"position_id": "20001", "stop_loss": True, "take_profit": True,
             "stop_loss_order_id": "30001", "take_profit_order_id": "30002",
             "stop_loss_price": "1.0835", "take_profit_price": "1.0910"},
        )
        await self.journal.append_event(
            "event-close-preflight", "intent-001", "PREFLIGHT_RESULT",
            {"action": "close", "passed": True,
             "gates": {name: True for name in _CLOSE_GATES}},
        )
        await self.journal.transition_intent(
            "intent-001", "CLOSE_PENDING", {"position_id": "20001"},
        )
        with self.assertRaises(ValueError):
            await self.journal.transition_intent(
                "intent-001", "CLOSE_PENDING", {"position_id": "20001"},
            )

    async def test_only_eurusd_demo_intents_are_created(self):
        with self.assertRaises(ValueError):
            await self.journal.create_intent(
                "intent-real", "EURUSD", "LIVE", "idem-live-01", {}
            )
        with self.assertRaises(ValueError):
            await self.journal.create_intent(
                "intent-gold", "XAUUSD", "DEMO", "idem-gold-01", {}
            )

    async def test_unresolved_reconciliation_cannot_resume_automation(self):
        # asyncSetUp already created this intent with its canonical metadata.
        await self.journal.transition_intent("intent-001", "OBSERVING")
        await self.journal.transition_intent("intent-001", "SAFE_PAUSE")
        await self.journal.transition_intent("intent-001", "RECONCILIATION_REQUIRED")
        with self.assertRaises(ValueError):
            await self.journal.transition_intent("intent-001", "OBSERVING")
        disabled = await self.journal.transition_intent("intent-001", "DISABLED")
        self.assertEqual(disabled["state"], "DISABLED")

    async def test_pending_order_requires_durable_passing_preflight_and_all_gates(self):
        await self._to_preflight()
        with self.assertRaises(ValueError):
            await self.journal.transition_intent(
                "intent-001", "ORDER_PENDING", {"gates": {}}
            )
        proof = await self._pass_preflight()
        with self.assertRaises(ValueError):
            await self.journal.transition_intent(
                "intent-001", "ORDER_PENDING",
                {"gates": {name: True for name in proof["gates"] if name != "margin_sufficient"}},
            )
        result = await self.journal.transition_intent(
            "intent-001", "ORDER_PENDING", proof
        )
        self.assertEqual(result["state"], "ORDER_PENDING")

    async def test_broker_ack_is_not_a_fill_and_protection_is_required(self):
        await self._to_preflight()
        proof = await self._pass_preflight()
        await self.journal.transition_intent("intent-001", "ORDER_PENDING", proof)
        await self.journal.append_event(
            "event-ack", "intent-001", "BROKER_ACK", {"action": "open", "operation_id": "123456789", "client_request_id": "idem-00001"}
        )
        with self.assertRaises(ValueError):
            await self.journal.transition_intent(
                "intent-001", "BROKER_CONFIRMED",
                {"fill_confirmed": True, "position_id": "12345", "filled_volume": "0.01", "operation_id": "123456789", "client_request_id": "idem-00001"},
            )
        await self.journal.append_event(
            "event-fill", "intent-001", "BROKER_FILL",
            {"position_id": "12345", "filled_volume": "0.01", "operation_id": "123456789", "client_request_id": "idem-00001", "confirmed": True},
        )
        await self.journal.transition_intent(
            "intent-001", "BROKER_CONFIRMED",
            {"fill_confirmed": True, "position_id": "12345", "filled_volume": "0.01", "operation_id": "123456789", "client_request_id": "idem-00001"},
        )
        with self.assertRaises(ValueError):
            await self.journal.transition_intent("intent-001", "POSITION_MONITORING")
        await self.journal.append_event(
            "event-protection-wrong-position", "intent-001", "PROTECTION_CONFIRMED",
            {"position_id": "99999", "stop_loss": True, "take_profit": True,
             "stop_loss_order_id": "30001", "take_profit_order_id": "30002",
             "stop_loss_price": "1.08000", "take_profit_price": "1.09000"},
        )
        with self.assertRaises(ValueError):
            await self.journal.transition_intent("intent-001", "POSITION_MONITORING")
        await self.journal.append_event(
            "event-protection", "intent-001", "PROTECTION_CONFIRMED",
            {"position_id": "12345", "stop_loss": True, "take_profit": True,
             "stop_loss_order_id": "30001", "take_profit_order_id": "30002",
             "stop_loss_price": "1.08000", "take_profit_price": "1.09000"},
        )
        result = await self.journal.transition_intent(
            "intent-001", "POSITION_MONITORING"
        )
        self.assertEqual(result["state"], "POSITION_MONITORING")

    async def test_close_requires_broker_confirmed_close_event(self):
        await self._to_preflight()
        proof = await self._pass_preflight()
        await self.journal.transition_intent("intent-001", "ORDER_PENDING", proof)
        await self.journal.append_event(
            "event-ack", "intent-001", "BROKER_ACK", {"action": "open", "operation_id": "123456789", "client_request_id": "idem-00001"}
        )
        await self.journal.append_event(
            "event-fill", "intent-001", "BROKER_FILL",
            {"position_id": "12345", "filled_volume": "0.01", "operation_id": "123456789", "client_request_id": "idem-00001", "confirmed": True},
        )
        await self.journal.transition_intent(
            "intent-001", "BROKER_CONFIRMED",
            {"fill_confirmed": True, "position_id": "12345", "filled_volume": "0.01", "operation_id": "123456789", "client_request_id": "idem-00001"},
        )
        await self.journal.append_event(
            "event-protection", "intent-001", "PROTECTION_CONFIRMED",
            {"position_id": "12345", "stop_loss": True, "take_profit": True,
             "stop_loss_order_id": "30001", "take_profit_order_id": "30002",
             "stop_loss_price": "1.08000", "take_profit_price": "1.09000"},
        )
        await self.journal.transition_intent("intent-001", "POSITION_MONITORING")
        with self.assertRaises(ValueError):
            await self.journal.transition_intent("intent-001", "CLOSED")
        await self.journal.append_event(
            "event-close-preflight", "intent-001", "PREFLIGHT_RESULT",
            {"action": "close", "passed": True, "gates": {
                "demo_account_verified": True, "account_permission_verified": True,
                "symbol_verified": True, "market_data_fresh": True,
                "price_within_slippage": True, "broker_state_reconciled": True,
                "position_verified": True,
            }}
        )
        await self.journal.append_event(
            "event-close-ack-wrong-position", "intent-001", "BROKER_ACK",
            {"action": "close", "operation_id": "456788", "client_request_id": "close-00001"}
        )
        await self.journal.append_event(
            "event-close-wrong-position", "intent-001", "CLOSE_CONFIRMED",
            {"closed": True, "position_id": "99999", "close_operation_id": "456788",
             "client_request_id": "close-00001"}
        )
        with self.assertRaises(ValueError):
            await self.journal.transition_intent("intent-001", "CLOSED")
        await self.journal.append_event(
            "event-close-ack", "intent-001", "BROKER_ACK",
            {"action": "close", "operation_id": "456789", "client_request_id": "close-00002"}
        )
        await self.journal.append_event(
            "event-close", "intent-001", "CLOSE_CONFIRMED",
            {"closed": True, "position_id": "12345", "close_operation_id": "456789",
             "client_request_id": "close-00002"}
        )
        result = await self.journal.transition_intent("intent-001", "CLOSED")
        self.assertEqual(result["state"], "CLOSED")

    async def test_idempotency_and_event_ids_cannot_be_reused_for_different_data(self):
        with self.assertRaises(ValueError):
            await self.journal.create_intent(
                "intent-other", "EURUSD", "DEMO", "idem-00001", {"strategy": "EURUSD"}
            )
        await self.journal.append_event(
            "event-safe", "intent-001", "SAFE_PAUSE", {"reason": "manual"}
        )
        with self.assertRaises(ValueError):
            await self.journal.append_event(
                "event-safe", "intent-001", "SAFE_PAUSE", {"reason": "different"}
            )

    async def test_fill_proof_must_match_confirmed_broker_fill(self):
        await self._to_preflight()
        proof = await self._pass_preflight()
        await self.journal.transition_intent("intent-001", "ORDER_PENDING", proof)
        await self.journal.append_event(
            "event-ack", "intent-001", "BROKER_ACK", {"action": "open", "operation_id": "123456789", "client_request_id": "idem-00001"}
        )
        await self.journal.append_event(
            "event-fill", "intent-001", "BROKER_FILL",
            {"position_id": "12345", "filled_volume": "0.01", "operation_id": "123456789", "client_request_id": "idem-00001", "confirmed": True},
        )
        with self.assertRaises(ValueError):
            await self.journal.transition_intent(
                "intent-001", "BROKER_CONFIRMED",
                {"fill_confirmed": True, "position_id": "99999", "filled_volume": "0.01", "operation_id": "123456789", "client_request_id": "idem-00001"},
            )


    async def test_fill_must_correlate_to_the_same_ack_operation_and_intent(self):
        await self._to_preflight()
        proof = await self._pass_preflight()
        await self.journal.transition_intent("intent-001", "ORDER_PENDING", proof)
        await self.journal.append_event(
            "event-ack", "intent-001", "BROKER_ACK",
            {"action": "open", "operation_id": "123456789", "client_request_id": "idem-00001"},
        )
        await self.journal.append_event(
            "event-fill-wrong-operation", "intent-001", "BROKER_FILL",
            {"position_id": "12345", "filled_volume": "0.01",
             "operation_id": "987654321", "client_request_id": "idem-00001",
             "confirmed": True},
        )
        with self.assertRaises(ValueError):
            await self.journal.transition_intent(
                "intent-001", "BROKER_CONFIRMED",
                {"fill_confirmed": True, "position_id": "12345",
                 "filled_volume": "0.01", "operation_id": "123456789",
                 "client_request_id": "idem-00001"},
            )

    async def test_protection_and_close_events_require_positive_confirmation(self):
        await self._to_preflight()
        proof = await self._pass_preflight()
        await self.journal.transition_intent("intent-001", "ORDER_PENDING", proof)
        await self.journal.append_event(
            "event-ack", "intent-001", "BROKER_ACK", {"action": "open", "operation_id": "123456789", "client_request_id": "idem-00001"}
        )
        await self.journal.append_event(
            "event-fill", "intent-001", "BROKER_FILL",
            {"position_id": "12345", "filled_volume": "0.01", "operation_id": "123456789", "client_request_id": "idem-00001", "confirmed": True},
        )
        await self.journal.transition_intent(
            "intent-001", "BROKER_CONFIRMED",
            {"fill_confirmed": True, "position_id": "12345", "filled_volume": "0.01", "operation_id": "123456789", "client_request_id": "idem-00001"},
        )
        await self.journal.append_event(
            "event-protection-false", "intent-001", "PROTECTION_CONFIRMED",
            {"stop_loss": False, "take_profit": True},
        )
        with self.assertRaises(ValueError):
            await self.journal.transition_intent("intent-001", "POSITION_MONITORING")
        await self.journal.append_event(
            "event-protection-true", "intent-001", "PROTECTION_CONFIRMED",
            {"position_id": "12345", "stop_loss": True, "take_profit": True,
             "stop_loss_order_id": "30001", "take_profit_order_id": "30002",
             "stop_loss_price": "1.08000", "take_profit_price": "1.09000"},
        )
        await self.journal.transition_intent("intent-001", "POSITION_MONITORING")
        await self.journal.append_event(
            "event-close-false", "intent-001", "CLOSE_CONFIRMED", {"closed": False}
        )
        with self.assertRaises(ValueError):
            await self.journal.transition_intent("intent-001", "CLOSED")



    async def test_durable_object_constructor_initializes_persistent_risk_tables(self):
        from types import SimpleNamespace
        sql = _Sql(Path(self.temp.name) / "constructed.sqlite")
        journal = IsaacExecutionJournal(
            SimpleNamespace(storage=SimpleNamespace(sql=sql)), {},
        )
        from datetime import datetime, timezone
        stamp = int(datetime(2026, 12, 14, 8, 0, tzinfo=timezone.utc).timestamp() * 1000)
        result = await journal.record_account_snapshot(
            "snapshot-constructed", stamp, "100.00", "100.00",
        )
        self.assertTrue(result["recorded"])
        state = await journal.get_risk_state(
            now_ms=stamp + 1000, open_positions=0, martingale_detected=False,
            proposed_volume="0.01",
        )
        self.assertTrue(state["allowed"])
        sql.db.close()

    async def test_persistent_risk_ledger_survives_restart_and_deduplicates_events(self):
        from datetime import datetime, timezone
        stamp = int(datetime(2026, 12, 14, 8, 0, tzinfo=timezone.utc).timestamp() * 1000)
        self.assertTrue((await self.journal.record_account_snapshot(
            "snapshot-0001", stamp, "100.00", "100.00"
        ))["recorded"])
        self.assertFalse((await self.journal.record_account_snapshot(
            "snapshot-0001", stamp, "100.00", "100.00"
        ))["recorded"])
        self.assertTrue((await self.journal.record_trade_open("position-001", stamp, "0.01"))["recorded"])
        self.assertFalse((await self.journal.record_trade_open("position-001", stamp, "0.01"))["recorded"])
        self.assertTrue((await self.journal.record_trade_outcome(
            "position-001", stamp + 1000, "-1.25"
        ))["recorded"])
        self.assertFalse((await self.journal.record_trade_outcome(
            "position-001", stamp + 1000, "-1.25"
        ))["recorded"])
        restarted = object.__new__(IsaacExecutionJournal)
        restarted.sql = self.journal.sql
        state = await restarted.get_risk_state(
            now_ms=stamp + 2000, open_positions=0, martingale_detected=False,
            proposed_volume="0.01",
        )
        self.assertTrue(state["allowed"])
        self.assertEqual(state["trades_today"], 1)
        self.assertEqual(state["daily_losses"], 1)
        self.assertEqual(state["consecutive_losses"], 1)


    async def test_persistent_ledger_enforces_daily_and_consecutive_loss_stops(self):
        from datetime import datetime, timezone
        stamp = int(datetime(2026, 12, 14, 8, 0, tzinfo=timezone.utc).timestamp() * 1000)
        await self.journal.record_account_snapshot("snapshot-limits", stamp, "100", "100")
        for index in range(4):
            trade_id = f"position-{1000 + index}"
            await self.journal.record_trade_open(trade_id, stamp + index, "0.01")
            await self.journal.record_trade_outcome(
                trade_id, stamp + 1000 + index, "-0.25",
            )
        state = await self.journal.get_risk_state(
            now_ms=stamp + 2000, open_positions=0, martingale_detected=False,
            proposed_volume="0.01",
        )
        self.assertFalse(state["allowed"])
        self.assertEqual(state["trades_today"], 4)
        self.assertEqual(state["daily_losses"], 4)
        self.assertEqual(state["consecutive_losses"], 4)

    async def test_risk_ledger_rolls_daily_counters_on_eat_day_change(self):
        from datetime import datetime, timezone
        monday = int(datetime(2026, 12, 7, 8, 0, tzinfo=timezone.utc).timestamp() * 1000)
        tuesday = int(datetime(2026, 12, 8, 8, 0, tzinfo=timezone.utc).timestamp() * 1000)
        await self.journal.record_account_snapshot("snapshot-0002", monday, "100", "100")
        await self.journal.record_trade_open("position-002", monday, "0.01")
        await self.journal.record_account_snapshot("snapshot-0003", tuesday, "100", "100")
        state = await self.journal.get_risk_state(
            now_ms=tuesday + 1000, open_positions=1, martingale_detected=False,
            proposed_volume="0.01",
        )
        self.assertTrue(state["allowed"])
        self.assertEqual(state["trades_today"], 0)
        self.assertEqual(state["daily_losses"], 0)

    async def test_unresolved_broker_reconciliation_and_pending_closes_block_new_entries(self):
        from datetime import datetime, timezone
        stamp = int(datetime(2026, 12, 14, 8, 0, tzinfo=timezone.utc).timestamp() * 1000)
        await self.journal.record_account_snapshot("snapshot-reconcile-block", stamp, "100", "100")
        before = await self.journal.get_risk_state(
            now_ms=stamp + 1000, open_positions=0, martingale_detected=False,
            proposed_volume="0.01",
        )
        self.assertTrue(before["allowed"])
        self.journal.sql.exec(
            "UPDATE execution_intents SET state = 'CLOSE_PENDING' WHERE intent_id = ?",
            "intent-001",
        )
        pending_close = await self.journal.get_risk_state(
            now_ms=stamp + 1500, open_positions=0, martingale_detected=False,
            proposed_volume="0.01",
        )
        self.assertFalse(pending_close["allowed"])
        self.journal.sql.exec(
            "UPDATE execution_intents SET state = 'RECONCILIATION_REQUIRED' WHERE intent_id = ?",
            "intent-001",
        )
        blocked = await self.journal.get_risk_state(
            now_ms=stamp + 2000, open_positions=0, martingale_detected=False,
            proposed_volume="0.01",
        )
        self.assertFalse(blocked["allowed"])
        self.assertEqual(blocked["unresolved_reconciliation_items"], 1)
        self.assertTrue(any("Unresolved broker reconciliation" in reason
                            for reason in blocked["reasons"]))

    async def test_persistent_risk_ledger_fails_closed_for_stale_or_unknown_state(self):
        from datetime import datetime, timezone
        stamp = int(datetime(2026, 12, 14, 8, 0, tzinfo=timezone.utc).timestamp() * 1000)
        missing = await self.journal.get_risk_state(
            now_ms=stamp, open_positions=0, martingale_detected=False,
            proposed_volume="0.01",
        )
        self.assertFalse(missing["allowed"])
        await self.journal.record_account_snapshot("snapshot-0004", stamp, "100", "100")
        stale = await self.journal.get_risk_state(
            now_ms=stamp + 11_000, open_positions=0, martingale_detected=False,
            proposed_volume="0.01",
        )
        self.assertFalse(stale["allowed"])
        with self.assertRaises(ValueError):
            await self.journal.get_risk_state(
                now_ms=stamp + 1000, open_positions=0, martingale_detected="unknown",
            )

    async def test_journal_rejects_credential_fields_in_common_naming_styles(self):
        unsafe_payloads = (
            {"nested": {"private_key": "never-store-this"}},
            {"nested": {"privateKey": "never-store-this"}},
            {"nested": {"apiKey": "never-store-this"}},
            {"nested": {"access-token": "never-store-this"}},
            {"nested": {"client_secret": "never-store-this"}},
            {"nested": {"Authorization": "Bearer never-store-this"}},
            {"nested": {"signature_value": "never-store-this"}},
        )
        for index, payload in enumerate(unsafe_payloads):
            with self.subTest(payload=payload):
                with self.assertRaises(ValueError):
                    await self.journal.append_event(
                        f"event-secret-{index}", "intent-001", "SAFE_PAUSE", payload,
                    )


    async def test_persistent_anti_martingale_blocks_lot_increase_after_loss(self):
        from datetime import datetime, timezone
        stamp = int(datetime(2026, 12, 14, 8, 0, tzinfo=timezone.utc).timestamp() * 1000)
        await self.journal.record_account_snapshot("snapshot-sizing", stamp, "100", "100")
        await self.journal.record_trade_open("position-loss", stamp, "0.01")
        await self.journal.record_trade_outcome("position-loss", stamp + 1000, "-0.50")

        increased = await self.journal.get_risk_state(
            now_ms=stamp + 2000, open_positions=0, martingale_detected=False,
            proposed_volume="0.02",
        )
        self.assertFalse(increased["allowed"])
        self.assertTrue(any("increases after a losing trade" in reason
                            for reason in increased["reasons"]))

        unchanged = await self.journal.get_risk_state(
            now_ms=stamp + 2000, open_positions=0, martingale_detected=False,
            proposed_volume="0.01",
        )
        self.assertTrue(unchanged["allowed"])

        missing = await self.journal.get_risk_state(
            now_ms=stamp + 2000, open_positions=0, martingale_detected=False,
            proposed_volume=None,
        )
        self.assertFalse(missing["allowed"])


    async def test_pending_close_monitor_defers_before_broker_reads(self):
        class AlarmStorage:
            def __init__(self):
                self.alarm = None
            async def getAlarm(self):
                return self.alarm
            async def get(self, key):
                if key == "isaac_automation_control_v1":
                    return {
                        "state": "RUNNING", "revision": 1,
                        "updated_at_ms": time.time_ns() // 1_000_000,
                        "execution_enabled": True, "order_submission_enabled": True,
                    }
                return None
            async def put(self, key, value):
                return None
            def setAlarm(self, timestamp):
                self.alarm = timestamp

        now = time.time_ns() // 1_000_000
        self.journal.sql.exec(
            "UPDATE execution_intents SET state = 'CLOSE_PENDING' WHERE intent_id = ?",
            "intent-001",
        )
        self.journal.sql.exec(
            """INSERT INTO position_monitor_tasks
               (intent_id, position_id, state, next_check_ms)
               VALUES (?, ?, 'ACTIVE', ?)""",
            "intent-001", "20001", now - 1,
        )
        storage = AlarmStorage()
        self.journal.ctx = SimpleNamespace(storage=storage)
        self.journal._isaac_env = {}
        controller_ticks = []
        async def controller_tick(now_ms):
            controller_ticks.append(now_ms)
        self.journal._run_automation_controller_tick = controller_tick
        await self.journal.alarm()
        self.assertEqual(controller_ticks, [])
        row = self.journal.sql.exec(
            "SELECT state, last_error, next_check_ms FROM position_monitor_tasks WHERE intent_id = ?",
            "intent-001",
        ).one()
        self.assertEqual(row.state, "ACTIVE")
        self.assertIsNone(row.last_error)
        self.assertGreater(row.next_check_ms, now)
        self.assertEqual(storage.alarm, row.next_check_ms)

    async def test_alarm_keeps_new_position_monitor_deadline_after_controller_tick(self):
        class AlarmStorage:
            def __init__(self):
                self.alarm = None
            async def getAlarm(self):
                return self.alarm
            async def get(self, key):
                if key == "isaac_automation_control_v1":
                    return {
                        "state": "RUNNING", "revision": 1,
                        "updated_at_ms": time.time_ns() // 1_000_000,
                        "execution_enabled": True, "order_submission_enabled": True,
                    }
                return None
            async def put(self, key, value):
                return None
            def setAlarm(self, timestamp):
                self.alarm = timestamp

        now = time.time_ns() // 1_000_000
        storage = AlarmStorage()
        self.journal.ctx = SimpleNamespace(storage=storage)
        self.journal._isaac_env = {}

        async def controller_tick(now_ms):
            self.journal.sql.exec(
                """INSERT INTO position_monitor_tasks
                   (intent_id, position_id, state, next_check_ms)
                   VALUES (?, ?, 'ACTIVE', ?)""",
                "intent-new", "99999", now_ms + 5000,
            )
            storage.setAlarm(now_ms + 5000)

        self.journal._run_automation_controller_tick = controller_tick
        await self.journal.alarm()
        row = self.journal.sql.exec(
            "SELECT next_check_ms FROM position_monitor_tasks WHERE intent_id = ?",
            "intent-new",
        ).one()
        self.assertEqual(storage.alarm, row.next_check_ms)
        self.assertLess(storage.alarm, now + 30_000)

    async def test_reconciliation_required_watch_stops_before_broker_polling(self):
        class AlarmStorage:
            def __init__(self):
                self.alarm = None
            async def getAlarm(self):
                return self.alarm
            def setAlarm(self, timestamp):
                self.alarm = timestamp

        now = time.time_ns() // 1_000_000
        self.journal.sql.exec(
            "UPDATE execution_intents SET state = 'RECONCILIATION_REQUIRED' WHERE intent_id = ?",
            "intent-001",
        )
        self.journal.sql.exec(
            """INSERT INTO position_monitor_tasks
               (intent_id, position_id, state, next_check_ms)
               VALUES (?, ?, 'ACTIVE', ?)""",
            "intent-001", "20001", now - 1,
        )
        self.journal.ctx = SimpleNamespace(storage=AlarmStorage())
        self.journal._isaac_env = {}
        await self.journal.alarm()
        row = self.journal.sql.exec(
            "SELECT state, last_error FROM position_monitor_tasks WHERE intent_id = ?",
            "intent-001",
        ).one()
        self.assertEqual(row.state, "RECONCILIATION_REQUIRED")
        self.assertEqual(row.last_error, "intent_not_in_position_monitoring_state")

    async def test_monitor_health_requires_durable_alarm_and_no_monitor_errors(self):
        class AlarmStorage:
            def __init__(self, alarm=None, fail=False):
                self.alarm = alarm
                self.fail = fail
            async def getAlarm(self):
                if self.fail:
                    raise RuntimeError("alarm storage unavailable")
                return self.alarm
            def setAlarm(self, timestamp):
                self.alarm = timestamp

        self.journal.ctx = SimpleNamespace(storage=AlarmStorage())
        idle = await self.journal.monitor_health()
        self.assertTrue(idle["scheduler_ready"])
        self.assertEqual(idle["active_positions"], 0)

        self.journal.sql.exec(
            """INSERT INTO position_monitor_tasks
               (intent_id, position_id, state, next_check_ms)
               VALUES ('intent-001', '12345', 'ACTIVE', 9999999999999)"""
        )
        self.assertFalse((await self.journal.monitor_health())["scheduler_ready"])
        repaired = await self.journal.ensure_monitor_scheduler()
        self.assertTrue(repaired["scheduler_ready"])
        self.assertTrue(repaired["alarm_scheduled"])

        self.journal.ctx = SimpleNamespace(storage=AlarmStorage(alarm=9999999999999))
        scheduled = await self.journal.monitor_health()
        self.assertTrue(scheduled["scheduler_ready"])
        self.assertTrue(scheduled["alarm_scheduled"])

        self.journal.sql.exec(
            "UPDATE position_monitor_tasks SET last_error = ? WHERE intent_id = ?",
            "broker_position_protection_unverified", "intent-001",
        )
        issue = await self.journal.monitor_health()
        self.assertFalse(issue["scheduler_ready"])
        self.assertEqual(issue["protection_or_reconciliation_issues"], 1)
        self.journal.ctx = SimpleNamespace(storage=AlarmStorage())
        repaired_with_issue = await self.journal.ensure_monitor_scheduler()
        self.assertTrue(repaired_with_issue["alarm_scheduled"])
        self.assertFalse(repaired_with_issue["scheduler_ready"])

        self.journal.sql.exec(
            "UPDATE position_monitor_tasks SET state = 'RECONCILIATION_REQUIRED', last_error = NULL WHERE intent_id = ?",
            "intent-001",
        )
        unresolved = await self.journal.monitor_health()
        self.assertFalse(unresolved["scheduler_ready"])
        self.assertEqual(unresolved["reconciliation_required_positions"], 1)
        self.assertEqual(unresolved["protection_or_reconciliation_issues"], 1)

        self.journal.ctx = SimpleNamespace(storage=AlarmStorage(fail=True))
        self.assertFalse((await self.journal.monitor_health())["scheduler_ready"])

    async def test_monitor_protection_helper_requires_matching_fresh_signed_sl_tp(self):
        now = 1_800_000_000_000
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
        plan = {"stop_loss": "1.08000", "take_profit_2": "1.09000"}
        proof = _verified_monitor_protection(
            snapshot, "20001", plan, checked_at_ms=now, now_ms=now,
        )
        self.assertIsNotNone(proof)
        self.assertTrue(proof["stop_loss"])
        self.assertTrue(proof["take_profit"])
        self.assertIsNone(_verified_monitor_protection(
            snapshot, "20001", {"stop_loss": "1.07900", "take_profit_2": "1.09000"},
            checked_at_ms=now, now_ms=now,
        ))
        self.assertIsNone(_verified_monitor_protection(
            snapshot, "20001", {}, checked_at_ms=now, now_ms=now,
        ))

if __name__ == "__main__":
    unittest.main()
