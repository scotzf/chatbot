package bot;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** /share: a Bot.zip with the app and everything it has learned. Never the AI key. */
public final class Share {
    private Share() {}

    /** Bot.zip on the Desktop (OneDrive's Desktop if Windows moved it there), else the home folder. */
    public static Path destination(Path home) {
        for (Path desktop : List.of(home.resolve("OneDrive").resolve("Desktop"), home.resolve("Desktop"))) {
            if (Files.isDirectory(desktop)) return desktop.resolve("Bot.zip");
        }
        return home.resolve("Bot.zip");
    }

    public static void makeZip(Path appFolder, KnowledgeBase kb, Path dest) throws IOException {
        Files.createDirectories(dest.toAbsolutePath().getParent());
        // Work next to the zip: Windows' temp folder isn't always usable.
        Path snapshot = dest.resolveSibling(dest.getFileName() + ".knowledge");
        Files.deleteIfExists(snapshot); // VACUUM INTO needs a new file
        Path partial = dest.resolveSibling(dest.getFileName() + ".part");
        try {
            kb.snapshot(snapshot);
            List<Path> files;
            try (Stream<Path> walk = Files.walk(appFolder)) {
                files = walk.filter(Files::isRegularFile).sorted().collect(Collectors.toList());
            }
            try (OutputStream raw = Files.newOutputStream(partial); ZipOutputStream zip = new ZipOutputStream(raw)) {
                for (Path f : files) {
                    Path rel = appFolder.relativize(f);
                    if (rel.getName(0).toString().equals("data")) continue; // replaced by the snapshot
                    if (f.getFileName().toString().equals(".env")) continue; // keys stay private
                    add(zip, "Bot/" + rel.toString().replace('\\', '/'), f);
                }
                add(zip, "Bot/data/knowledge.db", snapshot);
            }
            Files.move(partial, dest, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(snapshot);
            Files.deleteIfExists(partial);
        }
    }

    private static void add(ZipOutputStream zip, String name, Path file) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        Files.copy(file, zip);
        zip.closeEntry();
    }
}
