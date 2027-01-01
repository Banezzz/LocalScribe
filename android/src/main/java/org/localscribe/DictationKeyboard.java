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
import org.localscribe.ImeKey.Face;
import org.localscribe.ImeKey.Icon;
import org.localscribe.TypingPanel.Bar;

public final class DictationKeyboard extends InputMethodService implements Session.Display {
    private Session session;
    private Design root, options;
    private SpaceHold press;
    private KeyboardLexicon lexicon;
    private TypingPanel typing;
    private ScrollView voicePane;
    private FrameLayout surface;
    private ImeKey record, secondary, menu, layout, emoji, previous;
    private LinearLayout strip;
    private TextView heading, presetTitle;
    private String notice = "";
    private boolean setupNeeded;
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
    private final Runnable resetNotice = () -> {
        notice = "";
        if (typing != null && shown != null && !locked() && !expanded) typing.drawChoices();
    };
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
        armUntil(SystemClock.elapsedRealtime() + duration * 1000L);
    }

    private void armUntil(long end) {
        timer.removeCallbacks(expire);
        timer.removeCallbacks(countdown);
        deadline = end;
        timer.postDelayed(expire, Math.max(0L, end - SystemClock.elapsedRealtime()));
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

    private ImeKey tool(LinearLayout row, String name, Icon icon, Runnable action) {
        ImeKey key = new ImeKey(this);
        key.face(Face.TOOL, true, compact);
        key.setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, TypedValue.COMPLEX_UNIT_SP);
        key.setContentDescription(name);
        key.setTooltipText(name);
        key.symbol(icon, 22);
        key.setOnClickListener(v -> {
            feedback(v);
            action.run();
        });
        row.addView(key, new LinearLayout.LayoutParams(0, -1, 1));
        return key;
    }

    private void position(View view, boolean visible, int width, float weight) {
        view.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (!visible) return;
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) view.getLayoutParams();
        if (params.width != root.px(width) || params.weight != weight) {
            params.width = root.px(width);
            params.weight = weight;
            view.setLayoutParams(params);
        }
    }

    @Override public View onCreateInputView() {
        discard();
        if (typing != null) typing.detach();
        if (lexicon == null) lexicon = new KeyboardLexicon(this);
        getWindow().getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        compact = getResources().getConfiguration().screenHeightDp < 480;
        session = new Session(this, this, true);
        press = new SpaceHold(this);
        root = new Design(this, compact ? 3 : 5, Design.PAPER);
        press.addView(root, new FrameLayout.LayoutParams(-1, -2));
        root.setSaveFromParentEnabled(false);
        root.setBackgroundColor(ImeKey.tray(this));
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
        // Swap tools and candidates in a single fixed-height row. Switching
        // between them must not move the letters under a fast typist's fingers.
        LinearLayout tools = row(root, 0);
        tools.getLayoutParams().height = root.px(compact ? 40 : 48);
        previous = tool(tools, "切回上个输入法，长按选择键盘", Icon.GLOBE, this::back);
        previous.setOnLongClickListener(v -> { picker(); return true; });
        menu = tool(tools, "键盘布局", Icon.GRID, () -> typing.showLayouts());
        layout = tool(tools, "切换九键", null, () -> typing.switchLayout());
        emoji = tool(tools, "表情键盘", Icon.SMILE, () -> typing.emoji());
        strip = new LinearLayout(this);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        tools.addView(strip, new LinearLayout.LayoutParams(0, -1, 1));
        secondary = tool(tools, "模式与预设", Icon.TUNE, () -> {
            if (locked()) { discard(); return; }
            if (!typing.prepareSwitch()) return;
            expanded = !expanded;
            idle();
        });
        heading = label(tools, 14, 1);
        heading.setGravity(Gravity.CENTER);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        heading.setOnClickListener(v -> resetNotice.run());
        record = tool(tools, "开始听写", Icon.MIC, this::toggle);
        surface = root.add(new FrameLayout(this), compact ? 0 : 2);
        typing = new TypingPanel(this, lexicon, compact, strip);
        surface.addView(typing, new FrameLayout.LayoutParams(-1, -1));
        voicePane = new ScrollView(this);
        voicePane.setFillViewport(true);
        voicePane.setVisibility(View.GONE);
        Design speech = new Design(this, compact ? 6 : 12, -1);
        voicePane.addView(speech);
        surface.addView(voicePane, new FrameLayout.LayoutParams(-1, -1));
        info = row(speech, 0);
        route = label(info, 13, 1);
        route.setMaxLines(2);
        route.setEllipsize(TextUtils.TruncateAt.END);
        route.setTypeface(Typeface.DEFAULT_BOLD);
        latency = label(info, 12, 0);
        options = speech.add(new Design(this, 0, -1), 0);
        options.setVisibility(View.GONE);
        modes = new SpeechSwitch(options, session, this::mode);
        presetTitle = options.title("文字处理", 12);
        shortcuts = options.add(new HorizontalScrollView(this), 4);
        shortcuts.setHorizontalScrollBarEnabled(false);
        shortcuts.setHorizontalFadingEdgeEnabled(true);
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
        meter = speech.add(new ImeLevel(this), compact ? 4 : 10);
        meter.getLayoutParams().height = root.px(compact ? 30 : 48);
        preview = speech.preview();
        preview.setTextColor(Design.tone(this, Design.INK));
        preview.setTextSize(compact ? 15 : 17);
        preview.setLineSpacing(root.px(2), 1f);
        preview.setSingleLine(false);
        preview.setMaxLines(compact ? 2 : 4);
        preview.setEllipsize(TextUtils.TruncateAt.END);
        comparison = new Comparison(speech, true, this::result);
        bind(getCurrentInputEditorInfo());
        return press;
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

    // While spelling, keep the full width for candidates. A continuation
    // after selection still offers layout changes and one-tap dictation.
    void tools(Bar bar) {
        if (locked() || expanded) return;
        boolean layouts = bar == Bar.LAYOUTS;
        boolean idle = bar == Bar.IDLE;
        boolean follow = bar == Bar.SUGGESTIONS;
        boolean direct = !typing.canSwitch();
        if (!idle && !notice.isEmpty()) {
            notice = "";
            timer.removeCallbacks(resetNotice);
        }
        boolean message = idle && !notice.isEmpty();
        boolean normal = idle && !message;
        boolean showLayout = !direct && (normal || follow);
        boolean small = getResources().getConfiguration().screenWidthDp < 340
                || getResources().getConfiguration().fontScale > 1.12f;
        position(previous, normal, direct ? 44 : 0, direct ? 0 : 1);
        position(menu, showLayout || layouts, layouts ? 72 : follow ? 44 : 0,
                follow || layouts ? 0 : small ? 1 : 1.25f);
        position(layout, showLayout, follow ? 44 : 0, follow ? 0 : 1);
        position(emoji, normal && typing.canEmoji(), direct ? 44 : 0, direct ? 0 : 1);
        position(strip, !idle && !layouts, 0, 1);
        position(secondary, normal && allowed(shown) || bar == Bar.GESTURE,
                direct || !idle ? 44 : 0, direct || !idle ? 0 : 1);
        position(heading, layouts || message || normal && direct, 0, 1);
        position(record, idle || follow || layouts, follow ? 48 : layouts ? 72 : small ? 84 : 94, 0);
        if (menu.getVisibility() == View.VISIBLE) {
            String title = layouts ? "返回键盘" : "键盘布局";
            menu.setText(layouts ? "返回" : follow || small ? "" : "布局");
            menu.symbol(layouts ? Icon.BACK : Icon.GRID, layouts || follow || small ? 21 : 17);
            menu.setContentDescription(title);
            menu.setTooltipText(title);
        }
        if (showLayout) {
            String name = typing.nine() ? "全拼" : "九键";
            layout.setText(name);
            layout.setContentDescription("切换" + name);
            layout.setTooltipText("切换" + name);
        }
        if (heading.getVisibility() == View.VISIBLE) {
            heading.setText(layouts ? "键盘布局" : message ? notice : typing.directHint());
            heading.setClickable(message);
        }
        if (record.getVisibility() == View.VISIBLE) {
            boolean enable = allowed(shown);
            record.setText(follow ? "" : !enable ? "仅手输" : setupNeeded && !layouts ? "启用" : "听写");
            record.symbol(enable ? Icon.MIC : Icon.LOCK, follow ? 20 : 18);
        }
    }

    private void speechTools(boolean live, boolean review, boolean busy, String control, String action) {
        position(previous, false, 0, 0);
        position(menu, false, 0, 0);
        position(layout, false, 0, 0);
        position(emoji, false, 0, 0);
        position(strip, false, 0, 0);
        position(secondary, true, 72, 0);
        position(heading, true, 0, 1);
        position(record, !review, live ? 120 : 96, 0);
        secondary.setText(control);
        secondary.symbol(expanded ? Icon.BACK : Icon.CLOSE, 18);
        heading.setClickable(false);
        heading.setText(review ? "核对后输入" : expanded ? "模式与预设" :
                live ? (press.recording() ? "上滑取消" : "听写中") : "听写");
        boolean large = getResources().getConfiguration().fontScale > 1.12f;
        record.setText(live && press.recording() ? (large ? "松手" : "松手输入")
                : live && large ? "停止" : setupNeeded ? "启用" : action);
        record.symbol(live ? Icon.STOP : busy ? null : Icon.MIC, 18);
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

    void feedback(View key) {
        if (session.prefs.getBoolean("tapFeedback", false))
            key.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
    }

    private void resizeSurface() {
        int height = getResources().getConfiguration().screenHeightDp;
        int level = Math.max(-1, Math.min(1, session.prefs.getInt("keyHeight", 0)));
        // Keep voice, candidate and typing surfaces aligned. Large keys on a
        // landscape phone must still leave room for the host's focused editor.
        int base = compact ? Math.max(128, Math.min(165, height - 154)) : height < 610 ? 182 : 206;
        int dp = compact ? Math.max(128, Math.min(height - 140, base + level * 12))
                : Math.max(172, base + level * 20);
        LinearLayout.LayoutParams bounds = (LinearLayout.LayoutParams) surface.getLayoutParams();
        int next = root.px(dp);
        if (bounds.height != next) {
            bounds.height = next;
            surface.setLayoutParams(bounds);
        }
    }

    void armSpaceHold() {
        if (session.prefs.getBoolean("holdToTalk", true)) press.arm();
    }

    boolean mayHold() {
        return session != null && !locked() && !expanded && currentField() && typing.readyForHold()
                && TypingPreferences.eligible(shown) && session.prefs.getBoolean("holdToTalk", true);
    }

    // A long press must never open another app or a permission prompt.
    boolean startSpaceHold() {
        if (!mayHold()) return false;
        String missing = setupIssue();
        if (missing != null) {
            state(missing, 0);
            return false;
        }
        toggle(true);
        if (!session.recording()) return false;
        if (session.prefs.getBoolean("tapFeedback", false))
            press.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        return true;
    }

    void finishSpaceHold(boolean cancel) {
        if (session == null || !session.recording()) return;
        if (cancel || !unchanged() || !TypingPreferences.eligible(shown)) discard();
        else toggle(true);
    }

    private void toggle() { toggle(false); }

    private void toggle(boolean fromSpace) {
        if (!fromSpace && press.recording()) return;
        if (comparison.pending() || (session.busy() && !session.recording())) return;
        if (!session.busy()) {
            if (!currentField()) { discard(); return; }
            if (!typing.prepareSwitch()) return;
            if (setupIssue() != null) {
                if (!fromSpace) openStudio();
                return;
            }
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
        state("", 0);
    }

    @Override public void state(String label, int level) {
        boolean enabled = allowed(shown);
        boolean busy = session.busy();
        boolean live = session.recording();
        if (!live && press.recording()) press.abandon();
        boolean review = comparison.pending();
        if (busy || review || !enabled) expanded = false;
        String setup = enabled && !busy && !review ? setupIssue() : null;
        setupNeeded = setup != null;
        String description = enabled ? session.processing() : "LocalScribe · 仅手动输入";
        if (enabled && privateInput && session.voiceEnabled()) description = "只听我 · 私人输入 · 仅本机原文";
        route.setText(description);
        route.setTextColor(Design.tone(this, enabled && !privateInput && session.engine() == 2
                ? Design.ALERT : Design.JADE));
        info.setVisibility(review || compact && expanded ? View.GONE : View.VISIBLE);
        String message = label.isEmpty() && setup != null ? setup : label;
        status.setText(enabled ? message : "此输入框仅支持手动输入");
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        status.setTextColor(Design.tone(this, live ? Design.RED : (review || setup != null) ? Design.ALERT : Design.INK));
        status.setAccessibilityLiveRegion(live || review ? View.ACCESSIBILITY_LIVE_REGION_NONE : View.ACCESSIBILITY_LIVE_REGION_POLITE);
        meter.setVisibility(live ? View.VISIBLE : View.GONE);
        if (!live) meter.reset();
        modes.update(review);
        options.setVisibility(expanded ? View.VISIBLE : View.GONE);
        shortcuts.setVisibility(privateInput ? View.GONE : View.VISIBLE);
        presetTitle.setVisibility(shortcuts.getVisibility());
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
        String action = !enabled ? "仅手输" : review ? "待核对" : live ? "停止并输入"
                : busy ? "处理中…" : setup != null ? "打开主应用" : "开始听写";
        record.setContentDescription(live && press.recording() ? "松手输入，上滑取消" : action);
        record.setTooltipText(setup != null ? setup : action);
        record.setEnabled(enabled && !review && (!busy || live));
        record.setKeepScreenOn(live);
        record.face(live ? Face.STOP : enabled ? Face.ACTION : Face.TOOL, true, compact);
        record.setAlpha(record.isEnabled() ? 1f : .65f);
        String control = review ? "放弃" : busy ? "取消" : expanded ? "收起" : "模式";
        secondary.setContentDescription(!locked() && !expanded && !privateInput ? "模式与预设" : control);
        secondary.setTooltipText(secondary.getContentDescription());
        secondary.setEnabled(enabled || locked());
        timer.removeCallbacks(resetNotice);
        notice = "";
        if (speaking) {
            speechTools(live, review, busy, control, action);
        } else {
            secondary.setText("");
            secondary.symbol(Icon.TUNE, 22);
            if (enabled && !label.isEmpty() && !label.equals("已取消")) {
                notice = label + latency.getText();
                timer.postDelayed(resetNotice, 4000);
            }
            typing.drawChoices();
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
        // Only an explicit host rejection is retryable. Never infer failure
        // from surrounding text or keep a second copy after a successful write.
        boolean retry = comparison.retrying();
        boolean eligible = !privateInput && TypingPreferences.eligible(shown);
        InputConnection original = unchanged() && (!retry || eligible) ? connection : null;
        boolean attempted = original != null && !text.trim().isEmpty();
        boolean ok = attempted && original.commitText(text, 1);
        if (attempted && !ok && eligible && !retry && text.length() <= 32768
                && original == connection && unchanged() && TypingPreferences.eligible(shown)) {
            // Reuse the existing ephemeral choice UI and every focus/selection
            // invalidation rule. Never extend an earlier review's expiry.
            armUntil(Math.min(deadline, SystemClock.elapsedRealtime() + 15000L));
            comparison.showRetry(text);
            state("仅在此输入框保留，可手动重试一次", 0);
            countdown.run();
            return;
        }
        clearTarget();
        state(ok ? "已输入" : "目标已改变或无法输入，已丢弃", 0);
    }

    private void discard() {
        if (press != null) press.abandon();
        if (typing != null) typing.abort();
        clearTarget();
        expanded = false;
        if (session != null) session.cancel();
    }

    private void bind(EditorInfo e) {
        discard();
        shown = e;
        resizeSurface();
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
        if (target == null && press != null && (a != c || b != d)) press.cancelPending();
        if (target == null && typing != null && !locked()) typing.selection(c, d, s, t);
        if (target != null && (a != c || b != d)) {
            discard();
            state("光标已移动，本次听写已取消", 0);
        }
    }
    private void endField() {
        discard();
        if (typing != null) typing.detach();
        timer.removeCallbacks(resetNotice);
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
