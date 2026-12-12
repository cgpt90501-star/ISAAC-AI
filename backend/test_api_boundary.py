"""Backend API boundary tests; these assert no order route is exposed."""
import unittest
from types import SimpleNamespace

from backend.app import app, _authorized


class BackendApiBoundaryTests(unittest.TestCase):
    def test_bearer_token_is_required_and_compared_exactly(self):
        config = SimpleNamespace(api_token="a-test-token-with-enough-entropy")
        self.assertTrue(_authorized("Bearer a-test-token-with-enough-entropy", config))
        self.assertFalse(_authorized(None, config))
        self.assertFalse(_authorized("Basic a-test-token-with-enough-entropy", config))
        self.assertFalse(_authorized("Bearer wrong-token", config))

    def test_no_order_mutation_route_is_exposed(self):
        paths = {route.path for route in app.routes}
        self.assertIn("/health", paths)
        self.assertIn("/v1/status", paths)
        self.assertFalse(any("order" in path or "position" in path for path in paths))

    def test_interactive_api_documentation_is_disabled(self):
        paths = {route.path for route in app.routes}
        self.assertNotIn("/docs", paths)
        self.assertNotIn("/redoc", paths)
        self.assertNotIn("/openapi.json", paths)


if __name__ == "__main__":
    unittest.main()
