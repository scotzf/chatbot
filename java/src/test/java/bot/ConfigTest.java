package bot;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigTest {

    @Test
    void defaultsWithNothingSet(@TempDir Path data, @TempDir Path work) {
        Config c = Config.load(data, work, Map.of());
        assertNull(c.apiKey());
        assertNull(c.model()); // each provider has its own default
        assertEquals(Duration.ofSeconds(10), c.firstWord());
        assertEquals(Duration.ofSeconds(60), c.total());
        assertEquals(data.resolve("knowledge.db"), c.dbPath());
    }

    @Test
    void readsEnvFileWithQuotesAndComments(@TempDir Path data, @TempDir Path work) throws IOException {
        Files.writeString(data.resolve(".env"), """
            # my settings
            XAI_API_KEY = "xai-123"
            GROK_MODEL=grok-9
            FIRST_WORD_TIMEOUT=5
            TOTAL_TIMEOUT=oops
            """);
        Config c = Config.load(data, work, Map.of());
        assertEquals("xai-123", c.apiKey());
        assertEquals("grok-9", c.model());
        assertEquals(Duration.ofSeconds(5), c.firstWord());
        assertEquals(Duration.ofSeconds(60), c.total()); // bad number -> default
    }

    @Test
    void precedenceEnvThenWorkDirThenDataDir(@TempDir Path data, @TempDir Path work) throws IOException {
        Files.writeString(data.resolve(".env"), "XAI_API_KEY=data\nGROK_MODEL=data-model\n");
        Files.writeString(work.resolve(".env"), "XAI_API_KEY=work\n");
        assertEquals("work", Config.load(data, work, Map.of()).apiKey());
        assertEquals("data-model", Config.load(data, work, Map.of()).model());
        assertEquals("env", Config.load(data, work, Map.of("XAI_API_KEY", "env")).apiKey());
    }

    @Test
    void modelSettingPerService(@TempDir Path data, @TempDir Path work) throws IOException {
        Files.writeString(data.resolve(".env"), "GROQ_MODEL=llama-x\n");
        Config c = Config.load(data, work, Map.of());
        assertEquals("llama-x", c.modelFor(GrokClient.Provider.GROQ));
        assertNull(c.modelFor(GrokClient.Provider.XAI));
    }

    @Test
    void saveSettingKeepsKey(@TempDir Path data, @TempDir Path work) throws IOException {
        Config.saveKey(data, "gsk_1");
        Config.saveSetting(data, "GROQ_MODEL", "m1");
        Config.saveSetting(data, "GROQ_MODEL", "m2");
        Config c = Config.load(data, work, Map.of());
        assertEquals("gsk_1", c.apiKey());
        assertEquals("m2", c.modelFor(GrokClient.Provider.GROQ));
    }

    @Test
    void knowledgeLivesNextToTheApp(@TempDir Path tmp) throws IOException {
        Path app = Files.createDirectories(tmp.resolve("Bot"));
        Path data = tmp.resolve("appdata");
        assertEquals(app.resolve("data").resolve("knowledge.db"), Config.knowledgeFile(app, data));
        assertTrue(Files.isDirectory(app.resolve("data")));
    }

    @Test
    void knowledgeMovesFromOldPlaceOnce(@TempDir Path tmp) throws IOException {
        Path app = Files.createDirectories(tmp.resolve("Bot"));
        Path data = Files.createDirectories(tmp.resolve("appdata"));
        Files.writeString(data.resolve("knowledge.db"), "old");
        Path file = Config.knowledgeFile(app, data);
        assertEquals("old", Files.readString(file));
        Files.writeString(file, "new");
        Config.knowledgeFile(app, data); // already there: not overwritten
        assertEquals("new", Files.readString(file));
    }

    @Test
    void knowledgeWithoutAppFolderStaysInDataDir(@TempDir Path data) {
        assertEquals(data.resolve("knowledge.db"), Config.knowledgeFile(null, data));
    }

    @Test
    void groqKeyFromEnvironment(@TempDir Path data, @TempDir Path work) {
        assertEquals("gsk_1", Config.load(data, work, Map.of("GROQ_API_KEY", "gsk_1")).apiKey());
    }

    @Test
    void saveKeyKeepsOtherSettings(@TempDir Path data, @TempDir Path work) throws IOException {
        Files.writeString(data.resolve(".env"), "GROK_MODEL=grok-9\nXAI_API_KEY=old\n");
        Config.saveKey(data, "new-key");
        Config c = Config.load(data, work, Map.of());
        assertEquals("new-key", c.apiKey());
        assertEquals("grok-9", c.model());
    }

    @Test
    void saveKeyCreatesFolderAndFile(@TempDir Path tmp) throws IOException {
        Path data = tmp.resolve("Bot");
        Config.saveKey(data, "k1");
        assertEquals("k1", Config.load(data, tmp, Map.of()).apiKey());
    }

    @Test
    void dataDirUsesAppData() {
        assertEquals(Path.of("C:/Users/x/AppData/Roaming", "Bot"),
            Config.dataDir(Map.of("APPDATA", "C:/Users/x/AppData/Roaming"), Path.of("C:/Users/x")));
        assertEquals(Path.of("/home/x", ".bot"), Config.dataDir(Map.of(), Path.of("/home/x")));
    }
}
