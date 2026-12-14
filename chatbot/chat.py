"""Start the chatbot:  python chat.py"""

import sys

from rich.console import Console

from bot import config
from bot.engine import ChatBot
from bot.grok import GrokClient
from bot.knowledge import KnowledgeBase
from bot.ui import run


def main() -> None:
    # Windows consoles default to a code page that can't show emoji.
    for stream in (sys.stdout, sys.stdin):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8", errors="replace")

    cfg = config.load()
    kb = KnowledgeBase(cfg.db_path)
    kb.load_seed(cfg.seed_path)
    grok = GrokClient(cfg.api_key, cfg.model, cfg.first_word_timeout, cfg.total_timeout)
    bot = ChatBot(kb, grok, config.SYSTEM_PROMPT)
    try:
        run(bot, Console(), grok_online=cfg.api_key is not None)
    finally:
        kb.close()


if __name__ == "__main__":
    main()
