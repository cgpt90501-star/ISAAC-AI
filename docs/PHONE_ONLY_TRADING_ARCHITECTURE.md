# ISAAC-AI — Phone-Only Trading Architecture Decision

**Owner:** Mutebi Isaac  
**Decision date:** 11 December 2026  
**Repository:** `cgpt90501-star/ISAAC-AI`  
**Branch:** `isaac-reliable-agent-dev-2026-12-09`  
**Status:** Governing architecture direction; implementation and broker eligibility checks still required.

## 1. Decision

The existing ISAAC-AI Trading Display and trading system must be developed to operate from the user's Android phone without requiring a laptop, desktop computer, paid VPS, or user-managed remote server.

This is a hard product requirement. The phone hosts the strategy engine, risk engine, execution coordinator, broker connection, monitoring, and user interface. The app must not silently depend on a external trading terminal or a cloud process to keep trading.

Target device for initial optimization: Samsung Galaxy A10s, Android 11, 4 GB RAM. The app must degrade safely on low memory, weak connectivity, thermal pressure, battery saver, process death, or loss of network.

## 2. Important platform facts

### 2.2 Exness now documents a direct Trading API

Exness documents a Trading API with REST operations for account/order workflows and WebSocket market-data streaming. It describes programmatic order placement, modification, cancellation, account/position monitoring, candles and automated SL/TP workflows.

Official references:
- https://get.exness.help/hc/en-us/articles/27866287512476-Exness-API
- https://www.exness-api.com/trading/get-started

This is a promising route for a phone-native robot because the Android app can connect directly to a supported broker API without a user-operated VPS.

### 2.3 Exness account and API eligibility is a blocking check

API access depends on account eligibility, account standing, region, and current onboarding rules. Verify eligibility directly through current official Exness documentation and the user Personal Area before implementation depends on it. Do not ask the user to change, close, or fund an account as a shortcut. API identifiers and private signing keys must never be requested in chat or committed to GitHub.

Official eligibility and key-scope references:
- https://get.exness.help/hc/en-us/articles/27866287512476-Exness-API
- https://www.exness-api.com/authentication/api-key-and-host-setup

## 3. Architecture

### 3.1 Phone-resident components

Extend the existing ISAAC-AI architecture in place. Do not create a second app or duplicate Eyes/Brain/Hands systems.

- **Trading Display:** existing dashboard, account status, market chart/visualization, strategy state, risk state, open positions, trade history and controls.
- **Market Data Adapter:** authenticated, broker-supported streaming and historical data; validates symbol, timestamps, precision, spread and completeness.
- **Strategy Engine:** deterministic, closed-candle calculations. Strategy modules remain independent and cannot bypass the common risk gate.
- **Risk Engine:** computes position size from actual account currency, contract/tick specifications, stop distance, costs, margin and broker volume rules. Rejects trades if the minimum valid size exceeds the risk budget.
- **Execution Coordinator:** one controlled path for order intent, preflight, submit, broker acknowledgement, reconciliation, position monitoring and safe exit.
- **Account Reconciler:** compares local state with broker-confirmed orders, positions, deals, balance and equity after reconnect or process restart.
- **Foreground Monitor:** user-started Android foreground service with a persistent notification while an active monitoring/trading session is running.
- **Local Credential Vault:** encrypts broker credentials on-device using Android Keystore-backed cryptography. Secrets must be excluded from logs, analytics, crash reports, backups where practical, source code and exported diagnostics.

### 3.2 Broker adapter boundary

Define a narrow broker interface for:
- account and instrument specifications;
- streaming quotes and historical candles;
- account balance, equity, margin, positions, orders and deals;
- order submission, modification and cancellation;
- broker execution confirmations and error states.

Implement only an officially supported API adapter. Do not pretend that screen automation, chart OCR, or button tapping is a reliable broker API.

Only the phone-native Exness API adapter is an approved broker connection for this trading system. No external bridge or terminal connection is part of the production design.

### 3.3 No unattended screen-coordinate execution

Accessibility and OCR can support observation and assistive controls, but screen-coordinate taps are fragile: layout changes, loading overlays, stale coordinates, touch interception, and app focus can cause a wrong or unverified action. They must not be the sole mechanism for unattended live order execution.

The user may continue to use the official broker app/terminal manually. Automated execution must use a supported authenticated broker interface with broker-side confirmation and reconciliation.

## 4. Android runtime and honest availability

A phone-only system does not mean guaranteed 24/7 operation.

Android can restrict or stop background work, and manufacturers may apply additional battery controls. The app must:
- start an active session from a visible user action;
- use a correctly declared foreground service and persistent notification where permitted;
- show when monitoring is active, paused, disconnected, stale, or recovering;
- minimize wakeups, CPU, memory, network and screen processing;
- detect loss of service, connectivity, clock validity and data freshness;
- stop opening new trades whenever the process cannot prove all required conditions;
- reconcile broker state before resuming after a restart or disconnect;
- never resend an order merely because the client timed out before receiving its response;
- explain that phone power-off, battery depletion, lost internet, Android force-stop, OS restrictions or app crashes interrupt the robot.

No claim of uninterrupted trading or guaranteed execution is permitted.

Android background execution references:
- https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
- https://developer.android.com/about/versions/oreo/background
- https://developer.android.com/training/monitoring-device-state/doze-standby

## 5. Strategy and risk governance

Initial validation remains **EURUSD DEMO ONLY**. The existing H1/H4 trend + M15 breakout/retest strategy is the first baseline, not a proven profitable system.

Research additional established strategy families as separate test candidates:
1. Trend-following pullback.
2. Breakout/retest.
3. Session-range breakout.
4. Support/resistance pullback.
5. Mean reversion only in objectively confirmed ranging conditions.

Do not combine every indicator or strategy into one overfit signal. Define each candidate precisely, test it independently, account for spread/commission/slippage, use chronological in-sample/out-of-sample and walk-forward tests, and compare performance after costs. Strategy selection must be evidence-based. No win-rate, profit or income promise.

Hard protections:
- no martingale, grid, averaging down or lot multiplication;
- mandatory broker-side stop loss where supported;
- position size derived from live broker contract specifications;
- risk, margin, spread, volatility, exposure, daily-loss and equity-drawdown checks before every order;
- maximum positions and trades per day;
- no trade on missing, stale, contradictory or untrusted data;
- no trade when the broker rejects or cannot confirm a required protection;
- account protection overrides every signal.

Keep session/news gates closed until a reliable, lawful, maintained data source is integrated. Do not invent session or calendar clearance.

## 6. Execution state machine

Every trade must pass through explicit states:

1. `DISABLED` — trading disabled by default.
2. `OBSERVING` — collect and validate broker data.
3. `SETUP_CANDIDATE` — strategy conditions appear to align.
4. `PREFLIGHT` — verify account, symbol, spread, price, margin, risk, limits, SL/TP and market state.
5. `ORDER_PENDING` — submit once and retain request/response correlation data.
6. `BROKER_CONFIRMED` — accept only a broker-confirmed result.
7. `POSITION_MONITORING` — monitor broker-reported position and protection state.
8. `CLOSING/UPDATING` — request a change and verify the broker's resulting state.
9. `RECONCILIATION_REQUIRED` — freeze new entries after timeouts, disconnects, app restarts or ambiguous responses.
10. `SAFE_PAUSE` — stop new entries on any safety failure.

Local UI state is never proof that a trade exists. Broker-confirmed state is authoritative.

## 7. Delivery gates

### Gate A — phone-native read-only connection
- Verify account eligibility and API documentation.
- Implement secure credential storage and signed authentication.
- Read account/instrument data and stream market data.
- Validate reconnect, stale-data rejection, rate limits and clock handling.
- Do not submit orders.

### Gate B — deterministic strategy and risk
- Port the strategy and risk calculations to Kotlin or a shared tested implementation.
- Add parity tests against the existing Python reference engine.
- Test broker symbol specifications, volume steps, account currency, costs and margin.
- Run historical tests and out-of-sample evaluation.
- Keep demo-only and no-order until the results are reviewed.

### Gate C — demo execution
- Enable only after Gate A and B pass.
- Add order submission, broker acknowledgement, reconciliation and protection verification.
- Test duplicate prevention, partial fills, rejection, timeout, reconnect, app kill/restart, price gaps and missing SL/TP.
- Require demo-only mode to be enforced in code and broker/account selection.

### Gate D — physical phone reliability
- Test on the actual Galaxy A10s, not just an emulator.
- Measure battery, memory, heat, data use, notification reliability, network interruptions and long-session behaviour.
- Confirm safe recovery after Android process death and device restart.

### Gate E — live-readiness review
- Remains locked until a separate explicit review of demo evidence, risk controls, API terms, account eligibility, failure recovery and user approval.
- Never switch to live automatically.

## 8. Current verified status

- Existing Android Trading Display and read-only monitor: present.
- Existing Python EURUSD analysis/risk primitives: present; analysis only.
- Legacy terminal and external-bridge code: removed from the active app and branch.
- Existing latest GitHub Actions build: successful for commit `d26cab26f58aafa4f770d9fb963c92e599905016`.
- Android broker API adapter: not implemented.
- Local secure broker credential vault: not implemented for Exness API credentials.
- Android-native order execution and broker reconciliation: not implemented.
- Broker API adapter implementation and authentication: not yet completed.
- Physical Galaxy A10s runtime validation: not completed.
- Strategy profitability: not established.

This document records the phone-first product goal, but the Exness private-key requirement is a blocking security constraint: a direct Android-only signing implementation is not approved. It does not claim that the robot is already built or that this user's current account is eligible for API trading.

## 9. Security and Exness eligibility correction — 12 December 2026

This section supersedes any earlier wording in this document that suggests an
Exness private signing key may be stored in an Android application, including
the earlier "Local Credential Vault" as the signing location.

The current official Exness API overview explicitly says signing secrets must
not be exposed in mobile apps, browser code, public repositories or client-side
scripts. The official signing guide requires Ed25519 signatures and the
documented EXN request headers. Therefore Android Keystore encryption does not
make it acceptable to embed or expose the Exness private signing key in ISAAC's
APK.

**Approved target architecture:** ISAAC Android remains the phone-based user
interface and remote control. A separately secured, trusted backend/signing
service owns the private key, performs Exness request signing, runs the
execution coordinator and continuously reconciles broker state. The backend
must be operated by the project owner or a trusted provider, use encrypted
secret storage, least-privilege credentials, access controls, audit logging,
network restrictions where supported, and no secret logging. The Android app
receives only authenticated, minimum-necessary status and control messages.
The service must never accept arbitrary unsigned order instructions from an
unauthenticated client.

This changes the earlier strict "phone hosts every trading component" decision:
the phone-only UI requirement can remain, but unattended API execution cannot
be promised as phone-only if doing so would expose the signing secret. No
VPS/server/provider is silently provisioned by this repository. Backend
hosting, operating cost, ownership and availability must be agreed before
deployment. A serverless managed service may be evaluated, but only if it can
support the required long-running WebSocket/event monitoring and secure
durable execution journal; do not assume a short-lived function is sufficient.

### 9.1 Account eligibility

Current Exness documentation states that the Trader API requires an Exness
platform-based trading account and full KYC. The Exness Help Center separately
states that Standard MetaTrader accounts cannot connect to the API. An
Exness platform-based Standard account is a distinct product from a Standard
MT4/MT5 account; platform-based accounts use Exness Terminal/Trade and are not
compatible with MetaTrader terminals.

Consequently, the user's existing Standard MT account must not be assumed
eligible. Before any API integration is enabled, the exact account shown in
the user's Personal Area must be confirmed as an eligible Exness platform
account, with the required Trading API scope and EURUSD availability. Do not
create, switch, fund or migrate the user's account automatically.

### 9.2 Official references checked 12 December 2026

- Exness API overview and eligibility:
  https://get.exness.help/hc/en-us/articles/27866287512476-Exness-API
- Exness API key and host setup:
  https://www.exness-api.com/authentication/api-key-and-host-setup
- Exness request signing:
  https://www.exness-api.com/authentication/request-signing
- Exness Trading API overview:
  https://www.exness-api.com/trading/get-started
- Exness platform-based accounts:
  https://get.exness.help/hc/en-us/articles/18022583206940-Exness-platform-based-trading-accounts

### 9.3 Release gate

No order-capable Exness adapter is approved until:
1. Eligible Exness platform account and account permissions are confirmed.
2. A trusted signing backend is selected, secured and tested.
3. Read-only signed account and market-data requests pass.
4. Strategy and risk inputs are sourced from broker-verified data.
5. The durable execution journal, idempotency, broker confirmation and
   reconciliation tests pass.
6. Demo-only enforcement and all risk gates pass.
7. Physical phone control/display and backend disconnect/restart behaviour
   are tested.

Until then, the execution lifecycle package is a safety foundation only; it
does not place orders. No live-trading activation is permitted.
