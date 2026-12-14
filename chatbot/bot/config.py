"""Settings, read from chatbot/.env (see .env.example)."""

from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path

from dotenv import load_dotenv

ROOT = Path(__file__).resolve().parent.parent

SYSTEM_PROMPT = (
    "You are Bot, a friendly chatbot running in a terminal. "
    "Answer clearly and briefly: a few sentences unless asked for more. "
    "Use simple Markdown (bold, lists, code blocks) only when it helps."
)


@dataclass(frozen=True)
class Config:
    api_key: str | None
    model: str
    first_word_timeout: float
    total_timeout: float
    db_path: Path
    seed_path: Path


def _float(name: str, default: float) -> float:
    try:
        return float(os.getenv(name, default))
    except ValueError:
        return default


def load(root: Path = ROOT) -> Config:
    load_dotenv(root / ".env")
    return Config(
        api_key=(os.getenv("XAI_API_KEY") or "").strip() or None,
        model=os.getenv("GROK_MODEL", "grok-4").strip() or "grok-4",
        first_word_timeout=_float("FIRST_WORD_TIMEOUT", 10),
        total_timeout=_float("TOTAL_TIMEOUT", 60),
        db_path=root / "knowledge" / "knowledge.db",
        seed_path=root / "knowledge" / "seed.json",
    )
