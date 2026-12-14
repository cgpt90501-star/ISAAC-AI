"""Authenticated Exness WebSocket transport primitives.

Ticks and account/trading events use separate connections. Every connection
signs its exact GET path. This module does not place orders or decide that an
account is demo; callers must reconcile broker state before enabling strategy.
"""
from __future__ import annotations

import json
import re
import time
import uuid
from typing import Callable
from urllib.parse import urlsplit, urlunsplit

from exness_api.read_only_client import signed_get_headers
from exness_api.stream_validation import (
    StreamValidationError,
    validate_tick,
    validate_trading_state_snapshot,
    validate_transaction_event,
)

_INSTRUMENT = re.compile(r"^[A-Za-z0-9._-]{1,11}$")
_EVENTS = {"transactions", "account_state", "instruments", "hmr"}


class StreamConnectionError(RuntimeError):
    """Sanitized WebSocket connection, protocol, or message failure."""


class ExnessWebSocketClient:
    """Small authenticated client for the separate Exness ticks/events streams.

    The socket factory is injectable for deterministic tests. Production uses
    websocket-client; credentials are read from the trusted backend config and
    are never returned in exceptions or logged here.
    """

    def __init__(self, client, socket_factory: Callable | None = None):
        self.client = client
        self.socket_factory = socket_factory
        self.socket = None
        self.stream_kind = None
        self.last_stream_kind = None
        self.expected_instruments = ()
        self.subscriptions = ()
        self.snapshot_ready = False
        self.reconciliation_required = True

    @property
    def ready_for_strategy(self) -> bool:
        return self.snapshot_ready and not self.reconciliation_required

    def _url_and_headers(self, path: str):
        host = self.client._access_point or self.client.discover_access_point()
        parsed = urlsplit(host)
        if parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password:
            raise StreamConnectionError("Account Access Point is not a valid HTTPS origin.")
        url = urlunsplit(("wss", parsed.netloc, path, "", ""))
        headers = signed_get_headers(
            self.client.config.api_key, self.client.config.private_key, path
        )
        # This socket carries market ticks and account events only; it has no
        # order-mutation capability, so retain the explicit read-only identity.
        headers["User-Agent"] = "ISAAC-AI-Exness-ReadOnly/1.0"
        return url, [f"{key}: {value}" for key, value in headers.items()]

    def _open(self, path: str):
        self.close()
        url, headers = self._url_and_headers(path)
        factory = self.socket_factory
        if factory is None:
            try:
                import websocket
            except ImportError:
                raise StreamConnectionError(
                    "Install the websocket-client dependency in the trusted backend."
                ) from None
            factory = websocket.create_connection
        try:
            self.socket = factory(
                url,
                header=headers,
                timeout=self.client.config.timeout_seconds,
                enable_multithread=True,
                suppress_origin=True,
            )
        except Exception:
            self.socket = None
            raise StreamConnectionError("Exness WebSocket connection failed.") from None

    def _send_subscription(self, event: str, instruments=None):
        subscription = {"event": event}
        if instruments is not None:
            subscription["instruments"] = list(instruments)
        message = {"id": str(uuid.uuid4()), "subscribe": subscription}
        try:
            self.socket.send(json.dumps(message, separators=(",", ":")))
        except Exception:
            self.close()
            raise StreamConnectionError("Exness WebSocket subscription failed.") from None

    def connect_ticks(self, instruments=("EURUSD",)):
        symbols = tuple(instruments)
        if not symbols or len(set(symbols)) != len(symbols) or any(
            not isinstance(symbol, str) or not _INSTRUMENT.fullmatch(symbol)
            for symbol in symbols
        ):
            raise StreamConnectionError("Tick subscription instruments are invalid.")
        account = self.client.config.account_id
        path = f"/v1/server-events/accounts/{account}/ws/ticks"
        self._open(path)
        self.stream_kind = "ticks"
        self.last_stream_kind = "ticks"
        self.expected_instruments = symbols
        self.subscriptions = (("ticks", symbols),)
        self.snapshot_ready = False
        self.reconciliation_required = True
        self._send_subscription("ticks", symbols)

    def connect_events(self, events=("transactions", "account_state"), instruments=None):
        selected = tuple(events)
        if not selected or len(set(selected)) != len(selected) or any(
            event not in _EVENTS for event in selected
        ):
            raise StreamConnectionError("Server events subscription is invalid.")
        symbols = None if instruments is None else tuple(instruments)
        if "hmr" in selected and (not symbols or any(
            not isinstance(symbol, str) or not _INSTRUMENT.fullmatch(symbol)
            for symbol in symbols
        )):
            raise StreamConnectionError("HMR requires explicit valid instruments.")
        if symbols is not None and any(
            not isinstance(symbol, str) or not _INSTRUMENT.fullmatch(symbol)
            for symbol in symbols
        ):
            raise StreamConnectionError("Server events instruments are invalid.")
        account = self.client.config.account_id
        path = f"/v1/server-events/accounts/{account}/ws/events"
        self._open(path)
        self.stream_kind = "events"
        self.last_stream_kind = "events"
        self.subscriptions = tuple((event, symbols if event in {"hmr", "instruments"} else None)
                                  for event in selected)
        self.snapshot_ready = False
        self.reconciliation_required = True
        for event, event_symbols in self.subscriptions:
            self._send_subscription(event, event_symbols)

    def receive_json(self) -> dict:
        if self.socket is None:
            raise StreamConnectionError("WebSocket is not connected.")
        try:
            raw = self.socket.recv()
            if isinstance(raw, bytes):
                raw = raw.decode("utf-8")
            message = json.loads(raw)
        except Exception:
            self.close()
            raise StreamConnectionError("WebSocket returned invalid or unavailable JSON.") from None
        if not isinstance(message, dict):
            raise StreamConnectionError("WebSocket message must be a JSON object.")
        return message

    def receive_tick(self, expected_instrument="EURUSD") -> dict:
        if self.stream_kind != "ticks":
            raise StreamConnectionError("The dedicated ticks stream is not connected.")
        try:
            return validate_tick(self.receive_json(), expected_instrument)
        except StreamValidationError as exc:
            self.close()
            raise StreamConnectionError(str(exc)) from None

    def receive_event(self) -> dict:
        if self.stream_kind != "events":
            raise StreamConnectionError("The server events stream is not connected.")
        message = self.receive_json()
        event_type = message.get("event_type")
        try:
            if event_type == "trading_state_snapshot":
                snapshot = validate_trading_state_snapshot(message)
                # A valid snapshot is not sufficient until the caller reconciles it with durable state.
                self.snapshot_ready = False
                self.reconciliation_required = True
                return snapshot
            if event_type == "transaction_event":
                event = validate_transaction_event(message)
                # Transaction events are deltas. Do not let the strategy run
                # until the caller has fetched and accepted a fresh REST snapshot.
                self.reconciliation_required = True
                return event
            if event_type in {"account_state_event", "instrument_event", "hmr_snapshot",
                              "hmr_update"}:
                self.reconciliation_required = True
                return message
            raise StreamValidationError("Unexpected Exness server event type.")
        except StreamValidationError as exc:
            self.snapshot_ready = False
            self.reconciliation_required = True
            self.close()
            raise StreamConnectionError(str(exc)) from None

    def mark_reconciled(self, rest_snapshot: dict):
        """Re-enable readiness only after a caller supplies a validated fresh snapshot."""
        try:
            validate_trading_state_snapshot({
                "event_type": "trading_state_snapshot",
                "payload": rest_snapshot.get("payload", rest_snapshot),
            })
        except (StreamValidationError, AttributeError) as exc:
            self.snapshot_ready = False
            self.reconciliation_required = True
            raise StreamConnectionError("REST trading snapshot failed validation.") from None
        self.snapshot_ready = True
        self.reconciliation_required = False

    def reconnect_events(self, reconcile: Callable[[dict], bool], attempts=5,
                         base_delay_seconds=0.5, sleep: Callable = time.sleep):
        """Reconnect, resubscribe and require successful caller reconciliation."""
        if self.last_stream_kind != "events" or not self.subscriptions:
            raise StreamConnectionError("No prior events subscription is available.")
        saved = self.subscriptions
        account = self.client.config.account_id
        path = f"/v1/server-events/accounts/{account}/ws/events"
        self.snapshot_ready = False
        self.reconciliation_required = True
        for attempt in range(attempts):
            try:
                self._open(path)
                for event, instruments in saved:
                    self._send_subscription(event, instruments)
                self.stream_kind = "events"
                snapshot = None
                for _ in range(20):
                    message = self.receive_json()
                    if message.get("event_type") == "trading_state_snapshot":
                        snapshot = validate_trading_state_snapshot(message)
                        break
                if snapshot is None:
                    raise StreamConnectionError("Fresh trading snapshot was not received.")
                if not reconcile(snapshot):
                    raise StreamConnectionError("Broker state reconciliation was not confirmed.")
                self.snapshot_ready = True
                self.reconciliation_required = False
                return snapshot
            except Exception:
                self.snapshot_ready = False
                self.reconciliation_required = True
                self.close()
                if attempt + 1 < attempts:
                    sleep(base_delay_seconds * (2 ** attempt))
        raise StreamConnectionError("Events stream could not be safely reconnected and reconciled.")

    def close(self):
        current, self.socket = self.socket, None
        if current is not None:
            try:
                current.close()
            except Exception:
                pass
        self.stream_kind = None
        self.snapshot_ready = False
        self.reconciliation_required = True
