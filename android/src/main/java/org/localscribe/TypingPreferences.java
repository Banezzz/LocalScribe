package org.localscribe;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import java.util.Map;
import org.localscribe.KeyboardLexicon.Candidate;

// Owned by the IME. Only an eligible field may access this separate, private file.
final class TypingPreferences {
    private final Context app;
    private SharedPreferences store;
    private TypingFrequency frequency;

    TypingPreferences(Context context) { app = context.getApplicationContext(); }

    static boolean eligible(EditorInfo editor) {
        if (editor == null || editor.privateImeOptions != null && !editor.privateImeOptions.isEmpty())
            return false;
        return eligible(editor.inputType, editor.imeOptions);
    }

    static boolean eligible(int type, int flags) {
        if ((flags & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
                || (type & InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT
                || (type & (InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        | InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE)) != 0) return false;
        int variation = type & InputType.TYPE_MASK_VARIATION;
        return variation == InputType.TYPE_TEXT_VARIATION_NORMAL
                || variation == InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE
                || variation == InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE;
    }

    TypingFrequency current() {
        if (store == null) {
            store = app.getSharedPreferences("keyboardChoices", Context.MODE_PRIVATE);
            frequency = TypingFrequency.restore(store.getAll());
        }
        return frequency;
    }

    // Clearing rotates the seed. Disabling forgets both it and the entire table.
    void reset(boolean enabled) {
        current();
        frequency = enabled ? new TypingFrequency() : null;
        SharedPreferences.Editor change = store.edit().clear();
        if (enabled) change.putString("seed", frequency.encodedSeed());
        change.apply();
    }

    void record(int mode, Candidate word) {
        if (current() == null) return;
        Map<String, Integer> counts = frequency.record(mode, word);
        SharedPreferences.Editor change = store.edit().clear().putString("seed", frequency.encodedSeed());
        for (Map.Entry<String, Integer> entry : counts.entrySet())
            change.putInt(entry.getKey(), entry.getValue());
        change.apply();
    }
}
