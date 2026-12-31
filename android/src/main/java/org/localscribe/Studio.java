package org.localscribe;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import static org.localscribe.Design.*;
import static org.localscribe.Session.*;

public final class Studio extends Activity implements Session.Display {
    private Session session;
    private Button record, voice, editor;
    private EditText output, terms, prompt;
    private Spinner language, mode;
    private TextView status, models;
    private ProgressBar meter;
    private String previous;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        session = new Session(this, this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(PAPER);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        Design page = new Design(this, 18, PAPER);
        scroll.addView(page);
        page.title("LocalScribe", 30);
        page.title("离线听写   /   不保存音频或文字历史", 14);

        Design mic = page.add(new Design(this, 16, -1), 18);
        status = mic.title("", 16);
        meter = mic.level();
        LinearLayout row = mic.row();
        record = mic.button(row, "开始听写", true, this::listen);
        mic.button(row, "取消", false, session::cancel);
        output = mic.field("转录结果可编辑", 4);
        row = mic.row();
        mic.button(row, "撤销替换", false, () -> {
            if (previous != null) output.setText(previous);
            previous = null;
        });
        mic.button(row, "清空", false, () -> {
            session.cancel();
            previous = null;
            output.setText("");
            prompt.setText("");
            state("已清空", 0);
        });

        Design config = page.add(new Design(this, 16, -1), 14);
        config.title("本机模型", 19);
        models = config.title("", 14);
        row = config.row();
        voice = config.button(row, "导入 .bin", false, () -> choose(1));
        editor = config.button(row, "导入 .gguf", false, () -> choose(2));
        config.title("选用可信的 Whisper GGML 语音模型，改写模型可选。再次导入会替换对应模型。", 13);
        language = picker(config, new String[]{"自动检测", "中文", "英语", "日语", "韩语", "法语", "德语", "西班牙语"},
                session.prefs.getInt("language", 0));
        mode = picker(config, MODES, session.prefs.getInt("mode", 1));
        terms = config.field("词典每行一词，支持 错写=>正确", 2);
        terms.setText(session.prefs.getString("terms", ""));
        config.button(config.row(), "保存语言、模式和词典到本机", true, () -> {
            session.prefs.edit().putInt("language", language.getSelectedItemPosition())
                    .putInt("mode", mode.getSelectedItemPosition())
                    .putString("terms", terms.getText().toString()).apply();
            Toast.makeText(this, "已应用到听写和键盘", Toast.LENGTH_SHORT).show();
        });

        Design edit = page.add(new Design(this, 16, -1), 14);
        edit.title("本机改写", 19);
        edit.title("生成内容仅填入上方编辑框，请检查后使用。", 14);
        prompt = edit.field("例如，翻译成日语或整理成会议纪要", 2);
        edit.button(edit.row(), "处理当前文字", true, () -> {
            scroll.smoothScrollTo(0, 0);
            session.edit(output.getText().toString(), prompt.getText().toString());
        });

        Design keys = page.add(new Design(this, 16, -1), 14);
        keys.title("语音键盘", 19);
        keys.title("授权麦克风并启用 LocalScribe。每次停止后会直接写入原输入框。", 14);
        row = keys.row();
        keys.button(row, "麦克风", false, this::authorize);
        keys.button(row, "启用键盘", false,
                () -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        keys.button(row, "切换键盘", false, () ->
                getSystemService(InputMethodManager.class).showInputMethodPicker());

        state(session.has(ASR) ? "准备就绪" : "先导入语音模型", 0);
        setContentView(scroll);
    }

    private Spinner picker(Design panel, String[] choices, int index) {
        Spinner spinner = panel.add(new Spinner(this), 12);
        spinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, choices));
        spinner.setSelection(index);
        return spinner;
    }

    private void choose(int request) {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .setType("*/*");
        startActivityForResult(picker, request);
    }
    @Override protected void onActivityResult(int request, int code, Intent intent) {
        super.onActivityResult(request, code, intent);
        if ((request == 1 || request == 2) && code == RESULT_OK && intent != null
                && intent.getData() != null) session.install(intent.getData(), request == 1 ? ASR : LLM);
    }

    private void authorize() {
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 3);
    }

    private void listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            authorize();
        else session.toggle();
    }

    @Override public void state(String label, int level) {
        status.setText(label);
        meter.setProgress(level);
        record.setEnabled(!session.busy() || session.recording());
        record.setText(session.recording() ? "停止并转录" : "开始听写");
        voice.setEnabled(!session.busy());
        editor.setEnabled(!session.busy());
        output.setEnabled(!session.busy());
        models.setText("语音 " + (session.has(ASR) ? "已导入" : "未导入")
                + "    ·    改写 " + (session.has(LLM) ? "已导入" : "未导入"));
    }

    @Override public void result(String text) {
        previous = output.getText().toString();
        output.setText(text);
    }

    @Override protected void onPause() {
        if (session.busy()) session.cancel();
        super.onPause();
    }
}
