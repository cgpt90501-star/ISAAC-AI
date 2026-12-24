"""Independent, fail-closed EURUSD DEMO order preflight evaluation."""
from __future__ import annotations

import time
import hashlib
from decimal import Decimal, InvalidOperation

from exness_api.stream_validation import StreamValidationError, validate_trading_state_snapshot


class DemoPreflightError(ValueError):
    """The supplied evidence cannot safely authorize a DEMO order intent."""


_REQUIRED_GATES = (
    "demo_account_verified", "account_permission_verified", "symbol_verified",
    "market_data_fresh", "strategy_signal_valid", "session_allowed",
    "spread_within_limit", "price_within_slippage", "risk_limits_passed", "no_martingale",
    "volume_matches_broker_step", "margin_sufficient", "stop_loss_valid",
    "take_profit_valid", "news_clearance_passed", "no_conflicting_open_position", "broker_state_reconciled",
    "position_monitor_ready",
)


_REQUIRED_CLOSE_GATES = (
    "demo_account_verified", "account_permission_verified", "symbol_verified",
    "market_data_fresh", "price_within_slippage", "broker_state_reconciled",
    "position_verified",
)


def _decimal(value):
    if isinstance(value, bool) or not isinstance(value, (str, int, float)):
        raise InvalidOperation
    parsed = Decimal(str(value))
    if not parsed.is_finite():
        raise InvalidOperation
    return parsed


def build_eur_usd_margin_evidence(*, account, conditions, quote, snapshot,
                                  intent, checked_at_ms):
    """Conservatively estimate EURUSD margin from fresh signed Exness evidence.

    Supports USD-denominated accounts and standard Forex EURUSD only. Caps
    leverage at 1:200 to cover Exness Forex HMR. Unsupported currencies,
    calculation modes, missing broker fields, or malformed values fail closed.
    """
    try:
        if (not isinstance(account, dict) or account.get("is_demo") is not True
                or not isinstance(account.get("settings"), dict)
                or account["settings"].get("currency") != "USD"
                or not isinstance(conditions, dict)
                or conditions.get("instrument") != "EURUSD"
                or conditions.get("calc_mode") != "forex"
                or conditions.get("margin_currency") != "EUR"
                or conditions.get("quote_currency") != "USD"
                or not isinstance(quote, dict)
                or quote.get("source") != "EXNESS_SIGNED_TICKS"
                or not isinstance(snapshot, dict)
                or not isinstance(snapshot.get("account_state"), dict)
                or not isinstance(intent, dict)
                or intent.get("instrument", "EURUSD") != "EURUSD"
                or not isinstance(checked_at_ms, int) or isinstance(checked_at_ms, bool)
                or checked_at_ms <= 0):
            raise ValueError("Unsupported or untrusted margin inputs.")
        leverage_text = account["settings"].get("leverage")
        leverage = Decimal(str(leverage_text))
        volume = _decimal(intent.get("volume"))
        contract_size = _decimal(conditions.get("contract_size"))
        ask = _decimal(quote.get("ask"))
        equity = _decimal(snapshot["account_state"].get("equity"))
        used_margin = _decimal(snapshot["account_state"].get("used_margin"))
        if (not leverage.is_finite() or leverage <= 0 or volume <= 0
                or contract_size <= 0 or ask <= 0 or equity <= 0 or used_margin < 0):
            raise ValueError("Margin inputs must be positive and finite.")
        # Forex HMR for EURUSD is capped at 1:200. Applying that cap at all
        # times is deliberately conservative; a lower account leverage wins.
        effective_leverage = min(leverage, Decimal("200"))
        required = volume * contract_size * ask / effective_leverage
        available = equity - used_margin
        buffered_required = required * Decimal("1.25")
        if required <= 0 or available < 0:
            raise ValueError("Margin capacity is invalid.")
        return {
            "source": "EXNESS_SIGNED_MARGIN_ESTIMATE",
            "checked_at_ms": checked_at_ms,
            "required_margin": format(required, "f"),
            "buffered_required_margin": format(buffered_required, "f"),
            "available_free_margin": format(available, "f"),
            "leverage_used": format(effective_leverage, "f"),
            "margin_buffer_pct": "25",
            "sufficient": available >= buffered_required,
        }
    except (InvalidOperation, TypeError, ValueError, KeyError, ArithmeticError):
        return {
            "source": "EXNESS_SIGNED_MARGIN_ESTIMATE",
            "checked_at_ms": checked_at_ms if isinstance(checked_at_ms, int) and not isinstance(checked_at_ms, bool) else 0,
            "sufficient": False,
        }


def build_demo_preflight(evidence, *, expected_account_id,
                         now_ms=None, max_spread_pips=2.0):
    """Return the coordinator's trusted evidence envelope; never submits an order.

    Required evidence keys: account, instrument_conditions, quote, snapshot,
    strategy_plan, strategy_context, risk, margin, and intent.
    Risk and margin providers must be independently verified upstream.
    """
    now = now_ms if now_ms is not None else time.time_ns() // 1_000_000
    if (not isinstance(now, int) or isinstance(now, bool) or now <= 0
            or not isinstance(evidence, dict)):
        raise DemoPreflightError("Trusted preflight evidence is missing.")
    account = evidence.get("account")
    conditions = evidence.get("instrument_conditions")
    quote = evidence.get("quote")
    snapshot_response = evidence.get("snapshot")
    plan = evidence.get("strategy_plan")
    context = evidence.get("strategy_context")
    intent = evidence.get("intent")
    risk = evidence.get("risk")
    margin = evidence.get("margin")

    gates = {name: False for name in _REQUIRED_GATES}
    monitor_health = evidence.get("monitor_health")
    gates["position_monitor_ready"] = (
        isinstance(monitor_health, dict)
        and monitor_health.get("scheduler_ready") is True
    )
    try:
        account_checked = evidence.get("account_checked_at_ms")
        account_fresh = (
            isinstance(account_checked, int) and not isinstance(account_checked, bool)
            and 0 < account_checked <= now and now - account_checked <= 300_000
        )
        account_ok = (
            isinstance(account, dict)
            and str(account.get("account_id", "")) == str(expected_account_id)
            and account.get("is_demo") is True and account_fresh
        )
        settings = account.get("settings", {}) if isinstance(account, dict) else {}
        gates["demo_account_verified"] = account_ok
        gates["account_permission_verified"] = (
            account_ok and isinstance(settings, dict)
            and settings.get("trade_mode") == "enabled"
            and settings.get("account_status") == "active"
        )

        conditions_checked = evidence.get("conditions_checked_at_ms")
        conditions_fresh = (
            isinstance(conditions_checked, int) and not isinstance(conditions_checked, bool)
            and 0 < conditions_checked <= now and now - conditions_checked <= 300_000
        )
        gates["symbol_verified"] = (
            conditions_fresh and isinstance(conditions, dict)
            and conditions.get("instrument") == "EURUSD"
            and conditions.get("trade_mode") == "enabled"
            and conditions.get("exec_mode") == "instant"
            and isinstance(conditions.get("point_digits"), int)
            and not isinstance(conditions.get("point_digits"), bool)
            and 1 <= conditions.get("point_digits") <= 8
        )

        quote_stamp = quote.get("timestamp_ms") if isinstance(quote, dict) else None
        bid = _decimal(quote.get("bid")) if isinstance(quote, dict) else Decimal("NaN")
        ask = _decimal(quote.get("ask")) if isinstance(quote, dict) else Decimal("NaN")
        quote_ok = (
            isinstance(quote, dict)
            and quote.get("source") == "EXNESS_SIGNED_TICKS"
            and isinstance(quote_stamp, int) and not isinstance(quote_stamp, bool)
            and 0 < quote_stamp <= now and now - quote_stamp <= 3_000
            and bid.is_finite() and ask.is_finite() and bid > 0 and ask >= bid
        )
        gates["market_data_fresh"] = quote_ok

        try:
            payload = snapshot_response.get("snapshot") if isinstance(snapshot_response, dict) else None
            snapshot_checked = snapshot_response.get("checked_at_ms") if isinstance(snapshot_response, dict) else None
            if (not isinstance(snapshot_response, dict)
                    or snapshot_response.get("source") != "EXNESS_SIGNED_READ_ONLY"
                    or not isinstance(snapshot_checked, int) or isinstance(snapshot_checked, bool)
                    or snapshot_checked <= 0 or snapshot_checked > now
                    or now - snapshot_checked > 10_000):
                raise StreamValidationError("Fresh signed broker snapshot required.")
            validate_trading_state_snapshot({
                "event_type": "trading_state_snapshot", "payload": payload,
            })
            if _decimal(payload["account_state"]["equity"]) <= 0:
                raise StreamValidationError("Broker account equity must be positive for new risk.")
            gates["broker_state_reconciled"] = True
        except StreamValidationError:
            payload = {}
            gates["broker_state_reconciled"] = False

        strategy_stamp = context.get("timestamp_ms") if isinstance(context, dict) else None
        strategy_fresh = (
            isinstance(context, dict)
            and context.get("source") == "EXNESS_SIGNED_READ_ONLY"
            and context.get("quote_source") == "EXNESS_SIGNED_TICKS"
            and isinstance(strategy_stamp, int) and not isinstance(strategy_stamp, bool)
            and 0 < strategy_stamp <= now and now - strategy_stamp <= 10_000
        )
        targets_match = False
        if isinstance(plan, dict) and isinstance(intent, dict):
            try:
                entry_price = _decimal(intent.get("price"))
                stop_price = _decimal(intent.get("stop_loss_price"))
                target_1 = _decimal(plan.get("take_profit_1"))
                target_2 = _decimal(plan.get("take_profit_2"))
                risk_distance = abs(entry_price - stop_price)
                correct_direction = (
                    stop_price < entry_price < target_1 < target_2
                    if intent.get("side") == "buy" else
                    target_2 < target_1 < entry_price < stop_price
                    if intent.get("side") == "sell" else False
                )
                targets_match = (
                    risk_distance > 0 and correct_direction
                    and _decimal(intent.get("take_profit_price")) == target_2
                    and abs(abs(target_1 - entry_price) - risk_distance * 2) <= Decimal("0.00000001")
                    and abs(abs(target_2 - entry_price) - risk_distance * 4) <= Decimal("0.00000001")
                )
            except (InvalidOperation, TypeError, ValueError):
                targets_match = False
        gates["strategy_signal_valid"] = (
            strategy_fresh and isinstance(plan, dict) and isinstance(intent, dict)
            and plan.get("allowed") is True
            and plan.get("symbol") == "EURUSD" and plan.get("account_mode") == "DEMO"
            and plan.get("side") == intent.get("side")
            and _decimal(plan.get("stop_loss")) == _decimal(intent.get("stop_loss_price"))
            and targets_match
        )
        gates["session_allowed"] = (
            isinstance(context, dict) and context.get("session_allowed") is True
        )
        gates["news_clearance_passed"] = (
            isinstance(context, dict) and context.get("news_clear") is True
        )

        if quote_ok and gates["symbol_verified"]:
            spread_pips = (ask - bid) / Decimal("0.0001")
            gates["spread_within_limit"] = (
                spread_pips <= _decimal(max_spread_pips)
            )
        if quote_ok and gates["symbol_verified"] and isinstance(intent, dict):
            side = intent.get("side")
            expected_price = ask if side == "buy" else bid if side == "sell" else Decimal("NaN")
            requested_price = _decimal(intent.get("price"))
            deviation = _decimal(intent.get("deviation"))
            point_digits = conditions["point_digits"]
            allowed_difference = deviation * (Decimal(10) ** (-point_digits))
            gates["price_within_slippage"] = (
                expected_price.is_finite() and requested_price > 0
                and deviation >= 0 and abs(requested_price - expected_price) <= allowed_difference
            )

        if isinstance(intent, dict) and gates["symbol_verified"]:
            volume = _decimal(intent.get("volume"))
            minimum = _decimal(conditions.get("volume_min"))
            maximum = _decimal(conditions.get("volume_max"))
            step = _decimal(conditions.get("volume_step"))
            if step > 0:
                increments = (volume - minimum) / step
                gates["volume_matches_broker_step"] = (
                    minimum <= volume <= maximum and increments >= 0
                    and increments == increments.to_integral_value()
                )

            entry = _decimal(intent.get("price"))
            stop = _decimal(intent.get("stop_loss_price"))
            target = _decimal(intent.get("take_profit_price"))
            side = intent.get("side")
            stop_distance_pips = abs(entry - stop) / Decimal("0.0001")
            gates["stop_loss_valid"] = (
                stop > 0
                and (stop < entry if side == "buy" else stop > entry if side == "sell" else False)
                and Decimal("12") <= stop_distance_pips <= Decimal("18")
            )
            gates["take_profit_valid"] = (
                target > 0 and (target > entry if side == "buy" else target < entry if side == "sell" else False)
            )

        risk_counts_ok = (
            isinstance(risk, dict)
            and all(isinstance(risk.get(name), int) and not isinstance(risk.get(name), bool)
                    and risk.get(name) >= 0
                    for name in ("trades_today", "daily_losses", "consecutive_losses"))
            and risk.get("trades_today", 99) < 3
            and risk.get("daily_losses", 99) < 2
            and risk.get("consecutive_losses", 99) < 4
        )
        risk_percentages_ok = False
        risk_pct = Decimal("NaN")
        proposed_risk_pct = Decimal("NaN")
        if isinstance(risk, dict):
            daily_loss = _decimal(risk.get("daily_loss_pct"))
            daily_profit = _decimal(risk.get("daily_profit_pct"))
            weekly_loss = _decimal(risk.get("weekly_loss_pct"))
            risk_pct = _decimal(risk.get("risk_pct"))
            proposed_risk_pct = _decimal(risk.get("proposed_risk_pct"))
            risk_percentages_ok = (
                daily_loss >= 0 and daily_loss < 3
                and daily_profit >= 0 and daily_profit < 4
                and weekly_loss >= 0 and weekly_loss < 6
                and risk_pct > 0 and risk_pct <= 1
                and proposed_risk_pct > 0 and proposed_risk_pct <= 1
            )
        risk_fresh = (
            isinstance(risk, dict)
            and isinstance(risk.get("checked_at_ms"), int)
            and not isinstance(risk.get("checked_at_ms"), bool)
            and 0 < risk["checked_at_ms"] <= now
            and now - risk["checked_at_ms"] <= 10_000
        )
        gates["no_martingale"] = (
            isinstance(risk, dict) and risk.get("martingale_detected") is False
            and risk_pct.is_finite() and risk_pct <= 1
        )
        gates["risk_limits_passed"] = (
            isinstance(risk, dict) and risk.get("allowed") is True
            and risk_fresh and risk_counts_ok and risk_percentages_ok
        )
        margin_checked = margin.get("checked_at_ms") if isinstance(margin, dict) else None
        required_margin = _decimal(margin.get("required_margin")) if isinstance(margin, dict) else Decimal("NaN")
        buffered_margin = _decimal(margin.get("buffered_required_margin")) if isinstance(margin, dict) else Decimal("NaN")
        available_margin = _decimal(margin.get("available_free_margin")) if isinstance(margin, dict) else Decimal("NaN")
        gates["margin_sufficient"] = (
            isinstance(margin, dict)
            and margin.get("source") == "EXNESS_SIGNED_MARGIN_ESTIMATE"
            and margin.get("sufficient") is True
            and isinstance(margin_checked, int) and not isinstance(margin_checked, bool)
            and 0 < margin_checked <= now and now - margin_checked <= 10_000
            and required_margin.is_finite() and required_margin > 0
            and buffered_margin.is_finite() and buffered_margin >= required_margin
            and available_margin.is_finite() and available_margin >= buffered_margin
            and margin.get("margin_buffer_pct") == "25"
        )
        positions = payload.get("positions", []) if isinstance(payload, dict) else []
        open_eurusd_positions = (
            sum(1 for item in positions if isinstance(item, dict)
                and item.get("instrument") == "EURUSD" and item.get("state") == "open")
            if isinstance(positions, list) else None
        )
        gates["no_conflicting_open_position"] = (
            isinstance(open_eurusd_positions, int) and open_eurusd_positions < 2
        )
    except (InvalidOperation, TypeError, ValueError, KeyError, ArithmeticError):
        # Any malformed numeric, missing field or unexpected shape keeps gates false.
        pass

    passed = all(gates[name] is True for name in _REQUIRED_GATES)
    return {
        "source": "ISAAC_TRUSTED_PREFLIGHT",
        "checked_at_ms": now,
        "passed": passed,
        "gates": gates,
        "open_eurusd_positions": open_eurusd_positions if "open_eurusd_positions" in locals() else None,
        "max_open_eurusd_positions": 2,
        "reason": "all_required_gates_passed" if passed else "one_or_more_safety_gates_failed",
    }




def build_demo_position_close_preflight(evidence, intent, *, expected_account_id, now_ms=None):
    """Authorize only risk-reducing closes from fresh signed DEMO account, quote and position evidence."""
    now = now_ms if now_ms is not None else time.time_ns() // 1_000_000
    names = ("demo_account_verified", "account_permission_verified", "symbol_verified",
             "market_data_fresh", "price_within_slippage", "broker_state_reconciled",
             "position_verified")
    partial_names = (*names, "partial_target_reached", "partial_volume_valid",
                     "runner_protection_verified")
    gates = {name: False for name in partial_names}
    try:
        if not isinstance(evidence, dict) or not isinstance(intent, dict):
            raise ValueError("Close evidence is missing.")
        account = evidence.get("account")
        account_at = evidence.get("account_checked_at_ms")
        account_fresh = (isinstance(account_at, int) and not isinstance(account_at, bool)
                         and 0 < account_at <= now and now - account_at <= 300_000)
        settings = account.get("settings", {}) if isinstance(account, dict) else {}
        gates["demo_account_verified"] = (
            isinstance(account, dict) and str(account.get("account_id", "")) == str(expected_account_id)
            and account.get("is_demo") is True and account_fresh
        )
        gates["account_permission_verified"] = (
            gates["demo_account_verified"] and isinstance(settings, dict)
            and settings.get("account_status") in {"active", "close_only"}
            and settings.get("trade_mode") in {"enabled", "close_only"}
        )
        conditions = evidence.get("instrument_conditions")
        conditions_at = evidence.get("conditions_checked_at_ms")
        gates["symbol_verified"] = (
            isinstance(conditions, dict) and conditions.get("instrument") == "EURUSD"
            and isinstance(conditions_at, int) and not isinstance(conditions_at, bool)
            and 0 < conditions_at <= now and now - conditions_at <= 300_000
            and isinstance(conditions.get("point_digits"), int)
            and not isinstance(conditions.get("point_digits"), bool)
            and 3 <= conditions["point_digits"] <= 8
        )
        quote = evidence.get("quote")
        bid = _decimal(quote.get("bid")) if isinstance(quote, dict) else Decimal("NaN")
        ask = _decimal(quote.get("ask")) if isinstance(quote, dict) else Decimal("NaN")
        quote_at = quote.get("timestamp_ms") if isinstance(quote, dict) else None
        gates["market_data_fresh"] = (
            isinstance(quote, dict) and quote.get("source") == "EXNESS_SIGNED_TICKS"
            and isinstance(quote_at, int) and not isinstance(quote_at, bool)
            and 0 < quote_at <= now and now - quote_at <= 3_000
            and bid.is_finite() and ask.is_finite() and bid > 0 and ask >= bid
        )
        snapshot_response = evidence.get("snapshot")
        snapshot = snapshot_response.get("snapshot") if isinstance(snapshot_response, dict) else None
        snapshot_at = snapshot_response.get("checked_at_ms") if isinstance(snapshot_response, dict) else None
        if (not isinstance(snapshot_response, dict)
                or snapshot_response.get("source") != "EXNESS_SIGNED_READ_ONLY"
                or not isinstance(snapshot_at, int) or isinstance(snapshot_at, bool)
                or snapshot_at <= 0 or snapshot_at > now or now - snapshot_at > 10_000):
            raise ValueError("Fresh signed broker state is required.")
        validate_trading_state_snapshot({
            "event_type": "trading_state_snapshot", "payload": snapshot,
        })
        gates["broker_state_reconciled"] = True
        positions = snapshot.get("positions")
        position_id = intent.get("position_id")
        position = next((item for item in positions if isinstance(item, dict)
                         and str(item.get("position_id")) == str(position_id)), None)
        gates["position_verified"] = (
            isinstance(position, dict) and position.get("instrument") == "EURUSD"
            and str(position.get("state", "")).lower() == "open"
        )
        if gates["position_verified"] and gates["market_data_fresh"] and gates["symbol_verified"]:
            direction = str(position.get("direction", position.get("side", ""))).lower()
            market_close = bid if direction in {"buy", "long"} else ask if direction in {"sell", "short"} else Decimal("NaN")
            requested_price = _decimal(intent.get("price"))
            deviation = _decimal(intent.get("deviation"))
            point_digits = conditions["point_digits"]
            gates["price_within_slippage"] = (
                market_close.is_finite() and requested_price > 0 and deviation >= 0
                and abs(requested_price - market_close) <= deviation * (Decimal(10) ** (-point_digits))
            )
        if intent.get("action") == "partial_close_position" and gates["position_verified"]:
            target_1 = _decimal(intent.get("target_1"))
            runner_target_2 = _decimal(intent.get("runner_target_2"))
            partial_volume = _decimal(intent.get("volume"))
            expected_remaining = _decimal(intent.get("expected_remaining_volume"))
            current_volume = _decimal(position.get("volume"))
            minimum = _decimal(conditions.get("volume_min"))
            maximum = _decimal(conditions.get("volume_max"))
            step = _decimal(conditions.get("volume_step"))
            partial_steps = (partial_volume - minimum) / step
            remainder_steps = (expected_remaining - minimum) / step
            gates["partial_volume_valid"] = (
                step > 0 and minimum <= partial_volume <= maximum
                and partial_steps >= 0 and partial_steps == partial_steps.to_integral_value()
                and expected_remaining >= minimum and remainder_steps >= 0
                and remainder_steps == remainder_steps.to_integral_value()
                and current_volume - partial_volume == expected_remaining
            )
            protection = evidence.get("position_protection")
            gates["runner_protection_verified"] = (
                isinstance(protection, dict)
                and protection.get("source") == "EXNESS_SIGNED_TRADING_SNAPSHOT"
                and protection.get("position_id") == str(position_id)
                and protection.get("stop_loss") is True
                and protection.get("take_profit") is True
                and _decimal(protection.get("stop_loss_price")) > 0
                and _decimal(protection.get("take_profit_price")) == runner_target_2
                and runner_target_2 > 0
            )
            gates["partial_target_reached"] = (
                target_1 > 0 and (
                    market_close >= target_1 if direction in {"buy", "long"}
                    else market_close <= target_1 if direction in {"sell", "short"}
                    else False
                )
            )
        else:
            # Full close needs no partial target or runner-volume gate.
            gates["partial_target_reached"] = True
            gates["partial_volume_valid"] = True
            gates["runner_protection_verified"] = True
    except (InvalidOperation, TypeError, ValueError, KeyError, ArithmeticError, StreamValidationError):
        pass
    required = partial_names if intent.get("action") == "partial_close_position" else names
    passed = all(gates[name] is True for name in required)
    return {"source": "ISAAC_TRUSTED_PREFLIGHT", "checked_at_ms": now,
            "passed": passed, "gates": gates,
            "reason": "all_close_gates_passed" if passed else "close_evidence_incomplete_or_failed"}


class TrustedDemoPreflight:
    """Async coordinator callback around a trusted live-evidence provider."""

    def __init__(self, evidence_provider, *, expected_account_id,
                 risk_ledger, clock_ms=None):
        if not callable(evidence_provider):
            raise ValueError("A trusted live evidence provider is required.")
        if not isinstance(expected_account_id, str) or not expected_account_id.isdigit():
            raise ValueError("A verified DEMO account ID is required.")
        if not all(callable(getattr(risk_ledger, name, None)) for name in
                   ("record_account_snapshot", "get_risk_state")):
            raise ValueError("A persistent Durable Object risk ledger is required.")
        self.evidence_provider = evidence_provider
        self.expected_account_id = expected_account_id
        self.risk_ledger = risk_ledger
        self.clock_ms = clock_ms or (lambda: time.time_ns() // 1_000_000)

    async def __call__(self, intent):
        try:
            evidence = self.evidence_provider(dict(intent))
            if hasattr(evidence, "__await__"):
                evidence = await evidence
            if isinstance(intent, dict) and intent.get("action") in {"close_position", "partial_close_position"}:
                result = build_demo_position_close_preflight(
                    evidence, intent, expected_account_id=self.expected_account_id,
                    now_ms=self.clock_ms(),
                )
                if result.get("passed") is True:
                    snapshot_response = evidence.get("snapshot")
                    snapshot = snapshot_response.get("snapshot") if isinstance(snapshot_response, dict) else None
                    account_state = snapshot.get("account_state") if isinstance(snapshot, dict) else None
                    snapshot_at = snapshot_response.get("checked_at_ms") if isinstance(snapshot_response, dict) else None
                    if not isinstance(account_state, dict) or not isinstance(snapshot_at, int):
                        raise DemoPreflightError("Fresh account equity is required to preserve risk history.")
                    balance, equity = account_state.get("balance"), account_state.get("equity")
                    digest = hashlib.sha256(
                        f"{snapshot_at}|{balance}|{equity}".encode("utf-8")
                    ).hexdigest()[:16]
                    await self.risk_ledger.record_account_snapshot(
                        f"risk-{snapshot_at}-{digest}", snapshot_at, balance, equity,
                    )
                return result
            snapshot_response = evidence.get("snapshot") if isinstance(evidence, dict) else None
            snapshot = snapshot_response.get("snapshot") if isinstance(snapshot_response, dict) else None
            account_state = snapshot.get("account_state") if isinstance(snapshot, dict) else None
            positions = snapshot.get("positions") if isinstance(snapshot, dict) else None
            snapshot_at = snapshot_response.get("checked_at_ms") if isinstance(snapshot_response, dict) else None
            risk_input = evidence.get("risk") if isinstance(evidence, dict) else None
            risk_checked = risk_input.get("checked_at_ms") if isinstance(risk_input, dict) else None
            if (not isinstance(snapshot_response, dict)
                    or snapshot_response.get("source") != "EXNESS_SIGNED_READ_ONLY"
                    or not isinstance(snapshot_at, int) or isinstance(snapshot_at, bool)
                    or not isinstance(account_state, dict) or not isinstance(positions, list)
                    or not isinstance(risk_input, dict)
                    or not isinstance(risk_input.get("martingale_detected"), bool)
                    or not _decimal(risk_input.get("proposed_risk_pct")).is_finite()
                    or _decimal(risk_input.get("proposed_risk_pct")) <= 0
                    or not isinstance(risk_checked, int) or isinstance(risk_checked, bool)
                    or risk_checked <= 0 or risk_checked > self.clock_ms()
                    or self.clock_ms() - risk_checked > 10_000
                    or any(not isinstance(risk_input.get(name), int)
                           or isinstance(risk_input.get(name), bool)
                           or risk_input.get(name) < 0
                           for name in ("trades_today", "daily_losses", "consecutive_losses"))
                    or any(_decimal(risk_input.get(name)) < 0
                           for name in ("daily_loss_pct", "daily_profit_pct",
                                        "weekly_loss_pct", "drawdown_pct"))):
                raise DemoPreflightError("Persistent risk recovery requires a fresh signed account snapshot and fresh broker trade counters.")
            now = self.clock_ms()
            balance = account_state.get("balance")
            equity = account_state.get("equity")
            digest = hashlib.sha256(
                f"{snapshot_at}|{balance}|{equity}".encode("utf-8")
            ).hexdigest()[:16]
            await self.risk_ledger.record_account_snapshot(
                f"risk-{snapshot_at}-{digest}", snapshot_at, balance, equity,
            )
            try:
                risk_percent = float(risk_input.get("risk_pct", 1.0))
            except (TypeError, ValueError):
                raise DemoPreflightError("Configured risk percentage is invalid.") from None
            proposed_volume = intent.get("volume") if isinstance(intent, dict) else None
            risk_state = await self.risk_ledger.get_risk_state(
                now_ms=now, open_positions=len(positions),
                martingale_detected=risk_input["martingale_detected"],
                proposed_volume=proposed_volume,
                risk_percent=risk_percent,
            )
            risk_state["proposed_risk_pct"] = risk_input["proposed_risk_pct"]
            for name in ("trades_today", "daily_losses", "consecutive_losses"):
                risk_state[name] = max(risk_state[name], risk_input[name])
            merged_reasons = list(risk_state.get("reasons", []))
            if risk_state["trades_today"] >= 3:
                merged_reasons.append("Broker-reported daily trade limit reached.")
            if risk_state["daily_losses"] >= 2:
                merged_reasons.append("Broker-reported daily loss limit reached.")
            if risk_state["consecutive_losses"] >= 4:
                merged_reasons.append("Broker-reported consecutive-loss limit reached.")
            for name in ("daily_loss_pct", "daily_profit_pct", "weekly_loss_pct", "drawdown_pct"):
                risk_state[name] = format(max(_decimal(risk_state[name]), _decimal(risk_input[name])), "f")
            if _decimal(risk_state["daily_loss_pct"]) >= Decimal("3"):
                merged_reasons.append("Broker-reported daily equity loss limit reached.")
            if _decimal(risk_state["daily_profit_pct"]) >= Decimal("4"):
                merged_reasons.append("Broker-reported daily profit target reached.")
            if _decimal(risk_state["weekly_loss_pct"]) >= Decimal("6"):
                merged_reasons.append("Broker-reported weekly equity loss limit reached.")
            if _decimal(risk_state["drawdown_pct"]) >= Decimal("10"):
                merged_reasons.append("Broker-reported maximum drawdown reached.")
            risk_state["reasons"] = merged_reasons
            risk_state["allowed"] = risk_state.get("allowed") is True and not any(
                risk_state[name] >= limit for name, limit in (
                    ("trades_today", 3), ("daily_losses", 2), ("consecutive_losses", 4)
                )
            ) and not any(
                _decimal(risk_state[name]) >= Decimal(limit) for name, limit in (
                    ("daily_loss_pct", "3"), ("daily_profit_pct", "4"),
                    ("weekly_loss_pct", "6"), ("drawdown_pct", "10"),
                )
            )
            evidence["risk"] = risk_state
            return build_demo_preflight(
                evidence,
                expected_account_id=self.expected_account_id,
                now_ms=self.clock_ms(),
            )
        except DemoPreflightError:
            raise
        except Exception:
            raise DemoPreflightError(
                "Trusted live preflight evidence is unavailable; no-trade required."
            ) from None


    async def broker_approval(self, intent):
        """Adapt the trusted evidence envelope to the broker adapter's strict bool contract.

        The coordinator consumes the complete evidence envelope. The broker
        mutation boundary independently calls this method and accepts only
        literal True after a second, fresh evaluation of the same live source.
        """
        try:
            result = await self(intent)
        except DemoPreflightError:
            return False
        if not isinstance(result, dict) or result.get("source") != "ISAAC_TRUSTED_PREFLIGHT":
            return False
        checked_at = result.get("checked_at_ms")
        now = self.clock_ms()
        if (result.get("passed") is not True
                or not isinstance(checked_at, int) or isinstance(checked_at, bool)
                or checked_at <= 0 or checked_at > now or now - checked_at > 10_000):
            return False
        gates = result.get("gates")
        if not isinstance(gates, dict):
            return False
        action = intent.get("action") if isinstance(intent, dict) else None
        if action == "partial_close_position":
            required = (*_REQUIRED_CLOSE_GATES, "partial_target_reached",
                        "partial_volume_valid", "runner_protection_verified")
        elif action == "close_position":
            required = _REQUIRED_CLOSE_GATES
        else:
            required = _REQUIRED_GATES
        return all(gates.get(name) is True for name in required)
