"""Fail-closed configuration for the ISAAC trusted backend.

Secrets are read only from the backend process environment. This module never
returns credential values in readiness reports or exception messages.
"""
from __future__ import annotations

import hmac
import os
import re
from dataclasses import dataclass

from exness_api.read_only_client import ExnessReadOnlyConfig


_ACCOUNT_ID = re.compile(r"^[1-9][0-9]{0,19}$")


@dataclass(frozen=True)
class BackendConfig:
    api_token: str
    exness: ExnessReadOnlyConfig
    demo_account_verified: bool

    @classmethod
    def from_environment(cls, environ=None) -> "BackendConfig":
        env = os.environ if environ is None else environ
        token = env.get("ISAAC_BACKEND_BEARER_TOKEN", "").strip()
        if len(token) < 32:
            raise ValueError("Backend bearer token is missing or too short.")
        if len(token) > 512 or any(ch.isspace() for ch in token):
            raise ValueError("Backend bearer token format is invalid.")

        # Reuse the existing strict Exness key, URL and account validation.
        # The caller's explicit DEMO binding must match the account ID exactly.
        exness = ExnessReadOnlyConfig.from_environment() if environ is None else _read_exness_from_mapping(env)
        demo_id = env.get("EXN_DEMO_ACCOUNT_ID", "").strip()
        if not _ACCOUNT_ID.fullmatch(demo_id) or not hmac.compare_digest(demo_id, exness.account_id):
            raise ValueError("Operator-confirmed DEMO account binding is missing or mismatched.")
        return cls(token, exness, True)


def _read_exness_from_mapping(env):
    """Build the same validated config from a supplied mapping for unit tests."""
    from exness_api.read_only_client import _https_origin, _load_private_key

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
        discovery_base_url=_https_origin(gateway),
    )
