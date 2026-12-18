package bot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Settings. Each one is read from the first place that has it:
 * an environment variable, then {@code .env} in the folder Bot was started from,
 * then {@code .env} in Bot's own data folder (where /key saves the key).
 */
public record Config(String apiKey, String model, String groqModel, Duration firstWord, Duration total, Path dataDir) {

    public static final String SYSTEM_PROMPT =
        "You are Bot, a friendly chatbot running in a terminal. "
            + "Answer clearly and briefly: a few sentences unless asked for more. "
            + "Use simple Markdown (bold, lists, code blocks) only when it helps.";

    /** The model setting for a service (GROK_MODEL or GROQ_MODEL), or null for its default. */
    public String modelFor(GrokClient.Provider provider) {
        return provider == GrokClient.Provider.GROQ ? groqModel : model;
    }

    /**
     * Where learned answers live: in a {@code data} folder next to Bot.exe, so they travel with
     * the app when it's shared; in the data folder when running from source or when the app's
     * folder can't be written to. Answers from an older version are moved over once.
     */
    public static Path knowledgeFile(Path appFolder, Path dataDir) {
        Path fallback = dataDir.resolve("knowledge.db");
        if (appFolder == null) return fallback;
        try {
            Path dir = Files.createDirectories(appFolder.resolve("data"));
            Files.delete(Files.createTempFile(dir, "write-check", ".tmp"));
            Path file = dir.resolve("knowledge.db");
            if (!Files.exists(file) && Files.isRegularFile(fallback)) Files.copy(fallback, file);
            return file;
        } catch (IOException | SecurityException e) {
            return fallback;
        }
    }

    public Path dbPath() {
        return dataDir.resolve("knowledge.db");
    }

    /** Per-user data folder: %APPDATA%\Bot on Windows, ~/.bot elsewhere. */
    public static Path dataDir(Map<String, String> env, Path home) {
        String appData = env.get("APPDATA");
        return appData != null && !appData.isBlank() ? Path.of(appData, "Bot") : home.resolve(".bot");
    }

    public static Config load(Path dataDir, Path workDir, Map<String, String> env) {
        Map<String, String> settings = new HashMap<>(readEnvFile(dataDir.resolve(".env")));
        settings.putAll(readEnvFile(workDir.resolve(".env")));
        if (!settings.containsKey("XAI_API_KEY") && env.get("GROQ_API_KEY") != null) {
            settings.put("XAI_API_KEY", env.get("GROQ_API_KEY"));
        }
        for (String name : List.of("XAI_API_KEY", "GROK_MODEL", "GROQ_MODEL", "FIRST_WORD_TIMEOUT", "TOTAL_TIMEOUT")) {
            String v = env.get(name);
            if (v != null && !v.isBlank()) settings.put(name, v);
        }
        String key = settings.getOrDefault("XAI_API_KEY", "").strip();
        String model = settings.getOrDefault("GROK_MODEL", "").strip();
        String groqModel = settings.getOrDefault("GROQ_MODEL", "").strip();
        return new Config(
            key.isEmpty() ? null : key,
            model.isEmpty() ? null : model, // null: the provider's default
            groqModel.isEmpty() ? null : groqModel,
            seconds(settings.get("FIRST_WORD_TIMEOUT"), 10),
            seconds(settings.get("TOTAL_TIMEOUT"), 60),
            dataDir);
    }

    private static Duration seconds(String value, double fallback) {
        double s = fallback;
        try {
            if (value != null) s = Double.parseDouble(value.strip());
        } catch (NumberFormatException ignored) {
            // keep the default
        }
        if (!(s > 0)) s = fallback;
        return Duration.ofMillis(Math.round(s * 1000));
    }

    static Map<String, String> readEnvFile(Path file) {
        Map<String, String> out = new HashMap<>();
        if (!Files.isRegularFile(file)) return out;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String l = line.strip();
                if (l.isEmpty() || l.startsWith("#") || !l.contains("=")) continue;
                if (l.startsWith("export ")) l = l.substring(7);
                int eq = l.indexOf('=');
                String name = l.substring(0, eq).strip();
                String value = l.substring(eq + 1).strip();
                if (value.length() >= 2
                    && (value.startsWith("\"") && value.endsWith("\"") || value.startsWith("'") && value.endsWith("'"))) {
                    value = value.substring(1, value.length() - 1);
                }
                out.put(name, value);
            }
        } catch (IOException ignored) {
            // unreadable file: use defaults
        }
        return out;
    }

    /** Save (or replace) the AI key in the data folder's .env, keeping other settings. */
    public static void saveKey(Path dataDir, String key) throws IOException {
        saveSetting(dataDir, "XAI_API_KEY", key);
    }

    /** Save (or replace) one setting in the data folder's .env, keeping the others. */
    public static void saveSetting(Path dataDir, String name, String value) throws IOException {
        Files.createDirectories(dataDir);
        Path file = dataDir.resolve(".env");
        List<String> lines = new ArrayList<>();
        if (Files.isRegularFile(file)) {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String l = line.strip();
                if (l.startsWith("export ")) l = l.substring(7).strip();
                if (l.startsWith(name + "=") || l.startsWith(name + " ")) continue;
                lines.add(line);
            }
        }
        lines.add(name + "=" + value.strip());
        Files.write(file, lines, StandardCharsets.UTF_8);
    }
}
