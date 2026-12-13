"""Exercise the real local workerd runtime and its Ed25519 Web Crypto FFI.

The production FastAPI worker must boot without secrets and report
503/not_configured. A separate isolated test Worker then signs with a public
RFC 8032 test vector, proving Pyodide-to-Web-Crypto interoperability without
using or requesting any Exness credential.
"""
from __future__ import annotations

import json
import os
import signal
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
STARTUP_TIMEOUT_SECONDS = 120


def _probe(url: str):
    try:
        with urllib.request.urlopen(url, timeout=3) as response:
            return response.status, response.read().decode("utf-8")
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode("utf-8")


def _run_worker(command: list[str], url: str, check, success_message: str) -> bool:
    with tempfile.TemporaryFile(mode="w+b") as worker_log:
        process = subprocess.Popen(
            command,
            cwd=ROOT,
            stdout=worker_log,
            stderr=subprocess.STDOUT,
            start_new_session=True,
        )
        try:
            deadline = time.monotonic() + STARTUP_TIMEOUT_SECONDS
            last_error = "Worker has not answered yet."
            while time.monotonic() < deadline:
                if process.poll() is not None:
                    last_error = f"pywrangler dev exited with code {process.returncode}."
                    break
                try:
                    status, body = _probe(url)
                    if check(status, body):
                        print(success_message)
                        return True
                    last_error = f"Unexpected response: HTTP {status}, body={body[:500]!r}"
                except (OSError, json.JSONDecodeError) as error:
                    last_error = str(error)
                time.sleep(2)

            worker_log.flush()
            worker_log.seek(0)
            log_tail = worker_log.read().decode("utf-8", errors="replace")[-12000:]
            print(last_error, file=sys.stderr)
            print("--- pywrangler dev log tail ---", file=sys.stderr)
            print(log_tail, file=sys.stderr)
            return False
        finally:
            if process.poll() is None:
                try:
                    os.killpg(process.pid, signal.SIGTERM)
                    process.wait(timeout=10)
                except (ProcessLookupError, subprocess.TimeoutExpired):
                    try:
                        os.killpg(process.pid, signal.SIGKILL)
                    except ProcessLookupError:
                        pass
                    process.wait(timeout=5)


def main() -> int:
    production_boot_ok = _run_worker(
        [
            "uv", "run", "pywrangler", "dev",
            "--ip", "127.0.0.1", "--port", "18787", "--inspector-port", "19287",
        ],
        "http://127.0.0.1:18787/health",
        lambda status, body: status == 503 and json.loads(body).get("status") == "not_configured" and json.loads(body).get("journal_ready") is True,
        "Cloudflare FastAPI worker booted and returned expected 503/not_configured with no secrets.",
    )
    if not production_boot_ok:
        return 1

    crypto_ok = _run_worker(
        [
            "uv", "run", "pywrangler", "dev",
            "--config", "wrangler.crypto-smoke.jsonc",
            "--ip", "127.0.0.1", "--port", "18788", "--inspector-port", "19288",
        ],
        "http://127.0.0.1:18788/",
        lambda status, body: status == 200 and body == "Ed25519 Web Crypto smoke test passed.",
        "Cloudflare workerd successfully signed and verified an Ed25519 test request through Python FFI.",
    )
    return 0 if crypto_ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
