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
from urllib.parse import urlencode, urlsplit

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
    der = base64.b64decode(re.sub(r"\\s+", "", body), validate=True)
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
        if path != "/diagnose":
            return Response("Not Found", status=404)

        expected_token = _env_text(self.env, "ISAAC_DIAGNOSTIC_TOKEN")
        supplied = request.headers.get("Authorization") or ""
        if not expected_token or not supplied.startswith("Bearer "):
            return Response("Unauthorized", status=401)
        supplied_token = supplied[7:].strip()
        if not hmac.compare_digest(expected_token, supplied_token):
            return Response("Unauthorized", status=401)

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
