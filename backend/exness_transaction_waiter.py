"""Bounded correlation of Exness transaction events with accepted order ACKs.

This helper never submits orders. It only waits on an already-connected,
validated CloudflareExnessStream and returns the exact event correlated to an ACK.
"""
from __future__ import annotations

import asyncio
import re
import time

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
        if not isinstance(event, dict) or event.get("event_type") != "transaction_event":
            continue
        if transaction_matches_ack(event, ack):
            return event
    raise TransactionWaitError(
        "No matching Exness transaction event arrived before the bounded wait ended."
    )
