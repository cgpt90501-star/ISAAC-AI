# ISAAC-AI MT5 Demo Bridge Protocol

Status: read-only bridge and deterministic primary-strategy analysis are implemented in code; deployment, complete strategy-context publishing and end-to-end validation are still pending.

## Security
- Use HTTPS only for the Android-to-bridge connection.
- Require a read-only bearer token for Android GET requests and a separate publish token for the MT5 publisher.
- Compare bearer tokens safely; never log or return token values.
- Do not expose MT5 login passwords, investor passwords or trading credentials to Android.
- The Android Trading Display and MQL5 publisher are read-only. Neither submits trade orders.
- Bind the bridge to loopback on the host and expose it only through an authenticated HTTPS reverse proxy.
- Reject every symbol other than EURUSD and every account mode other than DEMO.

## Android request
`GET /api/mt5/snapshot?symbol=EURUSD`

Headers: `Accept: application/json`, `Authorization: Bearer <read-only-token>`.

## Response schema
```json
{
  "symbol": "EURUSD",
  "account_mode": "DEMO",
  "timestamp_ms": 1796900000000,
  "bid": 1.08500,
  "ask": 1.08510,
  "candles": [
    {"time": 1796899100, "open": 1.08480, "high": 1.08520, "low": 1.08470, "close": 1.08500}
  ],
  "signal": {
    "label": "NO TRADE",
    "reason": "Strategy context is not yet published by the MT5 data source",
    "strategy": "H1_H4_TREND_M15_BREAKOUT_RETEST",
    "engine_version": "1.0.0"
  },
  "observations": [
    "M15 candle closed; waiting for retest confirmation"
  ]
}
```

`timestamp_ms` must be the source timestamp in Unix milliseconds. The bridge rejects invalid, future-dated or more-than-10-second-old snapshots. It validates positive bid/ask, candle OHLC relationships, indicator numeric values and bounded observation/candle collections. The bridge ignores any publisher-supplied signal and derives its own signal from `bridge/strategy_engine.py`. A missing score is omitted; it must never be converted into a fabricated zero. Scores are strategy-confluence scores, not probabilities of profit.

## Strategy-context contract
The primary deterministic engine requires all of the following independently sourced fields under `strategy_context` before it can emit a BUY or SELL setup:
- Closed H1 and H4 prices and EMA50/EMA200 values.
- Objectively classified H1 market structure.
- H1 support and resistance and a completed M15 breakout close.
- Confirmed two-candle retest hold and a completed M15 engulfing/pin-bar pattern.
- RSI14, distance from EMA50 and spread.
- Explicit session, news-clearance, data-quality and execution-price-valid flags.

Missing, stale, contradictory or invalid evidence returns NO TRADE. The current MQL5 publisher does not yet provide this complete context, including an independently verified news-calendar clearance. Therefore the currently deployed publisher path must remain NO TRADE. Unit tests with synthetic context validate logic only; they do not prove market-data integration or strategy profitability.

## MT5 publisher requirements
- Run only on the Exness DEMO account and EURUSD chart.
- Publish bid/ask, closed M15 OHLC candles, indicator values and source timestamps.
- Add the complete strategy context only after its calculations and calendar source are independently validated.
- Publish observations only when the underlying event is verified.
- Do not send orders from this publisher.
- Include a heartbeat and source timestamp.
- The bridge must reject stale/future snapshots and report disconnects.

## Deployment and acceptance checks
1. Deploy the bridge on a trusted host, bound to loopback behind an authenticated HTTPS reverse proxy.
2. Set separate long random publish and read tokens; never paste either token into chat or screenshots.
3. Install and configure the read-only MQL5 publisher on the Exness DEMO terminal.
4. Add the HTTPS endpoint and read-only token to the app Trading Display settings.
5. Verify fresh candles, bid/ask, timestamp, disconnect handling, token rejection and account/symbol rejection.
6. Test sustained operation and battery/network behaviour on the Galaxy A10s.

Until these steps pass, do not describe the feed as end-to-end live.

## Persistent Android monitoring
- Press START OBSERVING only after the HTTPS endpoint and read-only token are configured.
- The app starts a foreground `dataSync` service with an ongoing notification; STOP OBSERVING stops that service.
- The service is read-only and does not place, modify or close orders.
- Android battery optimization, manufacturer task management, loss of connectivity and OS foreground-service limits can interrupt monitoring. Continuous 24/7 operation is a target to validate on the actual phone, not a guarantee.
- On Android 15 and newer, `dataSync` foreground services have platform time limits. The Galaxy A10s is on Android 11, but battery management still needs device testing.

## Current implementation boundary
- The Android display renders actual M15 OHLC candles from the bridge, live bid/ask and a factual Eyes observation stream.
- The Python bridge contains a deterministic primary H1/H4 trend + M15 breakout/retest decision engine and account-risk/volume calculation primitives.
- The current MQL5 publisher still sends market facts and a placeholder NO TRADE signal; the bridge replaces that placeholder with its own analysis. Since complete strategy context is not yet published, the effective result remains NO TRADE.
- Strategies 2–5 remain research/test candidates, not deployed strategies.
- No broker execution adapter, duplicate-order journal, order-fill/position reconciliation or autonomous emergency recovery is implemented or enabled.
- The MQL5 publisher has not yet been compiled in MetaEditor or connected to a running VPS bridge. Do not describe the feed as live until end-to-end tests pass.
