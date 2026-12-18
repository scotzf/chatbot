package bot;

import java.util.ArrayList;
import java.util.List;

/** The chat brain: own knowledge first, Grok second, and learn from Grok. */
public final class ChatBot {

    public enum Source { KNOWN, GROK }

    public record Reply(Source source, Chunks chunks) {}

    private final KnowledgeBase kb;
    private final String systemPrompt;
    private final int maxHistory;
    private final List<Message> history = new ArrayList<>();
    private ReplySource grok;
    /** Stored question behind the last reply, if that reply came from (or went into) the knowledge. */
    private String lastEntry;

    public ChatBot(KnowledgeBase kb, ReplySource grok, String systemPrompt, int maxHistory) {
        this.kb = kb;
        this.grok = grok;
        this.systemPrompt = systemPrompt;
        this.maxHistory = maxHistory;
    }

    public ChatBot(KnowledgeBase kb, ReplySource grok, String systemPrompt) {
        this(kb, grok, systemPrompt, 20);
    }

    public KnowledgeBase knowledge() {
        return kb;
    }

    public List<Message> history() {
        return List.copyOf(history);
    }

    public void setGrok(ReplySource grok) {
        this.grok = grok;
    }

    public Reply ask(String question) {
        String q = question.strip();
        if (q.isEmpty()) throw new IllegalArgumentException("empty question");
        lastEntry = null;
        KnowledgeBase.Match match = kb.find(q);
        if (match != null) {
            lastEntry = match.norm();
            remember(q, match.answer());
            return new Reply(Source.KNOWN, Chunks.of(match.answer()));
        }
        List<Message> messages = new ArrayList<>();
        messages.add(new Message("system", systemPrompt));
        messages.addAll(history);
        messages.add(new Message("user", q));
        return new Reply(Source.GROK, new Learning(q, grok.stream(messages)));
    }

    public void clear() {
        history.clear();
        lastEntry = null;
    }

    /**
     * Delete the saved answer behind the last reply and drop that exchange from the conversation.
     * Returns the forgotten question, or null if there is nothing to forget.
     */
    public String forget() {
        String entry = lastEntry;
        lastEntry = null;
        if (entry == null || kb.remove(entry) == 0) return null;
        for (int i = 0; i < 2 && !history.isEmpty(); i++) history.remove(history.size() - 1);
        return entry;
    }

    private void remember(String question, String answer) {
        history.add(new Message("user", question));
        history.add(new Message("assistant", answer));
        while (history.size() > maxHistory) history.remove(0);
    }

    /** Passes Grok's pieces through; once the whole reply has arrived, remembers and saves it. */
    private final class Learning implements Chunks {
        private final String question;
        private final Chunks inner;
        private final StringBuilder answer = new StringBuilder();
        private boolean finished;

        Learning(String question, Chunks inner) {
            this.question = question;
            this.inner = inner;
        }

        @Override
        public boolean hasNext() {
            boolean more = inner.hasNext(); // errors and Ctrl+C propagate: nothing is saved
            if (!more && !finished) {
                finished = true;
                complete();
            }
            return more;
        }

        @Override
        public String next() {
            String piece = inner.next();
            answer.append(piece);
            return piece;
        }

        @Override
        public void close() {
            inner.close();
        }

        private void complete() {
            String text = answer.toString().strip();
            if (text.isEmpty()) return;
            remember(question, text);
            if (!Text.isTimeSensitive(question) && kb.add(question, text)) lastEntry = Text.normalize(question);
        }
    }
}
