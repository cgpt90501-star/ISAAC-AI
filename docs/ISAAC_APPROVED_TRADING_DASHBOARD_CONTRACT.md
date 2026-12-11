# ISAAC-AI Approved Trading Dashboard — Implementation Contract

**Owner:** Mutebi Isaac  
**Approved visual reference:** User-provided square ISAAC-AI dashboard screenshot, 11 December 2026  
**Target:** Android phone, Samsung Galaxy A10s / Android 11  
**Repository branch:** `isaac-reliable-agent-dev-2026-12-09`  
**Status:** Approved design contract; implementation and device validation remain pending.

## 1. Non-negotiable visual direction

Rebuild the existing trading workspace presentation to match the user's approved screenshot. Do not substitute a different dashboard concept, avatar, logo, color language, or unrelated background.

Preserve the recognizable composition:
- ISAAC-AI crown/wordmark and compact account/connection summary at the top.
- EURUSD instrument, quote, timeframe controls and candlestick chart.
- Existing ISAAC-AI avatar and assistant/market commentary panel.
- BUY SETUP / SELL SETUP / NO TRADE area, with confidence represented only when a validated scoring model supports it; never call a confluence score a probability of profit.
- Market Analysis, Trade Levels and Risk Control panels.
- Start Robot, Pause and Stop controls, plus a distinct emergency lock.
- Performance Today, Open Positions, Account Protection and Market News panels.
- Bottom navigation: Home, Markets, Strategy, History, Settings.
- Dark navy/black background, electric blue highlights, gold accents, green/red status colors, luminous panel edges and clear readable typography.

The reference screenshot is a square design reference, not a requirement to force a square viewport. The real Android UI must adapt to the phone's portrait screen, use readable type, and allow deliberate scrolling or subpages for content that cannot fit. Do not shrink text until it becomes unreadable.

## 2. Data integrity rules

All example values shown in the reference image are placeholders. Never ship sample balances, equity, prices, profit, win rates, confidence scores, positions, or news as if they were real.

- Show account values only from a verified broker account response.
- Show prices/candles only from a verified, fresh broker market-data feed.
- Show analysis only when all mandatory evidence is present and valid.
- Show entry/SL/TP only for a fully validated setup, with instrument precision and broker stop-distance rules applied.
- Show open positions and trade history only from broker-confirmed state.
- Show missing/stale/unverified data as an explicit unavailable/connecting/error state; fail closed to NO TRADE.
- Distinguish account connection, market-data connection, robot monitoring, and trade-execution readiness. They are not one status.

## 3. Functional behaviour

- Start: starts the approved monitoring workflow only after user action and required permissions; it must not silently enable live trading.
- Pause: prevents new entries while preserving position monitoring and account-protection checks where the service is active.
- Stop: stops new trading activity and initiates safe shutdown; do not abandon broker reconciliation or leave positions falsely represented.
- Emergency Lock: immediately disables new order submissions and requires deliberate user re-arming.
- Strategy, Risk, History, Markets and Settings navigation must open real screens or clearly labelled disabled/in-development states. No decorative or inert controls.
- Every order state shown in the UI must come from broker confirmation; an HTTP/API acknowledgement alone is not a fill.

## 4. Existing systems to preserve and integrate

Do not delete or disable working components merely to make the new screen look simpler. Audit and reuse, where compatible:
- Existing Kotlin/Compose trading workspace and its tests.
- Trading feed validation and the read-only monitor.
- Python strategy engine and its tests as a reference implementation.
- EURUSD H1/H4 trend + M15 breakout/retest baseline and its fail-closed gates.
- Existing risk sizing and account-protection rules.
- Existing strategy research candidates, keeping each strategy isolated and independently testable.
- Message Reader / ISAAC Eyes integrations only where they remain read-only and do not become an authority for broker prices or account state.
- Existing app navigation and non-trading ISAAC-AI features.

The phone-native Exness API is the only approved broker connection. No external terminal, publisher, or bridge is part of this application.

## 5. Phone-native Exness integration boundary

The intended production architecture is Android app -> secure Android-side API adapter -> Exness Trading API. No desktop, Windows terminal, VPS, external server, or cloud secret store is a dependency for the core robot.

Before implementing the connector:
1. Confirm the user's Exness account is an eligible Exness-platform account in their region. Verify account eligibility and API access directly with Exness before implementation; do not change or fund accounts without explicit approval.
2. Revoke any API private signing key previously exposed in chat. Do not request or accept replacement secrets in chat.
3. Exness's current developer portal says the private signing key must remain in a trusted server-side environment and must not be exposed in mobile apps. Do not store it in Android Keystore or app code. This conflicts with the no-external-server requirement and blocks direct mobile signing until a compliant architecture is approved.
4. Verify Ed25519 signing support on Android 11 and implement request signing against current official Exness specifications.
5. Begin read-only: resolve account Access Point, query API limits, account details and instruments, then validate live market data and WebSocket reconnect behaviour.
6. Keep all order execution disabled until read-only, strategy, risk, broker-specification, duplicate-prevention and reconciliation gates have passed.

## 6. Trading safety invariants

- EURUSD demo-only during development.
- No martingale, grid, averaging down, or lot multiplication.
- No order without a valid broker-accepted stop loss.
- Size from live account currency, contract/tick specifications, volume min/max/step, costs, stop distance and margin.
- Reject if minimum broker volume exceeds the approved risk budget.
- Enforce daily loss, equity drawdown, max positions, trade count, spread, volatility, margin and exposure checks before every order.
- Missing, stale, contradictory, or untrusted data means NO TRADE.
- Ambiguous order result means reconcile broker state before any retry.
- Broker state is authoritative; local state is not proof of execution.
- Do not promise profitability, a target income, or uninterrupted 24/7 phone operation.

## 7. Required implementation and validation sequence

1. Implement the approved visual hierarchy in the existing Compose workspace without replacing the wider ISAAC-AI app.
2. Add responsive layout and functional navigation while retaining the current test tags or updating tests deliberately.
3. Bind existing verified read-only data to the appropriate panels; keep unimplemented account fields explicitly unavailable.
4. Add UI tests for all navigation and controls, empty/loading/error/stale data states, and small-screen rendering.
5. Implement secure API credential storage and read-only Exness connection as a separate, testable layer.
6. Add parity tests against the Python strategy engine and independent risk tests.
7. Only after release gates pass, implement demo execution, idempotency, broker confirmation, reconciliation and recovery.
8. Run existing unit/UI tests and CI. Then validate on the physical Galaxy A10s, including battery, memory, heat, network interruption and Android background restrictions.

## 8. Current baseline observed before this contract

At branch head `82d9c913ade4b4b49a3454c9c750747e26cadd20`:
- The retired trading desk and external-connection implementation are being removed; the approved dashboard is the sole trading presentation.
- The phone-native broker adapter and secure credential vault are not yet implemented.
- `bridge/strategy_engine.py` and tests exist, but strategy evidence is incomplete for production signals and strategies 2–5 remain research candidates.
- `PHONE_ONLY_TRADING_ARCHITECTURE.md` explicitly requires a phone-native architecture and staged release gates.
- Exness API adapter, compliant private-key signing architecture, authenticated account/market data, native order execution and broker reconciliation are not yet implemented. Exness currently documents private signing keys as server-side secrets; the original no-external-server requirement must be reconciled before coding authentication.
- Physical Galaxy A10s validation and profitability evidence are not established.

This contract records the approved destination and safeguards. It is not a claim that the new dashboard or API trading system has already been implemented.
