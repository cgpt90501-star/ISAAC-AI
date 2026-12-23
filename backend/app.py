"""Authenticated Exness diagnostics and explicitly gated DEMO execution API.

The DEMO open route is disabled unless the operator explicitly sets
ISAAC_DEMO_EXECUTION_ENABLED=true in the Cloudflare Worker environment.
Every request still passes fresh signed broker preflight and the durable
execution coordinator. Cloudflare bindings are read from the ASGI request
scope; local development continues to use process environment variables.
"""
from __future__ import annotations

import hmac
import os
import re
import time
from datetime import datetime, timedelta, timezone

from fastapi import Body, FastAPI, Header, HTTPException, Query, Request
from fastapi.responses import JSONResponse

from backend.config import BackendConfig
from backend.calendar_client import (
    CalendarProviderError, PublicEconomicCalendar, PUBLIC_CALENDAR_SOURCE,
    TrustedEconomicCalendar,
)
from exness_api.async_market_data import AsyncExnessMarketData
from exness_api.async_read_only_client import AsyncExnessReadOnlyClient
from exness_api.market_data import MarketDataValidationError
from exness_api.read_only_client import ExnessApiError
from strategy.strategy_engine import build_trade_plan, derive_strategy_context, evaluate_eurusd


app = FastAPI(
    title="ISAAC-AI Trusted Backend",
    version="0.2.0",
    docs_url=None,
    redoc_url=None,
    openapi_url=None,
)

_SECRET_NAMES = (
    "EXN_API_KEY",
    "EXN_PRIVATE_KEY",
    "EXN_ACCOUNT_ID",
    "EXN_DEMO_ACCOUNT_ID",
    "EXN_DISCOVERY_BASE_URL",
)
_AUTH_TOKEN_NAMES = ("ISAAC_DIAGNOSTIC_TOKEN", "ISAAC_BACKEND_BEARER_TOKEN")

_CALENDAR_NAMES = ("ECONOMIC_CALENDAR_URL", "ECONOMIC_CALENDAR_TOKEN", "ECONOMIC_CALENDAR_SOURCE")
_RUNTIME_NAMES = ("ISAAC_DEMO_EXECUTION_ENABLED", "ISAAC_WORKER_NAME", "ISAAC_WORKER_MODE")
_AI_NAMES = ("GROQ_KEY",)


def _binding_value(bindings, name):
    """Read a named binding from a Cloudflare env object without exposing it."""
    if bindings is None:
        return None
    try:
        value = getattr(bindings, name, None)
    except Exception:
        value = None
    if value is None and isinstance(bindings, dict):
        value = bindings.get(name)
    return value


def _request_environment(request: Request) -> dict[str, str] | None:
    """Read only approved secrets from Cloudflare's official Worker env object.

    ASGI adapters may expose a request-scope env; Python Workers also provide
    the canonical global env object. Merge both so bindings remain available
    across adapter/runtime versions, with request-scope values taking priority.
    """
    scope_bindings = request.scope.get("env")
    values = {}

    # Cloudflare's documented Python Workers binding access path.
    try:
        from workers import env as worker_env
    except (ImportError, AttributeError):
        worker_env = None

    for name in _SECRET_NAMES + _AUTH_TOKEN_NAMES + _CALENDAR_NAMES + _RUNTIME_NAMES + _AI_NAMES:
        value = _binding_value(scope_bindings, name)
        if value is None or value == "":
            value = _binding_value(worker_env, name)
        if value is not None:
            values[name] = str(value)

    if scope_bindings is None and worker_env is None:
        return None
    return values


def _is_read_only_diagnostics_worker(env) -> bool:
    if env is None:
        return True
    if isinstance(env, dict):
        get_value = env.get
    else:
        get_value = lambda name, default="": getattr(env, name, default)
    worker_name = str(get_value("ISAAC_WORKER_NAME", "")).strip().lower()
    worker_mode = str(get_value("ISAAC_WORKER_MODE", "")).strip().upper()
    return worker_name != "isaac-ai-trusted-backend" or worker_mode != "TRUSTED_DEMO_EXECUTION"


def _demo_execution_authorized(env) -> bool:
    """Keep the diagnostics Worker permanently read-only, even if a flag is added."""
    return (
        isinstance(env, dict)
        and env.get("ISAAC_DEMO_EXECUTION_ENABLED") == "true"
        and not _is_read_only_diagnostics_worker(env)
    )


_DIAGNOSTICS_READ_ONLY_PATHS = frozenset({
    "/health",
    "/diagnose",
    "/v1/status",
    "/v1/account/verification",
    "/v1/market-data/candles",
    "/v1/automation/diagnostics",
})


def _diagnostics_worker_route_allowed(method: str, path: str) -> bool:
    return method == "GET" and path in _DIAGNOSTICS_READ_ONLY_PATHS


@app.middleware("http")
async def diagnostics_worker_read_only_boundary(request: Request, call_next):
    env = _request_environment(request)
    if _is_read_only_diagnostics_worker(env):
        if not _diagnostics_worker_route_allowed(request.method, request.url.path):
            return JSONResponse(
                status_code=404,
                content={"detail": "Route is not exposed by the read-only diagnostics Worker."},
            )
    return await call_next(request)


def _load_config(request: Request | None = None):
    try:
        env = _request_environment(request) if request is not None else None
        return BackendConfig.from_environment(env) if env is not None else BackendConfig.from_environment()
    except (ValueError, TypeError):
        return None


def _configuration_issue(request: Request) -> str:
    """Return a safe diagnostic category without exposing secret values."""
    env = _request_environment(request)
    if env is None:
        return "cloudflare_environment_unavailable"
    missing = [name for name in _SECRET_NAMES if not env.get(name)]
    if not any(env.get(name) for name in _AUTH_TOKEN_NAMES):
        missing.append("ISAAC_DIAGNOSTIC_TOKEN_or_ISAAC_BACKEND_BEARER_TOKEN")
    if missing:
        return "missing_required_bindings:" + ",".join(missing)
    try:
        BackendConfig.from_environment(env)
        return "none"
    except TypeError:
        return "binding_value_format_invalid"
    except ValueError as error:
        message = str(error)
        if "bearer token is missing or too short" in message:
            return "backend_bearer_token_too_short"
        if "bearer token format is invalid" in message:
            return "backend_bearer_token_format_invalid"
        if "private key" in message.lower() or "ed25519" in message.lower():
            return "exness_private_key_invalid"
        if "account ID format" in message:
            return "exness_account_id_invalid"
        if "HTTPS base URL" in message or "HTTPS Gateway" in message or "Gateway host" in message:
            return "exness_discovery_url_invalid"
        if "DEMO account binding" in message:
            return "demo_account_id_missing_or_mismatched"
        return "configuration_value_invalid"


def _authorized(authorization: str | None, config: BackendConfig) -> bool:
    if not isinstance(authorization, str) or not authorization.startswith("Bearer "):
        return False
    supplied = authorization[7:].strip()
    return bool(supplied) and hmac.compare_digest(supplied, config.api_token)


def _require_config(request: Request, authorization: str | None) -> BackendConfig:
    config = _load_config(request)
    if config is None:
        raise HTTPException(status_code=503, detail="Backend configuration is incomplete.")
    if not _authorized(authorization, config):
        raise HTTPException(status_code=401, detail="Authentication required.")
    return config


def _read_only_client(config: BackendConfig) -> AsyncExnessReadOnlyClient:
    return AsyncExnessReadOnlyClient(config.exness)


def _market_data_client(config: BackendConfig) -> AsyncExnessMarketData:
    return AsyncExnessMarketData(_read_only_client(config))


def _safe_probe_error(exc: Exception, config: BackendConfig) -> dict:
    """Return actionable but credential-free metadata for one failed read-only probe."""
    from exness_api.cloudflare_stream_client import CloudflareStreamError

    result = {
        "error_type": type(exc).__name__,
        "upstream_http_status": getattr(exc, "http_status", None),
        "exness_error_code": getattr(exc, "broker_code", None),
    }
    # Only known application-generated exception classes have messages designed
    # to be safe for display. Never forward arbitrary transport/SDK exception text.
    if isinstance(exc, (ExnessApiError, MarketDataValidationError, CloudflareStreamError, ValueError)):
        message = str(exc)
        private_key = getattr(config.exness, "private_key", None)
        private_material = getattr(private_key, "material", "")
        for secret in (
            getattr(config, "api_token", ""),
            getattr(config.exness, "api_key", ""),
            getattr(config.exness, "account_id", ""),
            private_material,
        ):
            if isinstance(secret, str) and secret:
                message = message.replace(secret, "[redacted]")
        message = message.replace("\\n", " ").replace("\\r", " ")
        result["safe_message"] = message[:180]
    return result


def _calendar_gate(request: Request):
    env = _request_environment(request)
    if not isinstance(env, dict):
        raise HTTPException(status_code=503, detail="Backend environment is unavailable.")
    configured = [bool(env.get(name)) for name in _CALENDAR_NAMES]
    if not any(configured):
        # No paid calendar credentials are required. The built-in public feed
        # has no API key; its own freshness and corroboration checks fail closed.
        return PublicEconomicCalendar()
    if not all(configured):
        raise HTTPException(
            status_code=503,
            detail="Custom economic calendar configuration is incomplete.",
        )
    try:
        return TrustedEconomicCalendar(
            url=env.get("ECONOMIC_CALENDAR_URL"),
            token=env.get("ECONOMIC_CALENDAR_TOKEN"),
            source=env.get("ECONOMIC_CALENDAR_SOURCE"),
        )
    except CalendarProviderError:
        raise HTTPException(
            status_code=503,
            detail="Economic calendar provider configuration is invalid.",
        ) from None


def _execution_journal(request: Request):
    """Return the existing account-scoped Durable Object stub, if configured."""
    env = request.scope.get("env")
    namespace = _binding_value(env, "ISAAC_EXECUTION_JOURNAL")
    if namespace is None:
        try:
            from workers import env as worker_env
        except (ImportError, AttributeError):
            worker_env = None
        namespace = _binding_value(worker_env, "ISAAC_EXECUTION_JOURNAL")
    if namespace is None:
        return None
    try:
        return namespace.get(namespace.idFromName("isaac-eurusd-demo-primary"))
    except Exception:
        return None


async def _journal_ready(request: Request) -> bool:
    """Probe the account journal using either supported Worker env access path."""
    journal = _execution_journal(request)
    if journal is None:
        return False
    try:
        result = await journal.health()
        return isinstance(result, dict) and result.get("ready") is True and result.get("storage") == "SQLITE"
    except Exception:
        return False


@app.get("/health", include_in_schema=False)
async def health(request: Request):
    config = _load_config(request)
    journal_ready = await _journal_ready(request)
    runtime_env = _request_environment(request) or {}
    demo_execution_authorized = (
        config is not None and _demo_execution_authorized(runtime_env)
    )
    worker_name = runtime_env.get("ISAAC_WORKER_NAME", "isaac-exness-diagnostics")
    worker_mode = runtime_env.get("ISAAC_WORKER_MODE", "READ_ONLY_DEMO_DIAGNOSTICS")
    payload = {
        "service": "ISAAC-AI",
        "worker": worker_name,
        "mode": worker_mode,
        "production_worker_modified": worker_mode == "TRUSTED_DEMO_EXECUTION",
        "status": "configured" if config else "not_configured",
        "journal_ready": journal_ready,
        "demo_execution_authorized": demo_execution_authorized,
        "health_schema": "demo-auth-v1",
    }
    if config is None:
        payload["configuration_issue"] = _configuration_issue(request)
    return JSONResponse(
        status_code=200 if config is not None else 503,
        content=payload,
        headers={"Cache-Control": "no-store, no-cache, must-revalidate", "Pragma": "no-cache"},
    )


@app.get("/v1/status", include_in_schema=False)
async def status(
    request: Request,
    authorization: str | None = Header(default=None),
):
    config = _require_config(request, authorization)
    # Reuse the authoritative live probes instead of reporting permanent
    # hard-coded values. Diagnostics are read-only and never start a controller;
    # the operator must use the separate explicit control action.
    diagnostic = await automation_diagnostics(request, authorization)
    env = _request_environment(request) or {}
    custom_calendar_configured = all(env.get(name) for name in _CALENDAR_NAMES)
    calendar_configured = custom_calendar_configured or not any(
        env.get(name) for name in _CALENDAR_NAMES
    )
    calendar_source = (
        env.get("ECONOMIC_CALENDAR_SOURCE")
        if custom_calendar_configured else PUBLIC_CALENDAR_SOURCE
    )
    broker_connected = diagnostic.get("broker_demo_account_verified") is True
    market_data_ready = (
        diagnostic.get("eurusd_instrument_ready") is True
        and diagnostic.get("signed_tick_probe_ready") is True
        and diagnostic.get("strategy_context_ready") is True
    )
    return {
        "service": "ISAAC-AI",
        "backend_configured": True,
        "demo_account_binding_configured": config.demo_account_verified,
        "broker_connected": broker_connected,
        "market_data_ready": market_data_ready,
        "news_clearance_ready": diagnostic.get("news_clearance_ready") is True,
        "economic_calendar_provider_configured": calendar_configured,
        "economic_calendar_source": calendar_source if calendar_configured else None,
        "execution_preflight_ready": diagnostic.get("trusted_execution_runtime_ready") is True,
        "automated_trading_enabled": diagnostic.get("automated_trading_enabled") is True,
        "durable_journal_ready": diagnostic.get("durable_journal_ready") is True,
        "account_mode": "DEMO_ONLY",
        "reason": (
            "Live DEMO broker and market checks passed."
            if broker_connected and market_data_ready
            else "Live DEMO readiness checks are incomplete; see diagnostic blockers."
        ),
        "blockers": diagnostic.get("blockers", []),
    }


@app.get("/v1/automation/diagnostics", include_in_schema=False)
async def automation_diagnostics(
    request: Request,
    authorization: str | None = Header(default=None),
):
    """Run read-only broker and journal probes; this endpoint never places orders."""
    config = _require_config(request, authorization)
    checked_at_ms = time.time_ns() // 1_000_000
    account_verified = False
    demo_identity_verified = False
    account_trading_enabled = False
    account_status = None
    account_trade_mode = None
    account_execution_mode = None
    broker_snapshot_ready = False
    broker_snapshot = None
    instrument_ready = False
    journal_ready = await _journal_ready(request)
    blockers = []
    probe_errors = {}
    candles = {}

    try:
        account = await _read_only_client(config).read_account()
        settings = account.get("settings") if isinstance(account, dict) else None
        demo_identity_verified = (
            isinstance(account, dict)
            and str(account.get("account_id", "")) == config.exness.account_id
            and account.get("is_demo") is True
        )
        if isinstance(settings, dict):
            account_status = settings.get("account_status")
            account_trade_mode = settings.get("trade_mode")
            account_execution_mode = settings.get("execution_mode")
        account_trading_enabled = (
            account_status == "active" and account_trade_mode == "enabled"
        )
        # Identity and permission are separate facts. A confirmed DEMO account
        # is not tradable if Exness reports close_only/trading_disabled.
        account_verified = demo_identity_verified and account_trading_enabled
    except Exception as exc:
        account_verified = False
        probe_errors["demo_account"] = _safe_probe_error(exc, config)
    if not account_verified:
        blockers.append("broker_demo_account_not_verified")

    try:
        snapshot = await _read_only_client(config).read_trading_snapshot()
        from exness_api.stream_validation import validate_trading_state_snapshot
        validate_trading_state_snapshot({
            "event_type": "trading_state_snapshot",
            "payload": snapshot,
        })
        broker_snapshot = snapshot
        broker_snapshot_ready = True
    except Exception as exc:
        broker_snapshot_ready = False
        probe_errors["broker_snapshot"] = _safe_probe_error(exc, config)
    if not broker_snapshot_ready:
        blockers.append("fresh_valid_broker_snapshot_unavailable")

    try:
        market = _market_data_client(config)
        instruments = await market.read_instruments()
        conditions = await market.read_instrument_conditions("EURUSD")
        instrument_ready = (
            isinstance(instruments, list)
            and "EURUSD" in instruments
            and isinstance(conditions, dict)
            and conditions.get("instrument") == "EURUSD"
            and conditions.get("trade_mode") == "enabled"
            and conditions.get("exec_mode") == "instant"
        )
    except Exception as exc:
        instrument_ready = False
        probe_errors["eurusd_instrument"] = _safe_probe_error(exc, config)
    if not instrument_ready:
        blockers.append("eurusd_market_conditions_not_verified")

    # Probe the real signed Exness tick WebSocket in the Cloudflare runtime.
    # This is a bounded read-only connection: it receives one validated tick,
    # then closes. It cannot submit or mutate any trading operation.
    signed_tick_ready = False
    signed_tick_timestamp_ms = None
    signed_quote = None
    tick_stream = None
    try:
        from exness_api.cloudflare_stream_client import CloudflareExnessStream
        tick_stream = CloudflareExnessStream(_read_only_client(config))
        await tick_stream.connect_ticks(("EURUSD",))
        quote = await tick_stream.receive_strategy_quote(
            "EURUSD", timeout_seconds=5,
        )
        signed_quote = quote
        signed_tick_ready = (
            isinstance(quote, dict)
            and quote.get("source") == "EXNESS_SIGNED_TICKS"
            # receive_strategy_quote validates the subscribed instrument before
            # normalization; the normalized quote intentionally omits that field.
            and isinstance(quote.get("timestamp_ms"), int)
            and not isinstance(quote.get("timestamp_ms"), bool)
            and 0 < quote["timestamp_ms"] <= time.time_ns() // 1_000_000
            and (time.time_ns() // 1_000_000) - quote["timestamp_ms"] <= 3_000
        )
        if signed_tick_ready:
            signed_tick_timestamp_ms = quote["timestamp_ms"]
    except Exception as exc:
        signed_tick_ready = False
        probe_errors["signed_market_tick"] = _safe_probe_error(exc, config)
    finally:
        if tick_stream is not None:
            try:
                await tick_stream.close()
            except Exception:
                pass
    if not signed_tick_ready:
        blockers.append("fresh_signed_eurusd_tick_unavailable")

    # Build technical evidence directly from signed Exness candles and the
    # signed live quote. All requested candles must be closed, ordered and
    # fresh; derive_strategy_context rejects forming or stale bars.
    strategy_context = {}
    strategy_context_ready = False
    strategy_signal = {"label": "NO TRADE", "reason": "Verified strategy evidence is unavailable."}
    trade_plan = {"allowed": False, "reason": "Verified strategy evidence is unavailable."}
    if signed_tick_ready and isinstance(signed_quote, dict):
        try:
            stamp = signed_quote["timestamp_ms"]
            market = _market_data_client(config)
            candle_requests = (
                ("M15", 60, 15 * 60_000),
                ("H1", 205, 60 * 60_000),
                ("H4", 205, 4 * 60 * 60_000),
            )
            for timeframe, count, interval_ms in candle_requests:
                start_ms = stamp - (count + 1) * interval_ms
                start_time = datetime.fromtimestamp(
                    start_ms / 1000.0, tz=timezone.utc,
                ).isoformat(timespec="milliseconds").replace("+00:00", "Z")
                candles[timeframe] = await market.read_candles(
                    instrument="EURUSD", timeframe=timeframe,
                    from_time=start_time, count=count, price_type="bid",
                )
            # M5 is display-only context. Its failure must not block the
            # M15/H1/H4 evidence used by the approved strategy.
            try:
                m5_start_ms = stamp - 6 * 5 * 60_000
                m5_start_time = datetime.fromtimestamp(
                    m5_start_ms / 1000.0, tz=timezone.utc,
                ).isoformat(timespec="milliseconds").replace("+00:00", "Z")
                candles["M5"] = await market.read_candles(
                    instrument="EURUSD", timeframe="M5",
                    from_time=m5_start_time, count=5, price_type="bid",
                )
            except Exception as exc:
                probe_errors["m5_candles"] = _safe_probe_error(exc, config)

            strategy_snapshot = {
                "symbol": "EURUSD", "account_mode": "DEMO",
                "source": "EXNESS_SIGNED_READ_ONLY",
                "quote_source": "EXNESS_SIGNED_TICKS",
                "timestamp_ms": stamp,
                "bid": signed_quote.get("bid"), "ask": signed_quote.get("ask"),
                "candles": candles["M15"], "candles_h1": candles["H1"],
                "candles_h4": candles["H4"], "candles_closed": True,
            }
            # A fresh signed quote is suitable for an analysis-only plan.
            # No order is sent; independent broker/risk preflight remains mandatory.
            if not (account_verified and broker_snapshot_ready and instrument_ready):
                raise ValueError("DEMO account, broker snapshot and EURUSD conditions must all be verified.")
            news_clearance = await _calendar_gate(request).clearance(now_ms=stamp)
            strategy_context = derive_strategy_context(
                strategy_snapshot, news_clearance=news_clearance,
                expected_news_source=news_clearance.get("source"),
                execution_price_valid=True,
            )
            strategy_context_ready = bool(strategy_context)
            if strategy_context_ready:
                strategy_snapshot["strategy_context"] = strategy_context
                strategy_signal = evaluate_eurusd(
                    strategy_snapshot, now_ms=time.time_ns() // 1_000_000,
                )
                trade_plan = build_trade_plan(
                    strategy_snapshot, signed_quote,
                    now_ms=time.time_ns() // 1_000_000,
                )
                if trade_plan.get("allowed") is not True:
                    strategy_signal = {
                        "label": "NO TRADE",
                        "reason": trade_plan.get("reason") or strategy_signal.get("reason") or "A complete trade plan is unavailable.",
                    }
        except Exception as exc:
            probe_errors["strategy_candles"] = _safe_probe_error(exc, config)
            strategy_context = {}
            strategy_context_ready = False
            strategy_signal = {"label": "NO TRADE", "reason": "Signed strategy analysis failed."}
            trade_plan = {"allowed": False, "reason": "Signed strategy analysis failed."}
    if not strategy_context_ready:
        blockers.append("signed_strategy_candle_context_unavailable")
    if not journal_ready:
        blockers.append("durable_execution_journal_unavailable")

    # Exercise the production transaction-stream startup path in read-only
    # mode. A successful probe must match the first stream snapshot to a fresh
    # signed REST snapshot and persist a receipt in the existing Durable Object.
    transaction_reconciliation_ready = False
    transaction_stream = None
    if journal_ready and broker_snapshot_ready:
        try:
            from exness_api.cloudflare_stream_client import CloudflareExnessStream
            from backend.broker_reconciliation import DurableSnapshotReconciler
            from backend.exness_transaction_waiter import connect_reconciled_transaction_stream

            transaction_stream = CloudflareExnessStream(_read_only_client(config))
            reconcile = DurableSnapshotReconciler(_execution_journal(request))
            await connect_reconciled_transaction_stream(
                transaction_stream,
                _read_only_client(config),
                reconcile,
                snapshot_timeout_seconds=10,
            )
            transaction_reconciliation_ready = (
                transaction_stream.ready_for_strategy is True
                and transaction_stream.reconciliation_required is False
            )
        except Exception as exc:
            transaction_reconciliation_ready = False
            probe_errors["transaction_reconciliation"] = _safe_probe_error(exc, config)
        finally:
            if transaction_stream is not None:
                try:
                    await transaction_stream.close()
                except Exception:
                    pass
    if not transaction_reconciliation_ready:
        blockers.append("durable_transaction_stream_reconciliation_unavailable")

    # Compose the actual production adapters against the existing Durable
    # Object. The factory is hard-disabled and performs no order mutations.
    execution_runtime_ready = False
    if journal_ready and transaction_reconciliation_ready:
        runtime = None
        try:
            from backend.demo_runtime import create_demo_execution_coordinator
            runtime = await create_demo_execution_coordinator(
                config=config, journal=_execution_journal(request), enabled=False,
            )
            execution_runtime_ready = (
                isinstance(runtime, dict)
                and runtime.get("source") == "ISAAC_TRUSTED_DEMO_RUNTIME"
                and runtime.get("execution_enabled") is False
                and getattr(runtime.get("coordinator"), "enabled", None) is False
            )
        except Exception as exc:
            execution_runtime_ready = False
            probe_errors["execution_runtime"] = _safe_probe_error(exc, config)
        finally:
            if isinstance(runtime, dict) and runtime.get("stream") is not None:
                try:
                    await runtime["stream"].close()
                except Exception:
                    pass
    if not execution_runtime_ready:
        blockers.append("trusted_demo_execution_runtime_composition_unavailable")

    env_values = _request_environment(request) or {}
    read_only_worker = _is_read_only_diagnostics_worker(env_values)
    journal = _execution_journal(request)
    controller_ready = False
    if journal is not None:
        try:
            from backend.automation_controller import run_automation_tick
            # Durable Object alarm() is a lifecycle handler, not an RPC method.
            # monitor_health() is the public probe for the underlying alarm API.
            controller_ready = (
                callable(run_automation_tick)
                and callable(getattr(journal, "monitor_health", None))
            )
        except Exception as exc:
            controller_ready = False
            probe_errors["automation_controller"] = {
                "error_type": type(exc).__name__,
            }
    if not controller_ready:
        blockers.append("persistent_automation_controller_unavailable")

    monitor_scheduler_ready = False
    journal = _execution_journal(request)
    if journal is not None:
        try:
            monitor_health = await journal.monitor_health()
            monitor_scheduler_ready = (
                isinstance(monitor_health, dict)
                and monitor_health.get("scheduler_ready") is True
            )
        except Exception as exc:
            monitor_scheduler_ready = False
            probe_errors["position_monitor"] = {
                "error_type": type(exc).__name__,
            }
    if not monitor_scheduler_ready and not read_only_worker:
        blockers.append("durable_position_monitor_scheduler_unavailable")

    # The deployment flag and persisted RUNNING state together determine
    # whether the durable controller is authorized to submit DEMO orders.
    demo_authorized = _demo_execution_authorized(env_values)
    controller_state = "PAUSED"
    try:
        persisted_control = await journal.read_automation_state() if journal is not None else {}
        if isinstance(persisted_control, dict):
            controller_state = persisted_control.get("state", "PAUSED")
    except Exception:
        persisted_control = {}
    readiness_passed = all((
        account_verified,
        broker_snapshot_ready,
        instrument_ready,
        signed_tick_ready,
        strategy_context_ready,
        journal_ready,
        transaction_reconciliation_ready,
        controller_ready,
        execution_runtime_ready,
        read_only_worker or monitor_scheduler_ready,
    ))
    # Diagnostics are strictly read-only. Even a configured DEMO deployment
    # must wait for the operator's explicit Start control; probing readiness
    # must never mutate persistent controller state.
    auto_started = False
    if demo_authorized and readiness_passed and controller_state != "RUNNING":
        blockers.append("explicit_operator_start_required")

    controller_active = (
        demo_authorized
        and readiness_passed
        and isinstance(persisted_control, dict)
        and persisted_control.get("state") == "RUNNING"
        and persisted_control.get("execution_enabled") is True
        and persisted_control.get("order_submission_enabled") is True
    )
    if not demo_authorized:
        blockers.append("demo_order_execution_disabled_pending_operator_authorization")
    elif not readiness_passed:
        blockers.append("demo_auto_start_waiting_for_all_readiness_checks")

    return {
        "checked_at_ms": checked_at_ms,
        "account_mode": "DEMO_ONLY",
        "demo_account_identity_verified": demo_identity_verified,
        "account_trading_enabled": account_trading_enabled,
        "broker_account_status": account_status,
        "broker_trade_mode": account_trade_mode,
        "broker_execution_mode": account_execution_mode,
        "broker_demo_account_verified": account_verified,
        "broker_snapshot_ready": broker_snapshot_ready,
        "broker_snapshot": broker_snapshot if broker_snapshot_ready else None,
        "market_candles": candles if strategy_context_ready else {},
        "eurusd_instrument_ready": instrument_ready,
        "signed_tick_probe_ready": signed_tick_ready,
        "signed_tick_timestamp_ms": signed_tick_timestamp_ms,
        "signed_bid": signed_quote.get("bid") if signed_tick_ready and isinstance(signed_quote, dict) else None,
        "signed_ask": signed_quote.get("ask") if signed_tick_ready and isinstance(signed_quote, dict) else None,
        "strategy_context_ready": strategy_context_ready,
        "news_clearance_ready": (
            isinstance(strategy_context, dict) and strategy_context.get("news_clear") is True
        ),
        "strategy_context": ({
            "h1_structure": strategy_context.get("h1_structure"),
            "ema50_h1": strategy_context.get("ema50_h1"),
            "ema200_h1": strategy_context.get("ema200_h1"),
            "ema50_h4": strategy_context.get("ema50_h4"),
            "ema200_h4": strategy_context.get("ema200_h4"),
            "h1_support": strategy_context.get("h1_support"),
            "h1_resistance": strategy_context.get("h1_resistance"),
            "m15_pattern": strategy_context.get("m15_pattern"),
            "distance_from_ema50_pips": strategy_context.get("distance_from_ema50_pips"),
            "session_allowed": strategy_context.get("session_allowed"),
            "spread_pips": strategy_context.get("spread_pips"),
            "rsi14_m15": strategy_context.get("rsi14_m15"),
            "macd_histogram_m15": strategy_context.get("macd_histogram_m15"),
            "atr14_m15": strategy_context.get("atr14_m15"),
            "data_quality_ok": strategy_context.get("data_quality_ok"),
            "execution_price_valid": strategy_context.get("execution_price_valid") is True,
        } if strategy_context_ready else None),
        "strategy_signal_ready": trade_plan.get("allowed") is True,
        "strategy_signal": strategy_signal,
        "trade_plan": trade_plan,
        "durable_journal_ready": journal_ready,
        "transaction_stream_reconciliation_ready": transaction_reconciliation_ready,
        "trusted_execution_runtime_ready": execution_runtime_ready,
        "automation_controller_ready": controller_ready,
        "persistent_position_monitor_scheduler_ready": monitor_scheduler_ready,
        "controller_state": controller_state,
        "demo_execution_authorized": demo_authorized,
        "auto_started_after_readiness": auto_started,
        "readiness_passed": readiness_passed,
        "order_execution_enabled": controller_active,
        "automated_trading_enabled": controller_active,
        "probe_errors": probe_errors,
        "blockers": blockers,
        "source": "LIVE_READ_ONLY_DIAGNOSTICS",
    }


@app.get("/diagnose", include_in_schema=False)
async def diagnostic_worker_report(
    request: Request,
    authorization: str | None = Header(default=None),
):
    """Compatibility report for the phone read-only diagnostic client.

    This confirms signed DEMO account identity and read-only access only.
    It does not certify a live chart feed, strategy readiness, or order
    execution; the app verifies those separately through the /v1 endpoints.
    """
    result = await automation_diagnostics(request, authorization)
    stages = {
        "private_key_import": result.get("broker_demo_account_verified") is True,
        "signature_generation": result.get("broker_demo_account_verified") is True,
        "discovery_gateway": result.get("broker_demo_account_verified") is True,
        "account_read": result.get("broker_demo_account_verified") is True,
        "account_id_match_on_account": result.get("broker_demo_account_verified") is True,
        "demo_account_confirmed": result.get("broker_demo_account_verified") is True,
        "demo_account": result.get("broker_demo_account_verified") is True,
        "broker_snapshot": result.get("broker_snapshot_ready") is True,
        "eurusd_instrument": result.get("eurusd_instrument_ready") is True,
        "signed_market_tick": result.get("signed_tick_probe_ready") is True,
        "strategy_candles": result.get("strategy_context_ready") is True,
        "durable_journal": result.get("durable_journal_ready") is True,
        "transaction_reconciliation": result.get("transaction_stream_reconciliation_ready") is True,
        "execution_runtime": result.get("trusted_execution_runtime_ready") is True,
        "automation_controller": result.get("automation_controller_ready") is True,
        "position_monitor": result.get("persistent_position_monitor_scheduler_ready") is True,
    }
    all_passed = all(stages.values())
    return {
        "overall": "ALL_READ_ONLY_CHECKS_PASSED" if all_passed else "READ_ONLY_CHECKS_INCOMPLETE",
        "orders_enabled": False,
        "credentials_returned": False,
        "stages": stages,
        "account_mode": "DEMO_ONLY" if stages["demo_account"] else "UNVERIFIED",
        "source": "ISAAC_SIGNED_READ_ONLY_ACCOUNT_DIAGNOSTICS",
        "market_feed_ready": stages["signed_market_tick"] and stages["strategy_candles"],
        "market_feed_blockers": result.get("blockers", []),
    }



@app.post("/v1/demo/positions/open", include_in_schema=False)
async def open_demo_position(
    request: Request,
    authorization: str | None = Header(default=None),
):
    """Submit a manual or rule-based plan through the same trusted DEMO broker path."""
    config = _require_config(request, authorization)
    env = _request_environment(request) or {}
    if not _demo_execution_authorized(env):
        raise HTTPException(status_code=403, detail="DEMO execution is disabled; no broker order was sent.")
    journal = _execution_journal(request)
    if journal is None or not await _journal_ready(request):
        raise HTTPException(status_code=503, detail="Persistent DEMO execution journal is unavailable.")
    try:
        payload = await request.json()
    except Exception:
        raise HTTPException(status_code=400, detail="A valid JSON execution request is required.") from None
    if not isinstance(payload, dict):
        raise HTTPException(status_code=400, detail="Execution request must be an object.")
    execution_mode = payload.get("execution_mode", "automated")
    if execution_mode not in {"automated", "manual"}:
        raise HTTPException(status_code=400, detail="Only manual or rule-based execution may be submitted by the app.")
    if execution_mode == "automated":
        try:
            control_state = await journal.read_automation_state()
        except Exception:
            raise HTTPException(status_code=503, detail="Persistent rule-based automation state is unavailable.") from None
        if (control_state.get("state") != "RUNNING"
                or control_state.get("execution_enabled") is not True
                or control_state.get("order_submission_enabled") is not True):
            raise HTTPException(status_code=409, detail="Rule-based automation is stopped; no broker order was sent.")
    elif payload.get("operator_confirmed_demo") is not True:
        raise HTTPException(status_code=403, detail="Explicit manual DEMO order confirmation is required.")
    required = ("intent_id", "idempotency_key", "plan",
                "requested_volume", "entry_price", "deviation")
    if any(name not in payload for name in required):
        raise HTTPException(status_code=400, detail="Execution request is missing required fields.")
    if (not isinstance(payload.get("plan"), dict)
            or any(not isinstance(payload.get(name), str) for name in
                   ("intent_id", "idempotency_key", "requested_volume", "entry_price", "deviation"))):
        raise HTTPException(status_code=400, detail="Execution request fields have invalid types.")
    runtime = None
    try:
        from backend.demo_runtime import create_demo_execution_coordinator
        runtime = await create_demo_execution_coordinator(
            config=config, journal=journal, enabled=True, operator_authorized=True,
        )
        return await runtime["coordinator"].open_position(
            intent_id=payload["intent_id"],
            idempotency_key=payload["idempotency_key"],
            plan=payload["plan"],
            requested_volume=payload["requested_volume"],
            entry_price=payload["entry_price"],
            deviation=payload["deviation"],
            execution_mode=execution_mode,
        )
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(
            status_code=409,
            detail="DEMO execution was blocked or requires broker reconciliation; inspect trusted diagnostics.",
        ) from None
    finally:
        if isinstance(runtime, dict) and runtime.get("stream") is not None:
            try:
                await runtime["stream"].close()
            except Exception:
                pass


@app.post("/v1/assistant/chat", include_in_schema=False)
async def trusted_assistant_chat(
    request: Request,
    payload: dict = Body(...),
    authorization: str | None = Header(default=None),
):
    """Proxy app assistant requests through the trusted Worker; provider keys never reach Android."""
    _require_config(request, authorization)
    env = _request_environment(request) or {}
    if not _demo_execution_authorized(env):
        raise HTTPException(status_code=403, detail="Trusted assistant service is unavailable on this read-only Worker.")
    api_key = env.get("GROQ_KEY", "")
    if not isinstance(api_key, str) or len(api_key.strip()) < 20:
        raise HTTPException(status_code=503, detail="Trusted assistant provider is not configured.")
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
        if not isinstance(content, str) or len(content) > 24_000:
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
        if total_chars > 80_000:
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
            raise HTTPException(status_code=502, detail="Trusted assistant provider request failed.")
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
            raise HTTPException(status_code=502, detail="Trusted assistant returned no usable content.")
        return {"content": content.strip(), "source": "ISAAC_TRUSTED_GROQ_PROXY"}
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(status_code=503, detail="Trusted assistant service is temporarily unavailable.") from None


@app.get("/v1/risk/state", include_in_schema=False)
async def read_demo_risk_state(
    request: Request,
    authorization: str | None = Header(default=None),
):
    """Refresh and return DEMO risk telemetry; reads broker state and writes only the local risk snapshot."""
    config = _require_config(request, authorization)
    env = _request_environment(request) or {}
    if not _demo_execution_authorized(env):
        raise HTTPException(status_code=403, detail="Trusted DEMO risk telemetry is not authorized on this Worker.")
    journal = _execution_journal(request)
    if journal is None or not await _journal_ready(request):
        raise HTTPException(status_code=503, detail="Trusted DEMO risk journal is unavailable.")
    try:
        account = await _read_only_client(config).read_account()
        if (not isinstance(account, dict)
                or str(account.get("account_id", "")) != str(config.exness.account_id)
                or account.get("is_demo") is not True):
            raise HTTPException(status_code=403, detail="Risk telemetry is restricted to the verified Exness DEMO account.")
        snapshot = await _read_only_client(config).read_trading_snapshot()
        payload = snapshot.get("snapshot") if isinstance(snapshot, dict) else None
        if not isinstance(payload, dict):
            raise ValueError("Broker snapshot payload is unavailable.")
        from exness_api.stream_validation import validate_trading_state_snapshot
        validate_trading_state_snapshot({
            "event_type": "trading_state_snapshot", "payload": payload,
        })
        account_state = payload.get("account_state")
        positions = payload.get("positions", [])
        if not isinstance(account_state, dict) or not isinstance(positions, list):
            raise ValueError("Broker account or positions snapshot is malformed.")
        balance = account_state.get("balance")
        equity = account_state.get("equity")
        free_margin = account_state.get("free_margin")
        stamp = time.time_ns() // 1_000_000
        await journal.record_account_snapshot(
            "risk-" + str(stamp), stamp, balance, equity,
        )
        open_eurusd = sum(
            1 for position in positions if isinstance(position, dict)
            and position.get("instrument") == "EURUSD"
            and position.get("state") == "open"
        )
        proposed_volume = request.query_params.get("proposed_volume", "0.01")
        from decimal import Decimal, InvalidOperation
        try:
            proposed = Decimal(proposed_volume)
        except (InvalidOperation, TypeError, ValueError):
            raise HTTPException(status_code=400, detail="Proposed lot size is invalid.") from None
        if (not proposed.is_finite() or proposed <= 0 or len(proposed_volume) > 16
                or not re.fullmatch(r"(?:0|[1-9][0-9]*)(?:\.[0-9]+)?", proposed_volume)):
            raise HTTPException(status_code=400, detail="Proposed lot size must be a positive plain decimal.")
        risk_state = await journal.get_risk_state(
            now_ms=stamp, open_positions=open_eurusd,
            martingale_detected=False, proposed_volume=proposed_volume,
            risk_percent=1.0,
        )
        return {
            "account_mode": "DEMO_ONLY",
            "demo_account_verified": True,
            "read_only": True,
            "checked_at_ms": stamp,
            "balance": balance,
            "equity": equity,
            "free_margin": free_margin,
            "open_eurusd_positions": open_eurusd,
            "max_open_positions": 2,
            "risk_state": risk_state,
            "source": "ISAAC_TRUSTED_DEMO_RISK_SNAPSHOT",
        }
    except HTTPException:
        raise
    except Exception as exc:
        raise HTTPException(
            status_code=503,
            detail="Fresh trusted DEMO risk telemetry is unavailable.",
        ) from None


@app.get("/v1/demo/positions/managed", include_in_schema=False)
async def read_managed_demo_positions(
    request: Request,
    authorization: str | None = Header(default=None),
):
    _require_config(request, authorization)
    journal = _execution_journal(request)
    if journal is None or not await _journal_ready(request):
        raise HTTPException(status_code=503, detail="Persistent DEMO position journal is unavailable.")
    try:
        result = await journal.list_managed_positions()
        if (not isinstance(result, dict)
                or result.get("source") != "ISAAC_DURABLE_DEMO_POSITION_JOURNAL"
                or result.get("account_mode") != "DEMO_ONLY"
                or not isinstance(result.get("positions"), list)):
            raise ValueError("Managed position journal response is invalid.")
        return result
    except Exception:
        raise HTTPException(status_code=503, detail="Managed DEMO positions could not be verified.") from None


@app.post("/v1/demo/positions/close", include_in_schema=False)
async def close_managed_demo_position(
    request: Request,
    authorization: str | None = Header(default=None),
):
    config = _require_config(request, authorization)
    env = _request_environment(request) or {}
    if not _demo_execution_authorized(env):
        raise HTTPException(status_code=403, detail="DEMO execution is disabled; no close request was sent.")
    journal = _execution_journal(request)
    if journal is None or not await _journal_ready(request):
        raise HTTPException(status_code=503, detail="Persistent DEMO execution journal is unavailable.")
    try:
        payload = await request.json()
    except Exception:
        raise HTTPException(status_code=400, detail="A valid JSON close request is required.") from None
    required = ("intent_id", "position_id", "idempotency_key", "close_price", "deviation")
    if (not isinstance(payload, dict)
            or any(not isinstance(payload.get(name), str) for name in required)):
        raise HTTPException(status_code=400, detail="Close request fields are missing or invalid.")
    record = await journal.get_intent(payload["intent_id"])
    if not isinstance(record, dict) or record.get("state") != "POSITION_MONITORING":
        raise HTTPException(status_code=409, detail="Only a journal-confirmed open DEMO position can be closed.")
    fills = [event.get("payload", {}) for event in record.get("events", [])
             if isinstance(event, dict) and event.get("event_type") == "BROKER_FILL"]
    if not any(fill.get("confirmed") is True
               and str(fill.get("position_id")) == payload["position_id"] for fill in fills):
        raise HTTPException(status_code=403, detail="Position ownership could not be verified.")
    runtime = None
    try:
        from backend.demo_runtime import create_demo_execution_coordinator
        runtime = await create_demo_execution_coordinator(
            config=config, journal=journal, enabled=True, operator_authorized=True,
        )
        return await runtime["coordinator"].close_position(
            intent_id=payload["intent_id"], position_id=payload["position_id"],
            idempotency_key=payload["idempotency_key"],
            close_price=payload["close_price"], deviation=payload["deviation"],
            execution_mode="manual",
        )
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(status_code=409, detail="DEMO close was blocked or requires broker reconciliation.") from None
    finally:
        if isinstance(runtime, dict) and runtime.get("stream") is not None:
            try:
                await runtime["stream"].close()
            except Exception:
                pass


@app.get("/v1/account/verification", include_in_schema=False)
async def verify_demo_account(
    request: Request,
    authorization: str | None = Header(default=None),
):
    """Read broker account identity and DEMO mode; this endpoint never trades."""
    config = _require_config(request, authorization)
    client = _read_only_client(config)

    # Separate discovery from account retrieval so failures can be diagnosed
    # without exposing request URLs, credentials, or signatures.
    try:
        await client.discover_access_point()
    except ExnessApiError as exc:
        raise HTTPException(
            status_code=502,
            detail=(
                "Exness access-point discovery failed. Check the configured "
                "discovery Gateway and API-key access for this DEMO account"
                + exc.diagnostic_suffix()
            ),
        ) from None

    try:
        account = await client.read_account()
    except ExnessApiError as exc:
        raise HTTPException(
            status_code=502,
            detail=(
                "Exness account retrieval failed after access-point discovery. "
                "Check the API key's account-read permission and DEMO account access"
                + exc.diagnostic_suffix()
            ),
        ) from None

    if (not isinstance(account, dict)
            or str(account.get("account_id", "")) != config.exness.account_id):
        raise HTTPException(
            status_code=502,
            detail="Exness account identity could not be verified.",
        )
    # The current Exness Trader API account schema requires is_demo.
    # Never substitute an operator allowlist for broker-confirmed DEMO mode.
    if account.get("is_demo") is not True:
        raise HTTPException(
            status_code=403 if account.get("is_demo") is False else 502,
            detail=(
                "The broker explicitly reported a non-DEMO account."
                if account.get("is_demo") is False
                else "The broker did not confirm DEMO account mode."
            ),
        )
    return {
        "account_verified": True,
        "account_mode": "DEMO",
        "demo_mode_evidence": "EXNESS_BROKER_CONFIRMED_IS_DEMO",
        "broker_account_identity_verified": True,
        "account_id": config.exness.account_id,
        "source": "EXNESS_SIGNED_READ_ONLY",
        "order_execution_enabled": False,
    }


@app.get("/v1/trading/snapshot", include_in_schema=False)
async def read_trading_snapshot(
    request: Request,
    authorization: str | None = Header(default=None),
):
    """Read current DEMO open orders, positions and account state; never trades."""
    config = _require_config(request, authorization)
    try:
        snapshot = await _read_only_client(config).read_trading_snapshot()
        if not isinstance(snapshot, dict):
            raise ExnessApiError("Exness returned an invalid trading snapshot.")
        return {"snapshot": snapshot, "source": "EXNESS_SIGNED_READ_ONLY"}
    except ExnessApiError:
        raise HTTPException(
            status_code=502,
            detail="Exness trading snapshot is unavailable.",
        ) from None


@app.get("/v1/trading/history", include_in_schema=False)
async def read_trading_history(
    request: Request,
    authorization: str | None = Header(default=None),
):
    """Read a bounded seven-day signed DEMO deal history; never trades."""
    config = _require_config(request, authorization)
    client = _read_only_client(config)
    checked_at_ms = time.time_ns() // 1_000_000
    from_time = (datetime.now(timezone.utc) - timedelta(days=7)).isoformat(
        timespec="milliseconds"
    ).replace("+00:00", "Z")
    try:
        history = await client.read_deals_history(
            from_time=from_time, instrument="EURUSD", limit=200,
        )
        items = history.get("items") if isinstance(history, dict) else None
        if not isinstance(items, list):
            raise ValueError("Deal history response is malformed.")
        # Return only the broker fields needed by the app. Do not expose
        # unrelated account metadata or opaque pagination tokens.
        allowed_deal_fields = (
            "deal_id", "position_id", "instrument", "type", "volume",
            "price", "profit", "commission", "swap", "create_time",
        )
        records = []
        for item in items:
            if not isinstance(item, dict) or not isinstance(item.get("deal"), dict):
                raise ValueError("Deal history contains a malformed record.")
            deal = item["deal"]
            if deal.get("instrument") != "EURUSD":
                continue
            records.append({
                "event_time": item.get("event_time"),
                "deal": {key: deal[key] for key in allowed_deal_fields if key in deal},
            })
        has_more = bool(history.get("next_cursor")) or history.get("has_more") is True
        return {
            "items": records,
            "count": len(records),
            "window_days": 7,
            "history_complete": not has_more,
            "pagination_required": has_more,
            "checked_at_ms": checked_at_ms,
            "source": "EXNESS_SIGNED_DEAL_HISTORY",
            "account_mode": "DEMO_ONLY",
            "order_execution_enabled": False,
        }
    except Exception:
        raise HTTPException(
            status_code=502,
            detail="Signed Exness DEMO deal history is unavailable or incomplete.",
        ) from None


@app.get("/v1/news/clearance", include_in_schema=False)
async def read_news_clearance(
    request: Request,
    authorization: str | None = Header(default=None),
):
    """Fetch and validate authenticated EUR/USD calendar data; never authorizes an order."""
    _require_config(request, authorization)
    gate = _calendar_gate(request)
    try:
        result = await gate.clearance(now_ms=time.time_ns() // 1_000_000)
        return {
            "status": result["status"],
            "source": result["source"],
            "checked_at_ms": result["checked_at_ms"],
            "coverage_start_ms": result["coverage_start_ms"],
            "coverage_end_ms": result["coverage_end_ms"],
            "relevant_event_count": result["relevant_event_count"],
            "blocking_events": result["blocking_events"],
            "order_execution_enabled": False,
        }
    except CalendarProviderError:
        raise HTTPException(
            status_code=503,
            detail="Economic calendar clearance is unavailable; no-trade required.",
        ) from None


@app.get("/v1/market-data/instruments", include_in_schema=False)
async def read_instruments(
    request: Request,
    authorization: str | None = Header(default=None),
):
    config = _require_config(request, authorization)
    try:
        instruments = await _market_data_client(config).read_instruments()
        return {"instruments": instruments, "source": "EXNESS_SIGNED_READ_ONLY"}
    except (ExnessApiError, MarketDataValidationError):
        raise HTTPException(
            status_code=502,
            detail="Exness instrument data is unavailable or failed validation.",
        ) from None


@app.get("/v1/market-data/instruments/{instrument}/conditions", include_in_schema=False)
async def read_instrument_conditions(
    request: Request,
    instrument: str,
    authorization: str | None = Header(default=None),
):
    """Read broker-side trading permissions, precision and volume constraints; never trades."""
    config = _require_config(request, authorization)
    try:
        conditions = await _market_data_client(config).read_instrument_conditions(instrument)
        return {
            "instrument": instrument,
            "conditions": conditions,
            "source": "EXNESS_SIGNED_READ_ONLY",
        }
    except MarketDataValidationError:
        raise HTTPException(
            status_code=422,
            detail="Instrument conditions request or broker response failed validation.",
        ) from None
    except ExnessApiError:
        raise HTTPException(
            status_code=502,
            detail="Exness instrument conditions are unavailable.",
        ) from None


@app.get("/v1/market-data/candles", include_in_schema=False)
async def read_candles(
    request: Request,
    instrument: str = Query(default="EURUSD", min_length=1, max_length=11),
    timeframe: str = Query(default="M15", min_length=1, max_length=3),
    from_time: str = Query(..., min_length=20, max_length=40),
    count: int = Query(default=100, ge=1, le=1000),
    price_type: str = Query(default="bid"),
    authorization: str | None = Header(default=None),
):
    config = _require_config(request, authorization)
    try:
        candles = await _market_data_client(config).read_candles(
            instrument=instrument,
            timeframe=timeframe,
            from_time=from_time,
            count=count,
            price_type=price_type,
        )
        return {
            "instrument": instrument,
            "timeframe": timeframe,
            "candles": candles,
            "source": "EXNESS_SIGNED_READ_ONLY",
        }
    except MarketDataValidationError:
        raise HTTPException(
            status_code=422,
            detail="Candle request or broker candle data failed validation.",
        ) from None
    except ExnessApiError:
        raise HTTPException(
            status_code=502,
            detail="Exness candle data is unavailable.",
        ) from None


# Register these endpoints directly so the existing API-boundary tests can
# inspect each route and ensure the backend exposes no unintended mutations.
from backend.automation_control import (
    get_automation_control, set_automation_control,
    get_ai_trading_control, set_ai_trading_control,
)
app.add_api_route("/v1/automation/control", get_automation_control, methods=["GET"], include_in_schema=False)
app.add_api_route("/v1/automation/control", set_automation_control, methods=["POST"], include_in_schema=False)
app.add_api_route("/v1/ai/control", get_ai_trading_control, methods=["GET"], include_in_schema=False)
app.add_api_route("/v1/ai/control", set_ai_trading_control, methods=["POST"], include_in_schema=False)
