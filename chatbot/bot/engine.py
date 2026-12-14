"""The chat brain: own knowledge first, Grok second, and learn from Grok."""

from __future__ import annotations

from collections.abc import Iterator
from dataclasses import dataclass
from typing import Literal, Protocol

from .knowledge import KnowledgeBase, is_time_sensitive


class StreamsReplies(Protocol):
    def stream(self, messages: list[dict]) -> Iterator[str]: ...


@dataclass
class Reply:
    source: Literal["known", "grok"]
    chunks: Iterator[str]


class ChatBot:
    def __init__(self, kb: KnowledgeBase, grok: StreamsReplies, system_prompt: str, max_history: int = 20):
        self.kb = kb
        self.grok = grok
        self.system_prompt = system_prompt
        self.max_history = max_history
        self.history: list[dict] = []

    def ask(self, question: str) -> Reply:
        question = question.strip()
        if not question:
            raise ValueError("empty question")
        known = self.kb.exact(question) or self.kb.search(question)
        if known is not None:
            self._remember(question, known)
            return Reply("known", iter([known]))
        return Reply("grok", self._ask_grok(question))

    def clear(self) -> None:
        self.history.clear()

    def _ask_grok(self, question: str) -> Iterator[str]:
        messages = [
            {"role": "system", "content": self.system_prompt},
            *self.history,
            {"role": "user", "content": question},
        ]
        pieces: list[str] = []
        for piece in self.grok.stream(messages):
            pieces.append(piece)
            yield piece
        # Only reached when the whole reply arrived: errors and Ctrl+C skip saving.
        answer = "".join(pieces).strip()
        if not answer:
            return
        self._remember(question, answer)
        if not is_time_sensitive(question):
            self.kb.add(question, answer)

    def _remember(self, question: str, answer: str) -> None:
        self.history += [
            {"role": "user", "content": question},
            {"role": "assistant", "content": answer},
        ]
        del self.history[: -self.max_history]
