#!/usr/bin/env python3
"""Reject changes to locked ISAAC application/trading systems without explicit approval."""
import os
import subprocess
import sys

base = os.environ.get("ISAAC_DIFF_BASE", "")
head = os.environ.get("ISAAC_DIFF_HEAD", "HEAD")
subject = os.environ.get("ISAAC_COMMIT_SUBJECT", "")

if not base or set(base) == {"0"}:
    print("No prior commit is available for this push; protected-file diff check skipped.")
    sys.exit(0)

changed = subprocess.check_output(
    ["git", "diff", "--name-only", f"{base}...{head}"], text=True
).splitlines()

protected_exact = {
    "app/src/main/java/com/mutebiisaacai/MainActivity.kt",
    "app/src/main/java/com/mutebiisaacai/ProfessionalSettings.kt",
    "app/src/main/java/com/mutebiisaacai/IsaacApprovedTradingDashboard.kt",
    "app/src/main/java/com/mutebiisaacai/IsaacTradingConnectionPanel.kt",
    "app/src/main/java/com/mutebiisaacai/IsaacTrustedBackendClient.kt",
    "app/src/main/java/com/mutebiisaacai/IsaacDiagnosticWorkerClient.kt",
    "app/src/main/java/com/mutebiisaacai/IsaacBackendTokenVault.kt",
    "app/src/main/java/com/mutebiisaacai/IsaacDiagnosticTokenVault.kt",
}
protected_prefixes = ("strategy/", "execution/", "exness_api/", "backend/", "cloudflare_diagnostic/")
touched = [p for p in changed if p in protected_exact or p.startswith(protected_prefixes)]

if touched and "[APP-SYSTEMS-UNLOCK-APPROVED]" not in subject:
    print("BLOCKED: locked ISAAC system files changed without explicit user unlock approval:")
    for path in touched:
        print(f" - {path}")
    print("Stop and request approval to unlock the exact protected system.")
    sys.exit(1)

print("ISAAC system boundary check passed; no protected files changed.")
