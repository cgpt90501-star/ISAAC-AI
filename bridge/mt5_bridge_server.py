#!/usr/bin/env python3
"""Read-only ISAAC MT5 demo snapshot bridge. Run behind an HTTPS reverse proxy."""
from __future__ import annotations

import hmac
import json
import math
import os
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

from strategy_engine import derive_strategy_context, evaluate_eurusd

PUBLISH_TOKEN = os.environ.get("ISAAC_PUBLISH_TOKEN", "")
READ_TOKEN = os.environ.get("ISAAC_READ_TOKEN", "")
BIND_HOST = os.environ.get("ISAAC_BIND_HOST", "127.0.0.1")
PORT = int(os.environ.get("ISAAC_PORT", "8765"))
MAX_BODY = 256_000
MAX_CANDLES = 60
MAX_CLOCK_SKEW_MS = 10_000
_lock = threading.Lock()
_latest: dict | None = None


def _authorized(header: str, expected: str) -> bool:
    if not expected or not header.startswith("Bearer "):
        return False
    supplied = header[7:].strip()
    return hmac.compare_digest(supplied, expected)


def _finite_number(value) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value)


def validate_snapshot(data: dict, now_ms: int | None = None) -> dict:
    now = int(time.time() * 1000) if now_ms is None else now_ms
    if not isinstance(data, dict):
        raise ValueError("Snapshot must be a JSON object")
    if data.get("symbol") != "EURUSD":
        raise ValueError("Only EURUSD is accepted")
    if data.get("account_mode") != "DEMO":
        raise ValueError("DEMO account data only")

    bid, ask, stamp = data.get("bid"), data.get("ask"), data.get("timestamp_ms")
    if not _finite_number(bid) or not _finite_number(ask) or bid <= 0 or ask <= 0:
        raise ValueError("Invalid bid/ask")
    if ask < bid:
        raise ValueError("Ask is below bid")
    if not isinstance(stamp, int) or isinstance(stamp, bool) or stamp <= 0:
        raise ValueError("Invalid source timestamp")
    if stamp > now or now - stamp > MAX_CLOCK_SKEW_MS:
        raise ValueError("Snapshot is future-dated or stale")

    candles = data.get("candles", [])
    if not isinstance(candles, list) or len(candles) > MAX_CANDLES:
        raise ValueError(f"At most {MAX_CANDLES} candles are accepted")
    clean_candles = []
    previous_candle_time = None
    for candle in candles:
        if not isinstance(candle, dict):
            raise ValueError("Candle must be an object")
        values = [candle.get(key) for key in ("open", "high", "low", "close")]
        if not all(_finite_number(value) and value > 0 for value in values):
            raise ValueError("Candle contains invalid OHLC values")
        open_price, high, low, close = map(float, values)
        if high < max(open_price, close, low) or low > min(open_price, close, high):
            raise ValueError("Candle OHLC relationship is invalid")
        candle_time = candle.get("time")
        if not isinstance(candle_time, int) or isinstance(candle_time, bool) or candle_time <= 0:
            raise ValueError("Candle timestamp is required and must be positive")
        if previous_candle_time is not None and candle_time <= previous_candle_time:
            raise ValueError("Candle timestamps must be strictly increasing")
        previous_candle_time = candle_time
        clean_candles.append(dict(candle))

    observations_input = data.get("observations", [])
    if not isinstance(observations_input, list):
        raise ValueError("Observations must be a list")
    base_observations = [str(value)[:240] for value in observations_input[:8] if str(value).strip()]

    indicators = data.get("indicators", {})
    if not isinstance(indicators, dict):
        raise ValueError("Indicators must be an object")
    clean_indicators = {}
    for key, value in indicators.items():
        if not isinstance(key, str) or not _finite_number(value):
            raise ValueError("Indicator values must be finite numbers")
        clean_indicators[key] = float(value)
    if "rsi14_m15" in clean_indicators and not 0 <= clean_indicators["rsi14_m15"] <= 100:
        raise ValueError("RSI must be between 0 and 100")
    if "adx14_h1" in clean_indicators and clean_indicators["adx14_h1"] < 0:
        raise ValueError("ADX cannot be negative")
    if "atr14_h1" in clean_indicators and clean_indicators["atr14_h1"] <= 0:
        raise ValueError("ATR must be positive")

    strategy_context = data.get("strategy_context")
    if strategy_context is not None and not isinstance(strategy_context, dict):
        raise ValueError("Strategy context must be an object")

    clean = dict(data)
    clean["bid"], clean["ask"] = float(bid), float(ask)
    clean["candles"] = clean_candles
    for timeframe_key in ("candles_m5", "candles_h1", "candles_h4"):
        raw_timeframe = data.get(timeframe_key, [])
        if not isinstance(raw_timeframe, list) or len(raw_timeframe) > MAX_CANDLES:
            raise ValueError(f"{timeframe_key} must contain at most {MAX_CANDLES} candles")
        clean_timeframe = []
        previous_timeframe_stamp = None
        for candle in raw_timeframe:
            if not isinstance(candle, dict):
                raise ValueError(f"{timeframe_key} candle must be an object")
            values = [candle.get(key) for key in ("open", "high", "low", "close")]
            if not all(_finite_number(value) and value > 0 for value in values):
                raise ValueError(f"{timeframe_key} candle contains invalid OHLC values")
            op, high, low, close = map(float, values)
            if high < max(op, close, low) or low > min(op, close, high):
                raise ValueError(f"{timeframe_key} candle OHLC relationship is invalid")
            stamp = candle.get("time")
            if not isinstance(stamp, int) or isinstance(stamp, bool) or stamp <= 0:
                raise ValueError(f"{timeframe_key} candle timestamp is required")
            if previous_timeframe_stamp is not None and stamp <= previous_timeframe_stamp:
                raise ValueError(f"{timeframe_key} candle timestamps must be strictly increasing")
            previous_timeframe_stamp = stamp
            clean_timeframe.append(dict(candle))
        clean[timeframe_key] = clean_timeframe
    clean["indicators"] = clean_indicators
    observations = [
        f"EURUSD bid {float(bid):.5f}, ask {float(ask):.5f}, spread {(float(ask) - float(bid)) / 0.0001:.1f} pips."
    ]

    def indicator(name):
        return clean_indicators.get(name)

    for label, ema50_key, ema200_key in (
        ("H1", "ema50_h1", "ema200_h1"),
        ("H4", "ema50_h4", "ema200_h4"),
    ):
        fast, slow = indicator(ema50_key), indicator(ema200_key)
        if fast is not None and slow is not None:
            state = "bullish alignment" if fast > slow else "bearish alignment" if fast < slow else "flat alignment"
            observations.append(f"{label} EMA50/EMA200: {state}.")
    rsi, adx, atr = indicator("rsi14_m15"), indicator("adx14_h1"), indicator("atr14_h1")
    if rsi is not None:
        observations.append(f"M15 RSI14: {rsi:.1f}.")
    if adx is not None:
        observations.append(f"H1 ADX14: {adx:.1f}.")
    if atr is not None:
        observations.append(f"H1 ATR14: {atr / 0.0001:.1f} pips.")

    clean["observations"] = (observations + base_observations)[:12]
    # Ignore any publisher-supplied signal. The deterministic engine is the
    # only source of this analysis field, and it cannot submit an order.
    # Publisher-supplied signal/context is untrusted. Derive from closed MT5 bars.
    clean.pop("strategy_context", None)
    context = derive_strategy_context(clean)
    if context:
        clean["strategy_context"] = context
        clean["observations"].append("H1 structure: " + context["h1_structure"] +
            " · M15 retest: " + ("confirmed" if context["m15_retest_holds"] else "not confirmed"))
        clean["observations"].append("Session, news and broker preflight gates remain closed pending verified integrations.")
    clean["signal"] = evaluate_eurusd(clean, now_ms=now)
    return clean


class Handler(BaseHTTPRequestHandler):
    server_version = "ISAAC-MT5-Bridge/1.1"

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
        now = int(time.time() * 1000)
        if snapshot is None or snapshot["timestamp_ms"] > now or now - snapshot["timestamp_ms"] > MAX_CLOCK_SKEW_MS:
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

    def log_message(self, fmt: str, *args):
        # Never log authorization headers, tokens, or request payloads.
        print("%s - %s" % (self.address_string(), fmt % args))


def main():
    if not PUBLISH_TOKEN or not READ_TOKEN:
        raise SystemExit("Set ISAAC_PUBLISH_TOKEN and ISAAC_READ_TOKEN before starting.")
    if PUBLISH_TOKEN == READ_TOKEN:
        raise SystemExit("Use two different tokens for publishing and read-only access.")
    if BIND_HOST not in ("127.0.0.1", "::1", "localhost"):
        raise SystemExit("Bind the bridge to loopback; expose it only through an authenticated HTTPS reverse proxy.")
    print(f"ISAAC MT5 read-only bridge listening on {BIND_HOST}:{PORT}; place HTTPS reverse proxy in front.")
    ThreadingHTTPServer((BIND_HOST, PORT), Handler).serve_forever()


if __name__ == "__main__":
    main()
