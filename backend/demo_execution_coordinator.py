"""Fail-closed orchestration for one EURUSD DEMO open-position lifecycle.

This coordinator is intentionally not exposed by FastAPI and is disabled by
default. It requires trusted preflight, transaction-event and protection
verification callbacks. It never retries an uncertain mutation: it records
RECONCILIATION_REQUIRED so an operator must reconcile the broker first.
"""
from __future__ import annotations

import inspect
import re
import time
import uuid
from decimal import Decimal, InvalidOperation

from exness_api.stream_validation import extract_confirmed_open_fill, transaction_matches_ack

_REQUIRED_GATES = (
    "demo_account_verified", "account_permission_verified", "symbol_verified",
    "market_data_fresh", "strategy_signal_valid", "session_allowed",
    "spread_within_limit", "price_within_slippage", "risk_limits_passed", "no_martingale",
    "volume_matches_broker_step", "margin_sufficient", "stop_loss_valid",
    "take_profit_valid", "news_clearance_passed", "no_conflicting_open_position", "broker_state_reconciled",
)
_REQUIRED_CLOSE_GATES = (
    "demo_account_verified", "account_permission_verified", "symbol_verified",
    "market_data_fresh", "price_within_slippage", "broker_state_reconciled",
    "position_verified",
)
_ID = re.compile(r"^[A-Za-z0-9._~-]{5,128}$")
_POSITIVE = re.compile(r"^[+]?(?:[0-9]+(?:\.[0-9]+)?|\.[0-9]+)$")


class DemoExecutionBlocked(RuntimeError):
    """The DEMO execution pipeline is disabled or a safety gate failed."""


async def _resolve(value):
    return await value if inspect.isawaitable(value) else value


def _decimal_text(value, *, allow_zero=False):
    if isinstance(value, bool) or not isinstance(value, (str, int, float)):
        raise ValueError("A decimal value is required.")
    try:
        parsed = Decimal(str(value))
    except InvalidOperation:
        raise ValueError("A decimal value is required.") from None
    if not parsed.is_finite() or parsed < 0 or (parsed == 0 and not allow_zero):
        raise ValueError("Decimal value is outside the permitted range.")
    return format(parsed, "f")


class DemoExecutionCoordinator:
    """Coordinates durable preflight, DEMO submission, fill and protection proof."""

    def __init__(self, *, journal, trading_client, preflight,
                 wait_for_transaction, verify_protection, verify_closed=None,
                 verify_remaining=None, enabled=False):
        self.journal = journal
        self.trading_client = trading_client
        self.preflight = preflight
        self.wait_for_transaction = wait_for_transaction
        self.verify_protection = verify_protection
        self.verify_closed = verify_closed
        self.verify_remaining = verify_remaining
        self.enabled = enabled

    async def _mark_uncertain(self, intent_id):
        try:
            record = await self.journal.get_intent(intent_id)
            if not isinstance(record, dict):
                return
            state = record.get("state")
            if state in {"ORDER_PENDING", "BROKER_CONFIRMED", "POSITION_MONITORING",
                          "CLOSE_PENDING", "PARTIAL_CLOSE_PENDING"}:
                await self.journal.transition_intent(
                    intent_id, "RECONCILIATION_REQUIRED",
                    {"reason": "execution_outcome_requires_broker_reconciliation"},
                )
            elif state in {"DISABLED", "OBSERVING", "SETUP_CANDIDATE", "PREFLIGHT"}:
                await self.journal.transition_intent(
                    intent_id, "SAFE_PAUSE",
                    {"reason": "preflight_or_execution_pipeline_failed"},
                )
        except Exception:
            # Never hide the original error or attempt a second broker mutation.
            return

    async def close_position(self, *, intent_id, position_id,
                            idempotency_key, close_price, deviation,
                            execution_mode="manual"):
        """Close the full confirmed DEMO position and verify its absence in a fresh snapshot."""
        if self.enabled is not True:
            raise DemoExecutionBlocked("DEMO execution is disabled; no broker request was sent.")
        if execution_mode not in {"manual", "automated", "ai"}:
            raise ValueError("Close execution mode is invalid.")
        if (not isinstance(intent_id, str) or not _ID.fullmatch(intent_id)
                or not isinstance(position_id, str)
                or not re.fullmatch(r"[1-9][0-9]{0,19}", position_id)
                or not isinstance(idempotency_key, str) or not _ID.fullmatch(idempotency_key)):
            raise ValueError("Close intent, position or idempotency identifier is invalid.")
        price_text = _decimal_text(close_price)
        deviation_text = _decimal_text(deviation, allow_zero=True)
        if (not callable(self.preflight) or not callable(self.wait_for_transaction)
                or not callable(self.verify_closed)
                or not callable(getattr(self.trading_client, "preflight", None))):
            raise DemoExecutionBlocked("Close preflight, transaction waiter and broker snapshot verifier are required.")

        submitted = False
        state_reserved = False
        try:
            record = await self.journal.get_intent(intent_id)
            if not isinstance(record, dict) or record.get("state") != "POSITION_MONITORING":
                raise DemoExecutionBlocked("Only a broker-confirmed monitored position can be closed.")
            events = record.get("events")
            fills = [
                item.get("payload", {}) for item in events or []
                if isinstance(item, dict) and item.get("event_type") == "BROKER_FILL"
            ]
            if not any(
                fill.get("confirmed") is True and fill.get("position_id") == position_id
                for fill in fills
            ):
                raise DemoExecutionBlocked("Position ID does not match the journal-confirmed open fill.")

            close_intent = {
                "action": "close_position", "instrument": "EURUSD",
                "position_id": position_id, "price": price_text,
                "deviation": deviation_text, "execution_mode": execution_mode,
            }
            evidence = await _resolve(self.preflight(dict(close_intent)))
            now_ms = time.time_ns() // 1_000_000
            checked_at = evidence.get("checked_at_ms") if isinstance(evidence, dict) else None
            if (not isinstance(evidence, dict) or evidence.get("passed") is not True
                    or evidence.get("source") != "ISAAC_TRUSTED_PREFLIGHT"
                    or not isinstance(checked_at, int) or isinstance(checked_at, bool)
                    or checked_at > now_ms or now_ms - checked_at > 10_000
                    or not isinstance(evidence.get("gates"), dict)
                    or any(evidence["gates"].get(name) is not True for name in _REQUIRED_CLOSE_GATES)):
                raise DemoExecutionBlocked("Close preflight is missing, stale or failed a required gate.")

            await self.journal.append_event(
                uuid.uuid4().hex, intent_id, "PREFLIGHT_RESULT",
                {"action": "close", "passed": True, "gates": evidence["gates"]},
            )
            await self.journal.transition_intent(
                intent_id, "CLOSE_PENDING",
                {"action": "close", "position_id": position_id},
            )
            state_reserved = True
            if execution_mode in {"automated", "ai"}:
                control_reader = getattr(
                    self.journal,
                    "read_automation_state" if execution_mode == "automated" else "read_ai_state",
                    None,
                )
                if not callable(control_reader):
                    raise DemoExecutionBlocked("Persistent controller state cannot be rechecked before close submission.")
                control_state = await _resolve(control_reader())
                if (not isinstance(control_state, dict) or control_state.get("state") != "RUNNING"
                        or control_state.get("execution_enabled") is not True
                        or control_state.get("order_submission_enabled") is not True):
                    raise DemoExecutionBlocked("The selected automatic controller stopped before close submission.")
            submitted = True
            ack = await self.trading_client.close_position(
                position_id=position_id,
                idempotency_key=idempotency_key,
                price=price_text,
                deviation=deviation_text,
            )
            if (not isinstance(ack, dict) or ack.get("status") != "accepted"
                    or not isinstance(ack.get("operation_id"), str)
                    or not re.fullmatch(r"[1-9][0-9]{0,19}", ack["operation_id"])
                    or ack.get("client_request_id") != idempotency_key):
                raise DemoExecutionBlocked("Close ACK is invalid; reconciliation is required.")
            await self.journal.append_event(
                uuid.uuid4().hex, intent_id, "BROKER_ACK",
                {"action": "close", "operation_id": ack["operation_id"],
                 "client_request_id": idempotency_key},
            )
            event = await _resolve(self.wait_for_transaction(dict(ack)))
            if (not isinstance(event, dict) or event.get("status") != "success"
                    or not transaction_matches_ack(event, ack)):
                raise DemoExecutionBlocked("Close transaction event is not a successful match for its ACK.")
            get_opened_at = getattr(self.journal, "get_trade_opened_at", None)
            opened_at_ms = await _resolve(get_opened_at(position_id)) if callable(get_opened_at) else None
            closed = await _resolve(self.verify_closed(
                position_id, {"transaction_event": dict(event), "opened_at_ms": opened_at_ms},
            ))
            checked = closed.get("checked_at_ms") if isinstance(closed, dict) else None
            checked_now = time.time_ns() // 1_000_000
            if (not isinstance(closed, dict)
                    or closed.get("source") != "EXNESS_SIGNED_TRADING_SNAPSHOT"
                    or closed.get("position_id") != position_id
                    or closed.get("position_absent") is not True
                    or not isinstance(checked, int) or isinstance(checked, bool)
                    or checked > checked_now or checked_now - checked > 10_000):
                raise DemoExecutionBlocked("Fresh broker snapshot did not confirm the position is closed.")
            await self.journal.append_event(
                uuid.uuid4().hex, intent_id, "CLOSE_CONFIRMED",
                {"closed": True, "position_id": position_id,
                 "close_operation_id": ack["operation_id"],
                 "client_request_id": idempotency_key},
            )
            realized_profit = closed.get("realized_profit")
            closed_at_ms = closed.get("closed_at_ms")
            if (isinstance(realized_profit, bool) or not isinstance(realized_profit, (str, int, float))
                    or not isinstance(closed_at_ms, int) or isinstance(closed_at_ms, bool)
                    or closed_at_ms <= 0
                    or closed.get("realized_profit_scope") != "POSITION_LIFETIME_NET"):
                raise DemoExecutionBlocked("Final broker snapshot lacks verified realized P&L for persistent risk recovery.")
            await self.journal.record_trade_outcome(position_id, closed_at_ms, realized_profit)
            await self.journal.transition_intent(intent_id, "CLOSED")
            state_reserved = False
            return {
                "intent_id": intent_id, "state": "CLOSED",
                "position_id": position_id, "account_mode": "DEMO",
                "live_trading": False,
            }
        except Exception:
            if submitted:
                await self._mark_uncertain(intent_id)
                raise DemoExecutionBlocked(
                    "Position close outcome is incomplete or uncertain; reconcile broker state before retrying."
                ) from None
            if state_reserved:
                try:
                    await self.journal.transition_intent(
                        intent_id, "POSITION_MONITORING",
                        {"reason": "close_failed_before_broker_submission"},
                    )
                except Exception:
                    await self._mark_uncertain(intent_id)
            raise


    async def partial_close_position(self, *, intent_id, position_id,
                                     idempotency_key, partial_volume,
                                     close_price, deviation):
        """Take an explicit partial volume at 1:2 while preserving the 1:4 runner."""
        if self.enabled is not True:
            raise DemoExecutionBlocked("DEMO execution is disabled; no broker request was sent.")
        if (not isinstance(intent_id, str) or not _ID.fullmatch(intent_id)
                or not isinstance(position_id, str)
                or not re.fullmatch(r"[1-9][0-9]{0,19}", position_id)
                or not isinstance(idempotency_key, str) or not _ID.fullmatch(idempotency_key)):
            raise ValueError("Partial-close identity is invalid.")
        volume_text = _decimal_text(partial_volume)
        price_text = _decimal_text(close_price)
        deviation_text = _decimal_text(deviation, allow_zero=True)
        if (not callable(self.preflight) or not callable(self.wait_for_transaction)
                or not callable(self.verify_remaining)
                or not callable(getattr(self.trading_client, "preflight", None))
                or not callable(getattr(self.trading_client, "close_position", None))):
            raise DemoExecutionBlocked("Partial-close preflight, transaction waiter and remaining-position verifier are required.")
        submitted = False
        state_reserved = False
        try:
            record = await self.journal.get_intent(intent_id)
            if not isinstance(record, dict) or record.get("state") != "POSITION_MONITORING":
                raise DemoExecutionBlocked("Only a confirmed monitored DEMO position can be partially closed.")
            events = record.get("events") or []
            fills = [e.get("payload", {}) for e in events
                     if isinstance(e, dict) and e.get("event_type") == "BROKER_FILL"]
            protections = [e.get("payload", {}) for e in events
                           if isinstance(e, dict) and e.get("event_type") == "PROTECTION_CONFIRMED"]
            prior_partials = [e.get("payload", {}) for e in events
                              if isinstance(e, dict) and e.get("event_type") == "PARTIAL_CLOSE_CONFIRMED"]
            fill = next((f for f in fills if f.get("confirmed") is True
                         and f.get("position_id") == position_id), None)
            protection = next((p for p in protections if p.get("position_id") == position_id), None)
            if not isinstance(fill, dict) or not isinstance(protection, dict):
                raise DemoExecutionBlocked("The fill and original protective orders must be journal-confirmed.")
            if prior_partials:
                raise DemoExecutionBlocked("The 1:2 partial close has already been used; duplicate partials are blocked.")
            if any(e.get("payload", {}).get("client_request_id") == idempotency_key
                   for e in events if isinstance(e, dict)):
                raise DemoExecutionBlocked("This partial-close idempotency key has already been used.")
            metadata = record.get("metadata") if isinstance(record.get("metadata"), dict) else {}
            plan = metadata.get("plan")
            if not isinstance(plan, dict) or not all(k in plan for k in ("take_profit_1", "take_profit_2")):
                raise DemoExecutionBlocked("The durable strategy plan does not contain both 1:2 and 1:4 targets.")
            original_volume = Decimal(_decimal_text(fill.get("filled_volume")))
            close_volume = Decimal(volume_text)
            remaining_volume = original_volume - close_volume
            if remaining_volume <= 0:
                raise DemoExecutionBlocked("Partial-close volume must leave a positive runner position.")
            if close_volume * Decimal("2") != original_volume:
                raise DemoExecutionBlocked(
                    "The approved management rule requires exactly 50% closed at 1:2 and 50% left for 1:4."
                )
            if Decimal(_decimal_text(protection.get("take_profit_price"))) != Decimal(_decimal_text(plan["take_profit_2"])):
                raise DemoExecutionBlocked("The broker's protective take-profit is not the planned 1:4 runner target.")
            partial_intent = {
                "action": "partial_close_position", "instrument": "EURUSD",
                "position_id": position_id, "volume": volume_text,
                "price": price_text, "deviation": deviation_text,
                "target_1": _decimal_text(plan["take_profit_1"]),
                "runner_target_2": _decimal_text(plan["take_profit_2"]),
                "expected_remaining_volume": format(remaining_volume, "f"),
            }
            evidence = await _resolve(self.preflight(dict(partial_intent)))
            now_ms = time.time_ns() // 1_000_000
            checked_at = evidence.get("checked_at_ms") if isinstance(evidence, dict) else None
            required = (*_REQUIRED_CLOSE_GATES, "partial_target_reached",
                        "partial_volume_valid", "runner_protection_verified")
            if (not isinstance(evidence, dict) or evidence.get("passed") is not True
                    or evidence.get("source") != "ISAAC_TRUSTED_PREFLIGHT"
                    or not isinstance(checked_at, int) or isinstance(checked_at, bool)
                    or checked_at > now_ms or now_ms - checked_at > 10_000
                    or not isinstance(evidence.get("gates"), dict)
                    or any(evidence["gates"].get(name) is not True for name in required)):
                raise DemoExecutionBlocked("Partial-close preflight did not verify the 1:2 trigger, lot step and runner protection.")
            await self.journal.append_event(
                uuid.uuid4().hex, intent_id, "PREFLIGHT_RESULT",
                {"action": "partial_close", "passed": True, "gates": evidence["gates"]},
            )
            await self.journal.transition_intent(
                intent_id, "PARTIAL_CLOSE_PENDING",
                {"action": "partial_close", "position_id": position_id},
            )
            state_reserved = True
            submitted = True
            ack = await self.trading_client.close_position(
                position_id=position_id, volume=volume_text,
                idempotency_key=idempotency_key, price=price_text,
                deviation=deviation_text, preflight_context=partial_intent,
            )
            if (not isinstance(ack, dict) or ack.get("status") != "accepted"
                    or not isinstance(ack.get("operation_id"), str)
                    or not re.fullmatch(r"[1-9][0-9]{0,19}", ack["operation_id"])
                    or ack.get("client_request_id") != idempotency_key):
                raise DemoExecutionBlocked("Partial-close ACK is invalid; reconciliation is required.")
            await self.journal.append_event(
                uuid.uuid4().hex, intent_id, "BROKER_ACK",
                {"action": "partial_close", "operation_id": ack["operation_id"],
                 "client_request_id": idempotency_key},
            )
            event = await _resolve(self.wait_for_transaction(dict(ack)))
            if (not isinstance(event, dict) or event.get("status") != "success"
                    or not transaction_matches_ack(event, ack)):
                raise DemoExecutionBlocked("Partial-close transaction event is not a successful match for its ACK.")
            remaining = await _resolve(self.verify_remaining(position_id, dict(event)))
            verified_at = remaining.get("checked_at_ms") if isinstance(remaining, dict) else None
            verified_now = time.time_ns() // 1_000_000
            if (not isinstance(remaining, dict)
                    or remaining.get("source") != "EXNESS_SIGNED_TRADING_SNAPSHOT"
                    or remaining.get("position_id") != position_id
                    or remaining.get("position_present") is not True
                    or not isinstance(verified_at, int) or isinstance(verified_at, bool)
                    or verified_at > verified_now or verified_now - verified_at > 10_000
                    or Decimal(_decimal_text(remaining.get("remaining_volume"))) != remaining_volume
                    or remaining.get("stop_loss") is not True
                    or remaining.get("take_profit") is not True
                    or Decimal(_decimal_text(remaining.get("stop_loss_price"))) != Decimal(_decimal_text(protection["stop_loss_price"]))
                    or Decimal(_decimal_text(remaining.get("take_profit_price"))) != Decimal(_decimal_text(plan["take_profit_2"]))):
                raise DemoExecutionBlocked("A fresh signed snapshot did not prove the reduced volume and intact SL/1:4 runner protection.")
            await self.journal.append_event(
                uuid.uuid4().hex, intent_id, "PARTIAL_CLOSE_CONFIRMED",
                {"position_id": position_id, "closed_volume": volume_text,
                 "remaining_volume": format(remaining_volume, "f"),
                 "close_operation_id": ack["operation_id"],
                 "client_request_id": idempotency_key,
                 "target_1": _decimal_text(plan["take_profit_1"]),
                 "runner_target_2": _decimal_text(plan["take_profit_2"]),
                 "stop_loss_preserved": True, "runner_target_preserved": True},
            )
            await self.journal.transition_intent(
                intent_id, "POSITION_MONITORING",
                {"reason": "partial_close_confirmed", "position_id": position_id},
            )
            state_reserved = False
            return {"intent_id": intent_id, "state": "POSITION_MONITORING",
                    "position_id": position_id, "closed_volume": volume_text,
                    "remaining_volume": format(remaining_volume, "f"),
                    "runner_target": _decimal_text(plan["take_profit_2"]),
                    "account_mode": "DEMO", "live_trading": False}
        except Exception:
            if submitted:
                await self._mark_uncertain(intent_id)
                raise DemoExecutionBlocked(
                    "Partial-close outcome is uncertain; broker reconciliation is required before any retry."
                ) from None
            if state_reserved:
                try:
                    await self.journal.transition_intent(
                        intent_id, "POSITION_MONITORING",
                        {"reason": "partial_close_failed_before_broker_submission"},
                    )
                except Exception:
                    await self._mark_uncertain(intent_id)
            raise

    async def open_position(self, *, intent_id, idempotency_key, plan,
                            requested_volume, entry_price, deviation,
                            execution_mode="automated"):
        if self.enabled is not True:
            raise DemoExecutionBlocked("DEMO execution is disabled; no broker request was sent.")
        if not isinstance(intent_id, str) or not _ID.fullmatch(intent_id):
            raise ValueError("Execution intent ID is invalid.")
        if not isinstance(idempotency_key, str) or not _ID.fullmatch(idempotency_key):
            raise ValueError("Execution idempotency key is invalid.")
        if execution_mode not in {"automated", "manual", "ai"}:
            raise DemoExecutionBlocked("Execution mode is not supported.")
        if not isinstance(plan, dict) or plan.get("allowed") is not True:
            raise DemoExecutionBlocked("A fully approved execution plan is required.")
        if plan.get("symbol") != "EURUSD" or plan.get("account_mode") != "DEMO":
            raise DemoExecutionBlocked("Only EURUSD DEMO plans are permitted.")
        if "take_profit_1" not in plan or "take_profit_2" not in plan:
            raise DemoExecutionBlocked("A complete 1:2 partial target and 1:4 runner target are required.")
        side = plan.get("side")
        if side not in {"buy", "sell"}:
            raise DemoExecutionBlocked("Strategy direction is invalid.")
        stop_text = _decimal_text(plan.get("stop_loss"))
        target_1_text = _decimal_text(plan.get("take_profit_1"))
        target_text = _decimal_text(plan.get("take_profit_2"))
        deviation_text = _decimal_text(deviation, allow_zero=True)
        if (not isinstance(requested_volume, str) or not _POSITIVE.fullmatch(requested_volume)
                or not isinstance(entry_price, str) or not _POSITIVE.fullmatch(entry_price)):
            raise DemoExecutionBlocked("Positive decimal volume and entry price are required.")
        try:
            volume = Decimal(requested_volume)
            price = Decimal(entry_price)
            stop = Decimal(stop_text)
            target_1 = Decimal(target_1_text)
            target = Decimal(target_text)
        except (InvalidOperation, KeyError):
            raise DemoExecutionBlocked("Order prices or volume are invalid.") from None
        if not all(x.is_finite() and x > 0 for x in (volume, price, stop, target_1, target)):
            raise DemoExecutionBlocked("Order prices and volume must be finite and positive.")
        risk_distance = abs(price - stop)
        stop_distance_pips = risk_distance / Decimal("0.0001")
        if not Decimal("12") <= stop_distance_pips <= Decimal("18"):
            raise DemoExecutionBlocked("EURUSD stop loss must be between 12 and 18 pips.")
        if side == "buy" and not stop < price < target_1 < target:
            raise DemoExecutionBlocked("BUY stop, entry, 1:2 target and 1:4 runner are not ordered.")
        if side == "sell" and not target < target_1 < price < stop:
            raise DemoExecutionBlocked("SELL runner, 1:2 target, entry and stop are not ordered.")
        if (abs(abs(target_1 - price) - risk_distance * Decimal("2")) > Decimal("0.00000001")
                or abs(abs(target - price) - risk_distance * Decimal("4")) > Decimal("0.00000001")):
            raise DemoExecutionBlocked("Targets must preserve exact 1:2 and 1:4 reward-to-risk distances.")

        if (not callable(getattr(self.trading_client, "preflight", None))
                or not callable(self.preflight)
                or not callable(self.wait_for_transaction)
                or not callable(self.verify_protection)):
            raise DemoExecutionBlocked("Independent preflight, broker adapter, event waiter and protection verifier are all required.")

        intent = {
            "instrument": "EURUSD", "side": side, "volume": requested_volume,
            "price": entry_price, "deviation": deviation_text,
            "stop_loss_price": stop_text,
            "take_profit_price": target_text,
            "take_profit_1": target_1_text,
            "execution_mode": execution_mode,
        }
        if execution_mode != "automated":
            intent["execution_plan"] = dict(plan)
        submitted = False
        journal_created = False
        reservation_created = False
        try:
            evidence = await _resolve(self.preflight(dict(intent)))
            now_ms = time.time_ns() // 1_000_000
            checked_at = evidence.get("checked_at_ms") if isinstance(evidence, dict) else None
            if (not isinstance(evidence, dict) or evidence.get("passed") is not True
                    or evidence.get("source") != "ISAAC_TRUSTED_PREFLIGHT"
                    or not isinstance(checked_at, int) or isinstance(checked_at, bool)
                    or checked_at > now_ms or now_ms - checked_at > 10_000
                    or not isinstance(evidence.get("gates"), dict)
                    or any(evidence["gates"].get(name) is not True for name in _REQUIRED_GATES)):
                raise DemoExecutionBlocked(
                    "Independent preflight is missing, stale, untrusted or failed a required gate."
                )

            reserve_slot = getattr(self.journal, "reserve_open_slot", None)
            release_slot = getattr(self.journal, "release_open_slot", None)
            if not callable(reserve_slot) or not callable(release_slot):
                raise DemoExecutionBlocked("Atomic Durable Object position reservation is unavailable.")
            open_count = evidence.get("open_eurusd_positions")
            if not isinstance(open_count, int) or isinstance(open_count, bool) or open_count < 0:
                raise DemoExecutionBlocked("Fresh broker open-position count is missing.")
            reservation = await _resolve(reserve_slot(intent_id, open_count, 2))
            if not isinstance(reservation, dict) or reservation.get("reserved") is not True:
                raise DemoExecutionBlocked("The maximum of two open EURUSD DEMO positions is already reserved or occupied.")
            reservation_created = True

            if execution_mode in {"automated", "ai"}:
                control_reader = getattr(
                    self.journal,
                    "read_automation_state" if execution_mode == "automated" else "read_ai_state",
                    None,
                )
                if not callable(control_reader):
                    raise DemoExecutionBlocked("Persistent controller state cannot be rechecked before broker submission.")
                control_state = await _resolve(control_reader())
                if (not isinstance(control_state, dict) or control_state.get("state") != "RUNNING"
                        or control_state.get("execution_enabled") is not True
                        or control_state.get("order_submission_enabled") is not True):
                    raise DemoExecutionBlocked("The selected automatic controller stopped before broker submission.")

            created = await self.journal.create_intent(
                intent_id, "EURUSD", "DEMO", idempotency_key,
                {"intent": intent, "plan": plan, "strategy": plan.get("strategy", "approved-plan"),
                 "execution_mode": execution_mode},
            )
            if (not isinstance(created, dict) or created.get("intent_id") != intent_id
                    or created.get("created") is not True):
                raise DemoExecutionBlocked("A new durable intent was not created; duplicate requests are not replayed.")
            journal_created = True
            await self.journal.transition_intent(intent_id, "OBSERVING")
            await self.journal.transition_intent(intent_id, "SETUP_CANDIDATE")
            await self.journal.transition_intent(intent_id, "PREFLIGHT")
            await self.journal.append_event(
                uuid.uuid4().hex, intent_id, "PREFLIGHT_RESULT",
                {"action": "open", "passed": True, "gates": evidence["gates"]},
            )
            await self.journal.transition_intent(
                intent_id, "ORDER_PENDING", {"gates": evidence["gates"]},
            )

            submitted = True
            ack = await self.trading_client.open_position(
                side=side, volume=requested_volume, price=entry_price,
                deviation=deviation_text, stop_loss_price=stop_text,
                take_profit_price=target_text, take_profit_1=target_1_text,
                idempotency_key=idempotency_key,
            )
            if (not isinstance(ack, dict) or ack.get("status") != "accepted"
                    or not isinstance(ack.get("operation_id"), str)
                    or not re.fullmatch(r"[1-9][0-9]{0,19}", ack["operation_id"])
                    or ack.get("client_request_id") != idempotency_key):
                raise DemoExecutionBlocked("Broker ACK is invalid; reconciliation is required.")

            await self.journal.append_event(
                uuid.uuid4().hex, intent_id, "BROKER_ACK",
                {"action": "open", "operation_id": ack["operation_id"], "client_request_id": idempotency_key},
            )
            event = await _resolve(self.wait_for_transaction(dict(ack)))
            fill = extract_confirmed_open_fill(
                event, ack, expected_instrument="EURUSD",
                expected_side=side, expected_volume=requested_volume,
            )
            await self.journal.append_event(
                uuid.uuid4().hex, intent_id, "BROKER_FILL", fill,
            )
            await self.journal.record_trade_open(
                fill["position_id"], time.time_ns() // 1_000_000,
                fill["filled_volume"],
            )
            await _resolve(self.journal.release_open_slot(intent_id))
            reservation_created = False
            await self.journal.transition_intent(
                intent_id, "BROKER_CONFIRMED",
                {
                    "fill_confirmed": True,
                    "position_id": fill["position_id"],
                    "filled_volume": fill["filled_volume"],
                    "operation_id": fill["operation_id"],
                    "client_request_id": fill["client_request_id"],
                },
            )

            protection = await _resolve(self.verify_protection(
                fill["position_id"], dict(intent),
            ))
            protection_checked = protection.get("checked_at_ms") if isinstance(protection, dict) else None
            protection_now = time.time_ns() // 1_000_000
            if (not isinstance(protection, dict)
                    or protection.get("source") != "EXNESS_SIGNED_TRADING_SNAPSHOT"
                    or not isinstance(protection_checked, int)
                    or isinstance(protection_checked, bool)
                    or protection_checked > protection_now
                    or protection_now - protection_checked > 10_000
                    or protection.get("position_id") != fill["position_id"]
                    or protection.get("stop_loss") is not True
                    or protection.get("take_profit") is not True
                    or not isinstance(protection.get("stop_loss_order_id"), str)
                    or not _ID.fullmatch(protection["stop_loss_order_id"])
                    or not isinstance(protection.get("take_profit_order_id"), str)
                    or not _ID.fullmatch(protection["take_profit_order_id"])
                    or Decimal(_decimal_text(protection.get("stop_loss_price"))) != Decimal(stop_text)
                    or Decimal(_decimal_text(protection.get("take_profit_price"))) != Decimal(target_text)):
                raise DemoExecutionBlocked(
                    "Broker-confirmed protective orders are missing or do not match the filled position."
                )
            await self.journal.append_event(
                uuid.uuid4().hex, intent_id, "PROTECTION_CONFIRMED", protection,
            )
            await self.journal.transition_intent(intent_id, "POSITION_MONITORING")
            schedule_monitor = getattr(self.journal, "schedule_position_monitoring", None)
            if callable(schedule_monitor):
                scheduled = await _resolve(schedule_monitor(intent_id, fill["position_id"]))
                if not isinstance(scheduled, dict) or scheduled.get("scheduled") is not True:
                    raise DemoExecutionBlocked(
                        "The broker-confirmed position could not be registered for persistent monitoring."
                    )
            else:
                raise DemoExecutionBlocked(
                    "Persistent Durable Object position monitoring is not connected."
                )
            return {
                "intent_id": intent_id, "state": "POSITION_MONITORING",
                "position_id": fill["position_id"], "filled_volume": fill["filled_volume"],
                "broker_operation_id": fill["operation_id"],
                "account_mode": "DEMO", "live_trading": False,
                "execution_mode": execution_mode,
            }
        except Exception:
            if submitted:
                mark_uncertain = getattr(self.journal, "mark_open_slot_uncertain", None)
                if reservation_created and callable(mark_uncertain):
                    try:
                        await _resolve(mark_uncertain(intent_id))
                    except Exception:
                        pass
                if journal_created:
                    await self._mark_uncertain(intent_id)
                raise DemoExecutionBlocked(
                    "DEMO order outcome is uncertain or incomplete; broker reconciliation is required before any retry."
                ) from None
            if reservation_created:
                try:
                    await _resolve(self.journal.release_open_slot(intent_id))
                except Exception:
                    pass
            if journal_created:
                await self._mark_uncertain(intent_id)
            raise
