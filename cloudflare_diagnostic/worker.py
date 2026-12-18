"""Cloudflare entrypoint for the original ISAAC trusted backend.

The diagnostics Worker hosts the existing FastAPI backend and its Durable
Object journal. Broker diagnostics are read-only; order execution remains
disabled unless a separate, reviewed operator authorization is deployed.
"""
from workers import asgi

from backend.app import app
from backend.cloudflare_journal import IsaacExecutionJournal


Default = asgi.entrypoint(app)
