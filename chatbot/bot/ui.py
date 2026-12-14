"""The terminal screen: header, prompt, streamed replies, commands, session summary."""

from __future__ import annotations

import time
import unicodedata
from collections.abc import Callable
from typing import Literal

from rich.console import Console, RenderableType
from rich.live import Live
from rich.markdown import Markdown
from rich.spinner import Spinner
from rich.table import Table
from rich.text import Text

from .engine import ChatBot
from .grok import GrokError

KNOWN = "cyan"
GROK = "medium_purple1"
ERROR = "red1"
PROMPT = "[bold bright_white]you ›[/] "

COMMANDS = {
    "/help": ("help", "Commands"),
    "/clear": ("clear", "New chat"),
    "/forget": ("forget", "Forget last"),
    "/exit": ("exit", "Quit"),
    "/quit": ("exit", None),
}

Command = Literal["help", "clear", "forget", "exit", "unknown"]


def handle_command(text: str) -> Command | None:
    # NFKC turns a full-width slash (／) and letters into plain ones.
    word = unicodedata.normalize("NFKC", text).strip().lower()
    if not word.startswith("/"):
        return None
    entry = COMMANDS.get(word.split()[0])
    return entry[0] if entry else "unknown"


def format_duration(seconds: float) -> str:
    if seconds < 60:
        return f"{seconds:.1f}s"
    s = int(seconds)
    if s < 3600:
        return f"{s // 60}m {s % 60}s"
    return f"{s // 3600}h {s % 3600 // 60}m"


def _row(label_color: str, body: RenderableType | None, footer: Text | None = None) -> Table:
    grid = Table.grid(padding=(0, 1))
    grid.add_column(no_wrap=True)
    grid.add_column(ratio=1)
    grid.add_row(Text("bot ›", style=f"bold {label_color}"), body if body is not None else Text(""))
    if footer is not None:
        grid.add_row("", footer)
    return grid


def _header(console: Console, bot: ChatBot, grok_online: bool) -> None:
    t = Text()
    t.append(" ◆ Bot ", style="bold bright_white on dark_violet")
    t.append("   ")
    t.append(f"⚡ {len(bot.kb)}", style=f"bold {KNOWN}")
    t.append("   ")
    t.append("● ", style="green3" if grok_online else ERROR)
    t.append("Grok", style=f"bold {GROK}" if grok_online else "grey50")
    console.print()
    console.print(t)
    console.rule("[grey50]/help[/]", align="right", style="grey23")


def _help(console: Console) -> None:
    table = Table.grid(padding=(0, 3))
    table.add_column(style=f"bold {GROK}")
    table.add_column(style="grey70")
    for cmd, (_, label) in COMMANDS.items():
        if label:
            table.add_row(cmd, label)
    table.add_row("Ctrl+C", "Stop reply")
    console.print(table)


class _Stats:
    def __init__(self, known_at_start: int):
        self.start = time.perf_counter()
        self.known_at_start = known_at_start
        self.replies = {"known": 0, "grok": 0}
        self.forgotten = 0


def _answer(console: Console, bot: ChatBot, question: str, stats: _Stats) -> None:
    started = time.perf_counter()
    reply = bot.ask(question)
    color = KNOWN if reply.source == "known" else GROK
    icon = "⚡" if reply.source == "known" else "🌐"
    text = ""
    footer: Text
    try:
        with Live(_row(color, Spinner("dots", style=color)), console=console,
                  refresh_per_second=15, transient=True) as live:
            for piece in reply.chunks:
                text += piece
                live.update(_row(color, Markdown(text)))
        footer = Text(f"{icon} {format_duration(time.perf_counter() - started)}", style=f"dim {color}")
        stats.replies[reply.source] += 1
    except GrokError as e:
        footer = Text.assemble((f"✖ {e.title}", f"bold {ERROR}"), (f"  {e.hint}" if e.hint else "", "grey50"))
    except KeyboardInterrupt:
        footer = Text("■ Stopped", style="bold yellow")
    finally:
        if hasattr(reply.chunks, "close"):  # stop a Grok stream cut short (Ctrl+C)
            reply.chunks.close()
    console.print(_row(color if text else ERROR, Markdown(text) if text else None, footer))
    console.print()


def run(
    bot: ChatBot,
    console: Console,
    grok_online: bool,
    read: Callable[[str], str] | None = None,
) -> None:
    read = read or console.input
    stats = _Stats(len(bot.kb))
    _header(console, bot, grok_online)
    while True:
        try:
            line = read(PROMPT)
        except (EOFError, KeyboardInterrupt):
            break
        if not line.strip():
            continue
        command = handle_command(line)
        if command == "exit":
            break
        if command == "help":
            _help(console)
        elif command == "clear":
            bot.clear()
            console.clear()
            _header(console, bot, grok_online)
        elif command == "forget":
            before = len(bot.kb)
            forgotten = bot.forget()
            if forgotten:
                removed = before - len(bot.kb)
                stats.forgotten += removed
                console.print(Text.assemble(
                    ("🗑 ", "yellow"), (forgotten, "bold yellow"),
                    (f"  ×{removed}" if removed > 1 else "", "grey50"),
                ))
            else:
                console.print(Text("✖ Nothing to forget", style="grey50"))
        elif command == "unknown":
            console.print(Text.assemble((f"✖ {line.strip()}", f"bold {ERROR}"), ("  → /help", "grey50")))
        else:
            _answer(console, bot, line, stats)
    _summary(console, bot, stats)


def _summary(console: Console, bot: ChatBot, stats: _Stats) -> None:
    learned = len(bot.kb) - stats.known_at_start + stats.forgotten
    t = Text("\n")
    t.append(f"⏱ {format_duration(time.perf_counter() - stats.start)}", style="bold bright_white")
    t.append(f"   ⚡ {stats.replies['known']}", style=f"bold {KNOWN}")
    t.append(f"   🌐 {stats.replies['grok']}", style=f"bold {GROK}")
    if learned:
        t.append(f"   📚 +{learned}", style="bold green3")
    if stats.forgotten:
        t.append(f"   🗑 {stats.forgotten}", style="bold yellow")
    console.print(t)
