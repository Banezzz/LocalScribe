package org.localscribe.fixture;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// A separate application with no permissions. Only synthetic test editors are inspected.
public final class Fixture extends Activity {
    final EditText[] fields = new EditText[5];
    private final Set<WindowInsetsAnimation> transitions = new HashSet<>();
    private int lastEditor = -1, lastHeight, readyEditor = -1;
    private long watchUntil, nextShow, launchDeadline;
    private boolean started;

    // Read from the main thread. The legacy shell test reads the same signal
    // from the fixture title, never from the contents of an editor.
    boolean ready(int index) {
        return readyEditor == index && lastHeight > 0 && visibleHeight(index) == lastHeight;
    }

    private int visibleHeight(int index) {
        EditText field = fields[index];
        WindowInsets insets = field.getRootWindowInsets();
        if (!field.hasWindowFocus() || !field.hasFocus() || !field.isShown()
                || !transitions.isEmpty() || insets == null || !insets.isVisible(WindowInsets.Type.ime())
                || !getSystemService(InputMethodManager.class).isActive(field)) return 0;
        int bottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
        return bottom > insets.getInsets(WindowInsets.Type.navigationBars()).bottom ? bottom : 0;
    }

    private void watchKeyboard(TextView title) {
        launchDeadline = SystemClock.uptimeMillis() + 20000;
        View decor = getWindow().getDecorView();
        decor.setWindowInsetsAnimationCallback(new WindowInsetsAnimation.Callback(
                WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            @Override public void onPrepare(WindowInsetsAnimation animation) {
                if ((animation.getTypeMask() & WindowInsets.Type.ime()) != 0) {
                    transitions.add(animation);
                    lastEditor = readyEditor = -1;
                    title.setContentDescription(null);
                }
            }

            @Override public WindowInsets onProgress(WindowInsets insets, List<WindowInsetsAnimation> running) {
                return insets;
            }

            @Override public void onEnd(WindowInsetsAnimation animation) {
                if (transitions.remove(animation)) decor.postInvalidateOnAnimation();
            }
        });
        decor.getViewTreeObserver().addOnPreDrawListener(() -> {
            int index = -1, height = 0;
            for (int i = 0; i < fields.length; i++) {
                if (fields[i].hasFocus()) {
                    index = i;
                    height = visibleHeight(i);
                    break;
                }
            }
            long now = SystemClock.uptimeMillis();
            if (index != lastEditor) watchUntil = now + 20000;
            if (!started && index == 0 && hasWindowFocus() && now < launchDeadline
                    && now >= nextShow && transitions.isEmpty() && height == 0) {
                // Cold binding can outlive the initial system show request. Only
                // renew visibility, never retry an injected editor or key touch.
                nextShow = now + 3000;
                fields[0].post(() -> {
                    if (!started && fields[0].hasWindowFocus() && fields[0].hasFocus()
                            && transitions.isEmpty() && visibleHeight(0) == 0)
                        getSystemService(InputMethodManager.class).showSoftInput(fields[0], 0);
                });
            }
            // Insets can report the final height before the IME becomes a touch
            // target. Require another rendered frame with the same editor and inset.
            int next = height > 0 && index == lastEditor && height == lastHeight ? index : -1;
            if (next != readyEditor) {
                readyEditor = next;
                if (next >= 0) started = true;
                title.setContentDescription(next < 0 ? null : "fixture-ime-ready-" + next);
            }
            lastEditor = index;
            lastHeight = height;
            if (index >= 0 && next < 0 && hasWindowFocus() && now < watchUntil)
                decor.postInvalidateOnAnimation();
            return true;
        });
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        lastEditor = -1;
        getWindow().getDecorView().postInvalidateOnAnimation();
    }

    @Override public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(35, 90, 35, 10);
        TextView title = new TextView(this);
        title.setText("LocalScribe QA");
        title.setTextSize(20);
        form.addView(title);
        int normal = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
        int[] types = {normal, normal, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS};
        String[] hints = {"普通试写框", "私人试写框", "密码试写框", "数字试写框", "邮箱试写框"};
        for (int i = 0; i < types.length; i++) {
            EditText field = new EditText(this);
            fields[i] = field;
            field.setSaveEnabled(false);
            field.setHint(hints[i]);
            field.setInputType(types[i]);
            field.setImeOptions(EditorInfo.IME_ACTION_NONE |
                    (i == 1 ? EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING : 0));
            field.setTextSize(18);
            form.addView(field, new LinearLayout.LayoutParams(-1, 132));
        }
        setContentView(form);
        fields[0].requestFocus();
        watchKeyboard(title);
    }
}
