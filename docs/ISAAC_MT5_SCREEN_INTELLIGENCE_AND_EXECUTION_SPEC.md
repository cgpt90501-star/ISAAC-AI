# ISAAC-AI — MT5 Screen Intelligence and Verified UI Execution
**Project:** Existing ISAAC-AI Android application  
**Repository:** `cgpt90501-star/ISAAC-AI`  
**Development branch:** `isaac-reliable-agent-dev-2026-12-09`  
**Owner:** Mutebi Isaac  
**Date:** 10 December 2026  
**Status:** Architecture and implementation specification — not a claim that automated execution is already implemented or validated.

---

## 1. Main objective

Upgrade the **existing Trading Display** so that MT5 remains visible and usable as an ordinary trading terminal while ISAAC-AI operates behind the scenes as a continuously observing, reasoning and carefully controlled trading assistant.

The intended user experience is a normal MT5 terminal: chart, prices, indicators, account information, trade controls, open positions and history remain visible. In the same existing Trading Display, ISAAC-AI observes the terminal, interprets market/account information, evaluates its configured strategy, identifies the correct controls and — only when the required mode, permissions, safeguards and validation are satisfied — uses the visible terminal interface to open, monitor, modify or close a trade.

This is **screen-based trading automation**, not a native MT5 Expert Advisor. Exness MT5 WebTerminal does not run desktop MT5 EAs. The proposed execution route is Android UI interaction with the user-visible WebTerminal, using Accessibility actions where possible and screen-coordinate gestures where necessary. This route is more fragile than a native broker API or desktop EA and must be treated accordingly.

The long-term goal is autonomous demo execution after validation. Live execution must remain disabled until a separate, documented release gate is passed.

## 2. Non-negotiable project constraints

1. Work only in the existing repository and branch named above unless the owner explicitly authorizes a change.
2. Preserve the current ISAAC-AI app, navigation, Working Space, Trading Display and existing workflow. Do not create a replacement app, second trading screen, duplicate workflow or parallel architecture.
3. Upgrade the current Trading Display in place.
4. Preserve its established composition: large MT5 terminal area, live Eyes/AI observation and activity area, and compact signal/results area. Preserve the existing swipe/navigation behavior.
5. No conversation or repeated voice command is required to observe, analyse or run the trading monitor. Keep Start/Stop and status controls in the existing display.
6. Remove only the trading display's dependency on voice commands. Do not remove unrelated voice-command, microphone, hands-free or general assistant features.
7. Retain the VPS/MT5 bridge as a future supported data route. Do not delete it or silently replace it with screen reading.
8. Keep Exness credentials private. Never request, store or transmit the user's Exness Personal Area password or MT5 trading password to an AI model, analytics service or an untrusted bridge. The user signs in directly on the official broker terminal.
9. Do not claim a feature works until it has been built, tested and its result verified. Mark capabilities as implemented, partial, blocked or not yet implemented.
10. Optimize for the user's Samsung Galaxy A10s / Android 11 and other low-resource Android devices.

## 3. Existing architecture to extend

The existing project already contains relevant foundations:
- `TradingWorkspace.kt`: current Trading Display, Exness-hosted WebTerminal, terminal controls, observation area and bridge settings.
- `IsaacAccessibilityService`: current source for accessible screen text.
- `IsaacTradingMonitorService.kt`: existing foreground, read-only bridge monitor.
- `Brain.kt`: reasoning and decision foundation.
- `Hands.kt`: action execution foundation.
- Existing Eyes/Brain/Hands and task-orchestration architecture.
- Existing MT5 bridge protocol and EURUSD strategy research specification.

Extend and connect these existing components. Avoid creating competing Eyes, Brain or Hands implementations. Before editing, trace the current call paths, permissions, lifecycle, service declarations and tests so new functionality uses the actual existing architecture.

## 4. Eyes — dual-source continuous perception

The Eyes subsystem must combine two independent sources of screen understanding.

### 4.1 Visual screenshot perception

Use Android's supported screen-capture mechanism, such as MediaProjection, after the required user consent and foreground-service requirements have been satisfied.

Analyse captured frames with an appropriate combination of:
- OCR for words, prices, symbols, labels, account figures and terminal messages.
- Computer vision for chart regions, candles, indicator lines, buttons, icons, panels and visual state.
- Layout/object detection for bounding boxes and screen coordinates.
- Frame-to-frame comparison to detect meaningful changes without repeatedly processing identical content.

The system must identify when text is too small, blurred, hidden, clipped or ambiguous. It must not invent values to fill gaps.

### 4.2 Android Accessibility perception

Extend the existing Accessibility reading path to collect available:
- Visible text and content descriptions.
- Button, text-field, tab and other control roles.
- Element bounds and screen positions.
- Enabled, selected, checked and focused states where exposed.
- Window and content-change events.
- Interactive actions supported by each node.

Do not assume every chart or canvas exposes its graphics as Accessibility nodes. Do not assume that an absent node means the visible object is absent.

### 4.3 Perception fusion

Combine both sources into a single current screen model. For each recognized item, retain:
- Stable identity for the current screen state.
- Recognized text or object class.
- Element role/type.
- Bounding rectangle and coordinate space.
- Source evidence: Accessibility, OCR, visual model or multiple sources.
- Confidence and ambiguity state.
- Visible/enabled/interactable status, when known.
- Observation timestamp and screen/frame version.

Resolve disagreements by checking the latest frame and available node data. Never treat OCR text alone as proof that a control is clickable. Never treat a stale Accessibility node or old coordinate as current.

### 4.4 Continuous observation

While the Trading Display monitoring session is active and Android permits it:
- Observe screen and accessibility changes continuously.
- Refresh the unified screen model when meaningful changes occur.
- Detect new, removed, moved and updated objects.
- Keep a timestamped observation stream for the existing AI activity panel.
- Use event-driven updates, frame throttling and change detection to conserve CPU, RAM, battery and data.
- Recover safely from capture interruption, permission revocation, WebView reload, terminal navigation and service restart.
- Clearly display PAUSED, PERMISSION REQUIRED, SCREEN UNAVAILABLE or RECONNECTING states rather than pretending observation continues.

Do not promise uninterrupted 24/7 operation. Android lifecycle rules, battery management, device shutdown, network loss and broker/session timeouts can interrupt it. Validate sustained operation on the actual device.

## 5. Brain — terminal understanding and trading decisions

The Brain consumes the fused screen model and, when available, the separately authenticated MT5 bridge feed.

It must distinguish:
- Symbol and timeframe.
- Bid, ask and spread.
- Chart candles and market structure.
- Indicators and their values.
- Account balance, equity, margin and free margin.
- Current positions and pending orders.
- Position size, entry price, stop loss and take profit.
- Broker notices, rejected orders, margin warnings and connection state.
- Terminal controls versus market data.

### 5.1 Evidence and freshness

Every decision must record the evidence used, source, timestamp, symbol, timeframe and confidence. Market values must be fresh and mutually consistent. If screen evidence and bridge evidence disagree, become stale or refer to different symbols/accounts, return NO TRADE and investigate.

A chart screenshot is not a substitute for reliable tick history or closed-candle data when the strategy requires precise numerical calculations. Prefer the authenticated bridge or a trusted market-data feed for calculations; use the screen to cross-check the visible terminal state.

### 5.2 Strategy separation

Keep strategy rules in the existing strategy specification/engine rather than burying them in screen-recognition or tapping code. The current EURUSD strategy research document remains the source for its stated demo-only strategy rules until formally revised.

The Brain must return an explicit decision such as:
- NO TRADE.
- BUY candidate.
- SELL candidate.
- MONITOR OPEN POSITION.
- CLOSE POSITION.
- PAUSE — DATA/SCREEN/ACCOUNT UNCERTAIN.

A model-generated opinion alone is never sufficient authorization to send an order. Hard-coded risk and validation rules must independently approve the proposed action.

## 6. Hands — target localization and visible terminal interaction

Hands must execute only a validated, structured trading action from Brain and the trading safety controller. Hands must not invent trade direction, size or coordinates.

### 6.1 Two interaction methods

**Preferred: Accessibility element action**
- Locate the intended control by its role, accessible name, state and current bounds.
- Reconfirm that the node belongs to the current terminal window and current screen version.
- Use the supported Accessibility action when available.

**Fallback: visual coordinate gesture**
- Use the latest screenshot's detected bounding box.
- Convert coordinates correctly for screen density, WebView scaling, zoom, viewport and device orientation.
- Recheck the frame immediately before the gesture.
- Tap only when the target is unique, visible and above the configured confidence threshold.
- Reject ambiguous, overlapping, stale or obscured targets.

Use Android's official Accessibility gesture APIs for permitted gestures. Do not use hidden APIs, root-only methods or security bypasses.

### 6.2 Trade workflow state machine

Implement explicit states, not a loose sequence of taps:

1. IDLE — no trade action pending.
2. OBSERVING — collecting current screen and market evidence.
3. CANDIDATE — Brain proposes an action.
4. VALIDATING — symbol, account mode, quote freshness, spread, volume, margin, SL/TP and risk are checked.
5. READY — exact action and intended terminal controls are identified.
6. EXECUTING — one authorized UI action is in progress.
7. VERIFYING — observe the resulting terminal state.
8. CONFIRMED — broker terminal visibly confirms the intended order/position change and independent evidence agrees.
9. FAILED/UNCERTAIN — no blind retry; reconcile actual account state first.
10. PAUSED/STOPPED — no further automated actions.

Use unique action IDs and a persistent execution journal to prevent duplicate orders after a timeout, process restart, lost acknowledgement or screen change.

### 6.3 Opening a trade

Before interacting with Buy or Sell:
- Confirm the correct broker account and DEMO mode.
- Confirm the expected symbol and chart.
- Confirm quote freshness and spread.
- Calculate permitted volume from verified account and symbol specifications.
- Verify minimum/maximum lot, lot step, contract size, tick value, margin and stop-distance constraints from the broker/terminal.
- Require a valid stop loss and take profit according to the selected strategy and risk policy.
- Recalculate worst-case monetary risk.
- Confirm no duplicate or conflicting position/order exists.
- Verify the order ticket's direction, symbol, volume, SL and TP before the final submit action.

After submission, inspect the terminal's confirmation and Trade/Positions state. A tap or closed dialog is not proof of a successful order.

### 6.4 Monitoring and closing a trade

Continuously reconcile the intended position with the actual visible terminal and, when available, bridge/account data.

Before modifying or closing:
- Identify the exact position by ticket/identifier, symbol, direction and volume.
- Confirm it is still open and has not already been closed or modified.
- Apply the strategy's exit rules and hard risk limits.
- Verify the resulting terminal state and account history where available.

Never repeatedly tap Close because the first attempt appears slow. Reconcile the position first to avoid duplicate or unintended actions.

## 7. Trading safety controller

Trading safety is independent of the AI model and screen-recognition confidence.

### Required initial operating policy
- DEMO ONLY for development and acceptance testing.
- EURUSD only for the first validated strategy integration, following the existing strategy specification.
- No martingale, grid, averaging down or automatic lot multiplication.
- No order without a broker-valid stop loss.
- Enforce configured maximum risk per trade, daily loss, equity drawdown, open-position count, margin use and spread limits.
- Reject stale quotes, missing candles, uncertain account mode, unknown symbol specifications, conflicting evidence and unverified terminal state.
- Prevent duplicate orders and concurrent conflicting actions.
- Provide a prominent STOP control that cancels pending actions and disables new execution.
- Preserve an execution log of decision, evidence, validation, action and result.

Do not hard-code a lot size that is assumed safe for every account or instrument. Obtain actual symbol specifications and calculate risk using the account currency and broker contract details.

### Live trading release gate

Live mode must remain unavailable until all of the following are separately reviewed and approved:
- Demo end-to-end execution is repeatedly successful.
- Order and close verification are reliable.
- Risk calculations are independently tested against broker specifications.
- Duplicate-order, stale-data, misclick, timeout and recovery tests pass.
- A clear user-controlled live-mode authorization exists.
- The live-mode risks and limitations are shown to the user.

A screen-recognition confidence score must never bypass the trading safety controller.

## 8. Existing Trading Display experience

Preserve the established layout and improve its existing panels in place:

**MT5 terminal area**
- Keep the Exness-hosted MT5 WebTerminal inside the existing working area.
- Keep desktop-layout request, zoom, reload and back-to-desk controls where they fit the phone.
- Keep login on the official Exness-hosted page; user enters credentials directly.
- Keep MT5 usable manually at all times.

**Eyes / AI observation area**
- Show concise live observations, timestamps and source status.
- Distinguish observed facts from AI interpretations and proposed actions.
- Show confidence/uncertainty and stale-data warnings.
- Show what Hands is about to do, doing, and has verified.

**Signal / results area**
- Show NO TRADE or the current candidate/position state.
- Show symbol, direction, volume, entry, SL, TP and risk only when verified.
- Show actual execution result separately from a proposed signal.

**Controls**
- Start/Stop observation and execution from the existing display.
- Keep observation-only and demo-execution modes clearly distinct.
- Provide an emergency stop.
- No repeated voice command or chat conversation is required to keep the trading system working.
- Do not remove voice and microphone functions elsewhere in ISAAC-AI.

## 9. WebTerminal, bridge and capability boundaries

The Exness MT5 WebTerminal is the current visible terminal route. It supports manual browser-based trading but does not run desktop MT5 Expert Advisors. Screen automation therefore interacts with the visible controls; it is not an EA and can fail if the terminal layout, page, zoom, session or broker UI changes.

Keep the existing read-only VPS/MT5 bridge as an independent future data source. The bridge may provide more reliable bid/ask, candles, account and position data than screenshot OCR. Its current protocol explicitly defines read-only behavior; do not silently change it into an order endpoint. Any future authenticated execution API would require its own protocol, security review, authorization and tests.

Do not scrape credentials, bypass broker controls, inject untrusted scripts into the terminal, or represent a UI tap as a broker-confirmed transaction.

## 10. Galaxy A10s performance requirements

Design for limited CPU, RAM, battery and mobile connectivity:
- Capture/process only when the monitoring session is active and authorized.
- Use event-driven Accessibility updates and adaptive screenshot frequency.
- Prefer lightweight OCR/object detection locally for routine reading.
- Avoid loading a large vision model continuously on the phone.
- Escalate only selected ambiguous frames for heavier analysis when network and privacy policy permit.
- Bound image sizes, frame buffers, logs and retained history.
- Avoid blocking the UI thread.
- Handle low memory, thermal pressure, network loss and app lifecycle changes.
- Make monitoring state visible and recoverable without silently resuming order execution.

## 11. Permissions and user trust

- Request MediaProjection consent using Android's supported flow.
- Use the existing Accessibility Service and its explicit Android Settings enablement flow.
- Explain why each permission is required and provide a direct route to the relevant Android settings screen.
- Respect revocation immediately.
- Use a visible ongoing notification when a foreground service is required.
- Do not capture or act on unrelated apps unless the user has explicitly enabled and authorized that scope.
- Do not capture secure/password fields for AI processing.
- Do not store terminal passwords or account credentials in logs, screenshots, analytics or model prompts.

## 12. Testing and acceptance criteria

Build and test incrementally. Do not jump directly to autonomous trading.

### Phase A — baseline and regression
- Inspect current TradingWorkspace, Accessibility service, monitor service, Brain, Hands, permissions, navigation and existing tests.
- Record current behavior and preserve all existing workflows.
- Ensure the existing terminal still loads, zooms, reloads and returns to the desk.

### Phase B — Eyes only
- Test OCR on symbol, bid/ask, timeframe, balance, equity and terminal labels.
- Test Accessibility text and control extraction.
- Test combined perception and disagreement handling.
- Test changed layouts, zoom, rotation, scrolling, reload and low-quality frames.
- Confirm no order action can occur in this phase.

### Phase C — target localization only
- Identify test controls and show their bounds/coordinates in a diagnostic mode.
- Compare Accessibility target bounds with screenshot detections.
- Test moving/resizing controls and stale coordinate rejection.
- No trade submission.

### Phase D — harmless interaction
- Test non-trading controls such as tabs, zoom and reload.
- Verify every action by observing the resulting screen.
- Test misclick prevention, timeouts and emergency stop.

### Phase E — demo execution
- Use an Exness MT5 DEMO account only.
- Begin with supervised, explicitly authorized test orders.
- Test open, reject, modify, stop-loss/take-profit visibility, close, duplicate prevention and recovery.
- Reconcile the UI with broker-confirmed positions/history.
- Repeat across sessions and terminal reloads.

### Phase F — demo autonomy evaluation
- Only after Phases A–E pass, test the configured demo-only autonomous mode with strict limits.
- Record every decision, action and verified result.
- Measure false detections, wrong-target attempts, order mismatch, missed exits, duplicate attempts, latency, resource use and interruptions.
- Any uncertain action must fail closed and pause execution.

### Release evidence
For each phase, record commit SHA, build result, test result, device/Android version, known limitations and screenshots/logs with credentials removed. A successful APK build alone is not proof of functional trading automation.

## 13. Implementation order

1. Trace and document existing Eyes, Brain, Hands, TradingWorkspace and Accessibility call paths.
2. Add a unified screen observation model and source metadata.
3. Improve Accessibility extraction and lifecycle handling.
4. Add user-consented screenshot capture and a lightweight perception pipeline.
5. Fuse both sources and display verified observations in the existing Eyes panel.
6. Add confidence-aware target localization and diagnostic overlays/logging.
7. Add verified harmless UI interactions through existing Hands architecture.
8. Add the trading safety controller and explicit execution state machine.
9. Add demo-only order open/monitor/close interaction and independent verification.
10. Run the complete test matrix and device validation before considering any live capability.

## 14. Definition of success

The project succeeds when the user can open the existing Trading Display and see a normal MT5 terminal while ISAAC-AI, without repeated voice instructions, continuously reads and understands available terminal information, distinguishes facts from uncertainty, evaluates the configured strategy, safely identifies the correct controls, executes only authorized demo trades, monitors and closes positions according to verified rules, and confirms every result.

The visual terminal remains the user's normal trading workspace. The Eyes, Brain, Hands, risk controller and verification journal operate behind the scenes, with clear status and emergency control.

**Final rule:** Preserve the existing ISAAC-AI workflow and improve it in place. Never claim that the robot can read every pixel, trade autonomously or run continuously until those exact capabilities have passed real-device and demo-account tests.
