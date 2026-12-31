package org.localscribe;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.*;
import java.util.List;
import java.util.Locale;
import org.localscribe.KeyboardLexicon.Candidate;
import static org.localscribe.Design.*;

final class TypingPanel extends LinearLayout implements TypingSession.Host {
    private enum Page { LETTERS, NUMBERS, SYMBOLS, EXTRA, EMOJI }
    private static final String[] GROUPS = {"笑脸", "手势", "日常", "心情"};
    private static final String[] EMOJI = {
            "😀 😃 😄 😁 😆 😅 😂 🤣 😊 🙂 😉 😍 🤔 😭 😎 🥹",
            "👍 👎 👏 🙌 🤝 🙏 👌 ✌️ 👋 💪 🤞 🫶 👀 🫡 👊 🥳",
            "☕ 🍵 🍰 🍜 🍎 🥂 🌸 🐱 🐶 ☀️ 🌙 🌧️ 🌈 🎂 🎁 🎉",
            "❤️ 🧡 💛 💚 💙 💜 💔 💕 ✨ ⭐ 🔥 💯 ✅ ❌ ❗ ❓"
    };
    private final DictationKeyboard ime;
    private final TypingSession typing;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final LinearLayout strip, keys;
    private final boolean compact;
    private Button enter, repeat;
    private Page page = Page.LETTERS;
    private int group, keyGeneration;
    private long lastShift;
    private boolean expanded;
    private String hint = "";
    private EditorInfo editor;

    TypingPanel(DictationKeyboard ime, KeyboardLexicon lexicon, boolean compact) {
        super(ime);
        this.ime = ime;
        this.compact = compact;
        typing = new TypingSession(this, lexicon);
        setOrientation(VERTICAL);
        setSaveFromParentEnabled(false);
        setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        strip = new LinearLayout(ime);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        addView(strip, new LayoutParams(-1, dp(compact ? 31 : 42)));
        keys = new LinearLayout(ime);
        keys.setOrientation(VERTICAL);
        addView(keys, new LayoutParams(-1, 0, 1));
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    void bind(EditorInfo field, InputConnection connection) {
        boolean nine = ime.getSharedPreferences("preferences", Context.MODE_PRIVATE)
                .getBoolean("nineKeys", false);
        typing.bind(field, connection, nine);
        editor = field;
        page = typing.numeric ? Page.NUMBERS : Page.LETTERS;
        expanded = false;
        group = 0;
        lastShift = 0;
        hint = "";
        drawKeys();
        drawChoices();
    }

    void detach() {
        stopRepeat();
        typing.detach();
        editor = null;
        strip.removeAllViews();
        keys.removeAllViews();
        keyGeneration++;
    }

    void abort() {
        stopRepeat();
        typing.abort();
    }

    void selection(int start, int end) { typing.selection(start, end); }

    @Override public boolean accepts(EditorInfo e, InputConnection field) {
        return editor == e && ime.acceptsTyping(e, field);
    }

    boolean canSwitch() { return !typing.direct; }
    boolean nine() { return typing.nine; }
    boolean canEmoji() { return !typing.numeric && !typing.password; }

    void switchLayout() {
        if (!canSwitch() || !typing.keepRaw()) return;
        typing.english = false;
        typing.nine = !typing.nine;
        typing.shift = 0;
        ime.getSharedPreferences("preferences", Context.MODE_PRIVATE)
                .edit().putBoolean("nineKeys", typing.nine).apply();
        open(Page.LETTERS);
    }

    void emoji() {
        if (canEmoji()) open(page == Page.EMOJI ? Page.LETTERS : Page.EMOJI);
    }

    void hint(String value) {
        hint = typing.password ? "密码输入 · 听写与联想已关闭" :
                typing.numeric ? "数字输入" : typing.address ? "英文直输" : value;
        drawChoices();
    }

    private void open(Page next) {
        if (!typing.keepRaw()) return;
        page = next;
        expanded = false;
        drawKeys();
        drawChoices();
    }

    private void language() {
        if (!canSwitch() || !typing.keepRaw()) return;
        typing.english = !typing.english;
        typing.shift = 0;
        open(Page.LETTERS);
    }

    private void shift() {
        long now = SystemClock.elapsedRealtime();
        if (typing.shift == 0) typing.shift = 1;
        else typing.shift = typing.shift == 1 && now - lastShift <= 450 ? 2 : 0;
        lastShift = now;
        drawKeys();
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(ime);
        row.setGravity(Gravity.CENTER_VERTICAL);
        keys.addView(row, new LayoutParams(-1, 0, 1));
        return row;
    }

    private Button key(LinearLayout row, String text, String description, float weight, int color, Runnable tap) {
        Button b = new Button(ime);
        b.setText(text);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setIncludeFontPadding(false);
        b.setContentDescription(description);
        b.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        b.setSaveEnabled(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setTypeface(Typeface.DEFAULT, color == -1 ? Typeface.NORMAL : Typeface.BOLD);
        int size = color == -1 ? 21 : 15;
        b.setAutoSizeTextTypeUniformWithConfiguration(10, size, 1, TypedValue.COMPLEX_UNIT_DIP);
        b.setTextColor(color == JADE ? -1 : tone(ime, INK));
        GradientDrawable cap = new GradientDrawable();
        cap.setCornerRadius(dp(7));
        cap.setColor(color == JADE ? 0xff10675d : tone(ime, color));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x555ed5be), cap, null));
        b.setPadding(dp(1), 0, dp(1), 0);
        b.setStateListAnimator(null);
        int generation = keyGeneration;
        b.setOnClickListener(v -> {
            if (generation == keyGeneration && b.isAttachedToWindow() && typing.active()) tap.run();
        });
        LayoutParams params = new LayoutParams(0, -1, weight);
        int gap = dp(compact ? 1 : 2);
        params.setMargins(gap, gap, gap, gap);
        row.addView(b, params);
        return b;
    }

    private Button utility(LinearLayout row, String text, String description, float weight, Runnable tap) {
        return key(row, text, description, weight, FOAM, tap);
    }

    private void literal(LinearLayout row, String value) {
        key(row, value, value, 1, -1, () -> typing.literal(value));
    }

    private void literals(LinearLayout row, String chars) {
        chars.codePoints().forEach(cp -> literal(row, new String(Character.toChars(cp))));
    }

    private void letters(LinearLayout row, String letters) {
        for (String token : letters.split("")) {
            if (token.isEmpty()) continue;
            String value = typing.shift == 0 ? token : token.toUpperCase(Locale.ROOT);
            key(row, value, value, 1, -1, () -> typing.letter(value));
        }
    }

    private final Runnable repeatDelete = new Runnable() {
        @Override public void run() {
            if (repeat == null || !repeat.isPressed() || !typing.active()) { stopRepeat(); return; }
            typing.backspace();
            if (repeat != null) timer.postDelayed(this, 66);
        }
    };

    private void stopRepeat() {
        timer.removeCallbacks(repeatDelete);
        repeat = null;
    }

    private void erase(LinearLayout row, float weight) {
        Button b = utility(row, "⌫", "退格", weight, typing::backspace);
        b.setOnLongClickListener(v -> {
            if (!typing.active()) return false;
            stopRepeat();
            repeat = b;
            repeatDelete.run();
            return true;
        });
        b.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL) stopRepeat();
            return false;
        });
    }

    private void action(LinearLayout row, float weight) {
        String name = typing.enterLabel();
        enter = key(row, name, name, weight, JADE, typing::enter);
    }

    private void bottom(boolean symbols) {
        LinearLayout row = row();
        if (symbols) utility(row, "ABC", "返回字母键盘", 1.25f, () -> open(Page.LETTERS));
        else utility(row, "123", "数字与符号", 1.25f, () -> open(Page.NUMBERS));
        if (canSwitch()) utility(row, typing.english ? "中" : "英", typing.english ? "切换中文" : "切换英文", 1, this::language);
        literal(row, typing.address ? (typing.email ? "@" : "/") : typing.english ? "," : "，");
        key(row, typing.english ? "space" : typing.nine ? "九键 · 空格" : "拼音 · 空格",
                "空格", 3.2f, -1, () -> typing.literal(" "));
        literal(row, typing.english ? "." : "。");
        action(row, 1.65f);
    }

    private void alphabet() {
        letters(row(), "qwertyuiop");
        LinearLayout middle = row();
        View left = new Space(ime), right = new Space(ime);
        middle.addView(left, new LayoutParams(0, 1, .5f));
        letters(middle, "asdfghjkl");
        middle.addView(right, new LayoutParams(0, 1, .5f));
        LinearLayout third = row();
        if (typing.english) {
            Button shift = key(third, typing.shift == 2 ? "⇪" : "⇧",
                    typing.shift == 2 ? "取消大写锁定" : "Shift，双击锁定大写",
                    1.5f, typing.shift == 0 ? FOAM : JADE, this::shift);
            shift.setOnLongClickListener(v -> {
                if (!typing.active()) return false;
                typing.shift = 2;
                drawKeys();
                return true;
            });
        } else utility(third, "分词", "拼音分隔符", 1.5f, this::separator);
        letters(third, "zxcvbnm");
        erase(third, 1.5f);
        bottom(false);
    }

    private void separator() {
        if (typing.buffer().isEmpty()) typing.literal("'");
        else if (!typing.buffer().endsWith("'")) typing.letter("'");
    }

    private void t9() {
        String[] groups = {"分词", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ"};
        for (int r = 0; r < 3; ++r) {
            LinearLayout row = row();
            for (int i = 0; i < 3; ++i) {
                int n = 3 * r + i;
                if (n == 0) utility(row, "分词", "拼音分隔符", 1, this::separator);
                else key(row, (n + 1) + "  " + groups[n], groups[n], 1, -1,
                        () -> typing.letter(Integer.toString(n + 1)));
            }
            if (r == 0) erase(row, .8f);
            else if (r == 1) utility(row, "清除", "清空预编辑", .8f, this::abort);
            else utility(row, "符号", "中英文符号", .8f, () -> open(Page.SYMBOLS));
        }
        bottom(false);
    }

    private void numberPad() {
        String[] extra = typing.phone ? new String[]{"+", "*", "#"} :
                (editor.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_DATETIME
                        ? new String[]{":", "-", "/"} : new String[]{"-", ".", ","};
        for (int r = 0; r < 3; ++r) {
            LinearLayout row = row();
            literals(row, "123456789".substring(3 * r, 3 * r + 3));
            literal(row, extra[r]);
        }
        LinearLayout row = row();
        erase(row, 1);
        literal(row, "0");
        action(row, 2);
    }

    private void symbols() {
        boolean cn = !typing.english;
        boolean more = page == Page.EXTRA;
        literals(row(), "1234567890");
        if (page == Page.NUMBERS) {
            literals(row(), cn ? "？！，。、《》：；…" : "?!,.:;@#-_");
        } else {
            literals(row(), more ? (cn ? "「」『』〈〉［］《》" : "[]{}<>^~|`")
                    : (cn ? "，。！？：；、（）…" : "!@#$%^&*()"));
        }
        LinearLayout third = row();
        String next = more ? "数字" : page == Page.SYMBOLS ? "2/2" : "符号";
        utility(third, next, "切换符号页", 1.5f, () ->
                open(more ? Page.NUMBERS : page == Page.SYMBOLS ? Page.EXTRA : Page.SYMBOLS));
        literals(third, more ? (cn ? "—·￥～【】…" : "\\\":;_+=")
                : (cn ? "“”‘’＋－％" : "'\"+/=[]"));
        erase(third, 1.5f);
        bottom(true);
    }

    private void emojiBoard() {
        LinearLayout top = row();
        for (int i = 0; i < GROUPS.length; i++) {
            int target = i;
            key(top, GROUPS[i], GROUPS[i], 1, group == i ? JADE : FOAM, () -> {
                group = target;
                drawKeys();
            });
        }
        String[] symbols = EMOJI[group].split(" ");
        for (int r = 0; r < 2; r++) {
            LinearLayout row = row();
            for (int i = r * 8; i < r * 8 + 8; ++i) literal(row, symbols[i]);
        }
        LinearLayout row = row();
        utility(row, "ABC", "返回字母键盘", 1, () -> open(Page.LETTERS));
        utility(row, "空格", "空格", 1, () -> typing.literal(" "));
        erase(row, 1);
        action(row, 1);
    }

    @Override public void drawKeys() {
        stopRepeat();
        keys.removeAllViews();
        enter = null;
        if (editor == null) return;
        if (expanded) expandedChoices();
        else if (typing.numeric) numberPad();
        else if (page == Page.LETTERS) {
            if (!typing.english && typing.nine) t9();
            else alphabet();
        } else if (page == Page.EMOJI) emojiBoard();
        else symbols();
    }

    private Button suggestion(LinearLayout row, Candidate candidate, float weight) {
        String word = typing.display(candidate);
        int request = typing.revision();
        Button chip = key(row, word, "候选 " + word, weight, -1, () -> typing.choose(request, candidate));
        chip.setPadding(dp(9), 0, dp(9), 0);
        return chip;
    }

    private void expandedChoices() {
        ScrollView scroll = new ScrollView(ime);
        LinearLayout content = new LinearLayout(ime);
        content.setOrientation(VERTICAL);
        scroll.addView(content);
        keys.addView(scroll, new LayoutParams(-1, -1));
        List<Candidate> words = typing.choices();
        LinearLayout row = null;
        for (int i = 0; i < words.size(); i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(ime);
                content.addView(row, new LayoutParams(-1, dp(compact ? 36 : 50)));
            }
            Button chip = suggestion(row, words.get(i), 1);
            if (i % 3 == 0) {
                for (int count = words.size() - i; count < 3; ++count) {
                    row.addView(new Space(ime), new LayoutParams(0, -1, 1));
                }
            }
        }
    }

    @Override public void drawChoices() {
        if (expanded) {
            expanded = false;
            drawKeys();
        }
        strip.removeAllViews();
        if (editor == null) return;
        String raw = typing.buffer();
        List<Candidate> words = typing.choices();
        if (enter != null) {
            enter.setText(typing.enterLabel());
            enter.setContentDescription(typing.enterLabel());
        }
        if (raw.isEmpty() && words.isEmpty()) {
            TextView note = new TextView(ime);
            note.setText(hint);
            note.setSingleLine(true);
            note.setTextSize(13);
            note.setTextColor(Design.tone(ime, MUTE));
            note.setEllipsize(TextUtils.TruncateAt.END);
            note.setGravity(Gravity.CENTER_VERTICAL);
            strip.addView(note, new LayoutParams(0, -1, 4));
            utility(strip, "◀", "光标左移", 1, () -> typing.move(false));
            utility(strip, "▶", "光标右移", 1, () -> typing.move(true));
            return;
        }
        if (!raw.isEmpty()) {
            int request = typing.revision();
            Button source = utility(strip, raw, "保留原文 " + raw, 1.3f, () -> {
                if (typing.revision() == request) typing.keepRaw();
            });
            source.setLayoutParams(new LayoutParams(dp(compact ? 114 : 78), -1));
        }
        HorizontalScrollView bar = new HorizontalScrollView(ime);
        strip.addView(bar, new LayoutParams(0, -1, 1));
        LinearLayout list = new LinearLayout(ime);
        bar.addView(list, new FrameLayout.LayoutParams(-2, -1));
        for (Candidate word : words) {
            Button chip = suggestion(list, word, 0);
            chip.setLayoutParams(new LayoutParams(-2, -1));
        }
        if (!words.isEmpty()) {
            Button expand = utility(strip, "⌄", "展开候选", 0, () -> {
                expanded = !expanded;
                drawKeys();
                Button toggle = (Button) strip.getChildAt(strip.getChildCount() - 1);
                toggle.setText(expanded ? "⌃" : "⌄");
                toggle.setContentDescription(expanded ? "收起候选" : "展开候选");
            });
            expand.setLayoutParams(new LayoutParams(dp(42), -1));
        }
    }
}
