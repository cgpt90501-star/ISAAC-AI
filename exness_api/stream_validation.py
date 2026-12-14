"""Fail-closed validators for Exness WebSocket market and state messages.

This module validates decoded messages only. It does not open sockets, submit
orders, or authorize trading. Reconciliation must complete before automation
can resume after a stream reconnect.
"""
from __future__ import annotations

import math
import re
from decimal import Decimal, InvalidOperation
from datetime import datetime
import time


_INSTRUMENT = re.compile(r"^[A-Za-z0-9._-]{1,11}$")


class StreamValidationError(ValueError):
    """Malformed, unexpected, or unsafe Exness stream message."""


def _timestamp(value: object) -> datetime:
    if not isinstance(value, str) or not value:
        raise StreamValidationError("Stream timestamp is missing.")
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        raise StreamValidationError("Stream timestamp is not valid ISO-8601.") from None
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise StreamValidationError("Stream timestamp must include a timezone.")
    return parsed


def validate_tick(message: object, expected_instrument: str, *, now_ms: int | None = None, max_age_ms: int = 3_000) -> dict:
    """Validate one documented Exness ticks-stream message."""
    if not isinstance(expected_instrument, str) or not _INSTRUMENT.fullmatch(expected_instrument):
        raise StreamValidationError("Expected instrument is invalid.")
    if not isinstance(message, dict):
        raise StreamValidationError("Tick message must be an object.")
    instrument = message.get("instrument")
    if instrument != expected_instrument:
        raise StreamValidationError("Tick instrument does not match the subscription.")
    bid, ask = message.get("bid"), message.get("ask")
    for name, value in (("bid", bid), ("ask", ask)):
        if (not isinstance(value, (int, float)) or isinstance(value, bool)
                or not math.isfinite(value) or value <= 0):
            raise StreamValidationError(f"Tick {name} must be a finite positive price.")
    if ask < bid:
        raise StreamValidationError("Tick ask is below bid.")
    parsed_time = _timestamp(message.get("timestamp"))
    tick_ms = int(parsed_time.timestamp() * 1000)
    current_ms = now_ms if now_ms is not None else time.time_ns() // 1_000_000
    if (not isinstance(current_ms, int) or isinstance(current_ms, bool)
            or not isinstance(max_age_ms, int) or isinstance(max_age_ms, bool)
            or max_age_ms < 1 or max_age_ms > 30_000
            or tick_ms > current_ms or current_ms - tick_ms > max_age_ms):
        raise StreamValidationError("Tick timestamp is stale or outside the permitted clock window.")
    return dict(message)


def normalize_tick_quote(message: object, expected_instrument="EURUSD", *, now_ms=None) -> dict:
    """Convert a fresh validated broker tick into the strategy's trusted quote shape."""
    tick = validate_tick(message, expected_instrument, now_ms=now_ms)
    timestamp_ms = int(_timestamp(tick["timestamp"]).timestamp() * 1000)
    return {
        "bid": tick["bid"],
        "ask": tick["ask"],
        "source": "EXNESS_SIGNED_TICKS",
        "timestamp_ms": timestamp_ms,
    }


def validate_trading_state_snapshot(message: object) -> dict:
    """Validate the initial transaction-stream snapshot before reconciliation."""
    if not isinstance(message, dict) or message.get("event_type") != "trading_state_snapshot":
        raise StreamValidationError("Initial transaction message is not a trading-state snapshot.")
    payload = message.get("payload")
    if not isinstance(payload, dict):
        raise StreamValidationError("Trading-state snapshot payload is missing.")
    for key in ("orders", "positions"):
        value = payload.get(key)
        if not isinstance(value, list) or any(not isinstance(item, dict) for item in value):
            raise StreamValidationError(f"Trading-state snapshot {key} must be an array of objects.")
    account_state = payload.get("account_state")
    if not isinstance(account_state, dict):
        raise StreamValidationError("Trading-state snapshot account_state must be an object.")
    for field in ("balance", "equity", "used_margin"):
        value = account_state.get(field)
        if not isinstance(value, str) or not re.fullmatch(r"^[+-]?[0-9]+(?:\.[0-9]+)?$", value):
            raise StreamValidationError(f"Trading-state snapshot account_state {field} is invalid.")
        try:
            amount = Decimal(value)
        except InvalidOperation:
            raise StreamValidationError(f"Trading-state snapshot account_state {field} is invalid.") from None
        if not amount.is_finite() or (field == "used_margin" and amount < 0):
            raise StreamValidationError(f"Trading-state snapshot account_state {field} is invalid.")
    return {"event_type": "trading_state_snapshot", "payload": dict(payload)}


def validate_transaction_event(message: object) -> dict:
    """Validate the outer envelope; domain changes require schema-specific handling."""
    if not isinstance(message, dict) or message.get("event_type") != "transaction_event":
        raise StreamValidationError("Message is not a transaction event.")
    payload = message.get("payload")
    if not isinstance(payload, dict):
        raise StreamValidationError("Transaction event payload is missing.")
    for key in ("operation_id",):
        value = message.get(key)
        if value is not None and (not isinstance(value, str) or not re.fullmatch(r"[1-9][0-9]{0,19}", value)):
            raise StreamValidationError(f"Transaction event {key} is invalid.")
    request_id = message.get("client_request_id")
    if request_id is not None and (
        not isinstance(request_id, str)
        or not re.fullmatch(r"[A-Za-z0-9._~-]{5,128}", request_id)
    ):
        raise StreamValidationError("Transaction event client_request_id is invalid.")
    status = message.get("status")
    if status is not None and status not in {"success", "rejected", "failed"}:
        raise StreamValidationError("Transaction event status is invalid.")
    # Preserve correlation/status metadata. An event is a delta, never a full snapshot.
    result = dict(message)
    result["payload"] = dict(payload)
    return result



def extract_confirmed_open_fill(
    event: object,
    ack: object,
    *,
    expected_instrument: str,
    expected_side: str,
    expected_volume: str,
) -> dict:
    """Extract a confirmed open-position proof from one correlated Exness event.

    A successful event envelope alone is not a fill. The event must correlate
    to the saved ACK and contain exactly one matching open position at the
    exact requested volume. Ambiguous or partial results fail closed.
    """
    if not isinstance(event, dict) or event.get("event_type") != "transaction_event":
        raise StreamValidationError("A transaction event is required for fill confirmation.")
    if event.get("status") != "success" or not transaction_matches_ack(event, ack):
        raise StreamValidationError("Transaction event is not a successful match for this ACK.")
    if (not isinstance(expected_instrument, str)
            or not _INSTRUMENT.fullmatch(expected_instrument)
            or expected_side not in {"buy", "sell"}):
        raise StreamValidationError("Expected position instrument or side is invalid.")
    try:
        requested_volume = Decimal(expected_volume)
    except (InvalidOperation, TypeError):
        raise StreamValidationError("Expected position volume is invalid.") from None
    if not requested_volume.is_finite() or requested_volume <= 0:
        raise StreamValidationError("Expected position volume must be positive.")

    payload = event.get("payload")
    positions = payload.get("positions") if isinstance(payload, dict) else None
    if not isinstance(positions, list):
        raise StreamValidationError("Transaction event contains no position changes.")
    # Count every open position for this instrument and side, not only those
    # whose volume happens to match. An extra partial/duplicate position makes
    # the transaction ambiguous and must not be silently ignored.
    candidates = [
        position for position in positions
        if isinstance(position, dict)
        and position.get("instrument") == expected_instrument
        and position.get("direction") == expected_side
        and position.get("state") == "open"
    ]
    if len(candidates) != 1:
        raise StreamValidationError(
            "Transaction event does not prove exactly one open position for this instrument and side."
        )
    position = candidates[0]
    position_id = position.get("position_id")
    filled_volume = position.get("volume")
    try:
        parsed_volume = Decimal(filled_volume) if isinstance(filled_volume, str) else Decimal("NaN")
    except InvalidOperation:
        parsed_volume = Decimal("NaN")
    if (not isinstance(position_id, str)
            or not re.fullmatch(r"[1-9][0-9]{0,19}", position_id)
            or not parsed_volume.is_finite()
            or parsed_volume != requested_volume):
        raise StreamValidationError(
            "Transaction event does not prove the exact requested full-volume open position."
        )
    operation_id = event.get("operation_id")
    request_id = event.get("client_request_id")
    return {
        "operation_id": operation_id,
        "client_request_id": request_id,
        "position_id": position_id,
        "filled_volume": filled_volume,
        "confirmed": True,
    }


def transaction_matches_ack(event: object, ack: object) -> bool:
    """Match a final transaction delta to its ACK using operation or idempotency ID."""
    if not isinstance(event, dict) or event.get("event_type") != "transaction_event":
        return False
    if not isinstance(ack, dict):
        return False
    operation_id = ack.get("operation_id")
    request_id = ack.get("client_request_id")
    event_operation_id = event.get("operation_id")
    event_request_id = event.get("client_request_id")

    # If both sides supply a correlation field, a disagreement in either one
    # invalidates the match. Do not accept a matching operation ID while
    # silently ignoring a conflicting idempotency/request ID.
    if (isinstance(operation_id, str) and isinstance(event_operation_id, str)
            and operation_id != event_operation_id):
        return False
    if (isinstance(request_id, str) and isinstance(event_request_id, str)
            and request_id != event_request_id):
        return False

    operation_matches = (
        isinstance(operation_id, str) and event_operation_id == operation_id
    )
    request_matches = (
        isinstance(request_id, str) and event_request_id == request_id
    )
    return operation_matches or request_matches
