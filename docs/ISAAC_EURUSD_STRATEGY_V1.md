# ISAAC EURUSD Strategy V1 — Research and Demo Acceptance Specification

Status: strategy specification approved for implementation; existing Python decision engine is analysis-only and the MT5 publisher does not yet provide all required evidence. Until integration tests pass, the expected signal remains NO TRADE. This document does not enable broker execution.

## Objective

Detect high-quality EURUSD opportunities in both directions without forcing trades. The engine must expose early WATCH states so a developing setup is visible, then issue a confirmed BUY SETUP or SELL SETUP only after all entry, market-quality, news and risk gates pass. Missing or contradictory information always means NO TRADE.

No strategy can guarantee that it will detect every profitable move or never miss an opportunity. This design favors transparent evidence, timely alerts and controlled risk over false certainty.

## Market and data scope

- First instrument: EURUSD, including a broker suffix only at the MT5 publisher boundary; normalize to EURUSD in the bridge.
- First account mode: DEMO only.
- Directional context: H4 and H1.
- Setup and entry confirmation: closed M15 candles only.
- Evaluate on each newly closed M15 candle, and refresh quote/data-health checks between closes. Do not create duplicate signals from the same candle.
- Required source: MT5 quote and OHLC/indicator data with source timestamps. Do not infer candles from screen pixels or accessibility text.
- All candle calculations use completed bars; never use the still-forming candle to confirm a signal.

## BUY and SELL model

The rules are symmetric.

### 1. Directional bias

BUY bias requires:
- H4 close above H4 EMA50 and EMA200.
- H1 close above H1 EMA50 and EMA200.
- H1 market structure showing higher swing highs and higher swing lows.

SELL bias requires the inverse: closes below both EMAs on H4 and H1, with lower swing highs and lower swing lows.

If timeframes disagree, structure is ambiguous, or indicator history is incomplete, remain NO TRADE.

### 2. Setup discovery and early warning

Track the most recent confirmed H1 support/resistance zone using completed H1 bars. Emit a BUY WATCH or SELL WATCH when directional bias is valid and price is approaching the corresponding level with acceptable spread and volatility.

A WATCH is an early observation only. It is not an order instruction. It should show the level, distance, timeframe, and the evidence still missing.

### 3. Breakout confirmation

A BUY candidate requires a completed M15 close above confirmed H1 resistance by a buffer that accounts for current spread and instrument tick size. A SELL candidate requires a completed M15 close below confirmed H1 support by the corresponding buffer.

Reject a wick-only break, a close that immediately returns inside the level, excessive spread, abnormal volatility, or a move that is already too extended from the M15 EMA50.

### 4. Retest and candle confirmation

After the breakout, allow a bounded retest window of up to three completed M15 candles. A BUY retest must test the broken resistance area and close back above it; a SELL retest must test broken support and close back below it.

Require a directional confirmation candle (engulfing body or pin-bar rejection) after the retest. If the retest fails, the setup expires. Never chase an expired breakout.

### 5. Momentum and volatility filters

- RSI14 M15 BUY zone: 45–65.
- RSI14 M15 SELL zone: 35–55.
- H1 ADX14 minimum: 18, with higher readings preferred but not required as a standalone entry.
- ATR14 must be valid and within configurable minimum/maximum volatility bounds.
- Reject overextended entries, low-liquidity conditions and spread above the configured maximum.
- Indicator values must be calculated from closed bars and independently checked for valid numeric ranges.

### 6. Session and news protection

Only evaluate confirmed entries during configured liquid sessions. Session times must be explicit and timezone-aware; do not assume the phone's local timezone equals broker server time.

A trusted economic-calendar source must confirm that no high-impact EUR or USD event is inside the configured blackout window (initially 30 minutes before through 30 minutes after). If calendar data is unavailable, stale, or ambiguous, the engine must block confirmed entries. A guessed news-clear flag is forbidden.

### 7. Entry, stop and target validation

Before a confirmed setup is exposed as eligible for execution:
- Use the current executable side of the quote (ask for BUY, bid for SELL), not a stale candle close.
- Place the proposed stop beyond the retest swing invalidation point, with an ATR-based safety buffer.
- Require a minimum planned reward-to-risk ratio of 1.8:1.
- Reject if the stop distance is zero, too small for broker stop-level rules, too wide for the risk budget, or the quote moves beyond the allowed slippage/entry-chase threshold.
- Calculate volume from live broker tick size, tick value, minimum/maximum volume, volume step, free margin and account equity. If minimum broker volume exceeds the risk budget, reject the trade rather than rounding risk upward.

## Signal quality and alerting

Expose states separately:
- NO TRADE — required evidence is absent, contradictory, unsafe or expired.
- BUY WATCH / SELL WATCH — directional context exists and price is approaching a level; not an entry.
- BUY SETUP / SELL SETUP — breakout, retest, confirmation and all market-quality gates pass.
- BLOCKED — account risk, news, session, stale data, spread or broker constraints prevent an otherwise valid setup.

A confluence score is a rule-coverage score, not a probability of profit. Show the exact passed and failed checks; never label it a win probability. Send one alert per setup/candle and suppress duplicates. A setup expires after three M15 closes or immediately when its invalidation level is breached.

## Risk limits for initial DEMO validation

Initial conservative defaults:
- Risk per trade: 0.25% of equity; hard ceiling 0.5%.
- Maximum open positions: 1.
- Maximum new entries per day: 2.
- Stop for the day after 2 losing trades or 2% daily equity loss, whichever occurs first.
- Weekly equity loss stop: 4%.
- Peak-to-trough equity drawdown stop: 8%.
- No martingale, grid, averaging down, lot multiplication or automatic recovery trades.
- Never widen an existing stop to increase risk.
- STOP prevents new entries and cancels pending strategy actions; closing existing positions is a separate, explicit action requiring its own confirmation and audit record.

These are test defaults, not a promise of safety or profitability. Validate broker contract specifications and demo results before considering any live account.

## Required test programme

1. Unit tests for bullish and bearish trend, structure, breakout, retest, candle patterns, RSI, ADX, ATR, spread, session, news and risk gates.
2. Negative tests for missing fields, stale/future timestamps, malformed candles, conflicting timeframes, false breakouts, failed retests, expired setups and unavailable calendar.
3. Boundary tests for stop distance, reward-to-risk, broker minimum lot, margin, spread and slippage.
4. Historical walk-forward tests across trending, ranging, high-volatility and news periods; include realistic spread, commission and slippage.
5. Demo forward test with signal timestamps, evidence, proposed entry/SL/TP, skipped-trade reasons, duplicates, fills and reconciliation.
6. Measure missed eligible setups, false positives, expectancy after costs, maximum drawdown, consecutive losses and signal latency. Do not tune only for win rate.
7. Keep broker order execution disabled until the above tests pass and a separate execution design has duplicate-order protection, idempotency, order/fill/position reconciliation, kill switch and audit trail.

## Current implementation gap

The existing `bridge/strategy_engine.py` contains a preliminary deterministic H1/H4 + M15 breakout/retest evaluator and account-risk/volume primitives. Its tests use synthetic `strategy_context`. The current `mt5/ISAAC_MT5_DEMO_PUBLISHER.mq5` sends quotes, closed M15 candles and selected indicators, but does not yet publish complete independently verified H1/H4 structure, retest/pattern context, session/news clearance, or executable stop/target evidence. The bridge therefore correctly returns NO TRADE for the current publisher feed.

The next implementation stage is to calculate and publish the missing market evidence, derive WATCH/SETUP/BLOCKED states in the bridge, add the test matrix above, and validate the publisher in MetaEditor and on a DEMO terminal. This stage must remain read-only. No order submission is authorized by this specification.
