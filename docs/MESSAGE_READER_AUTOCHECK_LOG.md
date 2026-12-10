# Message Reader — Task, Eyes/Hands, and App Checkup Log

## Purpose

Message Reader is the spoken entry point for ISAAC-AI's existing adaptive task coordinator. It must reuse the current Brain → Hands → Eyes loop and must not create a second task engine.

## Supported spoken requests

- "Message Reader, help me play this game."
- "Message Reader, help me play chess."
- "Message Reader, help me edit this video in CapCut."
- "Message Reader, continue."
- "Message Reader, stop task."
- "Message Reader, check my apps."
- "Message Reader, check my app settings."

Task requests are handed to the existing Working Space adaptive task engine. The engine selects one action, executes it through the existing accessibility Hands, observes the accessibility tree again, and replans. It must not claim success until the visible screen provides verifiable evidence.

## Spoken-language understanding

- The offline `SpokenLanguageDictionary` normalizes common conversational phrasing, word spacing, polite prefixes, and frequent app-name variants before local command matching.
- When a non-question phrase still does not match, Message Reader can ask the existing Groq language model to interpret the user's intended command. It accepts only a high-confidence result (0.82 or higher) from a small allowlist: open an app, read/explain a notification, check ISAAC-AI, continue/stop a task, or start an explicitly requested adaptive task.
- The AI interpreter must return an unclear result rather than guessing about message recipients, replies, trading actions, payments, purchases, deletion, or settings/permission changes. It does not send a message or perform a trading action.
- The original spoken phrase is retained for task details; normalization is used for intent matching, not to rewrite the user's words.
- Speech recognition requests the `en-UG` locale. Actual transcription depends on the Android speech-recognition provider and network/device support. Mixed Luganda-English recognition is not guaranteed and must be tested on the target phone.
- The AI interpretation fallback sends the recognized text to the configured Groq service. Do not describe that fallback as offline.

## Existing Eyes and Hands capability

The existing Android AccessibilityService can:
- Read visible accessibility text, hints, view IDs, and exposed controls.
- Click accessible controls, type into a focused non-password field, submit supported search fields, scroll, swipe, long-press, drag, and use Android navigation actions.

It cannot guarantee access to:
- Game boards or controls drawn only into a custom canvas or inaccessible graphics.
- Another app's private database, hidden content, or unexposed controls.
- A complete visual screenshot/vision model of every app.

When the screen is unreadable or the action cannot be verified, pause and ask the user for help. Do not repeat a failed action indefinitely.

## Long-term task reliability

- The original goal and bounded action history are checkpointed in private app storage.
- Checkpoint writes use synchronous commit because the checkpoint is small and must survive process termination.
- Task start, resume, pause, completion/cancellation, action success/failure, task blockers, and explicit user feedback about incorrect results are appended to the private on-device log.
- If the phone is locked or the display is off, adaptive execution pauses and preserves the task.
- A new task must not overwrite an unfinished paused task. Resume it or stop it first.
- Password and editable-field values are excluded from cross-app screen text collection.
- Completion is not reported merely because a click was sent; the existing completion verifier must find visible evidence.

## "Check my apps" quick checkup

The command runs only when explicitly requested. It checks Android-exposed ISAAC-AI capabilities such as notification-listener access, microphone permission, accessibility service enabled/connected state, battery optimisation status, launcher voice preferences, saved task checkpoint state, and the count of launchable apps visible to Android.

It does not:
- Continuously scan the phone.
- Read message bodies or screenshots.
- Inspect every app's private settings or prove that every installed app works internally.
- Read or change Trading Display configuration.
- Change permissions or settings automatically.

The runtime report is appended to the private app file:
`message_reader_diagnostics.jsonl` under the app's internal files directory. The report is shown in the Working Space and a short summary can be spoken by Message Reader.

## GitHub reporting security boundary

The installed Android app does not have a safe authenticated GitHub write connection in this repository. Do not embed a GitHub Personal Access Token in the APK: APK contents can be extracted. Runtime reports are therefore stored locally for now. Automatic GitHub upload requires a secure authenticated backend or a user-authorised GitHub OAuth/App flow. This file is the repository-side maintenance record; it is not silently rewritten by the installed app.

## Trading isolation

The Trading Display and read-only EURUSD DEMO monitor are outside this change. No trading settings, endpoints, tokens, polling logic, order behaviour, or Trading Workspace UI are changed by the Message Reader task bridge.

## Workflow and branch

- Active app source branch: `isaac-reliable-agent-dev-2026-12-09`.
- Primary workflow: `.github/workflows/build.yml` — **Build ISAAC APK**.
- The duplicate development-only workflow was removed so pushes to the active app branch use the primary workflow only.
- The repository's literal `main` branch is the old starter baseline and is 293 commits behind this active app branch (the branches have diverged). Do not replace the active app with that stale baseline or merge without a reviewed migration.
- The primary workflow is being extended to run unit tests, lint, the existing Android display instrumentation tests, and then package the APK.

## Audit entries

### 2026-12-10 — initial Message Reader integration

- Found that Message Reader's foreground voice service was separate from the Working Space adaptive task engine.
- Added a persisted same-app command bridge for START, CONTINUE, STOP, and CHECKUP.
- Connected important task status messages back to the active Message Reader voice service.
- Added explicit spoken routing for game/chess and video-editing requests.
- Added an on-demand capability/settings checkup and local JSONL event log.
- Strengthened task checkpoint durability and pause behaviour for locked-screen, missing accessibility, and unreadable-screen conditions.
- Tightened screen reading to avoid copying editable/password field values.
- Added Android instrumentation checks for opening Message Reader and running the diagnostics report without changing Trading Display preferences.\n- Primary workflow build and emulator verification: pending at time of this entry.
