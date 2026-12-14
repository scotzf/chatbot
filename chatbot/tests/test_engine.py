import pytest

from bot.engine import ChatBot
from bot.grok import GrokError
from bot.knowledge import KnowledgeBase


class FakeGrok:
    def __init__(self, reply=("Paris", " is the capital."), fail_after=None):
        self.reply = list(reply)
        self.fail_after = fail_after
        self.calls = []

    def stream(self, messages):
        self.calls.append([dict(m) for m in messages])
        for i, piece in enumerate(self.reply):
            if self.fail_after is not None and i == self.fail_after:
                raise GrokError("Timed out")
            yield piece


@pytest.fixture
def kb():
    k = KnowledgeBase(":memory:")
    k.add("what is your name", "I'm Bot.")
    return k


def answer(reply):
    return "".join(reply.chunks)


def test_known_question_skips_grok(kb):
    grok = FakeGrok()
    bot = ChatBot(kb, grok, "sys")
    reply = bot.ask("What's your name?")
    assert reply.source == "known"
    assert answer(reply) == "I'm Bot."
    assert grok.calls == []


def test_close_question_skips_grok(kb):
    grok = FakeGrok()
    reply = ChatBot(kb, grok, "sys").ask("tell me your name")
    assert reply.source == "known"
    assert grok.calls == []


def test_unknown_question_asks_grok_and_learns(kb):
    grok = FakeGrok()
    bot = ChatBot(kb, grok, "sys")
    reply = bot.ask("What is the capital of France?")
    assert reply.source == "grok"
    assert answer(reply) == "Paris is the capital."
    assert kb.exact("what is the capital of france") == "Paris is the capital."
    again = bot.ask("what is the capital of france")
    assert again.source == "known"
    assert len(grok.calls) == 1


def test_time_sensitive_answer_not_saved(kb):
    bot = ChatBot(kb, FakeGrok(reply=["It's 3pm."]), "sys")
    answer(bot.ask("What time is it?"))
    assert kb.exact("what time is it") is None


def test_failed_reply_not_saved(kb):
    bot = ChatBot(kb, FakeGrok(fail_after=1), "sys")
    reply = bot.ask("What is the capital of France?")
    with pytest.raises(GrokError):
        answer(reply)
    assert kb.exact("what is the capital of france") is None
    assert bot.history == []  # failed exchange leaves no half-turn behind


def test_history_sent_to_grok(kb):
    grok = FakeGrok()
    bot = ChatBot(kb, grok, "sys")
    answer(bot.ask("what is your name"))
    answer(bot.ask("Why is the sky blue?"))
    msgs = grok.calls[0]
    assert msgs[0] == {"role": "system", "content": "sys"}
    assert msgs[1:] == [
        {"role": "user", "content": "what is your name"},
        {"role": "assistant", "content": "I'm Bot."},
        {"role": "user", "content": "Why is the sky blue?"},
    ]


def test_history_is_capped(kb):
    bot = ChatBot(kb, FakeGrok(), "sys", max_history=4)
    for _ in range(5):
        answer(bot.ask("what is your name"))
    assert len(bot.history) == 4


def test_clear(kb):
    bot = ChatBot(kb, FakeGrok(), "sys")
    answer(bot.ask("what is your name"))
    bot.clear()
    assert bot.history == []


def test_blank_question_rejected(kb):
    bot = ChatBot(kb, FakeGrok(), "sys")
    with pytest.raises(ValueError):
        bot.ask("   ")


def test_forget_close_match_removes_stored_entry(kb):
    bot = ChatBot(kb, FakeGrok(), "sys")
    answer(bot.ask("tell me your name"))
    assert bot.forget() == "what is your name"
    assert kb.exact("what is your name") is None
    assert bot.history == []


def test_forget_learned_answer(kb):
    bot = ChatBot(kb, FakeGrok(), "sys")
    answer(bot.ask("What is the capital of France?"))
    assert bot.forget() == "what is the capital of france"
    assert kb.exact("what is the capital of france") is None
    assert bot.forget() is None  # nothing left to forget


def test_forget_keeps_earlier_history(kb):
    bot = ChatBot(kb, FakeGrok(), "sys")
    answer(bot.ask("what is your name"))
    answer(bot.ask("What is the capital of France?"))
    bot.forget()
    assert [m["content"] for m in bot.history] == ["what is your name", "I'm Bot."]


def test_forget_unsaved_answer_does_nothing(kb):
    bot = ChatBot(kb, FakeGrok(reply=["3pm"]), "sys")
    answer(bot.ask("what time is it"))
    assert bot.forget() is None
    assert len(bot.history) == 2


def test_forget_before_any_question(kb):
    assert ChatBot(kb, FakeGrok(), "sys").forget() is None
