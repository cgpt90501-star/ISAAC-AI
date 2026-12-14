"""Cloudflare Python Worker-native Exness WebSocket transport.

Uses the Workers fetch Upgrade API through Pyodide FFI rather than importing
websocket-client (which depends on conventional Python sockets). This module
is a transport/validation layer only; it never submits orders. Transaction
deltas block strategy readiness until a fresh REST state is reconciled.
"""
from __future__ import annotations

import asyncio
import inspect
import json
import re
import uuid
from urllib.parse import urlsplit, urlunsplit

from exness_api.stream_validation import (
    StreamValidationError,
    validate_tick,
    normalize_tick_quote,
    validate_trading_state_snapshot,
    validate_transaction_event,
)
from exness_api.webcrypto_signing import async_signed_request_headers

_INSTRUMENT = re.compile(r"^[A-Za-z0-9._-]{1,11}$")
_EVENTS = {"transactions", "account_state", "instruments", "hmr"}
_MAX_MESSAGE_BYTES = 1_048_576


class CloudflareStreamError(RuntimeError):
    """Sanitized Cloudflare/Exness stream failure."""


class CloudflareExnessStream:
    """Async Exness event/tick stream using Cloudflare's native fetch Upgrade.

    fetch_impl and proxy_factory are injectable for tests without a live
    Workers runtime. Production obtains them from JavaScript/Pyodide FFI.
    """

    def __init__(self, client, *, fetch_impl=None, proxy_factory=None, to_js=None):
        self.client = client
        self.fetch_impl = fetch_impl
        self.proxy_factory = proxy_factory
        self.to_js = to_js
        self.socket = None
        self._queue = None
        self._proxies = []
        self.stream_kind = None
        self.last_stream_kind = None
        self.expected_instruments = ()
        self.subscriptions = ()
        self.snapshot_ready = False
        self.reconciliation_required = True

    @property
    def ready_for_strategy(self):
        return self.snapshot_ready and not self.reconciliation_required

    async def _runtime(self):
        fetch_impl, proxy_factory, to_js = (
            self.fetch_impl, self.proxy_factory, self.to_js
        )
        if fetch_impl is None or proxy_factory is None or to_js is None:
            try:
                from js import fetch as js_fetch, Object
                from pyodide.ffi import create_proxy, to_js as py_to_js
            except ImportError:
                raise CloudflareStreamError(
                    "Cloudflare Workers/Pyodide runtime is unavailable."
                ) from None
            fetch_impl = fetch_impl or js_fetch
            proxy_factory = proxy_factory or create_proxy
            to_js = to_js or (lambda value: py_to_js(
                value, dict_converter=Object.fromEntries
            ))
        return fetch_impl, proxy_factory, to_js

    async def _connect(self, path):
        await self.close()
        host = self.client._access_point or await self.client.discover_access_point()
        parsed = urlsplit(host)
        if (parsed.scheme != "https" or not parsed.hostname or parsed.username
                or parsed.password or parsed.path not in ("", "/")
                or parsed.query or parsed.fragment):
            raise CloudflareStreamError("Exness Access Point is not a valid HTTPS origin.")
        url = urlunsplit(("https", parsed.netloc, path, "", ""))
        headers = await async_signed_request_headers(
            self.client.config.api_key,
            self.client.config.private_key,
            "GET",
            path,
            b"",
            "",
        )
        headers["Upgrade"] = "websocket"
        headers["User-Agent"] = "ISAAC-AI-Cloudflare-Stream/1.0"
        fetch_impl, proxy_factory, to_js = await self._runtime()
        try:
            init = to_js({"method": "GET", "headers": headers, "redirect": "manual", "cache": "no-store"})
            response = await fetch_impl(url, init)
            socket = response.webSocket
            if socket is None:
                raise CloudflareStreamError("Exness did not accept the WebSocket handshake.")
            socket.accept()
        except CloudflareStreamError:
            raise
        except Exception:
            raise CloudflareStreamError("Signed Exness WebSocket handshake failed.") from None

        self._queue = asyncio.Queue(maxsize=512)
        stream_queue = self._queue

        def push(queue, item):
            try:
                queue.put_nowait(item)
            except asyncio.QueueFull:
                try:
                    queue.get_nowait()
                except asyncio.QueueEmpty:
                    pass
                try:
                    queue.put_nowait(("error", "Exness stream queue overflowed; reconnect and reconcile."))
                except asyncio.QueueFull:
                    pass

        def on_message(event):
            queue = stream_queue
            try:
                data = event.data
                if not isinstance(data, str):
                    push(queue, ("error", "Binary stream messages are not supported."))
                    return
                if len(data.encode("utf-8")) > _MAX_MESSAGE_BYTES:
                    push(queue, ("error", "Stream message exceeded the safety limit."))
                    return
                push(queue, ("message", data))
            except Exception:
                push(queue, ("error", "Stream message could not be received."))

        def on_close(_event):
            push(stream_queue, ("closed", "Exness stream closed."))

        def on_error(_event):
            push(stream_queue, ("error", "Exness stream transport error."))

        try:
            for event_name, callback in (
                ("message", on_message), ("close", on_close), ("error", on_error)
            ):
                proxy = proxy_factory(callback)
                self._proxies.append(proxy)
                socket.addEventListener(event_name, proxy)
        except Exception:
            try:
                socket.close()
            except Exception:
                pass
            self._release_proxies()
            self._queue = None
            raise CloudflareStreamError("Exness stream event handlers could not be installed.") from None
        self.socket = socket

    def _release_proxies(self):
        for proxy in self._proxies:
            try:
                proxy.destroy()
            except Exception:
                pass
        self._proxies.clear()

    async def _send_subscription(self, event, instruments=None):
        if self.socket is None:
            raise CloudflareStreamError("Exness stream is not connected.")
        subscription = {"event": event}
        if instruments is not None:
            subscription["instruments"] = list(instruments)
        try:
            self.socket.send(json.dumps(
                {"id": str(uuid.uuid4()), "subscribe": subscription},
                separators=(",", ":"),
            ))
        except Exception:
            await self.close()
            raise CloudflareStreamError("Exness stream subscription failed.") from None

    async def connect_ticks(self, instruments=("EURUSD",)):
        symbols = tuple(instruments)
        if (not symbols or len(set(symbols)) != len(symbols)
                or any(not isinstance(x, str) or not _INSTRUMENT.fullmatch(x) for x in symbols)):
            raise CloudflareStreamError("Tick subscription instruments are invalid.")
        path = f"/v1/server-events/accounts/{self.client.config.account_id}/ws/ticks"
        await self._connect(path)
        self.stream_kind = self.last_stream_kind = "ticks"
        self.expected_instruments = symbols
        self.subscriptions = (("ticks", symbols),)
        self.snapshot_ready = False
        self.reconciliation_required = True
        await self._send_subscription("ticks", symbols)

    async def connect_events(self, events=("transactions", "account_state"), instruments=None):
        selected = tuple(events)
        if not selected or len(set(selected)) != len(selected) or any(x not in _EVENTS for x in selected):
            raise CloudflareStreamError("Server events subscription is invalid.")
        symbols = None if instruments is None else tuple(instruments)
        if symbols is not None and (
            not symbols or any(not isinstance(x, str) or not _INSTRUMENT.fullmatch(x) for x in symbols)
        ):
            raise CloudflareStreamError("Server events instruments are invalid.")
        if "hmr" in selected and not symbols:
            raise CloudflareStreamError("HMR requires explicit valid instruments.")
        path = f"/v1/server-events/accounts/{self.client.config.account_id}/ws/events"
        await self._connect(path)
        self.stream_kind = self.last_stream_kind = "events"
        self.subscriptions = tuple(
            (event, symbols if event in {"hmr", "instruments"} else None)
            for event in selected
        )
        self.snapshot_ready = False
        self.reconciliation_required = True
        for event, event_symbols in self.subscriptions:
            await self._send_subscription(event, event_symbols)

    async def reconnect_ticks(self, *, attempts=5, base_delay_seconds=0.5,
                             sleep=asyncio.sleep):
        """Reconnect the tick stream and require a fresh validated quote before return."""
        if self.last_stream_kind != "ticks" or not self.expected_instruments:
            raise CloudflareStreamError("No prior tick subscription is available.")
        if (not isinstance(attempts, int) or isinstance(attempts, bool)
                or attempts < 1 or attempts > 8
                or not isinstance(base_delay_seconds, (int, float))
                or base_delay_seconds < 0 or base_delay_seconds > 10):
            raise CloudflareStreamError("Tick reconnect policy is outside safe bounds.")
        symbols = self.expected_instruments
        for attempt in range(attempts):
            try:
                await self.connect_ticks(symbols)
                return await self.receive_strategy_quote(symbols[0])
            except Exception:
                await self.close()
                if attempt + 1 < attempts:
                    await sleep(min(base_delay_seconds * (2 ** attempt), 30.0))
        raise CloudflareStreamError(
            "Tick stream could not reconnect with a fresh validated quote."
        )

    async def receive_json(self, *, timeout_seconds=10):
        if self.socket is None or self._queue is None:
            raise CloudflareStreamError("Exness stream is not connected.")
        try:
            kind, value = await asyncio.wait_for(self._queue.get(), timeout_seconds)
        except asyncio.TimeoutError:
            await self.close()
            raise CloudflareStreamError("Timed out waiting for Exness stream data; reconnect and reconcile.") from None
        if kind != "message":
            await self.close()
            raise CloudflareStreamError(value)
        try:
            result = json.loads(value)
        except (TypeError, ValueError):
            await self.close()
            raise CloudflareStreamError("Exness stream returned invalid JSON.") from None
        if not isinstance(result, dict):
            await self.close()
            raise CloudflareStreamError("Exness stream message must be an object.")
        return result

    async def receive_tick(self, expected_instrument="EURUSD", *, timeout_seconds=10):
        if self.stream_kind != "ticks":
            raise CloudflareStreamError("Dedicated tick stream is not connected.")
        try:
            return validate_tick(
                await self.receive_json(timeout_seconds=timeout_seconds), expected_instrument
            )
        except StreamValidationError as exc:
            await self.close()
            raise CloudflareStreamError(str(exc)) from None

    async def receive_strategy_quote(self, expected_instrument="EURUSD", *, timeout_seconds=10):
        """Return the exact trusted quote shape consumed by build_trade_plan."""
        tick = await self.receive_tick(
            expected_instrument, timeout_seconds=timeout_seconds,
        )
        return normalize_tick_quote(tick, expected_instrument)

    async def receive_event(self, *, timeout_seconds=10):
        if self.stream_kind != "events":
            raise CloudflareStreamError("Server events stream is not connected.")
        message = await self.receive_json(timeout_seconds=timeout_seconds)
        try:
            kind = message.get("event_type")
            if kind == "trading_state_snapshot":
                snapshot = validate_trading_state_snapshot(message)
                # A syntactically valid snapshot is not yet a reconciled state.
                # Only mark_reconciled (or reconnect_events after its callback)
                # may enable strategy readiness.
                self.snapshot_ready = False
                self.reconciliation_required = True
                return snapshot
            if kind == "transaction_event":
                self.reconciliation_required = True
                return validate_transaction_event(message)
            if kind in {"account_state_event", "instrument_event", "hmr_snapshot", "hmr_update"}:
                self.reconciliation_required = True
                return message
            raise StreamValidationError("Unexpected Exness server event type.")
        except StreamValidationError as exc:
            self.snapshot_ready = False
            self.reconciliation_required = True
            await self.close()
            raise CloudflareStreamError(str(exc)) from None

    async def mark_reconciled(self, rest_snapshot):
        try:
            payload = rest_snapshot.get("payload", rest_snapshot.get("snapshot", rest_snapshot))
            validate_trading_state_snapshot({
                "event_type": "trading_state_snapshot", "payload": payload,
            })
        except (StreamValidationError, AttributeError):
            self.snapshot_ready = False
            self.reconciliation_required = True
            raise CloudflareStreamError("Fresh REST trading snapshot failed validation.") from None
        self.snapshot_ready = True
        self.reconciliation_required = False

    async def reconnect_events(self, reconcile, *, attempts=5,
                               base_delay_seconds=0.5, sleep=asyncio.sleep):
        """Reconnect, restore subscriptions and require caller-approved REST reconciliation."""
        if self.last_stream_kind != "events" or not self.subscriptions:
            raise CloudflareStreamError("No prior events subscription is available.")
        if not callable(reconcile):
            raise CloudflareStreamError("A reconciliation callback is mandatory.")
        if (not isinstance(attempts, int) or isinstance(attempts, bool)
                or attempts < 1 or attempts > 8
                or not isinstance(base_delay_seconds, (int, float))
                or base_delay_seconds < 0 or base_delay_seconds > 10):
            raise CloudflareStreamError("Reconnect policy is outside safe bounds.")
        saved = self.subscriptions
        events = tuple(item[0] for item in saved)
        symbols = next((item[1] for item in saved if item[1] is not None), None)
        self.snapshot_ready = False
        self.reconciliation_required = True
        for attempt in range(attempts):
            try:
                await self.connect_events(events, instruments=symbols)
                snapshot = None
                # Exness sends an authoritative trading snapshot after a new
                # transaction subscription. Never infer continuity from a
                # previously held socket or assume the stream replays gaps.
                for _ in range(20):
                    message = await self.receive_json(timeout_seconds=10)
                    if message.get("event_type") == "trading_state_snapshot":
                        snapshot = validate_trading_state_snapshot(message)
                        break
                if snapshot is None:
                    raise CloudflareStreamError("Fresh trading snapshot was not received.")
                accepted = reconcile(snapshot)
                if inspect.isawaitable(accepted):
                    accepted = await accepted
                if accepted is not True:
                    raise CloudflareStreamError(
                        "Broker state reconciliation was not confirmed by the journal."
                    )
                self.snapshot_ready = True
                self.reconciliation_required = False
                return snapshot
            except Exception:
                self.snapshot_ready = False
                self.reconciliation_required = True
                await self.close()
                if attempt + 1 < attempts:
                    await sleep(min(base_delay_seconds * (2 ** attempt), 30.0))
        raise CloudflareStreamError(
            "Events stream could not be safely reconnected and reconciled."
        )

    async def close(self):
        socket, self.socket = self.socket, None
        self.stream_kind = None
        self.snapshot_ready = False
        self.reconciliation_required = True
        self._queue = None
        if socket is not None:
            try:
                socket.close()
            except Exception:
                pass
        self._release_proxies()
