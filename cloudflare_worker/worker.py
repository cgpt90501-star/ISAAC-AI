"""Cloudflare Workers ASGI entrypoint for the existing ISAAC backend.

This is a hosting-compatibility entrypoint only. The existing backend remains
fail-closed: no order routes are exposed and automated trading remains off.
"""
from workers import asgi

from backend.app import app


Default = asgi.entrypoint(app)
