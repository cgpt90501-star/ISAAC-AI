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
_POSITIVE_DECIMAL = re.compile(r"^[+]?(?:[0-9]+(?:\.[0-9]+)?|\.[0-9]+)$")
_CLOSE_GATES = ("demo_account_verified", "account_permission_verified", "symbol_verified",
                "market_data_fresh", "price_within_slippage", "broker_state_reconciled",
                "position_verified")
_EVENT_TYPES = {
    "ORDER_INTENT", "PREFLIGHT_RESULT", "BROKER_ACK", "BROKER_FILL",
    "PROTECTION_CONFIRMED", "POSITION_SNAPSHOT", "CLOSE_CONFIRMED",
    "RECONCILIATION", "SAFE_PAUSE",
}
_FORBIDDEN_KEY_FRAGMENTS = (
    "apikey", "privatekey", "secret", "password", "authorization",
    "bearertoken", "accesstoken", "signature", "credential",
)


def _is_credential_key(key: object) -> bool:
    """Reject credential names across snake_case, camelCase and punctuation variants."""
    if not isinstance(key, str):
        return True
    normalized = re.sub(r"[^a-z0-9]", "", key.casefold())
    return any(fragment in normalized for fragment in _FORBIDDEN_KEY_FRAGMENTS)


def _safe_payload(value: object) -> str:
    if not isinstance(value, dict):
        raise ValueError("Journal payload must be an object.")
    def inspect(item):
        if isinstance(item, dict):
            for key, child in item.items():
                if _is_credential_key(key):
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
        rows = self.sql.exec(
            """SELECT intent_id, symbol, account_mode, state, idempotency_key,
                      metadata_json FROM execution_intents
               WHERE idempotency_key = ? OR intent_id = ?""",
            idempotency_key, intent_id,
        ).toArray()
        if len(rows) != 1:
            raise ValueError("Intent identity or idempotency key conflicts with an existing intent.")
        row = rows[0]
        if (row.intent_id != intent_id or row.symbol != symbol
                or row.account_mode != account_mode
                or row.idempotency_key != idempotency_key
                or row.metadata_json != metadata_json):
            raise ValueError("Idempotency key was already used for a different intent.")
        return {"created": cursor.rowsWritten == 1, "intent_id": row.intent_id,
                "state": row.state, "account_mode": row.account_mode}

    async def transition_intent(self, intent_id: str, target_state: str,
                                evidence: dict | None = None):
        """Advance an intent only when its durable broker and safety evidence exists."""
        if not isinstance(intent_id, str) or not _IDENTIFIER.fullmatch(intent_id):
            raise ValueError("Intent ID is invalid.")
        allowed = {
            "DISABLED": {"OBSERVING", "SAFE_PAUSE"},
            "OBSERVING": {"SETUP_CANDIDATE", "DISABLED", "SAFE_PAUSE", "RECONCILIATION_REQUIRED"},
            "SETUP_CANDIDATE": {"PREFLIGHT", "OBSERVING", "SAFE_PAUSE"},
            "PREFLIGHT": {"ORDER_PENDING", "OBSERVING", "SAFE_PAUSE"},
            "ORDER_PENDING": {"BROKER_CONFIRMED", "RECONCILIATION_REQUIRED", "SAFE_PAUSE"},
            "BROKER_CONFIRMED": {"POSITION_MONITORING", "RECONCILIATION_REQUIRED", "SAFE_PAUSE"},
            "POSITION_MONITORING": {"CLOSED", "RECONCILIATION_REQUIRED", "SAFE_PAUSE"},
            "RECONCILIATION_REQUIRED": {"SAFE_PAUSE", "DISABLED"},
            "SAFE_PAUSE": {"DISABLED", "RECONCILIATION_REQUIRED"},
            "CLOSED": {"OBSERVING", "DISABLED"},
        }
        if target_state not in {state for targets in allowed.values() for state in targets}:
            raise ValueError("Target lifecycle state is not permitted.")
        evidence_json = _safe_payload(evidence or {})
        proof = json.loads(evidence_json)
        rows = self.sql.exec(
            "SELECT state, idempotency_key FROM execution_intents WHERE intent_id = ?", intent_id
        ).toArray()
        if not rows:
            raise KeyError("Unknown execution intent.")
        current = rows[0].state
        if target_state not in allowed.get(current, set()):
            raise ValueError("Execution lifecycle transition is not permitted.")

        events = self.sql.exec(
            "SELECT event_type, payload_json FROM execution_events WHERE intent_id = ?",
            intent_id,
        ).toArray()
        recorded = {}
        for event in events:
            recorded.setdefault(event.event_type, []).append(json.loads(event.payload_json))

        if target_state == "ORDER_PENDING":
            gates = proof.get("gates")
            required = (
                "demo_account_verified", "account_permission_verified", "symbol_verified",
                "market_data_fresh", "strategy_signal_valid", "news_and_session_clear",
                "spread_within_limit", "price_within_slippage", "risk_limits_passed", "no_martingale",
                "volume_matches_broker_step", "margin_sufficient", "stop_loss_valid",
                "take_profit_valid", "no_conflicting_open_position", "broker_state_reconciled",
            )
            if (not isinstance(gates, dict)
                    or any(gates.get(name) is not True for name in required)
                    or not any(item.get("action") == "open" and item.get("passed") is True
                                   for item in recorded.get("PREFLIGHT_RESULT", []))):
                raise ValueError("Every preflight gate and a durable passing result are required.")
        if target_state == "BROKER_CONFIRMED":
            position_id = proof.get("position_id")
            volume = proof.get("filled_volume")
            operation_id = proof.get("operation_id")
            client_request_id = proof.get("client_request_id")
            expected_request_id = rows[0].idempotency_key
            acknowledgements = recorded.get("BROKER_ACK", [])
            matching_ack = any(
                item.get("action") == "open"
                and item.get("operation_id") == operation_id
                and item.get("client_request_id") == expected_request_id
                for item in acknowledgements
            )
            fills = recorded.get("BROKER_FILL", [])
            matching_fill = any(
                item.get("position_id") == position_id
                and item.get("filled_volume") == volume
                and item.get("operation_id") == operation_id
                and item.get("client_request_id") == expected_request_id
                and item.get("confirmed") is True
                for item in fills
            )
            if (not matching_ack or not matching_fill
                    or proof.get("fill_confirmed") is not True
                    or client_request_id != expected_request_id
                    or not isinstance(operation_id, str) or not _IDENTIFIER.fullmatch(operation_id)
                    or not isinstance(position_id, str) or not _IDENTIFIER.fullmatch(position_id)
                    or not isinstance(volume, str) or not _POSITIVE_DECIMAL.fullmatch(volume)):
                raise ValueError("A matching broker ACK and independently confirmed fill are required.")
        if target_state == "POSITION_MONITORING":
            fills = recorded.get("BROKER_FILL", [])
            fill_position_ids = {
                item.get("position_id") for item in fills
                if item.get("confirmed") is True
                and isinstance(item.get("position_id"), str)
                and _IDENTIFIER.fullmatch(item.get("position_id"))
            }
            protections = recorded.get("PROTECTION_CONFIRMED", [])
            matching_protection = any(
                item.get("position_id") in fill_position_ids
                and item.get("stop_loss") is True
                and item.get("take_profit") is True
                and isinstance(item.get("stop_loss_order_id"), str)
                and _IDENTIFIER.fullmatch(item.get("stop_loss_order_id"))
                and isinstance(item.get("take_profit_order_id"), str)
                and _IDENTIFIER.fullmatch(item.get("take_profit_order_id"))
                and isinstance(item.get("stop_loss_price"), str)
                and _POSITIVE_DECIMAL.fullmatch(item.get("stop_loss_price"))
                and isinstance(item.get("take_profit_price"), str)
                and _POSITIVE_DECIMAL.fullmatch(item.get("take_profit_price"))
                for item in protections
            )
            if not matching_protection:
                raise ValueError(
                    "Broker-confirmed SL and TP must match the filled position and include order IDs and prices."
                )
        if target_state == "CLOSED":
            close_preflight = any(
                item.get("action") == "close" and item.get("passed") is True
                and isinstance(item.get("gates"), dict)
                and all(item["gates"].get(name) is True for name in _CLOSE_GATES)
                for item in recorded.get("PREFLIGHT_RESULT", [])
            )
            fills = recorded.get("BROKER_FILL", [])
            fill_position_ids = {
                item.get("position_id") for item in fills
                if item.get("confirmed") is True
            }
            closes = recorded.get("CLOSE_CONFIRMED", [])
            close_acks = recorded.get("BROKER_ACK", [])
            confirmed_close = close_preflight and any(
                item.get("closed") is True
                and item.get("position_id") in fill_position_ids
                and isinstance(item.get("close_operation_id"), str)
                and _IDENTIFIER.fullmatch(item.get("close_operation_id"))
                and isinstance(item.get("client_request_id"), str)
                and _IDENTIFIER.fullmatch(item.get("client_request_id"))
                and any(
                    ack.get("action") == "close"
                    and ack.get("operation_id") == item.get("close_operation_id")
                    and ack.get("client_request_id") == item.get("client_request_id")
                    for ack in close_acks
                )
                for item in closes
            )
            if not confirmed_close:
                raise ValueError(
                    "A close ACK and matching broker-confirmed close event for the filled position are required."
                )

        now = time.time_ns() // 1_000_000
        cursor = self.sql.exec(
            """UPDATE execution_intents SET state = ?, updated_at_ms = ?
               WHERE intent_id = ? AND state = ?""",
            target_state, now, intent_id, current,
        )
        if cursor.rowsWritten != 1:
            raise ValueError("Intent state changed concurrently; reload before retrying.")
        return {"intent_id": intent_id, "previous_state": current,
                "state": target_state, "updated": True}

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
        prior = self.sql.exec(
            """SELECT intent_id, event_type, payload_json FROM execution_events
               WHERE event_id = ?""", event_id,
        ).toArray()
        if prior:
            item = prior[0]
            if (item.intent_id != intent_id or item.event_type != event_type
                    or item.payload_json != payload_json):
                raise ValueError("Event ID was already used for different event data.")
            return {"recorded": False, "event_id": event_id}
        cursor = self.sql.exec(
            """INSERT OR IGNORE INTO execution_events
               (event_id, intent_id, event_type, payload_json, created_at_ms)
               VALUES (?, ?, ?, ?, ?)""",
            event_id, intent_id, event_type, payload_json, now,
        )
        if cursor.rowsWritten != 1:
            raise ValueError("Event could not be recorded; retry after journal reconciliation.")
        return {"recorded": True, "event_id": event_id}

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
