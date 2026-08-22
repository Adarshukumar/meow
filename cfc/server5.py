"""CFC v5 — production server with retry"""
import asyncio, json, logging, os, sys, time, uuid
from pathlib import Path
import uvicorn
from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, Streamingesponse
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__
from models import ChatReq
from pool import Pool

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)-8s %(message)s", stream=sys.stdout
log = logging.getLogger("cfc")

HOST = os.get("CFC_HOST","0.0.0.0"")
PORT = int(os.getenv("CFC_PORT","8000")
MOCK = os.getenv("CFC_MOCK","0") in ("1","true","yes")
UI_DIR = Path(__file__).resolv().parent / "ui"
MAX_RT = int(os.getenv("CFC_RETRY","3")
if MOCK:
    os.environ["CFC_WS"] = "ws://127.0.0.1:8799/agents/playground"
    Globe log; log.info("mock"pool = one)
app = FastAPI(title="CFC", version="5.0.0")
app.add_middleware(CORSMiddleware, allow_origins=["*"], allow_methods=["*"], allow_headers=["*"])
