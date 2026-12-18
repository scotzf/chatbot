# Java port + Bot.exe — Design

## Intent
The same chatbot as `chatbot/` (Python), in Java, compiled to a `Bot.exe` the
user can send to friends: they unzip and double-click, no install of Java or
anything else.

## Decided by the user
- Java version of the existing chatbot; same behaviour.
- Committed to GitHub (`scotzf/chatbot`).
- Shipped as `Bot.exe`, double-click, no installer, terminal only.

## Approaches for the exe
1. **jpackage app-image (chosen).** Built into the JDK. Produces `Bot/Bot.exe` plus a trimmed Java runtime. Zip the folder, send it. No extra tools.
2. jpackage installer (.exe/.msi): needs the WiX toolset, and the user said no install.
3. GraalVM native-image (true single file): needs GraalVM and Visual Studio build tools; heavy to set up. Possible later.

## My calls
- Python version kept; Java lives in `java/`.
- Maven via wrapper (`mvnw.cmd`), Java 27 (`--release 25` bytecode is unnecessary: the runtime is bundled, so target 27).
- Libraries: sqlite-jdbc (FTS5), JLine (terminal, Windows colours, line editing), Gson (JSON). Grok via built-in `java.net.http.HttpClient` with SSE parsing.
- Data lives per user in `%APPDATA%\Bot\` (`knowledge.db`, `.env`), because a friend's exe folder may not be writable and each friend has their own knowledge. A `.env` next to the working directory or `XAI_API_KEY` in the environment also works.
- New `/key` command: paste a Grok key once, saved to `%APPDATA%\Bot\.env`. Friends never edit files.
- Starter script bundled inside the jar.
- Replies streamed word by word with light Markdown: **bold**, `code`, code blocks, bullet lists, headings. Wrapped to the terminal width.
- Same rules as Python: exact (O(1) HashMap) → close (FTS5 + Jaccard ≥ 0.6) → Grok; time-sensitive answers not saved; `/forget` removes all phrasings and stays forgotten; 10 s first word / 60 s total.
