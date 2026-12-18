package bot;

import static org.junit.jupiter.api.Assertions.*;

import java.io.StringReader;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KnowledgeBaseTest {

    static final String SEED = """
        [{"questions": ["hi", "hello"], "answer": "Hey!"}]
        """;

    @Test
    void normalize() {
        assertEquals("whats your name", Text.normalize("  What's   YOUR name?! "));
        assertEquals("", Text.normalize("???"));
        assertEquals("héllo", Text.normalize("Héllo 👋"));
    }

    @Test
    void normalizeExpandsChatShorthand() {
        assertEquals("whats your name", Text.normalize("whats ur name"));
        assertEquals("how are you", Text.normalize("how r u"));
        assertEquals("thanks", Text.normalize("thx"));
    }

    @Test
    void timeSensitive() {
        assertTrue(Text.isTimeSensitive("What time is it?"));
        assertTrue(Text.isTimeSensitive("latest news please"));
        assertFalse(Text.isTimeSensitive("what is python"));
        assertFalse(Text.isTimeSensitive("tell me about sometimes"));
    }

    @Test
    void exactIgnoresCaseAndPunctuation() {
        try (var kb = KnowledgeBase.inMemory()) {
            kb.add("What is your name?", "I'm Bot.");
            assertEquals("I'm Bot.", kb.exact("what is YOUR name"));
            assertNull(kb.exact("who are you"));
        }
    }

    @Test
    void searchFindsCloseMatch() {
        try (var kb = KnowledgeBase.inMemory()) {
            kb.add("what is your name", "I'm Bot.");
            kb.add("how are you", "Great!");
            assertEquals("I'm Bot.", kb.search("tell me your name please"));
        }
    }

    @Test
    void searchRejectsWeakMatch() {
        try (var kb = KnowledgeBase.inMemory()) {
            kb.add("what is your name", "I'm Bot.");
            kb.add("how are you", "Great!");
            assertNull(kb.search("how do volcanoes form"));
            assertNull(kb.search("???"));
        }
    }

    @Test
    void fillerWordsIgnored() {
        try (var kb = KnowledgeBase.inMemory()) {
            kb.add("thank you", "Anytime!");
            assertEquals("Anytime!", kb.search("thank you so much"));
            assertEquals("Anytime!", kb.search("thank you very much"));
        }
    }

    @Test
    void addRejectsEmptyQuestion() {
        try (var kb = KnowledgeBase.inMemory()) {
            assertFalse(kb.add("???", "x"));
            assertEquals(0, kb.size());
        }
    }

    @Test
    void addUpdatesExisting() {
        try (var kb = KnowledgeBase.inMemory()) {
            kb.add("hi", "one");
            kb.add("Hi!", "two");
            assertEquals(1, kb.size());
            assertEquals("two", kb.exact("hi"));
            assertEquals("two", kb.search("hi there"));
        }
    }

    @Test
    void persistsAcrossRestarts(@TempDir Path dir) {
        Path db = dir.resolve("k.db");
        try (var kb = new KnowledgeBase(db)) {
            kb.add("what is python", "A language.");
        }
        try (var kb = new KnowledgeBase(db)) {
            assertEquals("A language.", kb.exact("What is Python?"));
            assertEquals("A language.", kb.search("python what is it"));
        }
    }

    @Test
    void loadSeedOnce(@TempDir Path dir) {
        try (var kb = new KnowledgeBase(dir.resolve("k.db"))) {
            assertEquals(2, kb.loadSeed(new StringReader(SEED)));
            assertEquals(0, kb.loadSeed(new StringReader(SEED)));
            assertEquals("Hey!", kb.exact("Hello"));
        }
    }

    @Test
    void findReturnsMatchedEntry() {
        try (var kb = KnowledgeBase.inMemory()) {
            kb.add("what is your name", "I'm Bot.");
            assertEquals(new KnowledgeBase.Match("what is your name", "I'm Bot."), kb.find("What is your name?"));
            assertEquals(new KnowledgeBase.Match("what is your name", "I'm Bot."), kb.find("tell me your name"));
            assertNull(kb.find("how do volcanoes form"));
        }
    }

    @Test
    void remove() {
        try (var kb = KnowledgeBase.inMemory()) {
            kb.add("what is your name", "I'm Bot.");
            assertEquals(1, kb.remove("what is your name"));
            assertEquals(0, kb.remove("what is your name"));
            assertNull(kb.exact("what is your name"));
            assertNull(kb.search("tell me your name"));
            assertEquals(0, kb.size());
        }
    }

    @Test
    void removeDropsEveryPhrasingOfThatAnswer() {
        try (var kb = KnowledgeBase.inMemory()) {
            for (String q : new String[] {"tell me a joke", "joke", "make me laugh"}) kb.add(q, "Bad joke.");
            kb.add("hi", "Hey!");
            assertEquals(3, kb.remove("tell me a joke"));
            assertNull(kb.find("joke"));
            assertEquals("Hey!", kb.exact("hi"));
        }
    }

    @Test
    void forgottenSeedStaysForgotten(@TempDir Path dir) {
        Path db = dir.resolve("k.db");
        try (var kb = new KnowledgeBase(db)) {
            kb.loadSeed(new StringReader(SEED));
            kb.remove("hi");
        }
        try (var kb = new KnowledgeBase(db)) {
            assertEquals(0, kb.loadSeed(new StringReader(SEED)));
            assertNull(kb.exact("hi"));
        }
    }

    @Test
    void relearningClearsForgotten(@TempDir Path dir) {
        try (var kb = new KnowledgeBase(dir.resolve("k.db"))) {
            kb.add("hi", "Hey!");
            kb.remove("hi");
            kb.add("hi", "Back");
            assertEquals("Back", kb.exact("hi"));
            assertEquals(1, kb.remove("hi"));
        }
    }

    @Test
    void unicodeAndQuotesAreSafe() {
        try (var kb = KnowledgeBase.inMemory()) {
            kb.add("what is café", "Coffee.");
            assertEquals("Coffee.", kb.search("café what is it"));
            assertNull(kb.search("\" OR \"x"));
            assertNull(kb.search("NEAR AND NOT"));
        }
    }
}
