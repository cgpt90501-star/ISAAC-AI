"""Authenticated, persistent operator intent controls for ISAAC automation.

A start request is deliberately NOT an execution authorization. It records
START_REQUESTED only; DEMO order execution remains controlled by the separate
deployment safety flag and coordinator gates.
"""
from __future__ import annotations

import time

from fastapi import APIRouter, Header, HTTPException, Request

router = APIRouter()
_STATE_KEY = "isaac_automation_control_v1"


def _storage(journal):
    ctx = getattr(journal, "ctx", None)
    storage = getattr(ctx, "storage", None)
    if storage is None or not callable(getattr(storage, "get", None)) or not callable(getattr(storage, "put", None)):
        raise RuntimeError("Persistent automation state storage is unavailable.")
    return storage


async def read_automation_state(journal):
    """Read persistent control state; missing or malformed data fails PAUSED."""
    storage = _storage(journal)
    value = await storage.get(_STATE_KEY)
    if value is None:
        return {
            "state": "PAUSED",
            "revision": 0,
            "updated_at_ms": None,
            "execution_enabled": False,
            "order_submission_enabled": False,
        }
    if (not isinstance(value, dict)
            or value.get("state") not in {"STOPPED", "PAUSED", "START_REQUESTED"}
            or not isinstance(value.get("revision"), int)
            or isinstance(value.get("revision"), bool)
            or value["revision"] < 1
            or not isinstance(value.get("updated_at_ms"), int)
            or isinstance(value.get("updated_at_ms"), bool)
            or value.get("execution_enabled") is not False
            or value.get("order_submission_enabled") is not False):
        return {
            "state": "PAUSED",
            "revision": 0,
            "updated_at_ms": None,
            "execution_enabled": False,
            "order_submission_enabled": False,
            "state_recovered_fail_closed": True,
        }
    return dict(value)


async def write_automation_state(journal, action: str):
    """Persist start intent or pause without changing the execution lock."""
    if action not in {"start", "pause", "stop"}:
        raise ValueError("Action must be 'start', 'pause', or 'stop'.")
    current = await read_automation_state(journal)
    next_state = {"start": "START_REQUESTED", "pause": "PAUSED", "stop": "STOPPED"}[action]
    value = {
        "state": next_state,
        "revision": current["revision"] + 1,
        "updated_at_ms": time.time_ns() // 1_000_000,
        "execution_enabled": False,
        "order_submission_enabled": False,
    }
    await _storage(journal).put(_STATE_KEY, value)
    return dict(value)


@router.get("/v1/automation/control", include_in_schema=False)
async def get_automation_control(
    request: Request,
    authorization: str | None = Header(default=None),
):
    from backend.app import _execution_journal, _journal_ready, _require_config
    _require_config(request, authorization)
    journal = _execution_journal(request)
    if journal is None or not await _journal_ready(request):
        raise HTTPException(status_code=503, detail="Persistent automation control storage is unavailable.")
    try:
        state = await read_automation_state(journal)
    except Exception:
        raise HTTPException(status_code=503, detail="Persistent automation state could not be read safely.") from None
    return {
        **state,
        "account_mode": "DEMO_ONLY",
        "source": "ISAAC_PERSISTENT_AUTOMATION_CONTROL",
        "note": "START_REQUESTED records operator intent only; it does not enable or submit orders.",
    }


@router.post("/v1/automation/control", include_in_schema=False)
async def set_automation_control(
    request: Request,
    authorization: str | None = Header(default=None),
):
    from backend.app import _execution_journal, _journal_ready, _require_config
    _require_config(request, authorization)
    journal = _execution_journal(request)
    if journal is None or not await _journal_ready(request):
        raise HTTPException(status_code=503, detail="Persistent automation control storage is unavailable.")
    try:
        payload = await request.json()
    except Exception:
        raise HTTPException(status_code=400, detail="A valid JSON control request is required.") from None
    if not isinstance(payload, dict) or payload.get("action") not in {"start", "pause", "stop"}:
        raise HTTPException(status_code=400, detail="Action must be 'start', 'pause', or 'stop'.")
    try:
        state = await write_automation_state(journal, payload["action"])
    except Exception:
        raise HTTPException(status_code=503, detail="Automation control state could not be persisted safely.") from None
    return {
        **state,
        "account_mode": "DEMO_ONLY",
        "source": "ISAAC_PERSISTENT_AUTOMATION_CONTROL",
        "note": (
            "Start intent saved only. No background controller or broker order execution is enabled."
            if payload["action"] == "start"
            else ("Automation stopped. No background controller is active; existing positions still require broker-side protection and reconciliation."
                  if payload["action"] == "stop"
                  else "Automation paused. Existing position protection and reconciliation remain separate.")
        ),
    }
