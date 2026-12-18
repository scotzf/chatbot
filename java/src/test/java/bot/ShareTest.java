package bot;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShareTest {

    @Test
    void zipHasAppAndKnowledgeButNoKey(@TempDir Path tmp) throws Exception {
        Path app = Files.createDirectories(tmp.resolve("Bot"));
        Files.writeString(app.resolve("Bot.exe"), "exe");
        Files.createDirectories(app.resolve("app"));
        Files.writeString(app.resolve("app/chatbot.jar"), "jar");
        Files.createDirectories(app.resolve("runtime/bin"));
        Files.writeString(app.resolve("runtime/bin/java.dll"), "dll");
        Files.createDirectories(app.resolve("data"));
        Files.writeString(app.resolve("data/knowledge.db"), "live file, replaced by a snapshot");
        Files.writeString(app.resolve(".env"), "XAI_API_KEY=secret");

        Path dest = tmp.resolve("out/Bot.zip");
        try (KnowledgeBase kb = new KnowledgeBase(tmp.resolve("live.db"))) {
            kb.add("what is the capital of france", "Paris.");
            Share.makeZip(app, kb, dest);
        }

        List<String> names = new ArrayList<>();
        try (ZipFile zip = new ZipFile(dest.toFile())) {
            zip.stream().map(ZipEntry::getName).forEach(names::add);
            assertTrue(names.contains("Bot/Bot.exe"), names.toString());
            assertTrue(names.contains("Bot/app/chatbot.jar"), names.toString());
            assertTrue(names.contains("Bot/runtime/bin/java.dll"), names.toString());
            assertTrue(names.contains("Bot/data/knowledge.db"), names.toString());
            assertTrue(names.stream().noneMatch(n -> n.contains(".env")), names.toString());
            assertTrue(names.stream().noneMatch(n -> n.contains("\\")), "zip paths use /");

            Path copy = tmp.resolve("copy.db");
            try (InputStream in = zip.getInputStream(zip.getEntry("Bot/data/knowledge.db"))) {
                Files.copy(in, copy);
            }
            try (KnowledgeBase shared = new KnowledgeBase(copy)) {
                assertEquals("Paris.", shared.exact("What is the capital of France?"));
            }
        }
    }

    @Test
    void destinationPrefersDesktop(@TempDir Path home) throws IOException {
        assertEquals(home.resolve("Bot.zip"), Share.destination(home));
        Files.createDirectories(home.resolve("Desktop"));
        assertEquals(home.resolve("Desktop/Bot.zip"), Share.destination(home));
        Files.createDirectories(home.resolve("OneDrive/Desktop"));
        assertEquals(home.resolve("OneDrive/Desktop/Bot.zip"), Share.destination(home));
    }
}
