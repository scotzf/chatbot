package bot;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.jline.reader.EndOfFileException;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.UserInterruptException;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;

/** Start the chatbot. Double-click Bot.exe, or: java -jar chatbot.jar */
public final class Main {

    public static void main(String[] args) {
        try {
            run();
        } catch (Throwable t) {
            // Started by double-click: keep the window open long enough to read what went wrong.
            System.err.println("Bot couldn't start: " + t.getMessage());
            System.err.println("Press Enter to close.");
            try {
                System.in.read();
            } catch (Exception ignored) {
                // closing anyway
            }
            System.exit(1);
        }
    }

    /** A client for the key's service; if its model is unavailable, the one picked instead is remembered. */
    private static GrokClient client(Config cfg, Path dataDir, String key) {
        GrokClient.Provider provider = GrokClient.Provider.forKey(key);
        GrokClient c = GrokClient.forKey(key, cfg.modelFor(provider), cfg.firstWord(), cfg.total());
        c.onModelChange(model -> {
            try {
                Config.saveSetting(dataDir, provider.modelSetting(), model);
            } catch (java.io.IOException ignored) {
                // it still works this session
            }
        });
        return c;
    }

    private static void run() throws Exception {
        Path dataDir = Config.dataDir(System.getenv(), Path.of(System.getProperty("user.home")));
        Config cfg = Config.load(dataDir, Path.of("").toAbsolutePath(), System.getenv());
        // SQLite unpacks a small native library at start. Keep it in Bot's own folder,
        // which is always writable, rather than the system temp folder.
        Path nativeDir = java.nio.file.Files.createDirectories(dataDir.resolve("native"));
        System.setProperty("org.sqlite.tmpdir", nativeDir.toString());
        // Set by Bot.exe: the folder it lives in. Null when running from source.
        String exe = System.getProperty("jpackage.app-path");
        Path appFolder = exe == null ? null : Path.of(exe).toAbsolutePath().getParent();
        Path home = Path.of(System.getProperty("user.home"));

        try (Terminal terminal = TerminalBuilder.builder()
                .system(true)
                .name("Bot")
                .encoding(StandardCharsets.UTF_8)
                .build();
             KnowledgeBase kb = new KnowledgeBase(Config.knowledgeFile(appFolder, dataDir))) {

            try (InputStream seed = Main.class.getResourceAsStream("/seed.json")) {
                if (seed != null) kb.loadSeed(new InputStreamReader(seed, StandardCharsets.UTF_8));
            }

            GrokClient[] grok = {client(cfg, dataDir, cfg.apiKey())};
            ChatBot bot = new ChatBot(kb, grok[0], Config.SYSTEM_PROMPT);

            Ui.KeyStore keys = new Ui.KeyStore() {
                public boolean online() {
                    return grok[0].hasKey();
                }

                public void save(String key) throws Exception {
                    Config.saveKey(dataDir, key);
                    grok[0] = client(cfg, dataDir, key);
                    bot.setGrok(grok[0]);
                }

                public String name() {
                    return grok[0].provider().label();
                }
            };

            LineReader reader = LineReaderBuilder.builder()
                .terminal(terminal)
                .appName("Bot")
                .option(LineReader.Option.DISABLE_EVENT_EXPANSION, true) // "!" is just a character
                .build();
            Ui.Input input = (prompt, secret) -> {
                try {
                    return secret ? reader.readLine(prompt, '*') : reader.readLine(prompt);
                } catch (UserInterruptException | EndOfFileException e) {
                    return null;
                }
            };

            boolean color = !Terminal.TYPE_DUMB.equals(terminal.getType());
            PrintWriter out = terminal.writer();
            if (color) out.print("\033]0;Bot\007"); // window title
            Ui ui = new Ui(bot, out, input, Style.detect(color),
                () -> terminal.getWidth() > 0 ? terminal.getWidth() : 80, keys, color);
            terminal.handle(Terminal.Signal.INT, s -> ui.interrupt()); // Ctrl+C stops a reply
            if (appFolder != null) {
                ui.setSharer(() -> {
                    Path zip = Share.destination(home);
                    Share.makeZip(appFolder, kb, zip);
                    return zip;
                });
            }
            ui.run();
        }
    }
}
