"""Server-side, read-only Exness Trader API client.

This module implements only the official signed GET discovery/account flow.
It intentionally contains no order-placement methods. Run only in a trusted
backend environment; never package this module or its signing key in Android.
"""
from __future__ import annotations

import base64
import hashlib
import json
import os
import re
import time
import urllib.error
import urllib.request
from dataclasses import dataclass
from typing import Callable
from urllib.parse import urlsplit


Transport = Callable[[str, str, dict[str, str], bytes | None, float], bytes]


class ExnessApiError(RuntimeError):
    """Sanitized API/transport failure with safe upstream diagnostic metadata."""

    def __init__(self, message: str, *, http_status: int | None = None,
                 broker_code: int | None = None,
                 retry_after_seconds: int | None = None):
        super().__init__(message)
        self.http_status = http_status
        self.broker_code = (
            broker_code if isinstance(broker_code, int)
            and not isinstance(broker_code, bool) else None
        )
        self.retry_after_seconds = (
            retry_after_seconds if isinstance(retry_after_seconds, int)
            and not isinstance(retry_after_seconds, bool)
            and 0 <= retry_after_seconds <= 86400 else None
        )

    def diagnostic_suffix(self) -> str:
        """Return numeric upstream metadata only, never raw broker response text."""
        details = []
        if self.http_status is not None:
            details.append(f"upstream HTTP {self.http_status}")
        if self.broker_code is not None:
            details.append(f"Exness error code {self.broker_code}")
        return f" ({', '.join(details)})." if details else "."


@dataclass(frozen=True)
class WorkerPrivateKeyMaterial:
    """Opaque private-key text retained only in the trusted Worker isolate."""
    material: str


def _b64url(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")


def _https_origin(value: str) -> str:
    parsed = urlsplit(value)
    try:
        port = parsed.port
    except ValueError:
        raise ValueError("Exness host contains an invalid port.") from None
    hostname = (parsed.hostname or "").rstrip(".").lower()
    official_domain = (
        hostname == "exness.com"
        or hostname.endswith(".exness.com")
        or hostname == "exness-api.com"
        or hostname.endswith(".exness-api.com")
    )
    if (
        parsed.scheme != "https"
        or not hostname
        or not official_domain
        or port not in (None, 443)
        or parsed.username
        or parsed.password
        or parsed.path not in ("", "/")
        or parsed.query
        or parsed.fragment
    ):
        raise ValueError("Expected an official Exness HTTPS origin without credentials, port, path, query or fragment.")
    return f"https://{hostname}"


def _load_private_key(value: str):
    """Load locally with cryptography, but defer signing to Web Crypto in Pyodide."""
    value = value.strip()
    if not value:
        raise ValueError("An Ed25519 private key is required.")
    try:
        import js
        is_worker_runtime = hasattr(js, "crypto") and hasattr(js.crypto, "subtle")
    except ImportError:
        is_worker_runtime = False

    if is_worker_runtime:
        from exness_api.webcrypto_signing import _extract_ed25519_material
        _extract_ed25519_material(value)  # Validate encoding before accepting config.
        return WorkerPrivateKeyMaterial(value)

    from cryptography.hazmat.primitives import serialization
    from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

    if value.startswith("-----BEGIN PRIVATE KEY-----"):
        key = serialization.load_pem_private_key(value.encode("utf-8"), password=None)
        if not isinstance(key, Ed25519PrivateKey):
            raise ValueError("Expected an Ed25519 private key.")
        return key
    if not re.fullmatch(r"[0-9a-fA-F]{128}", value):
        raise ValueError("Expected a 128-character Exness key or unencrypted PKCS#8 PEM.")
    raw = bytes.fromhex(value)
    key = Ed25519PrivateKey.from_private_bytes(raw[:32])
    public = key.public_key().public_bytes(
        serialization.Encoding.Raw, serialization.PublicFormat.Raw
    )
    if public != raw[32:]:
        raise ValueError("Private key public half does not match its seed.")
    return key


@dataclass(frozen=True)
class ExnessReadOnlyConfig:
    api_key: str
    private_key: object
    account_id: str
    discovery_base_url: str
    timeout_seconds: float = 15.0
    user_agent: str = "ISAAC-AI-Exness-ReadOnly/1.0"

    @classmethod
    def from_environment(cls) -> "ExnessReadOnlyConfig":
        api_key = os.environ.get("EXN_API_KEY", "").strip()
        private_text = os.environ.get("EXN_PRIVATE_KEY", "")
        account_id = os.environ.get("EXN_ACCOUNT_ID", "").strip()
        demo_account_id = os.environ.get("EXN_DEMO_ACCOUNT_ID", "").strip()
        gateway = os.environ.get("EXN_DISCOVERY_BASE_URL", "").strip()
        if not api_key or not private_text or not account_id or not demo_account_id or not gateway:
            raise ValueError("Missing required Exness DEMO backend environment configuration.")
        if account_id != demo_account_id:
            raise ValueError("EXN_ACCOUNT_ID must match EXN_DEMO_ACCOUNT_ID; live accounts are not permitted.")
        if not re.fullmatch(r"[1-9][0-9]{0,19}", account_id) or int(account_id) > 18446744073709551615:
            raise ValueError("EXN_ACCOUNT_ID must be a positive uint64 decimal string.")
        return cls(api_key, _load_private_key(private_text), account_id, _https_origin(gateway))


def signed_request_headers(
    api_key: str,
    private_key: object,
    method: str,
    path_with_query: str,
    body: bytes | None = None,
    idempotency_key: str = "",
    timestamp_ms: int | None = None,
) -> dict[str, str]:
    """Sign exact Exness request metadata for GET and mutation methods."""
    if isinstance(private_key, WorkerPrivateKeyMaterial):
        raise ExnessApiError("Worker signing is asynchronous; use the async Exness client.")
    method = method.upper() if isinstance(method, str) else ""
    if method not in {"GET", "POST", "PATCH", "DELETE"}:
        raise ValueError("Unsupported Exness request method.")
    if not isinstance(path_with_query, str) or not path_with_query.startswith("/") or "#" in path_with_query:
        raise ValueError("A request path beginning with / is required.")
    if method == "GET":
        if idempotency_key != "" or body not in (None, b""):
            raise ValueError("Signed GET requests require an empty body and idempotency key.")
    elif (not isinstance(idempotency_key, str)
          or not re.fullmatch(r"[A-Za-z0-9._~-]{5,128}", idempotency_key)):
        raise ValueError("Mutating requests require a valid idempotency key.")
    if body is not None and not isinstance(body, bytes):
        raise ValueError("Signed request body must be bytes or None.")
    raw_body = body or b""
    timestamp = timestamp_ms if timestamp_ms is not None else time.time_ns() // 1_000_000
    if not isinstance(timestamp, int) or timestamp <= 0:
        raise ValueError("Timestamp must be a positive Unix millisecond integer.")
    payload = json.dumps({
        "api_key": api_key,
        "idempotency_key": idempotency_key,
        "timestamp": timestamp,
        "sign_version": 1,
        "method": method,
        "path": path_with_query,
        "body_hash": _b64url(hashlib.sha256(raw_body).digest()),
    }, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    headers = {
        "User-Agent": "ISAAC-AI-Exness/1.0",
        "EXN-API-KEY": api_key,
        "EXN-IDEMPOTENCY-KEY": idempotency_key,
        "EXN-TIMESTAMP": str(timestamp),
        "EXN-SIGN-VERSION": "1",
        "EXN-DATA": _b64url(payload),
        "EXN-SIGN": _b64url(private_key.sign(payload)),
    }
    if body is not None:
        headers["Content-Type"] = "application/json"
    return headers


def signed_get_headers(api_key: str, private_key: object,
                       path_with_query: str, timestamp_ms: int | None = None) -> dict[str, str]:
    """Backward-compatible signed GET helper."""
    return signed_request_headers(
        api_key, private_key, "GET", path_with_query, None, "", timestamp_ms
    )


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def _https_transport(method: str, url: str, headers: dict[str, str],
                     body: bytes | None, timeout: float) -> bytes:
    request = urllib.request.Request(url, data=body, headers=headers, method=method)
    opener = urllib.request.build_opener(_NoRedirect())
    try:
        with opener.open(request, timeout=timeout) as response:
            if response.status < 200 or response.status >= 300:
                raise ExnessApiError(f"Exness returned HTTP {response.status}.")
            return response.read()
    except urllib.error.HTTPError as exc:
        raise ExnessApiError(f"Exness request failed with HTTP {exc.code}.") from None
    except (urllib.error.URLError, TimeoutError, OSError):
        raise ExnessApiError("Exness request failed or timed out; reconcile before retrying.") from None


class ExnessReadOnlyClient:
    """Discovers the account Access Point and reads account details only."""

    def __init__(self, config: ExnessReadOnlyConfig, transport: Transport = _https_transport):
        self.config = config
        self._transport = transport
        self._access_point: str | None = None

    def _get_json(self, host: str, path: str) -> dict:
        headers = signed_get_headers(self.config.api_key, self.config.private_key, path)
        try:
            raw = self._transport("GET", host + path, headers, None, self.config.timeout_seconds)
            value = json.loads(raw.decode("utf-8"))
        except ExnessApiError:
            raise
        except (UnicodeDecodeError, json.JSONDecodeError, TypeError):
            raise ExnessApiError("Exness returned an invalid JSON response.") from None
        if not isinstance(value, dict):
            raise ExnessApiError("Exness returned an unexpected response shape.")
        return value

    def discover_access_point(self) -> str:
        path = f"/v1/trading/access-point?account_id={self.config.account_id}"
        result = self._get_json(self.config.discovery_base_url, path)
        access_point = result.get("access_point")
        if (not isinstance(result.get("account_id"), str)
                or result.get("account_id") != self.config.account_id):
            raise ExnessApiError("Access Point discovery did not confirm the requested account ID.")
        if not isinstance(access_point, str):
            raise ExnessApiError("Access Point discovery did not return a valid host.")
        try:
            self._access_point = _https_origin(access_point)
        except ValueError:
            raise ExnessApiError("Access Point discovery returned an invalid HTTPS host.") from None
        return self._access_point

    def read_account(self) -> dict:
        host = self._access_point or self.discover_access_point()
        path = f"/v1/configuration/accounts/{self.config.account_id}/account"
        return self._get_json(host, path)
