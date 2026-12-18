package bot;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class LocalAnswersTest {

    // Friday 18 December 2026, 6:05 PM
    static final LocalAnswers LOCAL = new LocalAnswers(() -> LocalDateTime.of(2026, 12, 18, 18, 5));

    @Test
    void time() {
        assertEquals("It's 6:05 PM.", LOCAL.answer("What time is it?"));
        assertEquals("It's 6:05 PM.", LOCAL.answer("whats the time"));
        assertEquals("It's 6:05 PM.", LOCAL.answer("time now"));
    }

    @Test
    void date() {
        assertEquals("Today is Friday, 18 December 2026.", LOCAL.answer("What's the date today?"));
        assertEquals("Today is Friday, 18 December 2026.", LOCAL.answer("what day is it"));
        assertEquals("Today is Friday, 18 December 2026.", LOCAL.answer("todays date"));
    }

    @Test
    void notEveryDateQuestionIsToday() {
        assertNull(LOCAL.answer("what is the date of the Philippines Independence Day"));
        assertNull(LOCAL.answer("what time does the store open"));
    }

    @Test
    void maths() {
        assertEquals("12 × 7 = 84", LOCAL.answer("what is 12*7"));
        assertEquals("(2 + 3) × 4 = 20", LOCAL.answer("calculate (2+3)*4"));
        assertEquals("10 ÷ 4 = 2.5", LOCAL.answer("10 / 4"));
        assertEquals("2 ^ 10 = 1024", LOCAL.answer("2^10"));
        assertEquals("15 × 3 = 45", LOCAL.answer("what's 15 times 3?"));
        assertEquals("100 − 1 = 99", LOCAL.answer("100 minus 1"));
        assertEquals("7 + 8 = 15", LOCAL.answer("7 plus 8"));
        assertEquals("9 ÷ 3 = 3", LOCAL.answer("9 divided by 3"));
        assertEquals("1.5 + 1.25 = 2.75", LOCAL.answer("1.5 + 1.25"));
        assertEquals("-3 + 5 = 2", LOCAL.answer("-3 + 5"));
    }

    @Test
    void mathsEdgeCases() {
        assertEquals("Can't divide by zero.", LOCAL.answer("5 / 0"));
        assertNull(LOCAL.answer("2024")); // a number alone isn't a sum
        assertNull(LOCAL.answer("what is python 3"));
        assertNull(LOCAL.answer("5 +"));
        assertNull(LOCAL.answer("((1+2)"));
        assertNull(LOCAL.answer("covid-19"));
    }
}
