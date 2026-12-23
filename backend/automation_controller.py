"""Persistent DEMO-only strategy scan and execution tick for the Durable Object alarm.

The controller uses fresh signed Exness account, quote and closed-candle data on
every tick. It fails closed on missing broker specifications, unsupported account
currency, stale data, duplicate intents, risk limits or any execution uncertainty.
"""
from __future__ import annotations

import hashlib
import time
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation, ROUND_FLOOR, ROUND_HALF_UP

from backend.config import BackendConfig
from backend.demo_preflight import build_eur_usd_margin_evidence
from backend.demo_runtime import (
    _eurusd_proposed_risk_percent,
    create_demo_execution_coordinator,
)
from exness_api.async_market_data import AsyncExnessMarketData
from exness_api.async_read_only_client import AsyncExnessReadOnlyClient
from exness_api.cloudflare_stream_client import CloudflareExnessStream
from exness_api.stream_validation import validate_trading_state_snapshot
from backend.shared_exness_cache import (
    read_account as cached_account,
    read_instruments as cached_instruments,
    read_instrument_conditions as cached_conditions,
    read_trading_snapshot as cached_snapshot,
    read_candles as cached_candles,
)
from strategy.strategy_engine import build_trade_plan, derive_strategy_context


class AutomationTickBlocked(RuntimeError):
    """A controller tick cannot safely proceed."""


def _env_values(env) -> dict[str, str]:
    names = (
        "ISAAC_DIAGNOSTIC_TOKEN", "ISAAC_BACKEND_BEARER_TOKEN",
        "EXN_API_KEY", "EXN_PRIVATE_KEY", "EXN_ACCOUNT_ID",
        "EXN_DEMO_ACCOUNT_ID", "EXN_DISCOVERY_BASE_URL",
        "ISAAC_DEMO_EXECUTION_ENABLED", "ISAAC_WORKER_NAME", "ISAAC_WORKER_MODE",
    )
    values = {}
    for name in names:
        value = getattr(env, name, None)
        if value is None and isinstance(env, dict):
            value = env.get(name)
        if value is not None:
            values[name] = str(value)
    return values


def _execution_authorized(values: dict[str, str]) -> bool:
    """Allow controller ticks only outside the dedicated read-only diagnostics Worker."""
    if values.get("ISAAC_DEMO_EXECUTION_ENABLED") != "true":
        return False
    worker_name = values.get("ISAAC_WORKER_NAME", "").strip().lower()
    worker_mode = values.get("ISAAC_WORKER_MODE", "").strip().upper()
    return worker_name == "isaac-ai-trusted-backend" and worker_mode == "TRUSTED_DEMO_EXECUTION"


def _decimal(value, label: str) -> Decimal:
    if isinstance(value, bool) or not isinstance(value, (str, int, float)):
        raise AutomationTickBlocked(f"{label} is missing.")
    try:
        result = Decimal(str(value))
    except (InvalidOperation, TypeError, ValueError):
        raise AutomationTickBlocked(f"{label} is malformed.") from None
    if not result.is_finite():
        raise AutomationTickBlocked(f"{label} is not finite.")
    return result


def _price_text(value, digits: int) -> str:
    quantum = Decimal(1).scaleb(-digits)
    try:
        return format(_decimal(value, "Broker price").quantize(
            quantum, rounding=ROUND_HALF_UP
        ), "f")
    except InvalidOperation:
        raise AutomationTickBlocked("Broker price precision is invalid.") from None


def _commission_per_lot(conditions: dict, entry: Decimal, contract: Decimal) -> Decimal:
    commission = conditions.get("commission_settings")
    if not isinstance(commission, dict):
        raise AutomationTickBlocked("Broker commission specification is unavailable.")
    kind = commission.get("commission_type")
    if kind == "undefined":
        return Decimal("0")
    value = commission.get("commission_value")
    if kind not in {"per_lot_per_side", "per_lot_per_trade", "per_million_usd"}:
        raise AutomationTickBlocked("Broker commission mode is unsupported.")
    if not isinstance(value, dict) or value.get("currency") != "USD":
        raise AutomationTickBlocked("USD commission specification is unavailable.")
    amount = _decimal(value.get("amount"), "Broker commission amount")
    if amount < 0:
        raise AutomationTickBlocked("Broker commission amount is negative.")
    if kind == "per_lot_per_side":
        return amount * 2
    if kind == "per_lot_per_trade":
        return amount
    return amount * contract * entry / Decimal("1000000")


def calculate_demo_volume(*, account: dict, conditions: dict, snapshot: dict,
                          plan: dict, quote: dict, deviation: int = 20) -> str | None:
    """Return a broker-step-valid volume at or below 1% stop risk and buffered margin.

    None means that the broker minimum lot, account currency, commission, risk,
    or margin specification cannot safely support this trade.
    """
    try:
        settings = account.get("settings") if isinstance(account, dict) else None
        account_state = snapshot.get("account_state") if isinstance(snapshot, dict) else None
        if (not isinstance(settings, dict) or settings.get("currency") != "USD"
                or not isinstance(account_state, dict)
                or conditions.get("instrument") != "EURUSD"
                or conditions.get("calc_mode") != "forex"
                or conditions.get("quote_currency") != "USD"
                or conditions.get("margin_currency") != "EUR"):
            return None
        digits = conditions.get("point_digits")
        if not isinstance(digits, int) or isinstance(digits, bool) or not 1 <= digits <= 8:
            return None
        if not isinstance(deviation, int) or isinstance(deviation, bool) or not 0 <= deviation <= 1000:
            return None
        equity = _decimal(account_state.get("equity"), "Account equity")
        used_margin = _decimal(account_state.get("used_margin"), "Used margin")
        contract = _decimal(conditions.get("contract_size"), "Contract size")
        entry = _decimal(plan.get("entry_reference"), "Entry price")
        stop = _decimal(plan.get("stop_loss"), "Stop loss")
        ask = _decimal(quote.get("ask"), "Ask price")
        volume_min = _decimal(conditions.get("volume_min"), "Minimum volume")
        volume_max = _decimal(conditions.get("volume_max"), "Maximum volume")
        volume_step = _decimal(conditions.get("volume_step"), "Volume step")
        leverage = _decimal(settings.get("leverage"), "Account leverage")
        if (min(equity, contract, entry, stop, ask, volume_min, volume_max,
                volume_step, leverage) <= 0 or used_margin < 0
                or volume_min > volume_max or volume_step <= 0 or used_margin >= equity):
            return None
        commission = _commission_per_lot(conditions, entry, contract)
        point = Decimal(10) ** (-digits)
        buffered_distance = abs(entry - stop) + (Decimal(deviation) + 2) * point
        loss_per_lot = contract * buffered_distance + commission
        if loss_per_lot <= 0:
            return None
        risk_budget = equity * Decimal("0.01")
        raw_volume = risk_budget / loss_per_lot
        # The lifecycle closes exactly 50% at 1:2. Both halves must each be
        # valid broker lots, so size in pairs of valid half-position steps.
        half_max = volume_max / Decimal("2")
        half_budget = min(raw_volume / Decimal("2"), half_max)
        if half_budget < volume_min or half_max < volume_min:
            return None
        half_steps = ((half_budget - volume_min) / volume_step).to_integral_value(
            rounding=ROUND_FLOOR
        )
        half_volume = volume_min + half_steps * volume_step
        volume = half_volume * Decimal("2")
        if volume < volume_min * 2 or volume > volume_max:
            return None
        full_steps = (volume - volume_min) / volume_step
        half_steps_check = (half_volume - volume_min) / volume_step
        if (full_steps != full_steps.to_integral_value()
                or half_steps_check != half_steps_check.to_integral_value()):
            return None
        estimated_loss = volume * loss_per_lot
        if estimated_loss > risk_budget:
            return None
        effective_leverage = min(leverage, Decimal("200"))
        required_margin = volume * contract * ask / effective_leverage * Decimal("1.25")
        if equity - used_margin < required_margin:
            return None
        # The independent preflight recomputes this amount from fresh broker data.
        intent = {
            "volume": format(volume, "f"), "price": format(entry, "f"),
            "stop_loss_price": format(stop, "f"), "deviation": str(deviation),
        }
        proposed = _eurusd_proposed_risk_percent(
            account=account, conditions=conditions, intent=intent, equity=equity,
        )
        if _decimal(proposed, "Proposed risk") > Decimal("1"):
            return None
        return format(volume, "f")
    except (AutomationTickBlocked, InvalidOperation, TypeError, ValueError, KeyError, ArithmeticError):
        return None


async def run_automation_tick(env, journal, *, clock_ms=None) -> dict:
    """Run one durable scan→strategy→risk→DEMO execution cycle."""
    now = clock_ms or (lambda: time.time_ns() // 1_000_000)
    values = _env_values(env)
    if not _execution_authorized(values):
        return {"state": "LOCKED", "reason": "DEMO execution authorization is not enabled."}
    if not callable(getattr(journal, "record_account_snapshot", None)) or not callable(
        getattr(journal, "get_risk_state", None)
    ) or not callable(getattr(journal, "get_intent", None)):
        return {"state": "LOCKED", "reason": "Persistent DEMO risk and intent journal is unavailable."}

    config = BackendConfig.from_environment(values)
    client = AsyncExnessReadOnlyClient(config.exness)
    market = AsyncExnessMarketData(client)
    account = await cached_account(client, config.exness.account_id)
    account_at = now()
    if (not isinstance(account, dict)
            or str(account.get("account_id", "")) != config.exness.account_id
            or account.get("is_demo") is not True):
        return {"state": "NO_TRADE", "reason": "Exness did not reconfirm the configured DEMO account."}
    settings = account.get("settings")
    if (not isinstance(settings, dict) or settings.get("account_status") != "active"
            or settings.get("trade_mode") != "enabled"):
        return {"state": "NO_TRADE", "reason": "DEMO account trading permission is not active."}

    instruments = await cached_instruments(market, config.exness.account_id)
    conditions = await cached_conditions(market, config.exness.account_id, "EURUSD")
    conditions_at = now()
    if ("EURUSD" not in instruments or conditions.get("trade_mode") != "enabled"
            or conditions.get("exec_mode") != "instant"):
        return {"state": "NO_TRADE", "reason": "EURUSD is not enabled for the required broker execution mode."}

    snapshot = await cached_snapshot(client, config.exness.account_id)
    snapshot_at = now()
    validate_trading_state_snapshot({
        "event_type": "trading_state_snapshot", "payload": snapshot,
    })
    positions = snapshot.get("positions")
    account_state = snapshot.get("account_state")
    if not isinstance(positions, list) or not isinstance(account_state, dict):
        return {"state": "NO_TRADE", "reason": "Signed broker position or account state is unavailable."}
    open_eurusd_positions = sum(
        1 for p in positions if isinstance(p, dict)
        and p.get("instrument") == "EURUSD" and p.get("state") == "open"
    )
    if open_eurusd_positions >= 2:
        return {"state": "MONITORING", "reason": "The two-position EURUSD capacity is full; existing positions remain monitored."}

    stream = CloudflareExnessStream(client)
    try:
        await stream.connect_ticks(("EURUSD",))
        quote = await stream.receive_strategy_quote("EURUSD", timeout_seconds=5)
    finally:
        await stream.close()
    quote_at = quote.get("timestamp_ms") if isinstance(quote, dict) else None
    if (not isinstance(quote, dict) or quote.get("source") != "EXNESS_SIGNED_TICKS"
            or not isinstance(quote_at, int) or isinstance(quote_at, bool)
            or quote_at <= 0 or quote_at > now() or now() - quote_at > 3000):
        return {"state": "NO_TRADE", "reason": "Fresh signed EURUSD quote is unavailable."}

    requests = (("M15", 60, 15 * 60_000),
                ("H1", 205, 60 * 60_000),
                ("H4", 205, 4 * 60 * 60_000))
    candles = {}
    for timeframe, count, interval_ms in requests:
        start_ms = quote_at - (count + 2) * interval_ms
        start = datetime.fromtimestamp(
            start_ms / 1000.0, tz=timezone.utc,
        ).isoformat(timespec="milliseconds").replace("+00:00", "Z")
        candles[timeframe] = await cached_candles(
            market, config.exness.account_id, instrument="EURUSD",
            timeframe=timeframe, from_time=start, count=count, price_type="bid",
        )
    strategy_snapshot = {
        "symbol": "EURUSD", "account_mode": "DEMO",
        "source": "EXNESS_SIGNED_READ_ONLY",
        "quote_source": "EXNESS_SIGNED_TICKS",
        "timestamp_ms": quote_at, "bid": quote["bid"], "ask": quote["ask"],
        "candles": candles["M15"], "candles_h1": candles["H1"],
        "candles_h4": candles["H4"], "candles_closed": True,
    }
    from backend.calendar_client import PublicEconomicCalendar, CalendarProviderError
    try:
        clearance = await PublicEconomicCalendar().clearance(now_ms=quote_at)
    except CalendarProviderError:
        return {"state": "NO_TRADE", "reason": "Economic calendar clearance is unavailable; no-trade required."}
    context = derive_strategy_context(
        strategy_snapshot, news_clearance=clearance,
        expected_news_source=clearance.get("source"),
        execution_price_valid=True,
    )
    if not context:
        return {"state": "NO_TRADE", "reason": "Signed closed-candle strategy context is incomplete or stale."}
    strategy_snapshot["strategy_context"] = context
    plan = build_trade_plan(strategy_snapshot, quote, now_ms=now())
    balance = account_state.get("balance")
    equity = account_state.get("equity")
    digest = hashlib.sha256(
        f"{snapshot_at}|{balance}|{equity}".encode("utf-8")
    ).hexdigest()[:16]
    await journal.record_account_snapshot(
        f"automation-scan-{snapshot_at}-{digest}", snapshot_at, balance, equity,
    )
    if plan.get("allowed") is not True:
        return {"state": "SCANNING", "reason": plan.get("reason", "No complete strategy setup.")}

    volume = calculate_demo_volume(
        account=account, conditions=conditions, snapshot=snapshot,
        plan=plan, quote=quote,
    )
    if volume is None:
        return {"state": "NO_TRADE", "reason": "Broker minimum lot, 1% risk, commission or margin checks did not pass."}
    risk = await journal.get_risk_state(
        now_ms=now(), open_positions=len(positions), martingale_detected=False,
        proposed_volume=volume, risk_percent=1.0,
    )
    if not isinstance(risk, dict) or risk.get("allowed") is not True:
        return {"state": "NO_TRADE", "reason": "Persistent daily, weekly, drawdown or anti-martingale limits blocked entry."}

    digits = conditions.get("point_digits")
    if not isinstance(digits, int) or isinstance(digits, bool) or not 1 <= digits <= 8:
        return {"state": "NO_TRADE", "reason": "Broker price precision is unavailable."}
    entry = _price_text(plan["entry_reference"], digits)
    stop = _price_text(plan["stop_loss"], digits)
    target_1 = _price_text(plan["take_profit_1"], digits)
    target_2 = _price_text(plan["take_profit_2"], digits)
    # Stable per-closed-M15-candle identity prevents repeat submissions after
    # duplicate alarms or Worker restarts. Existing intents are never replayed.
    last_candle = candles["M15"][-1]
    candle_key = str(last_candle.get("time"))
    # One idempotency identity per closed M15 signal candle, independent of
    # tick-to-tick price movement. An uncertain submission is never retried
    # under a new key during the same signal candle.
    digest = hashlib.sha256(
        f"EURUSD|{candle_key}|{plan.get('side')}".encode("utf-8")
    ).hexdigest()[:32]
    intent_id = "isaac-" + digest
    idempotency_key = "isaac-order-" + digest
    existing = await journal.get_intent(intent_id)
    if existing is not None:
        return {"state": "SCANNING", "reason": "This closed M15 signal already has a durable intent; no retry was sent."}

    order_plan = dict(plan)
    order_plan.update({
        "entry_reference": entry, "stop_loss": stop,
        "take_profit_1": target_1, "take_profit_2": target_2,
    })
    intent = {
        "instrument": "EURUSD", "side": plan["side"], "volume": volume,
        "price": entry, "deviation": "20", "stop_loss_price": stop,
        "take_profit_1": target_1,
    }
    risk_pct = _eurusd_proposed_risk_percent(
        account=account, conditions=conditions, intent=intent, equity=equity,
    )
    intent["take_profit_price"] = target_2
    margin = build_eur_usd_margin_evidence(
        account=account, conditions=conditions, quote=quote,
        snapshot=snapshot, intent=intent, checked_at_ms=now(),
    )
    if (margin.get("sufficient") is not True
            or Decimal(risk_pct) > Decimal("1")):
        return {"state": "NO_TRADE", "reason": "Independent stop-risk or buffered margin estimate failed."}

    runtime = await create_demo_execution_coordinator(
        config=config, journal=journal, enabled=True, operator_authorized=True,
    )
    try:
        result = await runtime["coordinator"].open_position(
            intent_id=intent_id, idempotency_key=idempotency_key,
            plan=order_plan, requested_volume=volume,
            entry_price=entry, deviation="20",
        )
        return {"state": "POSITION_MONITORING", **result}
    finally:
        if runtime.get("stream") is not None:
            await runtime["stream"].close()
