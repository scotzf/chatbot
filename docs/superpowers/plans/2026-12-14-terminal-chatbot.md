# Terminal Chatbot Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A terminal chatbot that answers from a growing local knowledge base and falls back to the Grok API, saving what it learns.

**Architecture:** `KnowledgeBase` keeps an in-memory dict (O(1) exact lookup) mirrored in SQLite, plus an FTS5 table for close matches. `GrokClient` streams replies through xAI's OpenAI-compatible endpoint with first-word and total time limits. `ChatBot` runs exact → close → Grok and saves Grok answers. `ui.py` is the Rich terminal loop.

**Tech Stack:** Python 3.14 (`py`), sqlite3 (FTS5), rich, openai, python-dotenv, pytest. Virtualenv in `chatbot/.venv`.

**Spec:** `docs/2026-12-14-terminal-chatbot-design.md`

## Global Constraints
- Terminal only. Start with `python chat.py` from `chatbot/`.
- Knowledge in one file: `chatbot/knowledge/knowledge.db`; starter script `chatbot/knowledge/seed.json`.
- Grok base URL `https://api.x.ai/v1`; key from `XAI_API_KEY` in `.env`; model from `GROK_MODEL` (default `grok-4`).
- First word within 10 s (`FIRST_WORD_TIMEOUT`), whole reply within 60 s (`TOTAL_TIMEOUT`).
- Never save answers to questions containing: time, date, today, tonight, now, news, weather, latest, current, yesterday, tomorrow.
- Markers: `⚡` known, `🌐` Grok, plus reply time like `(1.8s)`.
- Commands: `/help`, `/clear`, `/exit`.
- No stack traces shown to the user. UI labels 1–3 words.
- No AI co-author lines in commits.

## Review Focus
1. Empty or whitespace-only input → ignored, no Grok call.
2. Input that normalises to nothing (`"???"`) → no crash, not saved.
3. No API key → known answers still work; unknown questions show "No API key" hint, not a crash.
4. Ctrl+C / Ctrl+D at the prompt → clean exit; Ctrl+C during a Grok reply → reply stopped, back to prompt.
5. Starting twice → seed not duplicated; learned answers persist across runs.

---

### Task 1: Knowledge store

**Files:** Create `chatbot/bot/__init__.py`, `chatbot/bot/knowledge.py`, `chatbot/knowledge/seed.json`, `chatbot/requirements.txt`, `chatbot/tests/test_knowledge.py`

**Interfaces — Produces:**
- `normalize(text: str) -> str` — lowercase, drop apostrophes, other punctuation → space, collapse spaces.
- `is_time_sensitive(text: str) -> bool`
- `class KnowledgeBase(path: Path | str)` — `":memory:"` allowed.
  - `load_seed(seed_path: Path) -> int` — adds entries only for questions not already known; returns number added.
  - `exact(question: str) -> str | None` — dict lookup.
  - `search(question: str, threshold: float = 0.6) -> str | None` — FTS5 top 5 by bm25, then score = |content-word overlap| / |query content words|; best ≥ threshold wins.
  - `add(question: str, answer: str) -> bool` — upsert; returns False (no-op) if normalised question is empty.
  - `__len__() -> int`
- seed.json format: `[{"questions": ["hi", "hello"], "answer": "..."}]`

- [ ] Tests: `normalize("  What's   YOUR name?! ") == "whats your name"`; `is_time_sensitive("what time is it")`, not `("what is python")`; exact hit after add with different punctuation/case; `search("tell me your name please")` finds the answer for `"what is your name"`; `search("how do volcanoes form")` returns None with only seed-like data; `add("???", "x") is False`; persistence: add, reopen same file, exact hits; `load_seed` twice → second returns 0.
- [ ] Run, see fail; implement; run, see pass; commit.

### Task 2: Grok client

**Files:** Create `chatbot/bot/grok.py`, `chatbot/tests/test_grok.py`

**Interfaces — Produces:**
- `class GrokError(Exception)` — message is user-facing, 1–3 words + short hint.
- `limit_total_time(chunks: Iterable[str], total_timeout: float, clock=time.monotonic) -> Iterator[str]` — raises `GrokError("Too slow")` once elapsed > total.
- `to_grok_error(exc: Exception) -> GrokError` — maps openai `APITimeoutError`→"Timed out", `APIConnectionError`→"No internet", `AuthenticationError`→"Bad API key", `RateLimitError`→"Rate limited", other `APIError`→"Grok error".
- `class GrokClient(api_key: str | None, model: str, first_word_timeout: float = 10, total_timeout: float = 60)`
  - `stream(messages: list[dict]) -> Iterator[str]` — raises `GrokError("No API key")` if key missing. httpx read timeout = first_word_timeout (covers first word and stalls).

- [ ] Tests: `limit_total_time` passes chunks through under limit; raises with fake clock past limit; `to_grok_error` mapping for timeout/connection/auth; `GrokClient(None, "m").stream([])` raises "No API key".
- [ ] Run, fail; implement; pass; commit.

### Task 3: Chat engine

**Files:** Create `chatbot/bot/engine.py`, `chatbot/tests/test_engine.py`

**Interfaces — Consumes:** Task 1, Task 2. **Produces:**
- `@dataclass Reply(source: Literal["known", "grok"], chunks: Iterator[str])`
- `class ChatBot(kb: KnowledgeBase, grok, system_prompt: str)`; `grok` is anything with `stream(messages)`.
  - `ask(question: str) -> Reply` — exact → search → Grok. Grok chunks are yielded as they arrive; when the stream finishes fully, the joined answer is saved unless time-sensitive. History (user + assistant turns) sent to Grok after the system prompt; known answers are added to history too.
  - `clear() -> None` — empties history.

- [ ] Tests (fake grok): known question → source "known", fake not called; unknown → source "grok", answer then exact-hits; time-sensitive → not saved; history contains earlier turns on 2nd Grok call; failed stream (raises mid-way) → nothing saved; `clear()` empties history.
- [ ] Run, fail; implement; pass; commit.

### Task 4: Terminal UI + entry point

**Files:** Create `chatbot/bot/config.py`, `chatbot/bot/ui.py`, `chatbot/chat.py`, `chatbot/.env.example`, `chatbot/README.md`, `chatbot/tests/test_ui.py`

**Interfaces — Produces:**
- `config.load() -> Config(api_key, model, first_word_timeout, total_timeout, db_path, seed_path)` reading `.env`.
- `ui.handle_command(text: str) -> Literal["help", "clear", "exit", "unknown"] | None` — None if not a command.
- `ui.run(bot: ChatBot, console: Console) -> None` — header panel, `you ›` prompt, `bot ›` streamed answer with spinner until first word, footer `⚡/🌐 (1.8s)`, session length on exit.

- [ ] Tests: `handle_command("/exit")=="exit"`, `("/EXIT ")=="exit"`, `("hello") is None`, `("/foo")=="unknown"`.
- [ ] Run, fail; implement; pass; commit.

### Task 5: End-to-end check
- [ ] Pipe input through `chat.py` with no key: `hi` → ⚡ answer; `what is quantum gravity` → "No API key" hint; `/exit` → clean.
- [ ] Full test suite passes; whole-project review.
