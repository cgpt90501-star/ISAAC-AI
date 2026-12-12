"""Fail-closed order lifecycle primitives for ISAAC-AI.

Local reference implementation and test seam only. It has no Exness HTTP
client, signing code, or order-submission method. Production execution must
live in a separately reviewed trusted backend.
"""
from __future__ import annotations

import json
import re
import sqlite3
import time
from dataclasses import dataclass
from enum import Enum
from pathlib import Path
from typing import Any


class State(str, Enum):
    DISABLED = "DISABLED"
    OBSERVING = "OBSERVING"
    SETUP_CANDIDATE = "SETUP_CANDIDATE"
    PREFLIGHT = "PREFLIGHT"
    ORDER_PENDING = "ORDER_PENDING"
    BROKER_CONFIRMED = "BROKER_CONFIRMED"
    POSITION_MONITORING = "POSITION_MONITORING"
    RECONCILIATION_REQUIRED = "RECONCILIATION_REQUIRED"
    SAFE_PAUSE = "SAFE_PAUSE"
    CLOSED = "CLOSED"


_TRANSITIONS = {
    State.DISABLED: {State.OBSERVING, State.SAFE_PAUSE},
    State.OBSERVING: {State.SETUP_CANDIDATE, State.DISABLED, State.SAFE_PAUSE,
                      State.RECONCILIATION_REQUIRED},
    State.SETUP_CANDIDATE: {State.PREFLIGHT, State.OBSERVING, State.SAFE_PAUSE},
    State.PREFLIGHT: {State.ORDER_PENDING, State.OBSERVING, State.SAFE_PAUSE},
    State.ORDER_PENDING: {State.BROKER_CONFIRMED, State.RECONCILIATION_REQUIRED,
                          State.SAFE_PAUSE},
    State.BROKER_CONFIRMED: {State.POSITION_MONITORING,
                              State.RECONCILIATION_REQUIRED, State.SAFE_PAUSE},
    State.POSITION_MONITORING: {State.CLOSED, State.RECONCILIATION_REQUIRED,
                                State.SAFE_PAUSE},
    State.RECONCILIATION_REQUIRED: {State.OBSERVING, State.SAFE_PAUSE, State.DISABLED},
    State.SAFE_PAUSE: {State.DISABLED, State.RECONCILIATION_REQUIRED},
    State.CLOSED: {State.OBSERVING, State.DISABLED},
}

_REQUIRED_PREFLIGHT_GATES = (
    "demo_account_verified", "account_permission_verified", "symbol_verified",
    "market_data_fresh", "strategy_signal_valid", "news_and_session_clear",
    "spread_within_limit", "price_within_slippage", "risk_limits_passed",
    "volume_matches_broker_step", "margin_sufficient", "stop_loss_valid",
    "take_profit_valid", "no_conflicting_open_position", "broker_state_reconciled",
)


class UnsafeTransition(ValueError):
    """Raised when an order lifecycle transition is unsafe or not permitted."""


@dataclass(frozen=True)
class Intent:
    intent_id: str
    symbol: str
    account_mode: str
    state: State
    idempotency_key: str
    broker_order_id: str | None = None
    broker_position_id: str | None = None
    filled_volume: float | None = None
    stop_loss_confirmed: bool = False
    take_profit_confirmed: bool = False
    close_confirmed: bool = False
    broker_operation_id: str | None = None


class ExecutionJournal:
    """Durable SQLite intent journal; never stores credentials or signing keys."""

    def __init__(self, database_path: str | Path):
        self.database_path = str(database_path)
        with self._connect() as db:
            db.execute("""
                CREATE TABLE IF NOT EXISTS order_intents (
                    intent_id TEXT PRIMARY KEY,
                    symbol TEXT NOT NULL,
                    account_mode TEXT NOT NULL,
                    state TEXT NOT NULL,
                    idempotency_key TEXT NOT NULL UNIQUE,
                    broker_order_id TEXT,
                    created_at_ms INTEGER NOT NULL,
                    updated_at_ms INTEGER NOT NULL,
                    metadata_json TEXT NOT NULL DEFAULT '{}',
                    broker_position_id TEXT,
                    filled_volume REAL,
                    stop_loss_confirmed INTEGER NOT NULL DEFAULT 0,
                    take_profit_confirmed INTEGER NOT NULL DEFAULT 0,
                    close_confirmed INTEGER NOT NULL DEFAULT 0,
                    broker_operation_id TEXT
                )
            """)
            # Forward-only migration for databases created by earlier versions.
            columns = {row[1] for row in db.execute("PRAGMA table_info(order_intents)")}
            migrations = {
                "broker_position_id": "TEXT",
                "filled_volume": "REAL",
                "stop_loss_confirmed": "INTEGER NOT NULL DEFAULT 0",
                "take_profit_confirmed": "INTEGER NOT NULL DEFAULT 0",
                "close_confirmed": "INTEGER NOT NULL DEFAULT 0",
                "broker_operation_id": "TEXT",
            }
            for name, sql_type in migrations.items():
                if name not in columns:
                    db.execute(f"ALTER TABLE order_intents ADD COLUMN {name} {sql_type}")

    def _connect(self):
        db = sqlite3.connect(self.database_path, timeout=10, isolation_level=None)
        db.execute("PRAGMA journal_mode=WAL")
        db.execute("PRAGMA synchronous=FULL")
        db.execute("PRAGMA busy_timeout=10000")
        return db

    def create_intent(self, intent_id: str, symbol: str, account_mode: str,
                      idempotency_key: str, metadata: dict[str, Any] | None = None) -> bool:
        if not all(isinstance(v, str) and v.strip() for v in
                   (intent_id, symbol, account_mode, idempotency_key)):
            raise ValueError("Intent identifiers, symbol, mode and idempotency key are required.")
        if symbol != "EURUSD" or account_mode != "DEMO":
            raise UnsafeTransition("Only EURUSD DEMO intents are permitted.")
        if not re.fullmatch(r"[A-Za-z0-9._~-]{5,128}", idempotency_key):
            raise ValueError("Idempotency key must be 5–128 allowed ASCII characters.")
        if metadata is not None and not isinstance(metadata, dict):
            raise ValueError("Intent metadata must be an object.")
        now = time.time_ns() // 1_000_000
        db = self._connect()
        try:
            db.execute("BEGIN IMMEDIATE")
            db.execute(
                """INSERT INTO order_intents
                (intent_id, symbol, account_mode, state, idempotency_key,
                 created_at_ms, updated_at_ms, metadata_json)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                (intent_id, symbol, account_mode, State.DISABLED.value,
                 idempotency_key, now, now, json.dumps(metadata or {}, sort_keys=True)),
            )
            db.execute("COMMIT")
            return True
        except sqlite3.IntegrityError:
            db.execute("ROLLBACK")
            return False
        except Exception:
            if db.in_transaction:
                db.execute("ROLLBACK")
            raise
        finally:
            db.close()

    def get(self, intent_id: str) -> Intent | None:
        with self._connect() as db:
            row = db.execute(
                """SELECT intent_id, symbol, account_mode, state, idempotency_key,
                          broker_order_id, broker_position_id, filled_volume,
                          stop_loss_confirmed, take_profit_confirmed, close_confirmed,
                          broker_operation_id
                   FROM order_intents WHERE intent_id = ?""",
                (intent_id,),
            ).fetchone()
        if row is None:
            return None
        return Intent(
            row[0], row[1], row[2], State(row[3]), row[4], row[5], row[6], row[7],
            bool(row[8]), bool(row[9]), bool(row[10]), row[11],
        )

    def record_ack(self, intent_id: str, operation_id: str,
                   client_request_id: str) -> Intent:
        """Persist Exness ACK correlation without treating acceptance as a fill."""
        if not isinstance(operation_id, str) or not re.fullmatch(r"[1-9][0-9]{0,19}", operation_id):
            raise ValueError("Broker operation ID must be a positive decimal identifier.")
        if not isinstance(client_request_id, str) or not re.fullmatch(
            r"[A-Za-z0-9._~-]{5,128}", client_request_id
        ):
            raise ValueError("Broker client request ID is invalid.")
        db = self._connect()
        try:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute(
                "SELECT state, idempotency_key, broker_operation_id FROM order_intents WHERE intent_id = ?",
                (intent_id,),
            ).fetchone()
            if row is None:
                raise KeyError("Unknown order intent.")
            if State(row[0]) != State.ORDER_PENDING:
                raise UnsafeTransition("An ACK can only be recorded for an ORDER_PENDING intent.")
            if row[1] != client_request_id:
                raise UnsafeTransition("Broker ACK idempotency key does not match the journal intent.")
            if row[2] is not None and row[2] != operation_id:
                raise UnsafeTransition("A different broker operation is already recorded for this intent.")
            db.execute(
                "UPDATE order_intents SET broker_operation_id = ?, updated_at_ms = ? WHERE intent_id = ?",
                (operation_id, time.time_ns() // 1_000_000, intent_id),
            )
            db.execute("COMMIT")
        except Exception:
            if db.in_transaction:
                db.execute("ROLLBACK")
            raise
        finally:
            db.close()
        updated = self.get(intent_id)
        assert updated is not None
        return updated

    def transition(self, intent_id: str, target: State, *,
                   gates: dict[str, bool] | None = None,
                   broker_order_id: str | None = None,
                   broker_confirmed: bool = False,
                   broker_position_id: str | None = None,
                   filled_volume: float | None = None,
                   stop_loss_confirmed: bool = False,
                   take_profit_confirmed: bool = False,
                   close_confirmed: bool = False,
                   reconciled: bool = False) -> Intent:
        # Serialize read/validate/write. A concurrent caller cannot act on stale state.
        db = self._connect()
        try:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute(
                """SELECT state, symbol, account_mode, broker_order_id,
                          broker_position_id, filled_volume, stop_loss_confirmed,
                          take_profit_confirmed, close_confirmed, broker_operation_id
                   FROM order_intents WHERE intent_id = ?""",
                (intent_id,),
            ).fetchone()
            if row is None:
                raise KeyError("Unknown order intent.")
            current_state = State(row[0])
            if target not in _TRANSITIONS[current_state]:
                raise UnsafeTransition(
                    f"Transition {current_state.value} -> {target.value} is not allowed."
                )

            if target == State.ORDER_PENDING:
                if current_state != State.PREFLIGHT or row[1] != "EURUSD" or row[2] != "DEMO":
                    raise UnsafeTransition("Only EURUSD DEMO orders may pass preflight.")
                if not isinstance(gates, dict) or any(
                    gates.get(key) is not True for key in _REQUIRED_PREFLIGHT_GATES
                ):
                    raise UnsafeTransition("Every independent preflight gate must explicitly pass.")

            if target == State.BROKER_CONFIRMED:
                if not row[9]:
                    raise UnsafeTransition("A broker operation ACK must be journaled before fill confirmation.")
                if (broker_confirmed is not True or not broker_order_id
                        or not broker_position_id or isinstance(filled_volume, bool)
                        or not isinstance(filled_volume, (int, float))
                        or filled_volume <= 0):
                    raise UnsafeTransition(
                        "A confirmed fill, broker order ID, position ID and positive filled volume are mandatory."
                    )

            if target == State.POSITION_MONITORING:
                has_fill = (row[4] and isinstance(row[5], (int, float)) and row[5] > 0)
                sl_ok = bool(row[6]) or stop_loss_confirmed is True
                tp_ok = bool(row[7]) or take_profit_confirmed is True
                if not has_fill or not sl_ok or not tp_ok:
                    raise UnsafeTransition(
                        "Position monitoring requires a confirmed fill and broker-confirmed stop-loss and take-profit."
                    )

            if target == State.CLOSED and close_confirmed is not True:
                raise UnsafeTransition("A position cannot be CLOSED before broker-confirmed closure.")

            if target == State.OBSERVING and current_state == State.RECONCILIATION_REQUIRED:
                if reconciled is not True:
                    raise UnsafeTransition("Broker reconciliation must complete before resuming.")

            now = time.time_ns() // 1_000_000
            changed = db.execute(
                """UPDATE order_intents SET
                       state = ?,
                       broker_order_id = COALESCE(?, broker_order_id),
                       broker_position_id = COALESCE(?, broker_position_id),
                       filled_volume = COALESCE(?, filled_volume),
                       stop_loss_confirmed = CASE WHEN ? THEN 1 ELSE stop_loss_confirmed END,
                       take_profit_confirmed = CASE WHEN ? THEN 1 ELSE take_profit_confirmed END,
                       close_confirmed = CASE WHEN ? THEN 1 ELSE close_confirmed END,
                       updated_at_ms = ?
                   WHERE intent_id = ? AND state = ?""",
                (target.value, broker_order_id, broker_position_id, filled_volume,
                 stop_loss_confirmed, take_profit_confirmed, close_confirmed,
                 now, intent_id, current_state.value),
            ).rowcount
            if changed != 1:
                raise UnsafeTransition("Intent state changed concurrently; reconcile before retrying.")
            db.execute("COMMIT")
        except Exception:
            if db.in_transaction:
                db.execute("ROLLBACK")
            raise
        finally:
            db.close()
        updated = self.get(intent_id)
        assert updated is not None
        return updated


def required_preflight_gates() -> tuple[str, ...]:
    """Return the exact independent gate names expected before any submission."""
    return _REQUIRED_PREFLIGHT_GATES
