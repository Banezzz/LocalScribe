package org.localscribe;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.provider.Settings;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import static org.localscribe.Design.*;
import static org.localscribe.StudioIcon.Kind;

// IME selection belongs to Android. Re-read it after returning from the picker.
final class KeyboardSetup {
    private final Studio studio;
    private final Design page;
    private final TextView[] steps = new TextView[3], badges = new TextView[3];
    private final TextView state;
    private final Button action, shortcut;
    private final EditText test;
    private final Button[] sizes = new Button[3];
    private final SharedPreferences prefs;
    private boolean locked;

    KeyboardSetup(Studio studio, StudioLayout shell, Runnable openSettings, Runnable showPage) {
        this.studio = studio;
        prefs = studio.getSharedPreferences("preferences", Context.MODE_PRIVATE);
        page = shell.pages[StudioLayout.KEYBOARD];
        Design home = shell.pages[StudioLayout.HOME];
        shortcut = home.button(home.row(), "", false, showPage);
        shortcut.setCompoundDrawablesRelative(shell.icon(Kind.KEYS,JADE,21),null,shell.icon(Kind.NEXT,MUTE,18),null);
        shortcut.setPadding(home.px(16),home.px(8),home.px(16),home.px(8));
        shortcut.setCompoundDrawablePadding(home.px(10));
        shortcut.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        shortcut.setBackground(home.shape(tone(studio,-1),16));
        shortcut.setMinimumHeight(home.px(60));
        Design guide = page.add(new Design(studio,18,-1),0);
        guide.title("在其他应用里输入",19);
        state = guide.title("",14);
        String[] labels = {"启用 LocalScribe 输入法","切换到 LocalScribe","在下方试写"};
        for (int i=0; i<steps.length; i++) {
            LinearLayout row = guide.row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView badge = badges[i] = new TextView(studio);
            badge.setGravity(Gravity.CENTER);
            badge.setTextSize(13);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(badge,new LinearLayout.LayoutParams(page.px(28),page.px(28)));
            TextView label = steps[i] = new TextView(studio);
            label.setText(labels[i]);
            label.setTextSize(15);
            label.setPadding(page.px(12),page.px(4),0,page.px(4));
            row.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        }
        action = guide.button(guide.row(),"启用键盘",true,openSettings);
        Design pad = page.add(new Design(studio,16,-1),12);
        pad.title("试用输入法",17);
        test = pad.field("输入 nihao，按空格选「你好」",3);
        test.setMaxLines(6);
        // Match the regular editor used by the cross-application trial.
        test.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        test.setImeOptions(EditorInfo.IME_ACTION_NONE);
        pad.title("仅供试写，请勿输入敏感内容。",13);
        pad.button(pad.row(),"清空试写",false,() -> test.setText(""));
        StudioSection gestures = new StudioSection(page, Kind.SETTINGS, "按键与手势", "键盘高度、按键触感和长按听写");
        gestures.whenOpened(shell::reveal);
        gestures.body.title("键盘高度", 15);
        LinearLayout choices = gestures.body.row();
        String[] heights = {"紧凑", "标准", "宽松"};
        for (int i = 0; i < heights.length; ++i) {
            int level = i - 1;
            sizes[i] = gestures.body.button(choices, heights[i], false, () -> {
                prefs.edit().putInt("keyHeight", level).apply();
                showHeight();
            });
        }
        showHeight();
        gestures.body.title("重新唤起键盘后生效。横屏时会限制高度。", 13);
        option(gestures.body, "按键触感（跟随系统限制）", "tapFeedback", false);
        option(gestures.body, "长按空格听写", "holdToTalk", true);
        gestures.body.title("在普通输入框按住空格，看到录音提示后说话。松手输入，上滑取消。首次使用请先点麦克风授权。", 14);
        StudioSection tips = new StudioSection(page, Kind.KEYS, "键盘手势与布局","九键、五笔、手写和英文滑行");
        tips.whenOpened(shell::reveal);
        tips.body.title("轻点工具栏的布局图标，选择输入方式。英文下从一个字母滑向下一个，再点候选词确认。",14);
        tips.body.title("左右滑动空格移动光标，长按退格连续删除。",14);
        tips.body.title("点麦克风开始听写，再点一次停止。换到其他输入框会取消本次听写。",14);
        tips.body.button(tips.body.row(),"切换键盘",false,this::switchToKeyboard);
        refresh();
    }

    private void option(Design parent, String label, String key, boolean initial) {
        CheckBox box = parent.add(new CheckBox(studio), 2);
        box.setText(label);
        box.setMinHeight(page.px(48));
        box.setChecked(prefs.getBoolean(key, initial));
        box.setOnCheckedChangeListener((v, checked) -> prefs.edit().putBoolean(key, checked).apply());
    }

    private void showHeight() {
        int level = prefs.getInt("keyHeight", 0);
        for (int i = 0; i < sizes.length; i++) {
            boolean selected = level == i - 1;
            sizes[i].setSelected(selected);
            Design.paint(sizes[i], selected, false);
        }
    }

    boolean enabled() {
        for (InputMethodInfo info : studio.getSystemService(InputMethodManager.class).getEnabledInputMethodList())
            if (studio.getPackageName().equals(info.getPackageName())) return true;
        return false;
    }

    private boolean selected() {
        String current = Settings.Secure.getString(studio.getContentResolver(),Settings.Secure.DEFAULT_INPUT_METHOD);
        ComponentName name = current == null ? null : ComponentName.unflattenFromString(current);
        return name != null && studio.getPackageName().equals(name.getPackageName());
    }

    void setLocked(boolean locked) {
        this.locked = locked;
        shortcut.setEnabled(!locked);
        action.setEnabled(!locked);
        test.setEnabled(!locked);
        shortcut.setVisibility(locked || selected() ? View.GONE : View.VISIBLE);
    }

    void refresh() {
        int stage = !enabled() ? 0 : selected() ? 2 : 1;
        String[] actions = {"启用键盘","切换键盘","开始试写"};
        shortcut.setText(stage == 0 ? "在其他应用中启用键盘" : "切换到 LocalScribe 键盘");
        shortcut.setVisibility(locked || stage == 2 ? View.GONE : View.VISIBLE);
        action.setText(actions[stage]);
        state.setText(stage == 0 ? "打字不需要麦克风。先在系统设置中启用键盘，再返回这里。"
                : stage == 1 ? "键盘已启用。在系统列表中选择 LocalScribe 输入法。" : "已选用 LocalScribe，可在任意普通输入框打字或听写。");
        for (int i=0; i<steps.length; i++) {
            boolean done = i < stage;
            TextView badge = badges[i];
            badge.setText(done ? "✓" : Integer.toString(i + 1));
            badge.setContentDescription(done ? "已完成" : i == stage ? "当前步骤" : "待完成");
            badge.setBackground(page.shape(i == stage ? ACCENT : tone(studio,done ? FOAM : PAPER),14));
            badge.setTextColor(i == stage ? -1 : tone(studio,done ? JADE : MUTE));
            steps[i].setTextColor(tone(studio,i == stage ? INK : MUTE));
            steps[i].setTypeface(i == stage ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    void tryTyping() {
        if (locked) return;
        test.requestFocus();
        test.post(() -> studio.getSystemService(InputMethodManager.class)
                .showSoftInput(test,InputMethodManager.SHOW_IMPLICIT));
    }

    void proceed() {
        if (selected()) tryTyping();
        else switchToKeyboard();
    }

    private void switchToKeyboard() {
        if (locked) return;
        tryTyping();
        studio.getSystemService(InputMethodManager.class).showInputMethodPicker();
    }
}
