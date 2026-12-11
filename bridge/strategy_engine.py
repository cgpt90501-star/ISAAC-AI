"""Deterministic, fail-closed EURUSD strategy and risk primitives.

This module produces analysis only. It never submits, modifies, or closes orders.
A signal is possible only when every required, independently sourced field exists.
"""
from __future__ import annotations

import math
import time
from dataclasses import dataclass
from typing import Any


PIP = 0.0001
ENGINE_VERSION = "1.0.0"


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
        return _no_trade("Strategy context is not yet published by the MT5 data source.")
    required = (
        "h1_close", "h4_close", "ema50_h1", "ema200_h1", "ema50_h4", "ema200_h4",
        "h1_structure", "h1_resistance", "h1_support", "m15_breakout_close",
        "m15_retest_holds", "m15_pattern", "rsi14_m15", "distance_from_ema50_pips",
        "spread_pips", "session_allowed", "news_clear", "data_quality_ok",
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
    if not all(isinstance(ctx.get(key), bool) for key in (
        "m15_retest_holds", "session_allowed", "news_clear", "data_quality_ok", "execution_price_valid"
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
    if not ctx["news_clear"]:
        return _no_trade("News calendar clearance is unavailable or restricted.")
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
                          weekly_loss_limit_pct: float = 6.0, max_drawdown_pct: float = 10.0) -> RiskDecision:
    values = (balance, equity, day_start_equity, week_start_equity, peak_equity,
              daily_loss_limit_pct, weekly_loss_limit_pct, max_drawdown_pct)
    if not all(_finite_number(v) for v in values) or min(balance, equity, day_start_equity, week_start_equity, peak_equity) <= 0:
        return RiskDecision(False, ("Invalid account or risk values.",))
    limits = (max_positions, max_trades_per_day, max_daily_losses, max_consecutive_losses)
    if any(not isinstance(v, int) or isinstance(v, bool) or v <= 0 for v in limits):
        return RiskDecision(False, ("Invalid risk limit configuration.",))
    if any(not isinstance(v, int) or isinstance(v, bool) or v < 0 for v in
           (open_positions, trades_today, daily_losses, consecutive_losses)):
        return RiskDecision(False, ("Invalid trade counters.",))
    if min(daily_loss_limit_pct, weekly_loss_limit_pct, max_drawdown_pct) <= 0:
        return RiskDecision(False, ("Loss and drawdown limits must be positive.",))
    reasons = []
    daily_loss = max(0.0, (day_start_equity - equity) / day_start_equity * 100)
    weekly_loss = max(0.0, (week_start_equity - equity) / week_start_equity * 100)
    drawdown = max(0.0, (peak_equity - equity) / peak_equity * 100)
    if daily_loss >= daily_loss_limit_pct: reasons.append("Daily equity loss limit reached.")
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
    steps = math.floor(raw / volume_step)
    volume = round(steps * volume_step, 8)

    # Binary floating-point can make an apparently exact step exceed the risk
    # budget by a few ulps. Reduce by a full broker step; never relax the cap.
    estimated_loss = volume * loss_per_lot
    while steps > 0 and estimated_loss > risk_amount:
        steps -= 1
        volume = round(steps * volume_step, 8)
        estimated_loss = volume * loss_per_lot

    if volume < volume_min:
        min_loss = volume_min * loss_per_lot
        return VolumeDecision(False, 0.0, risk_amount, min_loss,
                              "Broker minimum volume would exceed the approved risk.")
    if volume * margin_per_lot > free_margin * max_margin_fraction:
        return VolumeDecision(False, 0.0, risk_amount, estimated_loss,
                              "Required margin exceeds the permitted free-margin fraction.")
    if estimated_loss > risk_amount:
        return VolumeDecision(False, 0.0, risk_amount, estimated_loss,
                              "Rounded volume exceeds the approved risk.")
    return VolumeDecision(True, volume, risk_amount, estimated_loss, "Risk-compliant volume calculated; no order was sent.")
