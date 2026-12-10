#!/usr/bin/env python3
"""Read-only ISAAC MT5 demo snapshot bridge. Run behind an HTTPS reverse proxy."""
from __future__ import annotations
import hmac, json, math, os, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

PUBLISH_TOKEN = os.environ.get("ISAAC_PUBLISH_TOKEN", "")
READ_TOKEN = os.environ.get("ISAAC_READ_TOKEN", "")
BIND_HOST = os.environ.get("ISAAC_BIND_HOST", "127.0.0.1")
PORT = int(os.environ.get("ISAAC_PORT", "8765"))
MAX_BODY = 256_000
_lock = threading.Lock()
_latest: dict | None = None

def _authorized(header: str, expected: str) -> bool:
    if not expected:
        return False
    supplied = header.removeprefix("Bearer ").strip() if header.startswith("Bearer ") else ""
    return hmac.compare_digest(supplied, expected)

def validate_snapshot(data: dict, now_ms: int | None = None) -> dict:
    now = int(time.time() * 1000) if now_ms is None else now_ms
    if data.get("symbol") != "EURUSD":
        raise ValueError("Only EURUSD is accepted")
    if data.get("account_mode") != "DEMO":
        raise ValueError("DEMO account data only")
    bid, ask, stamp = data.get("bid"), data.get("ask"), data.get("timestamp_ms")
    if not all(isinstance(x, (int, float)) and math.isfinite(x) for x in (bid, ask)):
        raise ValueError("Invalid bid/ask")
    if ask < bid:
        raise ValueError("Ask is below bid")
    if not isinstance(stamp, int) or abs(now - stamp) > 10_000:
        raise ValueError("Snapshot is stale or timestamp is invalid")
    candles = data.get("candles", [])
    if not isinstance(candles, list) or len(candles) > 60:
        raise ValueError("At most 60 candles are accepted")
    clean = dict(data)
    clean["bid"], clean["ask"] = float(bid), float(ask)
    clean["observations"] = [str(x)[:240] for x in data.get("observations", [])[:12]]
    clean["candles"] = candles
    return clean

class Handler(BaseHTTPRequestHandler):
    server_version = "ISAAC-MT5-Bridge/1.0"
    def _send(self, status: int, payload: dict):
        body = json.dumps(payload, separators=(",", ":")).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path == "/health":
            return self._send(200, {"status": "ok", "service": "isaac-mt5-read-only-bridge"})
        if parsed.path != "/api/mt5/snapshot":
            return self._send(404, {"error": "not_found"})
        if not _authorized(self.headers.get("Authorization", ""), READ_TOKEN):
            return self._send(401, {"error": "unauthorized"})
        if parse_qs(parsed.query).get("symbol", [""])[0] != "EURUSD":
            return self._send(400, {"error": "EURUSD_only"})
        with _lock:
            snapshot = dict(_latest) if _latest else None
        if snapshot is None or int(time.time() * 1000) - snapshot["timestamp_ms"] > 10_000:
            return self._send(503, {"error": "no_fresh_demo_snapshot"})
        return self._send(200, snapshot)
    def do_POST(self):
        global _latest
        if urlparse(self.path).path != "/api/mt5/publish":
            return self._send(404, {"error": "not_found"})
        if not _authorized(self.headers.get("Authorization", ""), PUBLISH_TOKEN):
            return self._send(401, {"error": "unauthorized"})
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if length <= 0 or length > MAX_BODY:
                raise ValueError("Invalid request size")
            data = json.loads(self.rfile.read(length))
            snapshot = validate_snapshot(data)
        except (ValueError, TypeError, json.JSONDecodeError) as exc:
            return self._send(400, {"error": str(exc)[:160]})
        with _lock:
            _latest = snapshot
        return self._send(202, {"accepted": True, "timestamp_ms": snapshot["timestamp_ms"]})
    def log_message(self, fmt, *args):
        # Avoid logging authorization headers or payloads.
        print("%s - %s" % (self.address_string(), fmt % args))

def main():
    if not PUBLISH_TOKEN or not READ_TOKEN:
        raise SystemExit("Set ISAAC_PUBLISH_TOKEN and ISAAC_READ_TOKEN before starting.")
    if PUBLISH_TOKEN == READ_TOKEN:
        raise SystemExit("Use two different tokens for publishing and read-only access.")
    print(f"ISAAC MT5 bridge listening on {BIND_HOST}:{PORT}; place HTTPS reverse proxy in front.")
    ThreadingHTTPServer((BIND_HOST, PORT), Handler).serve_forever()

if __name__ == "__main__":
    main()