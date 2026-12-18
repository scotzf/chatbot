package bot;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Text helpers shared by the knowledge store and the chat engine. */
public final class Text {
    private Text() {}

    private static final Pattern APOSTROPHES = Pattern.compile("['\u2019`]");
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

    static final Set<String> TIME_WORDS = words(
        "time date today tonight now news weather latest current yesterday tomorrow");

    /** Words that carry little meaning on their own. Ignored when scoring a close match. */
    static final Set<String> STOP_WORDS = words("""
        a an the is are am was were be been do does did can could would should will
        i me my you your yours we us our it its this that these those there here
        what whats who whos how hows why where when which
        to of in on at for with about and or but so if
        tell please say give know just hey much very really lot""");

    static final Map<String, String> SHORTHAND = Map.ofEntries(
        Map.entry("u", "you"), Map.entry("ya", "you"), Map.entry("ur", "your"),
        Map.entry("r", "are"), Map.entry("y", "why"), Map.entry("pls", "please"),
        Map.entry("plz", "please"), Map.entry("thx", "thanks"), Map.entry("tnx", "thanks"),
        Map.entry("wat", "what"), Map.entry("wut", "what"), Map.entry("wht", "what"),
        Map.entry("abt", "about"), Map.entry("bc", "because"));

    private static Set<String> words(String s) {
        return Set.of(s.trim().split("\\s+"));
    }

    /** Lowercase, drop apostrophes, other punctuation to spaces, expand chat shorthand, collapse spaces. */
    public static String normalize(String text) {
        String t = APOSTROPHES.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("");
        return Arrays.stream(NON_WORD.matcher(t).replaceAll(" ").trim().split(" "))
            .filter(w -> !w.isEmpty())
            .map(w -> SHORTHAND.getOrDefault(w, w))
            .collect(Collectors.joining(" "));
    }

    /** True if the answer would go stale (time, news, weather...). */
    public static boolean isTimeSensitive(String text) {
        for (String w : normalize(text).split(" ")) if (TIME_WORDS.contains(w)) return true;
        return false;
    }

    static Set<String> contentWords(String norm) {
        Set<String> all = new HashSet<>(Arrays.asList(norm.split(" ")));
        all.remove("");
        Set<String> meaningful = new HashSet<>(all);
        meaningful.removeAll(STOP_WORDS);
        return meaningful.isEmpty() ? all : meaningful;
    }

    /** Jaccard overlap of the meaningful words in two normalised questions. */
    static double similarity(String a, String b) {
        Set<String> wa = contentWords(a), wb = contentWords(b);
        if (wa.isEmpty() || wb.isEmpty()) return 0;
        Set<String> inter = new HashSet<>(wa);
        inter.retainAll(wb);
        Set<String> union = new HashSet<>(wa);
        union.addAll(wb);
        return (double) inter.size() / union.size();
    }
}
