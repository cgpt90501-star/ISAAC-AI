# Cloudflare Runtime Assessment — ISAAC-AI

Assessment date: 2026-12-12  
Repository: `cgpt90501-star/ISAAC-AI`  
Approved branch: `isaac-reliable-agent-dev-2026-12-09`

## Decision

Cloudflare Workers Free remains a **candidate for a carefully adapted backend**, not yet an approved host for unattended automated trading. The current CI dry-run is not proof that the service has been deployed or that its routes work against Exness.

The backend remains fail-closed. It has no order-placement, position-management or other trading-mutation route. Automated trading remains disabled.

## Current code

1. `cloudflare_worker/worker.py` exposes the existing FastAPI app through Cloudflare's ASGI entrypoint.
2. `backend/app.py` exposes `/health`, authenticated `/v1/status`, authenticated read-only `/v1/market-data/instruments`, and authenticated read-only `/v1/market-data/candles`.
3. The two market-data routes create a fresh async Exness client for each request. They return instrument metadata or validated candle data only. They do not place orders or publish strategy signals.
4. Cloudflare bindings are read from the per-request ASGI `request.scope["env"]`, following Cloudflare's FastAPI example which accesses `request.scope["env"]`. Only the six named backend/Exness secrets are copied into the validated configuration mapping. Local development continues to use process environment variables.
5. `exness_api/async_read_only_client.py` reuses the existing Ed25519 GET signing and HTTPS-origin validation. Its default transport uses `httpx.AsyncClient` with redirects disabled and environment proxy trust disabled.
6. `exness_api/async_market_data.py` adds async instrument list, instrument conditions and candle reads, reusing the synchronous adapter's validation rules for instruments, candle limits, timestamps, OHLC values and volume.
7. Unit tests cover request validation, malformed broker data, broker candle limits, auth boundaries, Cloudflare environment binding allowlisting and the absence of mutation routes. `backend/test_cloudflare_asgi_scope.py` additionally injects fake bindings into the real FastAPI ASGI app and checks `/health` and authenticated `/v1/status`. This validates the ASGI scope adapter, but it is still a simulated ASGI test—not execution inside the Cloudflare workerd/Pyodide runtime and not a real Exness connection.
8. `exness_api/stream_client.py` still uses a conventional Python WebSocket client. No Cloudflare-native persistent stream adapter or Durable Object reconciliation service exists.
9. No end-to-end strategy-to-execution coordinator exists. The backend does not currently submit, modify or close orders.

## What CI dry-run proves

The existing Cloudflare compatibility job runs:

```sh
uv sync --all-groups
uv run pywrangler deploy --dry-run
```

A successful run verifies dependency resolution and Worker packaging. It does not prove production deployment, runtime route behavior, secret binding configuration, Exness authentication, market-data correctness or order management.

## Cloudflare platform constraints

- Cloudflare documents FastAPI/ASGI support in Python Workers.
- Cloudflare's FastAPI example shows the ASGI request environment available at `request.scope["env"]`; this is the access pattern used by the new backend configuration adapter.
- Cloudflare documents Python Workers as Pyodide running inside a V8 isolate.
- Workers Free is event-driven, not a conventional always-running Python server. CPU, request, storage and connection limits must be designed around.
- WebSocket connection interruption, Worker restarts and uncertain broker responses require reconnect and fresh REST snapshot reconciliation.
- A successful dry-run is not a live Cloudflare runtime test.

Official references:
- https://developers.cloudflare.com/workers/languages/python/packages/fastapi/
- https://developers.cloudflare.com/workers/languages/python/basics/
- https://developers.cloudflare.com/workers/runtime-apis/bindings/
- https://developers.cloudflare.com/workers/configuration/secrets/
- https://developers.cloudflare.com/workers/languages/python/how-python-workers-work/

## Remaining engineering path

1. Run the updated existing CI workflow and fix any test or packaging failures.
2. Run the Worker locally with `uv run pywrangler dev` (Cloudflare documents this as the local Python Worker command) and test health/status/market-data route behavior using fake bindings and a mocked Exness transport. Do not include real secrets in CI. The ASGI-scope unit test is not a substitute for this workerd/Pyodide runtime check.
3. After the user securely configures Cloudflare secrets, perform a controlled read-only Exness discovery/account and market-data smoke test. This requires user action and must not be simulated.
4. Prototype Cloudflare-native persistent broker stream handling and state reconciliation; do not assume the existing synchronous WebSocket client works in Workers.
5. Complete trusted economic-news clearance, execution-price freshness and the approved maximum adverse slippage gate. Missing evidence must remain NO TRADE.
6. Build the independent execution coordinator around the existing journal and signed DEMO-only client, with idempotency, operation ACK/event correlation, fill and SL/TP confirmation, position management and restart recovery.
7. Keep all order mutations unavailable until the complete system passes isolated DEMO end-to-end testing.
8. Connect the Android display to authenticated backend data and verify it on the user's Samsung device.

## Non-negotiable constraints

- Continue only on `isaac-reliable-agent-dev-2026-12-09` and the existing `Build ISAAC APK` workflow.
- Preserve the existing Android app and its working features.
- No paid hosting, subscription, payment card or unexpected charge.
- Never place API keys, private signing keys or bearer tokens in source control, the APK, logs, screenshots or chat.
- No fabricated market data, signals, positions, fills, balances or performance.
- Live-account execution remains prohibited. Until every DEMO safety gate is independently verified, the correct decision is **NO TRADE**.
