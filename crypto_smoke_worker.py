"""Isolated local-only test Worker for the Cloudflare Web Crypto signer.

This entrypoint is used only by backend/cloudflare_runtime_smoke.py with a
public RFC 8032 test vector. It is not referenced by the production Wrangler
configuration and never uses an Exness credential.
"""
from __future__ import annotations

from workers import WorkerEntrypoint, Response

from exness_api.read_only_client import _load_private_key
from exness_api.webcrypto_signing import async_signed_get_headers


# RFC 8032 Ed25519 test vector 1: deterministic public test material only.
_TEST_KEY = (
    "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"
    "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
)


class Default(WorkerEntrypoint):
    async def fetch(self, request):
        try:
            key = _load_private_key(_TEST_KEY)
            headers = await async_signed_get_headers(
                "isaac-runtime-smoke-public-test-key",
                key,
                "/v1/trading/access-point?account_id=123456",
                1770000000000,
            )
            if (
                headers.get("EXN-SIGN-VERSION") != "1"
                or len(headers.get("EXN-SIGN", "")) != 86
                or len(headers.get("EXN-DATA", "")) < 80
            ):
                raise ValueError("Unexpected signed header shape.")
            return Response("Ed25519 Web Crypto smoke test passed.")
        except Exception as error:
            # Report only the exception class; never expose key or payload material.
            return Response(f"Ed25519 Web Crypto smoke test failed ({type(error).__name__}).", {"status": 500})
