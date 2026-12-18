package bot;

import static org.junit.jupiter.api.Assertions.*;

import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;

class MarkdownStreamTest {

    /** Renders without colour; pieces arrive as given, like a stream. */
    static String render(int width, String... pieces) {
        StringWriter sw = new StringWriter();
        PrintWriter out = new PrintWriter(sw);
        MarkdownStream md = new MarkdownStream(out, new Style(false, true), width, 6);
        for (String p : pieces) md.write(p);
        md.finish();
        out.flush();
        return sw.toString();
    }

    @Test
    void plainTextPassesThrough() {
        assertEquals("Hello there!", render(80, "Hel", "lo the", "re!"));
    }

    @Test
    void boldAndCodeMarkersRemoved() {
        assertEquals("Use print to show text.", render(80, "Use **print** to ", "show `text`."));
    }

    @Test
    void wrapsAtWidthWithIndent() {
        // width 20, indent 6: 14 columns of text per line
        assertEquals("one two three\n      four five six", render(20, "one two three four five six"));
    }

    @Test
    void bulletsBecomeDotsAndHang() {
        assertEquals("Fruit:\n      • apple\n      • banana", render(80, "Fruit:\n- apple\n* banana"));
        assertEquals("• aaaa bbbb\n        cccc", render(18, "- aaaa bbbb cccc"));
    }

    @Test
    void headingsLoseHashes() {
        assertEquals("Title\n      body", render(80, "## Title\nbody"));
    }

    @Test
    void codeBlockShownAsIsWithoutFences() {
        String out = render(80, "Try:\n```java\nint x = 1;\n  y();\n```\nDone");
        assertEquals("Try:\n      int x = 1;\n        y();\n      Done", out);
    }

    @Test
    void blankLinesCollapsed() {
        assertEquals("a\n\n      b", render(80, "a\n\n\n\nb"));
    }

    @Test
    void numberedListKept() {
        assertEquals("1. one\n      2. two", render(80, "1. one\n2. two"));
    }

    @Test
    void lonelyStarIsKept() {
        assertEquals("5 * 3 = 15", render(80, "5 * 3 = 15"));
    }
}
