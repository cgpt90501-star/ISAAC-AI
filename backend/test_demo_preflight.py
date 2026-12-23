import unittest

from backend.demo_preflight import (
    DemoPreflightError, TrustedDemoPreflight, build_demo_preflight, build_eur_usd_margin_evidence,
    build_demo_position_close_preflight, _REQUIRED_GATES,
)


class DemoPreflightTests(unittest.IsolatedAsyncioTestCase):
    NOW = 1_800_000_000_000

    def evidence(self):
        evidence = {
            "account_checked_at_ms": self.NOW - 1000,
            "conditions_checked_at_ms": self.NOW - 1000,
            "account": {
                "account_id": "123456789", "is_demo": True,
                "settings": {
                    "trade_mode": "enabled", "account_status": "active",
                    "currency": "USD", "leverage": "2000",
                },
            },
            "instrument_conditions": {
                "instrument": "EURUSD", "trade_mode": "enabled",
                "exec_mode": "instant", "point_digits": 5,
                "calc_mode": "forex", "margin_currency": "EUR",
                "quote_currency": "USD", "contract_size": "100000",
                "volume_min": "0.01", "volume_max": "10", "volume_step": "0.01",
            },
            "quote": {
                "bid": 1.08500, "ask": 1.08520,
                "source": "EXNESS_SIGNED_TICKS", "timestamp_ms": self.NOW - 1000,
            },
            "snapshot": {
                "source": "EXNESS_SIGNED_READ_ONLY", "checked_at_ms": self.NOW - 1000,
                "snapshot": {
                    "orders": [], "positions": [],
                    "account_state": {
                        "balance": "100.00", "equity": "100.00", "used_margin": "0",
                    },
                },
            },
            "strategy_plan": {
                "allowed": True, "symbol": "EURUSD", "account_mode": "DEMO",
                "side": "buy", "stop_loss": 1.08400,
                "take_profit_1": 1.08760, "take_profit_2": 1.09000,
            },
            "strategy_context": {
                "session_allowed": True, "source": "EXNESS_SIGNED_READ_ONLY",
                "quote_source": "EXNESS_SIGNED_TICKS", "timestamp_ms": self.NOW - 1000,
                "news_clear": True,
            },
            "monitor_health": {"scheduler_ready": True, "active_positions": 0, "issues": []},
            "risk": {
                "allowed": True, "checked_at_ms": self.NOW,
                "trades_today": 1, "daily_losses": 0, "consecutive_losses": 0,
                "daily_loss_pct": "0.5", "daily_profit_pct": "0.5",
                "weekly_loss_pct": "1.0", "drawdown_pct": "0", "risk_pct": "1.0", "proposed_risk_pct": "0.2",
                "martingale_detected": False,
            },
            "intent": {
                "side": "buy", "volume": "0.01", "price": "1.08520",
                "deviation": "2", "stop_loss_price": "1.08400",
                "take_profit_price": "1.09000", "take_profit_1": "1.08760",
            },
        }
        evidence["margin"] = build_eur_usd_margin_evidence(
            account=evidence["account"],
            conditions=evidence["instrument_conditions"],
            quote=evidence["quote"],
            snapshot=evidence["snapshot"]["snapshot"],
            intent=evidence["intent"],
            checked_at_ms=self.NOW,
        )
        return evidence

    def evaluate(self, evidence):
        return build_demo_preflight(
            evidence, expected_account_id="123456789", now_ms=self.NOW,
        )

    def test_stop_loss_distance_must_be_between_12_and_18_pips(self):
        for stop, label in ((1.08401, "11.9 pips"), (1.08339, "18.1 pips")):
            with self.subTest(distance=label):
                evidence = self.evidence()
                evidence["intent"]["stop_loss_price"] = f"{stop:.5f}"
                evidence["strategy_plan"]["stop_loss"] = stop
                result = self.evaluate(evidence)
                self.assertFalse(result["passed"])
                self.assertIs(result["gates"]["stop_loss_valid"], False)

    async def test_async_preflight_adapter_fetches_evidence_and_fails_closed(self):
        now = self.NOW
        class RiskLedger:
            async def record_account_snapshot(self, *_args):
                return {"recorded": True}
            async def get_risk_state(self, **_kwargs):
                return {"allowed": True, "checked_at_ms": now,
                        "trades_today": 1, "daily_losses": 0,
                        "consecutive_losses": 0, "daily_loss_pct": "0",
                        "daily_profit_pct": "0", "weekly_loss_pct": "0", "drawdown_pct": "0",
                        "risk_pct": 1.0, "martingale_detected": False}
        ledger = RiskLedger()
        provider = TrustedDemoPreflight(
            lambda _intent: self.evidence(),
            expected_account_id="123456789",
            risk_ledger=ledger,
            clock_ms=lambda: self.NOW,
        )
        result = await provider({"side": "buy"})
        self.assertTrue(result["passed"])

        async def broken(_intent):
            raise RuntimeError("private provider error")

        unavailable = TrustedDemoPreflight(
            broken, expected_account_id="123456789",
            risk_ledger=ledger,
            clock_ms=lambda: self.NOW,
        )
        with self.assertRaises(DemoPreflightError):
            await unavailable({"side": "buy"})

    def test_all_independent_evidence_gates_must_pass(self):
        result = self.evaluate(self.evidence())
        self.assertTrue(result["passed"])
        self.assertEqual(result["source"], "ISAAC_TRUSTED_PREFLIGHT")
        self.assertTrue(all(result["gates"][name] is True for name in _REQUIRED_GATES))

    def test_position_monitor_must_be_ready_before_new_risk(self):
        evidence = self.evidence()
        evidence["monitor_health"] = {"scheduler_ready": False, "active_positions": 1, "issues": ["ALARM_MISSING"]}
        result = self.evaluate(evidence)
        self.assertFalse(result["passed"])
        self.assertFalse(result["gates"]["position_monitor_ready"])

    def test_wrong_account_mode_or_instrument_blocks(self):
        evidence = self.evidence()
        evidence["account"]["is_demo"] = False
        self.assertFalse(self.evaluate(evidence)["passed"])

        evidence = self.evidence()
        evidence["instrument_conditions"]["exec_mode"] = "market"
        self.assertFalse(self.evaluate(evidence)["passed"])

    def test_stale_risk_or_margin_blocks_without_calendar_dependency(self):
        for field, patch in (
            ("risk", {"checked_at_ms": self.NOW - 20_000}),
            ("margin", {"checked_at_ms": self.NOW - 20_000}),
        ):
            evidence = self.evidence()
            evidence[field].update(patch)
            with self.subTest(field=field):
                self.assertFalse(self.evaluate(evidence)["passed"])

    def test_each_user_risk_limit_and_martingale_rule_is_enforced(self):
        cases = (
            {"trades_today": 3},
            {"daily_losses": 2},
            {"consecutive_losses": 4},
            {"daily_loss_pct": "3.0"},
            {"daily_profit_pct": "4.0"},
            {"weekly_loss_pct": "6.0"},
            {"risk_pct": "1.01"},
            {"proposed_risk_pct": "1.01"},
            {"martingale_detected": True},
        )
        for patch in cases:
            evidence = self.evidence()
            evidence["risk"].update(patch)
            with self.subTest(patch=patch):
                self.assertFalse(self.evaluate(evidence)["passed"])

    def test_missing_news_clearance_blocks_new_entries(self):
        evidence = self.evidence()
        evidence["strategy_context"].pop("news_clear")
        self.assertFalse(self.evaluate(evidence)["passed"])

    def test_one_existing_position_allows_second_but_two_block_third(self):
        evidence = self.evidence()
        evidence["snapshot"]["snapshot"]["positions"] = [{
            "position_id": "20001", "instrument": "EURUSD", "state": "open",
        }]
        self.assertTrue(self.evaluate(evidence)["passed"])
        evidence["snapshot"]["snapshot"]["positions"].append({
            "position_id": "20002", "instrument": "EURUSD", "state": "open",
        })
        self.assertFalse(self.evaluate(evidence)["passed"])

    def test_conflicting_position_spread_or_slippage_blocks(self):
        evidence = self.evidence()
        evidence["quote"]["ask"] = 1.08550
        self.assertFalse(self.evaluate(evidence)["passed"])

        evidence = self.evidence()
        evidence["intent"]["price"] = "1.08600"
        self.assertFalse(self.evaluate(evidence)["passed"])


    def test_partial_close_preflight_requires_reached_1_to_2_target_and_valid_runner_volume(self):
        evidence = self.evidence()
        evidence["instrument_conditions"].update({
            "volume_min": "0.001", "volume_step": "0.001",
        })
        evidence["quote"].update({"bid": 1.08770, "ask": 1.08790})
        evidence["snapshot"]["snapshot"]["positions"] = [{
            "position_id": "20001", "instrument": "EURUSD", "direction": "buy",
            "volume": "0.010", "state": "open",
            "stop_loss_price": "1.08400", "take_profit_price": "1.09000",
        }]
        evidence["position_protection"] = {
            "source": "EXNESS_SIGNED_TRADING_SNAPSHOT",
            "position_id": "20001", "stop_loss": True, "take_profit": True,
            "stop_loss_price": "1.08400", "take_profit_price": "1.09000",
        }
        intent = {
            "action": "partial_close_position", "position_id": "20001",
            "volume": "0.005", "price": "1.08770", "deviation": "0",
            "target_1": "1.08760", "runner_target_2": "1.09000",
            "expected_remaining_volume": "0.005",
        }
        result = build_demo_position_close_preflight(
            evidence, intent, expected_account_id="123456789", now_ms=self.NOW,
        )
        self.assertTrue(result["passed"])
        self.assertTrue(result["gates"]["partial_target_reached"])
        self.assertTrue(result["gates"]["partial_volume_valid"])
        self.assertTrue(result["gates"]["runner_protection_verified"])

        evidence["quote"].update({"bid": 1.08750, "ask": 1.08770})
        missed = build_demo_position_close_preflight(
            evidence, intent, expected_account_id="123456789", now_ms=self.NOW,
        )
        self.assertFalse(missed["passed"])
        self.assertFalse(missed["gates"]["partial_target_reached"])

        evidence["quote"].update({"bid": 1.08770, "ask": 1.08790})
        bad_volume = {**intent, "volume": "0.0045", "expected_remaining_volume": "0.0055"}
        invalid = build_demo_position_close_preflight(
            evidence, bad_volume, expected_account_id="123456789", now_ms=self.NOW,
        )
        self.assertFalse(invalid["passed"])
        self.assertFalse(invalid["gates"]["partial_volume_valid"])

    def test_broker_volume_step_and_strategy_plan_must_match(self):
        evidence = self.evidence()
        evidence["intent"]["volume"] = "0.015"
        self.assertFalse(self.evaluate(evidence)["passed"])

        evidence = self.evidence()
        evidence["intent"]["take_profit_price"] = "1.08760"
        self.assertFalse(self.evaluate(evidence)["passed"])

        evidence = self.evidence()
        evidence["strategy_plan"]["take_profit_2"] = 1.09050
        self.assertFalse(self.evaluate(evidence)["passed"])


    async def test_broker_approval_adapts_trusted_envelope_to_literal_bool(self):
        now = self.NOW

        class RiskLedger:
            async def record_account_snapshot(self, *_args):
                return {"recorded": True}
            async def get_risk_state(self, **_kwargs):
                return {"allowed": True, "checked_at_ms": now,
                        "trades_today": 1, "daily_losses": 0,
                        "consecutive_losses": 0, "daily_loss_pct": "0",
                        "daily_profit_pct": "0", "weekly_loss_pct": "0",
                        "drawdown_pct": "0", "risk_pct": 1.0,
                        "martingale_detected": False}

        provider = TrustedDemoPreflight(
            lambda _intent: self.evidence(),
            expected_account_id="123456789",
            risk_ledger=RiskLedger(),
            clock_ms=lambda: now,
        )
        self.assertIs(await provider.broker_approval({"side": "buy"}), True)

        evidence = self.evidence()
        evidence["margin"] = {"sufficient": False, "checked_at_ms": now}
        blocked = TrustedDemoPreflight(
            lambda _intent: evidence,
            expected_account_id="123456789",
            risk_ledger=RiskLedger(),
            clock_ms=lambda: now,
        )
        self.assertIs(await blocked.broker_approval({"side": "buy"}), False)

        stale = TrustedDemoPreflight(
            lambda _intent: self.evidence(),
            expected_account_id="123456789",
            risk_ledger=RiskLedger(),
            clock_ms=lambda: now + 20_000,
        )
        self.assertIs(await stale.broker_approval({"side": "buy"}), False)


if __name__ == "__main__":
    unittest.main()
