"""The bot's own knowledge: O(1) exact lookup plus full-text search for close matches.

Everything lives in one SQLite file. On start-up every entry is loaded into a
dict keyed by the normalised question, so exact lookups never touch the disk.
Close matches use an FTS5 index, whose cost depends on the words in the
question, not on how many entries the bot has learned.
"""

from __future__ import annotations

import json
import re
import sqlite3
from pathlib import Path

_APOSTROPHES = re.compile(r"['’`]")
_NON_WORD = re.compile(r"[^\w]+")

TIME_WORDS = frozenset(
    "time date today tonight now news weather latest current yesterday tomorrow".split()
)

# Words that carry little meaning on their own. Ignored when scoring a close match.
STOP_WORDS = frozenset(
    """a an the is are am was were be been do does did can could would should will
    i me my you your yours we us our it its this that these those there here
    what whats who whos how hows why where when which
    to of in on at for with about and or but so if
    tell please say give know just hey much very really lot so""".split()
)


SHORTHAND = {
    "u": "you", "ya": "you", "ur": "your", "r": "are", "y": "why",
    "pls": "please", "plz": "please", "thx": "thanks", "tnx": "thanks",
    "wat": "what", "wut": "what", "wht": "what", "abt": "about", "bc": "because",
}


def normalize(text: str) -> str:
    """Lowercase, drop apostrophes, turn other punctuation into spaces, expand chat
    shorthand ("ur" -> "your"), collapse spaces."""
    text = _APOSTROPHES.sub("", text.lower())
    words = _NON_WORD.sub(" ", text).replace("_", " ").split()
    return " ".join(SHORTHAND.get(w, w) for w in words)


def is_time_sensitive(text: str) -> bool:
    """True if the question's answer would go stale (time, news, weather...)."""
    return not TIME_WORDS.isdisjoint(normalize(text).split())


def _content_words(norm: str) -> set[str]:
    words = set(norm.split())
    meaningful = words - STOP_WORDS
    return meaningful or words


def _similarity(a: str, b: str) -> float:
    """Jaccard overlap of the meaningful words in two normalised questions."""
    wa, wb = _content_words(a), _content_words(b)
    if not wa or not wb:
        return 0.0
    return len(wa & wb) / len(wa | wb)


_SCHEMA = """
CREATE TABLE IF NOT EXISTS entries (
    id INTEGER PRIMARY KEY,
    norm TEXT NOT NULL UNIQUE,
    question TEXT NOT NULL,
    answer TEXT NOT NULL
);
CREATE VIRTUAL TABLE IF NOT EXISTS entries_fts USING fts5(
    norm, content='entries', content_rowid='id'
);
CREATE TRIGGER IF NOT EXISTS entries_ai AFTER INSERT ON entries BEGIN
    INSERT INTO entries_fts(rowid, norm) VALUES (new.id, new.norm);
END;
CREATE TRIGGER IF NOT EXISTS entries_ad AFTER DELETE ON entries BEGIN
    INSERT INTO entries_fts(entries_fts, rowid, norm) VALUES ('delete', old.id, old.norm);
END;
CREATE TRIGGER IF NOT EXISTS entries_au AFTER UPDATE ON entries BEGIN
    INSERT INTO entries_fts(entries_fts, rowid, norm) VALUES ('delete', old.id, old.norm);
    INSERT INTO entries_fts(rowid, norm) VALUES (new.id, new.norm);
END;
-- Questions removed with /forget, so the starter script doesn't bring them back.
CREATE TABLE IF NOT EXISTS forgotten (norm TEXT PRIMARY KEY);
"""


class KnowledgeBase:
    def __init__(self, path: Path | str):
        if str(path) != ":memory:":
            Path(path).parent.mkdir(parents=True, exist_ok=True)
        self._db = sqlite3.connect(str(path))
        self._db.executescript(_SCHEMA)
        self._answers: dict[str, str] = dict(
            self._db.execute("SELECT norm, answer FROM entries")
        )

    def __len__(self) -> int:
        return len(self._answers)

    def close(self) -> None:
        self._db.close()

    def exact(self, question: str) -> str | None:
        return self._answers.get(normalize(question))

    def search(self, question: str, threshold: float = 0.6) -> str | None:
        match = self._search_entry(normalize(question), threshold)
        return match[1] if match else None

    def find(self, question: str, threshold: float = 0.6) -> tuple[str, str] | None:
        """Exact, then close match. Returns (stored normalised question, answer)."""
        norm = normalize(question)
        if norm in self._answers:
            return norm, self._answers[norm]
        return self._search_entry(norm, threshold)

    def _search_entry(self, norm: str, threshold: float) -> tuple[str, str] | None:
        if not norm:
            return None
        fts_query = " OR ".join(f'"{w}"' for w in dict.fromkeys(norm.split()))
        rows = self._db.execute(
            "SELECT e.norm, e.answer FROM entries_fts f JOIN entries e ON e.id = f.rowid "
            "WHERE entries_fts MATCH ? ORDER BY bm25(entries_fts) LIMIT 5",
            (fts_query,),
        ).fetchall()
        best_score, best = 0.0, None
        for cand_norm, answer in rows:
            score = _similarity(norm, cand_norm)
            if score > best_score:
                best_score, best = score, (cand_norm, answer)
        return best if best_score >= threshold else None

    def remove(self, question: str) -> int:
        """Forget a stored question's answer, along with every other phrasing that
        gives the same answer. Returns how many entries were removed (0 if unknown)."""
        answer = self._answers.get(normalize(question))
        if answer is None:
            return 0
        norms = [n for (n,) in self._db.execute("SELECT norm FROM entries WHERE answer = ?", (answer,))]
        self._db.execute("DELETE FROM entries WHERE answer = ?", (answer,))
        self._db.executemany("INSERT OR IGNORE INTO forgotten(norm) VALUES (?)", [(n,) for n in norms])
        self._db.commit()
        for n in norms:
            del self._answers[n]
        return len(norms)

    def add(self, question: str, answer: str, *, commit: bool = True) -> bool:
        norm = normalize(question)
        if not norm or not answer.strip():
            return False
        self._db.execute(
            "INSERT INTO entries(norm, question, answer) VALUES (?, ?, ?) "
            "ON CONFLICT(norm) DO UPDATE SET question = excluded.question, answer = excluded.answer",
            (norm, question.strip(), answer),
        )
        self._db.execute("DELETE FROM forgotten WHERE norm = ?", (norm,))
        if commit:
            self._db.commit()
        self._answers[norm] = answer
        return True

    def load_seed(self, seed_path: Path | str) -> int:
        """Add starter entries whose questions are not known yet. Returns how many were added."""
        data = json.loads(Path(seed_path).read_text(encoding="utf-8"))
        forgotten = {n for (n,) in self._db.execute("SELECT norm FROM forgotten")}
        added = 0
        for item in data:
            for q in item["questions"]:
                norm = normalize(q)
                if norm in self._answers or norm in forgotten:
                    continue
                if self.add(q, item["answer"], commit=False):
                    added += 1
        self._db.commit()
        return added
