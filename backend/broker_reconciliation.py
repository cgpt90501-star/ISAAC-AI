"""Strict reconciliation of Exness signed trading snapshots."""
from __future__ import annotations

import re
import time
import hashlib
import json

from exness_api.stream_validation import StreamValidationError, validate_trading_state_snapshot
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
    try:
        validated = validate_trading_state_snapshot({
            "event_type": "trading_state_snapshot", "payload": payload,
        })
    except StreamValidationError:
        raise BrokerReconciliationError("Broker trading snapshot failed schema validation.") from None
    return validated["payload"]["positions"], validated["payload"]["orders"]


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


def extract_position_remaining(response, position_id, *, checked_at_ms, now_ms):
    """Return the broker's actual remaining volume and attached protection."""
    if not isinstance(position_id, str) or not _POSITION_ID.fullmatch(position_id):
        raise BrokerReconciliationError("Position identifier is invalid.")
    _freshness(checked_at_ms, now_ms)
    positions, orders = _snapshot_payload(response)
    matches = [
        item for item in positions
        if item.get("position_id") == position_id
        and item.get("instrument") == "EURUSD"
        and item.get("state") == "open"
    ]
    if len(matches) != 1:
        raise BrokerReconciliationError("The remaining broker position was not found uniquely.")
    volume = matches[0].get("volume")
    try:
        parsed_volume = Decimal(str(volume))
    except (InvalidOperation, TypeError, ValueError):
        raise BrokerReconciliationError("Broker remaining volume is missing or malformed.") from None
    if not parsed_volume.is_finite() or parsed_volume <= 0:
        raise BrokerReconciliationError("Broker remaining volume must be positive and finite.")
    active = [
        item for item in orders
        if item.get("order_type") == "sltp"
        and item.get("state") == "placed"
        and item.get("position_id") == position_id
        and isinstance(item.get("order_id"), str)
        and _ORDER_ID.fullmatch(item.get("order_id"))
    ]
    stop_orders = []
    target_orders = []
    for item in active:
        for field, destination in (("stop_loss_price", stop_orders),
                                   ("take_profit_price", target_orders)):
            value = item.get(field)
            try:
                price = Decimal(str(value))
            except (InvalidOperation, TypeError, ValueError):
                continue
            if price.is_finite() and price > 0:
                destination.append((item, format(price, "f")))
    if len(stop_orders) != 1 or len(target_orders) != 1:
        raise BrokerReconciliationError("Unique active SL and TP protection could not be proven.")
    return {
        "source": "EXNESS_SIGNED_TRADING_SNAPSHOT",
        "checked_at_ms": checked_at_ms,
        "position_id": position_id,
        "position_present": True,
        "remaining_volume": format(parsed_volume, "f"),
        "stop_loss": True,
        "take_profit": True,
        "stop_loss_price": stop_orders[0][1],
        "take_profit_price": target_orders[0][1],
    }



class ExnessBrokerSnapshotVerifier:
    """Concrete verifier backed by the signed Exness read-only client."""

    def __init__(self, read_only_client, *, clock_ms=None):
        if not callable(getattr(read_only_client, "read_trading_snapshot", None)):
            raise ValueError("A signed Exness read-only trading snapshot client is required.")
        self.read_only_client = read_only_client
        self.clock_ms = clock_ms or (lambda: time.time_ns() // 1_000_000)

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

    async def verify_remaining(self, position_id, _transaction_event):
        response, checked_at = await self._read()
        return extract_position_remaining(
            response, position_id,
            checked_at_ms=checked_at, now_ms=self.clock_ms(),
        )

    async def verify_closed(self, position_id, _transaction_event):
        response, checked_at = await self._read()
        absent = extract_position_closed(
            response, position_id,
            checked_at_ms=checked_at, now_ms=self.clock_ms(),
        )
        from datetime import datetime, timedelta, timezone
        from decimal import Decimal, InvalidOperation
        read_deals = getattr(self.read_only_client, "read_deals_history", None)
        read_account = getattr(self.read_only_client, "read_account", None)
        if not callable(read_deals) or not callable(read_account):
            raise BrokerReconciliationError(
                "Signed deal history is required to verify final realized P&L."
            )
        account = await read_account()
        settings = account.get("settings") if isinstance(account, dict) else None
        currency = settings.get("currency") if isinstance(settings, dict) else None
        if (not isinstance(account, dict) or account.get("is_demo") is not True
                or not isinstance(currency, str) or not currency):
            raise BrokerReconciliationError("DEMO account currency could not be verified.")
        now_dt = datetime.now(timezone.utc)
        opened_at_ms = (_transaction_event.get("opened_at_ms")
                        if isinstance(_transaction_event, dict) else None)
        if (not isinstance(opened_at_ms, int) or isinstance(opened_at_ms, bool)
                or opened_at_ms <= 0):
            raise BrokerReconciliationError(
                "The durable broker-confirmed opening timestamp is required for deal-history reconciliation."
            )
        # Include a one-minute guard before the durable fill timestamp so the
        # opening deal is not lost to event/ledger clock ordering.
        from_dt = datetime.fromtimestamp(
            max(0, opened_at_ms - 60_000) / 1000.0, tz=timezone.utc,
        )
        # Omit "to" so Exness applies its own current server time; local clock
        # skew must not turn a just-created closing deal into a future-range error.
        history = await read_deals(
            from_time=from_dt.isoformat(timespec="milliseconds").replace("+00:00", "Z"),
            instrument="EURUSD", limit=200,
        )
        items = history.get("items") if isinstance(history, dict) else None
        if (not isinstance(items, list) or history.get("next_cursor")
                or history.get("has_more") is True):
            raise BrokerReconciliationError(
                "Deal history is missing, incomplete or requires pagination."
            )
        related = []
        for item in items:
            deal = item.get("deal") if isinstance(item, dict) else None
            if (isinstance(deal, dict)
                    and str(deal.get("position_id", "")) == position_id
                    and deal.get("instrument") == "EURUSD"):
                related.append((item, deal))
        opens = [pair for pair in related if pair[1].get("type") == "open"]
        closes = [pair for pair in related if pair[1].get("type") == "close"]
        if not opens or not closes:
            raise BrokerReconciliationError(
                "Seven-day signed deal history does not prove both this position's opening and closing."
            )
        net = Decimal("0")
        close_times = []
        for item, deal in related:
            profit = deal.get("profit")
            if isinstance(profit, dict):
                if profit.get("currency") not in (None, currency):
                    raise BrokerReconciliationError("Position deal profit currency does not match the DEMO account.")
                amount = profit.get("amount", "0")
            else:
                amount = "0"
            for value in (amount, deal.get("commission", "0"), deal.get("swap", "0")):
                try:
                    parsed = Decimal(str(value))
                except (InvalidOperation, TypeError, ValueError):
                    raise BrokerReconciliationError("Position deal contains malformed realized P&L.") from None
                if not parsed.is_finite():
                    raise BrokerReconciliationError("Position deal contains non-finite realized P&L.")
                net += parsed
            if deal.get("type") == "close":
                stamp = item.get("event_time") or deal.get("create_time")
                if not isinstance(stamp, str):
                    raise BrokerReconciliationError("Closing deal timestamp is missing.")
                try:
                    parsed_time = datetime.fromisoformat(stamp.replace("Z", "+00:00"))
                    if parsed_time.tzinfo is None:
                        raise ValueError
                    close_times.append(int(parsed_time.astimezone(timezone.utc).timestamp() * 1000))
                except (ValueError, OverflowError, OSError):
                    raise BrokerReconciliationError("Closing deal timestamp is invalid.") from None
        if not close_times or max(close_times) <= 0:
            raise BrokerReconciliationError("A valid final closing-deal timestamp is required.")
        return {
            **absent,
            "realized_profit": format(net, "f"),
            "realized_profit_scope": "POSITION_LIFETIME_NET",
            "closed_at_ms": max(close_times),
            "deal_history_source": "EXNESS_SIGNED_DEAL_HISTORY",
        }



class DurableSnapshotReconciler:
    """Persist a verified initial stream/REST snapshot match before stream readiness.

    The receipt stores a digest and bounded metadata, never credentials or the
    full account snapshot. It is intentionally not a DEMO-account authorization:
    the trusted DEMO preflight must independently verify account identity.
    """

    def __init__(self, journal, *, clock_ms=None):
        if not callable(getattr(journal, "create_intent", None)) or not callable(
            getattr(journal, "append_event", None)
        ):
            raise ValueError("A durable execution journal is required.")
        self.journal = journal
        self.clock_ms = clock_ms or (lambda: time.time_ns() // 1_000_000)

    async def __call__(self, stream_event, rest_snapshot):
        import inspect

        try:
            stream = validate_trading_state_snapshot(stream_event)
            # connect_reconciled_transaction_stream passes the already
            # validated {event_type, payload} envelope; direct callers may
            # provide the raw REST payload. Accept both without double-wrapping.
            rest_event = (
                rest_snapshot
                if isinstance(rest_snapshot, dict)
                and rest_snapshot.get("event_type") == "trading_state_snapshot"
                else {"event_type": "trading_state_snapshot", "payload": rest_snapshot}
            )
            rest = validate_trading_state_snapshot(rest_event)
        except StreamValidationError:
            raise BrokerReconciliationError(
                "Initial broker snapshot failed strict validation."
            ) from None

        stream_json = json.dumps(stream["payload"], sort_keys=True, separators=(",", ":"))
        rest_json = json.dumps(rest["payload"], sort_keys=True, separators=(",", ":"))
        if stream_json != rest_json:
            raise BrokerReconciliationError(
                "Stream and REST snapshots disagree; durable reconciliation refused."
            )

        checked_at = self.clock_ms()
        if (not isinstance(checked_at, int) or isinstance(checked_at, bool)
                or checked_at <= 0):
            raise BrokerReconciliationError("Reconciliation clock is invalid.")

        digest = hashlib.sha256(rest_json.encode("utf-8")).hexdigest()
        suffix = digest[:32]
        intent_id = f"recon-{suffix}"
        idempotency_key = f"recon-key-{suffix}"
        event_id = f"recon-event-{suffix}"
        payload = rest["payload"]
        metadata = {
            "kind": "INITIAL_BROKER_SNAPSHOT_RECONCILIATION",
            "snapshot_sha256": digest,
            "checked_at_ms": checked_at,
            "positions_count": len(payload["positions"]),
            "orders_count": len(payload["orders"]),
        }
        try:
            created = self.journal.create_intent(
                intent_id, "EURUSD", "DEMO", idempotency_key, metadata,
            )
            if inspect.isawaitable(created):
                await created
            recorded = self.journal.append_event(
                event_id, intent_id, "RECONCILIATION", {
                    **metadata,
                    "stream_rest_match": True,
                    "account_state_present": isinstance(payload.get("account_state"), dict),
                },
            )
            if inspect.isawaitable(recorded):
                recorded = await recorded
            if not isinstance(recorded, dict) or recorded.get("event_id") != event_id:
                raise BrokerReconciliationError(
                    "Durable reconciliation receipt was not confirmed."
                )
        except BrokerReconciliationError:
            raise
        except Exception:
            raise BrokerReconciliationError(
                "Durable reconciliation receipt could not be written."
            ) from None
        return True
