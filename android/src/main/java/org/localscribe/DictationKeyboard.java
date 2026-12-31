package org.localscribe;

import android.content.Context;
import android.inputmethodservice.InputMethodService;
import android.text.InputType;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;
import android.view.View;
import android.view.inputmethod.*;
import android.widget.*;

public final class DictationKeyboard extends InputMethodService implements Session.Display {
    private Session session;
    private Button record, cancel;
    private SpeechSwitch modes;
    private TextView status, route;
    private HorizontalScrollView shortcuts;
    private ProgressBar meter;
    private TextView preview;
    private EditorInfo target;
    private InputConnection connection;
    private Comparison comparison;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private long deadline;
    private final Runnable expire = () -> {
        discard();
        state("等待超时，已丢弃", 0);
    };

    private String reviewReason = "";
    private final Runnable countdown = new Runnable() {
        @Override public void run() {
            if (comparison == null || !comparison.pending() || target == null) return;
            long time = deadline - SystemClock.elapsedRealtime();
            if (time <= 0) { expire.run(); return; }
            status.setText(reviewReason + " · 剩余 " + ((time + 999) / 1000) + " 秒");
            timer.postDelayed(this, Math.min(1000L, time));
        }
    };

    private void arm(int seconds) {
        timer.removeCallbacks(expire);
        deadline = SystemClock.elapsedRealtime() + seconds * 1000L;
        timer.postDelayed(expire, seconds * 1000L);
    }

    private void clearTarget() {
        timer.removeCallbacks(expire);
        timer.removeCallbacks(countdown);
        reviewReason = "";
        deadline = 0;
        target = null;
        connection = null;
        if (comparison != null) comparison.clear();
        if (shortcuts != null) shortcuts.setVisibility(View.VISIBLE);
    }

    @Override public View onCreateInputView() {
        discard();
        getWindow().getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        session = new Session(this, this, true);
        Design root = new Design(this, 10, Design.PAPER);
        route = root.title("", 15);
        modes = new SpeechSwitch(root, session, profile -> {
            discard();
            String issue = session.switchTo(profile);
            state(issue == null ? "已切换至" + profile.label : issue, 0);
        });
        shortcuts = root.add(new HorizontalScrollView(this), 4);
        LinearLayout items = new LinearLayout(this);
        shortcuts.addView(items);
        for (int i = 0; i <= Session.PRESETS.length; i++) {
            int number = i;
            root.chip(items, i == 0 ? "仅转录" : Session.PRESETS[i - 1], () -> {
                if (session.busy()) return;
                discard();
                session.choosePreset(number);
            });
        }
        status = root.title("轻点录音，再点停止并输入", 14);
        meter = root.level();
        preview = root.preview();
        comparison = new Comparison(root, true, this::result);
        LinearLayout row = root.row();
        record = root.button(row, "开始听写", true, this::toggle);
        cancel = root.button(row, "取消", false, this::discard);
        root.button(row, "切换键盘", false, () -> {
            discard();
            ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                    .showInputMethodPicker();
        });
        return root;
    }

    private static boolean allowed(EditorInfo e) {
        if (e == null)
            return false;
        int variation = e.inputType & InputType.TYPE_MASK_VARIATION;
        return (e.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT
                && variation != InputType.TYPE_TEXT_VARIATION_PASSWORD
                && variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                && variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
    }

    private boolean unchanged() {
        return SystemClock.elapsedRealtime() < deadline && isInputViewShown()
                && allowed(target) && getCurrentInputEditorInfo() == target
                && connection != null && getCurrentInputConnection() == connection;
    }

    private void toggle() {
        if (!session.busy()) {
            clearTarget();
            arm(180);
            target = getCurrentInputEditorInfo();
            connection = getCurrentInputConnection();
        }
        if (unchanged()) {
            if (session.recording()) arm(60);
            session.toggle();
            if (!session.busy()) clearTarget();
        } else {
            discard();
            state("当前输入框无法使用语音", 0);
        }
    }

    @Override public void partial(String text) {
        Design.updatePreview(preview, text);
    }

    @Override public void meter(String time, int level) {
        status.setText(time);
        meter.setProgress(level);
    }

    @Override public void state(String label, int level) {
        route.setText(session.processing());
        status.setText(label);
        meter.setProgress(level);
        boolean review = comparison.pending();
        Design.controls(record, cancel, status, meter, session, review,
                allowed(getCurrentInputEditorInfo()), "开始听写", "停止并输入");
        modes.update(review);
        shortcuts.setVisibility(session.busy() || review ? View.GONE : View.VISIBLE);
    }

    @Override public boolean acceptsResult() { return unchanged(); }

    @Override public void compare(String source, String candidate, String reason, boolean speech) {
        if (!unchanged()) {
            discard();
            return;
        }
        arm(30);
        shortcuts.setVisibility(View.GONE);
        comparison.show(source, candidate, speech);
        reviewReason = reason;
        state(reason, 0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        countdown.run();
    }

    @Override public void result(String text) {
        InputConnection original = unchanged() ? connection : null;
        clearTarget();
        boolean ok = original != null && !text.isEmpty() && original.commitText(text, 1);
        state(ok ? "已输入" : "目标已改变或无法输入，已丢弃", 0);
    }

    private void discard() {
        clearTarget();
        if (session != null) session.cancel();
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }
    @Override public void onStartInput(EditorInfo e, boolean restarting) {
        discard();
        super.onStartInput(e, restarting);
    }
    @Override public void onStartInputView(EditorInfo e, boolean restarting) {
        super.onStartInputView(e, restarting);
        discard();
        if (record != null) {
            String missing = session.recognition().missing(session);
            state(!allowed(e) ? "此输入框已禁用听写"
                    : missing == null ? "轻点录音，再点停止并输入" : missing, 0);
        }
    }
    @Override public void onUpdateSelection(int a, int b, int c, int d, int s, int t) {
        super.onUpdateSelection(a, b, c, d, s, t);
        if (target != null && (a != c || b != d)) discard();
    }
    @Override public void onFinishInputView(boolean finishing) {
        discard();
        super.onFinishInputView(finishing);
    }
    @Override public void onFinishInput() { discard(); super.onFinishInput(); }
    @Override public void onUnbindInput() { discard(); super.onUnbindInput(); }
    @Override public void onWindowHidden() { discard(); super.onWindowHidden(); }
    @Override public void onDestroy() { discard(); super.onDestroy(); }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (session != null) Session.releaseWeights();
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        if (session != null) Session.releaseWeights();
    }
}
