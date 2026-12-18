package bot;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ChatBotTest {

    /** Replies with fixed pieces; optionally fails at a given piece. */
    static final class FakeGrok implements ReplySource {
        final List<String> reply;
        final int failAt;
        final List<List<Message>> calls = new ArrayList<>();

        FakeGrok(int failAt, String... reply) {
            this.reply = List.of(reply);
            this.failAt = failAt;
        }

        FakeGrok(String... reply) {
            this(-1, reply);
        }

        FakeGrok() {
            this("Paris", " is the capital.");
        }

        @Override
        public Chunks stream(List<Message> messages) {
            calls.add(List.copyOf(messages));
            Iterator<String> it = reply.iterator();
            return new Chunks() {
                int i;

                public boolean hasNext() {
                    if (i == failAt) throw new GrokError("Timed out", "");
                    return it.hasNext();
                }

                public String next() {
                    i++;
                    return it.next();
                }

                public void close() {}
            };
        }
    }

    KnowledgeBase kb;

    @BeforeEach
    void setUp() {
        kb = KnowledgeBase.inMemory();
        kb.add("what is your name", "I'm Bot.");
    }

    @AfterEach
    void tearDown() {
        kb.close();
    }

    static String answer(ChatBot.Reply reply) {
        StringBuilder sb = new StringBuilder();
        try (Chunks c = reply.chunks()) {
            while (c.hasNext()) sb.append(c.next());
        }
        return sb.toString();
    }

    @Test
    void knownQuestionSkipsGrok() {
        FakeGrok grok = new FakeGrok();
        ChatBot.Reply r = new ChatBot(kb, grok, "sys").ask("What's your name?");
        assertEquals(ChatBot.Source.KNOWN, r.source());
        assertEquals("I'm Bot.", answer(r));
        assertTrue(grok.calls.isEmpty());
    }

    @Test
    void closeQuestionSkipsGrok() {
        FakeGrok grok = new FakeGrok();
        assertEquals(ChatBot.Source.KNOWN, new ChatBot(kb, grok, "sys").ask("tell me your name").source());
        assertTrue(grok.calls.isEmpty());
    }

    @Test
    void unknownQuestionAsksGrokAndLearns() {
        FakeGrok grok = new FakeGrok();
        ChatBot bot = new ChatBot(kb, grok, "sys");
        ChatBot.Reply r = bot.ask("What is the capital of France?");
        assertEquals(ChatBot.Source.GROK, r.source());
        assertEquals("Paris is the capital.", answer(r));
        assertEquals("Paris is the capital.", kb.exact("what is the capital of france"));
        assertEquals(ChatBot.Source.KNOWN, bot.ask("what is the capital of france").source());
        assertEquals(1, grok.calls.size());
    }

    @Test
    void timeSensitiveAnswerNotSaved() {
        ChatBot bot = new ChatBot(kb, new FakeGrok("It's 3pm."), "sys");
        answer(bot.ask("What time is it?"));
        assertNull(kb.exact("what time is it"));
    }

    @Test
    void failedReplyNotSaved() {
        ChatBot bot = new ChatBot(kb, new FakeGrok(1, "Paris", " is the capital."), "sys");
        ChatBot.Reply r = bot.ask("What is the capital of France?");
        assertThrows(GrokError.class, () -> answer(r));
        assertNull(kb.exact("what is the capital of france"));
        assertTrue(bot.history().isEmpty());
    }

    @Test
    void stoppedReplyNotSaved() {
        ChatBot bot = new ChatBot(kb, new FakeGrok(), "sys");
        ChatBot.Reply r = bot.ask("What is the capital of France?");
        r.chunks().hasNext();
        r.chunks().next();
        r.chunks().close();
        assertNull(kb.exact("what is the capital of france"));
        assertTrue(bot.history().isEmpty());
    }

    @Test
    void historySentToGrok() {
        FakeGrok grok = new FakeGrok();
        ChatBot bot = new ChatBot(kb, grok, "sys");
        answer(bot.ask("what is your name"));
        answer(bot.ask("Why is the sky blue?"));
        assertEquals(List.of(
            new Message("system", "sys"),
            new Message("user", "what is your name"),
            new Message("assistant", "I'm Bot."),
            new Message("user", "Why is the sky blue?")), grok.calls.get(0));
    }

    @Test
    void historyIsCapped() {
        ChatBot bot = new ChatBot(kb, new FakeGrok(), "sys", 4);
        for (int i = 0; i < 5; i++) answer(bot.ask("what is your name"));
        assertEquals(4, bot.history().size());
    }

    @Test
    void clear() {
        ChatBot bot = new ChatBot(kb, new FakeGrok(), "sys");
        answer(bot.ask("what is your name"));
        bot.clear();
        assertTrue(bot.history().isEmpty());
    }

    @Test
    void blankQuestionRejected() {
        assertThrows(IllegalArgumentException.class, () -> new ChatBot(kb, new FakeGrok(), "sys").ask("   "));
    }

    @Test
    void forgetCloseMatchRemovesStoredEntry() {
        ChatBot bot = new ChatBot(kb, new FakeGrok(), "sys");
        answer(bot.ask("tell me your name"));
        assertEquals("what is your name", bot.forget());
        assertNull(kb.exact("what is your name"));
        assertTrue(bot.history().isEmpty());
    }

    @Test
    void forgetLearnedAnswer() {
        ChatBot bot = new ChatBot(kb, new FakeGrok(), "sys");
        answer(bot.ask("What is the capital of France?"));
        assertEquals("what is the capital of france", bot.forget());
        assertNull(kb.exact("what is the capital of france"));
        assertNull(bot.forget());
    }

    @Test
    void forgetKeepsEarlierHistory() {
        ChatBot bot = new ChatBot(kb, new FakeGrok(), "sys");
        answer(bot.ask("what is your name"));
        answer(bot.ask("What is the capital of France?"));
        bot.forget();
        assertEquals(List.of(new Message("user", "what is your name"), new Message("assistant", "I'm Bot.")),
            bot.history());
    }

    @Test
    void forgetUnsavedAnswerDoesNothing() {
        ChatBot bot = new ChatBot(kb, new FakeGrok("3pm"), "sys");
        answer(bot.ask("what time is it"));
        assertNull(bot.forget());
        assertEquals(2, bot.history().size());
    }

    @Test
    void forgetBeforeAnyQuestion() {
        assertNull(new ChatBot(kb, new FakeGrok(), "sys").forget());
    }

    @Test
    void timeAndMathsAnsweredLocally() {
        FakeGrok grok = new FakeGrok();
        ChatBot bot = new ChatBot(kb, grok, "sys");
        ChatBot.Reply r = bot.ask("what is 6*7");
        assertEquals(ChatBot.Source.KNOWN, r.source());
        assertEquals("6 × 7 = 42", answer(r));
        assertTrue(answer(bot.ask("what time is it")).startsWith("It's "));
        assertTrue(grok.calls.isEmpty());
        assertNull(kb.exact("what is 6*7")); // worked out, not stored
        assertNull(bot.forget());
    }

    @Test
    void offlineRepliesAreFriendlyAndVary() {
        ChatBot bot = new ChatBot(kb, new FakeGrok(), "sys");
        String a = bot.offlineReply(), b = bot.offlineReply();
        assertNotEquals(a, b);
        assertTrue(a.toLowerCase().contains("internet") || a.toLowerCase().contains("offline"), a);
    }

    @Test
    void grokCanBeSwapped() {
        ChatBot bot = new ChatBot(kb, new FakeGrok("one"), "sys");
        bot.setGrok(new FakeGrok("two"));
        assertEquals("two", answer(bot.ask("something new")));
    }
}
