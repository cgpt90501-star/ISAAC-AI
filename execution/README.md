# ISAAC-AI Execution Lifecycle Foundation

This package defines the fail-closed order-intent lifecycle and a durable SQLite
journal for the future Exness execution service.

## Safety boundary

- This is **not** an Exness API adapter and cannot send orders.
- No credentials, API keys or signing material are stored in the journal.
- Only EURUSD DEMO intents can be created.
- Every preflight gate must explicitly pass before an intent can enter
  ORDER_PENDING.
- ORDER_PENDING is not a fill. BROKER_CONFIRMED requires an explicit broker
  confirmation and broker order identifier.
- Ambiguous outcomes require reconciliation before returning to OBSERVING.
- Duplicate intent IDs and idempotency keys are rejected by database constraints.

## Required next integration

Implement a separately reviewed server-side Exness adapter using the current
official API specification. It must discover the account Access Point, use
least-privilege API scopes, sign requests without exposing private signing
material to the Android client, observe dynamic rate limits, and reconcile
broker orders/deals/positions. No Android order submission path should be
added until that service exists and is verified.

The Android app remains a control/display client. The Figma display will later
bind to the service's authenticated state and event stream; it must not invent
local broker states.

## Tests

Run:

```bash
python -m unittest discover -s strategy -p "test_*.py"
python -m unittest discover -s execution -p "test_*.py"
```

No live or demo order can be placed by this package.
