import unittest

from backend.demo_runtime import _eurusd_proposed_risk_percent


class ProposedRiskTests(unittest.TestCase):
    def setUp(self):
        self.account = {"is_demo": True, "settings": {"currency": "USD"}}
        self.conditions = {
            "instrument": "EURUSD", "quote_currency": "USD",
            "calc_mode": "forex", "point_digits": 5,
            "contract_size": "100000",
            "commission_settings": {"commission_type": "undefined"},
        }
        self.intent = {
            "volume": "0.01", "price": "1.08520",
            "stop_loss_price": "1.08400", "deviation": "2",
        }

    def test_risk_estimate_includes_deviation_buffer(self):
        risk = _eurusd_proposed_risk_percent(
            account=self.account, conditions=self.conditions,
            intent=self.intent, equity="1000",
        )
        self.assertLess(float(risk), 1.0)
        self.assertGreater(float(risk), 0.1)

    def test_oversized_minimum_lot_exceeds_one_percent_on_small_equity(self):
        risk = _eurusd_proposed_risk_percent(
            account=self.account, conditions=self.conditions,
            intent=self.intent, equity="100",
        )
        self.assertGreater(float(risk), 1.0)

    def test_unsupported_account_currency_fails_closed(self):
        account = {"is_demo": True, "settings": {"currency": "UGX"}}
        with self.assertRaises(ValueError):
            _eurusd_proposed_risk_percent(
                account=account, conditions=self.conditions,
                intent=self.intent, equity="1000",
            )

    def test_unknown_commission_mode_fails_closed(self):
        conditions = {**self.conditions, "commission_settings": {
            "commission_type": "unknown",
        }}
        with self.assertRaises(ValueError):
            _eurusd_proposed_risk_percent(
                account=self.account, conditions=conditions,
                intent=self.intent, equity="1000",
            )


if __name__ == "__main__":
    unittest.main()
