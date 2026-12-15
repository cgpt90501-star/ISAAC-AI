# Mutebi Isaac AI – The House (Android starter)

Owner: Mutebi Isaac  
Package: `com.mutebi.isaacai`

This repository contains the ISAAC-AI Android application, strategy/risk analysis foundations, Exness API adapters, and a separately deployable trusted-backend foundation.

## Android application
- Black-and-gold native Android/Jetpack Compose interface.
- Approved Trading Display and strategy/risk analysis foundations.
- The Android app does not contain Exness signing keys or broker API credentials.
- The trading display must show unavailable/not connected when trusted backend data is absent.

## Trading safety status
- Strategy and risk modules are analysis primitives; they do not independently authorize an order.
- Exness signed read-only and trading transport primitives exist.
- The execution journal persists intent and broker-operation correlation.
- The trusted backend exposes authenticated status and read-only market-data routes for instruments and candles.
- The backend has **no order-placement, position-management or trading-mutation route** and explicitly reports automated trading disabled.
- Broker account information does not independently prove DEMO mode. An operator must verify the account in Exness Personal Area and configure the matching `EXN_DEMO_ACCOUNT_ID` only in the trusted backend environment.
- The new read-only market-data endpoints are code-level integration only. They have not yet passed a Cloudflare runtime smoke test or a real Exness read-only connection test.
- Cloudflare-native signed Exness WebSocket transport now exists with tick/event validation, bounded reconnect, and mandatory fresh-snapshot reconciliation before strategy readiness. It has not yet been exercised inside the deployed Cloudflare runtime.
- Economic-calendar validation now requires a configured provider identity, fresh fetch timestamp, one hour of lookback, 24 hours of forward coverage, and EUR/USD high/medium-impact blackout checks. The authenticated provider adapter and /v1/news/clearance endpoint are present; a real provider URL/token and successful live response are still required.
- `backend/demo_preflight.py` now evaluates fresh account, instrument, quote, snapshot, news, session, spread, slippage, volume-step, risk, margin, SL/TP and position-conflict evidence; every required gate must pass.
- The Durable Object journal now binds protective SL/TP evidence and close confirmation to the exact filled position, including broker order IDs and prices. `backend/broker_reconciliation.py` verifies those proofs against fresh signed Exness trading snapshots. `backend/demo_execution_coordinator.py` now has disabled-by-default open and full-close orchestration; it is not wired to live preflight/stream callbacks or a public route, and no DEMO order has been submitted.
- The coordinator refuses the current 1:2/1:4 plan until a persistent target monitor can safely partial-close at 2R and retain the 4R runner. This prevents silently using only the first target.
- DEMO-only policy remains mandatory; live trading is not supported.

## Trusted backend setup
Use a private server or approved hosting environment. Do not deploy until you have reviewed the security requirements.

Install dependencies:
`python -m pip install -r backend/requirements.txt`

Configure the following in the **Production Worker runtime** under Cloudflare Workers & Pages → `isaac-ai-trusted-backend` → Settings → Variables and Secrets:

**Secrets (five; store as secrets, not plain variables):**
- `ISAAC_BACKEND_BEARER_TOKEN`: a randomly generated secret with at least 32 characters.
- `EXN_API_KEY`: Exness API key.
- `EXN_PRIVATE_KEY`: Exness Ed25519 private key (PEM or supported Exness key format).
- `EXN_ACCOUNT_ID`: account ID used by the Exness API.
- `EXN_DEMO_ACCOUNT_ID`: same ID, only after the operator manually confirms it is a DEMO account in Exness Personal Area.

**Plain-text runtime variable (one; not a secret):**
- `EXN_DISCOVERY_BASE_URL`: the Exness Trader API DNS-widget Gateway confirmed by Exness Support. The confirmed main host is `https://api.exness.com`; the confirmed alternative is `https://api.exness-api.com`. Use the exact host shown in the account's DNS widget if it differs.

Important: Cloudflare **Build variables** are not a substitute for Production **Worker runtime Variables and Secrets**. The application reads bindings from the running Worker's environment. Do not put private keys or bearer tokens in plain-text variables, build variables, GitHub source, Android, logs, screenshots or chat.

Generate the backend bearer token locally on a trusted device with:
`python -c "import secrets; print(secrets.token_urlsafe(48))"`
Store it directly as the Worker secret. Never paste it into chat or commit it.

For Cloudflare's Python Worker, the FastAPI routes read named bindings from the per-request ASGI `request.scope["env"]`, as supported by Cloudflare's ASGI integration. Local development without Worker bindings continues to use process environment variables.


Economic calendar provider bindings (needed before any strategy can pass the news gate):
- ECONOMIC_CALENDAR_URL: HTTPS endpoint returning the normalized JSON schema implemented in exness_api/economic_calendar.py.
- ECONOMIC_CALENDAR_TOKEN: provider bearer token, stored as a Cloudflare secret.
- ECONOMIC_CALENDAR_SOURCE: exact stable provider identifier expected in the payload.

The normalized payload must include source, fetched_at_ms, coverage_start_ms, coverage_end_ms, and events. Each event requires event_id, three-letter uppercase currency, impact (low, medium, or high), scheduled_at_ms, and title. The gate blocks EUR/USD high-impact events within 30 minutes and medium-impact events within 15 minutes. Stale, incomplete, mismatched, or malformed data produces no clearance. The endpoint does not enable orders.

Run locally for development only:
`uvicorn backend.app:app --host 127.0.0.1 --port 8000`

Authenticated GET endpoints:
- `/v1/status`
- `/v1/news/clearance` (requires the additional calendar bindings below)
- `/v1/market-data/instruments`
- `/v1/market-data/candles?instrument=EURUSD&timeframe=M15&from_time=2026-12-12T10:00:00Z&count=100&price_type=bid`

The candle endpoint validates the request and broker response, and refuses requests when the broker's candle limit is unavailable. The service disables interactive API documentation and exposes no trading mutations. Production deployment must use HTTPS and access controls.

A successful backend configuration check or Worker dry-run is not proof that the broker is reachable, that the account is DEMO, or that automated trading is ready.

## Tests
Run:
`python -m unittest discover -s strategy -p "test_*.py"`  
`python -m unittest discover -s execution -p "test_*.py"`  
`python -m unittest discover -s exness_api -p "test_*.py"`  
`python -m pip install -r backend/requirements.txt`  
`python -m unittest discover -s backend -p "test_*.py"`

## Android build
Use JDK 17 and Android SDK Platform 35. Run:
`gradle assembleDebug`

APK output:
`app/build/outputs/apk/debug/app-debug.apk`

The existing GitHub Actions workflow `Build ISAAC APK` builds the debug APK and uploads it as `ISAAC-APK` only when all required build and test steps succeed.

The same workflow also runs the strategy, execution, Exness adapter and trusted-backend test suites, Android unit tests/lint, Android instrumentation tests on a temporary CI emulator, and a Cloudflare Worker packaging dry-run. The emulator is used only to run tests in GitHub Actions; it is not included in the APK. A successful CI run does not deploy the Worker or prove a live Exness connection.

## Before enabling any automated DEMO orders
1. Manually verify the DEMO account ID in Exness Personal Area.
2. Configure API credentials and the account binding in a trusted secret manager.
3. Complete Cloudflare runtime validation and a controlled Exness read-only smoke test.
4. Configure and verify the authenticated normalized economic-news calendar provider using the three ECONOMIC_CALENDAR_* bindings.
5. Encode the approved maximum spread/slippage policy.
6. Complete and test the independent preflight/execution coordinator, including durable idempotency, ACK/event correlation, fill confirmation, SL/TP verification, close management and restart reconciliation.
7. Connect the Android dashboard to the authenticated backend without exposing secrets.
8. Test on the target Samsung device and keep live trading disabled.

Until every gate is independently verified, the correct system decision is **NO TRADE**.
