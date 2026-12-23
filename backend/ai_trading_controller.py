"""Independent Groq-assisted EURUSD DEMO trader.

The model proposes a decision and lot size only. Signed broker evidence,
calendar/session gates, deterministic risk limits and the common execution
coordinator remain authoritative. This module never sends broker requests
directly.
"""
from __future__ import annotations

import hashlib
import json
import re
import time
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation

import httpx

from backend.config import BackendConfig
from backend.calendar_client import PublicEconomicCalendar
from backend.demo_preflight import build_eur_usd_margin_evidence
from backend.automation_controller import (
    _eurusd_proposed_risk_percent,
    _price_text,
    calculate_demo_volume,
)
from exness_api.async_market_data import AsyncExnessMarketData
from exness_api.async_read_only_client import AsyncExnessReadOnlyClient
from exness_api.cloudflare_stream_client import CloudflareExnessStream
from exness_api.stream_validation import validate_trading_state_snapshot
from strategy.strategy_engine import derive_strategy_context
from backend.shared_exness_cache import (
    read_account as cached_account,
    read_instruments as cached_instruments,
    read_instrument_conditions as cached_conditions,
    read_trading_snapshot as cached_snapshot,
    read_candles as cached_candles,
)

GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"
GROQ_MODEL = "openai/gpt-oss-20b"
PIP = Decimal("0.0001")


def _env_values(env) -> dict[str, str]:
    names = (
        "ISAAC_DIAGNOSTIC_TOKEN", "ISAAC_BACKEND_BEARER_TOKEN",
        "EXN_API_KEY", "EXN_PRIVATE_KEY", "EXN_ACCOUNT_ID",
        "EXN_DEMO_ACCOUNT_ID", "EXN_DISCOVERY_BASE_URL",
        "ISAAC_DEMO_EXECUTION_ENABLED", "ISAAC_WORKER_NAME", "ISAAC_WORKER_MODE", "GROQ_KEY",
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


def _validated_ai_decision(value):
    if not isinstance(value, dict):
        raise ValueError("AI response must be a JSON object.")
    action = value.get("decision")
    if action not in {"BUY", "SELL", "NO_TRADE"}:
        raise ValueError("AI response has an unsupported decision.")
    reason = value.get("reason")
    confidence = value.get("confidence")
    if not isinstance(reason, str) or not reason.strip() or len(reason) > 500:
        raise ValueError("AI explanation is missing or too long.")
    if (not isinstance(confidence, (int, float)) or isinstance(confidence, bool)
            or not 0 <= confidence <= 100):
        raise ValueError("AI confidence is invalid.")
    if action == "NO_TRADE":
        return {"decision": action, "reason": reason.strip(), "confidence": confidence}
    lot = value.get("lot_size")
    stop_pips = value.get("stop_loss_pips")
    if not isinstance(lot, str) or len(lot) > 16:
        raise ValueError("AI lot size must be an explicit decimal string.")
    if not re.fullmatch(r"(?:0|[1-9][0-9]*)(?:\.[0-9]+)?", lot):
        raise ValueError("AI lot size must use plain decimal notation.")
    try:
        lot_value = Decimal(lot)
        stop_value = Decimal(str(stop_pips))
    except (InvalidOperation, TypeError, ValueError):
        raise ValueError("AI lot or stop distance is malformed.") from None
    if (not lot_value.is_finite() or lot_value <= 0
            or not stop_value.is_finite() or stop_value < 12 or stop_value > 18):
        raise ValueError("AI lot or stop distance is outside the approved range.")
    return {
        "decision": action, "lot_size": lot,
        "stop_loss_pips": stop_value,
        "reason": reason.strip(), "confidence": confidence,
    }


async def _ask_groq(api_key: str, *, context: dict, quote: dict,
                    account: dict, conditions: dict, candles: dict) -> dict:
    """Ask the model for a constrained analysis proposal; never execute its text."""
    market = {
        "symbol": "EURUSD",
        "account_mode": "DEMO",
        "quote": {"bid": quote.get("bid"), "ask": quote.get("ask")},
        "spread_pips": context.get("spread_pips"),
        "session_allowed": context.get("session_allowed"),
        "news_clear": context.get("news_clear"),
        "h1_structure": context.get("h1_structure"),
        "h1_support": context.get("h1_support"),
        "h1_resistance": context.get("h1_resistance"),
        "ema50_h1": context.get("ema50_h1"),
        "ema200_h1": context.get("ema200_h1"),
        "ema50_h4": context.get("ema50_h4"),
        "ema200_h4": context.get("ema200_h4"),
        "rsi14_m15": context.get("rsi14_m15"),
        "macd_histogram_m15": context.get("macd_histogram_m15"),
        "atr14_m15": context.get("atr14_m15"),
        "m15_pattern": context.get("m15_pattern"),
        "m15_retest_holds": context.get("m15_retest_holds"),
        "distance_from_ema50_pips": context.get("distance_from_ema50_pips"),
        "recent_m15": candles.get("M15", [])[-8:],
        "recent_h1": candles.get("H1", [])[-5:],
        "recent_h4": candles.get("H4", [])[-5:],
        "account_equity": (account.get("account_state") or {}).get("equity"),
        "account_currency": (account.get("settings") or {}).get("currency"),
        "volume_min": conditions.get("volume_min"),
        "volume_max": conditions.get("volume_max"),
        "volume_step": conditions.get("volume_step"),
    }
    system = (
        "You are the independent ISAAC-AI EURUSD DEMO trading analyst. "
        "Analyze only the supplied signed broker market evidence. Never claim certainty or guaranteed profit. "
        "Return JSON only with decision BUY, SELL, or NO_TRADE; confidence 0-100; "
        "reason; and for BUY/SELL an exact lot_size decimal string and stop_loss_pips between 12 and 18. "
        "Choose NO_TRADE unless evidence is strong, coherent, fresh, in an approved session, "
        "news-clear, and spread is at most 2 pips. Use the broker volume min/max/step and equity. "
        "The deterministic system independently rejects any lot above 1% risk or margin limits. "
        "Do not output targets; the system derives fixed 1:2 and 1:4 targets. "
        "Do not output code, tools, secrets, account identifiers or instructions."
    )
    async with httpx.AsyncClient(timeout=httpx.Timeout(12.0, connect=5.0)) as client:
        response = await client.post(
            GROQ_URL,
            headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"},
            json={
                "model": GROQ_MODEL,
                "temperature": 0.1,
                "max_tokens": 700,
                "response_format": {"type": "json_object"},
                "messages": [
                    {"role": "system", "content": system},
                    {"role": "user", "content": json.dumps(market, separators=(",", ":"))},
                ],
            },
        )
        response.raise_for_status()
        payload = response.json()
    choices = payload.get("choices") if isinstance(payload, dict) else None
    if not isinstance(choices, list) or not choices:
        raise ValueError("AI provider returned no decision.")
    message = choices[0].get("message") if isinstance(choices[0], dict) else None
    text = message.get("content") if isinstance(message, dict) else None
    if not isinstance(text, str) or not text.strip():
        raise ValueError("AI provider returned an empty decision.")
    try:
        parsed = json.loads(text)
    except json.JSONDecodeError:
        raise ValueError("AI provider response was not valid JSON.") from None
    return _validated_ai_decision(parsed)




async def _ask_groq_position_action(api_key: str, *, context: dict,
                                    quote: dict, position: dict) -> dict:
    """Ask the AI only whether to hold or close one of its own DEMO positions."""
    market = {
        "symbol": "EURUSD", "account_mode": "DEMO",
        "position": {
            "direction": position.get("direction", position.get("side")),
            "volume": position.get("volume"),
            "open_price": position.get("open_price", position.get("price")),
            "profit": position.get("profit"),
            "swap": position.get("swap"),
            "commission": position.get("commission"),
        },
        "quote": {"bid": quote.get("bid"), "ask": quote.get("ask")},
        "h1_structure": context.get("h1_structure"),
        "ema50_h1": context.get("ema50_h1"),
        "ema200_h1": context.get("ema200_h1"),
        "ema50_h4": context.get("ema50_h4"),
        "ema200_h4": context.get("ema200_h4"),
        "rsi14_m15": context.get("rsi14_m15"),
        "macd_histogram_m15": context.get("macd_histogram_m15"),
        "atr14_m15": context.get("atr14_m15"),
        "news_clear": context.get("news_clear"),
        "session_allowed": context.get("session_allowed"),
    }
    system = (
        "You are managing only the supplied ISAAC-AI EURUSD DEMO position. "
        "Return JSON only: decision HOLD or CLOSE, confidence 0-100, and a short reason. "
        "Choose CLOSE only when fresh supplied evidence clearly invalidates the position thesis. "
        "Never manage a position that is not supplied. Never claim certainty or guaranteed profit."
    )
    async with httpx.AsyncClient(timeout=httpx.Timeout(12.0, connect=5.0)) as client:
        response = await client.post(
            GROQ_URL,
            headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"},
            json={
                "model": GROQ_MODEL, "temperature": 0.1, "max_tokens": 300,
                "response_format": {"type": "json_object"},
                "messages": [
                    {"role": "system", "content": system},
                    {"role": "user", "content": json.dumps(market, separators=(",", ":"))},
                ],
            },
        )
        response.raise_for_status()
        payload = response.json()
    choices = payload.get("choices") if isinstance(payload, dict) else None
    message = choices[0].get("message") if isinstance(choices, list) and choices and isinstance(choices[0], dict) else None
    content = message.get("content") if isinstance(message, dict) else None
    if not isinstance(content, str) or not content.strip():
        raise ValueError("AI position manager returned no decision.")
    try:
        decision = json.loads(content)
    except json.JSONDecodeError:
        raise ValueError("AI position manager response was not valid JSON.") from None
    if not isinstance(decision, dict) or decision.get("decision") not in {"HOLD", "CLOSE"}:
        raise ValueError("AI position manager returned an unsupported action.")
    confidence = decision.get("confidence")
    reason = decision.get("reason")
    if (not isinstance(confidence, (int, float)) or isinstance(confidence, bool)
            or not 0 <= confidence <= 100 or not isinstance(reason, str)
            or not reason.strip() or len(reason) > 500):
        raise ValueError("AI position manager response failed validation.")
    return {"decision": decision["decision"], "confidence": confidence,
            "reason": reason.strip()}


async def run_ai_trading_tick(env, journal, *, clock_ms=None) -> dict:
    """One independent AI decision cycle through the common DEMO execution path."""
    now = clock_ms or (lambda: time.time_ns() // 1_000_000)
    values = _env_values(env)
    if not _execution_authorized(values):
        return {"state": "LOCKED", "reason": "DEMO execution authorization is not enabled."}
    api_key = values.get("GROQ_KEY", "")
    if len(api_key) < 20:
        return {"state": "LOCKED", "reason": "Server-side AI provider key is unavailable."}
    if not callable(getattr(journal, "record_account_snapshot", None)) or not callable(
        getattr(journal, "get_risk_state", None)
    ) or not callable(getattr(journal, "get_intent", None)) or not callable(
        getattr(journal, "list_managed_positions", None)
    ):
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
    if not isinstance(settings, dict) or settings.get("account_status") != "active" or settings.get("trade_mode") != "enabled":
        return {"state": "NO_TRADE", "reason": "DEMO account trading permission is not active."}

    instruments = await cached_instruments(market, config.exness.account_id)
    conditions = await cached_conditions(market, config.exness.account_id, "EURUSD")
    if ("EURUSD" not in instruments or conditions.get("trade_mode") != "enabled"
            or conditions.get("exec_mode") != "instant"):
        return {"state": "NO_TRADE", "reason": "EURUSD is not enabled for the required broker execution mode."}

    snapshot = await cached_snapshot(client, config.exness.account_id)
    snapshot_at = now()
    validate_trading_state_snapshot({"event_type": "trading_state_snapshot", "payload": snapshot})
    positions = snapshot.get("positions")
    account_state = snapshot.get("account_state")
    if not isinstance(positions, list) or not isinstance(account_state, dict):
        return {"state": "NO_TRADE", "reason": "Signed broker position or account state is unavailable."}
    open_eurusd = [
        p for p in positions if isinstance(p, dict)
        and p.get("instrument") == "EURUSD" and p.get("state") == "open"
    ]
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
        start = datetime.fromtimestamp(start_ms / 1000.0, tz=timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")
        candles[timeframe] = await cached_candles(
            market, config.exness.account_id, instrument="EURUSD",
            timeframe=timeframe, from_time=start, count=count, price_type="bid",
        )

    strategy_snapshot = {
        "symbol": "EURUSD", "account_mode": "DEMO",
        "source": "EXNESS_SIGNED_READ_ONLY", "quote_source": "EXNESS_SIGNED_TICKS",
        "timestamp_ms": quote_at, "bid": quote["bid"], "ask": quote["ask"],
        "candles": candles["M15"], "candles_h1": candles["H1"],
        "candles_h4": candles["H4"], "candles_closed": True,
    }
    calendar = PublicEconomicCalendar()
    try:
        clearance = await calendar.clearance(now_ms=quote_at)
    except Exception:
        # Existing AI positions may still need a discretionary close when the
        # calendar feed is unavailable; the missing news proof blocks entries.
        clearance = {}
    context = derive_strategy_context(
        strategy_snapshot, news_clearance=clearance,
        expected_news_source=clearance.get("source") if isinstance(clearance, dict) else None,
        execution_price_valid=True,
    )
    if not context:
        return {"state": "NO_TRADE", "reason": "Signed closed-candle strategy context is incomplete or stale."}
    # AI may close only positions whose durable intent was created by this AI mode.
    managed = await journal.list_managed_positions()
    managed_positions = managed.get("positions") if isinstance(managed, dict) else None
    if not isinstance(managed_positions, list):
        return {"state": "NO_TRADE", "reason": "Durable AI position ownership could not be verified."}
    for managed_position in managed_positions:
        if not isinstance(managed_position, dict) or managed_position.get("execution_mode") != "ai":
            continue
        broker_position = next((p for p in open_eurusd
                                if str(p.get("position_id")) == str(managed_position.get("position_id"))), None)
        if not isinstance(broker_position, dict):
            continue
        position_decision = await _ask_groq_position_action(
            api_key, context=context, quote=quote, position=broker_position,
        )
        if position_decision["decision"] == "CLOSE" and position_decision["confidence"] >= 70:
            direction = str(broker_position.get("direction", broker_position.get("side", ""))).lower()
            close_price = quote.get("bid") if direction in {"buy", "long"} else quote.get("ask") if direction in {"sell", "short"} else None
            if close_price is None:
                return {"state": "NO_TRADE", "reason": "AI close direction could not be reconciled to the broker position."}
            close_identity = hashlib.sha256(
                f"{managed_position['intent_id']}|AI_CLOSE|{quote_at}".encode("utf-8")
            ).hexdigest()[:28]
            from backend.demo_runtime import create_demo_execution_coordinator
            close_runtime = await create_demo_execution_coordinator(
                config=config, journal=journal, enabled=True, operator_authorized=True,
                calendar_provider=calendar, clock_ms=clock_ms,
            )
            try:
                closed = await close_runtime["coordinator"].close_position(
                    intent_id=managed_position["intent_id"],
                    position_id=str(managed_position["position_id"]),
                    idempotency_key="isaac-close-" + close_identity,
                    close_price=format(Decimal(str(close_price)), "f"),
                    deviation="20",
                    execution_mode="ai",
                )
                return {"state": "CLOSED", "decision": "CLOSE",
                        "reason": position_decision["reason"], **closed}
            finally:
                if close_runtime.get("stream") is not None:
                    await close_runtime["stream"].close()

    # Existing AI-owned positions must be evaluated for safe management even
    # when the account is at capacity. The limit applies only to new entries.
    if len(open_eurusd) >= 2:
        return {"state": "RISK_LIMIT", "reason": "The two-position account limit is already reached."}

    if (context.get("session_allowed") is not True or context.get("news_clear") is not True
            or context.get("spread_pips", 99) > 2.0 or context.get("data_quality_ok") is not True):
        return {"state": "NO_TRADE", "reason": "Session, economic-news, spread or data-quality gate blocked AI entry."}

    decision = await _ask_groq(
        api_key, context=context, quote=quote, account=snapshot,
        conditions=conditions, candles=candles,
    )
    if decision["decision"] == "NO_TRADE" or decision["confidence"] < 65:
        return {"state": "SCANNING", "reason": decision["reason"][:220], "decision": "NO_TRADE"}

    side = "buy" if decision["decision"] == "BUY" else "sell"
    entry_value = Decimal(str(quote["ask"] if side == "buy" else quote["bid"]))
    stop_distance = decision["stop_loss_pips"] * PIP
    stop_value = entry_value - stop_distance if side == "buy" else entry_value + stop_distance
    direction = Decimal("1") if side == "buy" else Decimal("-1")
    target_1 = entry_value + direction * stop_distance * Decimal("2")
    target_2 = entry_value + direction * stop_distance * Decimal("4")
    plan = {
        "allowed": True, "symbol": "EURUSD", "account_mode": "DEMO",
        "side": side, "entry_reference": float(entry_value),
        "stop_loss": float(stop_value),
        "stop_distance_pips": float(decision["stop_loss_pips"]),
        "take_profit_1": float(target_1), "take_profit_2": float(target_2),
        "target_1_reward_risk": 2.0, "target_2_reward_risk": 4.0,
        "strategy": "ISAAC_GROQ_INDEPENDENT_AI", "execution_mode": "ai",
        "decision_reason": decision["reason"][:500],
    }

    lot = Decimal(decision["lot_size"])
    volume_min = Decimal(str(conditions.get("volume_min")))
    volume_max = Decimal(str(conditions.get("volume_max")))
    volume_step = Decimal(str(conditions.get("volume_step")))
    if (not all(x.is_finite() for x in (lot, volume_min, volume_max, volume_step))
            or lot < volume_min or lot > volume_max or volume_step <= 0
            or (lot - volume_min) % volume_step != 0
            or (lot / Decimal("2") - volume_min) % volume_step != 0):
        return {"state": "NO_TRADE", "reason": "AI-selected lot is not valid for the broker step or protected partial-close size."}

    balance, equity = account_state.get("balance"), account_state.get("equity")
    digest = hashlib.sha256(f"{snapshot_at}|{balance}|{equity}".encode("utf-8")).hexdigest()[:16]
    await journal.record_account_snapshot(f"ai-scan-{snapshot_at}-{digest}", snapshot_at, balance, equity)

    max_volume = calculate_demo_volume(
        account=account, conditions=conditions, snapshot=snapshot,
        plan=plan, quote=quote,
    )
    if max_volume is None or lot > Decimal(max_volume):
        return {"state": "NO_TRADE", "reason": "AI-selected lot exceeds the independently calculated 1% risk or margin limit."}
    risk = await journal.get_risk_state(
        now_ms=now(), open_positions=len(open_eurusd),
        martingale_detected=False, proposed_volume=decision["lot_size"],
        risk_percent=1.0,
    )
    if not isinstance(risk, dict) or risk.get("allowed") is not True:
        return {"state": "NO_TRADE", "reason": "Persistent daily, weekly, drawdown or anti-martingale limits blocked AI entry."}

    digits = conditions.get("point_digits")
    if not isinstance(digits, int) or isinstance(digits, bool) or not 1 <= digits <= 8:
        return {"state": "NO_TRADE", "reason": "Broker price precision is unavailable."}
    entry = _price_text(entry_value, digits)
    stop = _price_text(stop_value, digits)
    target_1_text = _price_text(target_1, digits)
    target_2_text = _price_text(target_2, digits)
    plan.update({
        "entry_reference": entry, "stop_loss": stop,
        "take_profit_1": target_1_text, "take_profit_2": target_2_text,
    })
    intent = {
        "instrument": "EURUSD", "side": side, "volume": decision["lot_size"],
        "price": entry, "deviation": "20", "stop_loss_price": stop,
        "take_profit_1": target_1_text, "take_profit_price": target_2_text,
    }
    risk_pct = _eurusd_proposed_risk_percent(
        account=account, conditions=conditions, intent=intent, equity=equity,
    )
    margin = build_eur_usd_margin_evidence(
        account=account, conditions=conditions, quote=quote,
        snapshot=snapshot, intent=intent, checked_at_ms=now(),
    )
    if margin.get("sufficient") is not True or Decimal(risk_pct) > Decimal("1"):
        return {"state": "NO_TRADE", "reason": "Independent AI stop-risk or buffered margin estimate failed."}

    last_candle = candles["M15"][-1]
    candle_key = str(last_candle.get("time"))
    identity = hashlib.sha256(
        f"EURUSD|AI|{candle_key}|{side}".encode("utf-8")
    ).hexdigest()[:32]
    intent_id = "isaac-ai-" + identity
    idempotency_key = "isaac-order-" + identity
    if await journal.get_intent(intent_id) is not None:
        return {"state": "SCANNING", "reason": "AI already has a durable intent for this closed M15 candle."}

    from backend.demo_runtime import create_demo_execution_coordinator
    runtime = await create_demo_execution_coordinator(
        config=config, journal=journal, enabled=True, operator_authorized=True,
        calendar_provider=calendar, clock_ms=clock_ms,
    )
    try:
        result = await runtime["coordinator"].open_position(
            intent_id=intent_id, idempotency_key=idempotency_key,
            plan=plan, requested_volume=decision["lot_size"],
            entry_price=entry, deviation="20", execution_mode="ai",
        )
        return {
            "state": "POSITION_MONITORING", "decision": decision["decision"],
            "confidence": decision["confidence"], "reason": decision["reason"],
            **result,
        }
    finally:
        if runtime.get("stream") is not None:
            await runtime["stream"].close()
