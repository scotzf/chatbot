try:
    import httpx2 as httpx  # openai >= 3 ships httpx2
except ImportError:  # older openai versions use httpx
    import httpx
import openai
import pytest

from bot.grok import GrokClient, GrokError, limit_total_time, to_grok_error

REQ = httpx.Request("POST", "https://api.x.ai/v1/chat/completions")


class FakeClock:
    def __init__(self, times):
        self.times = iter(times)

    def __call__(self):
        return next(self.times)


def test_limit_total_time_passes_chunks_under_limit():
    clock = FakeClock([0, 1, 2, 3])
    assert list(limit_total_time(iter(["a", "b", "c"]), 60, clock)) == ["a", "b", "c"]


def test_limit_total_time_stops_when_too_slow():
    clock = FakeClock([0, 1, 61])
    out = []
    with pytest.raises(GrokError) as e:
        for chunk in limit_total_time(iter(["a", "b", "c"]), 60, clock):
            out.append(chunk)
    assert out == ["a"]
    assert e.value.title == "Too slow"


@pytest.mark.parametrize(
    "exc, title",
    [
        (openai.APITimeoutError(request=REQ), "Timed out"),
        (openai.APIConnectionError(request=REQ), "No internet"),
        (openai.AuthenticationError("bad", response=httpx.Response(401, request=REQ), body=None), "Bad API key"),
        (openai.RateLimitError("slow", response=httpx.Response(429, request=REQ), body=None), "Rate limited"),
        (openai.NotFoundError("nope", response=httpx.Response(404, request=REQ), body=None), "Unknown model"),
        (openai.InternalServerError("x", response=httpx.Response(500, request=REQ), body=None), "Grok error"),
        (httpx.ReadTimeout("slow", request=REQ), "Timed out"),
        (httpx.RemoteProtocolError("cut", request=REQ), "No internet"),
    ],
)
def test_to_grok_error(exc, title):
    assert to_grok_error(exc).title == title


def test_missing_key():
    with pytest.raises(GrokError) as e:
        next(GrokClient(None, "grok-4").stream([{"role": "user", "content": "hi"}]))
    assert e.value.title == "No API key"
    assert "XAI_API_KEY" in e.value.hint
