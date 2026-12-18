# ISAAC system separation and change-control policy

## Two protected systems

1. **Application system** — launcher, home/living-room experience, application preferences, device controls, permissions, accessibility, navigation, and general application settings.
2. **Trading system** — trading dashboard, broker connectivity, credentials, strategy, risk controls, execution lifecycle, and trading backend.

They may communicate only through explicit, narrow interfaces. Neither system may write to, configure, reset, or otherwise mutate the other's state. Trading status may be displayed in the application, but trading code must not own application preferences or device settings. Application preferences must not override trading safety policy.

## Locked by default

Protected files: `app/src/main/java/com/mutebiisaacai/MainActivity.kt`, `ProfessionalSettings.kt`, `IsaacApprovedTradingDashboard.kt`, `IsaacTradingConnectionPanel.kt`, `IsaacTrustedBackendClient.kt`, `IsaacDiagnosticWorkerClient.kt`, `IsaacBackendTokenVault.kt`, and `IsaacDiagnosticTokenVault.kt`. Protected directories: `strategy/`, `execution/`, `exness_api/`, `backend/`, and `cloudflare_diagnostic/`.

A change to a protected area requires direct, explicit user approval before implementation. Before entering either area, explain which system will be changed, the exact files or functions involved, and the reason; then wait for the user's approval. No password, Git unlock phrase, or special commit message is required. The CI boundary step reports protected-file changes for review; it is an audit notice, not the user's authorization. Never use an updater, remote feature pack, or backend response to bypass this rule.

## Safe update boundary

- Feature-only updates are declarative data/configuration, never downloaded executable code, scripts, dex files, or native libraries.
- Feature packs may not contain application preferences, permission requests, trading credentials, risk overrides, or order/execution commands.
- Feature packs must be schema-validated, version-compatible, integrity-checked, staged, and rollbackable before activation.
- Native Android code changes require a separately signed APK with the same application ID and signing identity. Never publish a diagnostic/debug APK as an update for the original app.
- Never ship an APK/update feed until package identity, signing certificate, version monotonicity, and installation compatibility are verified.
- If an update cannot be verified, keep the installed app unchanged and report that the update is unavailable.

## Trading safety

No updater or application setting may enable order placement, weaken risk limits, change DEMO-only restrictions, or bypass trading preflight. Trading remains fail-closed and read-only unless separately authorized and fully validated.

## Scope discipline

Updater, branding, documentation, and release-workflow changes must not modify protected application settings or trading implementation. Keep the gold/black trading display and existing application settings unchanged unless the user explicitly unlocks the relevant protected system.
