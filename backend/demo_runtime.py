"""Production composition for the signed Exness DEMO execution path.

This module only composes existing trusted adapters. It does not enable trading:
the coordinator is disabled unless an explicit deployment flag is supplied by
the caller after operator authorization.
"""
from __future__ import annotations

import hashlib
import time
from datetime import datetime, timezone

from backend.demo_preflight import (
    TrustedDemoPreflight,
    build_eur_usd_margin_evidence,
)
from backend.broker_reconciliation import (
    DurableSnapshotReconciler,
    ExnessBrokerSnapshotVerifier,
)
from backend.demo_execution_coordinator import DemoExecutionCoordinator
from backend.exness_transaction_waiter import (
    bind_transaction_stream,
    connect_reconciled_transaction_stream,
)
from exness_api.async_market_data import AsyncExnessMarketData
from exness_api.async_read_only_client import AsyncExnessReadOnlyClient
from exness_api.async_trading_client import AsyncExnessTradingClient
from exness_api.cloudflare_stream_client import CloudflareExnessStream
from exness_api.stream_validation import validate_trading_state_snapshot
from strategy.strategy_engine import build_trade_plan, derive_strategy_context


class SignedExnessPreflightEvidence:
    """Fetch fresh signed broker evidence for every preflight evaluation.

    No evidence is cached between calls. The account, instrument conditions,
    trading snapshot and live quote are independently re-read; open intents
    additionally require fresh closed M15/H1/H4 candles and a valid strategy
    plan. Unsupported margin/account specifications fail closed.
    """

    def __init__(self, *, read_client, journal, expected_account_id,
                 market_client=None, stream_factory=None, clock_ms=None):
        if not callable(getattr(read_client, "read_account", None)) or not callable(
            getattr(read_client, "read_trading_snapshot", None)
        ):
            raise ValueError("Signed Exness account and trading-snapshot reads are required.")
        if not callable(getattr(journal, "record_account_snapshot", None)) or not callable(
            getattr(journal, "get_risk_state", None)
        ):
            raise ValueError("The persistent account risk ledger is required.")
        if not isinstance(expected_account_id, str) or not expected_account_id.isdigit():
            raise ValueError("The verified DEMO account ID is required.")
        self.read_client = read_client
        self.market = market_client or AsyncExnessMarketData(read_client)
        self.journal = journal
        self.expected_account_id = expected_account_id
        self.stream_factory = stream_factory or (lambda: CloudflareExnessStream(read_client))
        self.clock_ms = clock_ms or (lambda: time.time_ns() // 1_000_000)

    async def _fresh_quote(self):
        stream = self.stream_factory()
        try:
            await stream.connect_ticks(("EURUSD",))
            quote = await stream.receive_strategy_quote("EURUSD", timeout_seconds=5)
            now = self.clock_ms()
            stamp = quote.get("timestamp_ms") if isinstance(quote, dict) else None
            if (not isinstance(quote, dict)
                    or quote.get("source") != "EXNESS_SIGNED_TICKS"
                    or not isinstance(stamp, int) or isinstance(stamp, bool)
                    or stamp <= 0 or stamp > now or now - stamp > 3_000):
                raise ValueError("A fresh signed EURUSD quote is unavailable.")
            return quote
        finally:
            await stream.close()

    async def _candles_and_context(self, quote):
        stamp = quote["timestamp_ms"]
        requests = (("M15", 24, 15 * 60_000),
                    ("H1", 205, 60 * 60_000),
                    ("H4", 205, 4 * 60 * 60_000))
        candles = {}
        for timeframe, count, interval_ms in requests:
            start_ms = stamp - (count + 2) * interval_ms
            start = datetime.fromtimestamp(
                start_ms / 1000.0, tz=timezone.utc,
            ).isoformat(timespec="milliseconds").replace("+00:00", "Z")
            candles[timeframe] = await self.market.read_candles(
                instrument="EURUSD", timeframe=timeframe,
                from_time=start, count=count, price_type="bid",
            )
        snapshot = {
            "symbol": "EURUSD", "account_mode": "DEMO",
            "source": "EXNESS_SIGNED_READ_ONLY",
            "quote_source": "EXNESS_SIGNED_TICKS",
            "timestamp_ms": stamp,
            "bid": quote["bid"], "ask": quote["ask"],
            "candles": candles["M15"], "candles_h1": candles["H1"],
            "candles_h4": candles["H4"], "candles_closed": True,
        }
        context = derive_strategy_context(snapshot, execution_price_valid=True)
        if not context:
            raise ValueError("Signed closed-candle strategy context is unavailable.")
        snapshot["strategy_context"] = context
        return snapshot, context

    async def __call__(self, intent):
        if not isinstance(intent, dict):
            raise ValueError("A structured execution intent is required.")
        now = self.clock_ms()
        account = await self.read_client.read_account()
        account_at = self.clock_ms()
        conditions = await self.market.read_instrument_conditions("EURUSD")
        conditions_at = self.clock_ms()
        instruments = await self.market.read_instruments()
        if not isinstance(instruments, list) or "EURUSD" not in instruments:
            raise ValueError("EURUSD is not present in the signed broker instrument list.")
        snapshot = await self.read_client.read_trading_snapshot()
        snapshot_at = self.clock_ms()
        validate_trading_state_snapshot({
            "event_type": "trading_state_snapshot", "payload": snapshot,
        })
        quote = await self._fresh_quote()

        evidence = {
            "account": account,
            "account_checked_at_ms": account_at,
            "instrument_conditions": conditions,
            "conditions_checked_at_ms": conditions_at,
            "quote": quote,
            "snapshot": {
                "source": "EXNESS_SIGNED_READ_ONLY",
                "checked_at_ms": snapshot_at,
                "snapshot": snapshot,
            },
            "intent": dict(intent),
        }

        action = intent.get("action")
        if action in {"close_position", "partial_close_position"}:
            if action == "partial_close_position":
                from backend.broker_reconciliation import extract_position_remaining
                evidence["position_protection"] = extract_position_remaining(
                    evidence["snapshot"], str(intent.get("position_id")),
                    checked_at_ms=snapshot_at, now_ms=self.clock_ms(),
                )
            return evidence

        if action not in {None, "open_position"}:
            raise ValueError("Unsupported execution action.")

        strategy_snapshot, context = await self._candles_and_context(quote)
        plan = build_trade_plan(
            strategy_snapshot, quote, now_ms=self.clock_ms(),
        )
        evidence["strategy_context"] = context
        evidence["strategy_plan"] = plan

        # The generated plan must exactly match the caller's submitted levels.
        # A stale or altered plan cannot be used to pass preflight.
        if plan.get("allowed") is True:
            from decimal import Decimal, InvalidOperation
            try:
                same = (
                    plan.get("side") == intent.get("side")
                    and Decimal(str(plan.get("stop_loss"))) == Decimal(str(intent.get("stop_loss_price")))
                    and Decimal(str(plan.get("take_profit_1"))) == Decimal(str(intent.get("take_profit_1")))
                    and Decimal(str(plan.get("take_profit_2"))) == Decimal(str(intent.get("take_profit_price")))
                )
            except (InvalidOperation, TypeError, ValueError):
                same = False
            if not same:
                evidence["strategy_plan"] = {
                    "allowed": False,
                    "reason": "Submitted order levels do not match the freshly generated strategy plan.",
                }

        balance = snapshot.get("account_state", {}).get("balance")
        equity = snapshot.get("account_state", {}).get("equity")
        digest = hashlib.sha256(
            f"{snapshot_at}|{balance}|{equity}".encode("utf-8")
        ).hexdigest()[:16]
        await self.journal.record_account_snapshot(
            f"preflight-{snapshot_at}-{digest}", snapshot_at, balance, equity,
        )
        risk = await self.journal.get_risk_state(
            now_ms=self.clock_ms(),
            open_positions=len(snapshot.get("positions", [])),
            martingale_detected=False,
            proposed_volume=intent.get("volume"),
            risk_percent=1.0,
        )
        evidence["risk"] = risk
        evidence["margin"] = build_eur_usd_margin_evidence(
            account=account, conditions=conditions, quote=quote,
            snapshot=snapshot, intent=intent, checked_at_ms=self.clock_ms(),
        )
        return evidence


async def create_demo_execution_coordinator(*, config, journal, enabled=False,
                                            operator_authorized=False, clock_ms=None):
    """Build the production coordinator against the existing account DO.

    Stream startup must reconcile its initial signed snapshot with REST and
    persist a receipt before the transaction waiter is bound. Execution remains
    disabled by default, even when all adapters connect successfully.
    """
    if not isinstance(enabled, bool) or not isinstance(operator_authorized, bool):
        raise ValueError("Execution authorization flags must be explicit booleans.")
    if enabled and operator_authorized is not True:
        raise ValueError(
            "DEMO execution requires the explicit deployment authorization flag."
        )
    read_client = AsyncExnessReadOnlyClient(config.exness)
    market = AsyncExnessMarketData(read_client)
    stream = CloudflareExnessStream(read_client)
    reconciler = DurableSnapshotReconciler(journal, clock_ms=clock_ms)
    await connect_reconciled_transaction_stream(
        stream, read_client, reconciler, snapshot_timeout_seconds=10,
    )
    preflight = TrustedDemoPreflight(
        SignedExnessPreflightEvidence(
            read_client=read_client, market_client=market, journal=journal,
            expected_account_id=config.exness.account_id,
            clock_ms=clock_ms,
        ),
        expected_account_id=config.exness.account_id,
        risk_ledger=journal, clock_ms=clock_ms,
    )
    trading = AsyncExnessTradingClient(
        read_client,
        demo_account_id=config.exness.account_id,
        preflight=preflight.broker_approval,
    )
    verifier = ExnessBrokerSnapshotVerifier(read_client, clock_ms=clock_ms)
    coordinator = DemoExecutionCoordinator(
        journal=journal,
        trading_client=trading,
        preflight=preflight,
        wait_for_transaction=bind_transaction_stream(stream),
        verify_protection=verifier.verify_protection,
        verify_closed=verifier.verify_closed,
        verify_remaining=verifier.verify_remaining,
        enabled=enabled,
    )
    return {
        "coordinator": coordinator,
        "preflight": preflight,
        "read_client": read_client,
        "market": market,
        "stream": stream,
        "execution_enabled": enabled,
        "source": "ISAAC_TRUSTED_DEMO_RUNTIME",
    }
