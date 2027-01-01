package org.localscribe;

import org.junit.Test;
import static org.junit.Assert.*;

public class TypingGlideTest {
    private static TypingGlide row(int width) {
        TypingGlide glide = new TypingGlide();
        for (int i = 0; i < 6; i++)
            glide.key("qwerty".charAt(i), 7 + i * width, 10, 5 + (i + 1) * width, 60);
        return glide;
    }

    @Test public void fastSwipeIncludesInterveningKeysAndRelease() {
        for (int pitch : new int[]{19, 30, 84}) {
            TypingGlide glide = row(pitch);
            float start = 7 + pitch / 2f;
            assertTrue(glide.start(start, 30, 8));
            glide.move(start + 5 * pitch, 32);
            assertEquals("qwerty", glide.input());
            glide.move(start + 5 * pitch, 33);
            glide.move(start + 3 * pitch, 33);
            assertEquals("qwertytr", glide.input());
        }
    }

    @Test public void ignoreSpaceTapJitterAndTwoLetterDrags() {
        TypingGlide glide = row(30);
        assertFalse(glide.start(22, 90, 8));
        assertTrue(glide.start(34, 30, 8));
        glide.move(38, 30);
        glide.move(33, 30);
        assertFalse(glide.claimed());
        TypingGlide shortDrag = row(30);
        assertTrue(shortDrag.start(22, 30, 8));
        shortDrag.move(52, 30);
        assertFalse(shortDrag.claimed());
    }

    @Test public void overflowSuppressesTheTapWithoutSubmittingATruncatedPath() {
        TypingGlide glide = row(30);
        assertTrue(glide.start(22, 30, 8));
        for (int i = 1; i <= 63; i++) glide.move(22 + 30 * (i % 2), 30);
        assertEquals(64, glide.input().length());
        glide.move(22, 30);
        assertTrue(glide.claimed());
        assertEquals("", glide.input());
    }
}
