# ISAAC-AI v2 — EURUSD Trading System Specification

**Owner:** Mutebi Isaac  
**Date:** 10 December 2026  
**Broker target:** Exness Standard  
**Instrument:** EURUSD only  
**Mode:** DEMO ONLY  
**Status:** Research specification; implementation and validation pending

## 1. Purpose and governing principles

Combine five independently evaluated strategies with market classification, price-action confirmation, risk controls, safe execution, trade monitoring and performance analysis. The objective is disciplined entries, controlled losses and larger potential winners. No daily-profit or win-rate guarantee is made.

Hard rules: EURUSD only; demo only until validation; no martingale, grid or averaging down; no order without a valid stop loss; no exceeding approved risk; no trade when required data or conditions fail. Account protection always overrides strategy signals.

## 2. Primary strategy: H1/H4 trend + M15 breakout/retest

**Entry:** M15. **Confirmation:** H1 and H4.  
**Indicators:** EMA50, EMA200, RSI14, ATR14, ADX14 (for tested filters), H1 support/resistance, confirmed H1/H4 market structure, engulfing and pin-bar candles.

### BUY — all mandatory conditions
1. H1 and H4 price above EMA50 and EMA200.
2. H1 bullish structure, defined by confirmed higher highs and higher lows.
3. H1 resistance broken by a completed candle closing at least 5 pips beyond the level (baseline; compare an ATR-adjusted threshold in tests).
4. Price retests the broken level and holds for two completed M15 candles (baseline; test a separate fast-rejection variant).
5. A completed bullish M15 engulfing or pin-bar confirmation.
6. RSI14 between 45 and 65. An ADX>25 exception is a separate test candidate, not an automatic override; include overextension checks.
7. Price no more than 60 pips from EMA50 (baseline; compare ATR-normalized distance).
8. Session, news, spread, data-quality, volatility and account-protection checks pass.
9. Price remains within the allowed execution/slippage range at order time.

### SELL — all mandatory conditions
1. H1 and H4 price below EMA50 and EMA200.
2. H1 bearish structure, defined by confirmed lower highs and lower lows.
3. H1 support broken by a completed candle closing at least 5 pips beyond the level.
4. Retest holds for two completed M15 candles (baseline; fast rejection separately tested).
5. Completed bearish M15 engulfing or pin-bar confirmation.
6. RSI14 between 35 and 55. An ADX>25 exception is separately tested and does not automatically waive the RSI boundary.
7. Price no more than 60 pips from EMA50.
8. Session, news, spread, data-quality, volatility and account-protection checks pass.
9. Price remains within allowed execution/slippage range.

If any mandatory condition fails, return **NO TRADE**.

### Objective definitions required before automation
- Confirm swing highs/lows using a documented closed-candle pivot rule.
- Define higher-high/higher-low and lower-high/lower-low sequences.
- Define support/resistance zone width, clustering, invalidation and expiry.
- A wick-only breach is not a confirmed breakout in the baseline.
- Do not tune these definitions against the final out-of-sample data.

## 3. Stops and exits — competing test candidates, not mixed rules

### Baseline easy-mode example
BUY: entry 1.0850, SL 1.0835, TP1 1.0880, TP2 1.0910.  
SELL: entry 1.0850, SL 1.0865, TP1 1.0820, TP2 1.0790.  
Baseline: 15-pip SL; TP1 30 pips (2R); TP2 60 pips (4R); close 50% at TP1 and 50% at TP2.

### Break-even
Only after TP1 is fully confirmed: BUY stop to entry +2 pips; SELL stop to entry -2 pips, subject to broker stop-distance and modification rules. Never move to break-even early.

### Stop candidates
Test independently: fixed 12, 15 and 18 pips; structural swing stop; ATR 1.0x, 1.5x and 2.0x. The earlier rule “if H1 ATR14 >25 pips, use 1.5x ATR” is incomplete for ATR 15–25 and must not be deployed until every range is defined and tested. ATR 20 -> 30 pips is a test example, not an automatic rule under the >25 condition.

### Exit candidates
Compare full exit at 2R, 3R and 4R; 50% at 2R + 50% at 4R; 30% at 2R + 70% at 4R; TP2 at next H1 zone versus fixed 4R. Baseline remains 50/50 until evidence supports a change. One stop method and one target method per test configuration.

## 4. Four additional strategies — test independently

### Strategy 2: Trend following
EMA50/SMA200 trend filter, ADX and pullback confirmation. Define exact cross/trend and pullback rules before coding.

### Strategy 3: London range breakout
M5 entry; initial range 00:00–07:00 UTC; maximum one trade/day; target candidates 1.5R and 2R. Test false-breakout confirmation and DST-aware session mapping.

### Strategy 4: Support/resistance pullback
H4 trend filter; H1 entry; support/resistance pullback; target candidates 2R and 3R. Define zones and invalidation objectively.

### Strategy 5: Mean reversion
Bollinger Bands 20, deviation 2; RSI confirmation; ADX<20; exit near mid-band; no averaging down. Disable in strong directional conditions.

Do not allow strategies to compete for the same entry. Market classification must select at most one strategy. If regimes or strategy directions conflict, or conditions are unclear, return NO TRADE. Do not switch strategy because the previous one lost.

## 5. Market classification

Candidate regimes: strong uptrend, strong downtrend, sideways, London opening expansion, weak/unclear and major-news risk. Strong trends may select trend-following or breakout/pullback; sideways may select mean reversion only; London expansion may select the separately tested session breakout. Exact regime thresholds must be specified and validated. Ambiguity means NO TRADE.

## 6. Sessions and news

Initial test windows: London 07:00–11:00 UTC; New York 13:00–16:00 UTC; Asian session excluded from the primary strategy. Test London-only, New-York-only, overlap and both. Use timezone-aware London/New York local sessions with daylight-saving conversion; do not assume fixed UTC windows represent the same local session year-round.

News exclusions: NFP, CPI, ECB, Federal Reserve and EU inflation. Test 15-, 30- and 60-minute windows before/after. If calendar data is unavailable, stale or uncertain, do not open a new trade.

## 7. Money management — overrides all signals

Test risk 0.5% and 1% per trade. Maximum 2 open positions; 3 trades/day; 2 daily losses; daily loss stop 3%; weekly loss stop 6%; 4 consecutive losses => stop and review. Martingale OFF; grid OFF; averaging OFF; mandatory SL and spread filter ON.

Calculate volume from actual broker symbol/account specifications: tick size, tick value, contract size, account currency conversion, entry-to-SL loss, costs, minimum volume, volume step and margin. Round down to the broker volume step. If minimum volume exceeds allowed risk, reject the trade. Do not assume a universal pip value or fixed lot formula.

Include closed and floating P/L, commissions and swaps in equity protection. Define daily/weekly reset timezone. Priority: emergency account protection; daily loss stop; daily loss count; daily trade count; weekly loss stop; consecutive-loss stop; strategy signal. Protection cannot be bypassed.

## 8. Spread, data and order execution safety

Before every order verify EURUSD symbol, demo account, system permission, valid signal, bid/ask, spread threshold, news/session, data freshness, SL/TP, calculated volume, margin, broker volume/stops constraints, account limits and open-position/trade counts.

Spread and slippage limits must be configured and tested against broker demo data. Reject if price moves beyond the allowed execution range. If market/calendar data is unavailable or stale, NO TRADE.

Give each intended order a unique signal identifier. A delayed response must not trigger a blind resend. Reconcile broker orders and positions before retrying. After sending, verify accepted/rejected status, actual fill price and volume, partial fills, SL/TP and position/order identifiers. A successful send request is not proof of execution.

If a position exists without required SL protection, stop new orders and run a defined emergency recovery procedure. If broker state is uncertain, stop new orders until reconciled.

## 9. Eyes — market observation

Continuously observe EURUSD bid/ask, spread, M5/M15/H1/H4 candles, completed versus forming candles, EMA50/200, RSI14, ATR14, ADX14, Bollinger when selected, confirmed structure, support/resistance, breakout/retest, market regime, session/news and data freshness.

Verified broker market data and indicator calculations are the source of truth. OCR/screen recognition may supplement but must not be authoritative for price, volume or risk. Detect disconnection, stale prices, missing candles, wrong symbol/timeframe and invalid indicator values. Any critical data-quality failure means NO TRADE.

## 10. Hands — order lifecycle

Prepare order only from a validated signal; independently recompute risk and volume; validate SL/TP, margin and broker constraints; run broker pre-check; confirm permissions; execute only after all gates pass. Afterwards verify broker response, fill, price, volume, SL/TP, partial close and modifications; monitor open positions; journal results.

Broker pre-trade validation is a pre-trade check, not an execution guarantee. Verify actual trade transactions and reconcile account state. On execution failure or uncertainty, stop new orders, reconcile, protect existing positions, notify the operator and resume only after verification.

## 11. Backtesting and forward testing

Platforms: Python strategy reference engine and Android phone-native broker API. Use Every Tick Based on Real Ticks where available; synchronized M1/M5/M15/H1/H4 data with bid/ask, spread, commission and slippage. Test all five strategies separately.

Measure win rate, profit factor, expectancy, max drawdown, average R, recovery factor, losing streak, net results after costs, frequency, monthly stability, false breakouts, missed setups, late entries, rejected orders and execution errors.

Minimum starting sample: 300 trades per candidate where sufficient valid opportunities exist. Use in-sample, out-of-sample, walk-forward, variable spread, commission and slippage. Avoid choosing a winner from hundreds of configurations without overfitting controls.

Forward test: Week 1 signals only/no orders; Weeks 2–3 human approval; Week 4 onward demo automation only after code review, risk verification and execution testing. No live trading before demo validation.

## 12. App modules and safety invariants

Modules: Data, Indicators, Structure, Trend, Breakout, Retest, Candle, RSI/Volatility, News/Session, Market Classification, Sizing, Protection, Signal, Order Preparation, Execution, Verification, Monitoring, Journal, Eyes, Hands and Recovery.

Safety invariants: EURUSD only; demo only until validated; no order without SL; no risk-limit bypass; no duplicate order; no blind retry; no trade on stale/missing data; one strategy per decision; protection has final authority.

Engineering targets (e.g. zero unauthorized/duplicate orders in a defined test suite) are objectives to measure, not achieved guarantees.

**Final guide: SMALL LOSSES. LARGER WINNERS. DISCIPLINE.**  
**Project status: unified specification awaiting implementation and testing.**


## 13. Engineering implementation status — 11 December 2026

The repository now contains `bridge/strategy_engine.py`, a deterministic, fail-closed implementation of the primary H1/H4 trend + M15 breakout/retest decision rules and independent account-risk/volume calculation primitives. Its tests cover BUY/SELL conditions, missing evidence, stale/future data, DEMO-only enforcement, spread/retest/RSI gates, daily/weekly/drawdown stops, trade-count stops, minimum-lot rejection and broker volume-step rounding.

The read-only bridge validates the incoming snapshot and derives its signal field from this engine; it does not trust a publisher-supplied BUY/SELL label. It also rejects future-dated snapshots, malformed OHLC candles, invalid indicator values and malformed observation payloads. The bridge remains loopback-bound and requires separate publish/read tokens.

**Important integration boundary:** the current broker API adapter publisher still sends indicator values and M15 candles, but does not yet publish every required, independently verified strategy-context field. In particular, an authenticated economic-calendar/news-clearance source and objectively confirmed H1 structure, support/resistance, retest and pattern evidence are not yet wired end to end. Therefore the broker market-data feed must continue to return NO TRADE until those fields are implemented and verified. The engine's passing synthetic unit tests do not constitute historical backtesting or live forward-test evidence.

The five-strategy portfolio is not yet fully implemented: strategies 2–5 remain research/test candidates. The engine does not place, modify or close orders. The Android Trading Display remains read-only. No broker execution adapter, order idempotency journal, broker-confirmed fill/position reconciliation or autonomous emergency recovery is currently enabled. DEMO-only execution remains blocked until a separately reviewed execution path passes the release gates in this document.

No performance, profitability, win-rate or 24/7 uptime claim is made. Live trading remains prohibited by the project safety policy.

## 14. API-first automation migration — engineering addendum (12 December 2026)

This addendum changes the intended execution architecture from screen-driven order placement to a broker-API-driven system. It does not change the approved EURUSD entry strategy, candidate strategies, or risk limits.

### 14.1 Source-of-truth boundary

- Exness-authenticated market data and account state are authoritative.
- The phone screen, OCR, chart pixels, accessibility events and locally cached values are never authoritative for prices, volume, account equity, positions or execution results.
- The data adapter must identify the account, account mode, instrument, quote timestamp, candle timeframe and source. Reject wrong-account, wrong-symbol, stale, future-dated, incomplete or internally inconsistent data.
- Use completed candles for strategy decisions. Forming candles may be displayed but must not silently satisfy closed-candle rules.
- Reconnect must backfill missing candles and reconcile broker state before the strategy can resume.

### 14.2 Broker adapter and API capabilities

Implement a narrow Exness adapter only after confirming the exact account and region are eligible. It must separately expose:
- account identity, mode, permissions and account access point;
- instrument specifications, trading status and supported order types;
- historical candles and live bid/ask stream;
- balance, equity, margin, open positions, pending orders and deal history;
- order create/modify/cancel operations and transaction-status events.

Discover API limits from the broker and apply per-account/per-key throttling. Do not hardcode assumed limits or retry HTTP 429 in a tight loop. Treat API documentation and account-specific permissions as release dependencies, not assumptions.

### 14.3 Mandatory order state machine

Every intended order has a durable unique client intent ID and moves through:
`DISABLED → OBSERVING → SETUP_CANDIDATE → PREFLIGHT → ORDER_PENDING → BROKER_CONFIRMED → POSITION_MONITORING → CLOSED`

Any timeout, app restart, disconnect, duplicate event, unknown response or mismatch moves the execution coordinator to `RECONCILIATION_REQUIRED`; no new order may be submitted until broker orders, deals and positions have been reconciled. A request acknowledgement is not a fill. Partial fills, rejected orders, changed stop levels and broker-side closure must be represented explicitly.

### 14.4 Preflight and position-protection invariants

Immediately before each submission, independently re-check:
- eligible DEMO account and explicit trading permission;
- EURUSD instrument and current trading session;
- fresh bid/ask, spread and permitted price deviation;
- strategy evidence from completed candles;
- account equity, floating and closed P/L, commissions, swaps and all active exposure;
- existing position/trade/loss counters and daily/weekly reset boundaries;
- broker tick size/value, contract size, account-currency conversion, min/max/step volume, stop/freeze distance and margin;
- valid broker-acceptable stop loss and targets.

Round volume down to the broker step. Reject if the minimum permitted volume breaches the risk budget. A position without its required protective stop triggers an immediate safe-pause, blocks new entries and invokes a separately tested recovery path. Emergency lock blocks new entries; it must not falsely claim to close or protect existing positions.

### 14.5 Android runtime and credential-security gate

The repository contains two conflicting architecture constraints: phone-only operation with no external server, and Exness documentation/approved dashboard contract requiring the private signing key to remain in a trusted server-side environment and not be embedded in a mobile app. Android Keystore encryption does not, by itself, make a mobile-held signing key compliant with a broker rule that prohibits mobile-app exposure.

Therefore:
- Do not implement or ship private-key signing in the Android app until Exness confirms in writing or in current official documentation that this deployment is permitted.
- Do not introduce a VPS, cloud signer, external bridge or server dependency without revisiting the phone-only product decision with the owner.
- Do not request secrets in chat, commit credentials, print them to logs, or include them in diagnostics.
- Read-only endpoints/streams may be implemented only where the official API permits them without the prohibited signing flow and after account eligibility is confirmed.
- Until the architecture conflict and account eligibility are resolved, keep all order submission disabled.

### 14.6 Release gates

A. **Eligibility and security:** confirm the exact account type/region, API access, key scopes and compliant signing arrangement.

B. **Read-only data:** verify account identity, instrument metadata, historical candles, live quotes, WebSocket reconnect, timestamps, sequence gaps and rate-limit handling. No orders.

C. **Strategy parity:** feed verified broker data into the existing deterministic strategy. Add golden-vector parity tests between Python reference calculations and Android implementation. Preserve all existing strategy rules.

D. **Risk and broker preflight:** test broker-specific volume, tick-value, margin, stop-distance, exposure and daily/weekly loss calculations, including minimum-lot rejection.

E. **Demo execution:** only after A–D pass, enable demo order submission behind a hard DEMO-account gate. Test idempotency, asynchronous confirmation, partial fills, rejected orders, timeouts, reconciliation, stop verification and recovery.

F. **Phone reliability:** test process death, app restart, network loss, battery saver, Doze, thermal pressure and low-memory conditions on the target Android 11 device. Clearly report that phone power-off, force-stop, depleted battery or lost internet interrupts automation; do not promise 24/7 uptime.

G. **Dashboard and release:** connect every displayed status to verified data/state, test every control and empty/error/stale state, run the complete CI workflow, then validate the APK on the physical phone. No live trading is authorised by this specification.

### 14.7 Current repository findings at branch head 72d2d4d

- `strategy/strategy_engine.py` is a deterministic analysis/risk module and explicitly does not submit, modify or close orders.
- The dashboard hardcodes `apiConnected = false` and an empty candle list; robot buttons only update local UI state.
- The V2 strategy document describes five strategy families, but the current engine implements only the primary H1/H4 + M15 baseline; strategies 2–5 remain research candidates.
- Required strategy-context fields (including independently verified structure, retest, pattern and news clearance) are not yet wired end-to-end. Missing evidence correctly results in NO TRADE.
- No Exness API adapter, authenticated market-data pipeline, durable order-intent journal, broker execution coordinator or broker-state reconciler is present in the inspected implementation.
- The approved dashboard contract and phone-only architecture disagree on private signing-key custody. This is a genuine release blocker, not a detail to bypass.
- GitHub Actions run 740 passed strategy/risk tests, Android unit tests and lint, but failed the Android display instrumentation test `approvedDashboardRendersReferenceLayoutAndHonestUnavailableStates` with “The component is not displayed”; APK build/upload steps were skipped.

Status: architecture migration specified; implementation and broker eligibility/security gates remain pending. Demo-only policy remains in force.
