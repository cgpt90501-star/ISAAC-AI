# ISAAC-AI Execution Lifecycle Foundation

This package defines the fail-closed order-intent lifecycle and a durable SQLite
journal for the future Exness execution service.

## Safety boundary

- This is **not** an Exness API adapter and cannot send orders.
- No credentials, API keys or signing material are stored in the journal.
- Only EURUSD DEMO intents can be created.
- Every preflight gate must explicitly pass before an intent can enter
  ORDER_PENDING.
- ORDER_PENDING is not a fill. Exness ACK `operation_id` and matching
  `client_request_id` are durably recorded while the intent remains pending.
- BROKER_CONFIRMED requires a final broker confirmation, broker order and
  position identifiers, and positive filled volume.
- Ambiguous outcomes require reconciliation before returning to OBSERVING.
- Duplicate intent IDs and idempotency keys are rejected by database constraints.

## Required next integration

The separate `exness_api` package now contains authenticated tick/event
streams and a signed demo-gated trading transport. It is not yet wired to this
journal as a production execution service. The remaining integration must
correlate each ACK and transaction event with the journal, reconcile final
fills and broker-confirmed SL/TP, observe dynamic rate limits and margin/HMR,
and bind a verified operator-confirmed demo account. No production preflight
provider, session/news feed, or trusted backend deployment is configured.

The Android app remains a control/display client. The Figma display will later
bind to the service's authenticated state and event stream; it must not invent
local broker states.

## Tests

Run:

```bash
python -m unittest discover -s strategy -p "test_*.py"
python -m unittest discover -s execution -p "test_*.py"
```

This package itself cannot send orders. The separate Exness trading transport
remains disabled unless the demo binding and independent preflight are present.
