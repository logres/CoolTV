package com.gathin.tvhome;

import org.junit.Test;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;

public class AppLabelTest {
    @Test
    public void cleanLabelStripsFormattingAndBounds() {
        assertEquals("Netflix", AppAdapter.cleanLabel("Netflix\u202E", "io.example"));
        assertEquals("a b", AppAdapter.cleanLabel("a\n\nb", "io.example"));
        assertEquals("a b c", AppAdapter.cleanLabel("  a \t b\u2028c  ", "io.example"));
        assertEquals("Zero width", AppAdapter.cleanLabel("Zero\u200D width\u200B", "io.example"));
        assertEquals("Retro", AppAdapter.cleanLabel("Retro", "io.example"));
        assertEquals("io.example", AppAdapter.cleanLabel("", "io.example"));
        assertEquals("io.example", AppAdapter.cleanLabel("\u202E\n\u0000", "io.example"));
        assertEquals("io.example", AppAdapter.cleanLabel(null, "io.example"));
        char[] big = new char[100];
        Arrays.fill(big, 'x');
        assertEquals(40, AppAdapter.cleanLabel(new String(big), "io.example").length());
        // 39 letters then an emoji (a surrogate pair): the pair does not fit in 40 and is left out whole.
        String emoji = new String(Character.toChars(0x1F3AE));
        assertEquals(39, AppAdapter.cleanLabel(new String(big, 0, 39) + emoji + "y", "io.example").length());
        assertEquals(new String(big, 0, 38) + emoji, AppAdapter.cleanLabel(new String(big, 0, 38) + emoji + "y", "io.example"));
    }
}
