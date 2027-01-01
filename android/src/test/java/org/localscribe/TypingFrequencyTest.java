package org.localscribe;

import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.localscribe.KeyboardLexicon.Candidate;
import static org.junit.Assert.*;

public class TypingFrequencyTest {
    @Test public void allowOnlyOrdinaryTextWithoutPrivacyFlags() {
        int text = InputType.TYPE_CLASS_TEXT;
        assertTrue(TypingPreferences.eligible(text | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 0));
        assertFalse(TypingPreferences.eligible(text, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING));
        for (int flag : new int[]{InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_URI,
                InputType.TYPE_TEXT_VARIATION_PERSON_NAME, InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS,
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE})
            assertFalse(TypingPreferences.eligible(text | flag, 0));
        assertFalse(TypingPreferences.eligible(InputType.TYPE_CLASS_PHONE, 0));
        assertFalse(TypingPreferences.eligible(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD, 0));
    }

    @Test public void restoreOnlyBoundedIdentifiersAndKeepPrefixSlots() {
        assertNull(TypingFrequency.restore(Collections.emptyMap()));
        Candidate first = new Candidate("你好", "nihao", 5);
        Candidate prefix = new Candidate("你", "ni", 2);
        Candidate preferred = new Candidate("拟好", "nihao", 5);
        TypingFrequency counts = new TypingFrequency();
        counts.record(0, prefix);
        Map<String, Object> stored = new HashMap<>(counts.record(0, preferred));
        assertEquals(2, stored.size());
        for (String key : stored.keySet()) assertTrue(key.matches("[A-Za-z0-9+/]{22}=="));
        stored.put("seed", counts.encodedSeed());
        TypingFrequency restored = TypingFrequency.restore(stored);
        assertNotNull(restored);
        List<Candidate> words = Arrays.asList(first, prefix, preferred);
        restored.rank(1, words);
        assertEquals(Arrays.asList(first, prefix, preferred), words);
        restored.rank(0, words);
        assertEquals(Arrays.asList(preferred, prefix, first), words);
        stored.put("seed", new TypingFrequency().encodedSeed());
        words = Arrays.asList(first, prefix, preferred);
        TypingFrequency.restore(stored).rank(0, words);
        assertEquals(first, words.get(0));
        stored.put("seed", "broken");
        assertNull(TypingFrequency.restore(stored));
    }

    @Test public void evictionAndSaturationRetainFrequentlyPickedWord() {
        TypingFrequency counts = new TypingFrequency();
        Candidate frequent = new Candidate("hello", "", 4);
        for (int i = 0; i < 270; i++) counts.record(5, frequent);
        for (int i = 0; i < TypingFrequency.LIMIT; i++)
            counts.record(5, new Candidate("test" + i, "", 4));
        Map<String, Integer> saved = counts.record(5, new Candidate("help", "", 4));
        assertEquals(TypingFrequency.LIMIT, saved.size());
        assertEquals(255, (int) Collections.max(saved.values()));
        List<Candidate> words = Arrays.asList(new Candidate("help", "", 4), frequent);
        counts.rank(5, words);
        assertEquals(frequent, words.get(0));
    }
}
