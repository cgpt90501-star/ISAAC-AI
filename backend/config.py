"""Fail-closed configuration for the ISAAC trusted backend.

Secrets are read only from the backend process environment. This module never
returns credential values in readiness reports or exception messages.
"""
from __future__ import annotations

import hmac
import os
import re
from dataclasses import dataclass
from urllib.parse import urlsplit

from exness_api.read_only_client import ExnessReadOnlyConfig, _load_private_key


_ACCOUNT_ID = re.compile(r"^[1-9][0-9]{0,19}$")
# Exness Support confirmed these DNS widget hostnames: main and alternative.
# Keep the exact documented hosts plus Exness-owned DNS-widget subdomains.
_OFFICIAL_GATEWAYS = {"api.exness.com", "api.exness-api.com"}


def _gateway_origin(value: str) -> str:
    """Validate and canonicalize the Trader API DNS-widget Gateway."""
    parsed = urlsplit(value.strip() if isinstance(value, str) else "")
    if (parsed.scheme.lower() != "https" or not parsed.hostname
            or parsed.username or parsed.password or parsed.path not in ("", "/")
            or parsed.query or parsed.fragment):
        raise ValueError("Expected the HTTPS Gateway host copied from the Exness DNS widget.")
    hostname = parsed.hostname.lower()
    # The two DNS widget hostnames were confirmed by Exness Support. Other
    # permitted hosts must be Exness-owned subdomains, never lookalike domains.
    if not (
        hostname in _OFFICIAL_GATEWAYS
        or hostname.endswith(".exness.com")
        or hostname.endswith(".exness-api.com")
    ):
        raise ValueError("The Exness Gateway must be an official Exness DNS-widget hostname.")
    try:
        port = parsed.port
    except ValueError:
        raise ValueError("The Exness Gateway port is invalid.") from None
    if port not in (None, 443):
        raise ValueError("The Exness Gateway must use the standard HTTPS port.")
    return f"https://{hostname}"


@dataclass(frozen=True)
class BackendConfig:
    api_token: str
    exness: ExnessReadOnlyConfig
    demo_account_verified: bool

    @classmethod
    def from_environment(cls, environ=None) -> "BackendConfig":
        env = os.environ if environ is None else environ
        worker_name = env.get("ISAAC_WORKER_NAME", "").strip().lower()
        worker_mode = env.get("ISAAC_WORKER_MODE", "").strip().upper()
        if not (
            (worker_name == "isaac-exness-diagnostics" and worker_mode == "READ_ONLY_DEMO_DIAGNOSTICS")
            or (worker_name == "isaac-ai-trusted-backend" and worker_mode == "TRUSTED_DEMO_EXECUTION")
        ):
            raise ValueError("Backend Worker identity or safety mode is not authorized.")
        # Both isolated Workers accept the same app-generated bearer value;
        # authorization and capabilities remain constrained by each Worker mode.
        token = env.get("ISAAC_APP_BEARER_TOKEN", "").strip()
        if len(token) < 32:
            raise ValueError("Backend bearer token is missing or too short.")
        if len(token) > 512 or any(ch.isspace() for ch in token):
            raise ValueError("Backend bearer token format is invalid.")

        exness = _read_exness_from_mapping(env)
        demo_id = env.get("EXN_DEMO_ACCOUNT_ID", "").strip()
        if not _ACCOUNT_ID.fullmatch(demo_id) or not hmac.compare_digest(demo_id, exness.account_id):
            raise ValueError("Operator-confirmed DEMO account binding is missing or mismatched.")
        return cls(token, exness, True)


def _read_exness_from_mapping(env):
    """Build the same validated config from a supplied mapping for unit tests."""
    api_key = env.get("EXN_API_KEY", "").strip()
    private_text = env.get("EXN_PRIVATE_KEY", "")
    account_id = env.get("EXN_ACCOUNT_ID", "").strip()
    gateway = env.get("EXN_DISCOVERY_BASE_URL", "").strip()
    if not api_key or not private_text or not account_id or not gateway:
        raise ValueError("Exness backend credentials or account configuration are missing.")
    if not _ACCOUNT_ID.fullmatch(account_id) or int(account_id) > 18446744073709551615:
        raise ValueError("Exness account ID format is invalid.")
    return ExnessReadOnlyConfig(
        api_key=api_key,
        private_key=_load_private_key(private_text),
        account_id=account_id,
        discovery_base_url=_gateway_origin(gateway),
    )
