"""SQLite-backed Cloudflare Durable Object journal for EURUSD DEMO.
This persists idempotent intent records and append-only lifecycle events only.
It never signs Exness requests or places, modifies, or closes orders.
"""
from __future__ import annotations
import json
import re
import time
from workers import DurableObject

_IDENTIFIER = re.compile(r"^[A-Za-z0-9._~-]{5,128}$")
_EVENT_TYPES = {
    "ORDER_INTENT", "PREFLIGHT_RESULT", "BROKER_ACK", "BROKER_FILL",
    "PROTECTION_CONFIRMED", "POSITION_SNAPSHOT", "CLOSE_CONFIRMED",
    "RECONCILIATION", "SAFE_PAUSE",
}
_FORBIDDEN_KEYS = {
    "api_key", "private_key", "secret", "password", "authorization",
    "bearer_token", "access_token", "signature", "credential",
}

def _safe_payload(value: object) -> str:
    if not isinstance(value, dict):
        raise ValueError("Journal payload must be an object.")
    def inspect(item):
        if isinstance(item, dict):
            for key, child in item.items():
                if not isinstance(key, str) or key.lower() in _FORBIDDEN_KEYS:
                    raise ValueError("Credential-like journal fields are forbidden.")
                inspect(child)
        elif isinstance(item, list):
            for child in item:
                inspect(child)
    inspect(value)
    encoded = json.dumps(value, separators=(",", ":"), sort_keys=True)
    if len(encoded.encode("utf-8")) > 4096:
        raise ValueError("Journal payload is too large.")
    return encoded

class IsaacExecutionJournal(DurableObject):
    """Single serialized EURUSD DEMO journal backed by private SQLite."""
    def __init__(self, ctx, env):
        super().__init__(ctx, env)
        self.sql = ctx.storage.sql
        self.sql.exec("""
            CREATE TABLE IF NOT EXISTS execution_intents (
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
        self.sql.exec("""
            CREATE TABLE IF NOT EXISTS execution_events (
                sequence INTEGER PRIMARY KEY AUTOINCREMENT,
                event_id TEXT NOT NULL UNIQUE,
                intent_id TEXT NOT NULL,
                event_type TEXT NOT NULL,
                payload_json TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL,
                FOREIGN KEY(intent_id) REFERENCES execution_intents(intent_id)
            )
        """)
        self.sql.exec("""
            CREATE INDEX IF NOT EXISTS execution_events_intent_sequence
            ON execution_events(intent_id, sequence)
        """)

    async def health(self):
        row = self.sql.exec("SELECT 1 AS ready").one()
        return {"ready": row.ready == 1, "storage": "SQLITE", "mode": "DEMO_ONLY"}

    async def create_intent(self, intent_id: str, symbol: str, account_mode: str,
                            idempotency_key: str, metadata: dict | None = None):
        if not isinstance(intent_id, str) or not _IDENTIFIER.fullmatch(intent_id):
            raise ValueError("Intent ID is invalid.")
        if symbol != "EURUSD" or account_mode != "DEMO":
            raise ValueError("Only EURUSD DEMO intents are permitted.")
        if not isinstance(idempotency_key, str) or not _IDENTIFIER.fullmatch(idempotency_key):
            raise ValueError("Idempotency key is invalid.")
        metadata_json = _safe_payload(metadata or {})
        now = time.time_ns() // 1_000_000
        cursor = self.sql.exec(
            """INSERT OR IGNORE INTO execution_intents
               (intent_id, symbol, account_mode, state, idempotency_key,
                metadata_json, created_at_ms, updated_at_ms)
               VALUES (?, 'EURUSD', 'DEMO', 'DISABLED', ?, ?, ?, ?)""",
            intent_id, idempotency_key, metadata_json, now, now,
        )
        row = self.sql.exec(
            """SELECT intent_id, account_mode, state FROM execution_intents
               WHERE idempotency_key = ?""", idempotency_key,
        ).one()
        return {"created": cursor.rowsWritten == 1, "intent_id": row.intent_id,
                "state": row.state, "account_mode": row.account_mode}

    async def append_event(self, event_id: str, intent_id: str,
                           event_type: str, payload: dict):
        if not isinstance(event_id, str) or not _IDENTIFIER.fullmatch(event_id):
            raise ValueError("Event ID is invalid.")
        if not isinstance(intent_id, str) or not _IDENTIFIER.fullmatch(intent_id):
            raise ValueError("Intent ID is invalid.")
        if event_type not in _EVENT_TYPES:
            raise ValueError("Event type is not permitted.")
        payload_json = _safe_payload(payload)
        existing = self.sql.exec(
            "SELECT intent_id FROM execution_intents WHERE intent_id = ?", intent_id
        ).toArray()
        if not existing:
            raise KeyError("Unknown execution intent.")
        now = time.time_ns() // 1_000_000
        cursor = self.sql.exec(
            """INSERT OR IGNORE INTO execution_events
               (event_id, intent_id, event_type, payload_json, created_at_ms)
               VALUES (?, ?, ?, ?, ?)""",
            event_id, intent_id, event_type, payload_json, now,
        )
        return {"recorded": cursor.rowsWritten == 1, "event_id": event_id}

    async def get_intent(self, intent_id: str):
        rows = self.sql.exec(
            """SELECT intent_id, symbol, account_mode, state, idempotency_key,
                      metadata_json, created_at_ms, updated_at_ms
               FROM execution_intents WHERE intent_id = ?""", intent_id,
        ).toArray()
        if not rows:
            return None
        row = rows[0]
        events = self.sql.exec(
            """SELECT event_id, event_type, payload_json, created_at_ms
               FROM execution_events WHERE intent_id = ? ORDER BY sequence ASC""",
            intent_id,
        ).toArray()
        return {
            "intent_id": row.intent_id, "symbol": row.symbol,
            "account_mode": row.account_mode, "state": row.state,
            "idempotency_key": row.idempotency_key,
            "metadata": json.loads(row.metadata_json),
            "created_at_ms": row.created_at_ms, "updated_at_ms": row.updated_at_ms,
            "events": [{"event_id": e.event_id, "event_type": e.event_type,
                        "payload": json.loads(e.payload_json),
                        "created_at_ms": e.created_at_ms} for e in events],
        }
