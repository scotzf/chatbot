# Bot — a terminal chatbot that learns

Answers from its own knowledge first (⚡ instant), asks Grok when it doesn't
know (🌐), and saves Grok's answer so next time it's instant.

## Run

```powershell
py -m venv .venv
.venv\Scripts\python -m pip install -r requirements.txt
copy .env.example .env      # then paste your xAI key into .env
.venv\Scripts\python chat.py
```

Without a key it still answers everything in its own knowledge.

| Command  | Does        |
|----------|-------------|
| `/help`  | Commands    |
| `/clear` | New chat    |
| `/forget`| Forget last |
| `/exit`  | Quit        |
| Ctrl+C   | Stop reply  |

## How it finds answers

1. **Exact** — the question is normalised (`"What's UR name?"` → `whats your name`)
   and looked up in a dict: O(1).
2. **Close** — SQLite full-text search finds up to 5 candidates, then keeps the best
   only if ≥ 60% of the meaningful words overlap. Otherwise it's not a match.
3. **Grok** — streamed reply; saved unless the question is about time, date,
   news, weather, or anything "latest"/"current".

All knowledge lives in `knowledge/knowledge.db`. The starter script is
`knowledge/seed.json`: add entries there and they load on the next start.
Wrong answer? Type `/forget` right after it: that answer (every phrasing of it) is
deleted, stays deleted after a restart, and the next ask goes to Grok.
Delete `knowledge.db` to forget everything learned.

## Time limits

Set in `.env`: `FIRST_WORD_TIMEOUT` (default 10 s) — Grok must start answering;
`TOTAL_TIMEOUT` (default 60 s) — the whole reply.

## Tests

```powershell
.venv\Scripts\python -m pytest
```

## Files

```
chat.py            start here
bot/knowledge.py   exact + close-match lookup, saving
bot/grok.py        Grok streaming, time limits, friendly errors
bot/engine.py      knowledge → Grok → learn, chat history
bot/ui.py          the terminal screen
bot/config.py      settings from .env
```
