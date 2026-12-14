"""The chat brain: own knowledge first, Grok second, and learn from Grok."""

from __future__ import annotations

from collections.abc import Iterator
from dataclasses import dataclass
from typing import Literal, Protocol

from .knowledge import KnowledgeBase, is_time_sensitive, normalize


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
        # Stored question behind the last reply, if that reply came from (or went into) the knowledge.
        self.last_entry: str | None = None

    def ask(self, question: str) -> Reply:
        question = question.strip()
        if not question:
            raise ValueError("empty question")
        self.last_entry = None
        match = self.kb.find(question)
        if match is not None:
            self.last_entry, known = match
            self._remember(question, known)
            return Reply("known", iter([known]))
        return Reply("grok", self._ask_grok(question))

    def clear(self) -> None:
        self.history.clear()
        self.last_entry = None

    def forget(self) -> str | None:
        """Delete the saved answer behind the last reply and drop that exchange from
        the conversation. Returns the forgotten question, or None if nothing to forget."""
        entry, self.last_entry = self.last_entry, None
        if entry is None or not self.kb.remove(entry):
            return None
        del self.history[-2:]
        return entry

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
        if not is_time_sensitive(question) and self.kb.add(question, answer):
            self.last_entry = normalize(question)

    def _remember(self, question: str, answer: str) -> None:
        self.history += [
            {"role": "user", "content": question},
            {"role": "assistant", "content": answer},
        ]
        del self.history[: -self.max_history]
