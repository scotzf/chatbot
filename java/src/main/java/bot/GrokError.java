package bot;

/** A failure to show the user: a 1-3 word title and a short hint. */
public final class GrokError extends RuntimeException {
    private final String title;
    private final String hint;

    public GrokError(String title, String hint) {
        super(hint.isEmpty() ? title : title + ": " + hint);
        this.title = title;
        this.hint = hint;
    }

    public String title() {
        return title;
    }

    public String hint() {
        return hint;
    }
}
