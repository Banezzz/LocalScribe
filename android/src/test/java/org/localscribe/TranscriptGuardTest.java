package org.localscribe;

import org.junit.Test;
import static org.junit.Assert.*;

public class TranscriptGuardTest {
    @Test public void holdRealDecoderLoopAndSpacingVariants() {
        assertTrue(TranscriptGuard.repeated("昨天是 Monday 天天 禮拜二 天天 禮拜二 天天 禮拜二 天天 禮拜二 天天 禮拜二"));
        assertTrue(TranscriptGuard.repeated("Test run. TEST RUN, test run! Test run…"));
    }

    @Test public void preserveNormalCorrectionsAndShortRepeats() {
        assertFalse(TranscriptGuard.repeated("好的好的，我说的是礼拜二，礼拜二早上十点，不是礼拜三。"));
        assertFalse(TranscriptGuard.repeated("Please check the API and check the API logs."));
        assertFalse(TranscriptGuard.repeated("哈哈哈哈"));
        assertFalse(TranscriptGuard.repeated(""));
    }
}
