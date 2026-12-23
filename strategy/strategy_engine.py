"""Deterministic, fail-closed EURUSD strategy and risk primitives.

This module produces analysis only. It never submits, modifies, or closes orders.
A signal is possible only when every required, independently sourced field exists.
"""
from __future__ import annotations

import math
import time
from dataclasses import dataclass
from typing import Any

from exness_api.economic_calendar import CalendarEvidenceError, validate_calendar_clearance


PIP = 0.0001
ENGINE_VERSION = "1.1.0"


@dataclass(frozen=True)
class RiskDecision:
    allowed: bool
    reasons: tuple[str, ...]


@dataclass(frozen=True)
class VolumeDecision:
    allowed: bool
    volume: float
    risk_amount: float
    estimated_loss: float
    reason: str


def _finite_number(value: Any) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value)


def _missing(context: dict, keys: tuple[str, ...]) -> list[str]:
    return [key for key in keys if key not in context or context[key] is None]


def evaluate_eurusd(snapshot: dict, *, now_ms: int | None = None, max_spread_pips: float = 2.0) -> dict:
    """Evaluate only the specified H1/H4 trend + M15 breakout/retest baseline."""
    now = time.time_ns() // 1_000_000 if now_ms is None else now_ms
    if snapshot.get("symbol") != "EURUSD":
        return _no_trade("Only EURUSD is permitted.")
    if snapshot.get("account_mode") != "DEMO":
        return _no_trade("DEMO account data is required.")
    stamp = snapshot.get("timestamp_ms")
    if not isinstance(stamp, int) or isinstance(stamp, bool) or stamp <= 0 or stamp > now or now - stamp > 10_000:
        return _no_trade("Market snapshot is missing, future-dated or stale.")

    ctx = snapshot.get("strategy_context")
    if not isinstance(ctx, dict):
        return _no_trade("Strategy context is not yet published by the verified broker market-data adapter.")
    required = (
        "h1_close", "h4_close", "ema50_h1", "ema200_h1", "ema50_h4", "ema200_h4",
        "h1_structure", "h1_resistance", "h1_support", "m15_breakout_close",
        "m15_retest_holds", "m15_pattern", "rsi14_m15", "distance_from_ema50_pips",
        "spread_pips", "session_allowed", "data_quality_ok",
        "execution_price_valid",
    )
    missing = _missing(ctx, required)
    if missing:
        return _no_trade("Missing mandatory strategy evidence: " + ", ".join(missing) + ".")
    numeric = (
        "h1_close", "h4_close", "ema50_h1", "ema200_h1", "ema50_h4", "ema200_h4",
        "h1_resistance", "h1_support", "m15_breakout_close", "rsi14_m15",
        "distance_from_ema50_pips", "spread_pips",
    )
    if any(not _finite_number(ctx.get(key)) for key in numeric):
        return _no_trade("Invalid or non-finite strategy evidence.")
    positive_prices = ("h1_close", "h4_close", "ema50_h1", "ema200_h1", "ema50_h4", "ema200_h4", "h1_resistance", "h1_support", "m15_breakout_close")
    if any(ctx[key] <= 0 for key in positive_prices):
        return _no_trade("Price and moving-average evidence must be positive.")
    if not 0 <= ctx["rsi14_m15"] <= 100:
        return _no_trade("RSI evidence is outside its valid 0–100 range.")
    if ctx["h1_support"] >= ctx["h1_resistance"]:
        return _no_trade("Support/resistance levels are inverted or equal.")
    if not isinstance(ctx["h1_structure"], str) or not isinstance(ctx["m15_pattern"], str):
        return _no_trade("Structure and candle-pattern evidence must be explicit text.")
    if not all(isinstance(ctx.get(key), bool) for key in (
        "m15_retest_holds", "session_allowed", "data_quality_ok", "execution_price_valid"
    )):
        return _no_trade("Strategy gate flags must be explicit true/false values.")
    if ctx["spread_pips"] < 0 or ctx["distance_from_ema50_pips"] < 0:
        return _no_trade("Negative spread or EMA distance is invalid.")
    if not _finite_number(max_spread_pips) or max_spread_pips <= 0:
        return _no_trade("Configured spread limit is invalid.")
    if ctx["spread_pips"] > max_spread_pips:
        return _no_trade("Spread exceeds the configured maximum.")
    if not ctx["session_allowed"]:
        return _no_trade("Outside an approved trading session.")
    if not ctx["data_quality_ok"]:
        return _no_trade("Market data quality gate failed.")
    if not ctx["execution_price_valid"]:
        return _no_trade("Execution price moved outside the permitted range.")

    if ctx["h1_structure"] not in ("BULLISH", "BEARISH"):
        return _no_trade("H1 structure is not objectively classified.")
    buy_trend = (
        ctx["h1_close"] > ctx["ema50_h1"] and ctx["h1_close"] > ctx["ema200_h1"]
        and ctx["h4_close"] > ctx["ema50_h4"] and ctx["h4_close"] > ctx["ema200_h4"]
        and ctx["h1_structure"] == "BULLISH"
    )
    sell_trend = (
        ctx["h1_close"] < ctx["ema50_h1"] and ctx["h1_close"] < ctx["ema200_h1"]
        and ctx["h4_close"] < ctx["ema50_h4"] and ctx["h4_close"] < ctx["ema200_h4"]
        and ctx["h1_structure"] == "BEARISH"
    )
    buy_breakout = ctx["m15_breakout_close"] >= ctx["h1_resistance"] + 5 * PIP
    sell_breakout = ctx["m15_breakout_close"] <= ctx["h1_support"] - 5 * PIP
    common = ctx["m15_retest_holds"] and ctx["distance_from_ema50_pips"] <= 60
    buy = buy_trend and buy_breakout and common and ctx["m15_pattern"] in ("BULLISH_ENGULFING", "BULLISH_PIN_BAR") and 45 <= ctx["rsi14_m15"] <= 65
    sell = sell_trend and sell_breakout and common and ctx["m15_pattern"] in ("BEARISH_ENGULFING", "BEARISH_PIN_BAR") and 35 <= ctx["rsi14_m15"] <= 55

    if buy and sell:
        return _no_trade("Conflicting directional evidence.")
    if buy:
        return {"label": "BUY SETUP", "buy_score": 100, "sell_score": 0,
                "reason": "All baseline BUY conditions passed. Analysis only; no order was sent.",
                "strategy": "H1_H4_TREND_M15_BREAKOUT_RETEST", "engine_version": ENGINE_VERSION}
    if sell:
        return {"label": "SELL SETUP", "buy_score": 0, "sell_score": 100,
                "reason": "All baseline SELL conditions passed. Analysis only; no order was sent.",
                "strategy": "H1_H4_TREND_M15_BREAKOUT_RETEST", "engine_version": ENGINE_VERSION}
    return _no_trade("The complete baseline entry conditions are not satisfied.")


def build_trade_plan(snapshot: dict, quote: dict, *, stop_buffer_pips: float = 1.0, now_ms: int | None = None) -> dict:
    """Build a EURUSD DEMO-only 1:2 / 1:4 plan; never submits an order.

    A setup is rejected unless the structure-based protective stop is 12–18
    pips from the executable side of the quote. The two targets are derived
    from that exact stop distance, so displayed reward:risk cannot drift.
    """
    signal = evaluate_eurusd(snapshot, now_ms=now_ms)
    if signal.get("label") not in {"BUY SETUP", "SELL SETUP"}:
        return {"allowed": False, "reason": signal.get("reason", "No valid setup.")}
    if (snapshot.get("account_mode") != "DEMO" or snapshot.get("symbol") != "EURUSD"
            or snapshot.get("source") != "EXNESS_SIGNED_READ_ONLY"
            or snapshot.get("quote_source") != "EXNESS_SIGNED_TICKS"):
        return {"allowed": False, "reason": "Only signed EURUSD DEMO market data can form a plan."}
    if not isinstance(quote, dict) or quote.get("source") != "EXNESS_SIGNED_TICKS":
        return {"allowed": False, "reason": "A signed Exness live tick is required."}
    bid, ask = quote.get("bid"), quote.get("ask")
    quote_stamp = quote.get("timestamp_ms")
    current_stamp = now_ms if now_ms is not None else time.time_ns() // 1_000_000
    snapshot_stamp = snapshot.get("timestamp_ms")
    if (not _finite_number(bid) or not _finite_number(ask) or bid <= 0 or ask < bid
            or not isinstance(quote_stamp, int) or isinstance(quote_stamp, bool)
            or not isinstance(snapshot_stamp, int) or isinstance(snapshot_stamp, bool)
            or quote_stamp <= 0 or quote_stamp > current_stamp
            or current_stamp - quote_stamp > 3_000
            or abs(snapshot_stamp - quote_stamp) > 3_000):
        return {"allowed": False, "reason": "The signed live quote is missing, stale or out of sync with strategy data."}
    if not _finite_number(stop_buffer_pips) or not 0 < stop_buffer_pips <= 3:
        return {"allowed": False, "reason": "Protective stop buffer is outside safe bounds."}
    context = snapshot.get("strategy_context")
    if not isinstance(context, dict):
        return {"allowed": False, "reason": "Verified strategy context is missing."}

    side = "buy" if signal["label"] == "BUY SETUP" else "sell"
    entry = float(ask if side == "buy" else bid)
    structural_level = context.get("h1_support" if side == "buy" else "h1_resistance")
    if not _finite_number(structural_level) or structural_level <= 0:
        return {"allowed": False, "reason": "A valid H1 protective structure level is required."}
    stop = (float(structural_level) - stop_buffer_pips * PIP
            if side == "buy" else float(structural_level) + stop_buffer_pips * PIP)
    distance_pips = abs(entry - stop) / PIP
    if (side == "buy" and stop >= entry) or (side == "sell" and stop <= entry):
        return {"allowed": False, "reason": "The protective stop is on the wrong side of entry."}
    if not 12.0 <= distance_pips <= 18.0:
        return {"allowed": False, "reason": "Structure-based stop distance must be between 12 and 18 pips."}

    risk_distance = abs(entry - stop)
    direction = 1.0 if side == "buy" else -1.0
    target_1 = entry + direction * risk_distance * 2.0
    target_2 = entry + direction * risk_distance * 4.0
    return {
        "allowed": True,
        "symbol": "EURUSD",
        "account_mode": "DEMO",
        "side": side,
        "entry_reference": entry,
        "stop_loss": stop,
        "stop_distance_pips": round(distance_pips, 2),
        "take_profit_1": target_1,
        "take_profit_2": target_2,
        "target_1_reward_risk": 2.0,
        "target_2_reward_risk": 4.0,
        "strategy": signal["strategy"],
        "execution_status": "PLAN_ONLY_NO_ORDER_SENT",
    }


def _no_trade(reason: str) -> dict:
    # Omit scores rather than serialize null; Android must display unavailable,
    # not coerce a missing score to zero.
    return {"label": "NO TRADE", "reason": reason,
            "strategy": "H1_H4_TREND_M15_BREAKOUT_RETEST",
            "engine_version": ENGINE_VERSION}


def evaluate_account_risk(*, balance: float, equity: float, day_start_equity: float,
                          week_start_equity: float, peak_equity: float,
                          open_positions: int, trades_today: int, daily_losses: int,
                          consecutive_losses: int, max_positions: int = 2,
                          max_trades_per_day: int = 3, max_daily_losses: int = 2,
                          max_consecutive_losses: int = 4, daily_loss_limit_pct: float = 3.0,
                          daily_profit_target_pct: float = 4.0,
                          weekly_loss_limit_pct: float = 6.0, max_drawdown_pct: float = 10.0) -> RiskDecision:
    values = (balance, equity, day_start_equity, week_start_equity, peak_equity,
              daily_loss_limit_pct, daily_profit_target_pct, weekly_loss_limit_pct, max_drawdown_pct)
    if not all(_finite_number(v) for v in values) or min(balance, equity, day_start_equity, week_start_equity, peak_equity) <= 0:
        return RiskDecision(False, ("Invalid account or risk values.",))
    limits = (max_positions, max_trades_per_day, max_daily_losses, max_consecutive_losses)
    if any(not isinstance(v, int) or isinstance(v, bool) or v <= 0 for v in limits):
        return RiskDecision(False, ("Invalid risk limit configuration.",))
    if any(not isinstance(v, int) or isinstance(v, bool) or v < 0 for v in
           (open_positions, trades_today, daily_losses, consecutive_losses)):
        return RiskDecision(False, ("Invalid trade counters.",))
    if min(daily_loss_limit_pct, daily_profit_target_pct, weekly_loss_limit_pct, max_drawdown_pct) <= 0:
        return RiskDecision(False, ("Loss and drawdown limits must be positive.",))
    reasons = []
    daily_loss = max(0.0, (day_start_equity - equity) / day_start_equity * 100)
    daily_profit = max(0.0, (equity - day_start_equity) / day_start_equity * 100)
    weekly_loss = max(0.0, (week_start_equity - equity) / week_start_equity * 100)
    drawdown = max(0.0, (peak_equity - equity) / peak_equity * 100)
    if daily_loss >= daily_loss_limit_pct: reasons.append("Daily equity loss limit reached.")
    if daily_profit >= daily_profit_target_pct: reasons.append("Daily profit target reached; stop opening new trades.")
    if weekly_loss >= weekly_loss_limit_pct: reasons.append("Weekly equity loss limit reached.")
    if drawdown >= max_drawdown_pct: reasons.append("Maximum equity drawdown reached.")
    if open_positions >= max_positions: reasons.append("Maximum open-position count reached.")
    if trades_today >= max_trades_per_day: reasons.append("Maximum trades per day reached.")
    if daily_losses >= max_daily_losses: reasons.append("Maximum daily losing trades reached.")
    if consecutive_losses >= max_consecutive_losses: reasons.append("Consecutive-loss stop reached.")
    return RiskDecision(not reasons, tuple(reasons))


def calculate_volume(*, equity: float, risk_percent: float, entry_price: float,
                     stop_price: float, tick_size: float, tick_value_per_lot: float,
                     volume_min: float, volume_max: float, volume_step: float,
                     free_margin: float, margin_per_lot: float,
                     max_margin_fraction: float = 0.25,
                     estimated_cost_per_lot: float = 0.0) -> VolumeDecision:
    """Calculate volume from broker specifications; reject if minimum lot breaches risk."""
    vals = (equity, risk_percent, entry_price, stop_price, tick_size, tick_value_per_lot,
            volume_min, volume_max, volume_step, free_margin, margin_per_lot,
            max_margin_fraction, estimated_cost_per_lot)
    if not all(_finite_number(v) for v in vals):
        return VolumeDecision(False, 0.0, 0.0, 0.0, "Missing or invalid broker/account specification.")
    if min(equity, entry_price, stop_price, tick_size, tick_value_per_lot,
           volume_min, volume_max, volume_step, free_margin, margin_per_lot) <= 0:
        return VolumeDecision(False, 0.0, 0.0, 0.0, "Broker/account values must be positive.")
    if not 0 < risk_percent <= 1.0 or not 0 < max_margin_fraction <= 1.0 or estimated_cost_per_lot < 0:
        return VolumeDecision(False, 0.0, 0.0, 0.0, "Risk or cost configuration is outside safe bounds.")
    stop_distance = abs(entry_price - stop_price)
    if stop_distance <= 0:
        return VolumeDecision(False, 0.0, 0.0, 0.0, "A non-zero stop loss is mandatory.")
    if volume_max < volume_min:
        return VolumeDecision(False, 0.0, 0.0, 0.0, "Broker volume limits are inconsistent.")
    risk_amount = equity * risk_percent / 100.0
    loss_per_lot = (stop_distance / tick_size) * tick_value_per_lot + estimated_cost_per_lot
    if not math.isfinite(loss_per_lot) or loss_per_lot <= 0:
        return VolumeDecision(False, 0.0, 0.0, 0.0, "Cannot calculate monetary stop-loss risk.")

    raw = min(volume_max, risk_amount / loss_per_lot)

    # Broker volume must be a multiple of the instrument volume step.
    # If the broker minimum is between step values, round UP to the first
    # valid step; never create a volume_min + n*step value that is off-step.
    minimum_steps = math.ceil(volume_min / volume_step - 1e-12)
    minimum_valid_volume = round(minimum_steps * volume_step, 8)
    maximum_steps = math.floor(raw / volume_step + 1e-12)
    if minimum_valid_volume > volume_max or maximum_steps < minimum_steps:
        min_loss = minimum_valid_volume * loss_per_lot
        return VolumeDecision(False, 0.0, risk_amount, min_loss,
                              "Smallest valid broker step would exceed risk or broker limits.")

    steps = maximum_steps
    volume = round(steps * volume_step, 8)

    # Binary floating-point can make an apparently exact step exceed the risk
    # budget by a few ulps. Reduce by a full broker step; never relax the cap.
    estimated_loss = volume * loss_per_lot
    while steps >= minimum_steps and estimated_loss > risk_amount:
        steps -= 1
        volume = round(steps * volume_step, 8)
        estimated_loss = volume * loss_per_lot

    if steps < minimum_steps:
        min_loss = minimum_valid_volume * loss_per_lot
        return VolumeDecision(False, 0.0, risk_amount, min_loss,
                              "Broker minimum valid volume would exceed the approved risk.")
    if volume * margin_per_lot > free_margin * max_margin_fraction:
        return VolumeDecision(False, 0.0, risk_amount, estimated_loss,
                              "Required margin exceeds the permitted free-margin fraction.")
    if estimated_loss > risk_amount:
        return VolumeDecision(False, 0.0, risk_amount, estimated_loss,
                              "Rounded volume exceeds the approved risk.")
    return VolumeDecision(True, volume, risk_amount, estimated_loss, "Risk-compliant volume calculated; no order was sent.")


def _ema(values: list[float], period: int) -> float | None:
    """SMA-seeded EMA over chronological values; requires a complete period."""
    if (not isinstance(period, int) or isinstance(period, bool) or period <= 0
            or len(values) < period
            or any(not _finite_number(v) for v in values)):
        return None
    result = sum(values[:period]) / period
    alpha = 2.0 / (period + 1.0)
    for value in values[period:]:
        result = alpha * value + (1.0 - alpha) * result
    return result


def _rsi(values: list[float], period: int = 14) -> float | None:
    """Wilder RSI over chronological closes, without using an open candle."""
    if (not isinstance(period, int) or isinstance(period, bool) or period <= 0
            or len(values) < period + 1
            or any(not _finite_number(v) for v in values)):
        return None
    changes = [values[i] - values[i - 1] for i in range(1, len(values))]
    gains = [max(change, 0.0) for change in changes]
    losses = [max(-change, 0.0) for change in changes]
    average_gain = sum(gains[:period]) / period
    average_loss = sum(losses[:period]) / period
    for gain, loss in zip(gains[period:], losses[period:]):
        average_gain = (average_gain * (period - 1) + gain) / period
        average_loss = (average_loss * (period - 1) + loss) / period
    if average_loss == 0:
        return 100.0 if average_gain > 0 else 50.0
    relative_strength = average_gain / average_loss
    return 100.0 - (100.0 / (1.0 + relative_strength))


def _macd_histogram(values: list[float]) -> float | None:
    """Return MACD(12,26) minus its 9-period signal, using closed chronological bars."""
    if len(values) < 35 or any(not _finite_number(v) for v in values):
        return None
    fast = _ema(values, 12)
    slow = _ema(values, 26)
    if fast is None or slow is None:
        return None
    # Build the MACD line over the full close series with the same SMA-seeded EMA.
    lines = []
    for end in range(26, len(values) + 1):
        f, s = _ema(values[:end], 12), _ema(values[:end], 26)
        if f is None or s is None:
            return None
        lines.append(f - s)
    signal = _ema(lines, 9)
    return (lines[-1] - signal) if signal is not None else None


def _atr(candles: list[dict], period: int = 14) -> float | None:
    """Wilder ATR from validated closed OHLC candles."""
    if len(candles) < period + 1:
        return None
    true_ranges = []
    for previous, current in zip(candles, candles[1:]):
        high, low, prior_close = float(current["high"]), float(current["low"]), float(previous["close"])
        true_ranges.append(max(high - low, abs(high - prior_close), abs(low - prior_close)))
    if len(true_ranges) < period:
        return None
    value = sum(true_ranges[:period]) / period
    for current in true_ranges[period:]:
        value = (value * (period - 1) + current) / period
    return value if _finite_number(value) and value > 0 else None


def _swing_points(candles: list[dict], field: str) -> list[tuple[int, float]]:
    points = []
    for index in range(2, len(candles) - 2):
        value = float(candles[index][field])
        older = [float(candles[index - 1][field]), float(candles[index - 2][field])]
        newer = [float(candles[index + 1][field]), float(candles[index + 2][field])]
        if field == "high":
            confirmed = value > max(older) and value >= max(newer)
        else:
            confirmed = value < min(older) and value <= min(newer)
        if confirmed:
            points.append((index, value))
    return points


def _m15_pattern(previous: dict, current: dict) -> str:
    po, pc = float(previous["open"]), float(previous["close"])
    op, hi, lo, cl = (float(current[k]) for k in ("open", "high", "low", "close"))
    body, span = abs(cl - op), max(hi - lo, 1e-9)
    upper, lower = hi - max(op, cl), min(op, cl) - lo
    if cl > op and pc < po and op <= pc and cl >= po:
        return "BULLISH_ENGULFING"
    if cl < op and pc > po and op >= pc and cl <= po:
        return "BEARISH_ENGULFING"
    if cl > op and lower >= max(body * 2.0, span * 0.45) and upper <= max(body, span * 0.25):
        return "BULLISH_PIN_BAR"
    if cl < op and upper >= max(body * 2.0, span * 0.45) and lower <= max(body, span * 0.25):
        return "BEARISH_PIN_BAR"
    return "NONE"



def approved_eat_session(timestamp_ms: int | None) -> bool:
    """Return whether a UTC millisecond timestamp falls in an approved EAT session.

    Approved windows are weekdays 10:00–13:00 and 15:30–19:00 Africa/Kampala.
    Windows are start-inclusive/end-exclusive. Invalid or missing timestamps fail closed.
    The broker/server timestamp is required; device-local time is never used.
    """
    from datetime import datetime, time as wall_time, timezone, timedelta

    if (not isinstance(timestamp_ms, int) or isinstance(timestamp_ms, bool)
            or timestamp_ms <= 0):
        return False
    try:
        eat = timezone(timedelta(hours=3), name="EAT")
        local = datetime.fromtimestamp(timestamp_ms / 1000.0, tz=timezone.utc).astimezone(eat)
    except (OverflowError, OSError, ValueError):
        return False
    if local.weekday() >= 5:
        return False
    current = local.timetz().replace(tzinfo=None)
    london = wall_time(10, 0) <= current < wall_time(13, 0)
    new_york = wall_time(15, 30) <= current < wall_time(19, 0)
    return london or new_york


def _normalize_broker_candles(raw: object) -> list[dict]:
    from datetime import datetime, timezone
    if not isinstance(raw, list):
        return []
    normalized = []
    for candle in raw:
        if not isinstance(candle, dict):
            return []
        stamp = candle.get('time')
        if isinstance(stamp, str):
            try:
                parsed = datetime.fromisoformat(stamp.replace('Z', '+00:00'))
                if parsed.tzinfo is None:
                    return []
                stamp_ms = int(parsed.astimezone(timezone.utc).timestamp() * 1000)
            except (ValueError, OverflowError, OSError):
                return []
        elif isinstance(stamp, int) and not isinstance(stamp, bool) and stamp > 0:
            stamp_ms = stamp
        else:
            return []
        prices = candle.get('bid', candle)
        if not isinstance(prices, dict):
            return []
        row = {'time': stamp_ms}
        for field in ('open', 'high', 'low', 'close'):
            value = prices.get(field)
            if not _finite_number(value) or value <= 0:
                return []
            row[field] = float(value)
        normalized.append(row)
    return normalized


def derive_strategy_context(snapshot: dict, *, news_clearance: dict | None = None,
                            expected_news_source: str | None = None,
                            execution_price_valid: bool = False) -> dict:
    """Derive technical context only from signed DEMO candles and a signed live tick."""
    if (not isinstance(snapshot, dict) or snapshot.get("symbol") != "EURUSD"
            or snapshot.get("account_mode") != "DEMO"
            or snapshot.get("source") != "EXNESS_SIGNED_READ_ONLY"
            or snapshot.get("quote_source") != "EXNESS_SIGNED_TICKS"):
        return {}
    m15 = _normalize_broker_candles(snapshot.get("candles"))
    h1 = _normalize_broker_candles(snapshot.get("candles_h1"))
    h4 = _normalize_broker_candles(snapshot.get("candles_h4"))
    # Indicators are derived locally from broker candles. A caller must explicitly
    # attest that all supplied bars are closed; a forming candle can repaint a signal.
    if snapshot.get("candles_closed") is not True:
        return {}
    if not (isinstance(m15, list) and len(m15) >= 15
            and isinstance(h1, list) and len(h1) >= 200
            and isinstance(h4, list) and len(h4) >= 200):
        return {}
    stamp = snapshot.get("timestamp_ms")
    if not isinstance(stamp, int) or isinstance(stamp, bool) or stamp <= 0:
        return {}
    # A caller-supplied "closed" flag is not sufficient. Check the final
    # candle interval against the broker timestamp and reject stale/future bars.
    # Remove any still-forming/future bar before deriving indicators.
    for candles, interval_ms in ((m15, 15 * 60_000), (h1, 60 * 60_000),
                                 (h4, 4 * 60 * 60_000)):
        candles[:] = [
            candle for candle in candles
            if isinstance(candle.get("time"), int)
            and not isinstance(candle.get("time"), bool)
            and candle["time"] + interval_ms <= stamp
        ]
        if not candles:
            return {}
        last_open = candles[-1].get("time")
        if stamp - (last_open + interval_ms) > interval_ms * 2:
            return {}
    if len(m15) < 15 or len(h1) < 200 or len(h4) < 200:
        return {}
    for candles in (m15, h1, h4):
        times = [c.get("time") if isinstance(c, dict) else None for c in candles]
        if any(not isinstance(ts, int) or isinstance(ts, bool) or ts <= 0 for ts in times):
            return {}
        if any(b <= a for a, b in zip(times, times[1:])):
            return {}
        for candle in candles:
            values = [candle.get(k) for k in ("open", "high", "low", "close")]
            if not all(_finite_number(v) and v > 0 for v in values):
                return {}
            op, hi, lo, cl = values
            if hi < max(op, cl, lo) or lo > min(op, cl, hi):
                return {}

    ema50_h1 = _ema([float(c["close"]) for c in h1], 50)
    ema200_h1 = _ema([float(c["close"]) for c in h1], 200)
    ema50_h4 = _ema([float(c["close"]) for c in h4], 50)
    ema200_h4 = _ema([float(c["close"]) for c in h4], 200)
    m15_closes = [float(c["close"]) for c in m15]
    rsi14_m15 = _rsi(m15_closes, 14)
    macd_histogram_m15 = _macd_histogram(m15_closes)
    atr14_m15 = _atr(m15, 14)
    if any(v is None or not _finite_number(v) for v in
           (ema50_h1, ema200_h1, ema50_h4, ema200_h4, rsi14_m15,
            macd_histogram_m15, atr14_m15)):
        return {}
    tick_bid, tick_ask = snapshot.get("bid"), snapshot.get("ask")
    if (not _finite_number(tick_bid) or not _finite_number(tick_ask)
            or tick_bid <= 0 or tick_ask < tick_bid):
        return {}

    highs, lows = _swing_points(h1, "high"), _swing_points(h1, "low")
    structure = "UNKNOWN"
    if len(highs) >= 2 and len(lows) >= 2:
        hh, hl = highs[-1][1] > highs[-2][1], lows[-1][1] > lows[-2][1]
        lh, ll = highs[-1][1] < highs[-2][1], lows[-1][1] < lows[-2][1]
        if hh and hl: structure = "BULLISH"
        elif lh and ll: structure = "BEARISH"

    resistance = highs[-1][1] if highs else max(float(c["high"]) for c in h1[-20:])
    support = lows[-1][1] if lows else min(float(c["low"]) for c in h1[-20:])
    breakout = float(m15[-4]["close"])
    retest_a, retest_b = m15[-3], m15[-2]
    pattern = _m15_pattern(m15[-2], m15[-1])
    buy_retest = (breakout >= resistance + 5 * PIP and
                  float(retest_a["low"]) >= resistance - 2 * PIP and
                  float(retest_b["low"]) >= resistance - 2 * PIP and
                  float(retest_a["close"]) > resistance and float(retest_b["close"]) > resistance)
    sell_retest = (breakout <= support - 5 * PIP and
                   float(retest_a["high"]) <= support + 2 * PIP and
                   float(retest_b["high"]) <= support + 2 * PIP and
                   float(retest_a["close"]) < support and float(retest_b["close"]) < support)
    retest = buy_retest or sell_retest
    if not retest: pattern = "NONE"
    ema50 = float(ema50_h1)
    news_ok = False
    if isinstance(stamp, int) and not isinstance(stamp, bool):
        try:
            news_result = validate_calendar_clearance(
                news_clearance, now_ms=stamp, expected_source=expected_news_source,
            )
            news_ok = news_result.get("status") == "clear"
        except CalendarEvidenceError:
            news_ok = False
    return {
        "source": "EXNESS_SIGNED_READ_ONLY", "timestamp_ms": stamp,
        "quote_source": "EXNESS_SIGNED_TICKS",
        "h1_close": float(h1[-1]["close"]), "h4_close": float(h4[-1]["close"]),
        "ema50_h1": ema50, "ema200_h1": float(ema200_h1),
        "ema50_h4": float(ema50_h4), "ema200_h4": float(ema200_h4),
        "h1_structure": structure, "h1_resistance": resistance, "h1_support": support,
        "m15_breakout_close": breakout, "m15_retest_holds": retest, "m15_pattern": pattern,
        "rsi14_m15": float(rsi14_m15),
        "macd_histogram_m15": float(macd_histogram_m15),
        "atr14_m15": float(atr14_m15),
        "distance_from_ema50_pips": abs(float(m15[-1]["close"]) - ema50) / PIP,
        "spread_pips": (float(snapshot["ask"]) - float(snapshot["bid"])) / PIP,
        "session_allowed": approved_eat_session(stamp), "news_clear": news_ok, "data_quality_ok": True,
        "execution_price_valid": execution_price_valid is True,
    }
