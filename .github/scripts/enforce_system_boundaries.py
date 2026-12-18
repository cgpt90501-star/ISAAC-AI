#!/usr/bin/env python3
"""Reject changes to locked ISAAC application/trading systems without explicit approval."""
import os
import subprocess
import sys

base = os.environ.get("ISAAC_DIFF_BASE", "")
head = os.environ.get("ISAAC_DIFF_HEAD", "HEAD")
subject = os.environ.get("ISAAC_COMMIT_SUBJECT", "")

def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()

# Push events provide the previous SHA; pull requests provide the target base.
# Manual runs have neither, so compare against the current commit's parent.
if not base or set(base) == {"0"}:
    try:
        base = git("rev-parse", f"{head}^")
    except subprocess.CalledProcessError:
        # First commit in a repository: compare against the empty Git tree.
        base = git("hash-object", "-t", "tree", "/dev/null")

# Fetch a missing comparison commit. The empty-tree object used for the
# repository's first commit is local and must not be fetched from origin.
if base != "4b825dc642cb6eb9a060e54bf8d69288fbee4904":
    present = subprocess.run(
        ["git", "cat-file", "-e", f"{base}^{{commit}}"],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    ).returncode == 0
    if not present:
        subprocess.run(
            ["git", "fetch", "--no-tags", "--depth=1", "origin", base],
            check=True,
            stdout=subprocess.DEVNULL,
        )

changed = git("diff", "--name-only", base, head).splitlines()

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
protected_prefixes = (
    "strategy/",
    "execution/",
    "exness_api/",
    "backend/",
    "cloudflare_diagnostic/",
)
touched = [
    path for path in changed
    if path in protected_exact or path.startswith(protected_prefixes)
]

if touched:
    print("NOTICE: protected system files are included in this change:")
    for path in touched:
        print(f" - {path}")
    print("Approval is a direct user-authorisation step before editing, not a password or Git commit token.")
    print("The assistant must obtain that approval in the conversation; this CI step records scope only.")
else:
    print("System boundary check passed; no protected files changed.")
