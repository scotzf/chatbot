# Terminal Chatbot — Design

## Intent
A chatbot for the user's project that runs only in the terminal. It answers
from its own knowledge first, asks the Grok API when it doesn't know, and
saves what it learns, so it gets smarter and stays fast as the knowledge
grows. It should feel smooth: streaming replies, colour, no crashes.

## Goals
- Answer basic chat ("hi", "what are you?", "what's your name?") instantly from a starter script.
- Look up questions in local knowledge fast, even with thousands of entries.
- Fall back to Grok for unknown questions, then save the answer.
- Time out cleanly instead of hanging.

## Non-goals
- No GUI or web interface. Terminal only.
- No publishing or packaging for now (the structure allows it later).

## Anti-goals (failure even if it works)
- Giving a wrong cached answer to a question that only loosely matched.
- Saving answers that go stale (time, date, news, weather).
- Stack traces or freezes shown to the user.

## Approaches considered
1. **Rule-based only.** Free and offline, but knows only what is scripted. Rejected: can't learn.
2. **Local AI (Ollama).** Free, but needs a strong PC and gives weaker answers. Rejected: user chose Grok.
3. **Layered knowledge + Grok fallback.** **Chosen.** Instant answers for known questions, a smart fallback, and the knowledge grows.

## How it works
Each question goes through three layers, stopping at the first hit:

| Layer | Method | Complexity |
|---|---|---|
| 1. Exact | Normalise (lowercase, strip punctuation, collapse spaces), then hash lookup | O(1) |
| 2. Close | SQLite FTS5 keyword search, BM25-ranked; accept only above a confidence threshold | ~constant in knowledge size |
| 3. Grok | Streamed API call; answer saved to layers 1 and 2 | network |

Answers are not saved if the question contains time-sensitive words
(time, date, today, now, news, weather, latest, current).

### Time limits
- First word must arrive within **10 s**, or the bot gives up with a friendly message.
- Once words are streaming, the whole reply is capped at **60 s**.
- Both values live in the config.

## Decided by the user
- Terminal-only interface.
- Starter script of basic conversation.
- Grok (xAI) as the cloud AI.
- Local knowledge searched first; Grok answers saved so the knowledge grows.
- Layered exact → keyword → Grok lookup.

## My calls (correct any)
- **Python 3**, with **Rich** for colour, streaming, and a "thinking" spinner.
- **One SQLite file** (`knowledge/knowledge.db`) instead of many text files; the starter script is a readable `knowledge/seed.json` loaded on first run.
- Grok called through xAI's OpenAI-compatible endpoint (`https://api.x.ai/v1`); model name set in config.
- API key read from a `.env` file, never hard-coded.
- The conversation so far is sent with each Grok request, so it remembers earlier messages within the session.
- Reply source shown with a small marker (⚡ known / 🌐 Grok) plus the reply time, e.g. `(1.8s)`.
- Commands: `/help`, `/clear`, `/exit`.
- Friendly messages for no internet, bad key, and timeouts.

## Left to the builder
- Exact confidence threshold for layer 2 (tune on the seed data).
- Exact colours and layout.

## Layout
```
chatbot/
  chat.py              # entry point: python chat.py
  bot/
    knowledge.py       # normalise, exact lookup, FTS search, save
    grok.py            # streaming API client with timeouts
    ui.py              # Rich console
  knowledge/
    seed.json          # starter script
    knowledge.db       # created on first run
  .env.example         # XAI_API_KEY=
  requirements.txt     # rich, openai, python-dotenv
  tests/
```
