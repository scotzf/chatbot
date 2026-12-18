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

To use Grok, type `/key` in the bot and paste a key from https://console.x.ai.
It's saved in `%APPDATA%\Bot\.env`, together with what the bot learns (`knowledge.db`).

| Command   | Does        |
|-----------|-------------|
| `/help`   | Commands    |
| `/clear`  | New chat    |
| `/forget` | Forget last |
| `/key`    | Grok key    |
| `/exit`   | Quit        |
| Ctrl+C    | Stop reply  |

## Develop

Needs a JDK 17+ (no Maven install: `mvnw.cmd` fetches it).

```powershell
.\mvnw.cmd test                 # 74 tests
.\mvnw.cmd -q package           # target\chatbot.jar
java -jar target\chatbot.jar
```

Settings (`XAI_API_KEY`, `GROK_MODEL` default `grok-4`, `FIRST_WORD_TIMEOUT` default 10 s,
`TOTAL_TIMEOUT` default 60 s) are read from environment variables, then `.env` in the
current folder, then `%APPDATA%\Bot\.env`.

## How it finds answers

1. **Exact**: the question is normalised (`"What's UR name?"` → `whats your name`) and looked up in a HashMap: O(1).
2. **Close**: SQLite full-text search finds up to 5 candidates; the best wins only if ≥ 60% of the meaningful words overlap.
3. **Grok**: streamed reply; saved unless the question is about time, date, news, weather, or anything "latest"/"current".

## Files

```
src/main/java/bot/
  Main.java            start here: terminal, settings, wiring
  KnowledgeBase.java   exact + close-match lookup, saving, /forget
  Text.java            normalising, shorthand, similarity
  GrokClient.java      Grok streaming, time limits, friendly errors
  ChatBot.java         knowledge → Grok → learn, chat history
  Ui.java              the terminal screen and commands
  MarkdownStream.java  word-by-word reply formatting
  Config.java          settings and saved key
  Style.java           colours and icons
src/main/resources/seed.json   starter script
build-exe.ps1                  Bot.exe + Bot.zip
```
