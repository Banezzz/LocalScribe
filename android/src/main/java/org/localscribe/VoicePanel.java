package org.localscribe;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.*;
import java.util.Locale;
import static org.localscribe.Design.*;

// Session owns enrollment, audio and the template. The panel only renders progress.
final class VoicePanel {
    private static final String[] PROMPTS = {
            "清晨推开窗，远处的山还藏在薄雾里。",
            "我想喝一杯热茶，再听一段喜欢的音乐。",
            "傍晚沿着河边散步，看路灯一盏盏亮起。"
    };

    private final Studio studio;
    private final Session session;
    private final Button entry, configure, toggle, erase;
    private final LinearLayout manage;
    private final CheckBox separation;
    private final TextView subtitle, modelState;
    private final Button download, choose;
    private AlertDialog confirmation;
    private Wizard wizard;

    VoicePanel(Studio studio, Session session, Design home, LinearLayout controls, Design card,
               Runnable showSettings, Runnable begin) {
        this.studio = studio;
        this.session = session;
        entry = home.button(controls, "", false, () -> {
            if (!available()) return;
            if (session.voiceBound()) showSettings.run();
            else begin.run();
        });
        entry.setTextSize(14);
        entry.setPadding(home.px(10),0,home.px(10),0);
        entry.setCompoundDrawablePadding(home.px(4));
        entry.setCompoundDrawablesRelative(new StudioIcon(StudioIcon.Kind.VOICE, tone(studio, JADE), home.px(19)),
                null, new StudioIcon(StudioIcon.Kind.NEXT, tone(studio, MUTE), home.px(16)), null);
        StudioLayout.selectable(entry);
        subtitle = card.title("", 15);
        subtitle.setTextColor(tone(studio, JADE));
        card.title("主应用和键盘共用。先核对声纹，再转录，首段预览可能要等约 3 秒。请说完整短句。噪声和重叠讲话仍可能导致漏听或误收。", 14);
        card.title("声纹仅保存在本机，不可用于身份验证。暂停后保留模板，听写不再筛选说话人。", 13);
        separation = card.add(new CheckBox(studio), 6);
        separation.setText("双人分离 · 两人同时说话时使用");
        separation.setOnClickListener(v -> {
            if (available()) session.prefs.edit().putBoolean(VoiceEngine.SEPARATION, separation.isChecked()).apply();
            refreshModel(false);
        });
        card.title("未开启分离时会跳过检测到的混音。开启后仅在多人同时说话时分离，可能多等十几秒，请核对结果。", 13);
        modelState = card.title("", 14);
        card.title("可选。浏览器将访问 Hugging Face。下载 model.int8.onnx 后返回，选择本机文件校验导入，即可勾选分离。", 13);
        LinearLayout model = card.row();
        download = card.button(model, "浏览器下载", false, this::download);
        choose = card.button(model, "校验导入", false, studio::chooseSeparator);
        LinearLayout row = card.row();
        toggle = card.button(row, "", true, () -> {
            if (available() && session.voiceBound()) session.changeVoice(!session.voiceEnabled());
        });
        configure = card.button(row, "", false, begin);
        manage = card.row();
        erase = card.button(manage, "删除本机声纹", false, this::confirmErase);
        erase.setTextColor(tone(studio, RED));
        erase.setBackground(card.shape(tone(studio, WARNING), 14));
    }

    private void download() {
        if (!available() || session.separator == null) return;
        try {
            studio.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(session.separator.url))
                    .addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException | SecurityException ex) {
            Toast.makeText(studio, "无法打开浏览器，可直接导入本机文件", Toast.LENGTH_LONG).show();
        }
    }

    private void refreshModel(boolean locked) {
        VoiceWeight weight = session.separator;
        boolean enabled = session.separationEnabled();
        boolean installed = weight != null && weight.present();
        String status = weight == null ? "清单不可用" : String.format(Locale.ROOT, "%.1f MB · %s",
                weight.bytes / 1e6, installed ? "已安装，使用前校验" : "待导入");
        if (enabled && !installed) status += " · 已开启分离，使用「只听我」前请重新导入或手动关闭分离";
        modelState.setText("双人分离模型 · " + status);
        download.setEnabled(!locked && weight != null);
        choose.setEnabled(!locked && weight != null);
        separation.setVisibility(enabled || installed ? View.VISIBLE : View.GONE);
        separation.setEnabled(!locked);
        separation.setChecked(enabled);
    }

    private boolean available() {
        return !studio.isFinishing() && !studio.isDestroyed() && !session.busy() && !session.enrolling();
    }

    private void confirmErase() {
        if (!available() || !session.voiceBound() || confirmation != null) return;
        confirmation = new AlertDialog.Builder(studio)
                .setTitle("删除本机声纹？")
                .setMessage("主应用和语音键盘将停止筛选说话人。删除后无法恢复，下次开启需要重新录入。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除声纹", (dialog, button) -> {
                    if (available() && session.voiceBound()) session.eraseVoice();
                })
                .setOnDismissListener(dialog -> confirmation = null)
                .create();
        confirmation.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        confirmation.show();
        confirmation.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(tone(studio, RED));
    }

    void refresh(String label, boolean locked) {
        boolean bound = session.voiceBound();
        boolean enabled = bound && session.voiceEnabled();
        String state = !bound ? "未录入" : enabled ? "已开启" : "已暂停";
        entry.setText(enabled ? "只听我 · 开" : "只听我");
        entry.setTextColor(tone(studio, enabled ? JADE : INK));
        entry.setEnabled(!locked);
        entry.setContentDescription("只听我，" + state + (bound ? "，管理声纹" : "，开始录入向导"));
        subtitle.setText(bound ? state + "  ·  本机声纹" : "默认关闭  ·  录入三段语音即可开启");
        configure.setText(bound ? "重新录入" : "录入我的声音");
        configure.setEnabled(!locked);
        toggle.setVisibility(bound ? View.VISIBLE : View.GONE);
        toggle.setText(enabled ? "暂停筛选" : "开启筛选");
        toggle.setEnabled(!locked);
        refreshModel(locked);
        manage.setVisibility(bound ? View.VISIBLE : View.GONE);
        erase.setEnabled(!locked);
        if (!session.enrolling()) {
            closeWizard();
        } else if (!studio.isFinishing() && !studio.isDestroyed()) {
            if (wizard == null) wizard = new Wizard(bound);
            wizard.render(label);
        }
    }

    void progress(int peak, int remainingMs) {
        if (wizard != null && session.enrolling() && session.busy())
            wizard.progress(peak, remainingMs);
    }

    private void closeWizard() {
        if (wizard == null) return;
        wizard.level.reset();
        wizard.dialog.dismiss();
        wizard = null;
    }

    void leave() {
        if (confirmation != null) confirmation.dismiss();
        if (session.enrolling() && session.busy()) session.cancel();
        if (session.enrolling()) session.finishVoiceSetup();
        closeWizard();
    }

    private final class Wizard {
        final Dialog dialog = new Dialog(studio);
        final Design surface = new Design(studio, 16, -1);
        final View[] steps = new View[PROMPTS.length];
        final TextView title, phrase, feedback, timer;
        final ImeLevel level;
        final ScrollView scroller;
        final Button capture;
        int attempt = -1;

        Wizard(boolean replacing) {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCanceledOnTouchOutside(false);
            dialog.setOnCancelListener(d -> {
                if (wizard == this) leave();
            });
            Window window = dialog.getWindow();
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            boolean compact = studio.getResources().getConfiguration().screenHeightDp < 420;
            if (compact) surface.setPadding(surface.px(12), 0, surface.px(12), surface.px(8));
            title = surface.title("", compact ? 17 : 20);
            LinearLayout progress = surface.row();
            for (int i = 0; i < steps.length; ++i) {
                steps[i] = new View(studio);
                LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, surface.px(5), 1);
                if (i > 0) slot.leftMargin = surface.px(6);
                progress.addView(steps[i], slot);
            }
            scroller = new ScrollView(studio);
            surface.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1));
            Design body = new Design(studio, 0, -1);
            scroller.addView(body);
            phrase = body.title("", compact ? 19 : 23);
            phrase.setLineSpacing(surface.px(4), 1);
            int pad = surface.px(compact ? 8 : 16);
            phrase.setPadding(pad, pad, pad, pad);
            phrase.setBackground(surface.shape(tone(studio, FOAM), 16));
            ((LinearLayout.LayoutParams) phrase.getLayoutParams()).topMargin = surface.px(14);
            feedback = body.title("", 15);
            feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            feedback.setPadding(0, surface.px(6), 0, surface.px(8));
            body.title("请在安静处用平常的声音朗读。每段单独点按，约 4 秒后自动停止。", 15);
            body.title("绑定后开启，只在本机保存声纹，随时可暂停或删除。"
                    + (replacing ? "新声纹成功绑定前会保留原模板。" : "")
                    + "退出或离开应用会清空本次进度。", 14);
            body.title("主应用和语音键盘共用。噪声和重叠说话可能误判，不能用来验证身份。", 13);
            LinearLayout monitor = surface.row();
            monitor.setGravity(Gravity.CENTER_VERTICAL);
            level = new ImeLevel(studio);
            monitor.addView(level, new LinearLayout.LayoutParams(0, surface.px(compact ? 24 : 38), 1));
            timer = new TextView(studio);
            timer.setTextSize(16);
            timer.setPadding(surface.px(12), 0, 0, 0);
            monitor.addView(timer);
            LinearLayout actions = surface.row();
            capture = surface.button(actions, "", true, this::start);
            surface.button(actions, "取消", false, VoicePanel.this::leave);
            dialog.setContentView(surface);
            dialog.show();
            View bounds = studio.getWindow().getDecorView();
            android.util.DisplayMetrics metrics = studio.getResources().getDisplayMetrics();
            int availableWidth = bounds.getWidth() > 0 ? bounds.getWidth() : metrics.widthPixels;
            int availableHeight = bounds.getHeight() > 0 ? bounds.getHeight() : metrics.heightPixels;
            int width = Math.min(surface.px(440), availableWidth - surface.px(24));
            int height = Math.min(surface.px(540), availableHeight - surface.px(compact ? 40 : 80));
            window.setLayout(Math.max(surface.px(200), width), Math.max(surface.px(200), height));
        }

        void start() {
            if (wizard != this || !session.enrolling() || session.busy() || !dialog.isShowing()) return;
            attempt = session.voiceStep();
            level.reset();
            timer.setText("准备中");
            capture.setEnabled(false);
            scroller.scrollTo(0, 0);
            session.captureVoice();
        }

        void render(String label) {
            int step = session.voiceStep();
            boolean busy = session.busy();
            boolean retry = !busy && step == attempt;
            title.setText("录入声纹    " + (step + 1) + " / " + steps.length);
            for (int i = 0; i < steps.length; ++i) {
                int color = i < step ? JADE : i == step ? (busy ? RED : ACCENT) : FOAM;
                steps[i].setBackground(surface.shape(tone(studio, color), 4));
            }
            phrase.setText(PROMPTS[step]);
            feedback.setText(label);
            feedback.setTextColor(tone(studio, retry ? ALERT : JADE));
            capture.setEnabled(!busy);
            capture.setText(busy ? "正在采集…" : (retry ? "重录第 " : "录制第 ") + (step + 1) + " 段");
            Design.paint(capture, true, busy);
            surface.setKeepScreenOn(busy);
            level.setAlpha(busy ? 1f : .22f);
            if (!busy) {
                level.reset();
                timer.setText(retry ? "请重试" : "约 4 秒");
                timer.setTextColor(tone(studio, retry ? ALERT : JADE));
                scroller.scrollTo(0, 0);
            }
        }

        void progress(int peak, int remainingMs) {
            level.sample(peak);
            if (remainingMs <= 0) {
                timer.setTextColor(tone(studio, JADE));
                timer.setText("检测中");
                capture.setText("正在检测…");
            } else {
                timer.setTextColor(tone(studio, RED));
                timer.setText(String.format(Locale.ROOT, "剩余 %.1f 秒", remainingMs / 1000.0));
            }
        }
    }
}
