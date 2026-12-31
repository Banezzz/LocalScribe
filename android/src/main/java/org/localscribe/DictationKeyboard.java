package org.localscribe;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.Locale;

public final class DictationKeyboard extends InputMethodService implements Session.Display {
    private Session session;
    private Design root, options;
    private KeyboardLexicon lexicon;
    private TypingPanel typing;
    private ScrollView voicePane;
    private Button record, secondary, layout, emoji, previous;
    private final Button[] presetButtons = new Button[Session.PRESETS.length + 1];
    private SpeechSwitch modes;
    private TextView status, route, latency, preview, seconds;
    private LinearLayout info;
    private HorizontalScrollView shortcuts;
    private ImeLevel meter;
    private Comparison comparison;
    private boolean compact, expanded, privateInput;
    private EditorInfo target, shown;
    private InputConnection connection;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private long deadline;
    private final Runnable expire = () -> {
        discard();
        state("等待超时，本次未插入。请重新听写", 0);
    };

    private final Runnable countdown = new Runnable() {
        @Override public void run() {
            if (!comparison.pending() || target == null) return;
            long time = deadline - SystemClock.elapsedRealtime();
            if (time <= 0) { expire.run(); return; }
            seconds.setText(((time + 999) / 1000) + " 秒");
            timer.postDelayed(this, Math.min(1000L, time));
        }
    };

    private void arm(int duration) {
        timer.removeCallbacks(expire);
        deadline = SystemClock.elapsedRealtime() + duration * 1000L;
        timer.postDelayed(expire, duration * 1000L);
    }

    private void clearTarget() {
        timer.removeCallbacks(expire);
        timer.removeCallbacks(countdown);
        deadline = 0;
        target = null;
        connection = null;
        if (comparison != null) comparison.clear();
        if (seconds != null) seconds.setText("");
    }

    private LinearLayout row(Design owner, int gap) {
        LinearLayout row = owner.add(new LinearLayout(this), gap);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private TextView label(LinearLayout row, int size, float weight) {
        TextView view = new TextView(this);
        view.setTextSize(size);
        view.setIncludeFontPadding(false);
        view.setSaveEnabled(false);
        view.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        view.setTextColor(Design.tone(this, Design.MUTE));
        row.addView(view, new LinearLayout.LayoutParams(weight > 0 ? 0 : -2, -2, weight));
        return view;
    }

    private Button key(LinearLayout row, String name, float weight, Runnable action) {
        Button b = root.button(row, name, false, action);
        b.setSingleLine();
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(root.px(3), 0, root.px(3), 0);
        b.setAutoSizeTextTypeUniformWithConfiguration(11, 15, 1, TypedValue.COMPLEX_UNIT_SP);
        b.setContentDescription(name);
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) b.getLayoutParams();
        p.height = root.px(compact ? 40 : 48);
        p.weight = weight;
        p.leftMargin = row.getChildCount() == 1 ? 0 : root.px(5);
        return b;
    }

    @Override public View onCreateInputView() {
        discard();
        if (typing != null) typing.detach();
        if (lexicon == null) lexicon = new KeyboardLexicon(this);
        getWindow().getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        compact = getResources().getConfiguration().screenHeightDp < 480;
        session = new Session(this, this, true);
        root = new Design(this, compact ? 3 : 5, Design.PAPER);
        root.setSaveFromParentEnabled(false);
        // A bottom-anchored IME can draw behind the navigation bar on API 35.
        // Consume only the space this window still needs, once per insets update.
        int padding = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int left, right, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.navigationBars() |
                        android.view.WindowInsets.Type.displayCutout());
                left = bars.left;
                right = bars.right;
                bottom = bars.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(padding + left, padding, padding + right, padding + bottom);
            return insets;
        });
        // The same toolbar stays in place while speech replaces the typing surface.
        LinearLayout tools = row(root, 0);
        previous = key(tools, "原键盘", 1.24f, this::back);
        previous.setContentDescription("切回上个输入法，长按选择键盘");
        previous.setOnLongClickListener(v -> { picker(); return true; });
        layout = key(tools, "九键", 1, () -> {
            typing.switchLayout();
            layoutLabel();
        });
        emoji = key(tools, "☺", .81f, () -> typing.emoji());
        emoji.setContentDescription("表情键盘");
        secondary = key(tools, "模式", 1, () -> {
            if (locked()) { discard(); return; }
            if (!typing.prepareSwitch()) return;
            expanded = !expanded;
            idle();
        });
        record = key(tools, "开始听写", 1.96f, this::toggle);
        FrameLayout surface = root.add(new FrameLayout(this), compact ? 2 : 4);
        int height = getResources().getConfiguration().screenHeightDp;
        surface.getLayoutParams().height = root.px(compact
                ? Math.max(154, Math.min(196, height - 157)) : height < 610 ? 224 : 248);
        typing = new TypingPanel(this, lexicon, compact);
        surface.addView(typing, new FrameLayout.LayoutParams(-1, -1));
        voicePane = new ScrollView(this);
        voicePane.setFillViewport(true);
        voicePane.setVisibility(View.GONE);
        Design speech = new Design(this, compact ? 1 : 7, Design.PAPER);
        voicePane.addView(speech);
        surface.addView(voicePane, new FrameLayout.LayoutParams(-1, -1));
        info = row(speech, 0);
        route = label(info, 13, 1);
        route.setMaxLines(2);
        route.setEllipsize(TextUtils.TruncateAt.END);
        route.setTypeface(Typeface.DEFAULT_BOLD);
        latency = label(info, 12, 0);
        options = speech.add(new Design(this, 0, Design.PAPER), 0);
        options.setVisibility(View.GONE);
        modes = new SpeechSwitch(options, session, this::mode);
        shortcuts = options.add(new HorizontalScrollView(this), 4);
        LinearLayout items = new LinearLayout(this);
        shortcuts.addView(items);
        for (int i = 0; i < presetButtons.length; i++) {
            int number = i;
            String name = i == 0 ? "仅转录" : Session.PRESETS[i - 1];
            presetButtons[i] = root.chip(items, name, () -> {
                if (privateInput || locked()) return;
                expanded = false;
                session.choosePreset(number);
            });
            presetButtons[i].setContentDescription("文字预设：" + name);
        }
        LinearLayout feedback = row(speech, compact ? 1 : 5);
        status = label(feedback, compact ? 13 : 14, 1);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        seconds = label(feedback, 14, 0);
        seconds.setTextColor(Design.tone(this, Design.ALERT));
        seconds.setTypeface(Typeface.DEFAULT_BOLD);
        meter = new ImeLevel(this);
        feedback.addView(meter, new LinearLayout.LayoutParams(root.px(72), root.px(20)));
        preview = speech.preview();
        preview.setSingleLine(false);
        preview.setMaxLines(compact ? 2 : 4);
        preview.setEllipsize(TextUtils.TruncateAt.END);
        comparison = new Comparison(speech, true, this::result);
        bind(getCurrentInputEditorInfo());
        return root;
    }

    private void mode(Recognition next) {
        if (locked()) return;
        String issue = session.switchTo(next);
        expanded = issue != null;
        state(issue == null ? "已切换至" + next.label : issue, 0);
    }

    static boolean allowed(EditorInfo e) {
        if (e == null || (e.inputType & InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false;
        int variation = e.inputType & InputType.TYPE_MASK_VARIATION;
        return variation != InputType.TYPE_TEXT_VARIATION_PASSWORD
                && variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                && variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
    }

    static boolean privateField(EditorInfo e) {
        return e != null && (e.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;
    }

    static boolean multiline(EditorInfo e) {
        if (!allowed(e) || (e.inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0) return false;
        int action = e.imeOptions & EditorInfo.IME_MASK_ACTION;
        return action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED
                || (e.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
    }

    private boolean currentField() {
        return isInputViewShown() && allowed(shown) && getCurrentInputEditorInfo() == shown
                && privateInput == privateField(shown);
    }

    private boolean unchanged() {
        return SystemClock.elapsedRealtime() < deadline && currentField() && shown == target
                && connection != null && getCurrentInputConnection() == connection;
    }

    private boolean locked() { return session.busy() || comparison.pending(); }

    boolean acceptsTyping(EditorInfo editor, InputConnection input) {
        return !locked() && !expanded && target == null && isInputViewShown()
                && shown == editor && getCurrentInputEditorInfo() == editor
                && getCurrentInputConnection() == input;
    }

    private void layoutLabel() {
        String name = typing.nine() ? "全拼" : "九键";
        layout.setText(name);
        layout.setContentDescription("切换" + name);
    }

    private void back() {
        if (!typing.prepareSwitch()) return;
        discard();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && switchToPreviousInputMethod()) return;
        picker();
    }

    private void picker() {
        if (!typing.prepareSwitch()) return;
        discard();
        getSystemService(InputMethodManager.class).showInputMethodPicker();
    }

    private String setupIssue() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return "请打开主应用，允许麦克风访问";
        return session.recognition().missing(session);
    }

    private void openStudio() {
        discard();
        try {
            startActivity(new Intent(this, Studio.class).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } catch (ActivityNotFoundException | SecurityException e) {
            state("请从桌面打开 LocalScribe 完成设置", 0);
        }
    }

    private void toggle() {
        if (comparison.pending() || (session.busy() && !session.recording())) return;
        if (!session.busy()) {
            if (!currentField()) { discard(); return; }
            if (!typing.prepareSwitch()) return;
            if (setupIssue() != null) { openStudio(); return; }
            clearTarget();
            expanded = false;
            timing(-1);
            arm(180);
            target = shown;
            connection = getCurrentInputConnection();
        }
        if (unchanged()) {
            if (session.recording()) arm(60);
            session.toggle();
            if (!session.busy()) clearTarget();
        } else {
            discard();
            state("输入位置已变，本次已丢弃", 0);
        }
    }

    @Override public void partial(String text) {
        if (text.isEmpty() || unchanged()) Design.updatePreview(preview, text);
    }

    @Override public void meter(String time, int level) {
        if (!unchanged()) { discard(); return; }
        status.setText(time);
        meter.sample(level);
    }

    public void timing(long millis) {
        latency.setText(millis < 0 ? "" : String.format(Locale.ROOT, "  %.2f 秒", millis / 1000.0));
    }

    private void idle() {
        String issue = allowed(shown) ? setupIssue() : null;
        state(issue == null ? "点一次录音，再点停止" : issue, 0);
    }

    @Override public void state(String label, int level) {
        boolean enabled = allowed(shown);
        boolean busy = session.busy();
        boolean live = session.recording();
        boolean review = comparison.pending();
        if (busy || review || !enabled) expanded = false;
        String setup = enabled && !busy && !review ? setupIssue() : null;
        String description = enabled ? session.processing() : "LocalScribe · 仅手动输入";
        if (enabled && privateInput && session.voiceEnabled()) description = "只听我 · 私人输入 · 仅本机原文";
        route.setText(description);
        route.setTextColor(Design.tone(this, enabled && !privateInput && session.engine() == 2
                ? Design.ALERT : Design.JADE));
        info.setVisibility(compact && (review || expanded) ? View.GONE : View.VISIBLE);
        status.setText(enabled ? label : "此输入框仅支持手动输入");
        status.setTextColor(Design.tone(this, live ? Design.RED : (review || setup != null) ? Design.ALERT : Design.INK));
        status.setAccessibilityLiveRegion(live || review ? View.ACCESSIBILITY_LIVE_REGION_NONE : View.ACCESSIBILITY_LIVE_REGION_POLITE);
        meter.setVisibility(live ? View.VISIBLE : View.GONE);
        if (!live) meter.reset();
        modes.update(review);
        options.setVisibility(expanded ? View.VISIBLE : View.GONE);
        shortcuts.setVisibility(privateInput ? View.GONE : View.VISIBLE);
        if (expanded && !privateInput) {
            int preset = session.prefs.getInt("shortcut", -1);
            if (session.engine() == 0) preset = 0;
            else if (preset < 0) preset = session.prefs.getInt("preset", 1);
            for (int i = 0; i < presetButtons.length; i++) {
                Design.paint(presetButtons[i], i == preset, false);
                presetButtons[i].setSelected(i == preset);
            }
        }
        boolean speaking = busy || review || expanded;
        typing.setVisibility(speaking ? View.GONE : View.VISIBLE);
        voicePane.setVisibility(speaking ? View.VISIBLE : View.GONE);
        if (speaking) voicePane.scrollTo(0, 0);
        layoutLabel();
        layout.setEnabled(!speaking && typing.canSwitch());
        emoji.setEnabled(!speaking && typing.canEmoji());
        layout.setAlpha(layout.isEnabled() ? 1f : .45f);
        emoji.setAlpha(emoji.isEnabled() ? 1f : .45f);
        String action = !enabled ? "仅手输" : review ? "待核对" : live ? "停止并输入"
                : busy ? "处理中…" : setup != null ? "打开主应用" : "开始听写";
        record.setText(action);
        record.setContentDescription(action);
        record.setEnabled(enabled && !review && (!busy || live));
        record.setKeepScreenOn(live);
        Design.paint(record, true, live);
        record.setAlpha(record.isEnabled() ? 1f : .54f);
        String control = review ? "放弃" : busy ? "取消" : expanded ? "收起" : "模式";
        secondary.setText(control);
        secondary.setContentDescription(!locked() && !expanded && !privateInput ? "模式与预设" : control);
        secondary.setEnabled(enabled || locked());
        secondary.setAlpha(secondary.isEnabled() ? 1f : .45f);
        if (!speaking) {
            String hint = label.equals("点一次录音，再点停止") ? description : label + latency.getText();
            typing.hint(hint);
        }
        if (!busy && !review && target != null) {
            // Session.finish emits state before its synchronous result callback.
            // Only expire an unattended error here, never a new recording.
            long expected = deadline;
            timer.post(() -> {
                if (expected == deadline && !locked() && target != null) clearTarget();
            });
        }
    }

    @Override public boolean acceptsResult() { return unchanged(); }

    @Override public void compare(String source, String candidate, String reason, boolean speech) {
        if (!unchanged()) { discard(); return; }
        arm(30);
        comparison.show(source, candidate, speech);
        state(reason, 0);
        countdown.run();
    }

    @Override public void result(String text) {
        InputConnection original = unchanged() ? connection : null;
        clearTarget();
        boolean ok = original != null && !text.trim().isEmpty() && original.commitText(text, 1);
        state(ok ? "已输入" : "目标已改变或无法输入，已丢弃", 0);
    }

    private void discard() {
        if (typing != null) typing.abort();
        clearTarget();
        expanded = false;
        if (session != null) session.cancel();
    }

    private void bind(EditorInfo e) {
        discard();
        shown = e;
        typing.bind(e, getCurrentInputConnection());
        privateInput = privateField(e);
        session.setPrivateInput(privateInput);
        timing(-1);
        idle();
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }
    @Override public void onStartInput(EditorInfo e, boolean restarting) {
        super.onStartInput(e, restarting);
        if (session != null) bind(e);
    }
    @Override public void onStartInputView(EditorInfo e, boolean restarting) {
        super.onStartInputView(e, restarting);
        if (session != null) bind(e);
    }
    @Override public void onUpdateSelection(int a, int b, int c, int d, int s, int t) {
        super.onUpdateSelection(a, b, c, d, s, t);
        if (target == null && typing != null && !locked()) typing.selection(c, d, s, t);
        if (target != null && (a != c || b != d)) {
            discard();
            state("光标已移动，本次听写已取消", 0);
        }
    }
    private void endField() {
        discard();
        if (typing != null) typing.detach();
        shown = null;
    }

    @Override public void onFinishInputView(boolean finishing) {
        endField();
        super.onFinishInputView(finishing);
    }
    @Override public void onFinishInput() { endField(); super.onFinishInput(); }
    @Override public void onUnbindInput() { endField(); super.onUnbindInput(); }
    @Override public void onWindowHidden() { endField(); super.onWindowHidden(); }
    @Override public void onDestroy() {
        endField();
        if (lexicon != null) lexicon.close();
        typing = null;
        lexicon = null;
        session = null;
        super.onDestroy();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (session != null) Session.releaseWeights();
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        if (session != null) Session.releaseWeights();
    }
}
