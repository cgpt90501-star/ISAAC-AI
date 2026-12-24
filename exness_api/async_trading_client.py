"""Async, fail-closed Exness DEMO trading adapter for the trusted Worker.

This adapter is intentionally not wired to an HTTP route. It provides the
signed broker boundary needed for later, separately reviewed journal and
strategy integration. Every mutation requires broker-confirmed DEMO identity,
active account permissions, exact operator allowlist binding, a mandatory
independent preflight, valid broker volume conditions and idempotency.
"""
from __future__ import annotations

import inspect
import json
import re
from decimal import Decimal, InvalidOperation
from typing import Awaitable, Callable
from urllib.parse import urlencode

from exness_api.async_market_data import AsyncExnessMarketData
from exness_api.read_only_client import ExnessApiError
from exness_api.webcrypto_signing import async_signed_request_headers


_ID = re.compile(r"^[1-9][0-9]{0,19}$")
_IDEMPOTENCY = re.compile(r"^[A-Za-z0-9._~-]{5,128}$")
_POSITIVE_DECIMAL = re.compile(
    r"^[+]?(?:(?:0*[1-9][0-9]*)(?:\.[0-9]+)?|0+\.[0-9]*[1-9][0-9]*)$"
)


class AsyncTradingDisabled(ExnessApiError):
    """A mandatory DEMO execution safety gate did not pass."""


class AsyncExnessTradingClient:
    """Async Exness mutation boundary; backend-only and not route-enabled."""

    def __init__(
        self,
        read_client,
        *,
        demo_account_id: str,
        preflight: Callable[[dict], bool | Awaitable[bool]] | None = None,
        transport=None,
    ):
        self.client = read_client
        self.demo_account_id = demo_account_id
        self.preflight = preflight
        self.transport = transport or read_client._transport
        self._connection_account: dict | None = None
        self._connection_conditions: dict | None = None

    async def verify_demo_connection(self) -> dict:
        """Perform the one-time DEMO/account/instrument preflight for this runtime.

        The verified result is reused by mutations in this client instance. A
        broker transport/API failure invalidates it; callers must reconnect
        before another mutation. This deliberately avoids repeating the same
        account and EURUSD-conditions reads before every order.
        """
        account_id = self.client.config.account_id
        if (not isinstance(self.demo_account_id, str)
                or not _ID.fullmatch(self.demo_account_id)
                or self.demo_account_id != account_id):
            raise AsyncTradingDisabled(
                "No matching operator-confirmed DEMO account binding; no request was sent."
            )
        try:
            account = await self.client.read_account()
            settings = account.get("settings") if isinstance(account, dict) else None
            if (not isinstance(account, dict)
                    or str(account.get("account_id", "")) != account_id
                    or account.get("is_demo") is not True
                    or not isinstance(settings, dict)
                    or settings.get("trade_mode") != "enabled"
                    or settings.get("account_status") != "active"):
                raise AsyncTradingDisabled(
                    "Broker account identity, DEMO status or trading permission could not be verified."
                )
            market = AsyncExnessMarketData(self.client)
            instruments = await market.read_instruments()
            if not isinstance(instruments, list) or "EURUSD" not in instruments:
                raise AsyncTradingDisabled("EURUSD is not enabled on the verified DEMO account.")
            conditions = await market.read_instrument_conditions("EURUSD")
            if conditions.get("trade_mode") != "enabled":
                raise AsyncTradingDisabled("Broker reports EURUSD trading disabled.")
            self._connection_account = dict(account)
            self._connection_conditions = dict(conditions)
            return {"account": dict(account), "instrument_conditions": dict(conditions),
                    "instrument_verified": True, "account_mode": "DEMO"}
        except Exception:
            self.invalidate_demo_connection()
            raise

    def invalidate_demo_connection(self) -> None:
        """Discard connection-time evidence after any broker/session uncertainty."""
        self._connection_account = None
        self._connection_conditions = None

    async def _assert_demo_account(self, action: str) -> None:
        account_id = self.client.config.account_id
        if (not isinstance(self.demo_account_id, str)
                or not _ID.fullmatch(self.demo_account_id)
                or self.demo_account_id != account_id):
            raise AsyncTradingDisabled(
                "No matching operator-confirmed DEMO account binding; no request was sent."
            )
        account = self._connection_account
        if not isinstance(account, dict):
            raise AsyncTradingDisabled(
                "DEMO connection has not been verified; reconnect before trading."
            )
        settings = account.get("settings") if isinstance(account, dict) else None
        if (not isinstance(account, dict)
                or str(account.get("account_id", "")) != account_id
                or account.get("is_demo") is not True
                or not isinstance(settings, dict)):
            raise AsyncTradingDisabled(
                "Broker account identity, DEMO status or settings could not be verified."
            )
        trade_mode = settings.get("trade_mode")
        status = settings.get("account_status")
        if action in {"open", "modify"} and (trade_mode != "enabled" or status != "active"):
            raise AsyncTradingDisabled("Broker account is not active for opening or modifying trades.")
        if action in {"close", "cancel"} and (
            trade_mode not in {"enabled", "close_only"}
            or status not in {"active", "close_only"}
        ):
            raise AsyncTradingDisabled("Broker account status does not permit this risk-reducing action.")

    async def _assert_preflight(self, intent: dict) -> None:
        if not callable(self.preflight):
            raise AsyncTradingDisabled(
                "Independent strategy and risk preflight is not connected."
            )
        try:
            result = self.preflight(dict(intent))
            if inspect.isawaitable(result):
                result = await result
        except Exception:
            raise AsyncTradingDisabled(
                "Independent trading preflight failed; no request was sent."
            ) from None
        if result is not True:
            raise AsyncTradingDisabled(
                "Independent trading preflight did not approve this intent."
            )

    async def _request_json(
        self, method: str, path: str, *, payload: dict | None = None,
        idempotency_key: str = "",
    ) -> dict:
        method = method.upper()
        if not isinstance(path, str) or not path.startswith("/") or "#" in path:
            raise ValueError("A valid absolute API path is required.")
        if method == "GET":
            if payload is not None or idempotency_key:
                raise ValueError("GET requests cannot contain a body or idempotency key.")
        elif not _IDEMPOTENCY.fullmatch(idempotency_key or ""):
            raise ValueError("A valid idempotency key is required for mutations.")

        body = None if payload is None else json.dumps(
            payload, separators=(",", ":"), ensure_ascii=False
        ).encode("utf-8")
        raw_body = body or b""
        host = self.client._access_point or await self.client.discover_access_point()
        headers = await async_signed_request_headers(
            self.client.config.api_key,
            self.client.config.private_key,
            method,
            path,
            raw_body,
            idempotency_key,
        )
        try:
            raw = await self.transport(
                method, host + path, headers, body,
                self.client.config.timeout_seconds,
            )
            value = json.loads(raw.decode("utf-8"))
        except ExnessApiError:
            raise
        except Exception:
            raise ExnessApiError(
                "Exness request failed or returned invalid JSON; reconcile before retrying."
            ) from None
        if not isinstance(value, dict):
            raise ExnessApiError("Exness returned an unexpected trading response.")
        return value

    async def _validate_open_intent(self, intent: dict) -> dict:
        if intent.get("instrument") != "EURUSD":
            raise AsyncTradingDisabled("Only EURUSD is currently approved.")
        if intent.get("side") not in {"buy", "sell"}:
            raise ValueError("Position side must be buy or sell.")
        volume = intent.get("volume")
        if not isinstance(volume, str) or not _POSITIVE_DECIMAL.fullmatch(volume):
            raise ValueError("Volume must be a positive decimal string.")
        for field in ("price", "stop_loss_price", "take_profit_price"):
            value = intent.get(field)
            if not isinstance(value, str) or not _POSITIVE_DECIMAL.fullmatch(value):
                raise ValueError("A fresh entry price and protective SL/TP prices are mandatory.")
        deviation = intent.get("deviation")
        if (not isinstance(deviation, str)
                or not re.fullmatch(r"^[0-9]+(?:\.[0-9]+)?$", deviation)):
            raise ValueError("A non-negative maximum execution deviation in points is mandatory.")

        conditions = self._connection_conditions
        if not isinstance(conditions, dict):
            raise AsyncTradingDisabled(
                "EURUSD broker conditions were not verified at connection; no order was sent."
            )
        if conditions.get("trade_mode") != "enabled":
            raise AsyncTradingDisabled("Broker reports EURUSD trading disabled.")
        # Exness documents deviation as a price-tolerance control for instant
        # execution only. Market execution cannot enforce this cap, so fail
        # closed rather than pretending the strategy's slippage gate is active.
        if conditions.get("exec_mode") != "instant":
            raise AsyncTradingDisabled(
                "Broker execution mode does not support the approved price-deviation cap."
            )
        try:
            requested = Decimal(volume)
            minimum = Decimal(conditions["volume_min"])
            maximum = Decimal(conditions["volume_max"])
            step = Decimal(conditions["volume_step"])
        except (KeyError, InvalidOperation, TypeError):
            raise AsyncTradingDisabled(
                "Complete broker volume constraints are unavailable."
            ) from None
        if (not all(x.is_finite() and x > 0 for x in (requested, minimum, maximum, step))
                or minimum > maximum or requested < minimum or requested > maximum
                or (requested - minimum) % step != 0):
            raise AsyncTradingDisabled(
                "Requested volume does not satisfy broker minimum, maximum and step."
            )
        # The approved plan closes exactly half at 1:2 and retains half for 1:4.
        # Reject the entry now if either half cannot independently satisfy the
        # broker's minimum, maximum and volume-step rules.
        half_volume = requested / Decimal("2")
        if (half_volume < minimum or half_volume > maximum
                or (half_volume - minimum) % step != 0):
            raise AsyncTradingDisabled(
                "A 50/50 partial close is impossible at this broker volume; no position was opened."
            )
        digits = conditions.get("point_digits")
        if not isinstance(digits, int) or isinstance(digits, bool) or digits < 0:
            raise AsyncTradingDisabled("Broker price precision is unavailable.")
        for field in ("price", "stop_loss_price", "take_profit_price"):
            if len(intent[field].partition(".")[2]) > digits:
                raise ValueError("Entry or protective price precision exceeds broker specification.")
        try:
            deviation_value = Decimal(deviation)
        except InvalidOperation:
            raise ValueError("Execution deviation is invalid.") from None
        if not deviation_value.is_finite() or deviation_value < 0:
            raise ValueError("Execution deviation must be finite and non-negative.")
        return conditions

    async def open_position(
        self, *, side: str, volume: str, price: str, deviation: str,
        stop_loss_price: str, take_profit_price: str, idempotency_key: str,
        take_profit_1: str | None = None,
        comment: str = "ISAAC-AI DEMO",
    ) -> dict:
        if not isinstance(idempotency_key, str) or not _IDEMPOTENCY.fullmatch(idempotency_key):
            raise ValueError("A valid idempotency key is required.")
        await self._assert_demo_account("open")
        intent = {
            "instrument": "EURUSD",
            "side": side,
            "volume": volume,
            "price": price,
            "deviation": deviation,
            "stop_loss_price": stop_loss_price,
            "take_profit_price": take_profit_price,
        }
        if take_profit_1 is not None:
            intent["take_profit_1"] = take_profit_1
        await self._assert_preflight(intent)
        await self._validate_open_intent(intent)
        if not isinstance(comment, str) or not comment or len(comment) > 64:
            raise ValueError("Order comment is invalid.")
        account = self.client.config.account_id
        result = await self._request_json(
            "POST",
            f"/v1/trading/accounts/{account}/positions",
            payload={**{key: value for key, value in intent.items()
                       if key != "take_profit_1"}, "comment": comment},
            idempotency_key=idempotency_key,
        )
        operation_id = result.get("operation_id")
        if (not isinstance(operation_id, str) or not _ID.fullmatch(operation_id)
                or result.get("status") != "accepted"
                or result.get("client_request_id") != idempotency_key):
            raise ExnessApiError(
                "Exness acknowledgement is malformed; reconcile before retrying."
            )
        # An accepted operation is not a confirmed fill.
        return result

    async def modify_order(
        self, *, order_id: str, idempotency_key: str, price: str | None = None,
        stop_loss_price: str | None = None, take_profit_price: str | None = None,
        comment: str | None = None,
    ) -> dict:
        await self._assert_demo_account("modify")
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
        if not any(key in payload for key in ("price", "stop_loss_price", "take_profit_price")):
            raise ValueError("At least one order price or protective level must be supplied.")
        await self._assert_preflight({"action": "modify_order", "order_id": order_id, **payload})
        account = self.client.config.account_id
        result = await self._request_json(
            "PATCH", f"/v1/trading/accounts/{account}/orders/{order_id}",
            payload=payload, idempotency_key=idempotency_key,
        )
        return self._validate_ack(result, idempotency_key)

    async def cancel_order(self, *, order_id: str, idempotency_key: str) -> dict:
        await self._assert_demo_account("cancel")
        if not isinstance(order_id, str) or not _ID.fullmatch(order_id):
            raise ValueError("Order ID must be a positive decimal identifier.")
        await self._assert_preflight({"action": "cancel_order", "order_id": order_id})
        account = self.client.config.account_id
        result = await self._request_json(
            "DELETE", f"/v1/trading/accounts/{account}/orders/{order_id}",
            idempotency_key=idempotency_key,
        )
        return self._validate_ack(result, idempotency_key)

    async def close_position(
        self, *, position_id: str, idempotency_key: str, volume: str | None = None,
        price: str | None = None, deviation: str | None = None,
        preflight_context: dict | None = None,
    ) -> dict:
        await self._assert_demo_account("close")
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
            if (not isinstance(deviation, str)
                    or not re.fullmatch(r"^[0-9]+(?:\.[0-9]+)?$", deviation)):
                raise ValueError("Deviation must be a non-negative decimal string.")
            if price is None:
                raise ValueError("Deviation is only valid when a requested close price is supplied.")
            try:
                deviation_value = Decimal(deviation)
            except InvalidOperation:
                raise ValueError("Deviation is invalid.") from None
            if not deviation_value.is_finite() or deviation_value < 0:
                raise ValueError("Deviation must be finite and non-negative.")
            conditions = self._connection_conditions
            if not isinstance(conditions, dict):
                raise AsyncTradingDisabled(
                    "EURUSD broker conditions were not verified at connection; no close was sent."
                )
            if conditions.get("exec_mode") != "instant":
                raise AsyncTradingDisabled(
                    "A capped close price requires instant execution; no close request was sent."
                )
            digits = conditions.get("point_digits")
            if not isinstance(digits, int) or isinstance(digits, bool) or digits < 0:
                raise AsyncTradingDisabled("Broker close-price precision is unavailable.")
            if len(price.partition(".")[2]) > digits:
                raise ValueError("Close price precision exceeds broker specification.")
            query["deviation"] = deviation
        suffix = "?" + urlencode(query) if query else ""
        if preflight_context is not None:
            if (not isinstance(preflight_context, dict)
                    or preflight_context.get("action") != "partial_close_position"
                    or str(preflight_context.get("position_id")) != position_id
                    or preflight_context.get("volume") != volume
                    or preflight_context.get("price") != price
                    or preflight_context.get("deviation") != deviation):
                raise AsyncTradingDisabled(
                    "Partial-close preflight context does not match the requested broker close."
                )
            preflight_intent = dict(preflight_context)
        else:
            preflight_intent = {"action": "close_position", "position_id": position_id, **query}
        await self._assert_preflight(preflight_intent)
        account = self.client.config.account_id
        result = await self._request_json(
            "DELETE", f"/v1/trading/accounts/{account}/positions/{position_id}{suffix}",
            idempotency_key=idempotency_key,
        )
        return self._validate_ack(result, idempotency_key)

    @staticmethod
    def _validate_ack(result: dict, idempotency_key: str) -> dict:
        operation_id = result.get("operation_id")
        if (not isinstance(operation_id, str) or not _ID.fullmatch(operation_id)
                or result.get("status") != "accepted"
                or result.get("client_request_id") != idempotency_key):
            raise ExnessApiError("Exness trading acknowledgement is malformed; reconcile before retrying.")
        return result

    async def read_operation_status(
        self, operation_id: str, *, expected_client_request_id: str
    ) -> dict:
        if not isinstance(operation_id, str) or not _ID.fullmatch(operation_id):
            raise ValueError("Operation ID must be a positive decimal identifier.")
        if (not isinstance(expected_client_request_id, str)
                or not _IDEMPOTENCY.fullmatch(expected_client_request_id)):
            raise ValueError("Expected client request ID must be a valid idempotency key.")
        account = self.client.config.account_id
        result = await self._request_json(
            "GET", f"/v1/trading/accounts/{account}/operations/{operation_id}"
        )
        if (result.get("operation_id") != operation_id
                or result.get("client_request_id") != expected_client_request_id
                or result.get("status") not in {"pending", "confirmed", "rejected", "failed"}):
            raise ExnessApiError(
                "Exness operation status does not match the saved operation and request IDs."
            )
        return result
