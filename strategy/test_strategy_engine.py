import unittest
from datetime import datetime, timezone
from strategy_engine import evaluate_eurusd, evaluate_account_risk, calculate_volume


class StrategyEngineTests(unittest.TestCase):
    def snapshot(self):
        return {"symbol": "EURUSD", "account_mode": "DEMO", "timestamp_ms": 1000000,
                "source": "EXNESS_SIGNED_READ_ONLY", "quote_source": "EXNESS_SIGNED_TICKS",
                "strategy_context": {
                    "h1_close": 1.1000, "h4_close": 1.1000,
                    "ema50_h1": 1.0900, "ema200_h1": 1.0800,
                    "ema50_h4": 1.0900, "ema200_h4": 1.0800,
                    "h1_structure": "BULLISH", "h1_resistance": 1.0950,
                    "h1_support": 1.0800, "m15_breakout_close": 1.0956,
                    "m15_retest_holds": True, "m15_pattern": "BULLISH_ENGULFING",
                    "rsi14_m15": 55.0, "distance_from_ema50_pips": 20.0,
                    "spread_pips": 1.2, "session_allowed": True, "news_clear": True,
                    "data_quality_ok": True, "execution_price_valid": True}}


    def test_trade_plan_builds_structure_based_12_to_18_pip_stop_and_two_targets(self):
        from strategy_engine import build_trade_plan
        data = self.snapshot()
        data["strategy_context"].update({"h1_support": 1.0987, "h1_resistance": 1.0990, "m15_breakout_close": 1.0996})
        plan = build_trade_plan(data, {"bid": 1.1000, "ask": 1.1002, "source": "EXNESS_SIGNED_TICKS", "timestamp_ms": 1000000}, now_ms=1000500)
        self.assertTrue(plan["allowed"])
        self.assertEqual(plan["side"], "buy")
        self.assertGreaterEqual(plan["stop_distance_pips"], 12)
        self.assertLessEqual(plan["stop_distance_pips"], 18)
        self.assertEqual(plan["target_1_reward_risk"], 2.0)
        self.assertEqual(plan["target_2_reward_risk"], 4.0)
        self.assertEqual(plan["execution_status"], "PLAN_ONLY_NO_ORDER_SENT")

    def test_trade_plan_rejects_stale_or_untrusted_live_quote(self):
        from strategy_engine import build_trade_plan
        data = self.snapshot()
        stale = build_trade_plan(
            data, {"bid": 1.1000, "ask": 1.1002,
                   "source": "EXNESS_SIGNED_TICKS", "timestamp_ms": 900000},
            now_ms=1000500,
        )
        untrusted = build_trade_plan(
            data, {"bid": 1.1000, "ask": 1.1002,
                   "source": "UNVERIFIED", "timestamp_ms": 1000000},
            now_ms=1000500,
        )
        self.assertFalse(stale["allowed"])
        self.assertFalse(untrusted["allowed"])

    def test_trade_plan_rejects_structure_stop_outside_user_risk_window(self):
        from strategy_engine import build_trade_plan
        data = self.snapshot()
        plan = build_trade_plan(data, {"bid": 1.1000, "ask": 1.1002, "source": "EXNESS_SIGNED_TICKS", "timestamp_ms": 1000000}, now_ms=1000500)
        self.assertFalse(plan["allowed"])
        self.assertIn("12 and 18 pips", plan["reason"])

    def test_sell_trade_plan_uses_ask_side_and_resistance_protection(self):
        from strategy_engine import build_trade_plan
        data = self.snapshot()
        c = data["strategy_context"]
        c.update({"h1_close": 1.0700, "h4_close": 1.0700,
                  "ema50_h1": 1.0800, "ema200_h1": 1.0900,
                  "ema50_h4": 1.0800, "ema200_h4": 1.0900,
                  "h1_structure": "BEARISH", "m15_breakout_close": 1.0744,
                  "m15_pattern": "BEARISH_PIN_BAR", "rsi14_m15": 45.0,
                  "h1_resistance": 1.0715, "h1_support": 1.0690,
                  "m15_breakout_close": 1.0684})
        plan = build_trade_plan(
            data, {"bid": 1.0700, "ask": 1.0702, "source": "EXNESS_SIGNED_TICKS", "timestamp_ms": 1000000}, now_ms=1000500,
        )
        self.assertTrue(plan["allowed"])
        self.assertEqual(plan["side"], "sell")
        self.assertGreater(plan["stop_loss"], plan["entry_reference"])
        self.assertLess(plan["take_profit_1"], plan["entry_reference"])

    def test_internal_ema_and_wilder_rsi_calculations(self):
        from strategy_engine import _ema, _rsi
        self.assertAlmostEqual(_ema([1.0, 2.0, 3.0], 2), 2.5)
        self.assertEqual(_rsi([float(i) for i in range(15)], 14), 100.0)
        self.assertEqual(_rsi([1.0] * 15, 14), 50.0)
        self.assertIsNone(_ema([1.0], 200))
        self.assertIsNone(_rsi([1.0] * 14, 14))

    def test_exness_iso_time_and_nested_bid_candles_are_normalized(self):
        from datetime import datetime, timedelta, timezone
        from strategy_engine import derive_strategy_context
        base = datetime(2026, 12, 14, 10, 0, tzinfo=timezone.utc)
        def candles(count, offset=0, interval_seconds=60):
            rows = []
            for i in range(count):
                close = 1.0 + offset + i * 0.00001
                candle_time = base - timedelta(seconds=(count - i) * interval_seconds)
                rows.append({
                    "time": candle_time.isoformat().replace("+00:00", "Z"),
                    "bid": {"open": close - 0.00002, "high": close + 0.00005,
                            "low": close - 0.00005, "close": close},
                    "volume": 10,
                })
            return rows
        snap = {"symbol": "EURUSD", "account_mode": "DEMO",
                "source": "EXNESS_SIGNED_READ_ONLY", "quote_source": "EXNESS_SIGNED_TICKS",
                "candles": candles(40, interval_seconds=15 * 60),
                "candles_h1": candles(205, 0.01, 60 * 60),
                "candles_h4": candles(205, 0.02, 4 * 60 * 60), "candles_closed": True,
                "bid": 1.0001, "ask": 1.0002, "timestamp_ms": 1797242400000}
        context = derive_strategy_context(snap)
        self.assertIn("ema200_h1", context)

    def test_news_clearance_requires_recent_explicit_source_evidence(self):
        from strategy_engine import derive_strategy_context
        stamp = 1797242400000
        def candles(count, offset=0, interval_ms=60_000):
            rows = []
            for i in range(count):
                close = 1.0 + offset + i * 0.00001
                rows.append({"time": stamp - (count - i) * interval_ms,
                    "open": close - 0.00002, "high": close + 0.00005,
                    "low": close - 0.00005, "close": close})
            return rows
        snap = {"symbol": "EURUSD", "account_mode": "DEMO",
                "source": "EXNESS_SIGNED_READ_ONLY", "quote_source": "EXNESS_SIGNED_TICKS",
                "candles": candles(40, interval_ms=15 * 60_000),
                "candles_h1": candles(205, 0.01, 60 * 60_000),
                "candles_h4": candles(205, 0.02, 4 * 60 * 60_000), "candles_closed": True,
                "bid": 1.0001, "ask": 1.0002, "timestamp_ms": stamp}
        self.assertFalse(derive_strategy_context(snap)["news_clear"])
        fresh_calendar = {
            "source": "configured-calendar",
            "fetched_at_ms": stamp - 60_000,
            "coverage_start_ms": stamp - 3_600_000,
            "coverage_end_ms": stamp + 86_400_000,
            "events": [],
        }
        allowed = derive_strategy_context(
            snap, news_clearance=fresh_calendar,
            expected_news_source="configured-calendar",
            execution_price_valid=True,
        )
        self.assertTrue(allowed["news_clear"])
        self.assertTrue(allowed["execution_price_valid"])
        stale_calendar = {**fresh_calendar, "fetched_at_ms": stamp - 600_000}
        stale = derive_strategy_context(
            snap, news_clearance=stale_calendar,
            expected_news_source="configured-calendar",
        )
        self.assertFalse(stale["news_clear"])
    def test_approved_eat_sessions_use_server_timestamp_and_reject_boundaries_weekends(self):
        from datetime import datetime, timezone
        from strategy_engine import approved_eat_session
        def stamp(year, month, day, hour, minute):
            return int(datetime(year, month, day, hour, minute, tzinfo=timezone.utc).timestamp() * 1000)
        # Monday 14 December 2026: UTC+3 = Africa/Kampala.
        self.assertTrue(approved_eat_session(stamp(2026, 12, 14, 7, 0)))   # 10:00 EAT
        self.assertTrue(approved_eat_session(stamp(2026, 12, 14, 9, 59)))  # 12:59 EAT
        self.assertFalse(approved_eat_session(stamp(2026, 12, 14, 10, 0))) # 13:00 EAT
        self.assertTrue(approved_eat_session(stamp(2026, 12, 14, 12, 30))) # 15:30 EAT
        self.assertTrue(approved_eat_session(stamp(2026, 12, 14, 15, 59)))# 18:59 EAT
        self.assertFalse(approved_eat_session(stamp(2026, 12, 14, 16, 0)))# 19:00 EAT
        self.assertFalse(approved_eat_session(stamp(2026, 12, 12, 7, 0)))  # Saturday
        self.assertFalse(approved_eat_session(None))
        self.assertFalse(approved_eat_session(True))

    def test_strategy_context_requires_attested_closed_candles_and_derives_indicators(self):
        from strategy_engine import derive_strategy_context
        stamp = 1797242400000
        def candles(count, offset=0, interval_ms=60_000):
            rows = []
            for i in range(count):
                close = 1.0 + offset + i * 0.00001
                rows.append({"time": stamp - (count - i) * interval_ms, "open": close - 0.00002,
                    "high": close + 0.00005, "low": close - 0.00005, "close": close})
            return rows
        snapshot = {"symbol": "EURUSD", "account_mode": "DEMO",
            "source": "EXNESS_SIGNED_READ_ONLY", "quote_source": "EXNESS_SIGNED_TICKS",
            "candles": candles(40, interval_ms=15 * 60_000),
            "candles_h1": candles(205, 0.01, 60 * 60_000),
            "candles_h4": candles(205, 0.02, 4 * 60 * 60_000), "candles_closed": True,
            "bid": 1.0001, "ask": 1.0002, "timestamp_ms": stamp}
        context = derive_strategy_context(snapshot)
        iso_snapshot = dict(snapshot)
        for key in ("candles", "candles_h1", "candles_h4"):
            iso_snapshot[key] = [
                {**candle, "time": datetime.fromtimestamp(
                    candle["time"] / 1000, tz=timezone.utc
                ).isoformat().replace("+00:00", "Z")}
                for candle in snapshot[key]
            ]
        self.assertIn("ema200_h1", derive_strategy_context(iso_snapshot))
        self.assertIn("ema200_h1", context)
        self.assertIn("ema200_h4", context)
        self.assertIn("rsi14_m15", context)
        self.assertEqual(context["rsi14_m15"], 100.0)
        self.assertIn("macd_histogram_m15", context)
        self.assertIsInstance(context["macd_histogram_m15"], float)
        self.assertIn("atr14_m15", context)
        self.assertGreater(context["atr14_m15"], 0.0)
        snapshot["candles_closed"] = False
        self.assertEqual(derive_strategy_context(snapshot), {})
        snapshot["candles_closed"] = True
        snapshot["candles"][-1]["time"] = snapshot["timestamp_ms"]
        closed_context = derive_strategy_context(snapshot)
        self.assertIn("ema200_h1", closed_context)
        self.assertTrue(closed_context["data_quality_ok"])
        snapshot["candles"][-1]["time"] -= 15 * 60_000
        snapshot["timestamp_ms"] += 12 * 60 * 60_000
        self.assertEqual(derive_strategy_context(snapshot), {})

    def test_invalid_numeric_strategy_evidence_is_rejected(self):
        data = self.snapshot()
        data["strategy_context"]["rsi14_m15"] = 150
        self.assertEqual(evaluate_eurusd(data, now_ms=1000500)["label"], "NO TRADE")
        data = self.snapshot()
        data["strategy_context"]["h1_resistance"] = -1
        self.assertEqual(evaluate_eurusd(data, now_ms=1000500)["label"], "NO TRADE")

    def test_complete_buy_setup_is_analysis_only(self):
        result = evaluate_eurusd(self.snapshot(), now_ms=1000500)
        self.assertEqual(result["label"], "BUY SETUP")
        self.assertEqual(result["buy_score"], 100)
        self.assertIn("no order was sent", result["reason"])

    def test_sell_setup(self):
        data = self.snapshot()
        c = data["strategy_context"]
        c.update({"h1_close": 1.0700, "h4_close": 1.0700,
                  "ema50_h1": 1.0800, "ema200_h1": 1.0900,
                  "ema50_h4": 1.0800, "ema200_h4": 1.0900,
                  "h1_structure": "BEARISH", "m15_breakout_close": 1.0744,
                  "m15_pattern": "BEARISH_PIN_BAR", "rsi14_m15": 45.0})
        self.assertEqual(evaluate_eurusd(data, now_ms=1000500)["label"], "SELL SETUP")

    def test_technical_signal_does_not_depend_on_calendar_availability(self):
        data = self.snapshot()
        data["strategy_context"].pop("news_clear", None)
        result = evaluate_eurusd(data, now_ms=1000500)
        self.assertEqual(result["label"], "BUY SETUP")
        data["strategy_context"]["news_clear"] = False
        result = evaluate_eurusd(data, now_ms=1000500)
        self.assertEqual(result["label"], "BUY SETUP")

    def test_future_and_stale_data_rejected(self):
        data = self.snapshot()
        self.assertEqual(evaluate_eurusd(data, now_ms=999999)["label"], "NO TRADE")
        self.assertEqual(evaluate_eurusd(data, now_ms=1010001)["label"], "NO TRADE")

    def test_live_account_rejected(self):
        data = self.snapshot()
        data["account_mode"] = "REAL"
        self.assertEqual(evaluate_eurusd(data, now_ms=1000500)["label"], "NO TRADE")

    def test_wrong_symbol_rejected(self):
        data = self.snapshot()
        data["symbol"] = "XAUUSD"
        self.assertEqual(evaluate_eurusd(data, now_ms=1000500)["label"], "NO TRADE")

    def test_blocked_news_does_not_erase_technical_signal_but_execution_stays_separate(self):
        data = self.snapshot()
        data["strategy_context"]["news_clear"] = False
        self.assertEqual(evaluate_eurusd(data, now_ms=1000500)["label"], "BUY SETUP")

    def test_spread_gate(self):
        data = self.snapshot()
        data["strategy_context"]["spread_pips"] = 2.1
        self.assertEqual(evaluate_eurusd(data, now_ms=1000500)["label"], "NO TRADE")

    def test_retest_gate(self):
        data = self.snapshot()
        data["strategy_context"]["m15_retest_holds"] = False
        self.assertEqual(evaluate_eurusd(data, now_ms=1000500)["label"], "NO TRADE")

    def test_rsi_gate(self):
        data = self.snapshot()
        data["strategy_context"]["rsi14_m15"] = 70
        self.assertEqual(evaluate_eurusd(data, now_ms=1000500)["label"], "NO TRADE")

    def test_structure_conflict_rejected(self):
        data = self.snapshot()
        data["strategy_context"]["h1_structure"] = "BEARISH"
        self.assertEqual(evaluate_eurusd(data, now_ms=1000500)["label"], "NO TRADE")

    def test_daily_weekly_and_drawdown_stops(self):
        d = evaluate_account_risk(balance=1000, equity=890, day_start_equity=1000,
            week_start_equity=1000, peak_equity=1000, open_positions=0,
            trades_today=0, daily_losses=0, consecutive_losses=0)
        self.assertFalse(d.allowed)
        self.assertIn("Daily equity loss limit reached.", d.reasons)
        self.assertIn("Weekly equity loss limit reached.", d.reasons)
        self.assertIn("Maximum equity drawdown reached.", d.reasons)

    def test_position_trade_and_loss_count_stops(self):
        d = evaluate_account_risk(balance=1000, equity=1000, day_start_equity=1000,
            week_start_equity=1000, peak_equity=1000, open_positions=2,
            trades_today=3, daily_losses=2, consecutive_losses=4)
        self.assertFalse(d.allowed)
        self.assertEqual(len(d.reasons), 4)

    def test_valid_account_risk_passes(self):
        d = evaluate_account_risk(balance=1000, equity=995, day_start_equity=1000,
            week_start_equity=1000, peak_equity=1000, open_positions=0,
            trades_today=1, daily_losses=0, consecutive_losses=0)
        self.assertTrue(d.allowed)

    def test_daily_profit_target_stops_new_trades(self):
        d = evaluate_account_risk(balance=1040, equity=1040, day_start_equity=1000,
            week_start_equity=1000, peak_equity=1040, open_positions=0,
            trades_today=1, daily_losses=0, consecutive_losses=0)
        self.assertFalse(d.allowed)
        self.assertIn("Daily profit target reached; stop opening new trades.", d.reasons)

    def test_invalid_risk_limits_rejected(self):
        d = evaluate_account_risk(balance=1000, equity=1000, day_start_equity=1000,
            week_start_equity=1000, peak_equity=1000, open_positions=0,
            trades_today=0, daily_losses=0, consecutive_losses=0, max_positions=0)
        self.assertFalse(d.allowed)

    def test_minimum_volume_that_breaches_risk_is_rejected(self):
        d = calculate_volume(equity=100, risk_percent=0.5, entry_price=1.1,
            stop_price=1.098, tick_size=0.0001, tick_value_per_lot=10,
            volume_min=0.01, volume_max=100, volume_step=0.01,
            free_margin=100, margin_per_lot=100, max_margin_fraction=0.25)
        self.assertFalse(d.allowed)
        self.assertEqual(d.volume, 0.0)

    def test_volume_rounds_down_to_broker_step(self):
        d = calculate_volume(equity=10000, risk_percent=0.5, entry_price=1.1,
            stop_price=1.099, tick_size=0.0001, tick_value_per_lot=10,
            volume_min=0.01, volume_max=100, volume_step=0.01,
            free_margin=10000, margin_per_lot=1000)
        self.assertTrue(d.allowed)
        self.assertLessEqual(d.estimated_loss, d.risk_amount)
        self.assertAlmostEqual(d.volume * 100, round(d.volume * 100))

    def test_non_aligned_minimum_rounds_up_to_a_valid_step(self):
        d = calculate_volume(equity=410, risk_percent=0.5, entry_price=1.1,
            stop_price=1.099, tick_size=0.0001, tick_value_per_lot=10,
            volume_min=0.015, volume_max=0.505, volume_step=0.01,
            free_margin=10000, margin_per_lot=1000)
        self.assertTrue(d.allowed)
        self.assertAlmostEqual(d.volume, 0.02)
        self.assertGreaterEqual(d.volume, 0.015)
        self.assertAlmostEqual(d.volume / 0.01, round(d.volume / 0.01))
        self.assertLessEqual(d.estimated_loss, d.risk_amount)

    def test_missing_stop_loss_rejected(self):
        d = calculate_volume(equity=10000, risk_percent=0.5, entry_price=1.1,
            stop_price=1.1, tick_size=0.0001, tick_value_per_lot=10,
            volume_min=0.01, volume_max=100, volume_step=0.01,
            free_margin=10000, margin_per_lot=1000)
        self.assertFalse(d.allowed)

    def test_unknown_broker_specification_rejected(self):
        d = calculate_volume(equity=10000, risk_percent=0.5, entry_price=1.1,
            stop_price=1.099, tick_size=0, tick_value_per_lot=10,
            volume_min=0.01, volume_max=100, volume_step=0.01,
            free_margin=10000, margin_per_lot=1000)
        self.assertFalse(d.allowed)


if __name__ == "__main__":
    unittest.main()
