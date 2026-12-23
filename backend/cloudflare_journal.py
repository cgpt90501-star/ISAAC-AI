"""SQLite-backed Cloudflare Durable Object journal for EURUSD DEMO.
This persists idempotent intent records and append-only lifecycle events only.
It never signs Exness requests or places, modifies, or closes orders.
"""
from __future__ import annotations
import hashlib
import json
import re
import time
import uuid
from workers import DurableObject

_IDENTIFIER = re.compile(r"^[A-Za-z0-9._~-]{5,128}$")
_POSITIVE_DECIMAL = re.compile(r"^[+]?(?:[0-9]+(?:\.[0-9]+)?|\.[0-9]+)$")
_CLOSE_GATES = ("demo_account_verified", "account_permission_verified", "symbol_verified",
                "market_data_fresh", "price_within_slippage", "broker_state_reconciled",
                "position_verified")
_PARTIAL_CLOSE_GATES = (
    *_CLOSE_GATES, "partial_target_reached", "partial_volume_valid",
    "runner_protection_verified",
)
_EVENT_TYPES = {
    "ORDER_INTENT", "PREFLIGHT_RESULT", "BROKER_ACK", "BROKER_FILL",
    "PROTECTION_CONFIRMED", "POSITION_SNAPSHOT", "CLOSE_CONFIRMED", "PARTIAL_CLOSE_CONFIRMED",
    "RECONCILIATION", "SAFE_PAUSE",
}
_FORBIDDEN_KEY_FRAGMENTS = (
    "apikey", "privatekey", "secret", "password", "authorization",
    "bearertoken", "accesstoken", "signature", "credential",
)

def _demo_execution_authorized(env) -> bool:
    """Reject DEMO execution on the dedicated read-only diagnostics Worker."""
    def value(name):
        result = getattr(env, name, None)
        if result is None and isinstance(env, dict):
            result = env.get(name)
        return result
    if str(value("ISAAC_DEMO_EXECUTION_ENABLED")) != "true":
        return False
    worker_name = str(value("ISAAC_WORKER_NAME") or "").strip().lower()
    worker_mode = str(value("ISAAC_WORKER_MODE") or "").strip().upper()
    return worker_name == "isaac-ai-trusted-backend" and worker_mode == "TRUSTED_DEMO_EXECUTION"



def _is_credential_key(key: object) -> bool:
    """Reject credential names across snake_case, camelCase and punctuation variants."""
    if not isinstance(key, str):
        return True
    normalized = re.sub(r"[^a-z0-9]", "", key.casefold())
    return any(fragment in normalized for fragment in _FORBIDDEN_KEY_FRAGMENTS)


def _verified_monitor_protection(snapshot: dict, position_id: str, plan: dict,
                                 checked_at_ms: int, now_ms: int):
    """Return fresh broker-confirmed SL/TP evidence, or None on any uncertainty."""
    if not isinstance(plan, dict):
        return None
    stop_loss = plan.get("stop_loss")
    take_profit = plan.get("take_profit_2")
    if stop_loss is None or take_profit is None:
        return None
    try:
        from backend.broker_reconciliation import extract_position_protection
        return extract_position_protection(
            {"source": "EXNESS_SIGNED_READ_ONLY", "snapshot": snapshot},
            position_id,
            expected_instrument="EURUSD",
            expected_stop_loss=stop_loss,
            expected_take_profit=take_profit,
            checked_at_ms=checked_at_ms,
            now_ms=now_ms,
        )
    except Exception:
        return None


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
        self._isaac_env = env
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


        self.sql.exec("""
            CREATE TABLE IF NOT EXISTS risk_account_state (
                singleton INTEGER PRIMARY KEY CHECK(singleton = 1),
                day_key TEXT NOT NULL, week_key TEXT NOT NULL,
                day_start_equity TEXT NOT NULL, week_start_equity TEXT NOT NULL,
                peak_equity TEXT NOT NULL, balance TEXT NOT NULL, equity TEXT NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
        """)
        self.sql.exec("""
            CREATE TABLE IF NOT EXISTS risk_account_snapshots (
                snapshot_id TEXT PRIMARY KEY, timestamp_ms INTEGER NOT NULL,
                balance TEXT NOT NULL, equity TEXT NOT NULL
            )
        """)
        self.sql.exec("""
            CREATE TABLE IF NOT EXISTS risk_trade_ledger (
                trade_id TEXT PRIMARY KEY, opened_at_ms INTEGER NOT NULL,
                opened_day_key TEXT NOT NULL,
                status TEXT NOT NULL CHECK(status IN ('OPEN', 'CLOSED')),
                closed_at_ms INTEGER, net_profit TEXT,
                opened_volume TEXT
            )
        """)
        # Upgrade existing Durable Object databases without dropping trade history.
        try:
            self.sql.exec("ALTER TABLE risk_trade_ledger ADD COLUMN opened_volume TEXT")
        except Exception:
            # The column already exists on newly initialized or previously upgraded databases.
            pass
        self.sql.exec("""
            CREATE TABLE IF NOT EXISTS position_monitor_tasks (
                intent_id TEXT PRIMARY KEY,
                position_id TEXT NOT NULL,
                state TEXT NOT NULL CHECK(state IN ('ACTIVE', 'RECONCILIATION_REQUIRED', 'STOPPED')),
                next_check_ms INTEGER NOT NULL,
                last_check_ms INTEGER,
                last_error TEXT
            )
        """)
        self.sql.exec("""
            CREATE TABLE IF NOT EXISTS execution_reservations (
                intent_id TEXT PRIMARY KEY,
                state TEXT NOT NULL CHECK(state IN ('RESERVED', 'RECONCILIATION_REQUIRED')),
                broker_open_positions INTEGER NOT NULL CHECK(broker_open_positions >= 0),
                reservation_nonce TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL
            )
        """)
    async def reserve_open_slot(self, intent_id: str, broker_open_positions: int,
                                max_positions: int = 2):
        """Atomically reserve one of the two permitted EURUSD open-position slots."""
        if not isinstance(intent_id, str) or not _IDENTIFIER.fullmatch(intent_id):
            raise ValueError("Execution reservation intent ID is invalid.")
        if (not isinstance(broker_open_positions, int) or isinstance(broker_open_positions, bool)
                or broker_open_positions < 0 or not isinstance(max_positions, int)
                or isinstance(max_positions, bool) or max_positions != 2):
            raise ValueError("Only the fixed two-position EURUSD capacity is supported.")
        now = time.time_ns() // 1_000_000
        nonce = uuid.uuid4().hex
        self.sql.exec(
            """INSERT INTO execution_reservations
               (intent_id, state, broker_open_positions, reservation_nonce, created_at_ms)
               SELECT ?, 'RESERVED', ?, ?, ?
               WHERE MAX(?, (SELECT COUNT(*) FROM risk_trade_ledger WHERE status = 'OPEN'))
                     + (SELECT COUNT(*) FROM execution_reservations
                        WHERE state IN ('RESERVED', 'RECONCILIATION_REQUIRED')) < ?
               ON CONFLICT(intent_id) DO NOTHING""",
            intent_id, broker_open_positions, nonce, now, broker_open_positions, max_positions,
        )
        rows = self.sql.exec(
            "SELECT state, reservation_nonce FROM execution_reservations WHERE intent_id = ?", intent_id,
        ).toArray()
        if not rows or rows[0].state != "RESERVED" or rows[0].reservation_nonce != nonce:
            return {"reserved": False, "reason": "open_position_capacity_or_duplicate_reservation"}
        return {"reserved": True, "intent_id": intent_id, "reserved_at_ms": now,
                "broker_open_positions": broker_open_positions, "max_positions": max_positions}

    async def release_open_slot(self, intent_id: str):
        """Release a reservation after a known pre-submit failure or confirmed fill."""
        if not isinstance(intent_id, str) or not _IDENTIFIER.fullmatch(intent_id):
            raise ValueError("Execution reservation intent ID is invalid.")
        result = self.sql.exec(
            "DELETE FROM execution_reservations WHERE intent_id = ? AND state = 'RESERVED'",
            intent_id,
        )
        return {"released": result.rowsWritten == 1, "intent_id": intent_id}

    async def mark_open_slot_uncertain(self, intent_id: str):
        """Keep an uncertain submitted order occupying capacity until reconciliation."""
        if not isinstance(intent_id, str) or not _IDENTIFIER.fullmatch(intent_id):
            raise ValueError("Execution reservation intent ID is invalid.")
        result = self.sql.exec(
            """UPDATE execution_reservations SET state = 'RECONCILIATION_REQUIRED'
               WHERE intent_id = ? AND state = 'RESERVED'""",
            intent_id,
        )
        return {"marked": result.rowsWritten == 1, "intent_id": intent_id}

    async def schedule_position_monitoring(self, intent_id: str, position_id: str,
                                           interval_ms: int = 5000):
        """Persist a position watch and ensure a Durable Object alarm survives restarts."""
        if not isinstance(intent_id, str) or not _IDENTIFIER.fullmatch(intent_id):
            raise ValueError("Monitor intent ID is invalid.")
        if not isinstance(position_id, str) or not re.fullmatch(r"[1-9][0-9]{0,19}", position_id):
            raise ValueError("Monitor position ID is invalid.")
        if (not isinstance(interval_ms, int) or isinstance(interval_ms, bool)
                or interval_ms < 5000 or interval_ms > 60000):
            raise ValueError("Monitor interval must be between 5 and 60 seconds.")
        rows = self.sql.exec(
            "SELECT position_id, state FROM position_monitor_tasks WHERE intent_id = ?",
            intent_id,
        ).toArray()
        if rows and rows[0].position_id != position_id:
            raise ValueError("An intent cannot be rebound to a different broker position.")
        now = time.time_ns() // 1_000_000
        due = now + interval_ms
        self.sql.exec(
            """INSERT INTO position_monitor_tasks
               (intent_id, position_id, state, next_check_ms, last_check_ms, last_error)
               VALUES (?, ?, 'ACTIVE', ?, NULL, NULL)
               ON CONFLICT(intent_id) DO UPDATE SET
                 state = 'ACTIVE', next_check_ms = excluded.next_check_ms,
                 last_error = NULL""",
            intent_id, position_id, due,
        )
        alarm = await self.ctx.storage.getAlarm()
        if alarm is None or due < alarm:
            self.ctx.storage.setAlarm(due)
        return {"scheduled": True, "intent_id": intent_id, "position_id": position_id,
                "next_check_ms": due, "persistent": True}

    async def monitor_health(self):
        rows = self.sql.exec(
            """SELECT
                   SUM(CASE WHEN state = 'ACTIVE' THEN 1 ELSE 0 END) AS active,
                   SUM(CASE WHEN (state = 'ACTIVE' AND last_error IS NOT NULL)
                            OR state = 'RECONCILIATION_REQUIRED' THEN 1 ELSE 0 END) AS issues,
                   SUM(CASE WHEN state = 'RECONCILIATION_REQUIRED' THEN 1 ELSE 0 END) AS reconciliation_required
               FROM position_monitor_tasks"""
        ).one()
        storage = getattr(getattr(self, "ctx", None), "storage", None)
        get_alarm = getattr(storage, "getAlarm", None)
        set_alarm = getattr(storage, "setAlarm", None)
        alarm_api_ready = callable(get_alarm) and callable(set_alarm)
        alarm = None
        if alarm_api_ready:
            try:
                alarm = await get_alarm()
            except Exception:
                alarm_api_ready = False
        active_positions = int(rows.active or 0)
        protection_or_reconciliation_issues = int(rows.issues or 0)
        reconciliation_required = int(rows.reconciliation_required or 0)
        scheduler_ready = (
            alarm_api_ready
            and (active_positions == 0 or alarm is not None)
            and protection_or_reconciliation_issues == 0
        )
        return {
            "scheduler_ready": scheduler_ready,
            "active_positions": active_positions,
            "protection_or_reconciliation_issues": protection_or_reconciliation_issues,
            "reconciliation_required_positions": reconciliation_required,
            "alarm_scheduled": alarm is not None,
            "alarm_api_ready": alarm_api_ready,
            "storage": "SQLITE_ALARM",
        }

    async def ensure_monitor_scheduler(self) -> dict:
        """Repair a missing alarm for active protected positions; never clear unresolved issues."""
        health = await self.monitor_health()
        if health.get("scheduler_ready") is True:
            return health
        if (
            health.get("active_positions", 0) <= 0
            or health.get("alarm_api_ready") is not True
            or health.get("alarm_scheduled") is True
        ):
            return health
        storage = getattr(getattr(self, "ctx", None), "storage", None)
        set_alarm = getattr(storage, "setAlarm", None)
        if not callable(set_alarm):
            return health
        try:
            set_alarm(time.time_ns() // 1_000_000 + 1_000)
        except Exception:
            return health
        return await self.monitor_health()

    async def alarm(self, alarm_info=None):
        """Reconcile every persisted watch against a fresh signed broker snapshot.

        This is intentionally read-only. Missing positions are escalated to
        RECONCILIATION_REQUIRED; they are never assumed closed without deal/P&L
        evidence. Watches survive Worker instance replacement because both the
        task and alarm timestamp are stored by the Durable Object.
        """
        now = time.time_ns() // 1_000_000
        try:
            from backend.automation_control import read_automation_state
            control_state = await read_automation_state(self)
            controller_running = control_state.get("state") == "RUNNING"
        except Exception:
            controller_running = False
        tasks = self.sql.exec(
            """SELECT intent_id, position_id FROM position_monitor_tasks
               WHERE state = 'ACTIVE' AND next_check_ms <= ? ORDER BY next_check_ms""",
            now,
        ).toArray()
        pending_rows = self.sql.exec(
            """SELECT COUNT(*) AS pending FROM position_monitor_tasks AS monitor
               JOIN execution_intents AS intent ON intent.intent_id = monitor.intent_id
               WHERE monitor.state = 'ACTIVE'
                 AND intent.state IN ('CLOSE_PENDING', 'PARTIAL_CLOSE_PENDING')"""
        ).one()
        deferred_pending = int(pending_rows.pending or 0) > 0
        try:
            from backend.automation_control import read_ai_state
            ai_state = await read_ai_state(self)
            ai_running = ai_state.get("state") == "RUNNING"
        except Exception:
            ai_running = False

        # A pending broker mutation is already being resolved by its transaction
        # waiter/coordinator. Defer its monitor alarm without issuing another
        # account, snapshot, or tick request while the mutation is unresolved.
        if tasks:
            active_tasks = []
            for task in tasks:
                pending_record = await self.get_intent(task.intent_id)
                pending_state = pending_record.get("state") if isinstance(pending_record, dict) else None
                if pending_state in {"CLOSE_PENDING", "PARTIAL_CLOSE_PENDING"}:
                    deferred_pending = True
                    self.sql.exec(
                        "UPDATE position_monitor_tasks SET next_check_ms = ?, last_check_ms = ? WHERE intent_id = ?",
                        now + 30_000, now, task.intent_id,
                    )
                elif pending_state != "POSITION_MONITORING":
                    task_state = "STOPPED" if pending_state == "CLOSED" else "RECONCILIATION_REQUIRED"
                    self.sql.exec(
                        "UPDATE position_monitor_tasks SET state = ?, last_check_ms = ?, last_error = ? WHERE intent_id = ?",
                        task_state, now,
                        None if task_state == "STOPPED" else "intent_not_in_position_monitoring_state",
                        task.intent_id,
                    )
                else:
                    active_tasks.append(task)
            tasks = active_tasks

        if not tasks and not controller_running and not ai_running:
            upcoming = self.sql.exec(
                "SELECT MIN(next_check_ms) AS next_ms FROM position_monitor_tasks WHERE state = 'ACTIVE'"
            ).one()
            if upcoming.next_ms is not None:
                self.ctx.storage.setAlarm(upcoming.next_ms)
            return
        if not tasks and deferred_pending:
            upcoming = self.sql.exec(
                "SELECT MIN(next_check_ms) AS next_ms FROM position_monitor_tasks WHERE state = 'ACTIVE'"
            ).one()
            if upcoming.next_ms is not None:
                self.ctx.storage.setAlarm(upcoming.next_ms)
            return
        if not tasks and (controller_running or ai_running):
            if controller_running:
                await self._run_automation_controller_tick(now)
            if ai_running:
                await self._run_ai_controller_tick(now)
            upcoming = self.sql.exec(
                "SELECT MIN(next_check_ms) AS next_ms FROM position_monitor_tasks WHERE state = 'ACTIVE'"
            ).one()
            next_alarm = upcoming.next_ms
            scan_due = now + 30_000
            if next_alarm is None or scan_due < next_alarm:
                next_alarm = scan_due
            self.ctx.storage.setAlarm(next_alarm)
            return
        try:
            names = ("ISAAC_DIAGNOSTIC_TOKEN", "ISAAC_BACKEND_BEARER_TOKEN", "EXN_API_KEY", "EXN_PRIVATE_KEY",
                     "EXN_ACCOUNT_ID", "EXN_DEMO_ACCOUNT_ID", "EXN_DISCOVERY_BASE_URL",
                     "ISAAC_DEMO_EXECUTION_ENABLED", "ISAAC_WORKER_NAME",
                      "ISAAC_WORKER_MODE", "GROQ_KEY")
            values = {}
            for name in names:
                value = getattr(self._isaac_env, name, None)
                if value is None and isinstance(self._isaac_env, dict):
                    value = self._isaac_env.get(name)
                if value is not None:
                    values[name] = str(value)
            from backend.config import BackendConfig
            from exness_api.async_read_only_client import AsyncExnessReadOnlyClient
            from exness_api.cloudflare_stream_client import CloudflareExnessStream
            from exness_api.stream_validation import validate_trading_state_snapshot
            config = BackendConfig.from_environment(values)
            client = AsyncExnessReadOnlyClient(config.exness)
            account = await client.read_account()
            snapshot = await client.read_trading_snapshot()
            snapshot_checked_at = time.time_ns() // 1_000_000
            validate_trading_state_snapshot({
                "event_type": "trading_state_snapshot", "payload": snapshot,
            })
            if (str(account.get("account_id", "")) != config.exness.account_id
                    or account.get("is_demo") is not True):
                raise ValueError("DEMO account identity could not be re-verified.")
            tick_stream = CloudflareExnessStream(client)
            try:
                await tick_stream.connect_ticks(("EURUSD",))
                quote = await tick_stream.receive_strategy_quote("EURUSD", timeout_seconds=5)
            finally:
                await tick_stream.close()
            quote_at = quote.get("timestamp_ms") if isinstance(quote, dict) else None
            if (not isinstance(quote, dict) or quote.get("source") != "EXNESS_SIGNED_TICKS"
                    or not isinstance(quote_at, int) or isinstance(quote_at, bool)
                    or quote_at <= 0 or quote_at > now or now - quote_at > 3000):
                raise ValueError("A fresh signed EURUSD quote is unavailable to the position monitor.")
            positions = snapshot.get("positions", [])
            execution_authorized = _demo_execution_authorized(values)
            for task in tasks:
                intent_record = await self.get_intent(task.intent_id)
                if not isinstance(intent_record, dict) or intent_record.get("state") != "POSITION_MONITORING":
                    task_state = "STOPPED" if isinstance(intent_record, dict) and intent_record.get("state") == "CLOSED" else "RECONCILIATION_REQUIRED"
                    self.sql.exec(
                        "UPDATE position_monitor_tasks SET state = ?, last_check_ms = ? WHERE intent_id = ?",
                        task_state, now, task.intent_id,
                    )
                    continue
                matches = [
                    item for item in positions if isinstance(item, dict)
                    and str(item.get("position_id")) == task.position_id
                    and item.get("instrument") == "EURUSD"
                    and item.get("state") == "open"
                ]
                if len(matches) == 0:
                    try:
                        from backend.broker_reconciliation import ExnessBrokerSnapshotVerifier
                        verifier = ExnessBrokerSnapshotVerifier(client)
                        opened_at_ms = await self.get_trade_opened_at(task.position_id)
                        closed = await verifier.verify_closed(
                            task.position_id, {"opened_at_ms": opened_at_ms},
                        )
                        account_state = snapshot.get("account_state", {})
                        balance = account_state.get("balance")
                        equity = account_state.get("equity")
                        digest = hashlib.sha256(
                            f"{now}|{balance}|{equity}".encode("utf-8")
                        ).hexdigest()[:16]
                        await self.record_account_snapshot(
                            f"monitor-close-{now}-{digest}", now, balance, equity,
                        )
                        await self.record_trade_outcome(
                            task.position_id, closed["closed_at_ms"],
                            closed["realized_profit"],
                        )
                        await self.append_event(
                            hashlib.sha256(
                                f"close-confirmed:{task.position_id}:{closed['closed_at_ms']}".encode("utf-8")
                            ).hexdigest()[:32], task.intent_id, "CLOSE_CONFIRMED",
                            {"source": "EXNESS_SIGNED_DEAL_HISTORY",
                             "position_id": task.position_id,
                             "position_absent": True,
                             "realized_profit": closed["realized_profit"],
                             "realized_profit_scope": "POSITION_LIFETIME_NET",
                             "closed_at_ms": closed["closed_at_ms"]},
                        )
                        await self.transition_intent(
                            task.intent_id, "CLOSED",
                            {"broker_confirmed": True,
                             "position_id": task.position_id,
                             "realized_profit": closed["realized_profit"],
                             "closed_at_ms": closed["closed_at_ms"]},
                        )
                        self.sql.exec(
                            """UPDATE position_monitor_tasks SET state = 'STOPPED',
                               last_check_ms = ?, last_error = NULL WHERE intent_id = ?""",
                            now, task.intent_id,
                        )
                    except Exception:
                        await self.transition_intent(
                            task.intent_id, "RECONCILIATION_REQUIRED",
                            {"reason": "position_absent_but_signed_deal_reconciliation_failed",
                             "position_id": task.position_id},
                        )
                        self.sql.exec(
                            """UPDATE position_monitor_tasks SET state = 'RECONCILIATION_REQUIRED',
                               last_check_ms = ?, last_error = ? WHERE intent_id = ?""",
                            now, "closed_position_deal_reconciliation_failed", task.intent_id,
                        )
                    continue
                if len(matches) != 1:
                    await self.transition_intent(
                        task.intent_id, "RECONCILIATION_REQUIRED",
                        {"reason": "position_ambiguous_in_signed_snapshot",
                         "position_id": task.position_id},
                    )
                    self.sql.exec(
                        """UPDATE position_monitor_tasks SET state = 'RECONCILIATION_REQUIRED',
                           last_check_ms = ?, last_error = ? WHERE intent_id = ?""",
                        now, "position_ambiguous", task.intent_id,
                    )
                    continue
                position = matches[0]
                metadata = intent_record.get("metadata", {}) if isinstance(intent_record, dict) else {}
                plan = metadata.get("plan", {}) if isinstance(metadata, dict) else {}
                protection = _verified_monitor_protection(
                    snapshot, task.position_id, plan,
                    checked_at_ms=snapshot_checked_at,
                    now_ms=time.time_ns() // 1_000_000,
                )
                if protection is None:
                    # Do not run target-management mutations while broker-side
                    # SL/TP cannot be freshly proved for this exact position.
                    self.sql.exec(
                        """UPDATE position_monitor_tasks SET last_check_ms = ?,
                           next_check_ms = ?, last_error = ? WHERE intent_id = ?""",
                        now, now + 5000, "broker_position_protection_unverified", task.intent_id,
                    )
                    continue
                direction = position.get("direction", position.get("side"))
                close_quote = quote.get("bid") if direction == "buy" else quote.get("ask") if direction == "sell" else None
                target_1 = plan.get("take_profit_1") if isinstance(plan, dict) else None
                target_2 = plan.get("take_profit_2") if isinstance(plan, dict) else None
                from decimal import Decimal, InvalidOperation
                try:
                    close_value = Decimal(str(close_quote))
                    first_target = Decimal(str(target_1))
                    final_target = Decimal(str(target_2))
                    target_1_reached = (
                        close_value >= first_target if direction == "buy"
                        else close_value <= first_target if direction == "sell" else False
                    )
                    target_2_reached = (
                        close_value >= final_target if direction == "buy"
                        else close_value <= final_target if direction == "sell" else False
                    )
                except (InvalidOperation, TypeError, ValueError):
                    target_1_reached = False
                    target_2_reached = False
                self.sql.exec(
                    """UPDATE position_monitor_tasks SET last_check_ms = ?,
                       next_check_ms = ?, last_error = NULL WHERE intent_id = ?""",
                    now, now + 5000, task.intent_id,
                )
                await self.append_event(
                    uuid.uuid4().hex, task.intent_id, "POSITION_SNAPSHOT",
                    {"source": "EXNESS_SIGNED_TRADING_SNAPSHOT",
                     "quote_source": "EXNESS_SIGNED_TICKS",
                     "checked_at_ms": snapshot_checked_at, "quote_timestamp_ms": quote_at,
                     "position_id": task.position_id, "position_present": True,
                     "protection_verified": True,
                     "stop_loss_order_id": protection["stop_loss_order_id"],
                     "take_profit_order_id": protection["take_profit_order_id"],
                     "volume": position.get("volume"), "direction": direction,
                     "close_quote": str(close_quote) if close_quote is not None else None,
                     "target_1_reached": target_1_reached,
                     "target_2_reached": target_2_reached, "state": "open"},
                )
                if execution_authorized and protection is not None and close_quote is not None:
                    from decimal import Decimal
                    import hashlib
                    from backend.demo_runtime import create_demo_execution_coordinator
                    fills = [
                        event.get("payload", {}) for event in intent_record.get("events", [])
                        if isinstance(event, dict) and event.get("event_type") == "BROKER_FILL"
                    ]
                    partials = [
                        event for event in intent_record.get("events", [])
                        if isinstance(event, dict) and event.get("event_type") == "PARTIAL_CLOSE_CONFIRMED"
                    ]
                    if target_1_reached and not partials:
                        fill = next((item for item in fills
                                     if item.get("confirmed") is True
                                     and item.get("position_id") == task.position_id), None)
                        if not isinstance(fill, dict):
                            raise ValueError("Journal has no confirmed opening fill for target management.")
                        half_volume = Decimal(str(fill.get("filled_volume"))) / Decimal("2")
                        runtime = await create_demo_execution_coordinator(
                            config=config, journal=self, enabled=True,
                            operator_authorized=True,
                        )
                        try:
                            await runtime["coordinator"].partial_close_position(
                                intent_id=task.intent_id, position_id=task.position_id,
                                idempotency_key="isaac-partial-" + hashlib.sha256(
                                    (task.intent_id + ":target-1").encode("utf-8")
                                ).hexdigest()[:24],
                                partial_volume=format(half_volume, "f"),
                                close_price=format(Decimal(str(close_quote)), "f"),
                                deviation="20",
                            )
                        finally:
                            await runtime["stream"].close()
                    elif target_2_reached and partials:
                        runtime = await create_demo_execution_coordinator(
                            config=config, journal=self, enabled=True,
                            operator_authorized=True,
                        )
                        try:
                            await runtime["coordinator"].close_position(
                                intent_id=task.intent_id, position_id=task.position_id,
                                idempotency_key="isaac-final-" + hashlib.sha256(
                                    (task.intent_id + ":target-2").encode("utf-8")
                                ).hexdigest()[:24],
                                close_price=format(Decimal(str(close_quote)), "f"),
                                deviation="20",
                            )
                            self.sql.exec(
                                "UPDATE position_monitor_tasks SET state = 'STOPPED', last_check_ms = ? WHERE intent_id = ?",
                                now, task.intent_id,
                            )
                        finally:
                            await runtime["stream"].close()
        except Exception:
            # Persist the failure category and reschedule rather than silently
            # losing the watch after Cloudflare's bounded alarm retry window.
            retry_at = now + 15000
            self.sql.exec(
                """UPDATE position_monitor_tasks SET last_check_ms = ?,
                   next_check_ms = ?, last_error = ? WHERE state = 'ACTIVE'""",
                now, retry_at, "signed_broker_reconciliation_failed",
            )
        if controller_running:
            await self._run_automation_controller_tick(now)
        if ai_running:
            await self._run_ai_controller_tick(now)
        upcoming = self.sql.exec(
            "SELECT MIN(next_check_ms) AS next_ms FROM position_monitor_tasks WHERE state = 'ACTIVE'"
        ).one()
        next_alarm = upcoming.next_ms
        if controller_running or ai_running:
            scan_due = now + 30_000
            next_alarm = scan_due if next_alarm is None else min(next_alarm, scan_due)
        if next_alarm is not None:
            self.ctx.storage.setAlarm(next_alarm)

    async def _run_automation_controller_tick(self, now_ms: int):
        """Run one restart-safe strategy tick and persist a non-secret heartbeat."""
        try:
            from backend.automation_control import read_automation_state, write_automation_state
            from backend.automation_controller import run_automation_tick
            state = await read_automation_state(self)
            if state.get("state") != "RUNNING":
                return
            previous = await self.ctx.storage.get("isaac_automation_heartbeat_v1")
            previous_at = previous.get("checked_at_ms") if isinstance(previous, dict) else None
            if (isinstance(previous_at, int) and not isinstance(previous_at, bool)
                    and 0 <= now_ms - previous_at < 30_000):
                return
            if not _demo_execution_authorized(self._isaac_env):
                await write_automation_state(self, "pause", execution_authorized=False)
                result = {"state": "LOCKED", "reason": "DEMO authorization was removed from Worker settings."}
            else:
                result = await run_automation_tick(self._isaac_env, self)
            heartbeat = {
                "checked_at_ms": now_ms,
                "state": result.get("state", "UNKNOWN") if isinstance(result, dict) else "UNKNOWN",
                "reason": result.get("reason", "")[:240] if isinstance(result, dict) else "",
            }
        except Exception as error:
            heartbeat = {
                "checked_at_ms": now_ms,
                "state": "ERROR",
                "reason": type(error).__name__,
            }
        await self.ctx.storage.put("isaac_automation_heartbeat_v1", heartbeat)

    async def _run_ai_controller_tick(self, now_ms: int):
        """Run one independent AI decision cycle and persist a non-secret heartbeat."""
        try:
            from backend.automation_control import read_ai_state, write_ai_state
            from backend.ai_trading_controller import run_ai_trading_tick
            state = await read_ai_state(self)
            if state.get("state") != "RUNNING":
                return
            previous = await self.ctx.storage.get("isaac_ai_heartbeat_v1")
            previous_at = previous.get("checked_at_ms") if isinstance(previous, dict) else None
            if (isinstance(previous_at, int) and not isinstance(previous_at, bool)
                    and 0 <= now_ms - previous_at < 30_000):
                return
            api_key = getattr(self._isaac_env, "GROQ_KEY", None)
            if api_key is None and isinstance(self._isaac_env, dict):
                api_key = self._isaac_env.get("GROQ_KEY")
            if not _demo_execution_authorized(self._isaac_env) or not isinstance(api_key, str) or len(api_key) < 20:
                await write_ai_state(self, "pause", execution_authorized=False)
                result = {"state": "LOCKED", "reason": "DEMO authorization or server-side AI provider is unavailable."}
            else:
                result = await run_ai_trading_tick(self._isaac_env, self)
            heartbeat = {
                "checked_at_ms": now_ms,
                "state": result.get("state", "UNKNOWN") if isinstance(result, dict) else "UNKNOWN",
                "reason": result.get("reason", "")[:240] if isinstance(result, dict) else "",
            }
        except Exception as error:
            heartbeat = {
                "checked_at_ms": now_ms,
                "state": "ERROR",
                "reason": type(error).__name__,
            }
        await self.ctx.storage.put("isaac_ai_heartbeat_v1", heartbeat)

    async def health(self):
        row = self.sql.exec("SELECT 1 AS ready").one()
        return {"ready": row.ready == 1, "storage": "SQLITE", "mode": "DEMO_ONLY"}

    async def read_automation_state(self):
        """RPC-safe access to persistent control state from the Worker stub."""
        from backend.automation_control import read_automation_state as read_state
        return await read_state(self)

    async def write_automation_state(self, action: str, *, execution_authorized=False):
        """RPC-safe persistent state update and Durable Object alarm scheduling."""
        from backend.automation_control import write_automation_state as write_state
        return await write_state(
            self, action, execution_authorized=execution_authorized,
        )

    async def read_automation_heartbeat(self):
        value = await self.ctx.storage.get("isaac_automation_heartbeat_v1")
        return value if isinstance(value, dict) else None

    async def read_ai_state(self):
        from backend.automation_control import read_ai_state
        return await read_ai_state(self)

    async def write_ai_state(self, action: str, *, execution_authorized=False):
        from backend.automation_control import write_ai_state
        return await write_ai_state(self, action, execution_authorized=execution_authorized)

    async def read_ai_heartbeat(self):
        value = await self.ctx.storage.get("isaac_ai_heartbeat_v1")
        return value if isinstance(value, dict) else None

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
            "POSITION_MONITORING": {"CLOSE_PENDING", "PARTIAL_CLOSE_PENDING", "CLOSED", "RECONCILIATION_REQUIRED", "SAFE_PAUSE"},
            "CLOSE_PENDING": {"CLOSED", "RECONCILIATION_REQUIRED", "POSITION_MONITORING"},
            "PARTIAL_CLOSE_PENDING": {"POSITION_MONITORING", "RECONCILIATION_REQUIRED"},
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

        if target_state in {"CLOSE_PENDING", "PARTIAL_CLOSE_PENDING"}:
            action = "close" if target_state == "CLOSE_PENDING" else "partial_close"
            position_id = proof.get("position_id")
            fills = recorded.get("BROKER_FILL", [])
            matching_fill = any(
                item.get("confirmed") is True and item.get("position_id") == position_id
                for item in fills
            )
            if action == "close":
                required_close_gates = _CLOSE_GATES
            else:
                required_close_gates = _PARTIAL_CLOSE_GATES
            close_preflight = any(
                item.get("action") == action and item.get("passed") is True
                and isinstance(item.get("gates"), dict)
                and all(item["gates"].get(name) is True for name in required_close_gates)
                for item in recorded.get("PREFLIGHT_RESULT", [])
            )
            if (not isinstance(position_id, str) or not _IDENTIFIER.fullmatch(position_id)
                    or not matching_fill or not close_preflight):
                raise ValueError("A matching confirmed position and passing close preflight are required before close submission.")
            if target_state == "PARTIAL_CLOSE_PENDING" and recorded.get("PARTIAL_CLOSE_CONFIRMED"):
                raise ValueError("The single permitted 1:2 partial close has already been completed.")
        if target_state == "ORDER_PENDING":
            gates = proof.get("gates")
            required = (
                "demo_account_verified", "account_permission_verified", "symbol_verified",
                "market_data_fresh", "strategy_signal_valid", "session_allowed",
                "spread_within_limit", "price_within_slippage", "risk_limits_passed", "no_martingale",
                "volume_matches_broker_step", "margin_sufficient", "stop_loss_valid",
                "take_profit_valid", "news_clearance_passed",
                "no_conflicting_open_position", "broker_state_reconciled",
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
            if current == "PARTIAL_CLOSE_PENDING":
                partials = recorded.get("PARTIAL_CLOSE_CONFIRMED", [])
                if not any(item.get("position_id") in fill_position_ids
                           and item.get("stop_loss_preserved") is True
                           and item.get("runner_target_preserved") is True
                           for item in partials):
                    raise ValueError("A broker-confirmed partial close and preserved runner are required before resuming monitoring.")
            if current == "CLOSE_PENDING":
                if any(item.get("action") == "close" for item in recorded.get("BROKER_ACK", [])):
                    raise ValueError("A submitted close cannot return to monitoring without broker reconciliation.")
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


    @staticmethod
    def _risk_period_keys(timestamp_ms: int):
        from datetime import datetime, timedelta, timezone
        eat = timezone(timedelta(hours=3), name="EAT")
        local = datetime.fromtimestamp(timestamp_ms / 1000.0, tz=timezone.utc).astimezone(eat)
        iso = local.isocalendar()
        return local.date().isoformat(), f"{iso.year}-W{iso.week:02d}"

    @staticmethod
    def _risk_decimal(value, label):
        from decimal import Decimal, InvalidOperation
        if isinstance(value, bool) or not isinstance(value, (str, int, float)):
            raise ValueError(f"{label} must be a positive decimal.")
        try:
            parsed = Decimal(str(value))
        except InvalidOperation:
            raise ValueError(f"{label} must be a positive decimal.") from None
        if not parsed.is_finite() or parsed <= 0:
            raise ValueError(f"{label} must be a positive decimal.")
        return format(parsed, "f"), parsed

    async def record_account_snapshot(self, snapshot_id: str, timestamp_ms: int,
                                      balance, equity):
        """Persist broker-confirmed equity anchors and the all-time equity peak."""
        if not isinstance(snapshot_id, str) or not _IDENTIFIER.fullmatch(snapshot_id):
            raise ValueError("Risk snapshot ID is invalid.")
        if (not isinstance(timestamp_ms, int) or isinstance(timestamp_ms, bool)
                or timestamp_ms <= 0 or timestamp_ms > time.time_ns() // 1_000_000):
            raise ValueError("Risk snapshot timestamp is invalid or future-dated.")
        balance_text, _ = self._risk_decimal(balance, "Balance")
        equity_text, equity_value = self._risk_decimal(equity, "Equity")
        day_key, week_key = self._risk_period_keys(timestamp_ms)
        prior = self.sql.exec(
            "SELECT timestamp_ms, balance, equity FROM risk_account_snapshots WHERE snapshot_id = ?",
            snapshot_id,
        ).toArray()
        if prior:
            row = prior[0]
            if (row.timestamp_ms != timestamp_ms or row.balance != balance_text
                    or row.equity != equity_text):
                raise ValueError("Risk snapshot ID was reused with different account data.")
            return {"recorded": False, "snapshot_id": snapshot_id}
        current = self.sql.exec(
            "SELECT * FROM risk_account_state WHERE singleton = 1"
        ).toArray()
        if not current:
            self.sql.exec(
                """INSERT INTO risk_account_state
                   (singleton, day_key, week_key, day_start_equity, week_start_equity,
                    peak_equity, balance, equity, updated_at_ms)
                   VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?)""",
                day_key, week_key, equity_text, equity_text, equity_text,
                balance_text, equity_text, timestamp_ms,
            )
        else:
            row = current[0]
            if timestamp_ms <= row.updated_at_ms:
                raise ValueError("Risk account snapshots must advance monotonically.")
            old_peak = self._risk_decimal(row.peak_equity, "Stored peak equity")[1]
            peak = max(old_peak, equity_value)
            day_start = equity_text if row.day_key != day_key else row.day_start_equity
            week_start = equity_text if row.week_key != week_key else row.week_start_equity
            self.sql.exec(
                """UPDATE risk_account_state SET day_key = ?, week_key = ?,
                   day_start_equity = ?, week_start_equity = ?, peak_equity = ?,
                   balance = ?, equity = ?, updated_at_ms = ? WHERE singleton = 1""",
                day_key, week_key, day_start, week_start, format(peak, "f"),
                balance_text, equity_text, timestamp_ms,
            )
        self.sql.exec(
            """INSERT INTO risk_account_snapshots
               (snapshot_id, timestamp_ms, balance, equity) VALUES (?, ?, ?, ?)""",
            snapshot_id, timestamp_ms, balance_text, equity_text,
        )
        return {"recorded": True, "snapshot_id": snapshot_id,
                "day_key": day_key, "week_key": week_key}

    async def record_trade_open(self, trade_id: str, opened_at_ms: int, volume):
        """Count a confirmed broker position exactly once using its position ID."""
        if not isinstance(trade_id, str) or not _IDENTIFIER.fullmatch(trade_id):
            raise ValueError("Risk trade ID is invalid.")
        if (not isinstance(opened_at_ms, int) or isinstance(opened_at_ms, bool)
                or opened_at_ms <= 0 or opened_at_ms > time.time_ns() // 1_000_000):
            raise ValueError("Trade opening timestamp is invalid or future-dated.")
        from decimal import Decimal, InvalidOperation
        if isinstance(volume, bool) or not isinstance(volume, (str, int, float)):
            raise ValueError("Broker-confirmed opening volume is required for anti-martingale protection.")
        try:
            volume_value = Decimal(str(volume))
        except InvalidOperation:
            raise ValueError("Broker-confirmed opening volume is malformed.") from None
        if not volume_value.is_finite() or volume_value <= 0:
            raise ValueError("Broker-confirmed opening volume must be positive and finite.")
        volume_text = format(volume_value, "f")
        day_key, _ = self._risk_period_keys(opened_at_ms)
        state = self.sql.exec(
            "SELECT day_key FROM risk_account_state WHERE singleton = 1"
        ).toArray()
        if not state or state[0].day_key != day_key:
            raise ValueError("A current account snapshot for the trade's EAT day is required.")
        prior = self.sql.exec(
            "SELECT opened_at_ms, opened_day_key, opened_volume FROM risk_trade_ledger WHERE trade_id = ?",
            trade_id,
        ).toArray()
        if prior:
            row = prior[0]
            if (row.opened_at_ms != opened_at_ms or row.opened_day_key != day_key
                    or row.opened_volume != volume_text):
                raise ValueError("Trade ID was reused for a different opening.")
            return {"recorded": False, "trade_id": trade_id}
        self.sql.exec(
            """INSERT INTO risk_trade_ledger
               (trade_id, opened_at_ms, opened_day_key, status, opened_volume)
               VALUES (?, ?, ?, 'OPEN', ?)""", trade_id, opened_at_ms, day_key, volume_text,
        )
        return {"recorded": True, "trade_id": trade_id}

    async def record_trade_outcome(self, trade_id: str, closed_at_ms: int, net_profit):
        """Record only a broker-confirmed final net result; partial closes never count as trades."""
        if not isinstance(trade_id, str) or not _IDENTIFIER.fullmatch(trade_id):
            raise ValueError("Risk trade ID is invalid.")
        if (not isinstance(closed_at_ms, int) or isinstance(closed_at_ms, bool)
                or closed_at_ms <= 0 or closed_at_ms > time.time_ns() // 1_000_000):
            raise ValueError("Trade closing timestamp is invalid or future-dated.")
        from decimal import Decimal, InvalidOperation
        if isinstance(net_profit, bool) or not isinstance(net_profit, (str, int, float)):
            raise ValueError("Realized net profit must be a finite decimal.")
        try:
            profit = Decimal(str(net_profit))
        except InvalidOperation:
            raise ValueError("Realized net profit must be a finite decimal.") from None
        if not profit.is_finite():
            raise ValueError("Realized net profit must be a finite decimal.")
        profit_text = format(profit, "f")
        day_key, _ = self._risk_period_keys(closed_at_ms)
        trade = self.sql.exec(
            "SELECT status, closed_at_ms, net_profit, opened_at_ms FROM risk_trade_ledger WHERE trade_id = ?",
            trade_id,
        ).toArray()
        if not trade:
            raise KeyError("Unknown trade; a confirmed opening must be recorded first.")
        row = trade[0]
        if closed_at_ms < row.opened_at_ms:
            raise ValueError("Trade closing timestamp cannot precede its confirmed opening.")
        if row.status == "CLOSED":
            if row.closed_at_ms != closed_at_ms or row.net_profit != profit_text:
                raise ValueError("Trade outcome was already recorded with different data.")
            return {"recorded": False, "trade_id": trade_id}
        state = self.sql.exec(
            "SELECT day_key FROM risk_account_state WHERE singleton = 1"
        ).toArray()
        if not state or state[0].day_key != day_key:
            raise ValueError("A current account snapshot for the closing EAT day is required.")
        self.sql.exec(
            """UPDATE risk_trade_ledger SET status = 'CLOSED',
               closed_at_ms = ?, net_profit = ? WHERE trade_id = ? AND status = 'OPEN'""",
            closed_at_ms, profit_text, trade_id,
        )
        return {"recorded": True, "trade_id": trade_id, "net_profit": profit_text}

    async def get_risk_state(self, *, now_ms: int, open_positions: int,
                             martingale_detected: bool, proposed_volume=None,
                             risk_percent: float = 1.0):
        """Rebuild counters from the durable trade ledger after every Worker restart."""
        from datetime import datetime, time as wall_time, timedelta, timezone
        from decimal import Decimal
        if not isinstance(now_ms, int) or isinstance(now_ms, bool) or now_ms <= 0:
            raise ValueError("Risk clock is invalid.")
        if not isinstance(open_positions, int) or isinstance(open_positions, bool) or open_positions < 0:
            raise ValueError("Open-position count is invalid.")
        if not isinstance(martingale_detected, bool):
            raise ValueError("Martingale detection must be explicit true/false.")
        from decimal import InvalidOperation
        proposed_volume_value = None
        if isinstance(proposed_volume, (str, int, float)) and not isinstance(proposed_volume, bool):
            try:
                proposed_volume_value = Decimal(str(proposed_volume))
            except InvalidOperation:
                proposed_volume_value = None
        if (proposed_volume_value is None or not proposed_volume_value.is_finite()
                or proposed_volume_value <= 0):
            return {"allowed": False, "checked_at_ms": now_ms,
                    "reason": "Proposed broker lot size is missing or invalid; anti-martingale check cannot run."}
        if (isinstance(risk_percent, bool) or not isinstance(risk_percent, (int, float))
                or not 0 < risk_percent <= 1.0):
            raise ValueError("Per-trade risk must be above zero and no more than 1%.")
        rows = self.sql.exec("SELECT * FROM risk_account_state WHERE singleton = 1").toArray()
        if not rows:
            return {"allowed": False, "checked_at_ms": now_ms,
                    "reason": "Persistent account risk history is not initialized."}
        row = rows[0]
        day_key, week_key = self._risk_period_keys(now_ms)
        if row.day_key != day_key or row.week_key != week_key:
            return {"allowed": False, "checked_at_ms": now_ms,
                    "reason": "A fresh account snapshot is required after an EAT day/week rollover."}
        if now_ms < row.updated_at_ms or now_ms - row.updated_at_ms > 10_000:
            return {"allowed": False, "checked_at_ms": now_ms,
                    "reason": "Persistent account risk snapshot is stale."}
        eat = timezone(timedelta(hours=3), name="EAT")
        local = datetime.fromtimestamp(now_ms / 1000.0, tz=timezone.utc).astimezone(eat)
        start_local = datetime.combine(local.date(), wall_time.min, tzinfo=eat)
        next_local = start_local + timedelta(days=1)
        day_start_ms = int(start_local.astimezone(timezone.utc).timestamp() * 1000)
        next_day_ms = int(next_local.astimezone(timezone.utc).timestamp() * 1000)
        counts = self.sql.exec(
            """SELECT
                 (SELECT COUNT(*) FROM risk_trade_ledger WHERE opened_day_key = ?) AS trades_today,
                 (SELECT COUNT(*) FROM risk_trade_ledger
                   WHERE status = 'CLOSED' AND closed_at_ms >= ? AND closed_at_ms < ?
                     AND CAST(net_profit AS REAL) < 0) AS daily_losses""",
            day_key, day_start_ms, next_day_ms,
        ).one()
        closed = self.sql.exec(
            """SELECT net_profit FROM risk_trade_ledger
               WHERE status = 'CLOSED' AND closed_at_ms IS NOT NULL
               ORDER BY closed_at_ms DESC, trade_id DESC"""
        ).toArray()
        consecutive_losses = 0
        for trade in closed:
            if Decimal(trade.net_profit) < 0:
                consecutive_losses += 1
            else:
                break
        equity = Decimal(row.equity)
        day_start = Decimal(row.day_start_equity)
        week_start = Decimal(row.week_start_equity)
        peak = Decimal(row.peak_equity)
        daily_loss_pct = max(Decimal(0), (day_start - equity) / day_start * 100)
        daily_profit_pct = max(Decimal(0), (equity - day_start) / day_start * 100)
        weekly_loss_pct = max(Decimal(0), (week_start - equity) / week_start * 100)
        drawdown_pct = max(Decimal(0), (peak - equity) / peak * 100)
        reasons = []
        unresolved = self.sql.exec(
            """SELECT COUNT(*) AS unresolved FROM (
                   SELECT intent_id FROM execution_intents
                    WHERE state IN ('RECONCILIATION_REQUIRED', 'CLOSE_PENDING', 'PARTIAL_CLOSE_PENDING')
                   UNION
                   SELECT intent_id FROM execution_reservations
                    WHERE state = 'RECONCILIATION_REQUIRED'
                   UNION
                   SELECT intent_id FROM position_monitor_tasks
                    WHERE state = 'RECONCILIATION_REQUIRED'
               )"""
        ).one()
        unresolved_count = int(unresolved.unresolved or 0)
        if unresolved_count:
            reasons.append(
                "Unresolved broker reconciliation or close operation exists; all new entries are blocked."
            )
        if daily_loss_pct >= Decimal("3"): reasons.append("Daily equity loss limit reached.")
        if daily_profit_pct >= Decimal("4"): reasons.append("Daily profit target reached.")
        if weekly_loss_pct >= Decimal("6"): reasons.append("Weekly equity loss limit reached.")
        if drawdown_pct >= Decimal("10"): reasons.append("Maximum equity drawdown reached.")
        if open_positions >= 2: reasons.append("Maximum open-position count reached.")
        if counts.trades_today >= 3: reasons.append("Maximum trades per day reached.")
        if counts.daily_losses >= 2: reasons.append("Maximum daily losing trades reached.")
        if consecutive_losses >= 4: reasons.append("Consecutive-loss stop reached.")
        if martingale_detected: reasons.append("Martingale or loss-recovery sizing was detected.")
        # Independently compare the next proposed lot size with the last
        # broker-confirmed losing trade. A caller-supplied false flag cannot
        # override this persistent journal check.
        last_trade = self.sql.exec(
            """SELECT net_profit, opened_volume FROM risk_trade_ledger
               WHERE status = 'CLOSED' AND closed_at_ms IS NOT NULL
               ORDER BY closed_at_ms DESC, trade_id DESC LIMIT 1"""
        ).toArray()
        if last_trade and Decimal(last_trade[0].net_profit) < 0:
            previous_volume = last_trade[0].opened_volume
            if not isinstance(previous_volume, str):
                reasons.append("Previous losing trade has no recorded broker volume; anti-martingale history is incomplete.")
            else:
                try:
                    previous_volume_value = Decimal(previous_volume)
                except InvalidOperation:
                    previous_volume_value = Decimal(0)
                if not previous_volume_value.is_finite() or previous_volume_value <= 0:
                    reasons.append("Previous losing trade volume is invalid; anti-martingale history is incomplete.")
                elif proposed_volume_value > previous_volume_value:
                    reasons.append("Proposed lot size increases after a losing trade; martingale sizing is blocked.")
        return {
            "allowed": not reasons, "checked_at_ms": now_ms,
            "trades_today": counts.trades_today, "daily_losses": counts.daily_losses,
            "consecutive_losses": consecutive_losses,
            "daily_loss_pct": format(daily_loss_pct, "f"),
            "daily_profit_pct": format(daily_profit_pct, "f"),
            "weekly_loss_pct": format(weekly_loss_pct, "f"),
            "drawdown_pct": format(drawdown_pct, "f"),
            "risk_pct": float(risk_percent), "martingale_detected": martingale_detected,
            "open_positions": open_positions, "unresolved_reconciliation_items": unresolved_count,
            "reasons": reasons,
            "balance": row.balance, "equity": row.equity,
        }

    async def list_managed_positions(self):
        """Return only broker-confirmed monitored positions with their internal mode labels."""
        rows = self.sql.exec(
            """SELECT intent_id, position_id FROM position_monitor_tasks
               WHERE state = 'ACTIVE' ORDER BY next_check_ms"""
        ).toArray()
        managed = []
        for row in rows:
            record = await self.get_intent(row.intent_id)
            if not isinstance(record, dict) or record.get("state") != "POSITION_MONITORING":
                continue
            metadata = record.get("metadata") if isinstance(record.get("metadata"), dict) else {}
            fills = [
                event.get("payload", {}) for event in record.get("events", [])
                if isinstance(event, dict) and event.get("event_type") == "BROKER_FILL"
            ]
            if not any(fill.get("confirmed") is True and str(fill.get("position_id")) == str(row.position_id)
                       for fill in fills):
                continue
            managed.append({
                "intent_id": row.intent_id, "position_id": row.position_id,
                "symbol": "EURUSD", "account_mode": "DEMO_ONLY",
                "execution_mode": metadata.get("execution_mode", "automated"),
                "state": "POSITION_MONITORING",
            })
        return {"positions": managed, "count": len(managed),
                "source": "ISAAC_DURABLE_DEMO_POSITION_JOURNAL",
                "account_mode": "DEMO_ONLY", "order_execution_enabled": False}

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
