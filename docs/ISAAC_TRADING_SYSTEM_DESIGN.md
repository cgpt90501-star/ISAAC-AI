# ISAAC-AI EURUSD DEMO Trading System — Approved Design

Status: design baseline; implementation and device/broker verification are tracked separately.
Scope: one EURUSD Exness DEMO account, Android 11 phone, MT5 as a visual-only chart source.
This document is the source of truth for the agreed design. It does not authorize live trading or claim that unimplemented components are complete.

## 1. Non-negotiable safety boundary

- Exness DEMO only. Live account identifiers, credentials, endpoints, and execution are rejected.
- API key and Ed25519 private key remain in the Cloudflare Worker secret environment. Never ship them in the APK, logs, repository, or client requests.
- The Android app sends authenticated, bounded requests to the existing `isaac-exness-diagnostics` Worker in `SYSTEM_CONNECTOR_DEMO` mode. Do not create or switch to another Worker.
- `ISAAC_DEMO_EXECUTION_ENABLED` remains false until the operator explicitly authorizes a DEMO execution test after all readiness gates pass. It must never enable live trading.
- The automation controller starts PAUSED. A successful build, health check, or account credential check is not permission to trade.
- App/system settings are a separate protected domain. Trading-system changes must not mutate them.
- Preserve the existing gold/black UI, package `com.mutebi.isaacai`, creator text, branch, and workflow.
- Only the two agreed main controls exist: `Connect Everything` and `Start Automatic`. The latter stays disabled until connection and readiness gates pass.
- Smart Updater remains named `Smart Updater` in the three-dot menu and is not included in the trading protection policy.

## 2. MT5 visual observer

### User flow
1. User opens MT5 manually in a floating window and selects EURUSD, candlesticks, RSI(14), EMA(50), EMA(200), and the desired timeframe.
2. User taps `Connect Everything` in ISAAC-AI. This connects and verifies the existing backend dependencies; it does not start trading.
3. User grants Android's explicit screen-observation permission when requested. Android 11 MediaProjection may share the full display, not an isolated MT5 window; the UI must disclose this and the user must keep the MT5 chart visible.
4. ISAAC-AI detects the MT5 foreground/window state and inspects frames temporarily in memory. Frames are never saved to storage, uploaded, or retained as screenshots.
5. Once a valid EURUSD chart is positively identified and readable, the observer reports `OBSERVING`. If this occurs after the user has already pressed `Start Automatic`, the controller may resume only after all other readiness gates remain valid; no second tap is required.
6. If MT5 is absent, hidden, unreadable, wrong symbol, permission revoked, or the frame stream stops, the controller immediately pauses new entries and reports the relevant state.

### Required observer states
- `MT5_NOT_CONNECTED`
- `OBSERVATION_PERMISSION_REQUIRED`
- `CHART_NOT_READABLE`
- `WRONG_SYMBOL`
- `OBSERVING`
- `OBSERVER_INTERRUPTED`

When no usable chart is available, show this exact message:
> MetaTrader 5 chart is not connected yet. Please open MetaTrader 5 and display your EURUSD chart.

### Privacy and Android constraints
- Accessibility events are used only to identify the foreground MT5 package/window and detect app/window changes. They are not treated as proof of chart contents.
- MediaProjection requires a visible Android system consent flow and a foreground service. Android 11 does not guarantee per-window capture. Do not claim that the service can isolate only the MT5 floating window on this device without a real-device test.
- Process frames in memory, downscale/crop to the chart region only after user consent, release buffers promptly, and never persist or transmit frames.
- Do not claim 1 ms sampling. Android scheduling, screen refresh, and device performance make that guarantee impossible. Use frame/change-driven observation with bounded processing and stale-frame detection.
- OCR/vision must positively establish symbol and chart readability before strategy evaluation. If OCR confidence is insufficient, fail closed; do not infer a trade signal from uncertain pixels.
- The current Android Accessibility service reads accessibility text and app windows; it is not a chart-vision observer. Its current implementation does not satisfy this requirement by itself.

## 3. Strategy input and decision pipeline

- Market input for automated decisions comes from the validated MT5 visual observer, not repeated Exness candles, tick, or quote polling.
- Use closed/confirmed chart evidence; do not trade on a partially rendered or ambiguous candle.
- Strategy configuration: EMA 50/200, RSI 14, H1 support/resistance, engulfing/pin-bar evidence, H1/H4 context and M15 setup confirmation. M5/M15/H1/H4 display refresh must be tied to observer evidence, not fabricated backend data.
- Sessions: London 10:00–13:00 EAT and New York 15:30–19:00 EAT.
- Stop loss 12–18 pips; risk at most 1% per trade; maximum 2 losses/day and 3 trades/day; daily stop −3% and target +4%; no martingale.
- At 1:2, close 50%; manage the remaining 50% toward 1:4. Reject an entry if broker volume minimum/step makes the partial close impossible.
- No order when chart evidence is stale, spread/slippage is unknown or excessive, news clearance is unavailable, account/position state is unreconciled, margin is insufficient, or any risk gate is false.
- The chart observer supplies market evidence only. Exness remains authoritative for account identity, trade permissions, order acceptance, fills, positions, protective orders, and realized P&L.

## 4. Exness request budget and execution proof

### Intended normal execution path
The desired normal mutation path is:
1. One signed order submission with a durable idempotency key.
2. One lightweight signed operation-status confirmation for that exact operation and client request ID.

No retry is sent after an uncertain mutation. The intent moves to `RECONCILIATION_REQUIRED` and automation pauses.

### Critical condition for the two-request target
The second response can replace the current transaction-stream plus snapshot sequence only if the Exness operation-status response is documented and validated to include all evidence required for:
- exact operation ID and client request ID match;
- final accepted/rejected/failed outcome;
- confirmed fill and position ID;
- executed volume and price;
- broker-confirmed stop-loss and take-profit protection;
- enough state to establish that the position is not duplicated or conflicting.

If Exness does not provide those fields in the operation-status response, it is unsafe to remove the transaction event or signed position snapshot. In that case the system must retain the additional reconciliation read(s), disclose that the strict two-request target is not supported by the broker contract, and remain paused rather than pretend that an acknowledgement is a fill.

### Remove unnecessary reads
- No repeated candle, tick, quote, indicator, instrument-list, or instrument-condition polling in the normal strategy loop when MT5 visual evidence and a still-valid cached instrument specification are available.
- Fetch account identity, trading permissions, instrument conditions, limits, and initial position snapshot during explicit connection/preflight. Cache only within a bounded validity window and invalidate on account/session change, broker rejection, permission change, or reconciliation failure.
- Do not make a 5-second cache equivalent to permanent proof. Before mutation, require a still-valid account-bound DEMO authorization and fresh risk evidence.
- Position and protection reconciliation is a safety requirement, not optional dashboard telemetry. Prefer one aggregate broker confirmation if the documented API supplies it; otherwise retain the minimum required reconciliation calls.
- Honor Exness 429 cooldown/Retry-After and never fan out concurrent probes after a rate-limit response.

## 5. Controller states and fail-closed transitions

Connection lifecycle:
`DISCONNECTED → CONNECTING → DEMO_VERIFIED → DEPENDENCIES_READY → READY`

Trading lifecycle:
`PAUSED → ARMED → OBSERVING → PREFLIGHT → ORDER_PENDING → POSITION_MONITORING`

Any loss of chart, stale observer frame, permission revocation, wrong symbol, account mismatch, broker rate limit, missing news clearance, failed risk gate, uncertain operation, or reconciliation mismatch transitions to `SAFE_PAUSE` or `RECONCILIATION_REQUIRED`. No new entry is allowed until the blocking condition is resolved and readiness is re-established.

`Connect Everything` performs connection and read-only verification only.
`Start Automatic` arms automation only after readiness is true. It never bypasses the observer or DEMO gates.

## 6. Acceptance tests required before calling the system complete

### Android / MT5
- MT5 absent: exact user message appears; no analysis/order.
- MT5 foreground with non-EURUSD symbol: `WRONG_SYMBOL`; no order.
- EURUSD chart with required indicators: observer reports readable state and correct symbol.
- MT5 hidden/closed, screen locked, projection revoked, service killed, or frames stale: immediate pause; no new entries.
- Confirm no frame files, screenshots, or network uploads are produced.
- Test on the actual Samsung Galaxy A10s / Android 11; emulator success is not sufficient.

### Backend / Exness
- DEMO identity and account permissions verified; live account rejected.
- Exness 429 causes account-wide cooldown and no request storm.
- Repeated same intent/idempotency key cannot create duplicate positions.
- Malformed or pending operation confirmation never counts as a fill.
- Fill, volume, price, position ID, SL/TP protection and account mode are confirmed before `POSITION_MONITORING`.
- Missing broker evidence leads to `RECONCILIATION_REQUIRED`, not a retry.
- Close and 50% partial close are verified against broker state and P&L.
- Controller pause survives app restart and Worker isolate restart via durable journal.

### Release
- Existing branch/workflow only; no emulator or test artifacts inside the APK.
- Unit tests, lint, Android display instrumentation, signing verification, APK integrity, updater manifest and release artifact checks pass.
- CI success is not a substitute for the real-device MT5 observer test or Exness DEMO end-to-end execution test.

## 7. Current implementation gap register (must be cleared before completion)

- MT5 package/window detection is not yet connected to a dedicated observer lifecycle.
- MediaProjection consent, foreground capture service, in-memory frame pipeline, OCR/vision symbol validation, and interruption handling are not yet implemented.
- Exact chart/indicator/timeframe extraction and stale-frame detection are not yet validated on the Galaxy A10s.
- Current Exness execution code still performs account/conditions preflight and uses transaction-stream plus signed snapshot verification. The operation-status endpoint exists, but its response has not been proven to carry fill and SL/TP protection evidence.
- Full DEMO order lifecycle and the Android-to-Worker-to-Exness path have not passed end-to-end verification.

This gap register is intentionally explicit. A design document or green CI run must never be represented as a finished trading system.
