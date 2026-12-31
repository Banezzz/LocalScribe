package org.localscribe;

import android.content.Context;
import android.inputmethodservice.InputMethodService;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.*;
import android.widget.*;

public final class DictationKeyboard extends InputMethodService implements Session.Display {
    private Session session;
    private Button record;
    private TextView status;
    private ProgressBar meter;
    private EditorInfo target;
    private InputConnection connection;

    @Override public View onCreateInputView() {
        discard();
        session = new Session(this, this);
        Design root = new Design(this, 16, Design.PAPER);
        root.title(Transport.AVAILABLE ? "LocalScribe Connect" : "LocalScribe   /   本机听写", 17);
        status = root.title("轻点录音，再点停止并输入", 14);
        meter = root.level();
        LinearLayout row = root.row();
        record = root.button(row, "开始听写", true, this::toggle);
        root.button(row, "取消", false, this::discard);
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
        return isInputViewShown() && allowed(target) && getCurrentInputEditorInfo() == target
                && connection != null && getCurrentInputConnection() == connection;
    }

    private void toggle() {
        if (!session.busy()) {
            target = getCurrentInputEditorInfo();
            connection = getCurrentInputConnection();
        }
        if (unchanged()) session.toggle();
        else {
            discard();
            state("当前输入框无法使用语音", 0);
        }
    }

    @Override public void state(String label, int level) {
        status.setText(!session.busy() && session.target() != null ? "自托管 • " + label : label);
        meter.setProgress(level);
        record.setEnabled(!session.busy() || session.recording());
        record.setText(session.recording() ? "停止并输入" : "开始听写");
    }

    @Override public boolean acceptsResult() { return unchanged(); }

    @Override public void result(String text) {
        boolean ok = unchanged() && !text.isEmpty() && connection.commitText(text, 1);
        target = null;
        connection = null;
        state(ok ? "已输入" : "目标已改变或无法输入，已丢弃", 0);
    }

    private void discard() {
        target = null;
        connection = null;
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
            state(allowed(e) ? (session.target() == null ? session.processing() : "将发送转写和指令") : "此输入框已禁用听写", 0);
            record.setEnabled(allowed(e));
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
    @Override public void onWindowHidden() { discard(); super.onWindowHidden(); }
    @Override public void onDestroy() { discard(); super.onDestroy(); }
}
