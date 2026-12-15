"""Bounded correlation of Exness transaction events with accepted order ACKs.

This helper never submits orders. It only waits on an already-connected,
validated CloudflareExnessStream and returns the exact event correlated to an ACK.
"""
from __future__ import annotations

import asyncio
import json
import re
import time

from exness_api.stream_validation import validate_trading_state_snapshot

from exness_api.stream_validation import transaction_matches_ack


class TransactionWaitError(RuntimeError):
    """A broker transaction event could not be safely correlated."""


async def wait_for_transaction_event(
    stream,
    ack: dict,
    *,
    timeout_seconds: float = 15.0,
    max_events: int = 32,
):
    """Wait for the matching transaction event without accepting unrelated deltas.

    The timeout is a single overall deadline, not a fresh timeout per message.
    A stream timeout, disconnect, or exhausted event budget fails closed.
    """
    if not isinstance(ack, dict):
        raise TransactionWaitError("A broker acknowledgement is required.")
    operation_id = ack.get("operation_id")
    request_id = ack.get("client_request_id")
    if (
        not isinstance(operation_id, str)
        or not re.fullmatch(r"[1-9][0-9]{0,19}", operation_id)
        or not isinstance(request_id, str)
        or not re.fullmatch(r"[A-Za-z0-9._~-]{5,128}", request_id)
        or ack.get("status") != "accepted"
    ):
        raise TransactionWaitError("Broker acknowledgement correlation fields are invalid.")
    receive = getattr(stream, "receive_event", None)
    if not callable(receive):
        raise TransactionWaitError("A connected validated Exness events stream is required.")
    # A transaction subscription must first be reconciled against a fresh REST
    # snapshot. Never consume ACKs from a newly connected or stale event socket.
    if (
        getattr(stream, "stream_kind", None) != "events"
        or getattr(stream, "ready_for_strategy", None) is not True
        or getattr(stream, "reconciliation_required", None) is not False
    ):
        raise TransactionWaitError(
            "Exness events stream is not reconciled with a fresh broker snapshot."
        )
    if (
        not isinstance(timeout_seconds, (int, float))
        or isinstance(timeout_seconds, bool)
        or not 1 <= timeout_seconds <= 60
        or not isinstance(max_events, int)
        or isinstance(max_events, bool)
        or not 1 <= max_events <= 100
    ):
        raise TransactionWaitError("Transaction wait bounds are invalid.")

    deadline = time.monotonic() + float(timeout_seconds)
    for _ in range(max_events):
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            break
        try:
            event = await receive(timeout_seconds=remaining)
        except Exception:
            raise TransactionWaitError(
                "Exness transaction stream ended before the matching event arrived."
            ) from None
        if not isinstance(event, dict):
            raise TransactionWaitError("Exness event stream returned an invalid event.")
        if event.get("event_type") == "transaction_event" and transaction_matches_ack(event, ack):
            return event
        if (
            getattr(stream, "ready_for_strategy", None) is not True
            or getattr(stream, "reconciliation_required", None) is not False
        ):
            raise TransactionWaitError(
                "Exness stream state changed before the matching ACK event; reconcile before continuing."
            )
    raise TransactionWaitError(
        "No matching Exness transaction event arrived before the bounded wait ended."
    )



def bind_transaction_stream(stream, *, timeout_seconds=15.0, max_events=32):
    """Bind a reconciled Exness event stream to the coordinator's ACK-only callback.

    DemoExecutionCoordinator calls wait_for_transaction(ack). This adapter
    supplies the stream explicitly, avoiding an easy-to-miss argument mismatch
    when wiring the production stream into the coordinator.
    """
    if (
        not isinstance(timeout_seconds, (int, float))
        or isinstance(timeout_seconds, bool)
        or not 1 <= timeout_seconds <= 60
        or not isinstance(max_events, int)
        or isinstance(max_events, bool)
        or not 1 <= max_events <= 100
    ):
        raise TransactionWaitError("Transaction wait bounds are invalid.")

    async def wait(ack):
        return await wait_for_transaction_event(
            stream, ack, timeout_seconds=timeout_seconds, max_events=max_events,
        )

    return wait



async def connect_reconciled_transaction_stream(
    stream, read_client, reconcile, *,
    snapshot_timeout_seconds=10.0, max_initial_messages=20,
):
    """Connect events, compare stream and REST snapshots, and bind ACK waiting.

    The caller's reconcile callback must persist/confirm broker-state
    reconciliation and return exactly True. This helper never submits orders.
    """
    if (
        not callable(getattr(stream, "connect_events", None))
        or not callable(getattr(stream, "receive_event", None))
        or not callable(getattr(stream, "mark_reconciled", None))
        or not callable(getattr(stream, "close", None))
        or not callable(getattr(read_client, "read_trading_snapshot", None))
        or not callable(reconcile)
    ):
        raise TransactionWaitError(
            "Stream, signed REST snapshot client and durable reconciliation callback are required."
        )
    if (
        not isinstance(snapshot_timeout_seconds, (int, float))
        or isinstance(snapshot_timeout_seconds, bool)
        or not 1 <= snapshot_timeout_seconds <= 30
        or not isinstance(max_initial_messages, int)
        or isinstance(max_initial_messages, bool)
        or not 1 <= max_initial_messages <= 100
    ):
        raise TransactionWaitError("Initial reconciliation bounds are invalid.")

    try:
        await stream.connect_events(("transactions", "account_state"))
        event = await stream.receive_event(timeout_seconds=snapshot_timeout_seconds)
        if not isinstance(event, dict) or event.get("event_type") != "trading_state_snapshot":
            raise TransactionWaitError(
                "Transaction stream did not begin with an authoritative trading snapshot."
            )
        rest_payload = await read_client.read_trading_snapshot()
        rest_snapshot = validate_trading_state_snapshot({
            "event_type": "trading_state_snapshot", "payload": rest_payload,
        })
        if json.dumps(event["payload"], sort_keys=True, separators=(",", ":")) != json.dumps(
            rest_snapshot["payload"], sort_keys=True, separators=(",", ":")
        ):
            raise TransactionWaitError(
                "Exness stream and fresh REST trading snapshots disagree; reconciliation is required."
            )
        accepted = reconcile(dict(event), dict(rest_snapshot))
        if hasattr(accepted, "__await__"):
            accepted = await accepted
        if accepted is not True:
            raise TransactionWaitError(
                "Durable broker-state reconciliation was not confirmed."
            )
        await stream.mark_reconciled(rest_snapshot)
        if (
            getattr(stream, "ready_for_strategy", None) is not True
            or getattr(stream, "reconciliation_required", None) is not False
        ):
            raise TransactionWaitError("Exness stream did not enter the reconciled-ready state.")
        return bind_transaction_stream(stream)
    except Exception as exc:
        try:
            await stream.close()
        except Exception:
            pass
        if isinstance(exc, TransactionWaitError):
            raise
        raise TransactionWaitError(
            "Exness transaction stream could not be safely connected and reconciled."
        ) from None
