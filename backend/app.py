"""Minimal authenticated status API for the ISAAC trusted backend.

This service deliberately exposes no order-placement endpoint. Automated
execution remains disabled until verified market data, news, slippage, broker
reconciliation and the complete independent preflight coordinator are wired.
Terminate TLS at a trusted HTTPS reverse proxy; never expose this service
directly to the public internet.
"""
from __future__ import annotations

import hmac
import os
from fastapi import FastAPI, Header, HTTPException
from fastapi.responses import JSONResponse

from backend.config import BackendConfig


app = FastAPI(
    title="ISAAC-AI Trusted Backend",
    version="0.1.0",
    docs_url=None,
    redoc_url=None,
    openapi_url=None,
)


def _load_config():
    try:
        return BackendConfig.from_environment()
    except (ValueError, TypeError):
        return None


def _authorized(authorization: str | None, config: BackendConfig) -> bool:
    if not isinstance(authorization, str) or not authorization.startswith("Bearer "):
        return False
    supplied = authorization[7:].strip()
    return bool(supplied) and hmac.compare_digest(supplied, config.api_token)


@app.get("/health", include_in_schema=False)
def health():
    config = _load_config()
    # Do not disclose which secrets or account fields are absent.
    return JSONResponse(
        status_code=200 if config is not None else 503,
        content={"service": "ISAAC-AI", "status": "configured" if config else "not_configured"},
    )


@app.get("/v1/status", include_in_schema=False)
def status(authorization: str | None = Header(default=None)):
    config = _load_config()
    if config is None:
        raise HTTPException(status_code=503, detail="Backend configuration is incomplete.")
    if not _authorized(authorization, config):
        raise HTTPException(status_code=401, detail="Authentication required.")
    return {
        "service": "ISAAC-AI",
        "backend_configured": True,
        "demo_account_binding_configured": config.demo_account_verified,
        "broker_connected": False,
        "market_data_ready": False,
        "news_clearance_ready": False,
        "execution_preflight_ready": False,
        "automated_trading_enabled": False,
        "account_mode": "DEMO_ONLY",
        "reason": "Live broker and safety-gate integration has not been verified.",
    }
