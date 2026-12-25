"""ISAAC-AI assistant-only service.

Trading, broker, market-data, strategy, risk, and execution routes have been
removed. This service only authenticates assistant requests and proxies them
to Groq; provider credentials remain server-side.
"""
from __future__ import annotations

import hmac
import os
from typing import Any

from fastapi import Body, FastAPI, Header, HTTPException, Request

app = FastAPI(
    title="ISAAC-AI Assistant Service",
    version="1.0.0",
    docs_url=None,
    redoc_url=None,
    openapi_url=None,
)


def _binding_value(bindings: Any, name: str):
    if bindings is None:
        return None
    try:
        value = getattr(bindings, name, None)
    except Exception:
        value = None
    if value is None and isinstance(bindings, dict):
        value = bindings.get(name)
    return value


def _environment(request: Request) -> dict[str, str]:
    values: dict[str, str] = {}
    scope_env = request.scope.get("env")
    try:
        from workers import env as worker_env
    except (ImportError, AttributeError):
        worker_env = None
    for name in ("ISAAC_DIAGNOSTIC_TOKEN", "GROQ_KEY"):
        value = _binding_value(scope_env, name)
        if value in (None, ""):
            value = _binding_value(worker_env, name)
        if value in (None, ""):
            value = os.environ.get(name)
        if value is not None:
            values[name] = str(value)
    return values


@app.get("/health")
async def health():
    return {
        "service": "ISAAC-AI",
        "component": "assistant",
        "status": "available",
        "trading_system": "removed",
    }


@app.post("/v1/assistant/chat")
async def assistant_chat(
    request: Request,
    payload: dict = Body(...),
    authorization: str | None = Header(default=None),
):
    env = _environment(request)
    expected = env.get("ISAAC_DIAGNOSTIC_TOKEN", "")
    supplied = authorization[7:].strip() if isinstance(authorization, str) and authorization.startswith("Bearer ") else ""
    if len(expected) < 32 or not supplied or not hmac.compare_digest(supplied, expected):
        raise HTTPException(status_code=401, detail="Assistant authentication required.")

    api_key = env.get("GROQ_KEY", "")
    if len(api_key.strip()) < 20:
        raise HTTPException(status_code=503, detail="Assistant provider is not configured.")

    messages = payload.get("messages")
    max_tokens = payload.get("max_tokens", 2048)
    if (not isinstance(messages, list) or not 1 <= len(messages) <= 80
            or isinstance(max_tokens, bool) or not isinstance(max_tokens, int)
            or not 1 <= max_tokens <= 4096):
        raise HTTPException(status_code=400, detail="Assistant request is outside the accepted limits.")

    allowed_roles = {"system", "user", "assistant", "tool"}
    normalized_messages = []
    total_chars = 0
    for item in messages:
        if not isinstance(item, dict) or item.get("role") not in allowed_roles:
            raise HTTPException(status_code=400, detail="Assistant message role is invalid.")
        role = item["role"]
        content = item.get("content")
        tool_calls = item.get("tool_calls")
        if content is None and role == "assistant" and isinstance(tool_calls, list):
            content = ""
        if not isinstance(content, str) or len(content) > 24000:
            raise HTTPException(status_code=400, detail="Assistant message content is invalid or too long.")
        total_chars += len(content)
        normalized = {"role": role, "content": content}
        if role == "tool":
            call_id = item.get("tool_call_id")
            if not isinstance(call_id, str) or not call_id or len(call_id) > 128:
                raise HTTPException(status_code=400, detail="Assistant tool response identity is invalid.")
            normalized["tool_call_id"] = call_id
        if role == "assistant" and isinstance(tool_calls, list):
            if len(tool_calls) > 4:
                raise HTTPException(status_code=400, detail="Assistant tool history exceeds the accepted limit.")
            safe_calls = []
            for call in tool_calls:
                function = call.get("function") if isinstance(call, dict) else None
                if not isinstance(function, dict):
                    raise HTTPException(status_code=400, detail="Assistant tool history is malformed.")
                name = function.get("name")
                arguments = function.get("arguments", "")
                if (not isinstance(name, str) or not name or len(name) > 80
                        or not isinstance(arguments, str) or len(arguments) > 6000):
                    raise HTTPException(status_code=400, detail="Assistant tool history is malformed.")
                safe_calls.append({
                    "id": str(call.get("id", ""))[:128],
                    "type": "function",
                    "function": {"name": name, "arguments": arguments},
                })
            normalized["tool_calls"] = safe_calls
        if isinstance(item.get("name"), str) and len(item["name"]) <= 80:
            normalized["name"] = item["name"]
        total_chars += len(str(normalized.get("tool_calls", "")))
        if total_chars > 80000:
            raise HTTPException(status_code=400, detail="Assistant conversation exceeds the safe request limit.")
        normalized_messages.append(normalized)

    try:
        import httpx
        async with httpx.AsyncClient(timeout=httpx.Timeout(60.0, connect=10.0)) as client:
            response = await client.post(
                "https://api.groq.com/openai/v1/chat/completions",
                headers={"Authorization": "Bearer " + api_key.strip(),
                         "Content-Type": "application/json"},
                json={"model": "openai/gpt-oss-20b", "messages": normalized_messages,
                      "tool_choice": "none", "temperature": 0.2, "max_tokens": max_tokens},
            )
        if response.status_code >= 400:
            raise HTTPException(status_code=502, detail="Assistant provider request failed.")
        result = response.json()
        choices = result.get("choices") if isinstance(result, dict) else None
        message = choices[0].get("message") if isinstance(choices, list) and choices else None
        content = message.get("content") if isinstance(message, dict) else None
        if not isinstance(content, str) or not content.strip():
            calls = message.get("tool_calls") if isinstance(message, dict) else None
            function = calls[0].get("function") if isinstance(calls, list) and calls and isinstance(calls[0], dict) else None
            arguments = function.get("arguments") if isinstance(function, dict) else None
            content = arguments if isinstance(arguments, str) else ""
        if not content.strip():
            raise HTTPException(status_code=502, detail="Assistant returned no usable content.")
        return {"content": content.strip(), "source": "ISAAC_TRUSTED_GROQ_PROXY"}
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(status_code=503, detail="Assistant service is temporarily unavailable.") from None
