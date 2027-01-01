package org.localscribe;

import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.localscribe.KeyboardLexicon.Candidate;

// One controller per input view. Learning is opt-in and limited to explicit candidate picks.
// No text is ever requested from the editor, including for correction or deletion.
final class TypingSession {
    enum Layout {
        PINYIN("全拼", 0), NINE("九键", 1), WUBI("五笔", KeyboardLexicon.WUBI),
        HAND("手写", KeyboardLexicon.INK);

        final String label;
        final int mode;
        Layout(String label, int mode) { this.label = label; this.mode = mode; }
    }

    interface Host {
        boolean accepts(EditorInfo editor, InputConnection connection);
        void clearTouches();
        void drawChoices();
        void drawKeys();
        void explainPreedit();
    }

    private final Host host;
    private final KeyboardLexicon lexicon;
    private final TypingPreferences preferences;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Integer> pendingSelections = new ArrayDeque<>();
    private final ArrayDeque<Runnable> afterLookup = new ArrayDeque<>();
    private final Runnable expire = this::abort;
    private EditorInfo editor;
    private InputConnection field;
    // Only typed spelling belongs in raw. Gesture data can never become literal input.
    private String raw = "";
    final TypingInk ink = new TypingInk();
    private int gestureLength;
    private int caret, revision, boundInputType, queryMode;
    private boolean eligible;
    private boolean selected, awaiting, composing;
    private List<Candidate> choices = Collections.emptyList();
    Layout layout = Layout.PINYIN;
    boolean english, direct, numeric, phone, address, email, password;
    int shift;

    TypingSession(Host host, KeyboardLexicon lexicon, TypingPreferences preferences) {
        this.host = host;
        this.lexicon = lexicon;
        this.preferences = preferences;
    }

    void bind(EditorInfo e, InputConnection connection, boolean t9) {
        detach();
        if (e == null) return;
        editor = e;
        boundInputType = e.inputType;
        eligible = TypingPreferences.eligible(e);
        field = connection;
        caret = Math.min(e.initialSelStart, e.initialSelEnd);
        selected = e.initialSelStart != e.initialSelEnd;
        int kind = e.inputType & InputType.TYPE_MASK_CLASS;
        int variation = e.inputType & InputType.TYPE_MASK_VARIATION;
        phone = kind == InputType.TYPE_CLASS_PHONE;
        numeric = phone || kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_DATETIME;
        password = kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
                || kind == InputType.TYPE_CLASS_TEXT && !DictationKeyboard.allowed(e);
        email = kind == InputType.TYPE_CLASS_TEXT &&
                (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                        || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS);
        address = email || kind == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_URI;
        direct = numeric || password || address || kind != InputType.TYPE_CLASS_TEXT;
        english = direct;
        layout = t9 ? Layout.NINE : Layout.PINYIN;
        shift = 0;
    }

    boolean active() {
        return editor != null && editor.inputType == boundInputType
                && eligible == TypingPreferences.eligible(editor)
                && field != null && host.accepts(editor, field);
    }

    boolean canLearn() { return eligible && !direct && active(); }
    boolean learning() { return canLearn() && preferences.current() != null; }

    void resetLearning(boolean enabled) {
        if (!canLearn()) return;
        abort();
        preferences.reset(enabled);
        host.drawKeys();
    }

    String buffer() { return raw; }
    List<Candidate> choices() { return choices; }
    int revision() { return revision; }
    boolean multiline() { return DictationKeyboard.multiline(editor); }
    boolean waiting() { return awaiting; }
    boolean hasCode() { return !english && !raw.isEmpty(); }

    boolean gesture() { return gestureLength > 0 || ink.size() != 0; }

    void detach() {
        reset(false);
        pendingSelections.clear();
        field = null;
        editor = null;
        eligible = false;
        shift = 0;
    }

    void abort() {
        pendingSelections.clear();
        reset(true);
    }

    private void reset(boolean repaint) {
        // Finish only our own composing span and only on the original connection.
        boolean finish = composing && active();
        composing = false;
        raw = "";
        gestureLength = 0;
        ink.clear();
        host.clearTouches();
        afterLookup.clear();
        invalidate();
        if (finish) field.finishComposingText();
        if (repaint) host.drawChoices();
    }

    private void invalidate() {
        revision++;
        awaiting = false;
        main.removeCallbacks(expire);
        choices = Collections.emptyList();
        lexicon.cancel();
    }

    private void query(String input, int mode) {
        invalidate();
        awaiting = !direct && !input.isEmpty();
        host.drawChoices();
        if (!awaiting) return;
        int request = revision;
        main.postDelayed(expire, 45000);
        queryMode = mode;
        lexicon.lookup(input, mode, canLearn() ? preferences.current() : null, found -> {
            if (request != revision || !active()) return;
            choices = found;
            awaiting = false;
            if (found.isEmpty() && !afterLookup.isEmpty()) host.drawChoices();
            if (afterLookup.isEmpty()) {
                host.drawChoices();
                return;
            }
            // A fast space or punctuation tap may arrive before the dictionary.
            // Only replay explicit typing in this field, never an editor action.
            ArrayDeque<Runnable> queued = new ArrayDeque<>(afterLookup);
            afterLookup.clear();
            while (!queued.isEmpty() && active()) queued.removeFirst().run();
        });
    }

    void selection(int start, int end, int composingStart, int composingEnd) {
        boolean wasSelected = selected;
        selected = start != end;
        // Hosts can coalesce several IME-originated cursor changes.
        if (!selected && caret < 0 && composing && composingStart >= 0
                && composingEnd == end && raw.length() == composingEnd - composingStart) {
            caret = end;
            return;
        }
        if (!selected && pendingSelections.contains(end)) {
            while (pendingSelections.removeFirst() != end) { /* consume acknowledgments */ }
            if (!pendingSelections.isEmpty()) return;
            if (!composing || (composingStart >= 0 && composingEnd == end)) return;
        } else if (!selected && !wasSelected && end == caret
                && (!composing || (composingStart >= 0 && composingEnd == end))) {
            return;
        }
        // A user move or an editor that ended composing invalidates every pending choice.
        caret = Math.min(start, end);
        abort();
    }

    private void expect(int next) {
        if (next >= 0 && !direct) {
            if (pendingSelections.size() == 64) pendingSelections.removeFirst();
            pendingSelections.addLast(next);
        }
        caret = next;
        selected = false;
    }

    private boolean write(String value, boolean compose) {
        if (!active()) return false;
        int next = caret < 0 ? -1 : caret + value.length() - (composing ? raw.length() : 0);
        boolean ok = compose ? field.setComposingText(value, 1) : field.commitText(value, 1);
        if (!ok) return false;
        composing = compose;
        expect(next);
        return true;
    }

    TypingInk.Stroke beginStroke(float x, float y) {
        if (!active() || direct || english || layout != Layout.HAND) return null;
        TypingInk.Stroke stroke = ink.begin(x, y);
        if (stroke == null) { host.explainPreedit(); return null; }
        invalidate();
        gestureLength = 0;
        main.postDelayed(expire, 45000);
        host.drawChoices();
        return stroke;
    }

    void readInk() {
        if (!active() || direct || english || layout != Layout.HAND) return;
        String input = ink.input();
        gestureLength = input.length();
        query(input, KeyboardLexicon.INK);
    }

    void undoStroke() {
        if (!active() || ink.size() == 0) return;
        host.clearTouches();
        ink.undo();
        readInk();
    }

    void glide(String input) {
        if (!active() || direct || !english || input.length() < 3 || input.length() > 64) return;
        reset(false);
        gestureLength = input.length();
        query(input, KeyboardLexicon.GLIDE);
    }

    void letter(String key) {
        if (!active() || (!english && layout == Layout.HAND)) return;
        if (gesture()) reset(false);
        if (!afterLookup.isEmpty()) {
            if (afterLookup.size() < 64) afterLookup.addLast(() -> letter(key));
            return;
        }
        if (direct) {
            write(key, false);
        } else {
            if (raw.length() == (!english && layout == Layout.WUBI ? 4 : 64)) {
                if (hasCode()) { host.explainPreedit(); return; }
                if (!keepRaw()) return;
            }
            String word = raw + key;
            if (english && !write(word, true)) {
                reset(true);
                write(key, false);
            } else {
                raw = word;
                query(raw, english ? 2 : layout.mode);
            }
        }
        if (shift == 1) {
            shift = 0;
            host.drawKeys();
        }
    }

    // Chinese preedit may be inserted literally only by an explicit raw-text choice.
    boolean keepRaw() {
        if (!active() || gesture()) return false;
        if (!english && !raw.isEmpty() && !write(raw, false)) return false;
        reset(true);
        return true;
    }

    String display(Candidate candidate) {
        String text = candidate.text;
        if (!english || text.isEmpty()) return text;
        if (gesture() ? shift == 0 : raw.isEmpty() || !Character.isUpperCase(raw.charAt(0))) return text;
        if (gesture() ? shift == 2 : raw.length() > 1 && raw.equals(raw.toUpperCase(Locale.ROOT)))
            return text.toUpperCase(Locale.ROOT);
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    void choose(int request, Candidate candidate) {
        accept(request, candidate, true);
    }

    private void accept(int request, Candidate candidate, boolean tapped) {
        if (request != revision || !active() || direct || !choices.contains(candidate)) return;
        int used = candidate.consumed;
        if (gesture()) {
            if (!tapped || gestureLength == 0 || used != gestureLength) return;
        } else if (used < 0 || used > raw.length() || (used == 0) != raw.isEmpty()) return;
        String chosen = display(candidate);
        if (chosen.isEmpty() || !write(chosen, false)) return;
        if (request != revision || !active()) return;
        if (tapped && canLearn()) preferences.record(queryMode, candidate);
        if (gesture()) {
            reset(true);
            if (shift == 1) {
                shift = 0;
                host.drawKeys();
            }
            return;
        }
        raw = raw.substring(used);
        while (raw.startsWith("'")) raw = raw.substring(1);
        if (english) query("", 2);
        else if (!raw.isEmpty()) query(raw, layout.mode);
        else query(chosen, 3);
    }

    void backspace() {
        if (!active()) return;
        if (gesture()) {
            if (ink.size() != 0) undoStroke();
            else reset(true);
            return;
        }
        if (!afterLookup.isEmpty()) {
            afterLookup.removeLast();
            return;
        }
        if (!raw.isEmpty()) {
            String shortened = raw.substring(0, raw.length() - 1);
            if (composing && !write(shortened, !shortened.isEmpty())) {
                reset(true);
                return;
            }
            raw = shortened;
            query(raw, english ? 2 : layout.mode);
            return;
        }
        reset(true);
        if (selected) write("", false);
        else if (field.deleteSurroundingTextInCodePoints(1, 0)) {
            pendingSelections.clear();
            caret = -1;
        }
    }

    void literal(String value) {
        if (!active()) return;
        if (gesture()) { host.explainPreedit(); return; }
        if (direct) {
            write(value, false);
            return;
        }
        if (!english && !raw.isEmpty() && awaiting) {
            if (afterLookup.size() < 64) afterLookup.addLast(() -> literal(value));
            return;
        }
        if (hasCode()) {
            if (choices.isEmpty()) {
                host.explainPreedit();
                return;
            }
            Candidate candidate = choices.get(0);
            boolean space = " ".equals(value);
            if (!space && candidate.consumed != raw.length()) {
                host.explainPreedit();
                return;
            }
            accept(revision, candidate, false);
            if (space || !raw.isEmpty()) return;
        }
        if (keepRaw()) write(value, false);
    }

    private void keyEvent(int code) {
        field.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        field.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    void move(boolean right) {
        if (hasCode() || gesture()) { host.explainPreedit(); return; }
        if (keepRaw()) keyEvent(right ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT);
    }

    private int action() {
        if (editor == null || (editor.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0)
            return EditorInfo.IME_ACTION_NONE;
        return editor.imeOptions & EditorInfo.IME_MASK_ACTION;
    }

    String enterLabel() {
        if (gesture()) return "取消";
        if (hasCode()) return "原文";
        switch (action()) {
            case EditorInfo.IME_ACTION_GO: return "前往";
            case EditorInfo.IME_ACTION_SEARCH: return "搜索";
            case EditorInfo.IME_ACTION_SEND: return "发送";
            case EditorInfo.IME_ACTION_NEXT: return "下一项";
            case EditorInfo.IME_ACTION_DONE: return "完成";
            case EditorInfo.IME_ACTION_PREVIOUS: return "上一项";
            default: return multiline() ? "换行" : "回车";
        }
    }

    // This is the only editor action path. A Chinese preedit tap only accepts raw input.
    void enter() {
        if (!active()) return;
        if (gesture()) { abort(); return; }
        boolean code = hasCode();
        if (!keepRaw() || code) return;
        int action = action();
        if (action > EditorInfo.IME_ACTION_NONE) field.performEditorAction(action);
        else if (multiline()) write("\n", false);
        else keyEvent(KeyEvent.KEYCODE_ENTER);
    }
}
