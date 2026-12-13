"""Cloudflare Workers ASGI entrypoint for the existing ISAAC backend.

Keep this entrypoint at the repository root so the Python Worker runtime can
resolve the sibling backend and exness_api packages as local modules.
This remains a hosting adapter only; the backend is read-only and trading
mutations stay disabled until the complete DEMO execution system is reviewed.
"""
from workers import asgi

from backend.app import app
from backend.cloudflare_journal import IsaacExecutionJournal


Default = asgi.entrypoint(app)
