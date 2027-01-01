package org.localscribe.fixture;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.EditText;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

// Run only through check.py in an empty emulator. Obtain live key bounds from
// the IME window and inject touch events, including actual cross-key sweeps.
public final class KeyboardCheck extends Instrumentation {
    private String keyboard;
    private UiAutomation ui;
    private Fixture fixture;
    private String phase = "launch";
    private int touches;
    private boolean hold, preparing;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        keyboard = args.getString("keyboard");
        hold = "true".equals(args.getString("hold"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            require("org.localscribe".equals(keyboard) || "org.localscribe.keyboard".equals(keyboard),
                    "Unexpected keyboard package");
            ui = getUiAutomation();
            AccessibilityServiceInfo info = ui.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            ui.setServiceInfo(info);
            fixture = (Fixture) startActivitySync(new Intent(getTargetContext(), Fixture.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            awaitKeyboard(0);
            if (hold) {
                holdToTalk();
            } else {
                phase = "legacy";
                legacy();
                phase = "privacy";
                privacy();
                phase = "gestures";
                gestures();
            }
            result.putString("result", "PASS keyboard");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            String reason = failure instanceof AssertionError ? failure.getMessage() : failure.getClass().getSimpleName();
            result.putString("failure", phase + ", touch " + touches + ", preparing=" + preparing + ": " + reason);
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private void await(BooleanSupplier ready, String reason) {
        await(ready, reason, 5000);
    }

    private void await(BooleanSupplier ready, String reason, long timeout) {
        long deadline = SystemClock.uptimeMillis() + timeout;
        do {
            if (ready.getAsBoolean()) return;
            try { ui.waitForIdle(25, 120); } catch (TimeoutException busy) { /* Retry fresh nodes. */ }
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError(reason);
    }

    private AccessibilityNodeInfo find(AccessibilityNodeInfo node, String name) {
        if (node == null) return null;
        if (node.isVisibleToUser() && name.equals(String.valueOf(node.getContentDescription()))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo hit = find(node.getChild(i), name);
            if (hit != null) return hit;
        }
        return null;
    }

    private AccessibilityNodeInfo find(String name) {
        for (AccessibilityWindowInfo window : ui.getWindows()) {
            if (window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root != null && keyboard.equals(String.valueOf(root.getPackageName()))) {
                AccessibilityNodeInfo hit = find(root, name);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private boolean waitingForWorker(AccessibilityNodeInfo node) {
        if (node == null) return false;
        String status = String.valueOf(node.getText());
        if (status.contains("上一个任务仍在结束")) return true;
        if (status.contains("语音仍在准备")) throw new AssertionError("Hold reached readiness deadline");
        if (status.contains("正在准备，松手取消")) preparing = true;
        for (int i = 0; i < node.getChildCount(); i++)
            if (waitingForWorker(node.getChild(i))) return true;
        return false;
    }

    private Rect key(String name) {
        Rect rect = new Rect();
        await(() -> {
            AccessibilityNodeInfo hit = find(name);
            if (hit == null && RELEASE.equals(name)) {
                for (AccessibilityWindowInfo window : ui.getWindows())
                    if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD)
                        require(!waitingForWorker(window.getRoot()), "Previous task still draining on hold");
            }
            if (hit != null) hit.getBoundsInScreen(rect);
            return !rect.isEmpty();
        }, "Missing " + (name.startsWith("保留原文") ? "preedit" :
                name.startsWith("候选 ") ? "candidate" : RELEASE.equals(name) ? "hold state" :
                "空格".equals(name) ? "space" : "key"));
        return rect;
    }

    private void event(long start, int action, int x, int y) {
        MotionEvent motion = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0);
        motion.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { require(ui.injectInputEvent(motion, true), "Touch injection failed at " + MotionEvent.actionToString(action)); }
        finally { motion.recycle(); }
    }

    private void touch(Rect... points) {
        touches++;
        require(fixture.hasWindowFocus(), "Lost fixture focus");
        long start = SystemClock.uptimeMillis();
        Rect last = points[0];
        event(start, MotionEvent.ACTION_DOWN, last.centerX(), last.centerY());
        for (int i = 1; i < points.length; i++) {
            last = points[i];
            event(start, MotionEvent.ACTION_MOVE, last.centerX(), last.centerY());
        }
        event(start, MotionEvent.ACTION_UP, last.centerX(), last.centerY());
    }

    private void tap(String... names) {
        for (String name : names) touch(key(name));
    }

    private void awaitKeyboard(int index) {
        boolean[] ready = {false};
        String marker = index == 2 ? "仅手输" : index == 3 ? "0" : "键盘布局";
        await(() -> {
            runOnMainSync(() -> ready[0] = fixture.ready(index));
            if (!ready[0]) return false;
            // The service can bind after the editor receives focus. Require a
            // visible key in the selected IME window before injecting any tap.
            AccessibilityNodeInfo target = find(marker);
            if (target == null) return false;
            Rect bounds = new Rect();
            target.getBoundsInScreen(bounds);
            return !bounds.isEmpty();
        }, "Waiting for editor focus, settled IME insets and keyboard window " + index, 20000);
    }

    private void focus(int index) {
        Rect rect = new Rect();
        EditText field = fixture.fields[index];
        runOnMainSync(() -> {
            int[] location = new int[2];
            field.getLocationOnScreen(location);
            rect.set(location[0], location[1], location[0] + field.getWidth(), location[1] + field.getHeight());
        });
        touch(rect);
        awaitKeyboard(index);
    }

    private void expect(int index, String value) {
        boolean[] matches = {false};
        await(() -> {
            runOnMainSync(() -> matches[0] = value.contentEquals(fixture.fields[index].getText()));
            return matches[0];
        }, "Unexpected content in synthetic editor " + index);
    }

    private void fresh() {
        focus(1);
        runOnMainSync(() -> fixture.fields[0].setText(""));
        focus(0);
    }

    private static final String RELEASE = "松手输入，上滑取消";

    // Only run on a dedicated silent emulator. Inject the actual motion stream
    // into the IME, including releases outside the key after the board hides.
    private void holdToTalk() {
        phase = "tap versus cursor";
        fresh();
        key("开始听写");
        tap("空格", "空格");
        expect(0, "  ");
        Rect bar = key("空格");
        Rect left = new Rect(bar);
        left.offset(-Math.round(22 * fixture.getResources().getDisplayMetrics().density), 0);
        touch(bar, left);
        boolean[] moved = {false};
        await(() -> {
            runOnMainSync(() -> moved[0] = fixture.fields[0].getSelectionStart() == 1);
            return moved[0];
        }, "Horizontal drag did not move the cursor by one");
        expect(0, "  ");
        for (int index : new int[]{1, 2}) {
            phase = "restricted editor " + index;
            focus(index);
            holdWithoutRecording(index);
        }
        fresh();
        phase = "swipe up cancellation";
        pressAndRelease(true);
        expect(0, "");
        phase = "hold and release";
        pressAndRelease(false);
        expect(0, "");
        phase = "tap after release";
        tap("空格");
        expect(0, " ");
    }

    private void holdWithoutRecording(int index) {
        Rect bar = key("空格");
        int x = bar.centerX(), y = bar.centerY();
        long start = SystemClock.uptimeMillis();
        event(start, MotionEvent.ACTION_DOWN, x, y);
        try {
            int timeout = Math.max(350, android.view.ViewConfiguration.getLongPressTimeout());
            await(() -> {
                require(find(RELEASE) == null, "Unexpected microphone activation");
                return SystemClock.uptimeMillis() - start > timeout + 250;
            }, "Restricted hold did not settle", timeout + 3000);
        } finally {
            event(start, MotionEvent.ACTION_UP, x, y);
        }
        key("空格");
        expect(index, "");
    }

    private void pressAndRelease(boolean cancel) {
        Rect bar = key("空格");
        int x = bar.centerX(), y = bar.centerY();
        long start = SystemClock.uptimeMillis();
        event(start, MotionEvent.ACTION_DOWN, x, y);
        try {
            key(RELEASE);
            if (cancel) {
                y -= Math.round(65 * fixture.getResources().getDisplayMetrics().density);
                event(start, MotionEvent.ACTION_MOVE, x, y);
                key("空格");
            }
        } finally {
            event(start, MotionEvent.ACTION_UP, x, y);
        }
        await(() -> find(RELEASE) == null && find("空格") != null,
                "Release did not restore the keyboard", 20000);
    }

    private void legacy() {
        await(fixture::hasWindowFocus, "Test fixture is not visible");
        fresh();
        Rect n = key("n");
        Rect tools = key("键盘布局");
        key("表情键盘");
        key("模式与预设");
        for (int i = 0; i < 20; i++) touch(n);
        tap("原文");
        expect(0, "nnnnnnnnnnnnnnnnnnnn");
        fresh();
        Rect h = key("h"), i = key("i"), a = key("a"), o = key("o"), space = key("空格");
        String text = "";
        for (int count = 0; count < 5; count++) {
            for (Rect r : new Rect[]{n, h, space, n, i, h, a, o, space}) touch(r);
            text += "你好你好";
            expect(0, text);
        }
        fresh();
        tap("n", "i", "h", "a", "o");
        Rect firstChoice = key("候选 你好");
        require(Rect.intersects(new Rect(0, tools.top, firstChoice.right, tools.bottom), firstChoice)
                && find("表情键盘") == null && find("模式与预设") == null,
                "Candidates did not replace the toolbar");
        require(n.equals(key("n")), "Typing shifted the alphabet");
        tap("展开候选");
        key("收起候选");
        Rect first = new Rect();
        await(() -> {
            AccessibilityNodeInfo grid = find("展开候选列表");
            if (grid == null || grid.getChildCount() == 0) return false;
            AccessibilityNodeInfo cell = grid.getChild(0);
            if (cell == null || !"候选 你好".equals(String.valueOf(cell.getContentDescription()))) return false;
            cell.getBoundsInScreen(first);
            return !first.isEmpty();
        }, "First expanded candidate is missing");
        touch(first);
        expect(0, "你好");
        tap("n", "i", "h", "a", "o");
        key("保留原文 nihao");
        focus(1);
        tap("n", "h", "空格");
        expect(1, "你好");
        expect(0, "你好");
        focus(0);
        tap("切换九键", "MNO", "GHI", "GHI", "ABC", "MNO", "空格");
        expect(0, "你好你好");
        tap("切换全拼", "切换英文", "h", "e", "l", "o", "候选 hello");
        expect(0, "你好你好hello");
    }

    private void privacy() {
        fresh();
        tap("键盘布局");
        key("光标左移");
        key("光标右移");
        tap("开启本机选词", "返回键盘", "n", "i", "空格");
        expect(0, "你");
        tap("n", "i", "候选 泥");
        expect(0, "你泥");
        tap("n", "i", "空格");
        expect(0, "你泥泥");
        focus(1);
        tap("键盘布局");
        key("返回键盘");
        require(find("开启本机选词") == null && find("停用并清除本机选词") == null, "Private controls");
        tap("返回键盘", "n", "i", "空格");
        expect(1, "你好你");
        focus(2);
        require(find("键盘布局") == null && !find("仅手输").isEnabled(), "Password protections");
        tap("n", "i");
        expect(2, "ni");
        require(find("候选 你") == null && find("保留原文 ni") == null, "Password suggestions");
        focus(0);
        tap("键盘布局", "清除本机选词", "返回键盘", "n", "i", "空格");
        expect(0, "你泥泥你");
        tap("n", "i", "候选 泥", "键盘布局", "停用并清除本机选词", "返回键盘", "n", "i", "空格");
        expect(0, "你泥泥你泥你");
    }

    private void gestures() {
        fresh();
        tap("键盘布局", "选择五笔", "g", "g", "g", "g");
        key("候选 王");
        expect(0, "");
        tap("候选 王");
        expect(0, "王");
        fresh();
        phase = "Wubi center keys";
        tap("键盘布局", "选择五笔");
        Rect[] code = {key("k"), key("h"), key("l"), key("g")};
        for (int i = 0; i < code.length; i++) {
            phase = "Wubi preedit step " + (i + 1);
            touch(code[i]);
            key("保留原文 " + "khlg".substring(0, i + 1));
        }
        phase = "Wubi candidate tap";
        key("候选 中国");
        expect(0, "");
        tap("候选 中国");
        expect(0, "中国");
        phase = "Wubi rapid space";
        fresh();
        tap("键盘布局", "选择五笔");
        Rect[] rapid = {key("k"), key("h"), key("l"), key("g"), key("空格")};
        // No polling between keys or before space. Exercise the pending lookup path.
        for (Rect button : rapid) touch(button);
        expect(0, "中国");
        phase = "glide";
        fresh();
        tap("键盘布局", "选择英文滑行");
        Rect w = key("w"), e = key("e"), r = key("r");
        touch(w, e, r, e);
        key("候选 were");
        tap("空格");
        expect(0, "");
        tap("候选 were");
        expect(0, "were");
        touch(w, e, r, e);
        tap("取消轨迹输入", "h", "空格");
        expect(0, "wereh ");
        phase = "handwriting";
        tap("键盘布局", "选择手写");
        Rect pad = key("手写区，按笔顺书写一个汉字");
        Rect left = new Rect(pad), right = new Rect(pad);
        left.offset(-pad.width() / 3, 0);
        right.offset(pad.width() / 3, 0);
        touch(left, right);
        key("候选 一");
        touch(pad);
        tap("撤销上一笔");
        key("候选 一");
        tap("清空手写");
        require(find("取消轨迹输入") == null, "Ink survived clear");
        touch(left, right);
        tap("候选 一");
        expect(0, "wereh 一");
        touch(left, right);
        key("候选 一");
        tap("模式与预设", "收起");
        key("手写区，按笔顺书写一个汉字");
        require(find("取消轨迹输入") == null, "Ink survived speech panel");
        touch(left, right);
        key("候选 一");
        focus(1);
        require(find("取消轨迹输入") == null, "Ink survived focus change");
        expect(0, "wereh 一");
        expect(1, "你好你");
    }
}
