"""Fail-closed order lifecycle primitives for ISAAC-AI.

This module is a local reference implementation and test seam only. It has no
Exness HTTP client, no signing code, and cannot place or modify an order.
Production submission must be implemented by a separately reviewed,
server-side Exness adapter after account eligibility and credential custody
are verified.
"""
from __future__ import annotations

import json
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
    "demo_account_verified",
    "account_permission_verified",
    "symbol_verified",
    "market_data_fresh",
    "strategy_signal_valid",
    "news_and_session_clear",
    "spread_within_limit",
    "price_within_slippage",
    "risk_limits_passed",
    "volume_matches_broker_step",
    "margin_sufficient",
    "stop_loss_valid",
    "take_profit_valid",
    "no_conflicting_open_position",
    "broker_state_reconciled",
)


class UnsafeTransition(ValueError):
    """Raised when an order lifecycle transition is not safe or permitted."""


@dataclass(frozen=True)
class Intent:
    intent_id: str
    symbol: str
    account_mode: str
    state: State
    idempotency_key: str
    broker_order_id: str | None = None


class ExecutionJournal:
    """Durable intent journal. Never stores API keys or private signing keys."""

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
                    metadata_json TEXT NOT NULL DEFAULT '{}'
                )
            """)

    def _connect(self):
        db = sqlite3.connect(self.database_path, timeout=10)
        db.execute("PRAGMA journal_mode=WAL")
        db.execute("PRAGMA synchronous=FULL")
        return db

    def create_intent(self, intent_id: str, symbol: str, account_mode: str,
                      idempotency_key: str, metadata: dict[str, Any] | None = None) -> bool:
        if not all(isinstance(v, str) and v.strip() for v in
                   (intent_id, symbol, account_mode, idempotency_key)):
            raise ValueError("Intent identifiers, symbol, mode and idempotency key are required.")
        if symbol != "EURUSD" or account_mode != "DEMO":
            raise UnsafeTransition("Only EURUSD DEMO intents are permitted.")
        now = time.time_ns() // 1_000_000
        try:
            with self._connect() as db:
                db.execute(
                    """INSERT INTO order_intents
                    (intent_id, symbol, account_mode, state, idempotency_key,
                     created_at_ms, updated_at_ms, metadata_json)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                    (intent_id, symbol, account_mode, State.DISABLED.value,
                     idempotency_key, now, now, json.dumps(metadata or {}, sort_keys=True)),
                )
            return True
        except sqlite3.IntegrityError:
            return False

    def get(self, intent_id: str) -> Intent | None:
        with self._connect() as db:
            row = db.execute(
                """SELECT intent_id, symbol, account_mode, state,
                          idempotency_key, broker_order_id
                   FROM order_intents WHERE intent_id = ?""",
                (intent_id,),
            ).fetchone()
        if row is None:
            return None
        return Intent(row[0], row[1], row[2], State(row[3]), row[4], row[5])

    def transition(self, intent_id: str, target: State, *,
                   gates: dict[str, bool] | None = None,
                   broker_order_id: str | None = None,
                   broker_confirmed: bool = False,
                   reconciled: bool = False) -> Intent:
        current = self.get(intent_id)
        if current is None:
            raise KeyError("Unknown order intent.")
        if target not in _TRANSITIONS[current.state]:
            raise UnsafeTransition(f"Transition {current.state.value} -> {target.value} is not allowed.")

        if target == State.ORDER_PENDING:
            if current.state != State.PREFLIGHT:
                raise UnsafeTransition("Orders may only be submitted after preflight.")
            if current.symbol != "EURUSD" or current.account_mode != "DEMO":
                raise UnsafeTransition("Only EURUSD DEMO execution is permitted.")
            if not isinstance(gates, dict) or any(gates.get(k) is not True
                                                   for k in _REQUIRED_PREFLIGHT_GATES):
                raise UnsafeTransition("Every independent preflight gate must explicitly pass.")

        if target == State.BROKER_CONFIRMED:
            if not broker_confirmed or not broker_order_id:
                raise UnsafeTransition("Broker confirmation and broker order ID are mandatory.")

        if target == State.OBSERVING and current.state == State.RECONCILIATION_REQUIRED:
            if not reconciled:
                raise UnsafeTransition("Broker reconciliation must complete before resuming.")

        now = time.time_ns() // 1_000_000
        with self._connect() as db:
            db.execute(
                """UPDATE order_intents
                   SET state = ?, broker_order_id = COALESCE(?, broker_order_id),
                       updated_at_ms = ?
                   WHERE intent_id = ?""",
                (target.value, broker_order_id, now, intent_id),
            )
        updated = self.get(intent_id)
        assert updated is not None
        return updated


def required_preflight_gates() -> tuple[str, ...]:
    """Return the exact independent gate names expected before any submission."""
    return _REQUIRED_PREFLIGHT_GATES
