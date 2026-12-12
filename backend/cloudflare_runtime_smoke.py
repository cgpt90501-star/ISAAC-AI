"""Start the real local Cloudflare workerd runtime and probe FastAPI.

No credentials are supplied. The expected health response is 503/not_configured;
that proves the Worker booted and routed the request without enabling Exness.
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
URL = "http://127.0.0.1:18787/health"
STARTUP_TIMEOUT_SECONDS = 120


def _request_health():
    try:
        with urllib.request.urlopen(URL, timeout=3) as response:
            return response.status, response.read().decode("utf-8")
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode("utf-8")


def main() -> int:
    with tempfile.TemporaryFile(mode="w+b") as worker_log:
        process = subprocess.Popen(
            [
                "uv", "run", "pywrangler", "dev",
                "--ip", "127.0.0.1",
                "--port", "18787",
                "--inspector-port", "19287",
            ],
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
                    status, body = _request_health()
                    payload = json.loads(body)
                    if status == 503 and payload.get("status") == "not_configured":
                        print("Cloudflare workerd runtime started; FastAPI /health returned expected 503/not_configured with no secrets.")
                        return 0
                    last_error = f"Unexpected health response: HTTP {status}, body={body[:500]!r}"
                except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as error:
                    last_error = str(error)
                time.sleep(2)

            worker_log.flush()
            worker_log.seek(0)
            log_tail = worker_log.read().decode("utf-8", errors="replace")[-12000:]
            print(last_error, file=sys.stderr)
            print("--- pywrangler dev log tail ---", file=sys.stderr)
            print(log_tail, file=sys.stderr)
            return 1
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


if __name__ == "__main__":
    raise SystemExit(main())
