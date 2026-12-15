# Cloudflare Runtime and DEMO Execution Assessment — ISAAC-AI

Assessment date: 2026-12-15  
Repository: `cgpt90501-star/ISAAC-AI`  
Approved branch: `isaac-reliable-agent-dev-2026-12-09`  
Android workflow: existing `Build ISAAC APK` workflow (do not create a replacement)

## Decision

**NO AUTOMATED EXECUTION. DEMO ONLY.**

The deployed backend configuration and journal readiness have previously been confirmed by the operator's `/health` response. That confirms configuration and journal binding readiness at that time; it does not establish broker connectivity, fresh market data, trading permission, order acceptance, fills, position protection, or successful position management.

The current backend intentionally exposes no order-placement, position-management, or other trading-mutation HTTP route. Do not enable automatic order placement until the complete lifecycle described below is implemented and independently verified against an Exness DEMO account.

## Actual repository entry points and read-only API

- The Cloudflare Worker entry point is the repository-root `worker.py`, which exports the ASGI app through the Worker entrypoint. There is no `cloudflare_worker/worker.py` entry point in the current layout.
- `backend/app.py` exposes:
  - `GET /health` (non-authenticated, configuration/journal readiness only);
  - authenticated `GET /v1/status`;
  - authenticated read-only account verification at `GET /v1/account/verification`;
  - authenticated read-only account/positions/orders snapshot at `GET /v1/trading/snapshot`;
  - authenticated read-only economic-calendar clearance at `GET /v1/news/clearance`;
  - authenticated read-only instrument list and instrument trading conditions;
  - authenticated read-only candle data.
- `/v1/status` deliberately reports broker, market-data, news-clearance and execution-preflight readiness as false until those checks are actually completed. It reports automated trading as disabled.
- The account verification route requires the broker response to identify the configured account and explicitly confirm `is_demo == true`. An operator-supplied account allowlist is not accepted as broker proof.
- The trading snapshot is read-only. None of these routes submits or modifies an order.

## Runtime configuration and journal

- `backend/app.py` reads explicitly allowlisted bindings from ASGI `request.scope["env"]` and, where available, the Cloudflare Python Worker `workers.env` object. Local development falls back to process environment variables.
- Required backend/Exness runtime bindings are validated by `backend/config.py`. The DEMO account binding must match the configured Exness account ID. Secret values are never returned by readiness responses.
- The Cloudflare Durable Object binding is `ISAAC_EXECUTION_JOURNAL`, with class `IsaacExecutionJournal` and the existing SQLite migration. `_journal_ready` probes its health method.
- The operator previously reported a successful `/health` result with `status: configured` and `journal_ready: true`. Do not ask the operator to recreate these bindings without fresh evidence of a regression.
- Exness API product eligibility is a separate gate: a configured Worker and valid-looking credentials do not prove that a Standard MetaTrader account is eligible for the Public Trader API. See the account/API product eligibility section below.
- A ready journal is not evidence that the execution coordinator is connected to it end-to-end.

## Implemented safety components (not yet integrated)

1. `exness_api/async_read_only_client.py` performs signed Ed25519 GET requests and validates the HTTPS Exness gateway origin.
2. `exness_api/async_market_data.py` validates instrument metadata, instrument conditions and candle responses.
3. `backend/calendar_client.py` provides public/custom calendar handling with freshness and coverage checks. A calendar clearance response is evidence for the checked interval only.
4. `backend/demo_preflight.py` evaluates evidence for DEMO identity and permissions, symbol conditions, fresh quote, market/news/session state, strategy, risk, margin, volume step, spread, slippage, stop-loss/take-profit and conflicting positions. Missing or stale evidence must fail closed.
5. `backend/demo_execution_coordinator.py` contains an injectable, disabled-by-default EURUSD DEMO lifecycle coordinator. It requires trusted preflight, durable intent/acknowledgement/fill evidence, a correlated transaction event, position-bound protection proof and broker reconciliation.
6. `exness_api/async_trading_client.py` contains signed trading mutation operations, but they are not exposed through the FastAPI app. The adapter's accepted-operation acknowledgement is not proof of a fill.
7. `backend/broker_reconciliation.py` verifies a fresh signed snapshot, the exact open position and its active SL/TP order evidence, or confirms that a position is absent after a close.
8. `backend/cloudflare_journal.py` implements durable intent/event and risk-ledger operations. A journal class existing and passing its health probe does not by itself connect it to live execution orchestration.
9. `exness_api/cloudflare_stream_client.py` provides a Cloudflare fetch-Upgrade/Pyodide callback transport with bounded reconnect and snapshot-reconciliation callbacks. Its injectable tests do not establish compatibility with the live Exness stream protocol.

## Account/API product eligibility gate

The Exness API Help Center states that Exness API access is for eligible Exness trading accounts and that standard MetaTrader accounts cannot connect to this API. Therefore, an Exness Standard MT4/MT5 account must not be assumed compatible with this Trader API integration. Before implementation can progress to broker operations, verify in Exness Key Management that the user's exact account is eligible for the Public Trader API and that its API key has the required scopes. If the account is a standard MetaTrader account that is not API-eligible, this integration cannot execute against it; do not attempt to work around that restriction or expose order routes. A supported account/API product or a separately verified MT5 integration would be required.

The current adapter's REST open/close paths match the documented Trader API operation paths, but this is only protocol-level source inspection. The Exness API documents that mutations return an asynchronous ACK and that final results must be correlated through Server Events or operation status. The stream is not a durable event log; reconnect requires a new subscription and fresh snapshot reconciliation. These rules reinforce the requirement to keep execution disabled until the live Worker transport and full lifecycle are verified.

## Verified CI evidence

The existing branch head is `fda404488dfdbc31bcae3adb1ecc261f410d0872`. Existing workflow run #942, run ID `49523501627`, completed the Android build/test and Cloudflare Worker packaging/smoke jobs successfully on the approved branch using the existing `Build ISAAC APK` workflow (workflow ID `429425571`).

The workflow uploaded the `ISAAC-APK` artifact (artifact ID `16871640997`, 14,053,651 bytes) and Android display-test and lint/unit-test reports. The CI run included Android strategy/risk and execution-safety tests, Exness signed read-only adapter tests, backend security tests, lint, unit tests, display instrumentation tests, APK packaging, and a Cloudflare Python Worker dry-run/workerd smoke test.

This evidence establishes that the tested source built and the CI checks passed. It does **not** establish a production Cloudflare deployment test, live Exness authentication, actual DEMO account permissions, signed real-time streaming, order submission, broker fill, position-bound protection, or a complete trade lifecycle. CI test environments are not bundled into the APK.

## Exact remaining engineering gates

The following items are still required before any order-mutation route may be added or enabled:

1. **Real broker read-only verification:** from the deployed Worker, verify signed Exness account identity, explicit DEMO mode, account trading permissions, instrument metadata/conditions, fresh candles/quotes and current trading snapshot. Do not copy secrets into source control, APK, logs or chat.
2. **Runtime stream verification:** execute the Cloudflare-native stream transport in the actual Worker runtime and validate the official Exness stream handshake, signed subscription, tick/event schemas, disconnect handling, bounded reconnect and fresh REST snapshot reconciliation. Unit fakes are insufficient.
3. **Trusted evidence assembly:** implement one concrete provider that obtains and timestamps every required preflight input from trusted broker/calendar/strategy/risk sources. Do not accept client-supplied evidence as authorization.
4. **Durable execution orchestration:** connect the coordinator to the real Durable Object journal, with atomic/idempotent intent transitions, transaction-event correlation, uncertain-submission recovery and restart-safe state restoration. Never blindly retry an uncertain order submission.
5. **Position management:** implement and test broker-confirmed monitoring for the strategy's 1:2 partial close and 4R runner, broker-valid partial volume, safe stop updates, full close, and durable daily/weekly risk-ledger recovery. A strategy target alone must never trigger a mutation without fresh broker state and all gates.
6. **Independent DEMO lifecycle proof:** in an isolated DEMO account, verify preflight rejection cases and a controlled complete open → broker acknowledgement → correlated fill → exact position identification → broker-confirmed SL/TP protection → partial/runner management → confirmed close → durable risk outcome. Include timeout, duplicate, restart, stale-data, malformed-event and broker-disconnect tests.
7. **Only after all above:** expose narrowly scoped authenticated DEMO-only mutation routes, default disabled, with explicit server-side account-mode enforcement and idempotency. Keep live accounts prohibited.

Until these gates pass, the correct behavior is **NO TRADE**. Do not claim the automated trading system is finished or ready based only on a green build or a configured Worker.

## Platform and cost constraints

- Keep the existing Cloudflare Worker and its current bindings; do not create duplicate Workers or duplicate journal namespaces.
- Keep the existing Android repository, branch and `Build ISAAC APK` workflow.
- Do not introduce paid hosting, subscriptions, payment-card requirements or unexpected charges.
- Workers are event-driven and may restart. Execution correctness must not depend on an in-memory task surviving.
- Never place API keys, private signing keys or bearer tokens in source control, the APK, logs, screenshots or chat.

## Official Cloudflare references

- https://developers.cloudflare.com/workers/languages/python/packages/fastapi/
- https://developers.cloudflare.com/workers/languages/python/basics/
- https://developers.cloudflare.com/workers/runtime-apis/bindings/
- https://developers.cloudflare.com/workers/configuration/secrets/
- https://developers.cloudflare.com/workers/languages/python/how-python-workers-work/
