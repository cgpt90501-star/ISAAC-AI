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
python -m unittest exness_api.test_read_only_client exness_api.test_market_data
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

- Read-only REST operations only. No order placement, modification,
  cancellation, or position management exists.
- No WebSocket client is implemented in this slice.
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
