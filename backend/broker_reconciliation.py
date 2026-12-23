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



def _find_deal_history_limits(value):
    """Find only the documented getDealsHistory operation-level limits."""
    if isinstance(value, dict):
        limits = value.get("limits")
        operation = value.get("api_operation_id")
        path = value.get("path")
        if (isinstance(limits, dict)
                and (operation == "getDealsHistory"
                     or (isinstance(path, str) and path.rstrip("/").endswith("/deals")))):
            return limits
        for child in value.values():
            found = _find_deal_history_limits(child)
            if found is not None:
                return found
    elif isinstance(value, list):
        for child in value:
            found = _find_deal_history_limits(child)
            if found is not None:
                return found
    return None


class ExnessBrokerSnapshotVerifier:
    """Concrete verifier backed by the signed Exness read-only client."""

    def __init__(self, read_only_client, *, market_client=None, clock_ms=None):
        if not callable(getattr(read_only_client, "read_trading_snapshot", None)):
            raise ValueError("A signed Exness read-only trading snapshot client is required.")
        self.read_only_client = read_only_client
        if market_client is None:
            from exness_api.async_market_data import AsyncExnessMarketData
            market_client = AsyncExnessMarketData(read_only_client)
        self.market_client = market_client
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
        from datetime import datetime, timezone
        from decimal import Decimal, InvalidOperation
        read_deals = getattr(self.read_only_client, "read_deals_history", None)
        read_account = getattr(self.read_only_client, "read_account", None)
        read_limits = getattr(self.market_client, "read_limits", None)
        if not callable(read_deals) or not callable(read_account) or not callable(read_limits):
            raise BrokerReconciliationError(
                "Signed deal history and current account history limits are required for final P&L reconciliation."
            )
        account = await read_account()
        settings = account.get("settings") if isinstance(account, dict) else None
        currency = settings.get("currency") if isinstance(settings, dict) else None
        if (not isinstance(account, dict) or account.get("is_demo") is not True
                or not isinstance(currency, str) or not currency):
            raise BrokerReconciliationError("DEMO account currency could not be verified.")

        opened_at_ms = (_transaction_event.get("opened_at_ms")
                        if isinstance(_transaction_event, dict) else None)
        if (not isinstance(opened_at_ms, int) or isinstance(opened_at_ms, bool)
                or opened_at_ms <= 0):
            raise BrokerReconciliationError(
                "The durable broker-confirmed opening timestamp is required for deal-history reconciliation."
            )

        limits_response = await read_limits()
        limits = _find_deal_history_limits(limits_response)
        if not isinstance(limits, dict):
            raise BrokerReconciliationError(
                "Exness did not provide current deal-history age and range limits."
            )

        def positive_days(name):
            raw = limits.get(name)
            try:
                value = Decimal(str(raw))
            except (InvalidOperation, TypeError, ValueError):
                value = Decimal(0)
            if (isinstance(raw, bool) or not value.is_finite()
                    or value <= 0 or value != value.to_integral_value()):
                raise BrokerReconciliationError(
                    "Exness deal-history limits are missing or invalid."
                )
            return int(value)

        history_age_days = positive_days("history_age_days")
        history_range_days = positive_days("history_range_days")
        now_ms = self.clock_ms()
        if (not isinstance(now_ms, int) or isinstance(now_ms, bool)
                or now_ms <= 0):
            raise BrokerReconciliationError("The deal-history reconciliation clock is invalid.")
        start_ms = max(0, opened_at_ms - 60_000)
        age_cutoff_ms = now_ms - history_age_days * 86_400_000
        if start_ms < age_cutoff_ms:
            raise BrokerReconciliationError(
                "The position opening is older than Exness' configured deal-history age limit."
            )

        def iso_utc(timestamp_ms):
            return datetime.fromtimestamp(
                timestamp_ms / 1000.0, tz=timezone.utc,
            ).isoformat(timespec="milliseconds").replace("+00:00", "Z")

        history_items = []
        total_pages = 0
        range_ms = history_range_days * 86_400_000

        async def collect_window(window_start_ms, window_end_ms=None):
            nonlocal total_pages
            seen_cursors = set()
            kwargs = {
                "from_time": iso_utc(window_start_ms),
                "instrument": "EURUSD",
                "limit": 200,
            }
            if window_end_ms is not None:
                kwargs["to_time"] = iso_utc(window_end_ms)
            page = await read_deals(**kwargs)
            while True:
                total_pages += 1
                if total_pages > 100:
                    raise BrokerReconciliationError(
                        "Deal history exceeds the safe pagination bound; reconciliation remains required."
                    )
                if not isinstance(page, dict) or not isinstance(page.get("items"), list):
                    raise BrokerReconciliationError(
                        "Signed deal history returned a malformed page."
                    )
                history_items.extend(page["items"])
                if len(history_items) > 20_000:
                    raise BrokerReconciliationError(
                        "Deal history exceeds the safe reconciliation record bound."
                    )
                has_more = page.get("has_more")
                if has_more is not None and not isinstance(has_more, bool):
                    raise BrokerReconciliationError(
                        "Signed deal history pagination metadata is malformed."
                    )
                next_cursor = page.get("next_cursor")
                if next_cursor is None:
                    if has_more is True:
                        raise BrokerReconciliationError(
                            "Deal history reports more pages but omitted its continuation cursor."
                        )
                    break
                if not isinstance(next_cursor, str) or not next_cursor or len(next_cursor) > 8192:
                    raise BrokerReconciliationError(
                        "Signed deal history returned an invalid continuation cursor."
                    )
                if has_more is False:
                    raise BrokerReconciliationError(
                        "Deal history returned a continuation cursor while declaring that no more pages exist."
                    )
                if next_cursor in seen_cursors:
                    raise BrokerReconciliationError(
                        "Signed deal history repeated a continuation cursor."
                    )
                seen_cursors.add(next_cursor)
                page = await read_deals(cursor=next_cursor, limit=200)

        # Split long-lived positions into windows no larger than the current
        # broker limit. The final window omits 'to' so Exness supplies server time.
        window_start_ms = start_ms
        while now_ms - window_start_ms > range_ms:
            window_end_ms = window_start_ms + range_ms
            await collect_window(window_start_ms, window_end_ms)
            window_start_ms = window_end_ms
        await collect_window(window_start_ms)

        related = []
        seen_deal_ids = set()
        previous_event_time = None
        for item in history_items:
            if not isinstance(item, dict) or not isinstance(item.get("event_time"), str):
                raise BrokerReconciliationError("Signed deal history contains a malformed event.")
            deal = item.get("deal")
            if not isinstance(deal, dict):
                raise BrokerReconciliationError("Signed deal history contains a malformed deal record.")
            deal_id = deal.get("deal_id")
            if not isinstance(deal_id, str) or not deal_id or deal_id in seen_deal_ids:
                raise BrokerReconciliationError("Signed deal history contains a missing or duplicate deal ID.")
            seen_deal_ids.add(deal_id)
            try:
                event_time = datetime.fromisoformat(item["event_time"].replace("Z", "+00:00"))
                if event_time.tzinfo is None:
                    raise ValueError
            except (ValueError, OverflowError, OSError):
                raise BrokerReconciliationError("Signed deal history event timestamp is invalid.") from None
            if previous_event_time is not None and event_time < previous_event_time:
                raise BrokerReconciliationError("Signed deal history pages are not in chronological order.")
            previous_event_time = event_time
            if str(deal.get("position_id", "")) == position_id:
                instrument = deal.get("instrument")
                if instrument not in (None, "EURUSD"):
                    raise BrokerReconciliationError("A related position deal reports a different instrument.")
                related.append((item, deal))
        opens = [pair for pair in related if pair[1].get("type") == "open"]
        closes = [pair for pair in related if pair[1].get("type") == "close"]
        if not opens or not closes:
            raise BrokerReconciliationError(
                "Signed deal history does not prove both this position's opening and closing."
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
                try:
                    parsed_time = datetime.fromisoformat(stamp.replace("Z", "+00:00"))
                    if parsed_time.tzinfo is None:
                        raise ValueError
                    close_times.append(int(parsed_time.astimezone(timezone.utc).timestamp() * 1000))
                except (ValueError, AttributeError, OverflowError, OSError):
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
