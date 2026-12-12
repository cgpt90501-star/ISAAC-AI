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
- Economic-news clearance, approved maximum slippage, complete execution coordinator, broker reconciliation and Android-to-backend integration are not yet verified end-to-end.
- DEMO-only policy remains mandatory; live trading is not supported.

## Trusted backend setup
Use a private server or approved hosting environment. Do not deploy until you have reviewed the security requirements.

Install dependencies:
`python -m pip install -r backend/requirements.txt`

Required secrets, configured only in the backend secret manager / Cloudflare Worker secrets:
- `ISAAC_BACKEND_BEARER_TOKEN`: a randomly generated secret with at least 32 characters.
- `EXN_API_KEY`: Exness API key.
- `EXN_PRIVATE_KEY`: Exness Ed25519 private key (PEM or supported Exness key format).
- `EXN_ACCOUNT_ID`: account ID used by the Exness API.
- `EXN_DEMO_ACCOUNT_ID`: same ID, only after the operator manually confirms it is a DEMO account in Exness Personal Area.
- `EXN_DISCOVERY_BASE_URL`: official Exness HTTPS discovery origin.

Generate the backend bearer token locally on a trusted device with:
`python -c "import secrets; print(secrets.token_urlsafe(48))"`
Store it directly in the secret manager. Never paste it into chat or commit it. Do not place any of these secrets in Wrangler `vars`, GitHub source, Android, logs or screenshots.

For Cloudflare's Python Worker, the FastAPI routes read the named secret bindings from the per-request ASGI `request.scope["env"]`. Local development without a Worker binding continues to use process environment variables.

Run locally for development only:
`uvicorn backend.app:app --host 127.0.0.1 --port 8000`

Authenticated GET endpoints:
- `/v1/status`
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

## Before enabling any automated DEMO orders
1. Manually verify the DEMO account ID in Exness Personal Area.
2. Configure API credentials and the account binding in a trusted secret manager.
3. Complete Cloudflare runtime validation and a controlled Exness read-only smoke test.
4. Connect independently sourced economic-news calendar data.
5. Encode the approved maximum spread/slippage policy.
6. Complete and test the independent preflight/execution coordinator, including durable idempotency, ACK/event correlation, fill confirmation, SL/TP verification, close management and restart reconciliation.
7. Connect the Android dashboard to the authenticated backend without exposing secrets.
8. Test on the target Samsung device and keep live trading disabled.

Until every gate is independently verified, the correct system decision is **NO TRADE**.
