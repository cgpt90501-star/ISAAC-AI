# Exness API read-only adapter

This is the first server-side Exness integration slice. It implements the
official Ed25519 signed GET flow for account Access Point discovery and account
readback. It has **no order-placement methods**.

## Run only in a trusted backend

Do not package this module in the Android APK. Exness explicitly prohibits
exposing signing secrets in mobile apps, browser code, public repositories or
client-side scripts. Store credentials in the selected backend's secret manager
or protected runtime environment; never paste them into ChatGPT or commit them.

Required environment:
- `EXN_API_KEY`
- `EXN_PRIVATE_KEY` (128-character Exness key or unencrypted PKCS#8 PEM)
- `EXN_ACCOUNT_ID`
- `EXN_DISCOVERY_BASE_URL` (HTTPS Gateway host from the Exness DNS widget)

Run the read-only smoke test from a secured backend environment after the
account and key scopes have been confirmed:

```bash
python -m pip install -r exness_api/requirements.txt
python -m exness_api.read_account
```

The account response must be redacted before any data is sent to the Android
client. Do not log signed headers, keys, tokens, or raw credential-bearing
responses.

## Deliberate limitations

- Only signed GET access-point discovery and account readback are implemented.
- No WebSocket stream, historical candles, order creation, order modification,
  order cancellation, or position management is implemented here.
- No account eligibility is assumed; the user must verify the exact account
  and permissions in Exness Personal Area.
- No request should be sent until the service is deployed in a trusted backend.
