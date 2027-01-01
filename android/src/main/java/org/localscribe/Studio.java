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
import static org.localscribe.StudioLayout.*;

public final class Studio extends Activity implements Session.Display {
    private Session session;
    private Button record, cancel, voice, editor;
    private SpeechSwitch modes;
    private VoicePanel speaker;
    private boolean voicePermissionPending, voiceInterrupted, resumed;
    private StudioLayout shell;
    private Design center, config, setup, keyboardTest;
    private TextView welcome, latency, keyboardState;
    private final TextView[] steps = new TextView[3];
    private Button retry, copy, undo, clear, authorizeStep, keyboardButton, runEdit;
    private EditText testField;
    private boolean starterTried, hadPermissionRequest, interrupted;
    private boolean triedVoice;
    private static final int SEPARATOR_REQUEST = 3;
    private static final int CATALOG_REQUEST = 100;
    private CatalogItem[] catalog;
    private AdvancedModels advanced;
    private Design packs;
    private Spinner pickModel;
    private Button browser, verify;
    private EditText output, terms, prompt;
    private Spinner recognition, language, mode, engine, preset;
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
        if (android.os.Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        starterTried = saved != null && saved.getBoolean("starterTried");
        triedVoice = saved != null && saved.getBoolean("triedVoice");
        voiceInterrupted = saved != null && saved.getBoolean("voiceInterrupted");
        shell = new StudioLayout(this, this::navigate);
        hadPermissionRequest = session.prefs.getBoolean("micRequested", false);
        buildHome(shell.pages[HOME], shell.dock);
        buildModels(shell.pages[MODELS]);
        buildSettings(shell.pages[SETTINGS]);
        refreshAccess();
        state(initialStatus(), 0);
        setContentView(shell.window);
        if (saved != null) navigate(saved.getInt("section", HOME));
    }

    private void buildHome(Design page, Design dock) {
        active = dock.title("", 14);
        active.setSingleLine(true);
        active.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        modes = new SpeechSwitch(page, session, this::quickMode);
        speaker = new VoicePanel(this, session, page, shell.pages[SETTINGS], () -> {
            if (locked()) return;
            navigate(SETTINGS);
            shell.top();
        }, this::beginVoice);
        setup = page.add(new Design(this, 14, -1), 12);
        setup.title("第一次听写", 19);
        LinearLayout progress = setup.row();
        for (int i = 0; i < steps.length; ++i) {
            TextView step = steps[i] = new TextView(this);
            step.setGravity(Gravity.CENTER);
            step.setTextSize(14);
            step.setPadding(0, setup.px(7), 0, setup.px(7));
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) slot.leftMargin = setup.px(5);
            progress.addView(step, slot);
        }
        setup.title("试说「明天下午三点开会」，再点停止。键盘可以稍后设置。", 14);
        authorizeStep = setup.button(setup.row(), "允许麦克风", false, this::authorize);
        Design mic = page.add(new Design(this, 16, -1), 12);
        LinearLayout row = dock.row();
        record = dock.button(row, "开始听写", true, this::listen);
        record.setTextSize(18);
        record.setMinimumHeight(dock.px(56));
        row.setGravity(Gravity.CENTER_VERTICAL);
        // Keep the entire button as the stop target, including the right edge.
        LinearLayout feedback = dock.add(new LinearLayout(this), 6);
        feedback.setGravity(Gravity.CENTER_VERTICAL);
        status = new TextView(this);
        status.setTextSize(15);
        status.setMaxLines(3);
        feedback.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        cancel = dock.button(feedback, "取消", false, this::cancelTask);
        cancel.setLayoutParams(new LinearLayout.LayoutParams(dock.px(78), -2));
        meter = dock.level();
        preview = dock.preview();
        comparison = new Comparison(mic, false, value -> {
            result(value);
            state("已应用选择", 0);
        });
        latency = mic.title("听写结果", 17);
        output = mic.field("听写内容会显示在这里，可直接修改", 3);
        output.setMaxLines(12);
        output.setFilters(new android.text.InputFilter[0]);
        output.setOnFocusChangeListener((v, focused) -> {
            if (!focused && !session.busy()) learnEdit();
        });
        latest = mic.title("", 14);
        latest.setSaveEnabled(false);
        undoLearn = mic.button(mic.row(), "撤销本次学习", false, this::undoLearning);
        clearLearned();
        row = mic.row();
        copy = mic.button(row, "复制", false, this::copyResult);
        undo = mic.button(row, "撤销", false, () -> {
            if (session.busy()) return;
            if (comparison.pending()) return;
            correctionSource = null;
            if (previous != null) output.setText(previous);
            previous = null;
            state("已撤销替换", 0);
        });
        clear = mic.button(row, "清空", false, () -> {
            if (locked()) return;
            previous = null;
            comparison.clear();
            correctionSource = null;
            output.setText("");
            prompt.setText("");
            latency.setText("听写结果");
            state("已清空", 0);
        });

        output.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence value, int a, int b, int c) {}
            public void afterTextChanged(Editable value) { refreshActions(); }
            public void onTextChanged(CharSequence value, int a, int b, int c) {}
        });
        keyboardTest = page.add(new Design(this, 14, -1), 12);
        keyboardTest.title("试用输入法", 18);
        keyboardState = keyboardTest.title("", 14);
        testField = keyboardTest.field("在这里试输入，文字仅留在本页", 2);
        testField.setMaxLines(5);
        // Ordinary, non-sensitive test input. Private fields keep the stronger IME hint.
        testField.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NONE);
        testField.setHint("在这里试试拼音、英文或听写，请勿输入敏感内容");
        row = keyboardTest.row();
        keyboardButton = keyboardTest.button(row, "启用键盘", false, this::openKeyboard);
        keyboardTest.button(row, "清空试写", false, () -> testField.setText(""));
        Design edit = page.add(new Design(this, 16, -1), 14);
        edit.title("手动改写 · 本机 GGUF", 19);
        edit.title("生成内容仅填入上方编辑框，请检查后使用。", 14);
        prompt = edit.field("例如，翻译成日语或整理成会议纪要", 2);
        runEdit = edit.button(edit.row(), "处理当前文字", true, () -> {
            shell.top();
            learnEdit();
            if (comparison.pending()) {
                state("请先核对上次结果，再进行改写", 0);
                return;
            }
            session.edit(output.getText().toString(), prompt.getText().toString());
        });

    }

    private void buildModels(Design page) {
        Design installed = page.add(new Design(this, 14, -1), 0);
        installed.title("已安装", 19);
        models = installed.title("", 15);
        retry = installed.button(installed.row(), "安装内置听写模型", true, this::installStarter);
        center = page.add(new Design(this, 14, -1), 12);
        center.title("下载与导入", 19);
        welcome = center.title("轻量推荐 Whisper Base Q5，约 60 MB。", 14);
        buildCatalog(center);
        LinearLayout row = center.row();
        voice = center.button(row, "导入语音", false, () -> choose(1));
        editor = center.button(row, "导入改写", false, () -> choose(2));
        center.title("语音支持 .bin 和 .lsasr，文字改写支持 .gguf。导入后会替换同一栏的旧模型。", 13);
        packs = page.add(new Design(this, 14, -1), 12);
        advanced = new AdvancedModels(this, packs, session);
        center.button(center.row(), "在浏览器查看选型指南", false, () -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(
                        "https://github.com/Banezzz/LocalScribe/blob/main/docs/hardware.md"))
                        .addCategory(Intent.CATEGORY_BROWSABLE));
            } catch (ActivityNotFoundException ex) {
                Toast.makeText(this, "未找到浏览器", Toast.LENGTH_LONG).show();
            }
        });
    }

    private void buildSettings(Design page) {
        config = page.add(new Design(this, 14, -1), 12);
        config.title("听写设置", 19);
        CheckBox previewSetting = config.add(new CheckBox(this), 10);
        previewSetting.setText("主应用和键盘中显示本机实时预览");
        previewSetting.setChecked(session.prefs.getBoolean("preview", true));
        previewSetting.setOnCheckedChangeListener((control, checked) ->
                session.prefs.edit().putBoolean("preview", checked).apply());
        CheckBox warm = config.add(new CheckBox(this), 10);
        warm.setText("内存充足时保留经典或极速模型，减少下次等待");
        warm.setChecked(session.prefs.getBoolean("warm", false));
        warm.setOnCheckedChangeListener((control, checked) -> {
            session.prefs.edit().putBoolean("warm", checked).apply();
            if (!checked) Session.releaseWeights();
        });
        config.title("语音识别方案", 17);
        config.title("主应用和键盘共用此选择，独立于文字改写。极速、均衡和精准支持中英和自动检测，不支持语音直接译英。", 13);
        recognition = picker(config, new String[]{"经典 · 多语言", "极速 · X-ASR", "均衡 · Qwen 0.6B", "精准 · Qwen 1.7B"}, session.recognition().ordinal());
        config.title("可用内存建议 · 极速 0.8 GB，均衡 3 GB，精准 4.5 GB，另需系统保留空间。低内存设备建议经典方案的 Base Q5 或 Paraformer。", 13);
        language = picker(config, new String[]{"自动检测", "中文", "英语", "日语", "韩语", "法语", "德语", "西班牙语"},
                session.prefs.getInt("language", 0));
        mode = picker(config, MODES, session.prefs.getInt("mode", 1));
        applyRecognition = config.button(config.row(), "应用识别方案、语言和格式", true, this::saveRecognition);
        buildDictionary(page.add(new Design(this, 14, -1), 12));
        buildEditor(page);
        connections = new Connections(this, page, session);
    }

    private void buildDictionary(Design config) {
        config.title("个人词典与风格", 19);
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

    }

    private void buildEditor(Design page) {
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
        if (speaker != null) speaker.leave();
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
        browser = panel.button(row, ModelFetch.available() ? "下载并安装" : "1  下载", false, () -> {
            CatalogItem item = catalog[pickModel.getSelectedItemPosition()];
            if (ModelFetch.available()) {
                AdvancedModels.confirm(this, item.name, "Hugging Face", () -> session.download(item));
                return;
            }
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, item.uri)
                        .addCategory(Intent.CATEGORY_BROWSABLE));
            } catch (ActivityNotFoundException ex) {
                Toast.makeText(this, "未找到支持下载的浏览器", Toast.LENGTH_LONG).show();
            }
        });
        verify = panel.button(row, ModelFetch.available() ? "校验导入" : "2  校验导入", false,
                () -> choose(CATALOG_REQUEST + pickModel.getSelectedItemPosition()));
        panel.title(ModelFetch.available() ? "从 Hugging Face 下载并校验，或选择已下载的文件。"
                : "浏览器将访问 Hugging Face。下载后返回校验导入。", 13);
    }

    private void revokeRemote() {
        if (session.target() == null) return;
        session.cancel();
        session.configure(null, 0, session.prefs.getInt("preset", 1),
                session.prefs.getString("custom", ""));
        state("自托管已停用，应用设置后重新启用", 0);
    }

    private void quickMode(Recognition next) {
        if (locked()) return;
        String issue = session.switchTo(next);
        if (issue != null) {
            boolean missing = next.missing(session) != null;
            navigate(missing ? MODELS : SETTINGS);
            state(issue, 0);
            if (missing && next != Recognition.CLASSIC) {
                advanced.select(next);
                shell.reveal(packs);
            } else if (missing && !canUseStarter()) shell.reveal(center);
            return;
        }
        recognition.setSelection(next.ordinal());
        state("下次听写使用" + next.label, 0);
    }

    private void saveRecognition() {
        if (locked()) return;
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
        if (locked()) error = "请先停止当前任务";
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

    void chooseSeparator() { choose(SEPARATOR_REQUEST); }

    private void choose(int request) {
        if (locked()) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .setType("*/*");
        try { startActivityForResult(picker, request); }
        catch (ActivityNotFoundException | SecurityException e) {
            state("无法打开系统文件选择器，请检查权限后重试", 0);
        }
    }
    @Override protected void onActivityResult(int request, int code, Intent intent) {
        super.onActivityResult(request, code, intent);
        if (locked()) return;
        if (advanced.onResult(request, code, intent)) return;
        if (code != RESULT_OK || intent == null || intent.getData() == null) return;
        int index = request - CATALOG_REQUEST;
        if (request == SEPARATOR_REQUEST) {
            session.importSeparator(intent.getData());
        } else if (request == 1 || request == 2) {
            starterTried = true;
            session.install(intent.getData(), request == 1 ? ASR : LLM, null);
        } else if (catalog != null && index >= 0 && index < catalog.length) {
            starterTried = true;
            CatalogItem item = catalog[index];
            session.install(intent.getData(), item.slot, item);
        }
    }

    private void beginVoice() {
        if (!resumed || locked()) return;
        hideIme();
        if (!micReady()) {
            voicePermissionPending = true;
            authorize();
            return;
        }
        // Opening the guide does not open the mic. Each take requires its own tap.
        voicePermissionPending = false;
        session.beginVoice();
    }

    @Override public void voiceProgress(int peak, int remainingMs) {
        if (resumed) speaker.progress(peak, remainingMs);
    }

    private void authorize() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "麦克风已授权", Toast.LENGTH_SHORT).show();
            return;
        }
        if (hadPermissionRequest && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + getPackageName())));
                return;
            } catch (ActivityNotFoundException ignored) {
                // Some Android variants do not expose a per-app settings screen.
            }
        }
        hadPermissionRequest = true;
        session.prefs.edit().putBoolean("micRequested", true).apply();
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 3);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code != 3 || session.enrolling()) return;
        boolean allowed = grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED;
        if (voicePermissionPending && allowed) {
            if (resumed) beginVoice();
            return;
        }
        voicePermissionPending = false;
        String note = allowed ? "麦克风已授权，请点击开始听写" : "请在系统设置的应用权限中允许麦克风";
        refreshAccess();
        state(note, 0);
        Toast.makeText(this, note, Toast.LENGTH_LONG).show();
    }

    private void listen() {
        if (comparison.pending() || session.enrolling()) return;
        if (!session.busy() && session.recognition().missing(session) != null) {
            if (canUseStarter()) {
                installStarter();
                return;
            }
            quickMode(session.recognition());
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            authorize();
        else {
            if (!session.busy()) {
                learnEdit();
                hideIme();
                shell.top();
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

    private void step(int index, String title, boolean done, boolean current) {
        TextView step = steps[index];
        step.setText((done ? "✓" : Integer.toString(index + 1)) + "  " + title);
        step.setContentDescription(title + (done ? "，完成" : current ? "，当前步骤" : "，待完成"));
        step.setBackground(setup.shape(current ? 0xff10675d : tone(this, done ? FOAM : PAPER), 12));
        step.setTextColor(current ? -1 : tone(this, done ? JADE : MUTE));
    }

    private boolean locked() {
        return session.busy() || session.enrolling() || comparison.pending();
    }

    private boolean micReady() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean canUseStarter() {
        return !session.has(ASR) && !session.has(SpeechModel.X160.slot) && session.hasStarter();
    }

    private void installStarter() {
        if (locked() || !canUseStarter()) return;
        starterTried = true;
        session.installStarter();
    }

    private String initialStatus() {
        if (session.recognition().missing(session) != null) {
            if (canUseStarter()) return starterTried ? "内置模型尚未就绪，请点重试" : "正在准备内置模型";
            return "选择一个语音模型，即可开始本机听写";
        }
        return micReady() ? "准备就绪" : "允许使用麦克风后即可试录";
    }

    private void refreshActions() {
        boolean enabled = !locked() && output.length() != 0;
        copy.setEnabled(enabled);
        undo.setEnabled(!locked() && previous != null);
        clear.setEnabled(!locked() && (output.length() > 0 || prompt.length() > 0));
        runEdit.setEnabled(enabled);
        for (Button b : new Button[]{copy, undo, clear, runEdit})
            b.setAlpha(b.isEnabled() ? 1f : .52f);
    }

    private void copyResult() {
        if (locked() || output.length() == 0) return;
        android.content.ClipData clip = android.content.ClipData.newPlainText(
                "LocalScribe", output.getText().toString());
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true);
        clip.getDescription().setExtras(extras);
        getSystemService(android.content.ClipboardManager.class).setPrimaryClip(clip);
        state("已复制到系统剪贴板", 0);
    }

    private void cancelTask() {
        if (session.enrolling()) {
            speaker.leave();
            return;
        }
        boolean review = comparison.pending();
        comparison.clear();
        session.cancel();
        if (review) state("已放弃建议，保留原文", 0);
    }

    private void hideIme() {
        shell.window.requestFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(
                shell.window.getWindowToken(), 0);
    }

    private void navigate(int section) {
        if (locked()) return;
        hideIme();
        if (section == SETTINGS && shell.index != SETTINGS)
            recognition.setSelection(session.recognition().ordinal());
        if (shell.index == section) shell.top();
        shell.show(section);
        state(initialStatus(), 0);
    }

    @Override public void onBackPressed() {
        if (session.enrolling()) speaker.leave();
        else if (comparison.pending()) {
            shell.top();
            status.announceForAccessibility("请选择一份结果或点放弃");
        } else if (session.busy()) cancelTask();
        else if (shell.index != HOME) navigate(HOME);
        else super.onBackPressed();
    }

    private boolean keyboardEnabled() {
        for (android.view.inputmethod.InputMethodInfo info :
                getSystemService(InputMethodManager.class).getEnabledInputMethodList()) {
            if (getPackageName().equals(info.getPackageName())) return true;
        }
        return false;
    }

    private void refreshAccess() {
        boolean enabled = keyboardEnabled();
        keyboardState.setText(enabled ? "试着输入 nihao，点空格选词。工具栏可切换九键或开始听写。"
                : "在系统里启用 LocalScribe，再回到这里切换键盘。打字无需模型或麦克风。");
        keyboardButton.setText(enabled ? "切换键盘" : "启用键盘");
    }

    private void openKeyboard() {
        if (locked()) return;
        if (!keyboardEnabled()) {
            try {
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
            } catch (ActivityNotFoundException ex) {
                state("请从系统设置中启用 LocalScribe 输入法", 0);
            }
            return;
        }
        testField.requestFocus();
        InputMethodManager manager = getSystemService(InputMethodManager.class);
        manager.showSoftInput(testField, InputMethodManager.SHOW_IMPLICIT);
        manager.showInputMethodPicker();
    }

    @Override public void timing(long millis) {
        latency.setText(millis < 0 ? "听写结果" : "听写结果   ·   停止后 " + millis + " ms");
    }

    @Override public void state(String label, int level) {
        boolean review = comparison.pending();
        boolean need = session.recognition().missing(session) != null;
        boolean home = shell.index == HOME;
        boolean mic = micReady();
        // Keep foreground installs awake, including first launch and voice settings.
        shell.window.setKeepScreenOn(session.busy() && !session.recording());
        shell.lock(locked());
        advanced.setEnabled(!locked());
        shell.dock.setVisibility(home || session.busy() || !label.equals(initialStatus())
                ? View.VISIBLE : View.GONE);
        active.setText(session.processing());
        if (session.hasStarter() && !need && session.engine() == 0) {
            active.setText(session.modelName(session.recognition().preview) + "  ·  " + session.recognition().label
                    + (session.recognition().verifier != null ? "校对" : "") + "  ·  本机");
        }
        if (session.voiceEnabled()) active.setText(session.processing());
        active.setVisibility(home ? View.VISIBLE : View.GONE);
        status.setText(label);
        meter.setProgress(level);
        record.setKeepScreenOn(session.recording());
        String action = need ? (canUseStarter() ? "重试安装" : "选择模型")
                : !mic ? "允许麦克风" : "开始听写";
        Design.controls(record, cancel, status, meter, session, review, !session.enrolling(), action,
                session.recognition().verifier == null ? "停止并转录" : "停止并校对");
        record.setVisibility(home ? View.VISIBLE : View.GONE);
        cancel.setVisibility(locked() ? View.VISIBLE : View.GONE);
        ((View) record.getParent()).setVisibility(home && !review ? View.VISIBLE : View.GONE);
        modes.update(review || session.enrolling());
        speaker.refresh(label, locked());
        setup.setVisibility((!triedVoice || need || !mic) && !locked() ? View.VISIBLE : View.GONE);
        step(0, "模型", !need, need);
        step(1, "麦克风", mic, !need && !mic);
        step(2, "试录", triedVoice, !need && mic);
        authorizeStep.setVisibility(need && !mic ? View.VISIBLE : View.GONE);
        welcome.setVisibility(session.has(ASR) ? View.GONE : View.VISIBLE);
        retry.setVisibility(canUseStarter() ? View.VISIBLE : View.GONE);
        for (View v : new View[]{retry, voice, editor, applyRecognition, recognition, language,
                mode, output, testField, keyboardButton, undoLearn, prompt})
            v.setEnabled(!locked());
        keyboardTest.setVisibility(locked() ? View.GONE : View.VISIBLE);
        refreshActions();
        if (pickModel != null) {
            pickModel.setEnabled(!locked());
            browser.setEnabled(!locked());
            verify.setEnabled(!locked());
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
        shell.top();
    }

    @Override public void result(String text) {
        comparison.clear();
        triedVoice = true;
        setup.setVisibility(View.GONE);
        shell.top();
        previous = output.getText().toString();
        output.setText(text);
        correctionSource = learning.isChecked() ? text : null;
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("starterTried", starterTried);
        out.putBoolean("triedVoice", triedVoice);
        out.putBoolean("voiceInterrupted", voiceInterrupted || session.enrolling());
        out.putInt("section", shell.index);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        refreshAccess();
        if (locked()) return;
        if (voicePermissionPending) {
            voicePermissionPending = false;
            if (micReady()) {
                beginVoice();
                return;
            }
        }
        if (voiceInterrupted) {
            voiceInterrupted = false;
            state("录入已中断，本次样本已清空。点「只听我」重新开始", 0);
            return;
        }
        recognition.setSelection(session.recognition().ordinal());
        if (!starterTried && canUseStarter()) installStarter();
        else state(interrupted ? "离开应用时已取消，请重试" : initialStatus(), 0);
        interrupted = false;
    }

    @Override protected void onPause() {
        resumed = false;
        voiceInterrupted = session.enrolling();
        speaker.leave();
        if (!voiceInterrupted && session.busy()) {
            interrupted = true;
            session.cancel();
        }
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
