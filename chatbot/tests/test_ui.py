import io

from rich.console import Console

from bot.engine import ChatBot
from bot.grok import GrokError
from bot.knowledge import KnowledgeBase
from bot.ui import format_duration, handle_command, run


def test_handle_command():
    assert handle_command("/exit") == "exit"
    assert handle_command("  /EXIT ") == "exit"
    assert handle_command("/quit") == "exit"
    assert handle_command("/help") == "help"
    assert handle_command("/clear") == "clear"
    assert handle_command("/forget") == "forget"
    assert handle_command("／forget") == "forget"  # full-width slash
    assert handle_command("／EXIT") == "exit"
    assert handle_command("/foo") == "unknown"
    assert handle_command("hello") is None
    assert handle_command("what is 1/2") is None


def test_format_duration():
    assert format_duration(1.84) == "1.8s"
    assert format_duration(75) == "1m 15s"
    assert format_duration(3725) == "1h 2m"


class NoKeyGrok:
    def stream(self, messages):
        raise GrokError("No API key", "Add XAI_API_KEY to .env")
        yield  # pragma: no cover


def session(lines, grok=None):
    kb = KnowledgeBase(":memory:")
    kb.add("hi", "Hey!")
    out = io.StringIO()
    console = Console(file=out, width=80, color_system=None, legacy_windows=False)
    inputs = iter(lines)

    def fake_input(prompt=""):
        try:
            return next(inputs)
        except StopIteration:
            raise EOFError

    run(ChatBot(kb, grok or NoKeyGrok(), "sys"), console, grok_online=False, read=fake_input)
    return out.getvalue()


def test_session_known_answer_and_exit():
    text = session(["hi", "", "/exit"])
    assert "Hey!" in text
    assert "⚡" in text


def test_session_shows_error_not_traceback():
    text = session(["what is quantum gravity", "/exit"])
    assert "No API key" in text
    assert "Traceback" not in text


def test_session_ends_on_eof():
    text = session(["hi"])  # Ctrl+D / Ctrl+Z ends input
    assert "⏱" in text


class InterruptedGrok:
    def stream(self, messages):
        yield "Partial"
        raise KeyboardInterrupt  # user pressed Ctrl+C mid-reply


def test_ctrl_c_stops_reply_and_keeps_chatting():
    text = session(["why is the sky blue", "hi", "/exit"], grok=InterruptedGrok())
    assert "Stopped" in text
    assert "Partial" in text
    assert "Hey!" in text  # chat continued after the interrupt


def test_unknown_command():
    text = session(["/foo", "/exit"])
    assert "/help" in text


def test_forget_after_known_answer():
    text = session(["hi", "/forget", "hi", "/exit"])
    assert "🗑" in text
    assert "No API key" in text  # "hi" is gone, so it went to Grok


def test_forget_with_nothing_to_forget():
    text = session(["／forget", "/exit"])
    assert "Nothing to forget" in text


def test_summary_counts_forgotten_separately():
    text = session(["hi", "/forget", "/exit"])
    assert "+-" not in text
    assert "🗑 1" in text
