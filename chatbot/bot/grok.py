"""Streaming client for Grok (xAI), with time limits and friendly errors.

Time limits:
- first word: the HTTP read timeout. If Grok sends nothing for that long
  (before the first word, or mid-reply), the request is dropped.
- whole reply: checked between chunks by ``limit_total_time``.
"""

from __future__ import annotations

import time
from collections.abc import Callable, Iterable, Iterator

try:
    import httpx2 as httpx  # openai >= 3 ships httpx2
except ImportError:  # older openai versions use httpx
    import httpx
import openai

XAI_BASE_URL = "https://api.x.ai/v1"


class GrokError(Exception):
    """A failure to show the user: a 1-3 word title and a short hint."""

    def __init__(self, title: str, hint: str = ""):
        super().__init__(title if not hint else f"{title}: {hint}")
        self.title = title
        self.hint = hint


def limit_total_time(
    chunks: Iterable[str], total_timeout: float, clock: Callable[[], float] = time.monotonic
) -> Iterator[str]:
    start = clock()
    for chunk in chunks:
        if clock() - start > total_timeout:
            raise GrokError("Too slow", f"No full reply within {total_timeout:g}s")
        yield chunk


def to_grok_error(exc: Exception) -> GrokError:
    # Order matters: APITimeoutError is a subclass of APIConnectionError.
    if isinstance(exc, (openai.APITimeoutError, httpx.TimeoutException)):
        return GrokError("Timed out", "Grok took too long to answer")
    if isinstance(exc, (openai.APIConnectionError, httpx.TransportError)):
        return GrokError("No internet", "Couldn't reach Grok")
    if isinstance(exc, (openai.AuthenticationError, openai.PermissionDeniedError)):
        return GrokError("Bad API key", "Check XAI_API_KEY in .env")
    if isinstance(exc, openai.RateLimitError):
        return GrokError("Rate limited", "Wait a moment, or check your xAI credit")
    if isinstance(exc, openai.NotFoundError):
        return GrokError("Unknown model", "Check GROK_MODEL in .env")
    return GrokError("Grok error", "Something went wrong on Grok's side")


class GrokClient:
    def __init__(
        self,
        api_key: str | None,
        model: str,
        first_word_timeout: float = 10,
        total_timeout: float = 60,
        base_url: str = XAI_BASE_URL,
    ):
        self.model = model
        self.total_timeout = total_timeout
        self._client = None
        if api_key:
            self._client = openai.OpenAI(
                api_key=api_key,
                base_url=base_url,
                max_retries=0,  # retries would blow the time limits
                timeout=httpx.Timeout(first_word_timeout, connect=10.0),
            )

    def stream(self, messages: list[dict]) -> Iterator[str]:
        """Yield the reply piece by piece. Raises GrokError on any failure."""
        if self._client is None:
            raise GrokError("No API key", "Add XAI_API_KEY to .env")
        try:
            response = self._client.chat.completions.create(
                model=self.model, messages=messages, stream=True
            )
            with response:
                pieces = (
                    c.choices[0].delta.content
                    for c in response
                    if c.choices and c.choices[0].delta.content
                )
                yield from limit_total_time(pieces, self.total_timeout)
        except GrokError:
            raise
        except (openai.OpenAIError, httpx.HTTPError) as exc:
            raise to_grok_error(exc) from exc
