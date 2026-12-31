package org.localscribe;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.view.*;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.Editable;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.localscribe.Design.*;
import static org.localscribe.Session.*;

public final class Studio extends Activity implements Session.Display {
    private Session session;
    private Button record, cancel, voice, editor;
    private SpeechSwitch modes;
    private Design center, config, page;
    private TextView welcome;
    private static final int CATALOG_REQUEST = 100;
    private CatalogItem[] catalog;
    private Spinner pickModel;
    private Button browser, verify;
    private EditText output, terms, prompt;
    private Spinner recognition, language, mode, engine, preset;
    private ScrollView scroll;
    private Button applyRecognition;
    private EditText custom, endpoint, remoteModel, token;
    private TextView active;
    private TextView status, models;
    private ProgressBar meter;
    private TextView preview;
    private String previous, correctionSource, learned;
    private EditText preference;
    private TextView latest;
    private Button undoLearn;
    private CheckBox learning;
    private Comparison comparison;
    private Connections connections;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        session = new Session(this, this, false);
        Design window = new Design(this, 0, PAPER);
        scroll = new ScrollView(this);
        window.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        page = new Design(this, 14, PAPER);
        scroll.addView(page);

        Design dock = window.add(new Design(this, 12, -1), 0);
        dock.setElevation(dock.px(3));
        window.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        active = dock.title("", 14);
        modes = new SpeechSwitch(page, session, this::quickMode);
        Design mic = page.add(new Design(this, 16, -1), 18);
        LinearLayout row = dock.row();
        record = dock.button(row, "开始听写", true, this::listen);
        cancel = dock.button(row, "取消", false, () -> {
            comparison.clear();
            session.cancel();
        });
        // Changing feedback below the main action never moves the stop target.
        status = dock.title("", 16);
        meter = dock.level();
        preview = dock.preview();
        comparison = new Comparison(mic, false, value -> {
            result(value);
            state("已应用选择", 0);
        });
        mic.title("LocalScribe  ·  不保存录音和转录历史", 14);
        output = mic.field("转录结果可编辑", 4);
        output.setFilters(new android.text.InputFilter[0]);
        output.setOnFocusChangeListener((v, focused) -> {
            if (!focused && !session.busy()) learnEdit();
        });
        latest = mic.title("", 14);
        latest.setSaveEnabled(false);
        undoLearn = mic.button(mic.row(), "撤销本次学习", false, this::undoLearning);
        clearLearned();
        row = mic.row();
        mic.button(row, "撤销替换", false, () -> {
            if (session.busy()) return;
            if (comparison.pending()) return;
            correctionSource = null;
            if (previous != null) output.setText(previous);
            previous = null;
        });
        mic.button(row, "清空", false, () -> {
            session.cancel();
            previous = null;
            comparison.clear();
            correctionSource = null;
            output.setText("");
            prompt.setText("");
            state("已清空", 0);
        });

        center = page.add(new Design(this, 14, -1), 10);
        center.title("本机模型", 19);
        welcome = center.title("首次使用建议 Whisper Base Q5，约 60 MB。点下载，在浏览器保存文件后返回校验导入。已有模型可直接导入。", 14);
        buildCatalog(center);
        if (!session.has(ASR) && !session.has(SpeechModel.X160.slot)) {
            page.removeView(center);
            page.addView(center, 1);
        }
        config = page.add(new Design(this, 16, -1), 14);
        config.title("自选模型与听写设置", 19);
        models = config.title("", 14);
        row = config.row();
        voice = center.button(center.row(), "导入已有 .bin 或 .lsasr", false, () -> choose(1));
        editor = config.button(row, "导入 .gguf", false, () -> choose(2));
        config.title("语音模型可导入 .bin 和 .lsasr，文字改写导入 .gguf。经典、X-ASR 和两种校对模型分别保留。导入后替换同一栏的旧模型。", 13);
        config.title("请在电脑的项目根目录运行下列命令，依次导入需要的 .lsasr。要使用 480 ms 的版本，请将 x-asr-160 替换为 x-asr-480。", 13);
        config.title("python3 models/download.py x-asr-160", 13).setTextIsSelectable(true);
        config.title("需要均衡或精准时，再下载对应的校对包。", 13);
        config.title("python3 models/download.py qwen3-asr-0.6b", 13).setTextIsSelectable(true);
        config.title("python3 models/download.py qwen3-asr-1.7b", 13).setTextIsSelectable(true);
        config.button(config.row(), "在浏览器查看设备选型指南", false, () -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(
                        "https://github.com/Banezzz/LocalScribe/blob/main/docs/hardware.md"))
                        .addCategory(Intent.CATEGORY_BROWSABLE));
            } catch (ActivityNotFoundException ex) {
                Toast.makeText(this, "未找到浏览器，请查阅项目 docs/hardware.md", Toast.LENGTH_LONG).show();
            }
        });
        config.title("在电脑的项目根目录运行 python3 models/download.py sensevoice-int8 或 python3 models/download.py paraformer-int8，再导入生成的 .lsasr。", 13);
        CheckBox previewSetting = config.add(new CheckBox(this), 10);
        previewSetting.setText("主应用和键盘中显示本机实时预览");
        previewSetting.setChecked(session.prefs.getBoolean("preview", true));
        previewSetting.setOnCheckedChangeListener((control, checked) ->
                session.prefs.edit().putBoolean("preview", checked).apply());
        CheckBox warm = config.add(new CheckBox(this), 10);
        warm.setText("内存充足时在本机保留模型权重");
        warm.setChecked(session.prefs.getBoolean("warm", false));
        warm.setOnCheckedChangeListener((control, checked) -> {
            session.prefs.edit().putBoolean("warm", checked).apply();
            if (!checked) Session.releaseWeights();
        });
        config.title("语音识别方案", 17);
        config.title("主应用和键盘共用此选择，独立于文字改写。极速、均衡和精准支持中英和自动检测，不支持语音直接译英。", 13);
        recognition = picker(config, Recognition.labels(), session.recognition().ordinal());
        config.title("可用内存建议 · 极速 0.8 GB，均衡 3 GB，精准 4.5 GB，另需系统保留空间。低内存设备建议经典方案的 Base Q5 或 Paraformer。", 13);
        language = picker(config, new String[]{"自动检测", "中文", "英语", "日语", "韩语", "法语", "德语", "西班牙语"},
                session.prefs.getInt("language", 0));
        mode = picker(config, MODES, session.prefs.getInt("mode", 1));
        applyRecognition = config.button(config.row(), "应用识别方案、语言和格式", true, this::saveRecognition);
        config.title("词典和短语默认保存在本机。整句匹配的短语直接展开，不交给改写模型。", 14);
        terms = config.field("每行一词，或 错写=>正确\n::问候=>您好！\\n很高兴见到您。", 3);
        config.button(config.row(), "添加开发与金融术语", false, () -> {
            try (java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(getAssets().open("professional.txt"), UTF_8))) {
                String current = terms.getText().toString();
                java.util.Set<String> known = new java.util.HashSet<>(java.util.Arrays.asList(current.split("\\r?\\n")));
                StringBuilder update = new StringBuilder(current);
                String term;
                while ((term = reader.readLine()) != null) {
                    if (term.trim().isEmpty() || !known.add(term)) continue;
                    if (update.length() > 0) update.append('\n');
                    update.append(term);
                }
                if (update.toString().getBytes(UTF_8).length > 32768) {
                    Toast.makeText(this, "词典空间不足", Toast.LENGTH_SHORT).show();
                    return;
                }
                terms.setText(update.toString());
                Toast.makeText(this, "请确认并保存词典后使用", Toast.LENGTH_SHORT).show();
            } catch (java.io.IOException e) {
                Toast.makeText(this, "无法载入术语表", Toast.LENGTH_SHORT).show();
            }
        });
        terms.setText(session.prefs.getString("terms", ""));
        preference = config.field("改写风格，例如保留技术名词、使用短句", 2);
        preference.setText(session.prefs.getString("style", ""));
        config.title("词典最多 32768 字节，风格最多 512 字节。使用自托管改写时，风格会随指令一起发送。", 13);
        learning = config.add(new CheckBox(this), 10);
        learning.setText("从主应用中的手动纠错学习单条词典规则");
        learning.setChecked(session.prefs.getBoolean("learning", false));
        learning.setOnCheckedChangeListener((v, checked) -> {
            correctionSource = null;
            session.prefs.edit().putBoolean("learning", checked).apply();
        });
        config.title("离开编辑框或下次听写时，仅将匹配的纠错规则加入本机词典，可在结果下方撤销。关闭后停止学习。", 13);
        config.button(config.row(), "保存词典和风格", true, () -> {
            String dictionary = terms.getText().toString();
            String style = preference.getText().toString().trim();
            if (!validPersonal(dictionary, style)) {
                Toast.makeText(this, "词典或风格超长，或含无效字符", Toast.LENGTH_LONG).show();
                return;
            }
            session.prefs.edit().putString("style", style).putString("terms", dictionary).apply();
            preference.setText(style);
            Toast.makeText(this, "已应用到听写和键盘", Toast.LENGTH_SHORT).show();
        });

        config.button(config.row(), "清除本机词典和短语", false, () ->
                new android.app.AlertDialog.Builder(this).setTitle("清除所有已保存的词典和短语？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("清除", (dialog, button) -> {
                            session.prefs.edit().remove("terms").apply();
                            clearLearned();
                            correctionSource = null;
                            terms.setText("");
                        }).show());

        Design auto = page.add(new Design(this, 16, -1), 14);
        auto.title("录音后自动优化", 19);
        auto.title("应用于主应用和语音键盘。数字、否定或链接变化时会先提示核对。", 14);
        engine = picker(auto, Transport.AVAILABLE
                ? new String[]{"仅转录", "本机 GGUF", "自托管"}
                : new String[]{"仅转录", "本机 GGUF"}, session.engine());
        preset = picker(auto, PRESETS, session.prefs.getInt("preset", 1) - 1);
        custom = auto.field("选择自定义指令时填写，保存在本机", 2);
        custom.setText(session.prefs.getString("custom", ""));
        if (Transport.AVAILABLE) {
            Design host = auto.add(new Design(this, 12, FOAM), 8);
            host.title("自托管会向下方服务发送每次转写文字、所选指令和风格。音频留在本机。连接设置仅在当前进程有效。", 14);
            endpoint = host.field("https://…/v1/chat/completions", 1);
            remoteModel = host.field("模型名", 1);
            token = host.field("可选 Bearer 凭据，仅驻留内存", 1);
            token.setSingleLine(true);
            token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            Target current = session.target();
            if (current != null) {
                endpoint.setText(current.endpoint);
                remoteModel.setText(current.model);
                token.setText(current.token);
            }
            TextWatcher revoke = new TextWatcher() {
                public void beforeTextChanged(CharSequence value, int a, int b, int c) {}
                public void afterTextChanged(Editable value) {}
                public void onTextChanged(CharSequence value, int a, int b, int c) { revokeRemote(); }
            };
            endpoint.addTextChangedListener(revoke);
            remoteModel.addTextChangedListener(revoke);
            token.addTextChangedListener(revoke);
            host.setVisibility(session.engine() == 2 ? View.VISIBLE : View.GONE);
            engine.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                public void onNothingSelected(AdapterView<?> parent) {}
                public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
                    if (position != 2) revokeRemote();
                    host.setVisibility(position == 2 ? View.VISIBLE : View.GONE);
                }
            });
        }
        auto.button(auto.row(), "应用自动优化设置", true, this::saveEngine);

        Design edit = page.add(new Design(this, 16, -1), 14);
        edit.title("手动改写 · 本机 GGUF", 19);
        edit.title("生成内容仅填入上方编辑框，请检查后使用。", 14);
        prompt = edit.field("例如，翻译成日语或整理成会议纪要", 2);
        edit.button(edit.row(), "处理当前文字", true, () -> {
            scroll.smoothScrollTo(0, 0);
            learnEdit();
            if (comparison.pending()) {
                state("请先核对上次结果，再进行改写", 0);
                return;
            }
            session.edit(output.getText().toString(), prompt.getText().toString());
        });

        Design keys = page.add(new Design(this, 16, -1), 14);
        keys.title("语音键盘", 19);
        keys.title("滑动键盘上方的预设栏即可切换。选择仅转录会停用键盘自托管，需在此重新应用自动优化设置才能恢复。", 14);
        keys.title("授权麦克风并启用 LocalScribe。停止后自动输入，需核对的结果请在 30 秒内选择。", 14);
        row = keys.row();
        keys.button(row, "麦克风", false, this::authorize);
        keys.button(row, "启用键盘", false,
                () -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        keys.button(row, "切换键盘", false, () ->
                getSystemService(InputMethodManager.class).showInputMethodPicker());

        connections = new Connections(this, page, session);
        String issue = session.recognition().missing(session);
        state(issue == null ? "准备就绪" : issue, 0);
        setContentView(window);
    }

    static boolean validPersonal(String dictionary, String style) {
        return dictionary.indexOf(0) < 0 && style.indexOf(0) < 0
                && dictionary.getBytes(UTF_8).length <= 32768 && style.getBytes(UTF_8).length <= 512;
    }

    void applyPersonal(String dictionary, String style) {
        session.prefs.edit().putString("terms", dictionary).putString("style", style).apply();
        terms.setText(dictionary);
        preference.setText(style);
        clearLearned();
        correctionSource = null;
    }

    @Override protected void onDestroy() {
        if (connections != null) connections.close();
        super.onDestroy();
    }

    private void clearLearned() {
        learned = null;
        latest.setText("");
        latest.setVisibility(View.GONE);
        undoLearn.setVisibility(View.GONE);
    }

    private void learnEdit() {
        if (correctionSource == null || !learning.isChecked() || session.busy()) return;
        String after = output.getText().toString();
        String before = correctionSource;
        if (after.equals(before)) return;
        correctionSource = null;
        String dictionary = session.prefs.getString("terms", "");
        // Never overwrite pending unsaved dictionary edits or persist a full draft.
        if (!dictionary.contentEquals(terms.getText()) || before.indexOf(0) >= 0
                || after.indexOf(0) >= 0 || before.length() > 32768 || after.length() > 32768) return;
        byte[] result = Session.correction(before.getBytes(UTF_8), after.getBytes(UTF_8));
        if (result[0] != 0 || result.length == 1) return;
        String rule = new String(result, 1, result.length - 1, UTF_8);
        if (rule.contains("\n") || !rule.contains("=>")
                || java.util.Arrays.asList(dictionary.split("\n")).contains(rule)) return;
        String updated = dictionary + (dictionary.isEmpty() ? "" : "\n") + rule;
        if (!validPersonal(updated, "")) return;
        session.prefs.edit().putString("terms", updated).apply();
        terms.setText(updated);
        learned = rule;
        latest.setText("已加入词典  ·  " + rule);
        latest.setVisibility(View.VISIBLE);
        undoLearn.setVisibility(View.VISIBLE);
    }

    private void undoLearning() {
        String dictionary = session.prefs.getString("terms", "");
        if (learned == null) return;
        if (!dictionary.contentEquals(terms.getText())) {
            Toast.makeText(this, "请先保存词典修改", Toast.LENGTH_SHORT).show();
            return;
        }
        java.util.List<String> rules = new java.util.ArrayList<>(
                java.util.Arrays.asList(dictionary.split("\n", -1)));
        if (rules.remove(learned)) {
            String updated = String.join("\n", rules);
            session.prefs.edit().putString("terms", updated).apply();
            terms.setText(updated);
        }
        clearLearned();
    }

    private void buildCatalog(Design panel) {
        try {
            catalog = CatalogItem.load(getAssets());
        } catch (java.io.IOException | org.json.JSONException ex) {
            panel.title("内置清单不可用，可在下方手动导入", 14);
            return;
        }
        String id = session.has(ASR) ? session.prefs.getString("catalogSelection", "base-q5_1") : "base-q5_1";
        int selected = 0;
        String[] names = new String[catalog.length];
        for (int i = 0; i < catalog.length; i++) {
            if (id.equals(catalog[i].id)) selected = i;
            names[i] = catalog[i].name;
        }
        pickModel = picker(panel, names, selected);
        TextView details = panel.title(catalog[selected].description(), 15);
        pickModel.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(AdapterView<?> parent) {}
            public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
                CatalogItem item = catalog[position];
                details.setText(item.description());
                session.prefs.edit().putString("catalogSelection", item.id).apply();
            }
        });
        LinearLayout row = panel.row();
        browser = panel.button(row, "1  下载", false, () -> {
            CatalogItem item = catalog[pickModel.getSelectedItemPosition()];
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, item.uri)
                        .addCategory(Intent.CATEGORY_BROWSABLE));
            } catch (ActivityNotFoundException ex) {
                Toast.makeText(this, "未找到支持下载的浏览器", Toast.LENGTH_LONG).show();
            }
        });
        verify = panel.button(row, "2  校验导入", false,
                () -> choose(CATALOG_REQUEST + pickModel.getSelectedItemPosition()));
        panel.title("浏览器将访问 Hugging Face。下载后返回，选择对应文件导入。大小和 SHA-256 匹配后才会替换同类模型。", 13);
    }

    private void revokeRemote() {
        if (session.target() == null) return;
        session.cancel();
        session.configure(null, 0, session.prefs.getInt("preset", 1),
                session.prefs.getString("custom", ""));
        state("自托管已停用，应用设置后重新启用", 0);
    }

    private void quickMode(Recognition next) {
        String issue = session.switchTo(next);
        if (issue != null) {
            state(issue, 0);
            scroll.smoothScrollTo(0, next == Recognition.CLASSIC ? center.getTop() : config.getTop());
            return;
        }
        recognition.setSelection(next.ordinal());
        state("下次听写使用" + next.label, 0);
    }

    private void saveRecognition() {
        if (session.busy()) return;
        Recognition next = Recognition.values()[recognition.getSelectedItemPosition()];
        int lang = language.getSelectedItemPosition();
        int format = mode.getSelectedItemPosition();
        String issue = next.unsupported(LANG[lang], format);
        if (issue == null) issue = next.missing(session);
        if (issue != null) {
            Toast.makeText(this, issue, Toast.LENGTH_LONG).show();
            state("未更换识别方案  ·  " + issue, 0);
            return;
        }
        Recognition old = session.recognition();
        session.prefs.edit().putString("recognition", next.name()).putInt("language", lang)
                .putInt("mode", format).apply();
        if (old != next) Session.releaseWeights();
        state("主应用和键盘已切换至" + next.label, 0);
    }

    private void saveEngine() {
        int selected = engine.getSelectedItemPosition();
        int number = preset.getSelectedItemPosition() + 1;
        String instruction = custom.getText().toString().trim();
        String error = null;
        Target remote = null;
        if (session.busy()) error = "请先停止当前任务";
        else if (selected == 1 && !session.has(LLM)) error = "请先导入 GGUF 模型";
        else if (selected != 0 && number == 7 && instruction.isEmpty()) error = "请填写自定义指令";
        else if (Transport.AVAILABLE && selected == 2) {
            remote = new Target(endpoint.getText().toString().trim(),
                    remoteModel.getText().toString().trim(), token.getText().toString().trim());
            if (!Transport.valid(remote)) error = "请检查 HTTPS 地址、模型名和凭据";
        }
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
            return;
        }
        if (remote == null && token != null) token.setText("");
        session.configure(remote, selected, number, instruction);
        state("已应用", 0);
        Toast.makeText(this, session.processing(), Toast.LENGTH_SHORT).show();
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
        if (code != RESULT_OK || intent == null || intent.getData() == null) return;
        int index = request - CATALOG_REQUEST;
        if (request == 1 || request == 2) {
            session.install(intent.getData(), request == 1 ? ASR : LLM, null);
        } else if (catalog != null && index >= 0 && index < catalog.length) {
            CatalogItem item = catalog[index];
            session.install(intent.getData(), item.slot, item);
        }
    }

    private void authorize() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "麦克风已授权", Toast.LENGTH_SHORT).show();
            return;
        }
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 3);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code != 3) return;
        boolean allowed = grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED;
        String note = allowed ? "麦克风已授权，请点击开始听写" : "请在系统设置的应用权限中允许麦克风";
        state(note, 0);
        Toast.makeText(this, note, Toast.LENGTH_LONG).show();
    }

    private void listen() {
        if (!session.busy() && session.recognition().missing(session) != null) {
            quickMode(session.recognition());
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            authorize();
        else {
            if (!session.busy()) {
                learnEdit();
                scroll.smoothScrollTo(0, 0);
            }
            session.toggle();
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
        if (session.busy()) comparison.clear();
        status.setText(label);
        active.setText(session.processing());

        meter.setProgress(level);
        record.setKeepScreenOn(session.recording());
        boolean review = comparison.pending();
        boolean need = session.recognition().missing(session) != null;
        boolean installed = session.has(ASR) || session.has(SpeechModel.X160.slot);
        if (installed && page.indexOfChild(center) == 1) {
            page.removeView(center);
            page.addView(center, 2);
            scroll.post(() -> scroll.scrollTo(0, 0));
        }
        welcome.setVisibility(installed ? View.GONE : View.VISIBLE);
        Design.controls(record, cancel, status, meter, session, review, true,
                need ? "获取语音模型" : "开始听写",
                session.recognition().verifier == null ? "停止并转录" : "停止并校对");
        modes.update(review);
        voice.setEnabled(!session.busy());
        editor.setEnabled(!session.busy());
        applyRecognition.setEnabled(!session.busy());
        recognition.setEnabled(!session.busy());
        language.setEnabled(!session.busy());
        mode.setEnabled(!session.busy());
        output.setEnabled(!session.busy());
        if (pickModel != null) {
            pickModel.setEnabled(!session.busy());
            browser.setEnabled(!session.busy());
            verify.setEnabled(!session.busy());
        }
        models.setText("经典  ·  " + session.modelName(ASR)
                + "\n实时  ·  " + session.modelName(SpeechModel.X160.slot)
                + "\n校对 0.6B  ·  " + session.modelName(SpeechModel.SMALL.slot)
                + "\n校对 1.7B  ·  " + session.modelName(SpeechModel.LARGE.slot)
                + "\n文字改写  ·  " + session.modelName(LLM));
    }

    @Override public void editorInstalled() { engine.setSelection(session.engine()); }

    @Override public void draft(String text) {
        previous = null;
        output.setText(text);
        correctionSource = learning.isChecked() ? text : null;
    }

    @Override public void compare(String source, String candidate, String reason, boolean speech) {
        draft(source);
        comparison.show(source, candidate, speech);
        state(reason, 0);
        scroll.post(() -> scroll.smoothScrollTo(0, 0));
    }

    @Override public void result(String text) {
        comparison.clear();
        previous = output.getText().toString();
        output.setText(text);
        correctionSource = learning.isChecked() ? text : null;
    }

    @Override protected void onResume() {
        super.onResume();
        if (!session.busy() && !comparison.pending()) {
            recognition.setSelection(session.recognition().ordinal());
            state(status.getText().toString(), meter.getProgress());
        }
    }

    @Override protected void onPause() {
        if (session.busy()) session.cancel();
        super.onPause();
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
