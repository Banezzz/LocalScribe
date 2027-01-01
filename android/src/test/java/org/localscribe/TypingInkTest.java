package org.localscribe;

import org.junit.Test;
import static org.junit.Assert.*;

public class TypingInkTest {
    @Test public void dotAndBentStrokeRoundTripThroughUndo() {
        TypingInk ink = new TypingInk();
        ink.begin(0, 1);
        TypingInk.Stroke stroke = ink.begin(0, 0);
        stroke.add(1, 0);
        stroke.add(1, 1);
        String result = ink.input();
        assertTrue(result.startsWith("az/aa"));
        assertTrue(result.contains("za"));
        assertTrue(result.endsWith("zz"));
        ink.undo();
        assertEquals("az", ink.input());
        ink.clear();
        assertEquals("", ink.input());
    }

    @Test public void sparseAndDenseSamplesRetainTheSameLine() {
        TypingInk ink = new TypingInk();
        ink.begin(0, 0).add(1, 0);
        String line = ink.input();
        ink.clear();
        TypingInk.Stroke dense = ink.begin(0, 0);
        for (int i = 1; i <= 2000; i++) dense.add(i / 2000f, 0);
        assertEquals(line, ink.input());
    }

    @Test public void fortyLongStrokesKeepBothEndpointsAndRejectOverflow() {
        TypingInk ink = new TypingInk();
        for (int i = 0; i < 40; i++) {
            TypingInk.Stroke stroke = ink.begin(-1, 0);
            stroke.add(1, 0);
            stroke.add(1, 1.5f);
        }
        assertNull(ink.begin(0, 0));
        String input = ink.input();
        assertTrue(input.length() <= 1024);
        assertEquals(40, input.split("/").length);
        for (String line : input.split("/")) {
            assertTrue(line.matches("aa(?:[a-z]{2})+zz"));
        }
    }
}
