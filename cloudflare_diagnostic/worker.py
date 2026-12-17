"""Isolated, read-only Exness diagnostic Worker for ISAAC-AI.

This Worker is deliberately independent of the production backend. It supports
only GET /health and authenticated GET /diagnose. It never places or modifies
orders and never returns or logs credentials or raw broker response bodies.
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import re
import time
from urllib.parse import urlencode, urlsplit, parse_qs

from workers import Response, WorkerEntrypoint, fetch as worker_fetch
from js import Uint8Array, crypto
from pyodide.ffi import to_js

_PKCS8_ED25519_PREFIX = bytes.fromhex("302e020100300506032b657004220420")


def _env_text(env, name: str) -> str:
    value = getattr(env, name, "")
    return value.strip() if isinstance(value, str) else ""


def _b64url(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")


def _key_material(value: str) -> tuple[bytes, bytes | None]:
    value = value.strip()
    if re.fullmatch(r"[0-9a-fA-F]{128}", value):
        raw = bytes.fromhex(value)
        return raw[:32], raw[32:]
    if not value.startswith("-----BEGIN PRIVATE KEY-----") or not value.endswith(
        "-----END PRIVATE KEY-----"
    ):
        raise ValueError("Expected 128-character Ed25519 hex or unencrypted PKCS#8 PEM.")
    body = value.removeprefix("-----BEGIN PRIVATE KEY-----").removesuffix(
        "-----END PRIVATE KEY-----"
    )
    der = base64.b64decode(re.sub(r"\s+", "", body), validate=True)
    if len(der) != len(_PKCS8_ED25519_PREFIX) + 32 or not der.startswith(
        _PKCS8_ED25519_PREFIX
    ):
        raise ValueError("The PEM is not an Ed25519 PKCS#8 private key.")
    return der[-32:], None


async def _sign_and_self_verify(private_text: str, payload: bytes) -> tuple[bytes, str]:
    seed, public_half = _key_material(private_text)
    private_der = _PKCS8_ED25519_PREFIX + seed
    private_key = await crypto.subtle.importKey(
        "pkcs8",
        Uint8Array.new(to_js(list(private_der))),
        {"name": "Ed25519"},
        False,
        to_js(["sign"]),
    )
    signature_buffer = await crypto.subtle.sign(
        {"name": "Ed25519"},
        private_key,
        Uint8Array.new(to_js(list(payload))),
    )
    signature = bytes(Uint8Array.new(signature_buffer).to_py())
    if len(signature) != 64:
        raise ValueError("Web Crypto returned an unexpected signature length.")
    if public_half is None:
        return signature, "not_available_for_pem_without_public_half"
    public_key = await crypto.subtle.importKey(
        "raw",
        Uint8Array.new(to_js(list(public_half))),
        {"name": "Ed25519"},
        False,
        to_js(["verify"]),
    )
    valid = await crypto.subtle.verify(
        {"name": "Ed25519"},
        public_key,
        Uint8Array.new(to_js(list(signature))),
        Uint8Array.new(to_js(list(payload))),
    )
    if not bool(valid):
        raise ValueError("The key's public half does not match its private seed.")
    return signature, "passed"


def _signed_get_headers(api_key: str, private_text: str, path: str) -> tuple[dict[str, str], bytes]:
    timestamp = int(time.time() * 1000)
    payload = json.dumps(
        {
            "api_key": api_key,
            "idempotency_key": "",
            "timestamp": timestamp,
            "sign_version": 1,
            "method": "GET",
            "path": path,
            "body_hash": _b64url(hashlib.sha256(b"").digest()),
        },
        separators=(",", ":"),
        ensure_ascii=False,
    ).encode("utf-8")
    # Signing is asynchronous in Cloudflare Web Crypto; caller awaits the helper below.
    return {
        "User-Agent": "ISAAC-AI-Exness/1.0",
        "EXN-API-KEY": api_key,
        "EXN-IDEMPOTENCY-KEY": "",
        "EXN-TIMESTAMP": str(timestamp),
        "EXN-SIGN-VERSION": "1",
        "EXN-DATA": _b64url(payload),
    }, payload


async def _signed_headers(api_key: str, private_text: str, path: str):
    headers, payload = _signed_get_headers(api_key, private_text, path)
    signature, self_check = await _sign_and_self_verify(private_text, payload)
    headers["EXN-SIGN"] = _b64url(signature)
    return headers, self_check


def _origin(value: str) -> str:
    parsed = urlsplit(value)
    if (
        parsed.scheme != "https"
        or not parsed.hostname
        or parsed.username
        or parsed.password
        or parsed.path not in ("", "/")
        or parsed.query
        or parsed.fragment
    ):
        raise ValueError("Gateway/access point must be a clean HTTPS origin.")
    return "https://" + parsed.netloc


def _safe_error_code(body: str):
    try:
        obj = json.loads(body)
        code = obj.get("code") if isinstance(obj, dict) else None
        return code if isinstance(code, int) and not isinstance(code, bool) else None
    except Exception:
        return None


class ExnessUpstreamError(RuntimeError):
    """Safe metadata for a failed upstream Exness HTTP request."""

    def __init__(self, stage: str, status: int, error_code):
        super().__init__("Exness upstream request failed.")
        self.stage = stage
        self.status = status
        self.error_code = error_code


async def _get_json(url: str, headers: dict[str, str]):
    response = await worker_fetch(
        url,
        method="GET",
        headers=headers,
        redirect="manual",
        cache="no-store",
    )
    body = await response.text()
    status = int(response.status)
    if status < 200 or status >= 300:
        return None, status, _safe_error_code(body)
    try:
        obj = json.loads(body)
    except Exception:
        return None, status, None
    return (obj if isinstance(obj, dict) else None), status, None


async def _signed_json(api_key: str, private_text: str, host: str, path: str):
    headers, _ = await _signed_headers(api_key, private_text, path)
    return await _get_json(host + path, headers)


async def _verified_account(env):
    api_key = _env_text(env, "EXN_API_KEY")
    private_text = _env_text(env, "EXN_PRIVATE_KEY")
    account_id = _env_text(env, "EXN_ACCOUNT_ID")
    gateway = _origin(_env_text(env, "EXN_DISCOVERY_BASE_URL") or "https://api.exness.com")
    if (not api_key or not private_text or
            not re.fullmatch(r"[1-9][0-9]{0,19}", account_id)):
        raise ValueError("Exness Worker configuration is incomplete.")
    discovery_path = "/v1/trading/access-point?" + urlencode({"account_id": account_id})
    discovered, status, discovery_code = await _signed_json(api_key, private_text, gateway, discovery_path)
    if status < 200 or status >= 300 or not isinstance(discovered, dict):
        raise ExnessUpstreamError("discovery", status, discovery_code)
    if str(discovered.get("account_id", "")) != account_id:
        raise RuntimeError("Exness discovery account ID did not match.")
    access_point = discovered.get("access_point")
    access_origin = _origin(access_point) if isinstance(access_point, str) else ""
    if not access_origin:
        raise RuntimeError("Exness returned an invalid access point.")
    account_path = f"/v1/configuration/accounts/{account_id}/account"
    account, status, account_code = await _signed_json(api_key, private_text, access_origin, account_path)
    if status < 200 or status >= 300 or not isinstance(account, dict):
        raise ExnessUpstreamError("account_read", status, account_code)
    if str(account.get("account_id", "")) != account_id or account.get("is_demo") is not True:
        raise RuntimeError("The configured Exness account is not the matching DEMO account.")
    return api_key, private_text, account_id, access_origin, account


def _candle_limit(value):
    if isinstance(value, dict):
        path = value.get("path")
        limits = value.get("limits")
        if (isinstance(path, str) and path.rstrip("/").endswith("/candles")
                and isinstance(limits, dict)):
            maximum = limits.get("max_candles_per_request")
            if isinstance(maximum, int) and not isinstance(maximum, bool) and maximum > 0:
                return maximum
        for child in value.values():
            found = _candle_limit(child)
            if found is not None:
                return found
    elif isinstance(value, list):
        for child in value:
            found = _candle_limit(child)
            if found is not None:
                return found
    return None


def _valid_candle(candle):
    if not isinstance(candle, dict) or not isinstance(candle.get("time"), str):
        return False
    side = candle.get("bid", candle)
    if not isinstance(side, dict):
        return False
    values = [side.get(k) for k in ("open", "high", "low", "close")]
    if any(not isinstance(v, (int, float)) or isinstance(v, bool)
           or not (0 < float(v) < float("inf")) for v in values):
        return False
    opened, high, low, closed = values
    volume = candle.get("volume")
    return (high >= max(opened, closed, low) and low <= min(opened, closed, high)
            and isinstance(volume, (int, float)) and not isinstance(volume, bool)
            and 0 <= volume < float("inf"))


class Default(WorkerEntrypoint):
    async def fetch(self, request):
        path = urlsplit(request.url).path
        if request.method != "GET":
            return Response("Method Not Allowed", status=405)
        if path == "/health":
            return Response.json({
                "service": "ISAAC Exness Diagnostic",
                "worker": "isaac-exness-diagnostics",
                "mode": "READ_ONLY_DEMO_DIAGNOSTICS",
                "production_worker_modified": False,
            })
        allowed_paths = {
            "/diagnose", "/v1/status", "/v1/account/verification",
            "/v1/market-data/candles", "/v1/automation/diagnostics",
        }
        if path not in allowed_paths:
            return Response("Not Found", status=404)

        expected_token = _env_text(self.env, "ISAAC_DIAGNOSTIC_TOKEN")
        supplied = request.headers.get("Authorization") or ""
        if not expected_token or not supplied.startswith("Bearer "):
            return Response("Unauthorized", status=401)
        supplied_token = supplied[7:].strip()
        if not hmac.compare_digest(expected_token, supplied_token):
            return Response("Unauthorized", status=401)

        if path != "/diagnose":
            try:
                # Configuration and capability reporting must not trigger extra
                # signed broker reads. Keep the actual account probe dedicated.
                if path == "/v1/status":
                    configured = bool(
                        _env_text(self.env, "EXN_API_KEY")
                        and _env_text(self.env, "EXN_PRIVATE_KEY")
                        and _env_text(self.env, "ISAAC_DIAGNOSTIC_TOKEN")
                    )
                    demo_binding = bool(re.fullmatch(
                        r"[1-9][0-9]{0,19}", _env_text(self.env, "EXN_ACCOUNT_ID")
                    ))
                    return Response.json({
                        "backend_configured": configured,
                        "demo_account_binding_configured": demo_binding,
                        "broker_connected": False,
                        "market_data_ready": False,
                        "automated_trading_enabled": False,
                        "account_mode": "NOT_VERIFIED",
                        "reason": "Backend configuration is present. Signed DEMO verification is performed by the dedicated account endpoint; execution remains disabled."
                    })
                if path == "/v1/automation/diagnostics":
                    return Response.json({
                        "account_mode": "NOT_VERIFIED_BY_THIS_PROBE",
                        "broker_demo_account_verified": False,
                        "broker_snapshot_ready": False,
                        "eurusd_instrument_ready": False,
                        "signed_tick_probe_ready": False,
                        "strategy_context_ready": False,
                        "durable_journal_ready": False,
                        "transaction_stream_reconciliation_ready": False,
                        "trusted_execution_runtime_ready": False,
                        "persistent_position_monitor_scheduler_ready": False,
                        "order_execution_enabled": False,
                        "automated_trading_enabled": False,
                        "blockers": [
                            "This endpoint reports capability readiness only; DEMO account verification is performed separately.",
                            "Broker snapshot, signed tick checks, strategy context, durable journal, transaction reconciliation, trusted execution runtime and persistent scheduler are unavailable in this diagnostics Worker."
                        ],
                        "source": "ISAAC_EXNESS_DIAGNOSTICS_READ_ONLY"
                    })

                api_key, private_text, account_id, access_origin, account = await _verified_account(self.env)
                if path == "/v1/account/verification":
                    return Response.json({
                        "account_verified": True, "account_mode": "DEMO",
                        "source": "EXNESS_SIGNED_READ_ONLY", "order_execution_enabled": False
                    })
                if path == "/v1/market-data/candles":
                    query = parse_qs(urlsplit(request.url).query, keep_blank_values=True)
                    instrument = query.get("instrument", [""])[0]
                    timeframe = query.get("timeframe", [""])[0]
                    from_time = query.get("from_time", [""])[0]
                    count_text = query.get("count", [""])[0]
                    price_type = query.get("price_type", [""])[0]
                    allowed_frames = {"M5", "M15", "H1", "H4"}
                    if instrument != "EURUSD" or timeframe not in allowed_frames or price_type != "bid":
                        return Response.json({"error": "Only EURUSD bid candles for M5, M15, H1 or H4 are supported."}, status=400)
                    if (not re.fullmatch(r"[1-9][0-9]{0,2}", count_text)
                            or not re.fullmatch(r"\\d{4}-\\d{2}-\\d{2}T.*(?:Z|[+]00:00)", from_time)):
                        return Response.json({"error": "Candle query parameters are invalid."}, status=400)
                    count = int(count_text)
                    limits_path = f"/v1/configuration/accounts/{account_id}/limits"
                    limits, limits_status, _ = await _signed_json(api_key, private_text, access_origin, limits_path)
                    maximum = _candle_limit(limits) if limits_status == 200 else None
                    if maximum is None or count > maximum:
                        return Response.json({"error": "Current Exness candle request limit is unavailable or exceeded."}, status=503)
                    exness_query = urlencode({
                        "instrument": instrument, "timeframe": timeframe,
                        "from": from_time, "count": str(count), "price_type": "bid"
                    })
                    candle_path = f"/v1/market-data/accounts/{account_id}/candles?{exness_query}"
                    result, candle_status, _ = await _signed_json(api_key, private_text, access_origin, candle_path)
                    candles = result.get("candles") if isinstance(result, dict) else None
                    if candle_status != 200 or not isinstance(candles, list) or not candles:
                        return Response.json({"error": "Exness did not return verified candle history."}, status=502)
                    previous = ""
                    for candle in candles:
                        stamp = candle.get("time", "") if isinstance(candle, dict) else ""
                        if not _valid_candle(candle) or stamp <= previous:
                            return Response.json({"error": "Exness candle data failed validation."}, status=502)
                        previous = stamp
                    if len(candles) > count:
                        return Response.json({"error": "Exness returned more candles than requested."}, status=502)
                    return Response.json({
                        "source": "EXNESS_SIGNED_READ_ONLY", "instrument": "EURUSD",
                        "timeframe": timeframe, "candles": candles,
                        "order_execution_enabled": False
                    })
            except ExnessUpstreamError as exc:
                return Response.json({
                    "error": "Exness upstream request failed.",
                    "stage": exc.stage,
                    "upstream_http_status": exc.status,
                    "exness_error_code": exc.error_code,
                }, status=502)
            except Exception as exc:
                safe_message = str(exc)
                safe_message = re.sub(r"[^A-Za-z0-9 _-]", "", safe_message)[:150]
                return Response.json({"error": safe_message or "Read-only Exness request failed."}, status=502)

        api_key = _env_text(self.env, "EXN_API_KEY")
        private_text = _env_text(self.env, "EXN_PRIVATE_KEY")
        account_id = _env_text(self.env, "EXN_ACCOUNT_ID")
        gateway_value = _env_text(self.env, "EXN_DISCOVERY_BASE_URL")
        report = {
            "service": "ISAAC Exness Diagnostic",
            "mode": "READ_ONLY",
            "orders_enabled": False,
            "credentials_returned": False,
            "stages": {},
        }

        if not api_key or not private_text or not account_id or not gateway_value:
            report["overall"] = "CONFIGURATION_INCOMPLETE"
            report["stages"]["configuration"] = "FAIL: one or more required secrets/variables are missing"
            return Response.json(report)

        if not re.fullmatch(r"[1-9][0-9]{0,19}", account_id):
            report["overall"] = "CONFIGURATION_ERROR"
            report["stages"]["account_id_format"] = "FAIL: account ID must be a positive decimal string"
            return Response.json(report)

        try:
            gateway = _origin(gateway_value)
            report["stages"]["gateway_url"] = "PASS: valid HTTPS origin"
        except Exception:
            report["overall"] = "GATEWAY_URL_INVALID"
            report["stages"]["gateway_url"] = "FAIL: expected an HTTPS origin without path/query"
            return Response.json(report)

        try:
            # Import, sign, and (for the 128-hex Exness key) verify before any network call.
            probe = b"ISAAC-EXNESS-DIAGNOSTIC-ED25519-SELF-CHECK"
            _, self_check = await _sign_and_self_verify(private_text, probe)
            report["stages"]["private_key_import"] = "PASS"
            report["stages"]["signature_generation"] = "PASS"
            report["stages"]["signature_self_verification"] = self_check
        except Exception as exc:
            report["overall"] = "PRIVATE_KEY_OR_WEBCRYPTO_FAILURE"
            report["stages"]["private_key_or_signing"] = "FAIL: " + re.sub(
                r"[^A-Za-z0-9 _-]", "", str(exc)
            )[:140]
            return Response.json(report)

        discovery_path = "/v1/trading/access-point?" + urlencode({"account_id": account_id})
        try:
            headers, request_self_check = await _signed_headers(
                api_key, private_text, discovery_path
            )
            report["stages"]["discovery_request_signing"] = "PASS"
        except Exception as exc:
            report["overall"] = "DISCOVERY_SIGNING_FAILURE"
            report["stages"]["discovery_request_signing"] = "FAIL: " + re.sub(
                r"[^A-Za-z0-9 _-]", "", str(exc)
            )[:140]
            return Response.json(report)

        try:
            discovered, status, broker_code = await _get_json(
                gateway + discovery_path, headers
            )
        except Exception as exc:
            report["overall"] = "GATEWAY_TRANSPORT_FAILURE"
            report["stages"]["gateway_request"] = "FAIL: network/fetch exception " + type(exc).__name__
            return Response.json(report)

        report["stages"]["gateway_http_status"] = status
        if status in (401, 403):
            report["overall"] = "EXNESS_REJECTED_SIGNED_DISCOVERY"
            report["stages"]["api_authentication"] = (
                "FAIL: Exness returned HTTP " + str(status)
                + "; API key, signature, timestamp, or key permissions may be rejected"
            )
            if broker_code is not None:
                report["stages"]["exness_error_code"] = broker_code
            return Response.json(report)
        if status < 200 or status >= 300:
            report["overall"] = "GATEWAY_REQUEST_REJECTED"
            report["stages"]["gateway_request"] = "FAIL: Exness discovery returned HTTP " + str(status)
            if broker_code is not None:
                report["stages"]["exness_error_code"] = broker_code
            return Response.json(report)
        if discovered is None:
            report["overall"] = "GATEWAY_RESPONSE_INVALID"
            report["stages"]["gateway_response"] = "FAIL: response was not a JSON object"
            return Response.json(report)

        report["stages"]["gateway_request"] = "PASS"
        if str(discovered.get("account_id", "")) != account_id:
            report["overall"] = "DISCOVERY_ACCOUNT_ID_MISMATCH"
            report["stages"]["account_id_match"] = "FAIL"
            return Response.json(report)
        report["stages"]["account_id_match"] = "PASS"

        access_point = discovered.get("access_point")
        try:
            access_origin = _origin(access_point) if isinstance(access_point, str) else ""
        except Exception:
            access_origin = ""
        if not access_origin:
            report["overall"] = "DISCOVERY_ACCESS_POINT_INVALID"
            report["stages"]["access_point"] = "FAIL: Exness returned an invalid HTTPS origin"
            return Response.json(report)
        report["stages"]["access_point"] = "PASS"

        account_path = f"/v1/configuration/accounts/{account_id}/account"
        try:
            account_headers, _ = await _signed_headers(api_key, private_text, account_path)
            account, account_status, account_code = await _get_json(
                access_origin + account_path, account_headers
            )
        except Exception as exc:
            report["overall"] = "ACCOUNT_READ_TRANSPORT_OR_SIGNING_FAILURE"
            report["stages"]["account_read"] = "FAIL: " + type(exc).__name__
            return Response.json(report)

        report["stages"]["account_http_status"] = account_status
        if account_status in (401, 403):
            report["overall"] = "EXNESS_REJECTED_ACCOUNT_READ"
            report["stages"]["account_authentication"] = "FAIL: Exness returned HTTP " + str(account_status)
            if account_code is not None:
                report["stages"]["exness_error_code"] = account_code
            return Response.json(report)
        if account_status < 200 or account_status >= 300 or account is None:
            report["overall"] = "ACCOUNT_READ_FAILED"
            report["stages"]["account_read"] = "FAIL"
            if account_code is not None:
                report["stages"]["exness_error_code"] = account_code
            return Response.json(report)

        returned_id = str(account.get("account_id", ""))
        is_demo = account.get("is_demo") is True
        report["stages"]["account_read"] = "PASS"
        report["stages"]["account_id_match_on_account"] = returned_id == account_id
        report["stages"]["demo_account_confirmed"] = is_demo
        report["overall"] = (
            "ALL_READ_ONLY_CHECKS_PASSED"
            if returned_id == account_id and is_demo
            else "ACCOUNT_ID_OR_DEMO_MODE_MISMATCH"
        )
        return Response.json(report)
