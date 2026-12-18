package bot;

import static org.junit.jupiter.api.Assertions.*;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;

class UiTest {

    static final class NoKeyGrok implements ReplySource {
        public Chunks stream(List<Message> m) {
            throw new GrokError("No API key", "Type /key to add one");
        }
    }

    static final class OfflineGrok implements ReplySource {
        public Chunks stream(List<Message> m) {
            return new Chunks() {
                public boolean hasNext() {
                    throw new GrokError("No internet", "Couldn't reach the AI");
                }

                public String next() {
                    throw new IllegalStateException();
                }

                public void close() {}
            };
        }
    }

    static final class InterruptedGrok implements ReplySource {
        public Chunks stream(List<Message> m) {
            return new Chunks() {
                int i;

                public boolean hasNext() {
                    if (i == 1) throw new Cancelled(); // Ctrl+C mid-reply
                    return true;
                }

                public String next() {
                    i++;
                    return "Partial";
                }

                public void close() {}
            };
        }
    }

    static final class Keys implements Ui.KeyStore {
        final List<String> saved = new ArrayList<>();

        public boolean online() {
            return !saved.isEmpty();
        }

        public void save(String key) {
            saved.add(key);
        }

        public String name() {
            return saved.isEmpty() ? "Grok" : GrokClient.Provider.forKey(saved.get(saved.size() - 1)).label();
        }
    }

    static Ui.Sharer sharer;

    static String session(ReplySource grok, Keys keys, String... lines) {
        KnowledgeBase kb = KnowledgeBase.inMemory();
        kb.add("hi", "Hey!");
        StringWriter sw = new StringWriter();
        PrintWriter out = new PrintWriter(sw);
        Deque<String> in = new ArrayDeque<>(List.of(lines));
        Ui.Input input = (prompt, secret) -> in.isEmpty() ? null : in.poll();
        Ui ui = new Ui(new ChatBot(kb, grok, "sys"), out, input, new Style(false, true), 80, keys, false);
        ui.setSharer(sharer);
        ui.run();
        out.flush();
        kb.close();
        return sw.toString();
    }

    static String session(String... lines) {
        return session(new NoKeyGrok(), new Keys(), lines);
    }

    @Test
    void handleCommand() {
        assertEquals(Ui.Command.EXIT, Ui.command("/exit"));
        assertEquals(Ui.Command.EXIT, Ui.command("  /EXIT "));
        assertEquals(Ui.Command.EXIT, Ui.command("/quit"));
        assertEquals(Ui.Command.HELP, Ui.command("/help"));
        assertEquals(Ui.Command.CLEAR, Ui.command("/clear"));
        assertEquals(Ui.Command.FORGET, Ui.command("/forget"));
        assertEquals(Ui.Command.FORGET, Ui.command("／forget")); // full-width slash
        assertEquals(Ui.Command.EXIT, Ui.command("／ＥＸＩＴ"));
        assertEquals(Ui.Command.KEY, Ui.command("/key"));
        assertEquals(Ui.Command.UNKNOWN, Ui.command("/foo"));
        assertNull(Ui.command("hello"));
        assertNull(Ui.command("what is 1/2"));
    }

    @Test
    void formatDuration() {
        assertEquals("1.8s", Ui.formatDuration(1.84));
        assertEquals("1m 15s", Ui.formatDuration(75));
        assertEquals("1h 2m", Ui.formatDuration(3725));
    }

    @Test
    void knownAnswerAndExit() {
        String text = session("hi", "", "/exit");
        assertTrue(text.contains("Hey!"), text);
        assertTrue(text.contains("⚡"), text);
    }

    @Test
    void errorShownNotStackTrace() {
        String text = session("what is quantum gravity", "/exit");
        assertTrue(text.contains("No API key"), text);
        assertFalse(text.contains("Exception"), text);
    }

    @Test
    void endsOnEof() {
        assertTrue(session("hi").contains("⏱"));
    }

    @Test
    void ctrlCStopsReplyAndKeepsChatting() {
        String text = session(new InterruptedGrok(), new Keys(), "why is the sky blue", "hi", "/exit");
        assertTrue(text.contains("Stopped"), text);
        assertTrue(text.contains("Partial"), text);
        assertTrue(text.contains("Hey!"), text);
    }

    @Test
    void offlineGivesAFriendlyReplyNotAnError() {
        String text = session(new OfflineGrok(), new Keys(), "who won the 1998 world cup", "hi", "what is 2+2", "/exit");
        assertFalse(text.contains("✖ No internet"), text);
        assertTrue(text.toLowerCase().contains("internet connection"), text);
        assertTrue(text.contains("📴"), text);
        assertTrue(text.contains("Hey!"), text);       // known answers still work
        assertTrue(text.contains("2 + 2 = 4"), text);  // and maths
    }

    @Test
    void unknownCommand() {
        assertTrue(session("/foo", "/exit").contains("/help"));
    }

    @Test
    void forgetAfterKnownAnswer() {
        String text = session("hi", "/forget", "hi", "/exit");
        assertTrue(text.contains("🗑"), text);
        assertTrue(text.contains("No API key"), text); // "hi" is gone, so it went to Grok
    }

    @Test
    void forgetWithNothingToForget() {
        assertTrue(session("／forget", "/exit").contains("Nothing to forget"));
    }

    @Test
    void summaryCountsForgottenSeparately() {
        String text = session("hi", "/forget", "/exit");
        assertFalse(text.contains("+-"), text);
        assertTrue(text.contains("🗑 1"), text);
    }

    @Test
    void keyCommandSavesKey() {
        Keys keys = new Keys();
        String text = session(new NoKeyGrok(), keys, "/key", "xai-abc", "/exit");
        assertEquals(List.of("xai-abc"), keys.saved);
        assertTrue(text.contains("Key saved"), text);
    }

    @Test
    void keyOnOneLine() {
        Keys keys = new Keys();
        String text = session(new NoKeyGrok(), keys, "/key gsk_abc123", "/exit");
        assertEquals(List.of("gsk_abc123"), keys.saved);
        assertTrue(text.contains("Groq"), text);
    }

    @Test
    void keyCommandCancelledWithBlank() {
        Keys keys = new Keys();
        session(new NoKeyGrok(), keys, "/key", "  ", "/exit");
        assertTrue(keys.saved.isEmpty());
    }

    @Test
    void helpListsCommands() {
        String text = session("/help", "/exit");
        for (String c : new String[] {"/clear", "/forget", "/key", "/share", "/exit"}) assertTrue(text.contains(c), c);
    }

    @Test
    void shareMakesZip() {
        sharer = () -> java.nio.file.Path.of("C:/Users/x/Desktop/Bot.zip");
        try {
            String text = session("/share", "/exit");
            assertTrue(text.contains("Bot.zip"), text);
            assertTrue(text.contains("📦"), text);
        } finally {
            sharer = null;
        }
    }

    @Test
    void shareOutsideTheExe() {
        String text = session("/share", "/exit"); // no sharer: running from source
        assertTrue(text.contains("Only in Bot.exe"), text);
    }
}
