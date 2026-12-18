package bot;

/**
 * Colours and icons for the terminal.
 *
 * <p>{@code color}: use ANSI colour codes. {@code fancy}: the terminal can draw emoji (Windows
 * Terminal, macOS, Linux). The old Windows console can't, so it gets plain symbols instead.
 */
public final class Style {

    // 256-colour palette. Colour means something: cyan = own knowledge, violet = Grok,
    // red = problem, green = good, yellow = changed.
    public static final String KNOWN = "38;5;51";
    public static final String GROK = "38;5;141";
    public static final String ERROR = "38;5;203";
    public static final String GOOD = "38;5;42";
    public static final String WARN = "38;5;221";
    public static final String MUTED = "38;5;244";
    public static final String FAINT = "38;5;238";
    public static final String CODE = "38;5;215";
    public static final String BOLD = "1";
    public static final String ITALIC = "3";
    public static final String DIM = "2";
    public static final String BADGE = "1;97;48;5;92";

    private final boolean color;
    private final boolean fancy;

    public Style(boolean color, boolean fancy) {
        this.color = color;
        this.fancy = fancy;
    }

    /** Detect what the current terminal can show. */
    public static Style detect(boolean color) {
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        boolean modern = !windows || System.getenv("WT_SESSION") != null || System.getenv("TERM_PROGRAM") != null;
        return new Style(color, modern);
    }

    public String paint(String text, String... codes) {
        if (!color || codes.length == 0 || text.isEmpty()) return text;
        return "\033[" + String.join(";", codes) + "m" + text + "\033[0m";
    }

    public String start(String... codes) {
        return color && codes.length > 0 ? "\033[" + String.join(";", codes) + "m" : "";
    }

    public String reset() {
        return color ? "\033[0m" : "";
    }

    public String clearScreen() {
        return color ? "\033[H\033[2J" : "";
    }

    public String known() { return fancy ? "⚡" : "»"; }
    public String grok() { return fancy ? "🌐" : "»"; }
    public String time() { return fancy ? "⏱" : "Time"; }
    public String box() { return fancy ? "📦" : "Zip"; }
    public String offline() { return fancy ? "📴 Offline" : "Offline"; }
    public String learned() { return fancy ? "📚" : "Learned"; }
    public String forgot() { return fancy ? "🗑" : "Forgot"; }
    public String cross() { return fancy ? "✖" : "x"; }
    public String check() { return fancy ? "✓" : "+"; }
    public String dot() { return fancy ? "●" : "•"; }
    public String stop() { return fancy ? "■" : "#"; }
    public String diamond() { return fancy ? "◆" : "♦"; }
    public String bullet() { return "•"; }
    public String rule() { return "─"; }

    public String[] spinner() {
        return fancy
            ? new String[] {"⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏"}
            : new String[] {"|", "/", "-", "\\"};
    }

    /** Columns a string takes on screen: emoji are two wide. */
    public static int width(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == 0xFE0F || Character.getType(cp) == Character.NON_SPACING_MARK) continue;
            w += cp >= 0x1F300 || cp == 0x26A1 || cp == 0x23F1 ? 2 : 1;
        }
        return w;
    }
}
