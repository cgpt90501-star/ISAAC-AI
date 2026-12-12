# Cloudflare Runtime Assessment — ISAAC-AI

Assessment date: 2026-12-12  
Repository: `cgpt90501-star/ISAAC-AI`  
Approved branch: `isaac-reliable-agent-dev-2026-12-09`

## Decision

Cloudflare Workers Free remains a **candidate for a carefully adapted backend**, but the current Python Worker dry-run is not proof that the existing Exness service can run there, and it is not approval to deploy automated trading.

The current service must remain fail-closed. No Cloudflare deployment, broker order route, or automated trading enablement is authorized by this assessment.

## What the successful CI dry-run proves

The existing `cloudflare-worker-compatibility` job runs:

```sh
uv sync --all-groups
uv run pywrangler deploy --dry-run
```

A successful run verifies that the current Python Worker project can be dependency-resolved and packaged by the dry-run tool. It does **not** prove that the Worker has been deployed, that its routes run correctly in Cloudflare production, that Exness credentials work, or that market data and order management are operational.

## Concrete compatibility gaps in the current code

1. `cloudflare_worker/worker.py` imports the FastAPI status app only. The app exposes `/health` and authenticated `/v1/status`; it deliberately has no order route and reports broker, market data, news clearance, execution preflight and automated trading as unavailable/disabled.
2. The original synchronous Exness REST transport in `exness_api/read_only_client.py` still uses `urllib.request`; it is not the Cloudflare candidate transport.
3. An alternative `exness_api/async_read_only_client.py` now exists. It reuses the existing Ed25519 GET-signing and HTTPS-origin validation, and exposes access-point discovery plus account reads only. Its default transport uses `httpx.AsyncClient` with redirects disabled and environment proxy trust disabled. The Cloudflare project declares `httpx>=0.27,<1`.
4. Unit tests cover signed GET discovery/account reads, invalid access-point and JSON rejection, absence of order methods, redirect handling, timeout configuration, and sanitized HTTP/network errors. These tests run in CI; they are mocked/unit tests, not a live Cloudflare runtime test or a call to Exness.
5. `exness_api/stream_client.py` still defaults to `websocket-client`, a conventional Python socket client. It must not be assumed to work in the Python Workers runtime. No Cloudflare-native WebSocket/Durable Object adapter exists yet.
6. The present Worker still imports only the FastAPI status app. It does not instantiate either Exness client, the strategy engine, execution journal, or a coordinator. No end-to-end data-to-decision-to-broker lifecycle exists in the deployed app.

## Cloudflare platform facts relevant to the design

- Cloudflare documents FastAPI/ASGI support in Python Workers.
- The Workers Free plan lists a 10 ms CPU limit per ordinary Worker request and 100,000 requests per day. This is not a conventional always-running Python server.
- Durable Objects are available on Workers Free; Free uses SQLite-backed Durable Objects and has a 5 GB total Durable Objects storage allowance per account.
- The Durable Objects limits page lists 30 seconds of CPU per request by default and up to six simultaneous outgoing connections per request.
- Cloudflare documents outbound WebSocket clients and Durable Object WebSocket support. Active outbound connections can keep a Durable Object alive, but the outbound-connection keep-alive allowance is limited to 15 minutes per connection. Reconnect and reconciliation therefore remain mandatory.
- Cron and Durable Object alarm invocations have a 15-minute wall-time limit. This does not make a Worker a permanent process.

Official references:
- https://developers.cloudflare.com/workers/languages/python/packages/fastapi/
- https://developers.cloudflare.com/workers/platform/limits/
- https://developers.cloudflare.com/durable-objects/platform/limits/
- https://developers.cloudflare.com/workers/examples/websockets/
- https://developers.cloudflare.com/workers/best-practices/

## Proposed safe adaptation path

1. Keep the Python FastAPI Worker limited to authenticated app/status endpoints until runtime smoke tests pass.
2. Validate the async HTTPX adapter against Cloudflare's actual local/runtime execution environment, then perform a controlled read-only Exness discovery/account smoke test only after credentials are securely configured. The existing CI dry-run and mocked tests are not substitutes for either check.
3. Prototype a Durable Object for persistent state and broker WebSocket handling using the Workers WebSocket APIs. Do not use the current synchronous `websocket-client` transport there.
4. Store only non-secret execution state in Durable Object SQLite. Keep signing material in Cloudflare secrets; never commit credentials or put them in Android.
5. On every socket reconnect, missed event, runtime restart or uncertain response, pause strategy and obtain a fresh validated Exness REST snapshot before resuming.
6. Build and test a complete read-only market-data path first: discovery, account binding, instrument conditions, M15/H1/H4 candles, tick freshness, spread and data-quality gates.
7. Add a trusted economic-news clearance source and execution-price/slippage validation. Unknown or stale evidence must remain NO TRADE.
8. Only after all read-only gates work, implement the journal-to-broker execution coordinator, two equal TP legs subject to broker volume rules, ACK/event correlation, fill and SL/TP confirmation, position management and restart recovery.
9. Keep the order route disabled until isolated DEMO-only end-to-end tests pass. Live-account execution remains prohibited.

## Non-negotiable project constraints

- Continue only on `isaac-reliable-agent-dev-2026-12-09` and the existing `Build ISAAC APK` workflow.
- Preserve the existing Android app and its working features.
- No paid hosting, subscription, payment card or unexpected charge. Stop and ask before any payment step.
- Never put API keys, private signing keys or bearer tokens in source control, the APK, logs, screenshots or chat.
- No fabricated market data, signals, positions, fills, balances or performance.
- Until all required evidence is independently verified, the only safe execution decision is **NO TRADE**.
