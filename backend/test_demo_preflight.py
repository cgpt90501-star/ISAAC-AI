import unittest

from backend.demo_preflight import (
    DemoPreflightError, TrustedDemoPreflight, build_demo_preflight, _REQUIRED_GATES,
)


class DemoPreflightTests(unittest.IsolatedAsyncioTestCase):
    NOW = 1_800_000_000_000

    def evidence(self):
        return {
            "account_checked_at_ms": self.NOW - 1000,
            "conditions_checked_at_ms": self.NOW - 1000,
            "account": {
                "account_id": "123456789", "is_demo": True,
                "settings": {"trade_mode": "enabled", "account_status": "active"},
            },
            "instrument_conditions": {
                "instrument": "EURUSD", "trade_mode": "enabled",
                "exec_mode": "instant", "point_digits": 5,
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
                "side": "buy", "stop_loss": 1.08400, "take_profit_1": 1.08720,
            },
            "strategy_context": {"session_allowed": True, "source": "EXNESS_SIGNED_READ_ONLY",
                                "quote_source": "EXNESS_SIGNED_TICKS", "timestamp_ms": self.NOW - 1000},
            "news_calendar": {
                "source": "trusted-calendar",
                "fetched_at_ms": self.NOW - 1000,
                "coverage_start_ms": self.NOW - 3_600_000,
                "coverage_end_ms": self.NOW + 86_400_000,
                "events": [],
            },
            "risk": {"allowed": True, "checked_at_ms": self.NOW,
                      "trades_today": 1, "daily_losses": 0, "consecutive_losses": 0,
                      "daily_loss_pct": "0.5", "daily_profit_pct": "0.5",
                      "weekly_loss_pct": "1.0", "risk_pct": "1.0",
                      "martingale_detected": False},
            "margin": {"sufficient": True, "checked_at_ms": self.NOW},
            "intent": {
                "side": "buy", "volume": "0.01", "price": "1.08520",
                "deviation": "2", "stop_loss_price": "1.08400",
                "take_profit_price": "1.08720",
            },
        }

    def evaluate(self, evidence):
        return build_demo_preflight(
            evidence, expected_account_id="123456789",
            expected_news_source="trusted-calendar", now_ms=self.NOW,
        )

    async def test_async_preflight_adapter_fetches_evidence_and_fails_closed(self):
        provider = TrustedDemoPreflight(
            lambda _intent: self.evidence(),
            expected_account_id="123456789",
            expected_news_source="trusted-calendar",
            clock_ms=lambda: self.NOW,
        )
        result = await provider({"side": "buy"})
        self.assertTrue(result["passed"])

        async def broken(_intent):
            raise RuntimeError("private provider error")

        unavailable = TrustedDemoPreflight(
            broken, expected_account_id="123456789",
            expected_news_source="trusted-calendar",
            clock_ms=lambda: self.NOW,
        )
        with self.assertRaises(DemoPreflightError):
            await unavailable({"side": "buy"})

    def test_all_independent_evidence_gates_must_pass(self):
        result = self.evaluate(self.evidence())
        self.assertTrue(result["passed"])
        self.assertEqual(result["source"], "ISAAC_TRUSTED_PREFLIGHT")
        self.assertTrue(all(result["gates"][name] is True for name in _REQUIRED_GATES))

    def test_wrong_account_mode_or_instrument_blocks(self):
        evidence = self.evidence()
        evidence["account"]["is_demo"] = False
        self.assertFalse(self.evaluate(evidence)["passed"])

        evidence = self.evidence()
        evidence["instrument_conditions"]["exec_mode"] = "market"
        self.assertFalse(self.evaluate(evidence)["passed"])

    def test_missing_or_unknown_news_clearance_blocks_execution_even_when_analysis_is_available(self):
        evidence = self.evidence()
        evidence.pop("news_calendar")
        result = self.evaluate(evidence)
        self.assertFalse(result["passed"])
        self.assertFalse(result["gates"]["news_and_session_clear"])

        evidence = self.evidence()
        evidence["strategy_context"]["session_allowed"] = False
        result = self.evaluate(evidence)
        self.assertFalse(result["passed"])
        self.assertFalse(result["gates"]["news_and_session_clear"])

    def test_stale_news_risk_or_margin_blocks(self):
        for field, patch in (
            ("news_calendar", {"fetched_at_ms": self.NOW - 400_000}),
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
            {"martingale_detected": True},
        )
        for patch in cases:
            evidence = self.evidence()
            evidence["risk"].update(patch)
            with self.subTest(patch=patch):
                self.assertFalse(self.evaluate(evidence)["passed"])

    def test_conflicting_position_spread_or_slippage_blocks(self):
        evidence = self.evidence()
        evidence["snapshot"]["snapshot"]["positions"] = [{
            "position_id": "20001", "instrument": "EURUSD", "state": "open",
        }]
        self.assertFalse(self.evaluate(evidence)["passed"])

        evidence = self.evidence()
        evidence["quote"]["ask"] = 1.08550
        self.assertFalse(self.evaluate(evidence)["passed"])

        evidence = self.evidence()
        evidence["intent"]["price"] = "1.08600"
        self.assertFalse(self.evaluate(evidence)["passed"])

    def test_broker_volume_step_and_strategy_plan_must_match(self):
        evidence = self.evidence()
        evidence["intent"]["volume"] = "0.015"
        self.assertFalse(self.evaluate(evidence)["passed"])

        evidence = self.evidence()
        evidence["intent"]["take_profit_price"] = "1.08800"
        self.assertFalse(self.evaluate(evidence)["passed"])

        evidence = self.evidence()
        evidence["strategy_plan"]["take_profit_2"] = 1.09000
        self.assertFalse(self.evaluate(evidence)["passed"])


if __name__ == "__main__":
    unittest.main()
