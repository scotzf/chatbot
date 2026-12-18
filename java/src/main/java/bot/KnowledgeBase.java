package bot;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The bot's own knowledge: O(1) exact lookup plus full-text search for close matches.
 *
 * <p>Everything lives in one SQLite file. On start-up every entry is loaded into a HashMap keyed
 * by the normalised question, so exact lookups never touch the disk. Close matches use an FTS5
 * index, whose cost depends on the words in the question, not on how many entries there are.
 */
public final class KnowledgeBase implements AutoCloseable {

    public record Match(String norm, String answer) {}

    private static final double THRESHOLD = 0.6;

    private static final String[] SCHEMA = {
        """
        CREATE TABLE IF NOT EXISTS entries (
            id INTEGER PRIMARY KEY,
            norm TEXT NOT NULL UNIQUE,
            question TEXT NOT NULL,
            answer TEXT NOT NULL)""",
        "CREATE VIRTUAL TABLE IF NOT EXISTS entries_fts USING fts5(norm, content='entries', content_rowid='id')",
        """
        CREATE TRIGGER IF NOT EXISTS entries_ai AFTER INSERT ON entries BEGIN
            INSERT INTO entries_fts(rowid, norm) VALUES (new.id, new.norm);
        END""",
        """
        CREATE TRIGGER IF NOT EXISTS entries_ad AFTER DELETE ON entries BEGIN
            INSERT INTO entries_fts(entries_fts, rowid, norm) VALUES ('delete', old.id, old.norm);
        END""",
        """
        CREATE TRIGGER IF NOT EXISTS entries_au AFTER UPDATE ON entries BEGIN
            INSERT INTO entries_fts(entries_fts, rowid, norm) VALUES ('delete', old.id, old.norm);
            INSERT INTO entries_fts(rowid, norm) VALUES (new.id, new.norm);
        END""",
        // Questions removed with /forget, so the starter script doesn't bring them back.
        "CREATE TABLE IF NOT EXISTS forgotten (norm TEXT PRIMARY KEY)",
    };

    private final Connection db;
    private final Map<String, String> answers = new HashMap<>();

    public KnowledgeBase(Path file) {
        this(urlFor(file));
    }

    public static KnowledgeBase inMemory() {
        return new KnowledgeBase("jdbc:sqlite::memory:");
    }

    private static String urlFor(Path file) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return "jdbc:sqlite:" + file.toAbsolutePath();
    }

    private KnowledgeBase(String url) {
        try {
            db = DriverManager.getConnection(url);
            try (Statement st = db.createStatement()) {
                for (String sql : SCHEMA) st.execute(sql);
                try (ResultSet rs = st.executeQuery("SELECT norm, answer FROM entries")) {
                    while (rs.next()) answers.put(rs.getString(1), rs.getString(2));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Can't open knowledge: " + e.getMessage(), e);
        }
    }

    public int size() {
        return answers.size();
    }

    @Override
    public void close() {
        try {
            db.close();
        } catch (SQLException ignored) {
            // closing anyway
        }
    }

    public String exact(String question) {
        return answers.get(Text.normalize(question));
    }

    public String search(String question) {
        Match m = searchEntry(Text.normalize(question));
        return m == null ? null : m.answer();
    }

    /** Exact, then close match. */
    public Match find(String question) {
        String norm = Text.normalize(question);
        String answer = answers.get(norm);
        return answer != null ? new Match(norm, answer) : searchEntry(norm);
    }

    private Match searchEntry(String norm) {
        if (norm.isEmpty()) return null;
        // Every word quoted, so FTS operators (AND, OR, NEAR...) are taken literally.
        String query = new LinkedHashSet<>(List.of(norm.split(" "))).stream()
            .map(w -> '"' + w + '"')
            .collect(Collectors.joining(" OR "));
        double bestScore = 0;
        Match best = null;
        try (PreparedStatement ps = db.prepareStatement(
                "SELECT e.norm, e.answer FROM entries_fts f JOIN entries e ON e.id = f.rowid "
                    + "WHERE entries_fts MATCH ? ORDER BY bm25(entries_fts) LIMIT 5")) {
            ps.setString(1, query);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    double score = Text.similarity(norm, rs.getString(1));
                    if (score > bestScore) {
                        bestScore = score;
                        best = new Match(rs.getString(1), rs.getString(2));
                    }
                }
            }
        } catch (SQLException e) {
            return null; // a search problem must never break the chat
        }
        return bestScore >= THRESHOLD ? best : null;
    }

    public boolean add(String question, String answer) {
        String norm = Text.normalize(question);
        if (norm.isEmpty() || answer.isBlank()) return false;
        try {
            try (PreparedStatement ps = db.prepareStatement(
                    "INSERT INTO entries(norm, question, answer) VALUES (?, ?, ?) ON CONFLICT(norm) "
                        + "DO UPDATE SET question = excluded.question, answer = excluded.answer")) {
                ps.setString(1, norm);
                ps.setString(2, question.strip());
                ps.setString(3, answer);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = db.prepareStatement("DELETE FROM forgotten WHERE norm = ?")) {
                ps.setString(1, norm);
                ps.executeUpdate();
            }
        } catch (SQLException e) {
            return false;
        }
        answers.put(norm, answer);
        return true;
    }

    /**
     * Forget a stored question's answer, along with every other phrasing that gives the same answer.
     * Returns how many entries were removed (0 if unknown).
     */
    public int remove(String question) {
        String answer = answers.get(Text.normalize(question));
        if (answer == null) return 0;
        List<String> norms = new ArrayList<>();
        try {
            db.setAutoCommit(false);
            try (PreparedStatement ps = db.prepareStatement("SELECT norm FROM entries WHERE answer = ?")) {
                ps.setString(1, answer);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) norms.add(rs.getString(1));
                }
            }
            try (PreparedStatement ps = db.prepareStatement("DELETE FROM entries WHERE answer = ?")) {
                ps.setString(1, answer);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = db.prepareStatement("INSERT OR IGNORE INTO forgotten(norm) VALUES (?)")) {
                for (String n : norms) {
                    ps.setString(1, n);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            db.commit();
        } catch (SQLException e) {
            rollback();
            return 0;
        } finally {
            autoCommit();
        }
        norms.forEach(answers::remove);
        return norms.size();
    }

    /** Add starter entries whose questions are not known or forgotten. Returns how many were added. */
    public int loadSeed(Reader json) {
        Set<String> forgotten = new HashSet<>();
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("SELECT norm FROM forgotten")) {
            while (rs.next()) forgotten.add(rs.getString(1));
        } catch (SQLException e) {
            return 0;
        }
        int added = 0;
        try {
            db.setAutoCommit(false);
            for (JsonElement item : JsonParser.parseReader(json).getAsJsonArray()) {
                String answer = item.getAsJsonObject().get("answer").getAsString();
                for (JsonElement q : item.getAsJsonObject().getAsJsonArray("questions")) {
                    String norm = Text.normalize(q.getAsString());
                    if (answers.containsKey(norm) || forgotten.contains(norm)) continue;
                    if (add(q.getAsString(), answer)) added++;
                }
            }
            db.commit();
        } catch (SQLException e) {
            rollback();
        } finally {
            autoCommit();
        }
        return added;
    }

    /** Write a clean, consistent copy of the knowledge to {@code target} (which must not exist). */
    public void snapshot(Path target) throws IOException {
        try (PreparedStatement ps = db.prepareStatement("VACUUM INTO ?")) {
            ps.setString(1, target.toAbsolutePath().toString());
            ps.execute();
        } catch (SQLException e) {
            throw new IOException("Couldn't copy knowledge: " + e.getMessage(), e);
        }
    }

    private void rollback() {
        try {
            db.rollback();
        } catch (SQLException ignored) {
            // nothing more to do
        }
    }

    private void autoCommit() {
        try {
            db.setAutoCommit(true);
        } catch (SQLException ignored) {
            // nothing more to do
        }
    }
}
