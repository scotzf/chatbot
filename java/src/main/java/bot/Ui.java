package bot;

import java.io.PrintWriter;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntSupplier;

/** The terminal screen: header, prompt, streamed replies, commands, session summary. */
public final class Ui {

    public enum Command { HELP, CLEAR, FORGET, KEY, SHARE, EXIT, UNKNOWN }

    /** Makes the shareable zip and says where it went. */
    public interface Sharer {
        java.nio.file.Path share() throws Exception;
    }

    /** Reads one line; returns null when input ends (Ctrl+D, Ctrl+Z, Ctrl+C at the prompt). */
    public interface Input {
        String read(String prompt, boolean secret);
    }

    /** Where the AI key lives. */
    public interface KeyStore {
        boolean online();

        void save(String key) throws Exception;

        /** "Grok" or "Groq", depending on the key. */
        String name();
    }

    private record CommandInfo(Command command, String label) {}

    private static final Map<String, CommandInfo> COMMANDS = new LinkedHashMap<>();

    static {
        COMMANDS.put("/help", new CommandInfo(Command.HELP, "Commands"));
        COMMANDS.put("/clear", new CommandInfo(Command.CLEAR, "New chat"));
        COMMANDS.put("/forget", new CommandInfo(Command.FORGET, "Forget last"));
        COMMANDS.put("/key", new CommandInfo(Command.KEY, "AI key"));
        COMMANDS.put("/share", new CommandInfo(Command.SHARE, "Share bot"));
        COMMANDS.put("/exit", new CommandInfo(Command.EXIT, "Quit"));
        COMMANDS.put("/quit", new CommandInfo(Command.EXIT, null));
    }

    private static final int LABEL = 6; // "bot › "

    private final ChatBot bot;
    private final PrintWriter out;
    private final Input in;
    private final Style st;
    private final IntSupplier width;
    private final KeyStore keys;
    private final boolean animate;
    private volatile Chunks current;
    private Sharer sharer;

    private final long startedAt = System.nanoTime();
    private int knownAtStart;
    private int knownReplies;
    private int grokReplies;
    private int forgotten;

    public Ui(ChatBot bot, PrintWriter out, Input in, Style st, IntSupplier width, KeyStore keys, boolean animate) {
        this.bot = bot;
        this.out = out;
        this.in = in;
        this.st = st;
        this.width = width;
        this.keys = keys;
        this.animate = animate;
    }

    public Ui(ChatBot bot, PrintWriter out, Input in, Style st, int width, KeyStore keys, boolean animate) {
        this(bot, out, in, st, () -> width, keys, animate);
    }

    /** Set when running as Bot.exe; without it /share isn't available. */
    public void setSharer(Sharer sharer) {
        this.sharer = sharer;
    }

    /** Ctrl+C while a reply is coming: stop it. */
    public void interrupt() {
        Chunks c = current;
        if (c != null) c.close();
    }

    public static Command command(String text) {
        // NFKC turns a full-width slash (／) and letters into plain ones.
        String word = Normalizer.normalize(text, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        if (!word.startsWith("/")) return null;
        CommandInfo info = COMMANDS.get(word.split("\\s+")[0]);
        return info == null ? Command.UNKNOWN : info.command();
    }

    public static String formatDuration(double seconds) {
        if (seconds < 60) return String.format(Locale.ROOT, "%.1fs", seconds);
        long s = (long) seconds;
        if (s < 3600) return (s / 60) + "m " + (s % 60) + "s";
        return (s / 3600) + "h " + (s % 3600 / 60) + "m";
    }

    public void run() {
        knownAtStart = bot.knowledge().size();
        header();
        String prompt = st.paint("you ›", Style.BOLD, "97") + " ";
        while (true) {
            String line = in.read(prompt, false);
            if (line == null) break;
            if (line.isBlank()) continue;
            Command c = command(line);
            if (c == Command.EXIT) break;
            if (c == null) answer(line);
            else handle(c, line);
            out.flush();
        }
        summary();
        out.flush();
    }

    private void handle(Command c, String line) {
        switch (c) {
            case HELP -> help();
            case CLEAR -> {
                bot.clear();
                out.print(st.clearScreen());
                header();
            }
            case FORGET -> forget();
            case SHARE -> share();
            case KEY -> {
                String[] parts = line.strip().split("\\s+", 2);
                key(parts.length > 1 ? parts[1] : null);
            }
            default -> out.println(st.paint(st.cross() + " " + line.strip(), Style.BOLD, Style.ERROR)
                + st.paint("  → /help", Style.MUTED));
        }
    }

    private void header() {
        boolean online = keys.online();
        out.println();
        out.println(st.paint(" " + st.diamond() + " Bot ", Style.BADGE)
            + "   " + st.paint(st.known() + " " + bot.knowledge().size(), Style.BOLD, Style.KNOWN)
            + "   " + st.paint(st.dot() + " ", online ? Style.GOOD : Style.ERROR)
            + (online ? st.paint(keys.name(), Style.BOLD, Style.GROK) : st.paint(keys.name(), Style.MUTED)));
        // One column short of the edge, so terminals never wrap it.
        int w = Math.max(20, width.getAsInt()) - 1;
        out.println(st.paint(st.rule().repeat(w - 6), Style.FAINT) + " " + st.paint("/help", Style.MUTED));
    }

    private void help() {
        COMMANDS.forEach((name, info) -> {
            if (info.label() != null) {
                out.println(st.paint(String.format("%-9s", name), Style.BOLD, Style.GROK) + st.paint(info.label(), Style.MUTED));
            }
        });
        out.println(st.paint(String.format("%-9s", "Ctrl+C"), Style.BOLD, Style.GROK) + st.paint("Stop reply", Style.MUTED));
    }

    private void share() {
        if (sharer == null) {
            out.println(st.paint(st.cross() + " Only in Bot.exe", Style.MUTED));
            return;
        }
        out.print(st.paint(st.box() + " ", Style.GOOD));
        out.flush();
        try {
            java.nio.file.Path zip = sharer.share();
            out.println(st.paint(zip.toString(), Style.BOLD, Style.GOOD)
                + "   " + st.paint(st.known() + " " + bot.knowledge().size(), Style.BOLD, Style.KNOWN));
        } catch (Exception e) {
            out.println(st.paint(st.cross() + " Couldn't share", Style.BOLD, Style.ERROR));
        }
    }

    private void forget() {
        int before = bot.knowledge().size();
        String question = bot.forget();
        if (question == null) {
            out.println(st.paint(st.cross() + " Nothing to forget", Style.MUTED));
            return;
        }
        int removed = before - bot.knowledge().size();
        forgotten += removed;
        out.println(st.paint(st.forgot() + " ", Style.WARN) + st.paint(question, Style.BOLD, Style.WARN)
            + (removed > 1 ? st.paint("  ×" + removed, Style.MUTED) : ""));
    }

    /** {@code /key} asks for the key (hidden); {@code /key <key>} takes it straight away. */
    private void key(String given) {
        String k = given != null ? given : in.read(st.paint("key ›", Style.BOLD, Style.GROK) + " ", true);
        if (k == null || k.isBlank()) {
            out.println(st.paint(st.cross() + " No key", Style.MUTED));
            return;
        }
        try {
            keys.save(k.strip());
            out.println(st.paint(st.check() + " Key saved", Style.BOLD, Style.GOOD)
                + "   " + st.paint(st.dot() + " ", Style.GOOD) + st.paint(keys.name(), Style.BOLD, Style.GROK));
        } catch (Exception e) {
            out.println(st.paint(st.cross() + " Couldn't save key", Style.BOLD, Style.ERROR));
        }
    }

    private void answer(String question) {
        long t0 = System.nanoTime();
        ChatBot.Reply reply;
        try {
            reply = bot.ask(question);
        } catch (GrokError e) {
            out.println(st.paint("bot ›", Style.BOLD, Style.ERROR) + " " + error(e));
            out.println();
            return;
        }
        boolean known = reply.source() == ChatBot.Source.KNOWN;
        String color = known ? Style.KNOWN : Style.GROK;
        out.print(st.paint("bot ›", Style.BOLD, color) + " ");
        out.flush();

        Chunks chunks = reply.chunks();
        current = chunks;
        Spinner spinner = animate && !known ? new Spinner(color) : null;
        MarkdownStream md = new MarkdownStream(out, st, Math.min(width.getAsInt(), 100), LABEL);
        boolean any = false;
        String footer;
        try {
            while (chunks.hasNext()) {
                String piece = chunks.next();
                if (!any) {
                    any = true;
                    if (spinner != null) spinner.stop();
                }
                md.write(piece);
                out.flush();
            }
            md.finish();
            double secs = (System.nanoTime() - t0) / 1e9;
            footer = st.paint((known ? st.known() : st.grok()) + " " + formatDuration(secs), Style.DIM, color);
            if (known) knownReplies++;
            else grokReplies++;
        } catch (GrokError e) {
            if (!any && isOffline(e)) {
                // No internet and nothing known: answer in words, not with an error.
                if (spinner != null) spinner.stop();
                any = true;
                md.write(bot.offlineReply());
                md.finish();
                footer = st.paint(st.offline(), Style.DIM, Style.WARN);
            } else {
                md.finish();
                footer = error(e);
            }
        } catch (Chunks.Cancelled e) {
            md.finish();
            footer = st.paint(st.stop() + " Stopped", Style.BOLD, Style.WARN);
        } finally {
            current = null;
            if (spinner != null) spinner.stop();
            chunks.close();
        }
        if (any) {
            out.println();
            out.println(" ".repeat(LABEL) + footer);
        } else {
            out.println(footer);
        }
        out.println();
    }

    private static boolean isOffline(GrokError e) {
        return e.title().equals("No internet") || e.title().equals("Timed out");
    }

    private String error(GrokError e) {
        return st.paint(st.cross() + " " + e.title(), Style.BOLD, Style.ERROR)
            + (e.hint().isEmpty() ? "" : st.paint("  " + e.hint(), Style.MUTED));
    }

    private void summary() {
        int learned = bot.knowledge().size() - knownAtStart + forgotten;
        StringBuilder sb = new StringBuilder("\n");
        sb.append(st.paint(st.time() + " " + formatDuration((System.nanoTime() - startedAt) / 1e9), Style.BOLD, "97"));
        sb.append("   ").append(st.paint(st.known() + " " + knownReplies, Style.BOLD, Style.KNOWN));
        sb.append("   ").append(st.paint(st.grok() + " " + grokReplies, Style.BOLD, Style.GROK));
        if (learned > 0) sb.append("   ").append(st.paint(st.learned() + " +" + learned, Style.BOLD, Style.GOOD));
        if (forgotten > 0) sb.append("   ").append(st.paint(st.forgot() + " " + forgotten, Style.BOLD, Style.WARN));
        out.println(sb);
    }

    /** Spins in place after "bot ›" until the first word arrives. */
    private final class Spinner {
        private final Thread thread;
        private volatile boolean running = true;

        Spinner(String color) {
            String[] frames = st.spinner();
            thread = new Thread(() -> {
                int i = 0;
                while (running) {
                    synchronized (out) {
                        out.print(st.paint(frames[i++ % frames.length], color) + "\b");
                        out.flush();
                    }
                    try {
                        Thread.sleep(80);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }, "spinner");
            thread.setDaemon(true);
            thread.start();
        }

        void stop() {
            if (!running) return;
            running = false;
            thread.interrupt();
            try {
                thread.join(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            synchronized (out) {
                out.print(" \b");
                out.flush();
            }
        }
    }
}
