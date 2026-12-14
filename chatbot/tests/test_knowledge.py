import json

from bot.knowledge import KnowledgeBase, is_time_sensitive, normalize


def test_normalize():
    assert normalize("  What's   YOUR name?! ") == "whats your name"
    assert normalize("???") == ""
    assert normalize("Héllo 👋") == "héllo"


def test_normalize_expands_chat_shorthand():
    assert normalize("whats ur name") == "whats your name"
    assert normalize("how r u") == "how are you"
    assert normalize("thx") == "thanks"


def test_is_time_sensitive():
    assert is_time_sensitive("What time is it?")
    assert is_time_sensitive("latest news please")
    assert not is_time_sensitive("what is python")
    assert not is_time_sensitive("tell me about sometimes")  # word match, not substring


def test_exact_ignores_case_and_punctuation():
    kb = KnowledgeBase(":memory:")
    kb.add("What is your name?", "I'm Bot.")
    assert kb.exact("what is YOUR name") == "I'm Bot."
    assert kb.exact("who are you") is None


def test_search_finds_close_match():
    kb = KnowledgeBase(":memory:")
    kb.add("what is your name", "I'm Bot.")
    kb.add("how are you", "Great!")
    assert kb.search("tell me your name please") == "I'm Bot."


def test_search_rejects_weak_match():
    kb = KnowledgeBase(":memory:")
    kb.add("what is your name", "I'm Bot.")
    kb.add("how are you", "Great!")
    assert kb.search("how do volcanoes form") is None
    assert kb.search("???") is None


def test_add_rejects_empty_question():
    kb = KnowledgeBase(":memory:")
    assert kb.add("???", "x") is False
    assert len(kb) == 0


def test_add_updates_existing():
    kb = KnowledgeBase(":memory:")
    kb.add("hi", "one")
    kb.add("Hi!", "two")
    assert len(kb) == 1
    assert kb.exact("hi") == "two"
    assert kb.search("hi there") == "two"


def test_persists_across_restarts(tmp_path):
    db = tmp_path / "k.db"
    KnowledgeBase(db).add("what is python", "A language.")
    kb2 = KnowledgeBase(db)
    assert kb2.exact("What is Python?") == "A language."
    assert kb2.search("python what is it") == "A language."


def test_load_seed_once(tmp_path):
    seed = tmp_path / "seed.json"
    seed.write_text(json.dumps([{"questions": ["hi", "hello"], "answer": "Hey!"}]), encoding="utf-8")
    kb = KnowledgeBase(tmp_path / "k.db")
    assert kb.load_seed(seed) == 2
    assert kb.load_seed(seed) == 0
    assert kb.exact("Hello") == "Hey!"


def test_find_returns_matched_entry():
    kb = KnowledgeBase(":memory:")
    kb.add("what is your name", "I'm Bot.")
    assert kb.find("What is your name?") == ("what is your name", "I'm Bot.")
    assert kb.find("tell me your name") == ("what is your name", "I'm Bot.")
    assert kb.find("how do volcanoes form") is None


def test_remove():
    kb = KnowledgeBase(":memory:")
    kb.add("what is your name", "I'm Bot.")
    assert kb.remove("what is your name") == 1
    assert kb.remove("what is your name") == 0
    assert kb.exact("what is your name") is None
    assert kb.search("tell me your name") is None
    assert len(kb) == 0


def test_forgotten_seed_stays_forgotten(tmp_path):
    seed = tmp_path / "seed.json"
    seed.write_text(json.dumps([{"questions": ["hi"], "answer": "Hey!"}]), encoding="utf-8")
    db = tmp_path / "k.db"
    kb = KnowledgeBase(db)
    kb.load_seed(seed)
    kb.remove("hi")
    kb.close()
    kb2 = KnowledgeBase(db)
    assert kb2.load_seed(seed) == 0
    assert kb2.exact("hi") is None


def test_relearning_clears_forgotten(tmp_path):
    kb = KnowledgeBase(tmp_path / "k.db")
    kb.add("hi", "Hey!")
    kb.remove("hi")
    kb.add("hi", "Back")
    assert kb.exact("hi") == "Back"
    assert kb.remove("hi") == 1


def test_remove_drops_every_phrasing_of_that_answer():
    kb = KnowledgeBase(":memory:")
    for q in ["tell me a joke", "joke", "make me laugh"]:
        kb.add(q, "Bad joke.")
    kb.add("hi", "Hey!")
    assert kb.remove("tell me a joke") == 3
    assert kb.find("joke") is None
    assert kb.find("tell me a joke") is None
    assert kb.exact("hi") == "Hey!"
