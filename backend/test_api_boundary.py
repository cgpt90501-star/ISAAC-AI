"""Backend API boundary tests for read-only data and explicitly gated DEMO mutations."""
import asyncio
import unittest
from types import SimpleNamespace

from fastapi import HTTPException
from starlette.requests import Request

from backend.app import app, _authorized, _calendar_gate, _demo_execution_authorized, _diagnostics_worker_route_allowed, _is_read_only_diagnostics_worker, _journal_ready, _request_environment
from backend.calendar_client import PublicEconomicCalendar


class BackendApiBoundaryTests(unittest.TestCase):
    def test_bearer_token_is_required_and_compared_exactly(self):
        config = SimpleNamespace(api_token="a-test-token-with-enough-entropy")
        self.assertTrue(_authorized("Bearer a-test-token-with-enough-entropy", config))
        self.assertFalse(_authorized(None, config))
        self.assertFalse(_authorized("Basic a-test-token-with-enough-entropy", config))
        self.assertFalse(_authorized("Bearer wrong-token", config))

    def test_only_read_only_exness_market_data_routes_are_exposed(self):
        routes = {}
        for route in app.routes:
            if hasattr(route, "path"):
                routes.setdefault(route.path, set()).update(route.methods or set())
        self.assertIn("/health", routes)
        self.assertIn("/v1/status", routes)
        self.assertIn("/v1/news/clearance", routes)
        self.assertIn("/v1/market-data/instruments", routes)
        self.assertIn("/v1/market-data/instruments/{instrument}/conditions", routes)
        self.assertIn("/v1/market-data/candles", routes)
        self.assertIn("/v1/automation/control", routes)
        self.assertIn("/v1/ai/control", routes)
        self.assertIn("/v1/demo/positions/managed", routes)
        self.assertIn("/v1/demo/positions/close", routes)
        self.assertIn("/v1/risk/state", routes)
        self.assertIn("/v1/assistant/chat", routes)
        for path, route in routes.items():
            if path in {"/v1/demo/positions/open", "/v1/demo/positions/close", "/v1/assistant/chat"}:
                self.assertEqual(route, {"POST"}, path)
            elif path in {"/v1/automation/control", "/v1/ai/control"}:
                self.assertEqual(route, {"GET", "POST"}, path)
            elif path.startswith("/v1/"):
                self.assertEqual(route, {"GET"}, path)
        mutation_routes = [
            path for path, route in routes.items()
            if path.startswith("/v1/") and route - {"GET"}
        ]
        self.assertEqual(
            set(mutation_routes),
            {"/v1/demo/positions/open", "/v1/demo/positions/close",
             "/v1/automation/control", "/v1/ai/control", "/v1/assistant/chat"},
        )

    def test_cloudflare_request_environment_copies_only_known_binding_names(self):
        bindings = SimpleNamespace(
            ISAAC_APP_BEARER_TOKEN="test-token",
            EXN_API_KEY="test-api-key",
            EXN_PRIVATE_KEY="never-print-this",
            EXN_ACCOUNT_ID="123456",
            EXN_DEMO_ACCOUNT_ID="123456",
            EXN_DISCOVERY_BASE_URL="https://api.example",
            ECONOMIC_CALENDAR_URL="https://calendar.example/feed",
            ECONOMIC_CALENDAR_TOKEN="calendar-secret",
            ECONOMIC_CALENDAR_SOURCE="trusted-calendar",
            GROQ_KEY="server-side-ai-provider-secret",
            ISAAC_DIAGNOSTIC_TOKEN="legacy-token-must-not-be-copied",
            ISAAC_BACKEND_BEARER_TOKEN="legacy-token-must-not-be-copied",
            UNRELATED_SECRET="must-not-be-copied",
        )
        request = Request({
            "type": "http",
            "method": "GET",
            "path": "/v1/status",
            "headers": [],
            "query_string": b"",
            "scheme": "https",
            "server": ("example.com", 443),
            "client": ("127.0.0.1", 12345),
            "http_version": "1.1",
            "env": bindings,
        })
        values = _request_environment(request)
        self.assertEqual(values["EXN_ACCOUNT_ID"], "123456")
        self.assertEqual(values["ECONOMIC_CALENDAR_SOURCE"], "trusted-calendar")
        self.assertEqual(values["GROQ_KEY"], "server-side-ai-provider-secret")
        self.assertNotIn("UNRELATED_SECRET", values)
        self.assertNotIn("ISAAC_DIAGNOSTIC_TOKEN", values)
        self.assertNotIn("ISAAC_BACKEND_BEARER_TOKEN", values)

    def test_diagnostics_worker_exposes_only_the_explicit_read_only_paths(self):
        allowed = {
            "/health", "/diagnose", "/v1/status",
            "/v1/account/verification", "/v1/market-data/candles",
            "/v1/automation/diagnostics",
        }
        for path in allowed:
            self.assertTrue(_diagnostics_worker_route_allowed("GET", path), path)
        self.assertFalse(_diagnostics_worker_route_allowed("POST", "/v1/automation/diagnostics"))
        self.assertFalse(_diagnostics_worker_route_allowed("GET", "/v1/automation/control"))
        self.assertFalse(_diagnostics_worker_route_allowed("POST", "/v1/demo/positions/open"))

    def test_read_only_diagnostics_worker_cannot_mutate_controller_state(self):
        self.assertTrue(_is_read_only_diagnostics_worker({
            "ISAAC_WORKER_NAME": "isaac-exness-diagnostics",
            "ISAAC_WORKER_MODE": "READ_ONLY_DEMO_DIAGNOSTICS",
        }))
        self.assertTrue(_is_read_only_diagnostics_worker({
            "ISAAC_WORKER_MODE": "READ_ONLY_DEMO_DIAGNOSTICS",
        }))
        self.assertTrue(_is_read_only_diagnostics_worker(
            SimpleNamespace(ISAAC_WORKER_MODE="READ_ONLY_DEMO_DIAGNOSTICS")
        ))
        self.assertFalse(_is_read_only_diagnostics_worker({
            "ISAAC_WORKER_NAME": "isaac-ai-trusted-backend",
            "ISAAC_WORKER_MODE": "TRUSTED_DEMO_EXECUTION",
        }))
        self.assertTrue(_is_read_only_diagnostics_worker({}))
        self.assertTrue(_is_read_only_diagnostics_worker(None))

    def test_read_only_diagnostics_worker_cannot_be_authorized_for_execution(self):
        self.assertFalse(_demo_execution_authorized({
            "ISAAC_DEMO_EXECUTION_ENABLED": "true",
            "ISAAC_WORKER_NAME": "isaac-exness-diagnostics",
            "ISAAC_WORKER_MODE": "READ_ONLY_DEMO_DIAGNOSTICS",
        }))
        self.assertFalse(_demo_execution_authorized({
            "ISAAC_DEMO_EXECUTION_ENABLED": "true",
            "ISAAC_WORKER_MODE": "READ_ONLY_DEMO_DIAGNOSTICS",
        }))
        self.assertTrue(_demo_execution_authorized({
            "ISAAC_DEMO_EXECUTION_ENABLED": "true",
            "ISAAC_WORKER_NAME": "isaac-ai-trusted-backend",
            "ISAAC_WORKER_MODE": "TRUSTED_DEMO_EXECUTION",
        }))
        self.assertFalse(_demo_execution_authorized({
            "ISAAC_DEMO_EXECUTION_ENABLED": "false",
            "ISAAC_WORKER_MODE": "TRUSTED_DEMO_EXECUTION",
        }))

    def test_free_calendar_is_default_without_paid_secrets(self):
        request = Request({
            "type": "http", "method": "GET", "path": "/v1/news/clearance",
            "headers": [], "query_string": b"", "scheme": "https",
            "server": ("example.com", 443), "client": ("127.0.0.1", 1),
            "http_version": "1.1", "env": {},
        })
        self.assertIsInstance(_calendar_gate(request), PublicEconomicCalendar)

    def test_partial_custom_calendar_configuration_fails_closed(self):
        request = Request({
            "type": "http", "method": "GET", "path": "/v1/news/clearance",
            "headers": [], "query_string": b"", "scheme": "https",
            "server": ("example.com", 443), "client": ("127.0.0.1", 1),
            "http_version": "1.1",
            "env": {"ECONOMIC_CALENDAR_URL": "https://calendar.example/feed"},
        })
        with self.assertRaises(HTTPException) as raised:
            _calendar_gate(request)
        self.assertEqual(raised.exception.status_code, 503)

    def test_journal_health_uses_request_scope_binding(self):
        class Journal:
            async def health(self):
                return {"ready": True, "storage": "SQLITE"}

        class Namespace:
            def idFromName(self, name):
                self.name = name
                return "journal-id"

            def get(self, object_id):
                self.object_id = object_id
                return Journal()

        namespace = Namespace()
        request = Request({
            "type": "http", "method": "GET", "path": "/health",
            "headers": [], "query_string": b"", "scheme": "https",
            "server": ("example.com", 443), "client": ("127.0.0.1", 1),
            "http_version": "1.1",
            "env": SimpleNamespace(ISAAC_EXECUTION_JOURNAL=namespace),
        })
        self.assertTrue(asyncio.run(_journal_ready(request)))
        self.assertEqual(namespace.name, "isaac-eurusd-demo-primary")
        self.assertEqual(namespace.object_id, "journal-id")

    def test_journal_health_fails_closed_without_binding(self):
        request = Request({
            "type": "http", "method": "GET", "path": "/health",
            "headers": [], "query_string": b"", "scheme": "https",
            "server": ("example.com", 443), "client": ("127.0.0.1", 1),
            "http_version": "1.1",
        })
        self.assertFalse(asyncio.run(_journal_ready(request)))

    def test_interactive_api_documentation_is_disabled(self):
        paths = {route.path for route in app.routes}
        self.assertNotIn("/docs", paths)
        self.assertNotIn("/redoc", paths)
        self.assertNotIn("/openapi.json", paths)


if __name__ == "__main__":
    unittest.main()
