"""Ed25519 request signing through Cloudflare's native Web Crypto API.

Only used by the async read-only backend inside Python Workers. Local CPython
continues to use the audited cryptography implementation. No key material is
logged, exported, or returned from this module.
"""
from __future__ import annotations

import base64
import hashlib
import json
import re
import time

from exness_api.read_only_client import (
    ExnessApiError,
    WorkerPrivateKeyMaterial,
    signed_get_headers,
)


_PKCS8_ED25519_PREFIX = bytes.fromhex("302e020100300506032b657004220420")


def _extract_ed25519_material(value: str) -> tuple[bytes, bytes | None]:
    """Return a 32-byte Ed25519 seed and optional public half."""
    if not isinstance(value, str):
        raise ValueError("Ed25519 private key material is invalid.")
    value = value.strip()
    if re.fullmatch(r"[0-9a-fA-F]{128}", value):
        raw = bytes.fromhex(value)
        return raw[:32], raw[32:]
    if not value.startswith("-----BEGIN PRIVATE KEY-----") or not value.endswith(
        "-----END PRIVATE KEY-----"
    ):
        raise ValueError("Expected an Exness hex key or unencrypted Ed25519 PKCS#8 PEM.")
    body = value.removeprefix("-----BEGIN PRIVATE KEY-----").removesuffix(
        "-----END PRIVATE KEY-----"
    )
    try:
        der = base64.b64decode(re.sub(r"\s+", "", body), validate=True)
    except (ValueError, base64.binascii.Error):
        raise ValueError("Ed25519 PKCS#8 key encoding is invalid.") from None
    if len(der) != len(_PKCS8_ED25519_PREFIX) + 32 or not der.startswith(
        _PKCS8_ED25519_PREFIX
    ):
        raise ValueError("Expected an unencrypted Ed25519 PKCS#8 private key.")
    return der[-32:], None


async def _webcrypto_sign(seed: bytes, payload: bytes, public_half: bytes | None) -> bytes:
    """Sign using Workers Web Crypto; verify Exness hex key's public half."""
    try:
        from js import Uint8Array, crypto
        from pyodide.ffi import to_js
    except ImportError:
        raise ExnessApiError("Cloudflare Web Crypto is unavailable in this runtime.") from None

    private_der = _PKCS8_ED25519_PREFIX + seed
    stage = "import-private-key"
    try:
        private_key = await crypto.subtle.importKey(
            "pkcs8",
            Uint8Array.new(to_js(list(private_der))),
            {"name": "Ed25519"},
            False,
            to_js(["sign"]),
        )
        stage = "sign-payload"
        signature_buffer = await crypto.subtle.sign(
            {"name": "Ed25519"},
            private_key,
            Uint8Array.new(to_js(list(payload))),
        )
        stage = "read-signature"
        signature = bytes(Uint8Array.new(signature_buffer).to_py())
        if len(signature) != 64:
            raise ValueError("Unexpected Ed25519 signature length.")
        if public_half is not None:
            stage = "import-public-key"
            public_key = await crypto.subtle.importKey(
                "raw",
                Uint8Array.new(to_js(list(public_half))),
                {"name": "Ed25519"},
                False,
                to_js(["verify"]),
            )
            stage = "verify-signature"
            valid = await crypto.subtle.verify(
                {"name": "Ed25519"},
                public_key,
                Uint8Array.new(to_js(list(signature))),
                Uint8Array.new(to_js(list(payload))),
            )
            if valid is not True:
                raise ValueError("Exness key public half does not match its private seed.")
        return signature
    except Exception as error:
        # Web Crypto DOMException messages describe the operation, not the key bytes.
        detail = str(getattr(error, "message", "") or type(error).__name__)
        detail = re.sub(r"[^A-Za-z0-9 _-]", "", detail)[:120]
        raise ExnessApiError(
            f"Ed25519 request signing failed at {stage} ({detail}); request was not sent."
        ) from None


async def async_signed_request_headers(
    api_key: str,
    private_key: object,
    method: str,
    path_with_query: str,
    body: bytes | None = None,
    idempotency_key: str = "",
    timestamp_ms: int | None = None,
) -> dict[str, str]:
    """Create signed Exness headers for reads and mutations in Workers or CPython."""
    from exness_api.read_only_client import signed_request_headers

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
    if not isinstance(private_key, WorkerPrivateKeyMaterial):
        return signed_request_headers(
            api_key, private_key, method, path_with_query, body,
            idempotency_key, timestamp_ms,
        )

    timestamp = timestamp_ms if timestamp_ms is not None else time.time_ns() // 1_000_000
    if not isinstance(timestamp, int) or timestamp <= 0:
        raise ValueError("Timestamp must be a positive Unix millisecond integer.")
    raw_body = body or b""
    payload = json.dumps(
        {
            "api_key": api_key,
            "idempotency_key": idempotency_key,
            "timestamp": timestamp,
            "sign_version": 1,
            "method": method,
            "path": path_with_query,
            "body_hash": base64.urlsafe_b64encode(hashlib.sha256(raw_body).digest())
            .decode("ascii").rstrip("="),
        },
        separators=(",", ":"),
        ensure_ascii=False,
    ).encode("utf-8")
    seed, public_half = _extract_ed25519_material(private_key.material)
    signature = await _webcrypto_sign(seed, payload, public_half)
    headers = {
        "User-Agent": "ISAAC-AI-Exness/1.0",
        "EXN-API-KEY": api_key,
        "EXN-IDEMPOTENCY-KEY": idempotency_key,
        "EXN-TIMESTAMP": str(timestamp),
        "EXN-SIGN-VERSION": "1",
        "EXN-DATA": base64.urlsafe_b64encode(payload).decode("ascii").rstrip("="),
        "EXN-SIGN": base64.urlsafe_b64encode(signature).decode("ascii").rstrip("="),
    }
    if body is not None:
        headers["Content-Type"] = "application/json"
    return headers


async def async_signed_get_headers(
    api_key: str,
    private_key: object,
    path_with_query: str,
    timestamp_ms: int | None = None,
) -> dict[str, str]:
    """Backward-compatible async signed GET helper."""
    return await async_signed_request_headers(
        api_key, private_key, "GET", path_with_query, None, "", timestamp_ms
    )
