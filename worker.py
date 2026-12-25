"""Cloudflare Workers ASGI entrypoint for the ISAAC assistant-only service."""
from workers import asgi

from backend.app import app

Default = asgi.entrypoint(app)
