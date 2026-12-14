"""Strict reconciliation of Exness signed trading snapshots."""
from __future__ import annotations

import re
from decimal import Decimal, InvalidOperation


_POSITION_ID = re.compile(r"^[1-9][0-9]{0,19}$")
_ORDER_ID = re.compile(r"^[1-9][0-9]{0,19}$")


class BrokerReconciliationError(ValueError):
    """A broker snapshot cannot prove the requested position state."""


def _same_price(value, expected):
    if not isinstance(value, str) or not isinstance(expected, str):
        return False
    try:
        left, right = Decimal(value), Decimal(expected)
    except InvalidOperation:
        return False
    return left.is_finite() and right.is_finite() and left == right


def _snapshot_payload(response):
    if (not isinstance(response, dict)
            or response.get("source") != "EXNESS_SIGNED_READ_ONLY"):
        raise BrokerReconciliationError("A signed Exness read-only snapshot is required.")
    payload = response.get("snapshot")
    if not isinstance(payload, dict):
        raise BrokerReconciliationError("Broker trading snapshot payload is missing.")
    positions, orders = payload.get("positions"), payload.get("orders")
    account_state = payload.get("account_state")
    if (not isinstance(positions, list) or any(not isinstance(x, dict) for x in positions)
            or not isinstance(orders, list) or any(not isinstance(x, dict) for x in orders)
            or not isinstance(account_state, dict)):
        raise BrokerReconciliationError("Broker snapshot orders, positions or account state are malformed.")
    return positions, orders


def _freshness(checked_at_ms, now_ms):
    if (not isinstance(checked_at_ms, int) or isinstance(checked_at_ms, bool)
            or not isinstance(now_ms, int) or isinstance(now_ms, bool)
            or checked_at_ms <= 0 or now_ms < checked_at_ms
            or now_ms - checked_at_ms > 10_000):
        raise BrokerReconciliationError("Broker snapshot is stale or has an invalid timestamp.")


def extract_position_protection(response, position_id, *, expected_instrument,
                                expected_stop_loss, expected_take_profit,
                                checked_at_ms, now_ms):
    """Require one open position and unique active SL/TP order evidence for it.

    Exness may represent both protective prices on one SLTP order or on
    separate SLTP orders. Both forms are accepted only when every price and
    order is tied to the exact open position.
    """
    if not isinstance(position_id, str) or not _POSITION_ID.fullmatch(position_id):
        raise BrokerReconciliationError("Position identifier is invalid.")
    _freshness(checked_at_ms, now_ms)
    positions, orders = _snapshot_payload(response)
    matches = [
        item for item in positions
        if item.get("position_id") == position_id
        and item.get("instrument") == expected_instrument
        and item.get("state") == "open"
    ]
    if len(matches) != 1:
        raise BrokerReconciliationError("The exact open broker position was not found uniquely.")

    active_sltp = [
        item for item in orders
        if item.get("order_type") == "sltp"
        and item.get("state") == "placed"
        and item.get("position_id") == position_id
        and isinstance(item.get("order_id"), str)
        and _ORDER_ID.fullmatch(item.get("order_id"))
    ]
    sl_matches = [
        item for item in active_sltp
        if _same_price(item.get("stop_loss_price"), expected_stop_loss)
    ]
    tp_matches = [
        item for item in active_sltp
        if _same_price(item.get("take_profit_price"), expected_take_profit)
    ]
    if len(sl_matches) != 1 or len(tp_matches) != 1:
        raise BrokerReconciliationError(
            "Broker snapshot does not prove unique matching stop-loss and take-profit orders."
        )
    return {
        "source": "EXNESS_SIGNED_TRADING_SNAPSHOT",
        "checked_at_ms": checked_at_ms,
        "position_id": position_id,
        "stop_loss": True,
        "take_profit": True,
        "stop_loss_order_id": sl_matches[0]["order_id"],
        "take_profit_order_id": tp_matches[0]["order_id"],
        "stop_loss_price": expected_stop_loss,
        "take_profit_price": expected_take_profit,
    }


def extract_position_closed(response, position_id, *, checked_at_ms, now_ms):
    """Confirm a full close only when the fresh signed snapshot has no open ID."""
    if not isinstance(position_id, str) or not _POSITION_ID.fullmatch(position_id):
        raise BrokerReconciliationError("Position identifier is invalid.")
    _freshness(checked_at_ms, now_ms)
    positions, _orders = _snapshot_payload(response)
    still_open = [
        item for item in positions
        if item.get("position_id") == position_id and item.get("state") == "open"
    ]
    if still_open:
        raise BrokerReconciliationError("Broker snapshot still contains the open position.")
    return {
        "source": "EXNESS_SIGNED_TRADING_SNAPSHOT",
        "checked_at_ms": checked_at_ms,
        "position_id": position_id,
        "position_absent": True,
    }



class ExnessBrokerSnapshotVerifier:
    """Concrete verifier backed by the signed Exness read-only client."""

    def __init__(self, read_only_client, *, clock_ms=None):
        if not callable(getattr(read_only_client, "read_trading_snapshot", None)):
            raise ValueError("A signed Exness read-only trading snapshot client is required.")
        self.read_only_client = read_only_client
        self.clock_ms = clock_ms or (lambda: __import__("time").time_ns() // 1_000_000)

    async def _read(self):
        snapshot = await self.read_only_client.read_trading_snapshot()
        if not isinstance(snapshot, dict):
            raise BrokerReconciliationError("Exness returned an invalid trading snapshot.")
        return {"source": "EXNESS_SIGNED_READ_ONLY", "snapshot": snapshot}, self.clock_ms()

    async def verify_protection(self, position_id, intent):
        response, checked_at = await self._read()
        return extract_position_protection(
            response, position_id,
            expected_instrument=intent.get("instrument"),
            expected_stop_loss=intent.get("stop_loss_price"),
            expected_take_profit=intent.get("take_profit_price"),
            checked_at_ms=checked_at, now_ms=self.clock_ms(),
        )

    async def verify_closed(self, position_id, _transaction_event):
        response, checked_at = await self._read()
        return extract_position_closed(
            response, position_id,
            checked_at_ms=checked_at, now_ms=self.clock_ms(),
        )
