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
    from backend.app import _demo_execution_authorized, _execution_journal, _is_read_only_diagnostics_worker, _journal_ready, _request_environment, _require_config
    _require_config(request, authorization)
    journal = _execution_journal(request)
    if journal is None or not await _journal_ready(request):
        raise HTTPException(status_code=503, detail="Persistent automation control storage is unavailable.")
    try:
        state = await journal.read_automation_state()
        heartbeat = await journal.read_automation_heartbeat()
        monitor_health = await journal.ensure_monitor_scheduler()
    except Exception:
        raise HTTPException(status_code=503, detail="Persistent automation state could not be read safely.") from None
    env = _request_environment(request) or {}
    return {
        **state,
        "heartbeat": heartbeat if isinstance(heartbeat, dict) else None,
        "monitor_health": monitor_health,
        "demo_execution_authorized": _demo_execution_authorized(env),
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
    from backend.app import _demo_execution_authorized, _execution_journal, _is_read_only_diagnostics_worker, _journal_ready, _request_environment, _require_config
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
    if _is_read_only_diagnostics_worker(env):
        raise HTTPException(
            status_code=403,
            detail="Control changes are disabled on the read-only diagnostics Worker.",
        )
    authorized = _demo_execution_authorized(env)
    if payload["action"] == "start" and not authorized:
        raise HTTPException(
            status_code=403,
            detail="DEMO automation is not authorized in Worker settings; no order was sent.",
        )
    monitor_health = None
    if payload["action"] == "start":
        try:
            monitor_health = await journal.ensure_monitor_scheduler()
        except Exception:
            raise HTTPException(status_code=503, detail="Position monitor scheduler could not be verified; no new entries enabled.") from None
        if monitor_health.get("scheduler_ready") is not True:
            raise HTTPException(status_code=503, detail="Position monitor scheduler is not ready; no new entries enabled.")
    try:
        state = await journal.write_automation_state(
            payload["action"], execution_authorized=authorized,
        )
    except Exception:
        raise HTTPException(status_code=503, detail="Automation controller state or alarm could not be persisted safely.") from None
    if monitor_health is None:
        try:
            monitor_health = await journal.ensure_monitor_scheduler()
        except Exception:
            monitor_health = {"scheduler_ready": False, "active_positions": 0, "issues": ["MONITOR_HEALTH_UNAVAILABLE"]}
    return {
        **state,
        "monitor_health": monitor_health,
        "demo_execution_authorized": authorized,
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


_AI_STATE_KEY = "isaac_ai_trading_control_v1"


async def read_ai_state(journal):
    """Read the independent AI-trader state; malformed or absent state fails STOPPED."""
    storage = _storage(journal)
    value = await storage.get(_AI_STATE_KEY)
    if value is None:
        return {
            "state": "STOPPED", "revision": 0, "updated_at_ms": None,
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
            "state": "STOPPED", "revision": 0, "updated_at_ms": None,
            "execution_enabled": False, "order_submission_enabled": False,
            "state_recovered_fail_closed": True,
        }
    return dict(value)


async def write_ai_state(journal, action: str, *, execution_authorized=False):
    """Persist AI trading independently of the rule-based automation controller."""
    if action not in {"start", "pause", "stop"}:
        raise ValueError("Action must be 'start', 'pause', or 'stop'.")
    if action == "start" and execution_authorized is not True:
        raise ValueError("DEMO execution authorization is not enabled in the Worker environment.")
    storage = _storage(journal)
    current = await read_ai_state(journal)
    now = time.time_ns() // 1_000_000
    if action == "start":
        set_alarm = getattr(storage, "setAlarm", None)
        if not callable(set_alarm):
            raise RuntimeError("Persistent Durable Object alarm scheduling is unavailable.")
        set_alarm(now + 1000)
    state = {"start": "RUNNING", "pause": "PAUSED", "stop": "STOPPED"}[action]
    value = {
        "state": state,
        "revision": current["revision"] + 1,
        "updated_at_ms": now,
        "execution_enabled": action == "start",
        "order_submission_enabled": action == "start",
    }
    await storage.put(_AI_STATE_KEY, value)
    return dict(value)


@router.get("/v1/ai/control", include_in_schema=False)
async def get_ai_trading_control(
    request: Request,
    authorization: str | None = Header(default=None),
):
    from backend.app import _demo_execution_authorized, _execution_journal, _is_read_only_diagnostics_worker, _journal_ready, _request_environment, _require_config
    _require_config(request, authorization)
    journal = _execution_journal(request)
    if journal is None or not await _journal_ready(request):
        raise HTTPException(status_code=503, detail="Persistent AI trading control storage is unavailable.")
    try:
        state = await journal.read_ai_state()
        heartbeat = await journal.read_ai_heartbeat()
        monitor_health = await journal.ensure_monitor_scheduler()
    except Exception:
        raise HTTPException(status_code=503, detail="AI trading state could not be read safely.") from None
    env = _request_environment(request) or {}
    return {
        **state, "heartbeat": heartbeat if isinstance(heartbeat, dict) else None,
        "monitor_health": monitor_health,
        "demo_execution_authorized": _demo_execution_authorized(env),
        "account_mode": "DEMO_ONLY",
        "source": "ISAAC_PERSISTENT_DEMO_AI_CONTROLLER",
        "note": (
            "Independent DEMO AI analysis and trading is scheduled."
            if state["state"] == "RUNNING" else "AI trading is not opening new positions."
        ),
    }


@router.post("/v1/ai/control", include_in_schema=False)
async def set_ai_trading_control(
    request: Request,
    authorization: str | None = Header(default=None),
):
    from backend.app import _demo_execution_authorized, _execution_journal, _is_read_only_diagnostics_worker, _journal_ready, _request_environment, _require_config
    _require_config(request, authorization)
    journal = _execution_journal(request)
    if journal is None or not await _journal_ready(request):
        raise HTTPException(status_code=503, detail="Persistent AI trading control storage is unavailable.")
    try:
        payload = await request.json()
    except Exception:
        raise HTTPException(status_code=400, detail="A valid AI control request is required.") from None
    if not isinstance(payload, dict) or payload.get("action") not in {"start", "pause", "stop"}:
        raise HTTPException(status_code=400, detail="AI action must be start, pause or stop.")
    env = _request_environment(request) or {}
    if _is_read_only_diagnostics_worker(env):
        raise HTTPException(
            status_code=403,
            detail="Control changes are disabled on the read-only diagnostics Worker.",
        )
    authorized = _demo_execution_authorized(env)
    if payload["action"] == "start" and not authorized:
        raise HTTPException(
            status_code=403,
            detail="DEMO AI execution is not authorized in Worker settings; no order was sent.",
        )
    if payload["action"] == "start" and len(env.get("GROQ_KEY", "")) < 20:
        raise HTTPException(
            status_code=503,
            detail="Server-side AI provider is not configured; no AI order was sent.",
        )
    monitor_health = None
    if payload["action"] == "start":
        try:
            monitor_health = await journal.ensure_monitor_scheduler()
        except Exception:
            raise HTTPException(status_code=503, detail="Position monitor scheduler could not be verified; AI entries remain disabled.") from None
        if monitor_health.get("scheduler_ready") is not True:
            raise HTTPException(status_code=503, detail="Position monitor scheduler is not ready; AI entries remain disabled.")
    try:
        state = await journal.write_ai_state(
            payload["action"], execution_authorized=authorized,
        )
    except Exception:
        raise HTTPException(status_code=503, detail="AI trading state or alarm could not be persisted safely.") from None
    if monitor_health is None:
        try:
            monitor_health = await journal.ensure_monitor_scheduler()
        except Exception:
            monitor_health = {"scheduler_ready": False, "active_positions": 0, "issues": ["MONITOR_HEALTH_UNAVAILABLE"]}
    return {
        **state, "monitor_health": monitor_health, "demo_execution_authorized": authorized,
        "account_mode": "DEMO_ONLY",
        "source": "ISAAC_PERSISTENT_DEMO_AI_CONTROLLER",
        "note": (
            "Independent AI DEMO trading is scheduled; every order still requires fresh broker and risk preflight."
            if payload["action"] == "start"
            else "AI new entries stopped; existing positions remain protected and monitored."
        ),
    }
