"""
GlassBrowser — a headless browser built entirely on curl_cffi.

Loads a URL the way a browser does (redirects, cookies, sub-resources, forms,
WebSockets) and captures every network transaction to the console and to JSON.

No Selenium. No Playwright. No WebDriver.
"""

from .browser import GlassBrowser, DocumentParser, scan_text_for_endpoints
from .recorder import Recorder, Transaction, human_bytes, human_ms, http_version_name
from .cli import main

__all__ = [
    "GlassBrowser",
    "DocumentParser",
    "scan_text_for_endpoints",
    "Recorder",
    "Transaction",
    "human_bytes",
    "human_ms",
    "http_version_name",
    "main",
]

__version__ = "1.0.0"
