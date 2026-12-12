# Exness API read-only adapter

This is a server-side Exness integration slice. It implements official signed
GET access-point discovery, account readback, current account limits,
available instrument names, and validated historical candle reads.

## Run only in a trusted backend

Do not package this module or its signing key in the Android APK. Exness
signing secrets must remain server-side. Store credentials in a secret manager
or protected runtime environment; never paste them into ChatGPT or commit them.

Required environment:
- `EXN_API_KEY`
- `EXN_PRIVATE_KEY` (128-character Exness key or unencrypted PKCS#8 PEM)
- `EXN_ACCOUNT_ID`
- `EXN_DISCOVERY_BASE_URL` (HTTPS Gateway host from the Exness DNS widget)

Install dependencies and run tests:

```bash
python -m pip install -r exness_api/requirements.txt
python -m unittest discover -s exness_api -p 'test_*.py'
```

Use `ExnessMarketData(client)` for read-only market data:
- `read_limits()` returns the broker's current account-specific limits.
- `read_instruments()` returns and validates available instrument names.
- `read_candles(...)` validates parameters and reads the candle limit from
  the account limits endpoint before making a request. If that limit is absent,
  malformed, or exceeded, the request is refused. Candle times must be
  timezone-aware ISO-8601 values. Returned candle timestamps and OHLC values
  are validated before use.

The broker's limit schema is searched only for the REST operation whose path
ends in `/candles`; no local default is substituted. The returned candle
history is ascending and validated for strictly increasing timestamps.

## Deliberate limitations

- `ExnessTradingClient` now contains signed market-position open, order
  modify/cancel, position close, snapshot and operation-status operations.
  Every mutation is gated by an operator-maintained demo-account ID binding,
  a live broker account-status check, a mandatory independent preflight
  callback, broker volume/precision validation (for opens), and an idempotency
  key. The class is not yet connected to a production strategy orchestrator.
- WebSocket transport is implemented for separate ticks and server-events
  endpoints. Transaction deltas require reconciliation before strategy resumes.
- No session/news gate is enabled by this module; strategy must remain
  NO TRADE until those independent evidence sources are implemented.
- No account eligibility is assumed. Verify the exact Exness account platform
  and API permissions in the Exness Personal Area.
- Do not send requests until the service is deployed in a trusted backend.
- Redact account responses before publishing any state to Android; do not log
  signed headers, keys, tokens, or raw credential-bearing responses.


The GitHub Actions workflow discovers all `test_*.py` files in `exness_api`, including the market-data validation suite. Builds on this branch are queued rather than cancelling the previous run, so the APK upload step can finish.

## WebSocket message validation foundation

`stream_validation.py` validates the documented live-tick message shape,
checks instrument identity, finite positive bid/ask values and timezone-aware
timestamps, and validates the initial `trading_state_snapshot` envelope.
Transaction events are explicitly treated as deltas, not complete account
snapshots. These validators do not create sockets or enable trading. A
production stream client must reconnect with backoff, resubscribe, obtain a
fresh snapshot, reconcile all broker orders and positions, and remain paused
until reconciliation succeeds.

## Authenticated WebSocket transport

`stream_client.py` opens the dedicated `/ws/ticks` and `/ws/events`
connections using a signed GET handshake over the exact path. It sends the
documented subscription messages and validates tick messages and trading
snapshots. The events connection requires the caller to reconcile a fresh
snapshot after reconnect. A transaction event is a delta; receiving one marks
the local state as requiring reconciliation and blocks the strategy-ready
flag until a caller supplies a validated REST snapshot through
`mark_reconciled()`. The reconnect helper resubscribes and only returns to a
ready state when the supplied reconciliation callback confirms success.

The account-details API schema documents `trade_mode` and
`account_status` as trading availability/restriction fields; it does not
document a Real/Demo account-type field. Neither setting proves that an
account is Demo. The trading client therefore requires an operator-maintained
`EXN_DEMO_ACCOUNT_ID` allowlist entry that exactly matches the configured
account ID, after the operator checks that ID in the Exness Personal Area.
This is an explicit operator binding, not an API-derived proof. The binding
must not be set until the account identity is checked. Broker account status
is re-read before every mutation. Live-account use is prohibited by project
policy and must not be configured.

The stream client uses `websocket-client` and must run only in the trusted
backend. Do not move Exness signing credentials into the Android app.

## Signed demo trading transport (not yet production-enabled)

`trading_client.py` implements the official signed request envelope for
POST/PATCH/DELETE and signed GET requests, including SHA-256 body hashes,
exact path/query signing, idempotency keys, asynchronous ACK validation,
operation-status polling, account-state checks, and broker instrument volume
and price precision checks for market opens. It supports only EURUSD market
opens and documented order/position management paths. It never stores
credentials in the Android application.

The trading client is deliberately inert unless all of the following are
provided by a trusted backend: a matching operator-confirmed
`EXN_DEMO_ACCOUNT_ID`, a broker account response matching the configured
account and permitting the requested operation, and an independent preflight
callback that explicitly returns `True`. No such production callback,
verified demo account binding, Exness API key, or backend deployment is
configured in this repository. Therefore no broker order can currently be
sent by the app. An ACK is only acceptance; the operation is not treated as
filled until the final transaction event or operation status and a fresh
snapshot confirm the resulting state.

The existing strategy engine remains analysis-only. Its session, news, and
execution-price evidence are deliberately false in the derived context until
reliable independent providers are connected. Missing evidence means NO TRADE.
Do not connect an always-true preflight callback or bypass the execution
journal gates. Before production demo automation, the strategy, approved risk
rules, durable journal, broker events, and final fill/protection reconciliation
must be integrated in one reviewed backend service.
