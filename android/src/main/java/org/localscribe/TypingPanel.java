package org.localscribe;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.localscribe.KeyboardLexicon.Candidate;
import org.localscribe.TypingSession.Layout;
import static org.localscribe.Design.*;
import org.localscribe.ImeKey.Icon;
import org.localscribe.ImeKey.Face;

final class TypingPanel extends LinearLayout implements TypingSession.Host {
    enum Bar { IDLE, LAYOUTS, PREEDIT, GESTURE, SUGGESTIONS }

    private enum Page { LETTERS, NUMBERS, SYMBOLS, EXTRA, EMOJI, LAYOUTS }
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
    private ImeKey enter;
    private Button repeat;
    private TypingPad pad;
    private final List<Button> glideKeys = new ArrayList<>(26);
    private TypingGlide glide;
    private int trailPoints;
    private final Path trail = new Path();
    private final Paint trailPen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Page page = Page.LETTERS;
    private int group, keyGeneration;
    private long lastShift, lastTip;
    private boolean expanded;
    private EditorInfo editor;

    TypingPanel(DictationKeyboard ime, KeyboardLexicon lexicon, boolean compact, LinearLayout strip) {
        super(ime);
        this.ime = ime;
        this.compact = compact;
        trailPen.setColor(tone(ime, JADE));
        trailPen.setAlpha(150);
        trailPen.setStyle(Paint.Style.STROKE);
        trailPen.setStrokeWidth(dp(4));
        trailPen.setStrokeCap(Paint.Cap.ROUND);
        trailPen.setStrokeJoin(Paint.Join.ROUND);
        typing = new TypingSession(this, lexicon, new TypingPreferences(ime));
        setOrientation(VERTICAL);
        setSaveFromParentEnabled(false);
        setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        this.strip = strip;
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
        drawKeys();
        drawChoices();
    }

    void detach() {
        stopRepeat();
        typing.detach();
        editor = null;
        pad = null;
        glideKeys.clear();
        strip.removeAllViews();
        keys.removeAllViews();
        keyGeneration++;
    }

    void abort() {
        stopRepeat();
        typing.abort();
    }

    void selection(int start, int end, int composingStart, int composingEnd) {
        typing.selection(start, end, composingStart, composingEnd);
    }

    @Override public boolean accepts(EditorInfo e, InputConnection field) {
        return editor == e && ime.acceptsTyping(e, field);
    }

    @Override public void clearTouches() {
        if (pad != null) pad.resetTouch();
        clearGlide();
    }

    @Override public void explainPreedit() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastTip < 1600) return;
        lastTip = now;
        String note = typing.gesture() ? "请点选候选或取消" : "请先选词、点「原文」确认编码，或退格清除";
        Toast.makeText(ime, note, Toast.LENGTH_SHORT).show();
        strip.announceForAccessibility(note);
    }

    boolean prepareSwitch() {
        if (typing.hasCode()) {
            explainPreedit();
            return false;
        }
        abort();
        return true;
    }

    boolean canSwitch() { return !typing.direct; }
    boolean nine() { return typing.layout == Layout.NINE; }
    boolean canEmoji() { return !typing.numeric && !typing.password; }

    void switchLayout() {
        select(nine() ? Layout.PINYIN : Layout.NINE);
    }

    private void select(Layout layout) {
        if (!canSwitch() || !prepareSwitch()) return;
        typing.english = layout == null;
        if (layout != null) typing.layout = layout;
        typing.shift = 0;
        if (layout == Layout.PINYIN || layout == Layout.NINE)
            ime.getSharedPreferences("preferences", Context.MODE_PRIVATE)
                    .edit().putBoolean("nineKeys", nine()).apply();
        showPage(Page.LETTERS);
    }

    void showLayouts() {
        if (canSwitch()) open(page == Page.LAYOUTS ? Page.LETTERS : Page.LAYOUTS);
    }

    String directHint() {
        if (typing.password) return "密码输入 · 联想已关闭";
        if (typing.numeric) return "数字输入";
        if (typing.address) return "英文直输";
        return "仅手输";
    }

    private void layouts() {
        LinearLayout top = row();
        for (Layout layout : Layout.values()) {
            boolean selected = !typing.english && typing.layout == layout;
            key(top, layout.label, "选择" + layout.label, 1,
                    selected ? JADE : FOAM, () -> select(layout)).setSelected(selected);
        }
        LinearLayout editing = row();
        key(editing, "英文 · 点按或滑行", "选择英文滑行", 2, typing.english ? JADE : FOAM,
                () -> select(null)).setSelected(typing.english);
        utility(editing, "左移", "光标左移", 1, () -> typing.move(false)).symbol(Icon.LEFT, 17);
        utility(editing, "右移", "光标右移", 1, () -> typing.move(true)).symbol(Icon.RIGHT, 17);
        TextView note = new TextView(ime);
        if (typing.canLearn()) {
            boolean enabled = typing.learning();
            LinearLayout controls = row();
            key(controls, enabled ? "本机选词 · 已开启" : "开启本机选词",
                    enabled ? "停用并清除本机选词" : "开启本机选词", 2, enabled ? JADE : FOAM,
                    () -> typing.resetLearning(!enabled)).setSelected(enabled);
            if (enabled) utility(controls, "清除记录", "清除本机选词", 1, () -> {
                typing.resetLearning(true);
                Toast.makeText(ime, "已清除本机选词", Toast.LENGTH_SHORT).show();
            });
            note.setText("仅在本机保留最多 256 个词项标识和次数，关闭即清除");
        } else {
            note.setText("此输入框已暂停本机选词，不使用或记录个人偏好");
        }
        note.setGravity(Gravity.CENTER);
        note.setMaxLines(2);
        note.setPadding(dp(6), 0, dp(6), 0);
        note.setTextColor(tone(ime, MUTE));
        note.setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, TypedValue.COMPLEX_UNIT_SP);
        keys.addView(note, new LayoutParams(-1, 0, .85f));
    }

    void emoji() {
        if (canEmoji()) open(page == Page.EMOJI ? Page.LETTERS : Page.EMOJI);
    }

    private void open(Page next) {
        if (prepareSwitch()) showPage(next);
    }

    private void showPage(Page next) {
        page = next;
        expanded = false;
        drawKeys();
        drawChoices();
    }

    private void language() {
        if (!canSwitch() || !prepareSwitch()) return;
        typing.english = !typing.english;
        typing.shift = 0;
        showPage(Page.LETTERS);
    }

    private void shift() {
        long now = SystemClock.elapsedRealtime();
        if (typing.shift == 0) typing.shift = 1;
        else typing.shift = typing.shift == 1 && now - lastShift <= 450 ? 2 : 0;
        lastShift = now;
        drawKeys();
        if (typing.gesture()) drawChoices();
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(ime);
        row.setGravity(Gravity.CENTER_VERTICAL);
        keys.addView(row, new LayoutParams(-1, 0, 1));
        return row;
    }

    // Each tap owns its release. The framework's delayed visual unpress from
    // one tap must not suppress the next tap on the same key. All keystrokes
    // dispatch in release order, including space and punctuation.
    private static final class StrokeKey extends ImeKey {
        private boolean armed, held;
        private final Runnable hold = () -> {
            if (armed && isAttachedToWindow()) held = performLongClick();
        };

        StrokeKey(Context context) { super(context); }

        private void cancelTap() {
            removeCallbacks(hold);
            armed = false;
            setPressed(false);
        }

        @Override protected void onDetachedFromWindow() {
            cancelTap();
            super.onDetachedFromWindow();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!isEnabled()) { cancelTap(); return false; }
            boolean inside = event.getX() >= 0 && event.getX() < getWidth()
                    && event.getY() >= 0 && event.getY() < getHeight();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancelTap();
                    armed = true;
                    held = false;
                    setPressed(true);
                    if (isLongClickable()) postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout());
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!inside) cancelTap();
                    break;
                case MotionEvent.ACTION_UP:
                    boolean click = armed && inside && !held;
                    cancelTap();
                    if (click) performClick();
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                    cancelTap();
                    break;
            }
            return true;
        }

        @Override public boolean performClick() { return super.performClick(); }
    }

    private ImeKey key(LinearLayout row, String text, String description, float weight, int color, Runnable tap) {
        ImeKey b = new StrokeKey(ime);
        b.setText(text);
        b.setContentDescription(description);
        b.face(row == strip ? Face.TOOL : color == JADE ? Face.ACTION
                : color == -1 ? Face.LETTER : Face.FUNCTION, row == strip, compact);
        int size = color == -1 ? 21 : 15;
        b.setAutoSizeTextTypeUniformWithConfiguration(10, size, 1, TypedValue.COMPLEX_UNIT_DIP);
        int generation = keyGeneration;
        b.setOnClickListener(v -> {
            if (generation == keyGeneration && b.isAttachedToWindow() && typing.active()) {
                ime.feedback(v);
                tap.run();
            }
        });
        LayoutParams params = row.getOrientation() == VERTICAL
                ? new LayoutParams(-1, 0, weight) : new LayoutParams(0, -1, weight);
        row.addView(b, params);
        return b;
    }

    private ImeKey utility(LinearLayout row, String text, String description, float weight, Runnable tap) {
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
            Button letter = key(row, value, value, 1, -1, () -> typing.letter(value));
            if (typing.english && !typing.direct) glideKeys.add(letter);
        }
    }

    private void clearGlide() {
        if (glide == null) return;
        glide = null;
        trail.rewind();
        invalidate();
    }

    private void startGlide(float x, float y) {
        clearGlide();
        if (glideKeys.isEmpty() || !typing.active()) return;
        TypingGlide next = new TypingGlide();
        Rect bounds = new Rect();
        for (Button key : glideKeys) {
            key.getDrawingRect(bounds);
            offsetDescendantRectToMyCoords(key, bounds);
            next.key(Character.toLowerCase(key.getText().charAt(0)),
                    bounds.left, bounds.top, bounds.right, bounds.bottom);
        }
        if (next.start(x, y, ViewConfiguration.get(ime).getScaledTouchSlop())) {
            glide = next;
            trailPoints = 0;
            trail.moveTo(x, y);
        }
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (glide != null && glide.claimed()) canvas.drawPath(trail, trailPen);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            startGlide(event.getX(), event.getY());
        } else if (glide != null) {
            if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1 || !typing.active()) {
                boolean cancel = action == MotionEvent.ACTION_CANCEL || glide.claimed();
                clearGlide();
                if (cancel && typing.gesture()) typing.abort();
            } else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
                boolean claimed = glide.claimed();
                for (int i = 0; i < event.getHistorySize(); i++) {
                    float x = event.getHistoricalX(i), y = event.getHistoricalY(i);
                    glide.move(x, y);
                    if (trailPoints++ < 1024) trail.lineTo(x, y);
                }
                glide.move(event.getX(), event.getY());
                if (trailPoints++ < 1024) trail.lineTo(event.getX(), event.getY());
                if (glide.claimed()) {
                    if (!claimed) {
                        // Cancel only the original letter tap, including fast DOWN/UP sweeps.
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                    }
                    if (action == MotionEvent.ACTION_UP) {
                        String input = glide.input();
                        clearGlide();
                        if (input.isEmpty()) {
                            typing.abort();
                            Toast.makeText(ime, "滑行过长，请重试", Toast.LENGTH_SHORT).show();
                        } else typing.glide(input);
                    } else invalidate();
                    return true;
                }
                if (action == MotionEvent.ACTION_UP) clearGlide();
            }
        }
        return super.dispatchTouchEvent(event);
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
        ImeKey b = utility(row, "", "退格", weight, typing::backspace);
        b.symbol(Icon.BACKSPACE, 23);
        b.setOnLongClickListener(v -> {
            if (!typing.active()) return false;
            if (typing.gesture()) {
                typing.abort();
                return true;
            }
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

    private void updateEnter() {
        String label = typing.enterLabel();
        boolean arrow = label.equals("回车") || label.equals("换行");
        enter.setText(arrow ? "" : label);
        enter.setContentDescription(label);
        enter.symbol(arrow ? Icon.RETURN : null, 23);
    }

    private void action(LinearLayout row, float weight) {
        String name = typing.enterLabel();
        enter = key(row, name, name, weight, JADE, typing::enter);
        updateEnter();
        enter.setOnTouchListener((v, event) -> {
            // Do not turn a finger already on "original" into a send action.
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) v.setTag(typing.enterLabel());
            if (event.getActionMasked() == MotionEvent.ACTION_UP && !typing.enterLabel().equals(v.getTag())) {
                v.setPressed(false);
                return true;
            }
            return false;
        });
    }

    boolean readyForHold() {
        return page == Page.LETTERS && typing.active() && !typing.direct
                && typing.buffer().isEmpty() && !typing.gesture();
    }

    private void space(LinearLayout row, String label, float weight) {
        Button bar = key(row, label, "空格", weight, -1, () -> typing.literal(" "));
        bar.setTooltipText("左右滑动移动光标");
        bar.setTextColor(tone(ime, MUTE));
        bar.setAutoSizeTextTypeUniformWithConfiguration(11, 14, 1, TypedValue.COMPLEX_UNIT_DIP);
        bar.setOnTouchListener(new OnTouchListener() {
            final int step = dp(18);
            float x;
            boolean sliding, dropped;
            @Override public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (page == Page.LETTERS && typing.buffer().isEmpty() && !typing.gesture())
                            ime.armSpaceHold();
                        x = event.getX();
                        dropped = sliding = false;
                        view.setPressed(true);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (dropped || !typing.active()) return true;
                        if (Math.abs(event.getX() - x) < step) break;
                        sliding = true;
                        if (typing.hasCode() || typing.gesture()) {
                            explainPreedit();
                            dropped = true;
                            break;
                        }
                        while (Math.abs(event.getX() - x) >= step) {
                            boolean right = event.getX() > x;
                            typing.move(right);
                            x += right ? step : -step;
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                        view.setPressed(false);
                        if (!sliding && !dropped && view.isAttachedToWindow()
                                && event.getY() >= 0 && event.getY() < view.getHeight())
                            view.performClick();
                        break;
                    case MotionEvent.ACTION_POINTER_DOWN:
                    case MotionEvent.ACTION_CANCEL:
                        dropped = true;
                        view.setPressed(false);
                        break;
                }
                return true;
            }
        });
    }

    private void bottom(boolean symbols) {
        LinearLayout row = row();
        if (symbols) utility(row, "ABC", "返回字母键盘", 1.25f, () -> open(Page.LETTERS));
        else utility(row, "123", "数字与符号", 1.25f, () -> open(Page.NUMBERS));
        if (canSwitch()) utility(row, typing.english ? "中" : "英", typing.english ? "切换中文" : "切换英文", 1, this::language);
        literal(row, typing.address ? (typing.email ? "@" : "/") : typing.english ? "," : "，");
        space(row, typing.english ? "space" : typing.layout.label + "  ·  空格", 3.2f);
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
            ImeKey shift = key(third, "",
                    typing.shift == 2 ? "取消大写锁定" : "Shift，双击锁定大写",
                    1.5f, typing.shift == 0 ? FOAM : JADE, this::shift);
            shift.symbol(typing.shift == 2 ? Icon.CAPS : Icon.SHIFT, 22);
            shift.setOnLongClickListener(v -> {
                if (!typing.active()) return false;
                typing.shift = 2;
                drawKeys();
                if (typing.gesture()) drawChoices();
                return true;
            });
        } else if (typing.layout == Layout.WUBI) {
            utility(third, "清除", "清空预编辑", 1.5f, this::abort);
        } else utility(third, "分词", "拼音分隔符", 1.5f, this::separator);
        letters(third, "zxcvbnm");
        erase(third, 1.5f);
        bottom(false);
    }

    private void separator() {
        if (typing.buffer().isEmpty()) typing.literal("'");
        else if (!typing.buffer().endsWith("'")) typing.letter("'");
    }

    private void handwriting() {
        LinearLayout area = row();
        ((LayoutParams) area.getLayoutParams()).weight = 3;
        LinearLayout left = column(area);
        utility(left, "", "撤销上一笔", 1, typing::undoStroke).symbol(Icon.UNDO, 24);
        utility(left, "清空", "清空手写", 1, this::abort);
        pad = new TypingPad(ime, typing);
        LayoutParams frame = new LayoutParams(0, -1, 3);
        int gap = dp(compact ? 2 : 3);
        frame.setMargins(gap, gap, gap, gap);
        area.addView(pad, frame);
        LinearLayout right = column(area);
        erase(right, 1);
        utility(right, "布局", "选择输入布局", 1, () -> open(Page.LAYOUTS));
        bottom(false);
    }

    private LinearLayout column(LinearLayout area) {
        LinearLayout column = new LinearLayout(ime);
        column.setOrientation(VERTICAL);
        area.addView(column, new LayoutParams(0, -1, 1));
        return column;
    }

    private void t9() {
        String[] groups = {"分词", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ"};
        for (int r = 0; r < 3; ++r) {
            LinearLayout row = row();
            for (int i = 0; i < 3; ++i) {
                int n = 3 * r + i;
                if (n == 0) utility(row, "分词", "拼音分隔符", 1, this::separator);
                else {
                    String digit = Integer.toString(n + 1);
                    ImeKey key = key(row, groups[n], groups[n], 1, -1, () -> typing.letter(digit));
                    SpannableString label = new SpannableString(digit + "  " + groups[n]);
                    label.setSpan(new ForegroundColorSpan(tone(ime, MUTE)), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    label.setSpan(new RelativeSizeSpan(.72f), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    key.setText(label);
                    key.setAutoSizeTextTypeUniformWithConfiguration(11, 18, 1, TypedValue.COMPLEX_UNIT_DIP);
                }
            }
            if (r == 0) erase(row, .8f);
            else if (r == 1) utility(row, "清除", "清空预编辑", .8f, this::abort);
            else utility(row, "符号", "中英文符号", .8f, () -> open(Page.SYMBOLS));
        }
        bottom(false);
    }

    private void numberPad() {
        boolean date = (editor.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_DATETIME;
        String[] extra = typing.phone ? new String[]{"+", "*", "#"} : new String[]{":", "-", "/"};
        for (int r = 0; r < 3; ++r) {
            LinearLayout row = row();
            literals(row, "123456789".substring(3 * r, 3 * r + 3));
            if (date || typing.phone) literal(row, extra[r]);
        }
        LinearLayout row = row();
        erase(row, 1);
        boolean number = !date && !typing.phone && !typing.password;
        if (number && (editor.inputType & InputType.TYPE_NUMBER_FLAG_SIGNED) != 0) literal(row, "-");
        literal(row, "0");
        if (number && (editor.inputType & InputType.TYPE_NUMBER_FLAG_DECIMAL) != 0) literal(row, ".");
        action(row, date || typing.phone ? 2 : 1);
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
        space(row, "空格", 1);
        erase(row, 1);
        action(row, 1);
    }

    @Override public void drawKeys() {
        stopRepeat();
        clearGlide();
        glideKeys.clear();
        keys.removeAllViews();
        enter = null;
        pad = null;
        if (editor == null) return;
        if (expanded) expandedChoices();
        else if (typing.numeric) numberPad();
        else if (page == Page.LAYOUTS) layouts();
        else if (page == Page.LETTERS) {
            if (!typing.english && typing.layout == Layout.HAND) handwriting();
            else if (!typing.english && nine()) t9();
            else alphabet();
        } else if (page == Page.EMOJI) emojiBoard();
        else symbols();
    }

    private TextView suggestion(Candidate word, int request, TextView recycled) {
        TextView chip = recycled == null ? new TextView(ime) : recycled;
        String text = typing.display(word);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setMaxWidth(dp(260));
        chip.setTextSize(compact ? 16 : 18);
        chip.setIncludeFontPadding(false);
        chip.setGravity(Gravity.CENTER);
        chip.setMinWidth(dp(44));
        chip.setPadding(dp(10), 0, dp(10), 0);
        chip.setText(text);
        boolean first = !typing.choices().isEmpty() && typing.choices().get(0) == word;
        chip.setTypeface(Typeface.DEFAULT, first ? Typeface.BOLD : Typeface.NORMAL);
        chip.setTextColor(tone(ime, first ? JADE : INK));
        chip.setContentDescription("候选 " + text);
        chip.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        chip.setSaveEnabled(false);
        chip.setBackground(new RippleDrawable(ColorStateList.valueOf(ImeKey.ripple(ime)), null, null));
        chip.setOnClickListener(v -> {
            ime.feedback(v);
            typing.choose(request, word);
        });
        return chip;
    }

    private void expandedChoices() {
        GridView grid = new GridView(ime);
        grid.setContentDescription("展开候选列表");
        grid.setNumColumns(3);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        List<Candidate> words = typing.choices();
        int request = typing.revision();
        grid.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return words.size(); }
            @Override public Object getItem(int i) { return words.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View convert, ViewGroup parent) {
                TextView chip = suggestion(words.get(i), request, (TextView) convert);
                // GridView measures the first cell before attaching it and sets
                // bookkeeping flags on its LayoutParams. Preserve those on reuse.
                if (convert == null)
                    chip.setLayoutParams(new AbsListView.LayoutParams(-1, dp(compact ? 36 : 50)));
                return chip;
            }
        });
        keys.addView(grid, new LayoutParams(-1, -1));
    }

    private void fillStrip(HorizontalScrollView bar, LinearLayout list, List<Candidate> words) {
        int request = typing.revision();
        Runnable extend = () -> {
            if (request != typing.revision()) return;
            int end = Math.min(words.size(), list.getChildCount() + 16);
            while (list.getChildCount() < end) {
                TextView chip = suggestion(words.get(list.getChildCount()), request, null);
                list.addView(chip, new LayoutParams(-2, -1));
            }
        };
        extend.run();
        bar.setOnScrollChangeListener((v, x, y, previousX, previousY) -> {
            if (x + v.getWidth() + dp(150) >= list.getWidth()) extend.run();
        });
    }

    private ImeKey stripKey(String text, String description, int width, Runnable action) {
        ImeKey key = utility(strip, text, description, 0, action);
        key.setLayoutParams(new LayoutParams(dp(width), -1));
        return key;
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
        if (enter != null) updateEnter();
        if (!typing.gesture() && raw.isEmpty() && words.isEmpty()) {
            ime.tools(page == Page.LAYOUTS ? Bar.LAYOUTS : Bar.IDLE);
            return;
        }
        ime.tools(typing.gesture() ? Bar.GESTURE : !raw.isEmpty() ? Bar.PREEDIT : Bar.SUGGESTIONS);
        if (typing.gesture()) {
            stripKey("", "取消轨迹输入", 44, this::abort).symbol(Icon.CLOSE, 22);
        } else if (!raw.isEmpty()) {
            int request = typing.revision();
            boolean t9 = nine() && !typing.english;
            int width = compact ? 114 : t9 ? 80 : raw.length() <= 3 ? 54 : 76;
            ImeKey source = stripKey(raw, "保留原文 " + raw, width, () -> {
                if (typing.revision() == request) typing.keepRaw();
            });
            source.setTextColor(tone(ime, MUTE));
            source.setEllipsize(TextUtils.TruncateAt.START);
            if (t9 && !words.isEmpty()) {
                String reading = words.get(0).reading;
                if (reading != null && !reading.isEmpty()) {
                    source.setSingleLine(false);
                    source.setMaxLines(2);
                    source.setEllipsize(TextUtils.TruncateAt.END);
                    source.setText(raw + "\n" + reading);
                }
            }
            View divider = new View(ime);
            divider.setBackgroundColor(ImeKey.dark(ime) ? 0xff474956 : 0xffC9CDDA);
            strip.addView(divider, new LayoutParams(dp(1), dp(20)));
        } else {
            stripKey("", "收起联想", 40, this::abort).symbol(Icon.CLOSE, 19);
        }
        HorizontalScrollView bar = new HorizontalScrollView(ime);
        bar.setHorizontalScrollBarEnabled(false);
        bar.setHorizontalFadingEdgeEnabled(true);
        bar.setFadingEdgeLength(dp(12));
        strip.addView(bar, new LayoutParams(0, -1, 1));
        LinearLayout list = new LinearLayout(ime);
        bar.addView(list, new FrameLayout.LayoutParams(-2, -1));
        fillStrip(bar, list, words);
        if (words.isEmpty()) {
            TextView note = new TextView(ime);
            note.setText(typing.waiting() ? "查询中…" : !typing.gesture() ? "点原文保留输入" :
                    typing.english ? "请重新滑行" : "请继续书写或重试");
            note.setTextColor(tone(ime, MUTE));
            note.setGravity(Gravity.CENTER);
            note.setPadding(dp(8), 0, 0, 0);
            list.addView(note, new LayoutParams(-2, -1));
        }
        if (!words.isEmpty()) {
            TextView heading = new TextView(ime);
            heading.setText("全部候选  ·  " + words.size());
            heading.setTextSize(14);
            heading.setTextColor(tone(ime, MUTE));
            heading.setSingleLine(true);
            heading.setGravity(Gravity.CENTER);
            heading.setVisibility(GONE);
            strip.addView(heading, new LayoutParams(0, -1, 1));
            ImeKey expand = stripKey("", "展开候选", 44, () -> {
                expanded = !expanded;
                drawKeys();
                bar.setVisibility(expanded ? GONE : VISIBLE);
                heading.setVisibility(expanded ? VISIBLE : GONE);
                ImeKey toggle = (ImeKey) strip.getChildAt(strip.getChildCount() - 1);
                toggle.symbol(expanded ? Icon.UP : Icon.DOWN, 22);
                toggle.setContentDescription(expanded ? "收起候选" : "展开候选");
            });
            expand.symbol(Icon.DOWN, 22);
        }
    }
}
