# Bot (Java) — a terminal chatbot that learns

Same bot as [`../chatbot`](../chatbot) (Python), in Java, shipped as `Bot.exe`.
Answers from its own knowledge first (⚡ instant), asks Grok when it doesn't
know (🌐), and saves Grok's answer so next time it's instant.

## Send it to a friend

```powershell
.\build-exe.ps1
```

Send `target\Bot.zip` (~38 MB). They unzip it and double-click `Bot\Bot.exe`.
Java is bundled inside, so there's nothing to install.

To turn on the AI, type `/key` (or `/key <your key>`) and paste a key from either:
- **Groq** (free tier): https://console.groq.com, keys start with `gsk_`
- **Grok / xAI**: https://console.x.ai, keys start with `xai-`

The bot picks the right service from the key, and if the service no longer offers
its model it picks one that works. The key is saved in `%APPDATA%\Bot\.env`.

What the bot learns lives in `Bot\data\knowledge.db`, next to `Bot.exe`, so it goes
wherever the folder goes. `/share` puts a `Bot.zip` on the Desktop with the app and
everything it knows, **without the key**: your friend's copy starts knowing what yours
knows and they add their own key.

Offline it still answers what it knows, plus the time, the date and maths (`12*7`,
`(2+3)*4`, `15 times 3`). For anything else it says it's offline instead of an error.

| Command   | Does        |
|-----------|-------------|
| `/help`   | Commands    |
| `/clear`  | New chat    |
| `/forget` | Forget last |
| `/key`    | AI key      |
| `/share`  | Share bot   |
| `/exit`   | Quit        |
| Ctrl+C    | Stop reply  |

## Develop

Needs a JDK 17+ (no Maven install: `mvnw.cmd` fetches it).

```powershell
.\mvnw.cmd test                 # 99 tests
.\mvnw.cmd -q package           # target\chatbot.jar
java -jar target\chatbot.jar
```

Settings (`XAI_API_KEY` or `GROQ_API_KEY`, `GROK_MODEL` default `grok-4` for xAI,
`GROQ_MODEL` default `llama-3.3-70b-versatile` for Groq, `FIRST_WORD_TIMEOUT` default 10 s,
`TOTAL_TIMEOUT` default 60 s) are read from environment variables, then `.env` in the
current folder, then `%APPDATA%\Bot\.env`.

## How it finds answers

0. **Worked out**: time, date and sums are answered on the spot and never stored.
1. **Exact**: the question is normalised (`"What's UR name?"` → `whats your name`) and looked up in a HashMap: O(1).
2. **Close**: SQLite full-text search finds up to 5 candidates; the best wins only if ≥ 60% of the meaningful words overlap.
3. **Grok**: streamed reply; saved unless the question is about time, date, news, weather, or anything "latest"/"current".

## Files

```
src/main/java/bot/
  Main.java            start here: terminal, settings, wiring
  KnowledgeBase.java   exact + close-match lookup, saving, /forget
  Text.java            normalising, shorthand, similarity
  GrokClient.java      Grok/Groq streaming, time limits, friendly errors
  ChatBot.java         knowledge → Grok → learn, chat history
  Ui.java              the terminal screen and commands
  MarkdownStream.java  word-by-word reply formatting
  LocalAnswers.java    time, date and maths, online or offline
  Share.java           /share: Bot.zip with knowledge, never the key
  Config.java          settings, saved key, where knowledge lives
  Style.java           colours and icons
src/main/resources/seed.json   starter script
build-exe.ps1                  Bot.exe + Bot.zip
```
