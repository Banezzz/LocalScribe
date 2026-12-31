package org.localscribe;

// Repetition is ambiguous. Withhold an automatic action, never drop or rewrite words.
final class TranscriptGuard {
    static boolean repeated(String source) {
        int[] words = source.codePoints().filter(Character::isLetterOrDigit)
                .map(Character::toLowerCase).toArray();
        // Long, consecutive loops seen in short mixed-language dictations.
        for (int period = 1; period <= Math.min(32, words.length / 4); ++period) {
            int matched = 0;
            int threshold = Math.max(16, 4 * period) - period;
            for (int i = period; i < words.length; ++i) {
                if (words[i] != words[i - period]) matched = 0;
                else if (++matched >= threshold) return true;
            }
        }
        return false;
    }
}
