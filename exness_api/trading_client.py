"""Fail-closed Exness trading transport for an operator-bound DEMO account.

This client is backend-only. Exness account details include the authoritative
``is_demo`` flag; every mutation requires that flag to be exactly True as well
as an operator-maintained EXN_DEMO_ACCOUNT_ID allowlist match. A mandatory
preflight callback must independently approve each order. Missing binding,
verified DEMO status, or preflight means no mutation is sent. Never package
credentials in the Android application.
"""
from __future__ import annotations

import base64
import hashlib
import json
import os
import re
import time
from decimal import Decimal, InvalidOperation
from typing import Callable
from urllib.parse import urlencode

from exness_api.read_only_client import ExnessApiError, _https_transport, _b64url
from exness_api.market_data import ExnessMarketData, MarketDataValidationError
from exness_api.stream_validation import validate_trading_state_snapshot


_ID = re.compile(r"^[1-9][0-9]{0,19}$")
_IDEMPOTENCY = re.compile(r"^[A-Za-z0-9._~-]{5,128}$")
_INSTRUMENT = re.compile(r"^[A-Za-z0-9._-]{1,11}$")
_POSITIVE_DECIMAL = re.compile(r"^[+]?(?:(?:0*[1-9][0-9]*)(?:\.[0-9]+)?|0+\.[0-9]*[1-9][0-9]*)$")


class TradingDisabled(ExnessApiError):
    """Trading is disabled because a required independent safety gate is absent."""


def signed_request_headers(api_key, private_key, method, path, body=b"",
                           idempotency_key="", timestamp_ms=None, user_agent="ISAAC-AI-Exness-Demo-Only/1.0"):
    """Sign the exact method, path, body hash and idempotency key per Exness."""
    method = method.upper()
    if method not in {"GET", "POST", "PATCH", "DELETE"}:
        raise ValueError("Unsupported Exness request method.")
    if not isinstance(path, str) or not path.startswith("/") or "#" in path:
        raise ValueError("A request path beginning with / is required.")
    if not isinstance(body, bytes):
        raise TypeError("Signed request body must be bytes.")
    if method == "GET":
        if idempotency_key:
            raise ValueError("Signed GET requests require an empty idempotency key.")
    elif not _IDEMPOTENCY.fullmatch(idempotency_key):
        raise ValueError("Mutating requests require a valid idempotency key.")
    timestamp = timestamp_ms if timestamp_ms is not None else time.time_ns() // 1_000_000
    if not isinstance(timestamp, int) or timestamp <= 0:
        raise ValueError("Timestamp must be a positive Unix millisecond integer.")
    payload = json.dumps({
        "api_key": api_key,
        "idempotency_key": idempotency_key,
        "timestamp": timestamp,
        "sign_version": 1,
        "method": method,
        "path": path,
        "body_hash": _b64url(hashlib.sha256(body).digest()),
    }, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    headers = {
        "User-Agent": user_agent,
        "Accept": "application/json",
        "EXN-API-KEY": api_key,
        "EXN-IDEMPOTENCY-KEY": idempotency_key,
        "EXN-TIMESTAMP": str(timestamp),
        "EXN-SIGN-VERSION": "1",
        "EXN-DATA": _b64url(payload),
        "EXN-SIGN": _b64url(private_key.sign(payload)),
    }
    if body:
        headers["Content-Type"] = "application/json"
    return headers


class ExnessTradingClient:
    """Broker mutations with explicit demo binding and mandatory preflight."""

    def __init__(self, read_client, *, demo_account_id=None,
                 preflight: Callable[[dict], bool] | None = None,
                 transport=_https_transport):
        self.client = read_client
        self.demo_account_id = (demo_account_id if demo_account_id is not None
                                else os.environ.get("EXN_DEMO_ACCOUNT_ID", ""))
        self.preflight = preflight
        self.transport = transport

    def _assert_demo_binding(self):
        account_id = self.client.config.account_id
        if (not isinstance(self.demo_account_id, str)
                or not _ID.fullmatch(self.demo_account_id)
                or self.demo_account_id != account_id):
            raise TradingDisabled(
                "No matching operator-confirmed DEMO account binding; no trading request was sent."
            )

    def _assert_account_trading_allowed(self, action):
        try:
            account = self.client.read_account()
            settings = account.get("settings")
            # The configured DEMO ID is only an operator allowlist. It is
            # not proof of the broker account's actual environment. Require
            # Exness' authoritative is_demo flag before every mutation so a
            # mistaken binding can never route an order to a REAL account.
            if (account.get("account_id") != self.client.config.account_id
                    or account.get("is_demo") is not True
                    or not isinstance(settings, dict)):
                raise TradingDisabled(
                    "Broker account identity, DEMO status or settings could not be verified."
                )
            if settings.get("trade_mode") != "enabled":
                raise TradingDisabled("Broker account trading is disabled.")
            status = settings.get("account_status")
            if action in {"open", "modify"} and status != "active":
                raise TradingDisabled("Broker account is not active for opening/modifying trades.")
            if action == "close" and status not in {"active", "close_only"}:
                raise TradingDisabled("Broker account status does not permit closing trades.")
            if action == "cancel" and status not in {"active", "close_only"}:
                raise TradingDisabled("Broker account status does not permit order cancellation.")
        except TradingDisabled:
            raise
        except Exception:
            raise TradingDisabled("Broker account state could not be verified; no mutation was sent.") from None

    def _assert_preflight(self, intent):
        if not callable(self.preflight):
            raise TradingDisabled("Independent strategy/risk preflight is not connected.")
        try:
            approved = self.preflight(dict(intent))
        except Exception:
            raise TradingDisabled("Trading preflight failed; no request was sent.") from None
        if approved is not True:
            raise TradingDisabled("Trading preflight did not approve this intent.")

    def _request_json(self, method, path, *, payload=None, idempotency_key=""):
        host = self.client._access_point or self.client.discover_access_point()
        body = b"" if payload is None else json.dumps(
            payload, separators=(",", ":"), ensure_ascii=False
        ).encode("utf-8")
        headers = signed_request_headers(
            self.client.config.api_key, self.client.config.private_key,
            method, path, body, idempotency_key,
            user_agent="ISAAC-AI-Exness-Demo-Only/1.0",
        )
        try:
            raw = self.transport(
                method, host + path, headers, body if payload is not None else None,
                self.client.config.timeout_seconds,
            )
            value = json.loads(raw.decode("utf-8"))
        except ExnessApiError:
            raise
        except Exception:
            raise ExnessApiError(
                "Exness trading request failed or returned invalid JSON; reconcile before retrying."
            ) from None
        if not isinstance(value, dict):
            raise ExnessApiError("Exness returned an unexpected trading response.")
        return value

    def read_snapshot(self):
        account = self.client.config.account_id
        result = self._request_json(
            "GET", f"/v1/trading/accounts/{account}/snapshot"
        )
        payload = result.get("payload", result)
        return validate_trading_state_snapshot({
            "event_type": "trading_state_snapshot", "payload": payload
        })

    def reconcile_stream_state(self, stream):
        """Replace uncertain local state with a fresh, validated REST snapshot."""
        if getattr(stream, "last_stream_kind", None) != "events":
            raise TradingDisabled("A prior events subscription is required for reconciliation.")
        snapshot = self.read_snapshot()
        stream.mark_reconciled(snapshot)
        if not getattr(stream, "ready_for_strategy", False):
            raise TradingDisabled("Stream did not accept the fresh broker snapshot.")
        return snapshot

    def reconnect_and_reconcile_events(self, stream, *, attempts=5,
                                       base_delay_seconds=0.5, sleep=time.sleep):
        """Reconnect/resubscribe, then reconcile from the broker's REST snapshot."""
        def reconcile(_websocket_snapshot):
            try:
                self.reconcile_stream_state(stream)
                return True
            except Exception:
                return False
        return stream.reconnect_events(
            reconcile=reconcile, attempts=attempts,
            base_delay_seconds=base_delay_seconds, sleep=sleep,
        )

    def read_operation_status(self, operation_id):
        if not isinstance(operation_id, str) or not _ID.fullmatch(operation_id):
            raise ValueError("Operation ID must be a positive decimal identifier.")
        account = self.client.config.account_id
        result = self._request_json(
            "GET", f"/v1/trading/accounts/{account}/operations/{operation_id}"
        )
        if (result.get("operation_id") != operation_id
                or result.get("status") not in {"pending", "confirmed", "rejected", "failed"}):
            raise ExnessApiError("Exness operation status response is malformed.")
        return result

    def _validate_market_order(self, intent):
        if not isinstance(intent, dict) or intent.get("instrument") != "EURUSD":
            raise TradingDisabled("Only the approved EURUSD instrument is permitted.")
        if intent.get("side") not in {"buy", "sell"}:
            raise ValueError("Position side must be buy or sell.")
        volume = intent.get("volume")
        if not isinstance(volume, str) or not _POSITIVE_DECIMAL.fullmatch(volume):
            raise ValueError("Volume must be a positive decimal string.")
        for field in ("stop_loss_price", "take_profit_price"):
            value = intent.get(field)
            if not isinstance(value, str) or not _POSITIVE_DECIMAL.fullmatch(value):
                raise ValueError("A valid stop-loss and take-profit price are mandatory.")
        conditions = ExnessMarketData(self.client).read_instrument_conditions("EURUSD")
        if conditions.get("trade_mode") != "enabled":
            raise TradingDisabled("Broker reports EURUSD trading disabled.")
        try:
            v, minimum, maximum, step = (
                Decimal(volume), Decimal(conditions["volume_min"]),
                Decimal(conditions["volume_max"]), Decimal(conditions["volume_step"])
            )
        except (KeyError, InvalidOperation):
            raise TradingDisabled("Complete broker volume conditions are unavailable.") from None
        if v < minimum or v > maximum or (v - minimum) % step != 0:
            raise TradingDisabled("Requested volume does not match broker min/max/step.")
        digits = conditions["point_digits"]
        for field in ("stop_loss_price", "take_profit_price"):
            price = intent[field]
            if len(price.partition(".")[2]) > digits:
                raise ValueError("Price precision exceeds the broker instrument specification.")
        return conditions

    def open_position(self, *, side, volume, stop_loss_price, take_profit_price,
                      idempotency_key, comment="ISAAC-AI DEMO"):
        self._assert_demo_binding()
        self._assert_account_trading_allowed("open")
        intent = {
            "instrument": "EURUSD", "side": side, "volume": volume,
            "stop_loss_price": stop_loss_price,
            "take_profit_price": take_profit_price,
        }
        self._assert_preflight(intent)
        self._validate_market_order(intent)
        payload = {**intent, "comment": comment}
        account = self.client.config.account_id
        result = self._request_json(
            "POST", f"/v1/trading/accounts/{account}/positions",
            payload=payload, idempotency_key=idempotency_key,
        )
        return self._validate_ack(result, idempotency_key)

    def modify_order(self, *, order_id, idempotency_key, price=None,
                     stop_loss_price=None, take_profit_price=None, comment=None):
        self._assert_demo_binding()
        self._assert_account_trading_allowed("modify")
        if not isinstance(order_id, str) or not _ID.fullmatch(order_id):
            raise ValueError("Order ID must be a positive decimal identifier.")
        payload = {}
        for key, value in (("price", price), ("stop_loss_price", stop_loss_price),
                           ("take_profit_price", take_profit_price)):
            if value is not None:
                if not isinstance(value, str) or not _POSITIVE_DECIMAL.fullmatch(value):
                    raise ValueError(f"{key} must be a positive decimal string.")
                payload[key] = value
        if comment is not None:
            if not isinstance(comment, str) or len(comment) > 64:
                raise ValueError("Comment is invalid.")
            payload["comment"] = comment
        if not any(k in payload for k in ("price", "stop_loss_price", "take_profit_price")):
            raise ValueError("At least one order price or protective level must be supplied.")
        self._assert_preflight({"action": "modify_order", "order_id": order_id, **payload})
        account = self.client.config.account_id
        result = self._request_json(
            "PATCH", f"/v1/trading/accounts/{account}/orders/{order_id}",
            payload=payload, idempotency_key=idempotency_key,
        )
        return self._validate_ack(result, idempotency_key)

    def cancel_order(self, *, order_id, idempotency_key):
        self._assert_demo_binding()
        self._assert_account_trading_allowed("cancel")
        if not isinstance(order_id, str) or not _ID.fullmatch(order_id):
            raise ValueError("Order ID must be a positive decimal identifier.")
        intent = {"action": "cancel_order", "order_id": order_id}
        self._assert_preflight(intent)
        account = self.client.config.account_id
        result = self._request_json(
            "DELETE", f"/v1/trading/accounts/{account}/orders/{order_id}",
            idempotency_key=idempotency_key,
        )
        return self._validate_ack(result, idempotency_key)

    def close_position(self, *, position_id, idempotency_key, volume=None,
                       price=None, deviation=None):
        self._assert_demo_binding()
        self._assert_account_trading_allowed("close")
        if not isinstance(position_id, str) or not _ID.fullmatch(position_id):
            raise ValueError("Position ID must be a positive decimal identifier.")
        query = {}
        if volume is not None:
            if not isinstance(volume, str) or not _POSITIVE_DECIMAL.fullmatch(volume):
                raise ValueError("Partial close volume must be a positive decimal string.")
            query["volume"] = volume
        if price is not None:
            if not isinstance(price, str) or not _POSITIVE_DECIMAL.fullmatch(price):
                raise ValueError("Close price is invalid.")
            query["price"] = price
        if deviation is not None:
            if not isinstance(deviation, str) or not re.fullmatch(r"^[+-]?[0-9]+(?:\.[0-9]+)?$", deviation):
                raise ValueError("Deviation is invalid.")
            if price is None:
                raise ValueError("Deviation is only valid when a requested close price is supplied.")
            query["deviation"] = deviation
        suffix = "?" + urlencode(query) if query else ""
        intent = {"action": "close_position", "position_id": position_id, **query}
        self._assert_preflight(intent)
        account = self.client.config.account_id
        result = self._request_json(
            "DELETE", f"/v1/trading/accounts/{account}/positions/{position_id}{suffix}",
            idempotency_key=idempotency_key,
        )
        return self._validate_ack(result, idempotency_key)

    @staticmethod
    def _validate_ack(result, idempotency_key):
        operation_id = result.get("operation_id")
        if (not isinstance(operation_id, str) or not _ID.fullmatch(operation_id)
                or result.get("status") != "accepted"
                or result.get("client_request_id") != idempotency_key):
            raise ExnessApiError("Exness trading acknowledgement is malformed; reconcile before retrying.")
        return result
