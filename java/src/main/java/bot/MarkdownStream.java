package bot;

import java.io.PrintWriter;

/**
 * Prints a reply word by word as it streams in, with light Markdown: **bold**, *italic*, `code`,
 * code blocks, bullet and numbered lists, headings and rules. Wraps at the terminal width and
 * keeps the text indented under the "bot ›" label.
 *
 * <p>The cursor is expected to sit at column {@code indent} when the first piece arrives.
 */
public final class MarkdownStream {
    private final PrintWriter out;
    private final Style st;
    private final int width;
    private final int indent;

    private final StringBuilder word = new StringBuilder();
    private final StringBuilder blockLine = new StringBuilder();
    private int col;
    private int hang;
    private int pendingNewlines;
    private boolean started;
    private boolean atLineStart = true;
    private boolean lineHasText;
    private boolean pendingSpace;
    private boolean heading;
    private boolean inBlock;
    private boolean skipFenceLine;
    private boolean bold;
    private boolean italic;
    private boolean code;

    public MarkdownStream(PrintWriter out, Style st, int width, int indent) {
        this.out = out;
        this.st = st;
        this.width = Math.max(width, indent + 10);
        this.indent = indent;
        this.col = indent;
        this.hang = indent;
    }

    public void write(String piece) {
        piece.codePoints().forEach(this::accept);
    }

    public void finish() {
        flushWord();
        if (inBlock && blockLine.length() > 0 && !isFence(blockLine.toString())) printBlockLine(blockLine.toString());
        blockLine.setLength(0);
    }

    private void accept(int cp) {
        if (cp == '\r') return;
        if (inBlock) {
            if (skipFenceLine) {
                if (cp == '\n') skipFenceLine = false;
            } else if (cp == '\n') {
                endBlockLine();
            } else {
                blockLine.appendCodePoint(cp);
            }
            return;
        }
        if (cp == '\n') {
            flushWord();
            if (inBlock && skipFenceLine) {
                skipFenceLine = false; // the fence's own line ends here
                return;
            }
            newline();
        } else if (cp == ' ' || cp == '\t') {
            flushWord();
            if (lineHasText) pendingSpace = true;
        } else {
            word.appendCodePoint(cp);
        }
    }

    private void newline() {
        if (started) pendingNewlines++;
        atLineStart = true;
        lineHasText = false;
        pendingSpace = false;
        heading = false;
        bold = italic = code = false;
        hang = indent;
    }

    private static boolean isFence(String s) {
        return s.strip().startsWith("```");
    }

    private void endBlockLine() {
        String line = blockLine.toString();
        blockLine.setLength(0);
        if (isFence(line)) {
            inBlock = false;
            atLineStart = true;
            lineHasText = false;
            return;
        }
        printBlockLine(line);
    }

    private void printBlockLine(String line) {
        startOutput();
        out.print(st.paint(line, Style.CODE));
        pendingNewlines = 1;
    }

    /** Before any visible text: the newlines owed (at most one blank line), then the indent. */
    private void startOutput() {
        if (pendingNewlines > 0 && started) {
            out.print("\n".repeat(Math.min(pendingNewlines, 2)));
            out.print(" ".repeat(indent));
            col = indent;
        }
        pendingNewlines = 0;
        started = true;
    }

    private void flushWord() {
        if (word.length() == 0) return;
        String w = word.toString();
        word.setLength(0);

        if (atLineStart) {
            atLineStart = false;
            if (w.startsWith("```")) {
                inBlock = true;
                skipFenceLine = true;
                return;
            }
            if (w.equals("-") || w.equals("*") || w.equals("+")) {
                startOutput();
                out.print(st.paint(st.bullet(), Style.GROK) + " ");
                col += 2;
                hang = indent + 2;
                return;
            }
            if (w.matches("#{1,6}")) {
                heading = true;
                return;
            }
            if (w.matches("-{3,}|\\*{3,}|_{3,}")) {
                startOutput();
                out.print(st.paint(st.rule().repeat(Math.min(24, width - col)), Style.FAINT));
                col += Math.min(24, width - col);
                lineHasText = true;
                return;
            }
            if (w.matches("\\d+[.)]")) hang = indent + w.length() + 1;
        }

        StringBuilder rendered = new StringBuilder();
        StringBuilder run = new StringBuilder();
        String[] runStyle = styles();
        int visible = 0;
        for (int i = 0; i < w.length(); ) {
            boolean toggled = true;
            if (w.startsWith("**", i) || w.startsWith("__", i)) {
                bold = !bold;
                i += 2;
            } else if (w.charAt(i) == '`') {
                code = !code;
                i++;
            } else if (w.charAt(i) == '*' && w.length() > 1 && (i == 0 || i == w.length() - 1) && !w.matches("\\*+")) {
                italic = !italic;
                i++;
            } else {
                toggled = false;
            }
            if (toggled) {
                rendered.append(st.paint(run.toString(), runStyle));
                run.setLength(0);
                runStyle = styles();
                continue;
            }
            int cp = w.codePointAt(i);
            run.appendCodePoint(cp);
            visible += Style.width(new String(Character.toChars(cp)));
            i += Character.charCount(cp);
        }
        rendered.append(st.paint(run.toString(), runStyle));
        if (visible == 0) return; // only markers

        startOutput();
        int space = pendingSpace ? 1 : 0;
        if (col + space + visible > width && col > hang) {
            out.print("\n" + " ".repeat(hang));
            col = hang;
            space = 0;
        }
        if (space == 1) out.print(' ');
        out.print(rendered);
        col += space + visible;
        lineHasText = true;
        pendingSpace = false;
    }

    private String[] styles() {
        if (code) return new String[] {Style.CODE};
        if (bold || heading) return italic ? new String[] {Style.BOLD, Style.ITALIC} : new String[] {Style.BOLD};
        if (italic) return new String[] {Style.ITALIC};
        return new String[0];
    }
}
