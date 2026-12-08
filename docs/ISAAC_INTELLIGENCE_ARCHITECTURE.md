# ISAAC Intelligence and Goal Execution Architecture

## Purpose

ISAAC accepts natural-language goals, routes knowledge questions to an AI provider, plans phone actions, observes the result, recovers from failures and verifies completion. The Android app remains the coordinator; cloud providers supply advanced language reasoning.

## Implemented in this change

- `TaskUnderstandingEngine` classifies requests as phone control, knowledge, research or multimodal and assigns a lightweight complexity level.
- `IntelligenceRouter` invokes configured providers, classifies quota/network/authentication/service errors and can continue to an explicitly configured fallback provider.
- The current Android conversation path registers **Groq only**. No secondary provider credentials or backend endpoint are configured, so automatic provider failover is not active in the shipped app yet.
- `TaskOrchestrator` separates the user's original goal from individual actions and persists a bounded checkpoint (goal, status, action history and screen fingerprints) using private SharedPreferences.
- Failed or successful actions are not repeated against an unchanged screen. The planner gets a chance to choose a different strategy; repeated blocked attempts pause safely.
- Adaptive planning receives the task route, complexity and evidence-inspection criteria. It must not claim it inspected a video or image unless content was actually available.
- Existing Brain, Hands, Eyes, Working Space and security controls remain the execution foundation.

## Important capability boundaries

- Request classification is not itself video/image understanding. Actual multimodal inspection requires a supported content source (for example accessible captions, extracted frames or a configured video-analysis service). The current phone automation cannot infer video contents from a title alone.
- Research search and source inspection still depend on accessible websites and app UI. A search result being opened is not proof that its claims are correct.
- The AI provider interface supports multiple configured providers, but only Groq is currently registered in the app. A real fallback requires a second provider and credentials or a secured backend.
- The current build injects `GROQ_KEY` into Android BuildConfig. This means the key is packaged in the APK and can be extracted by a determined user. Do not distribute a production APK with a long-lived private provider key embedded in it. The proper production fix is a secured backend proxy with server-side secrets; this repository does not currently contain a deployed backend endpoint.
- Android may stop the process or restrict background UI interaction. Checkpoints allow a paused task to resume, but do not guarantee unattended execution while the phone is locked, powered off or the target app blocks automation.

## Validation expectations

Run unit tests, lint, emulator launch/instrumentation tests and APK assembly on the exact final commit. Real-device tests are still required for app-specific accessibility trees, permissions, long-running foreground behaviour and actual task completion.
