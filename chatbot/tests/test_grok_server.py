"""GrokClient against a local fake of xAI's streaming endpoint."""

import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import pytest

from bot.grok import GrokClient, GrokError


def _chunk(text):
    return {"id": "1", "object": "chat.completion.chunk", "created": 0, "model": "m",
            "choices": [{"index": 0, "delta": {"content": text}, "finish_reason": None}]}


class Handler(BaseHTTPRequestHandler):
    mode = "ok"

    def log_message(self, *args):
        pass

    def do_POST(self):
        self.rfile.read(int(self.headers["Content-Length"]))
        if self.mode == "auth":
            body = json.dumps({"error": {"message": "bad key"}}).encode()
            self.send_response(401)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if self.mode == "silent":
            time.sleep(2)
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        for word in ["Hello", " there", "!"]:
            self.wfile.write(f"data: {json.dumps(_chunk(word))}\n\n".encode())
            self.wfile.flush()
        self.wfile.write(b"data: [DONE]\n\n")


@pytest.fixture
def server():
    srv = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{srv.server_port}/v1"
    srv.shutdown()


def client(url, **kw):
    return GrokClient("test-key", "grok-4", base_url=url, **kw)


def test_streams_words(server):
    Handler.mode = "ok"
    assert list(client(server).stream([{"role": "user", "content": "hi"}])) == ["Hello", " there", "!"]


def test_first_word_timeout(server):
    Handler.mode = "silent"
    with pytest.raises(GrokError) as e:
        list(client(server, first_word_timeout=0.5).stream([{"role": "user", "content": "hi"}]))
    assert e.value.title == "Timed out"


def test_bad_key(server):
    Handler.mode = "auth"
    with pytest.raises(GrokError) as e:
        list(client(server).stream([{"role": "user", "content": "hi"}]))
    assert e.value.title == "Bad API key"


def test_no_server():
    with pytest.raises(GrokError) as e:
        list(client("http://127.0.0.1:9/v1").stream([{"role": "user", "content": "hi"}]))
    assert e.value.title in ("No internet", "Timed out")
