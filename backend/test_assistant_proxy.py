"""The app assistant uses a server-side Groq proxy; Android never receives provider credentials."""
import unittest
from types import SimpleNamespace
from unittest.mock import patch
import httpx
import backend.app as backend_module

TOKEN="c"*48
CAPTURE={}

class _ProviderResponse:
    status_code=200
    def json(self):
        return {"choices":[{"message":{"content":"Hello from the trusted assistant."}}]}

class _ProviderClient:
    def __init__(self,*args,**kwargs): CAPTURE["client_options"]=kwargs
    async def __aenter__(self): return self
    async def __aexit__(self,*args): return False
    async def post(self,url,*,headers,json):
        CAPTURE["url"]=url
        CAPTURE["headers"]=headers
        CAPTURE["payload"]=json
        return _ProviderResponse()

class AssistantProxyTests(unittest.IsolatedAsyncioTestCase):
    async def _request(self, *, enabled=True, key="server-side-groq-provider-secret", messages=None):
        transport=httpx.ASGITransport(app=backend_module.app)
        async with httpx.AsyncClient(transport=transport,base_url="https://isaac.test") as client:
            with (
                patch.object(backend_module,"_require_config",return_value=SimpleNamespace()),
                patch.object(backend_module,"_request_environment",return_value={
                    "ISAAC_DEMO_EXECUTION_ENABLED":"true" if enabled else "false",
                    "ISAAC_WORKER_NAME":"isaac-ai-trusted-backend" if enabled else "isaac-exness-diagnostics",
                    "ISAAC_WORKER_MODE":"TRUSTED_DEMO_EXECUTION" if enabled else "READ_ONLY_DEMO_DIAGNOSTICS",
                    "GROQ_KEY":key,
                }),
                patch("httpx.AsyncClient",_ProviderClient),
            ):
                response=await client.post("/v1/assistant/chat",
                    headers={"Authorization":f"Bearer {TOKEN}"},
                    json={"messages":messages or [
                        {"role":"system","content":"You are ISAAC."},
                        {"role":"user","content":"Hello."},
                    ],"max_tokens":512})
        return response

    async def test_assistant_request_uses_server_secret_and_returns_only_content(self):
        CAPTURE.clear()
        response=await self._request()
        self.assertEqual(response.status_code,200)
        body=response.json()
        self.assertEqual(body["source"],"ISAAC_TRUSTED_GROQ_PROXY")
        self.assertEqual(body["content"],"Hello from the trusted assistant.")
        self.assertEqual(CAPTURE["headers"]["Authorization"],"Bearer server-side-groq-provider-secret")
        self.assertEqual(CAPTURE["payload"]["tool_choice"],"none")
        self.assertEqual(CAPTURE["payload"]["model"],"openai/gpt-oss-20b")
        self.assertNotIn("GROQ_KEY",body)

    async def test_read_only_diagnostics_worker_cannot_proxy_assistant_requests(self):
        response=await self._request(enabled=False)
        self.assertEqual(response.status_code,404)

    async def test_missing_provider_secret_fails_closed(self):
        response=await self._request(key="")
        self.assertEqual(response.status_code,503)

    async def test_invalid_message_roles_are_rejected_before_provider_call(self):
        CAPTURE.clear()
        response=await self._request(messages=[{"role":"system_override","content":"bad"}])
        self.assertEqual(response.status_code,400)
        self.assertNotIn("url",CAPTURE)

if __name__=="__main__":
    unittest.main()
