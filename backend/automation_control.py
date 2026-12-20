"""Authenticated persistent controls for the DEMO-only Durable Object controller."""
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
    """Read controller state; legacy start intents and malformed state fail PAUSED."""
    storage = _storage(journal)
    value = await storage.get(_STATE_KEY)
    if value is None:
        return {
            "state": "PAUSED", "revision": 0, "updated_at_ms": None,
            "execution_enabled": False, "order_submission_enabled": False,
        }
    valid = (
        isinstance(value, dict)
        and value.get("state") in {"STOPPED", "PAUSED", "RUNNING"}
        and isinstance(value.get("revision"), int)
        and not isinstance(value.get("revision"), bool)
        and value["revision"] >= 1
        and isinstance(value.get("updated_at_ms"), int)
        and not isinstance(value.get("updated_at_ms"), bool)
        and value.get("execution_enabled") is (value.get("state") == "RUNNING")
        and value.get("order_submission_enabled") is (value.get("state") == "RUNNING")
    )
    if not valid:
        return {
            "state": "PAUSED", "revision": 0, "updated_at_ms": None,
            "execution_enabled": False, "order_submission_enabled": False,
            "state_recovered_fail_closed": True,
        }
    return dict(value)


async def write_automation_state(journal, action: str, *, execution_authorized=False):
    """Persist a master start/pause/stop and schedule the durable alarm on START."""
    if action not in {"start", "pause", "stop"}:
        raise ValueError("Action must be 'start', 'pause', or 'stop'.")
    if action == "start" and execution_authorized is not True:
        raise ValueError("DEMO execution authorization is not enabled in the Worker environment.")
    storage = _storage(journal)
    current = await read_automation_state(journal)
    next_state = {"start": "RUNNING", "pause": "PAUSED", "stop": "STOPPED"}[action]
    now = time.time_ns() // 1_000_000
    if action == "start":
        set_alarm = getattr(storage, "setAlarm", None)
        if not callable(set_alarm):
            raise RuntimeError("Persistent Durable Object alarm scheduling is unavailable.")
        # Schedule first; only publish RUNNING after the durable wake-up exists.
        set_alarm(now + 1000)
    value = {
        "state": next_state,
        "revision": current["revision"] + 1,
        "updated_at_ms": now,
        "execution_enabled": action == "start",
        "order_submission_enabled": action == "start",
    }
    await storage.put(_STATE_KEY, value)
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
        state = await journal.read_automation_state()
        heartbeat = await journal.read_automation_heartbeat()
    except Exception:
        raise HTTPException(status_code=503, detail="Persistent automation state could not be read safely.") from None
    return {
        **state,
        "heartbeat": heartbeat if isinstance(heartbeat, dict) else None,
        "account_mode": "DEMO_ONLY",
        "source": "ISAAC_PERSISTENT_DEMO_CONTROLLER",
        "note": (
            "The durable DEMO controller is scheduled; every entry still requires fresh signed broker and risk preflight."
            if state["state"] == "RUNNING"
            else "Controller is not opening new positions."
        ),
    }


@router.post("/v1/automation/control", include_in_schema=False)
async def set_automation_control(
    request: Request,
    authorization: str | None = Header(default=None),
):
    from backend.app import _execution_journal, _journal_ready, _request_environment, _require_config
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
    env = _request_environment(request) or {}
    authorized = env.get("ISAAC_DEMO_EXECUTION_ENABLED") == "true"
    if payload["action"] == "start" and not authorized:
        raise HTTPException(
            status_code=403,
            detail="DEMO automation is not authorized in Worker settings; no order was sent.",
        )
    try:
        state = await journal.write_automation_state(
            payload["action"], execution_authorized=authorized,
        )
    except Exception:
        raise HTTPException(status_code=503, detail="Automation controller state or alarm could not be persisted safely.") from None
    return {
        **state,
        "account_mode": "DEMO_ONLY",
        "source": "ISAAC_PERSISTENT_DEMO_CONTROLLER",
        "note": (
            "Persistent DEMO scan controller scheduled; orders remain subject to fresh broker, strategy and risk gates."
            if payload["action"] == "start"
            else ("New entries stopped; existing position protection and reconciliation continue."
                  if payload["action"] == "stop"
                  else "New entries paused; existing position protection and reconciliation continue.")
        ),
    }
