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
from backend.shared_exness_cache import (
    read_candles as cached_candles,
    read_instruments as cached_instruments,
    read_instrument_conditions as cached_instrument_conditions,
)


def _eurusd_proposed_risk_percent(*, account, conditions, intent, equity):
    """Conservative USD-account EURUSD stop-risk estimate including deviation and commission."""
    from decimal import Decimal, InvalidOperation
    try:
        settings = account.get("settings") if isinstance(account, dict) else None
        commission = conditions.get("commission_settings") if isinstance(conditions, dict) else None
        if (not isinstance(settings, dict) or settings.get("currency") != "USD"
                or not isinstance(conditions, dict)
                or conditions.get("instrument") != "EURUSD"
                or conditions.get("quote_currency") != "USD"
                or conditions.get("calc_mode") != "forex"
                or not isinstance(commission, dict)):
            raise ValueError("Only verified USD-account EURUSD Forex risk can be calculated.")
        digits = conditions.get("point_digits")
        if not isinstance(digits, int) or isinstance(digits, bool) or not 1 <= digits <= 8:
            raise ValueError("Broker price precision is unavailable.")
        volume = Decimal(str(intent.get("volume")))
        entry = Decimal(str(intent.get("price")))
        stop = Decimal(str(intent.get("stop_loss_price")))
        deviation = Decimal(str(intent.get("deviation")))
        contract = Decimal(str(conditions.get("contract_size")))
        equity_value = Decimal(str(equity))
        point = Decimal(10) ** (-digits)
        if (not all(v.is_finite() for v in
                    (volume, entry, stop, deviation, contract, equity_value, point))
                or min(volume, entry, stop, contract, equity_value, point) <= 0
                or deviation < 0 or entry == stop):
            raise ValueError("Trade risk inputs are invalid.")
        commission_type = commission.get("commission_type")
        commission_value = commission.get("commission_value")
        commission_cost = Decimal("0")
        if commission_type == "undefined":
            commission_cost = Decimal("0")
        elif commission_type in {"per_lot_per_side", "per_lot_per_trade", "per_million_usd"}:
            if not isinstance(commission_value, dict) or commission_value.get("currency") != "USD":
                raise ValueError("USD commission specification is unavailable.")
            amount = Decimal(str(commission_value.get("amount")))
            if not amount.is_finite() or amount < 0:
                raise ValueError("Broker commission amount is invalid.")
            if commission_type == "per_lot_per_side":
                commission_cost = amount * volume * 2
            elif commission_type == "per_lot_per_trade":
                commission_cost = amount * volume
            else:
                commission_cost = amount * (volume * contract * entry) / Decimal("1000000")
        else:
            raise ValueError("Unsupported commission calculation mode.")
        # Reserve the full configured deviation plus two additional broker points.
        buffered_distance = abs(entry - stop) + (deviation + Decimal("2")) * point
        loss_amount = volume * contract * buffered_distance + commission_cost
        risk_pct = loss_amount / equity_value * Decimal("100")
        if not risk_pct.is_finite() or risk_pct <= 0:
            raise ValueError("Proposed stop risk is invalid.")
        return format(risk_pct, "f")
    except (InvalidOperation, TypeError, ValueError, ArithmeticError, KeyError):
        raise ValueError("Fresh broker specifications cannot prove the proposed trade is within 1% risk.") from None


class SignedExnessPreflightEvidence:
    """Fetch fresh signed broker evidence for every preflight evaluation.

    Execution-critical account identity, position snapshots and live quotes
    are independently re-read for every preflight. Stable instrument metadata
    is shared for at most five seconds to coalesce concurrent controller scans;
    open intents additionally require fresh closed M15/H1/H4 candles and a
    valid strategy plan. Unsupported margin/account specifications fail closed.
    """

    def __init__(self, *, read_client, journal, expected_account_id,
                 market_client=None, stream_factory=None, clock_ms=None,
                 calendar_provider=None):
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
        from backend.calendar_client import PublicEconomicCalendar
        self.calendar_provider = calendar_provider or PublicEconomicCalendar()
        self.clock_ms = clock_ms or (lambda: time.time_ns() // 1_000_000)
        self._connection_account = None
        self._connection_conditions = None
        self._connection_instruments = None
        self._connection_verified_at_ms = None

    async def verify_connection(self):
        """Verify static DEMO/account/instrument permissions once at connect time."""
        account = await self.read_client.read_account()
        settings = account.get("settings") if isinstance(account, dict) else None
        if (not isinstance(account, dict)
                or str(account.get("account_id", "")) != self.expected_account_id
                or account.get("is_demo") is not True
                or not isinstance(settings, dict)
                or settings.get("account_status") != "active"
                or settings.get("trade_mode") != "enabled"):
            raise ValueError("Exness DEMO identity or trading permissions failed connection verification.")
        instruments = await cached_instruments(self.market, self.expected_account_id)
        if not isinstance(instruments, list) or "EURUSD" not in instruments:
            raise ValueError("EURUSD is not available on the verified DEMO account.")
        conditions = await cached_instrument_conditions(
            self.market, self.expected_account_id, "EURUSD",
        )
        if conditions.get("trade_mode") != "enabled":
            raise ValueError("Exness reports EURUSD trading disabled.")
        self._connection_account = dict(account)
        self._connection_conditions = dict(conditions)
        self._connection_instruments = tuple(instruments)
        self._connection_verified_at_ms = self.clock_ms()
        return {"account": dict(account), "instrument_conditions": dict(conditions),
                "instruments": tuple(instruments), "account_mode": "DEMO"}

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
        requests = (("M15", 60, 15 * 60_000),
                    ("H1", 205, 60 * 60_000),
                    ("H4", 205, 4 * 60 * 60_000))
        candles = {}
        for timeframe, count, interval_ms in requests:
            start_ms = stamp - (count + 1) * interval_ms
            start = datetime.fromtimestamp(
                start_ms / 1000.0, tz=timezone.utc,
            ).isoformat(timespec="milliseconds").replace("+00:00", "Z")
            candles[timeframe] = await cached_candles(
                self.market, self.expected_account_id,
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
        clearance = await self.calendar_provider.clearance(now_ms=stamp)
        context = derive_strategy_context(
            snapshot, news_clearance=clearance,
            expected_news_source=clearance.get("source") if isinstance(clearance, dict) else None,
            execution_price_valid=True,
        )
        if not context:
            raise ValueError("Signed closed-candle strategy context is unavailable.")
        snapshot["strategy_context"] = context
        return snapshot, context

    async def __call__(self, intent):
        if not isinstance(intent, dict):
            raise ValueError("A structured execution intent is required.")
        action = intent.get("action")
        execution_mode = intent.get("execution_mode", "automated")
        if execution_mode not in {"automated", "manual", "ai"}:
            raise ValueError("Execution mode is invalid.")
        if action in {"close_position", "partial_close_position"}:
            if action == "close_position" and execution_mode == "ai":
                read_ai = getattr(self.journal, "read_ai_state", None)
                if not callable(read_ai):
                    raise ValueError("Persistent AI trading state is unavailable at close.")
                control = await read_ai()
                if (not isinstance(control, dict) or control.get("state") != "RUNNING"
                        or control.get("execution_enabled") is not True
                        or control.get("order_submission_enabled") is not True):
                    raise ValueError("Independent AI trading stopped; no new AI close is authorized.")
        elif execution_mode == "automated":
            read_control = getattr(self.journal, "read_automation_state", None)
            if not callable(read_control):
                raise ValueError("Persistent rule-based automation state is unavailable.")
            control = await read_control()
            if (not isinstance(control, dict) or control.get("state") != "RUNNING"
                    or control.get("execution_enabled") is not True
                    or control.get("order_submission_enabled") is not True):
                raise ValueError("Rule-based automation is not RUNNING; no new DEMO order is authorized.")
        elif execution_mode == "ai":
            read_ai = getattr(self.journal, "read_ai_state", None)
            if not callable(read_ai):
                raise ValueError("Persistent AI trading state is unavailable.")
            control = await read_ai()
            if (not isinstance(control, dict) or control.get("state") != "RUNNING"
                    or control.get("execution_enabled") is not True
                    or control.get("order_submission_enabled") is not True):
                raise ValueError("Independent AI trading is not RUNNING; no new DEMO order is authorized.")
        now = self.clock_ms()
        # Static identity, permissions and instrument metadata are established
        # during Connect Everything and reused for this runtime session.
        account = self._connection_account
        conditions = self._connection_conditions
        instruments = self._connection_instruments
        if (not isinstance(account, dict) or not isinstance(conditions, dict)
                or not isinstance(instruments, tuple) or "EURUSD" not in instruments):
            raise ValueError("Connection-time DEMO verification is missing; reconnect before trading.")
        account_at = self._connection_verified_at_ms
        conditions_at = self._connection_verified_at_ms
        if not isinstance(account_at, int):
            raise ValueError("Connection-time DEMO verification timestamp is missing.")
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

        evidence["monitor_health"] = await self.journal.ensure_monitor_scheduler()
        strategy_snapshot, context = await self._candles_and_context(quote)
        evidence["strategy_context"] = context
        if execution_mode == "automated":
            plan = build_trade_plan(
                strategy_snapshot, quote, now_ms=self.clock_ms(),
            )
            if plan.get("allowed") is True:
                from decimal import Decimal, InvalidOperation
                try:
                    same = (
                        plan.get("side") == intent.get("side")
                        and Decimal(str(plan.get("stop_loss"))) == Decimal(str(intent.get("stop_loss_price")))
                        and Decimal(str(plan.get("take_profit_1")))==Decimal(str(intent.get("take_profit_1")))
                        and Decimal(str(plan.get("take_profit_2")))==Decimal(str(intent.get("take_profit_price")))
                    )
                except (InvalidOperation, TypeError, ValueError):
                    same = False
                if not same:
                    plan = {"allowed": False, "reason": "Submitted levels do not match the current rule-based strategy plan."}
        else:
            plan = intent.get("execution_plan")
            if (not isinstance(plan, dict) or plan.get("allowed") is not True
                    or plan.get("symbol") != "EURUSD" or plan.get("account_mode") != "DEMO"
                    or plan.get("side") != intent.get("side")):
                plan = {"allowed": False, "reason": "Independent execution plan is missing or invalid."}
        evidence["strategy_plan"] = plan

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
        from decimal import Decimal
        proposed_risk_pct = _eurusd_proposed_risk_percent(
            account=account, conditions=conditions, intent=intent,
            equity=snapshot.get("account_state", {}).get("equity"),
        )
        risk["proposed_risk_pct"] = proposed_risk_pct
        if Decimal(proposed_risk_pct) > Decimal("1"):
            risk["allowed"] = False
            risk.setdefault("reasons", []).append(
                "Proposed stop-loss risk exceeds the 1% account-equity limit."
            )
        evidence["risk"] = risk
        evidence["margin"] = build_eur_usd_margin_evidence(
            account=account, conditions=conditions, quote=quote,
            snapshot=snapshot, intent=intent, checked_at_ms=self.clock_ms(),
        )
        return evidence


async def create_demo_execution_coordinator(*, config, journal, enabled=False,
                                            operator_authorized=False, clock_ms=None,
                                            calendar_provider=None):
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
    evidence_provider = SignedExnessPreflightEvidence(
        read_client=read_client, market_client=market, journal=journal,
        expected_account_id=config.exness.account_id,
        clock_ms=clock_ms, calendar_provider=calendar_provider,
    )
    await evidence_provider.verify_connection()
    preflight = TrustedDemoPreflight(
        evidence_provider,
        expected_account_id=config.exness.account_id,
        risk_ledger=journal, clock_ms=clock_ms,
    )
    trading = AsyncExnessTradingClient(
        read_client,
        demo_account_id=config.exness.account_id,
        preflight=preflight.broker_approval,
    )
    # Connection-time verification: subsequent broker mutations reuse this
    # account/permission/EURUSD specification evidence instead of re-reading
    # the same static data for every order.
    await trading.verify_demo_connection()
    verifier = ExnessBrokerSnapshotVerifier(read_client, market_client=market, clock_ms=clock_ms)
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
