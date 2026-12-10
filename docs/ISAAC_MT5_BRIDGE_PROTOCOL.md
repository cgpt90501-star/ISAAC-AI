# ISAAC-AI MT5 Demo Bridge Protocol

Status: protocol contract only; VPS service and MT5 publisher still need deployment and end-to-end validation.

## Security
- Use HTTPS only for the Android-to-bridge connection.
- Require a read-only bearer token for Android GET requests.
- Do not expose MT5 login passwords, investor passwords or trading credentials to Android.
- The Android Trading Display is read-only. It must not submit trade orders.
- Bind the bridge service to the VPS and firewall it; do not expose an unauthenticated port.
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
    "buy_score": 0,
    "sell_score": 0,
    "reason": "Retest confirmation not complete"
  },
  "observations": [
    "M15 candle closed; waiting for retest confirmation"
  ]
}
```

`timestamp_ms` must be the source server time in Unix milliseconds. The app rejects wrong symbols, invalid bid/ask values and data older than 10 seconds. Scores are strategy-confluence scores, not probabilities of profit. A missing score must remain unavailable, not be replaced with a fabricated number.

## MT5 publisher requirements
- Run only on the Exness DEMO account and EURUSD chart.
- Publish bid/ask and closed M15 OHLC candles; include H1/H4 context and indicator values as the strategy engine is completed.
- Publish observations only when the underlying event is verified.
- Do not send orders from this publisher.
- Include a heartbeat and server timestamp.
- The bridge must reject stale snapshots and report disconnects.

## Still required before live monitoring is genuinely connected
1. Deploy an authenticated HTTPS bridge service on the VPS or trusted host.
2. Install and configure a read-only MQL5 publisher on the DEMO terminal.
3. Add the endpoint and read-only token to the app Trading Display settings.
4. Verify fresh candles, bid/ask, timestamp, disconnect handling and token rejection.
5. Test the display over a sustained session and verify battery/network behaviour on the Galaxy A10s.

Until these steps pass, the chart panel must say MT5 BRIDGE NOT CONNECTED and the signal panel must show no verified data.
## Persistent Android monitoring
- Press START OBSERVING only after the HTTPS endpoint and read-only token are configured.
- The app starts a foreground `dataSync` service with an ongoing notification; STOP OBSERVING stops that service.
- The service is read-only and does not place, modify or close orders.
- Android battery optimization, manufacturer task management, loss of connectivity and OS foreground-service limits can still interrupt monitoring. Continuous 24/7 operation is a target to validate on the actual phone, not a guarantee.
- On Android 15 and newer, `dataSync` foreground services have platform time limits. The user's Galaxy A10s runs Android 11, but battery management still needs device testing.

## Current implementation boundary
- The Android display renders actual M15 OHLC candles from the bridge, live bid/ask and a factual Eyes observation stream.
- The current publisher reports market facts and always publishes `NO TRADE`; the full strategy decision engine and broker order execution are not implemented by this bridge.
- BUY/SELL setup scores remain blank until a validated signal engine supplies them. They are confluence scores, not probabilities of profit.
- The MQL5 publisher has not yet been compiled in MetaEditor or connected to a running VPS bridge. Do not describe the feed as live until end-to-end tests pass.