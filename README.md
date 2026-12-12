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
- Strategy and risk modules are analysis primitives; they do not independently authorize a live order.
- Exness signed read-only and trading transport primitives exist.
- The execution journal persists intent and broker-operation correlation.
- A minimal authenticated backend status API is now included in `backend/`.
- The backend has **no order-placement route** and explicitly reports automated trading disabled.
- Broker account information does not independently prove DEMO mode. An operator must verify the account in Exness Personal Area and configure the matching `EXN_DEMO_ACCOUNT_ID` only in the trusted backend environment.
- Market data, economic-news clearance, approved maximum slippage, complete execution coordinator, broker reconciliation and Android-to-backend integration are not yet verified end-to-end.
- No orders are submitted by this status service. DEMO-only policy remains mandatory; live trading is not supported.

## Trusted backend setup
Use a private server or approved hosting environment. Do not deploy until you have reviewed the security requirements.

Install dependencies:
`python -m pip install -r backend/requirements.txt`

Required environment variables, configured only in the backend's secret manager:
- `ISAAC_BACKEND_BEARER_TOKEN`: a randomly generated secret with at least 32 characters.
  Generate one locally on the trusted server with `python -c "import secrets; print(secrets.token_urlsafe(48))"`. Store it in the server secret manager; do not paste it into chat or commit it.
- `EXN_API_KEY`: Exness API key.
- `EXN_PRIVATE_KEY`: Exness Ed25519 private key (PEM or supported Exness key format).
- `EXN_ACCOUNT_ID`: account ID used by the Exness API.
- `EXN_DEMO_ACCOUNT_ID`: same ID, only after the operator manually confirms it is a DEMO account in Exness Personal Area.
- `EXN_DISCOVERY_BASE_URL`: official Exness HTTPS discovery origin.

Run locally for development only:
`uvicorn backend.app:app --host 127.0.0.1 --port 8000`

The backend exposes `/health` and authenticated `/v1/status` only. It disables interactive API documentation and does not expose trading mutations. Production deployment must use HTTPS at a trusted reverse proxy, restrict network access, use managed secrets, and add monitoring/backup controls. Never put credentials in Android, GitHub source, chat, logs or screenshots.

A successful backend configuration check is not proof that the broker is reachable, that the account is DEMO, or that automated trading is ready.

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
3. Deploy the backend behind HTTPS with access controls.
4. Connect authenticated market data and independently sourced economic-news calendar data.
5. Agree and encode a maximum spread/slippage policy and the exact two-target allocation.
6. Complete and test the independent preflight/execution coordinator, including durable idempotency, ACK/event correlation, fill confirmation, SL/TP verification, close management and restart reconciliation.
7. Connect the Android dashboard to the authenticated backend without exposing secrets.
8. Test on the target Samsung device and keep live trading disabled.

Until every gate is independently verified, the correct system decision is **NO TRADE**.
