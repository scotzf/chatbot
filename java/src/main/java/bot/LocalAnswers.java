package bot;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Questions the bot answers by itself, with or without internet: the time, today's date, and
 * arithmetic. The AI doesn't know the time anyway, and sums are exact here.
 */
public final class LocalAnswers {

    private static final Pattern TIME = Pattern.compile(
        "^(?:(?:what|whats|what is) )?(?:the )?(?:current )?time(?: is it)?(?: now| right now)?$");
    private static final Pattern DATE = Pattern.compile(
        "^(?:(?:what|whats|what is) )?(?:the )?(?:todays )?(?:date|day)(?: is it| today| is today| is it today)?$"
            + "|^(?:what|whats|what is) today$|^date today$");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH);

    private final Supplier<LocalDateTime> now;

    public LocalAnswers(Supplier<LocalDateTime> now) {
        this.now = now;
    }

    public LocalAnswers() {
        this(LocalDateTime::now);
    }

    /** The answer, or null if this isn't a question the bot can answer by itself. */
    public String answer(String question) {
        String norm = Text.normalize(question);
        if (TIME.matcher(norm).matches()) return "It's " + now.get().format(CLOCK) + ".";
        if (DATE.matcher(norm).matches()) return "Today is " + now.get().format(DAY) + ".";
        return maths(question);
    }

    // ---- arithmetic -------------------------------------------------------------------------

    private static final Pattern LEAD = Pattern.compile(
        "^(?:what\\s*is|what's|whats|calculate|compute|how\\s+much\\s+is|solve)\\s+");
    private static final Pattern ONLY_MATHS = Pattern.compile("^[0-9.+\\-*/^() ]+$");

    private record Token(char kind, String text) {} // kind: n = number, o = binary op, u = unary minus, ( )

    static String maths(String question) {
        String s = question.toLowerCase(Locale.ROOT).strip()
            .replace('×', '*').replace('÷', '/').replace('−', '-');
        s = s.replaceAll("[?=!]+$", "").strip();
        s = LEAD.matcher(s).replaceFirst("");
        s = s.replaceAll("\\bmultiplied by\\b|\\btimes\\b|(?<=\\d)\\s*x\\s*(?=\\d)", " * ")
            .replaceAll("\\bdivided by\\b|\\bover\\b", " / ")
            .replaceAll("\\bplus\\b", " + ")
            .replaceAll("\\bminus\\b", " - ")
            .replaceAll("\\bto the power of\\b", " ^ ")
            .strip();
        if (!ONLY_MATHS.matcher(s).matches()) return null;

        List<Token> tokens = tokenize(s);
        if (tokens == null || tokens.stream().noneMatch(t -> t.kind() == 'o')) return null;
        double value;
        try {
            Parser p = new Parser(tokens);
            value = p.expr();
            if (!p.atEnd()) return null;
        } catch (ArithmeticException e) {
            return "Can't divide by zero.";
        } catch (IllegalStateException e) {
            return null;
        }
        if (Double.isNaN(value) || Double.isInfinite(value)) return null;
        return display(tokens) + " = " + format(value);
    }

    private static List<Token> tokenize(String s) {
        List<Token> out = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ' ') {
                i++;
            } else if (Character.isDigit(c) || c == '.') {
                int j = i;
                while (j < s.length() && (Character.isDigit(s.charAt(j)) || s.charAt(j) == '.')) j++;
                String num = s.substring(i, j);
                if (!num.matches("\\d+(\\.\\d+)?|\\.\\d+")) return null;
                out.add(new Token('n', num));
                i = j;
            } else if (c == '(' || c == ')') {
                out.add(new Token(c, String.valueOf(c)));
                i++;
            } else { // + - * / ^
                Token prev = out.isEmpty() ? null : out.get(out.size() - 1);
                boolean unary = c == '-' && (prev == null || prev.kind() == 'o' || prev.kind() == 'u' || prev.kind() == '(');
                out.add(new Token(unary ? 'u' : 'o', String.valueOf(c)));
                i++;
            }
        }
        return out;
    }

    private static String display(List<Token> tokens) {
        StringBuilder sb = new StringBuilder();
        for (Token t : tokens) {
            switch (t.kind()) {
                case 'o' -> sb.append(' ').append(switch (t.text()) {
                    case "*" -> "×";
                    case "/" -> "÷";
                    case "-" -> "−";
                    default -> t.text();
                }).append(' ');
                default -> sb.append(t.text());
            }
        }
        return sb.toString();
    }

    private static String format(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return Long.toString((long) v);
        return new BigDecimal(v).round(new MathContext(12)).stripTrailingZeros().toPlainString();
    }

    /** expr = term (('+'|'-') term)* ; term = power (('*'|'/') power)* ; power = unary ('^' power)? */
    private static final class Parser {
        private final List<Token> t;
        private int i;

        Parser(List<Token> tokens) {
            this.t = tokens;
        }

        boolean atEnd() {
            return i == t.size();
        }

        private Token peek() {
            return i < t.size() ? t.get(i) : null;
        }

        private boolean isOp(String op) {
            Token p = peek();
            return p != null && p.kind() == 'o' && p.text().equals(op);
        }

        double expr() {
            double v = term();
            while (isOp("+") || isOp("-")) {
                boolean plus = t.get(i++).text().equals("+");
                double r = term();
                v = plus ? v + r : v - r;
            }
            return v;
        }

        private double term() {
            double v = power();
            while (isOp("*") || isOp("/")) {
                boolean times = t.get(i++).text().equals("*");
                double r = power();
                if (!times && r == 0) throw new ArithmeticException("divide by zero");
                v = times ? v * r : v / r;
            }
            return v;
        }

        private double power() {
            double base = unary();
            if (isOp("^")) {
                i++;
                return Math.pow(base, power());
            }
            return base;
        }

        private double unary() {
            Token p = peek();
            if (p == null) throw new IllegalStateException("missing number");
            if (p.kind() == 'u') {
                i++;
                return -unary();
            }
            if (p.kind() == 'n') {
                i++;
                return Double.parseDouble(p.text());
            }
            if (p.kind() == '(') {
                i++;
                double v = expr();
                Token close = peek();
                if (close == null || close.kind() != ')') throw new IllegalStateException("missing )");
                i++;
                return v;
            }
            throw new IllegalStateException("unexpected " + p.text());
        }
    }
}
