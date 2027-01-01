package org.localscribe;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import org.localscribe.StudioIcon.Kind;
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
    private RecorderButton record;
    private Button cancel, voice, editor;
    private LinearLayout controls, actions;
    private KeyboardSetup keyboard;
    private StudioSection voiceSection, classicSection, packSection, recognitionSection, editSection, autoSection;
    private static final String[] LANGUAGES = {"自动检测", "中文", "英语", "日语", "韩语", "法语", "德语", "西班牙语"};
    private VoicePanel speaker;
    private boolean voicePermissionPending, voiceInterrupted, resumed;
    private StudioLayout shell;
    private TextView latency;
    private Button retry, copy, undo, clear, runEdit;
    private boolean starterTried, hadPermissionRequest, interrupted;
    private boolean triedVoice;
    private static final int SEPARATOR_REQUEST = 3;
    private static final int CATALOG_REQUEST = 100;
    private CatalogItem[] catalog;
    private AdvancedModels advanced;
    private Spinner pickModel;
    private Button browser, verify;
    private EditText output, terms, prompt;
    private Spinner recognition, language, mode, engine, preset;
    private Button applyRecognition;
    private EditText custom, endpoint, remoteModel, token;
    private Button active;
    private TextView status;
    private final TextView[] modelNames = new TextView[5];
    private final String[] slots = {SpeechModel.X160.slot, ASR, SpeechModel.SMALL.slot, SpeechModel.LARGE.slot, LLM};
    private ProgressBar meter;
    private TextView preview;
    private Design transcript;
    private String previous, correctionSource, learned;
    private EditText preference;
    private TextView latest;
    private Button undoLearn;
    private CheckBox learning;
    private Comparison comparison;
    private Connections connections;
    private PersonalTransfer transfer;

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
        keyboard.refresh();
        state(initialStatus(), 0);
        setContentView(shell.window);
        if (saved != null) navigate(saved.getInt("section", HOME));
    }

    private void buildHome(Design page, Design dock) {
        record = dock.add(new RecorderButton(this), 0);
        record.setOnClickListener(v -> listen());
        LinearLayout feedback = dock.add(new LinearLayout(this), 4);
        feedback.setGravity(Gravity.CENTER);
        status = new TextView(this);
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER);
        status.setMaxLines(4);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        feedback.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        cancel = dock.button(feedback, "取消", false, this::cancelTask);
        cancel.setLayoutParams(new LinearLayout.LayoutParams(dock.px(72), -2));
        meter = dock.level();
        preview = page.preview();
        preview.setSingleLine(false);
        preview.setMaxLines(6);
        preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
        preview.setPadding(page.px(18), page.px(16), page.px(18), page.px(16));
        preview.setBackground(page.shape(tone(this, -1), 18));
        preview.setTextColor(tone(this, INK));
        preview.setLineSpacing(page.px(4), 1f);
        preview.setTextSize(17);
        controls = page.add(new LinearLayout(this), 0);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        active = page.button(controls, "", false, this::chooseMode);
        active.setCompoundDrawablesRelative(shell.icon(Kind.MODEL, JADE, 18), null,
                shell.icon(Kind.DOWN, MUTE, 16), null);
        active.setCompoundDrawablePadding(page.px(4));
        active.setTextSize(14);
        active.setPadding(page.px(9), 0, page.px(9), 0);
        active.setTextColor(tone(this, INK));
        StudioLayout.selectable(active);
        voiceSection = section(shell.pages[SETTINGS], Kind.VOICE, "只听我", "录入本机声纹");
        speaker = new VoicePanel(this, session, page, controls, voiceSection.body, () -> {
            if (locked()) return;
            navigate(SETTINGS);
            open(voiceSection);
        }, this::beginVoice);
        Design mic = transcript = page.add(new Design(this, 18, -1), 8);
        LinearLayout row;
        comparison = new Comparison(mic, false, value -> {
            result(value);
            state("已应用选择", 0);
        });
        latency = mic.title("听写结果", 17);
        output = mic.field("试说「明天三点开会」", 4);
        output.setBackground(null);
        output.setPadding(0, mic.px(4), 0, mic.px(4));
        output.setTextSize(17);
        output.setMaxLines(12);
        output.setFilters(new android.text.InputFilter[0]);
        output.setOnFocusChangeListener((v, focused) -> {
            if (!focused && !session.busy()) learnEdit();
        });
        latest = mic.title("", 14);
        latest.setSaveEnabled(false);
        undoLearn = mic.button(mic.row(), "撤销本次学习", false, this::undoLearning);
        clearLearned();
        row = actions = mic.row();
        copy = mic.button(row, "复制", false, this::copyResult);
        undo = mic.button(row, "撤销", false, () -> {
            if (session.busy()) return;
            if (comparison.pending()) return;
            correctionSource = null;
            if (previous != null) output.setText(previous);
            previous = null;
            state("已撤销替换", 0);
        });
        clear = mic.button(row, "清空", false, this::confirmClear);

        decorateAction(copy, Kind.COPY);
        decorateAction(undo, Kind.UNDO);
        decorateAction(clear, Kind.DELETE);
        TextWatcher updateActions = new TextWatcher() {
            public void beforeTextChanged(CharSequence value, int a, int b, int c) {}
            public void afterTextChanged(Editable value) { refreshActions(); }
            public void onTextChanged(CharSequence value, int a, int b, int c) {}
        };
        keyboard = new KeyboardSetup(this, shell, this::openKeyboard, () -> navigate(KEYBOARD));
        editSection = section(page, Kind.WAND, "改写文字", "使用本机模型整理或翻译");
        Design edit = editSection.body;
        edit.title("生成结果可编辑或撤销，请核对后再使用。", 14);
        prompt = edit.field("例如，翻译成日语或整理成会议纪要", 2);
        output.addTextChangedListener(updateActions);
        prompt.addTextChangedListener(updateActions);
        runEdit = edit.button(edit.row(), "处理当前文字", true, () -> {
            if (!session.has(LLM)) {
                navigate(MODELS);
                showModel(LLM);
                return;
            }
            hideIme();
            shell.top();
            learnEdit();
            if (comparison.pending()) {
                state("请先核对上次结果，再进行改写", 0);
                return;
            }
            session.edit(output.getText().toString(), prompt.getText().toString());
        });

    }

    private void confirmClear() {
        if (locked()) return;
        new AlertDialog.Builder(this).setTitle("清空草稿和改写指令？")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (dialog, which) -> {
                    if (locked()) return;
                    previous = null;
                    comparison.clear();
                    correctionSource = null;
                    output.setText("");
                    prompt.setText("");
                    latency.setText("听写结果");
                    state("已清空", 0);
                }).show();
    }

    private void decorateAction(Button button, Kind kind) {
        button.setTextSize(14);
        button.setCompoundDrawablesRelative(shell.icon(kind, JADE, 17), null, null, null);
        button.setCompoundDrawablePadding(shell.window.px(3));
        button.setPadding(shell.window.px(9), 0, shell.window.px(6), 0);
    }

    private StudioSection section(Design page, Kind icon, String name, String hint) {
        StudioSection group = new StudioSection(page, icon, name, hint);
        group.whenOpened(shell::reveal);
        return group;
    }

    private void open(StudioSection group) {
        group.expand(true);
        shell.reveal(group.frame);
    }

    private void chooseMode() {
        if (locked()) return;
        Recognition[] choices = Recognition.values();
        String[] options = Recognition.labels();
        for (int i = 0; i < options.length; i++) {
            if (choices[i].missing(session) != null) options[i] += "（需导入）";
        }
        new AlertDialog.Builder(this).setTitle("识别方案")
                .setSingleChoiceItems(options, session.recognition().ordinal(), (dialog, index) -> {
                    dialog.dismiss();
                    quickMode(choices[index]);
                })
                .setNeutralButton("语言与格式", (dialog, which) -> {
                    navigate(SETTINGS);
                    open(recognitionSection);
                })
                .setNegativeButton("取消", null).show();
    }

    private void showModel(String slot) {
        if (locked()) return;
        if (ASR.equals(slot) || LLM.equals(slot)) {
            int selected = pickModel == null ? -1 : pickModel.getSelectedItemPosition();
            if (pickModel != null && (selected < 0 || !slot.equals(catalog[selected].slot))) {
                int match = -1;
                for (int i = 0; i < catalog.length; i++) {
                    if (!slot.equals(catalog[i].slot)) continue;
                    if (match < 0) match = i;
                    if ("base-q5_1".equals(catalog[i].id)) match = i;
                }
                if (match >= 0) pickModel.setSelection(match);
            }
            open(classicSection);
        } else {
            advanced.select(slot.equals(SpeechModel.X160.slot) ? Recognition.FAST :
                    slot.equals(SpeechModel.SMALL.slot) ? Recognition.BALANCED : Recognition.PRECISE);
            open(packSection);
        }
    }

    private void buildModels(Design page) {
        Design installed = page.add(new Design(this, 16, -1), 0);
        installed.title("本机模型", 18);
        String[] names = {"实时听写", "经典听写", "均衡校对", "精准校对", "文字改写"};
        for (int i = 0; i < slots.length; i++) {
            String slot = slots[i];
            LinearLayout item = installed.add(new LinearLayout(this), 0);
            item.setMinimumHeight(installed.px(48));
            item.setFocusable(true);
            item.setOnClickListener(v -> showModel(slot));
            StudioLayout.selectable(item);
            item.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = new TextView(this);
            label.setText(names[i]);
            label.setTextSize(15);
            label.setTextColor(tone(this, INK));
            item.addView(label);
            TextView value = modelNames[i] = new TextView(this);
            value.setTextSize(14);
            value.setCompoundDrawablesRelative(null, null, shell.icon(Kind.NEXT, MUTE, 16), null);
            value.setCompoundDrawablePadding(installed.px(5));
            value.setPadding(installed.px(12), installed.px(3), 0, installed.px(3));
            value.setGravity(Gravity.END);
            item.addView(value, new LinearLayout.LayoutParams(0, -2, 1));
        }
        retry = installed.button(installed.row(), "安装内置听写模型", true, this::installStarter);
        classicSection = section(page, Kind.FILE, "下载与导入", "Whisper 语音模型和本机改写模型");
        Design center = classicSection.body;
        buildCatalog(center);
        center.title("已有模型文件", 17);
        LinearLayout row = center.row();
        voice = center.button(row, "导入语音", false, () -> choose(1));
        editor = center.button(row, "导入改写", false, () -> choose(2));
        center.title("语音支持 .bin 和 .lsasr，文字改写支持 .gguf。导入后会替换同一栏的旧模型。", 13);
        packSection = section(page, Kind.MODEL, "实时与校对模型", "恢复内置模型或导入其他语音模型");
        advanced = new AdvancedModels(this, packSection.body, session);
        page.button(page.row(), "在浏览器查看选型指南", false, () -> {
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
        recognitionSection = section(page, Kind.LANGUAGE, "语言与格式", "");
        Design config = recognitionSection.body;
        CheckBox previewSetting = config.add(new CheckBox(this), 10);
        previewSetting.setText("听写时显示实时预览");
        previewSetting.setChecked(session.prefs.getBoolean("preview", true));
        previewSetting.setOnCheckedChangeListener((control, checked) ->
                session.prefs.edit().putBoolean("preview", checked).apply());
        CheckBox warm = config.add(new CheckBox(this), 10);
        warm.setText("保留模型以加快下次启动（占用内存）");
        warm.setChecked(session.prefs.getBoolean("warm", false));
        warm.setOnCheckedChangeListener((control, checked) -> {
            session.prefs.edit().putBoolean("warm", checked).apply();
            if (!checked) Session.releaseWeights();
        });
        config.title("语音识别方案", 17);
        config.title("主应用和键盘共用此选择，独立于文字改写。极速、均衡和精准支持中英和自动检测，不支持语音直接译英。", 13);
        recognition = picker(config, new String[]{"经典 · 多语言", "极速 · X-ASR", "均衡 · Qwen 0.6B", "精准 · Qwen 1.7B"}, session.recognition().ordinal());
        config.title("可用内存建议 · 极速 0.8 GB，均衡 3 GB，精准 4.5 GB，另需系统保留空间。低内存设备建议经典方案的 Base Q5 或 Paraformer。", 13);
        config.title("口述语言", 15);
        language = picker(config, LANGUAGES,
                session.prefs.getInt("language", 0));
        config.title("文字格式", 15);
        mode = picker(config, MODES, session.prefs.getInt("mode", 1));
        applyRecognition = config.button(config.row(), "应用识别方案、语言和格式", true, this::saveRecognition);
        buildDictionary(section(page, Kind.WORDS, "个人词典与风格", "短语、术语和纠错学习").body);
        buildEditor(page);
        connections = new Connections(this, page, session);
    }

    private void buildDictionary(Design config) {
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
        config.title("词典最多 32768 字节，风格最多 512 字节。", 13);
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

        transfer = new PersonalTransfer(this, config, session.prefs, terms, preference, this::locked);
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
        autoSection = section(page, Kind.WAND, "录音后自动优化", "");
        Design auto = autoSection.body;
        auto.title("应用于主应用和语音键盘。数字、否定或链接变化时会先提示核对。", 14);
        engine = picker(auto, Transport.AVAILABLE
                ? new String[]{"仅转录", "本机 GGUF", "自托管"}
                : new String[]{"仅转录", "本机 GGUF"}, session.engine());
        auto.title("改写预设", 15);
        preset = picker(auto, PRESETS, session.prefs.getInt("preset", 1) - 1);
        custom = auto.field("选择自定义指令时填写，保存在本机", 2);
        custom.setText(session.prefs.getString("custom", ""));
        preset.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(AdapterView<?> parent) {}
            public void onItemSelected(AdapterView<?> parent, View view, int index, long id) {
                custom.setVisibility(index == 6 ? View.VISIBLE : View.GONE);
            }
        });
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
        return PersonalFile.valid(dictionary, style);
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
        browser = panel.button(row, "1  浏览器下载", false, () -> {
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
        panel.title("浏览器将访问 Hugging Face。下载后返回校验导入。", 13);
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
                open(packSection);
            } else if (missing && !canUseStarter()) showModel(ASR);
            else if (!missing) open(recognitionSection);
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
        Spinner spinner = panel.add(new Spinner(this), 4);
        spinner.setMinimumHeight(panel.px(48));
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
        if (transfer.onResult(request, code, intent)) return;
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
        keyboard.refresh();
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
        record.sample(level);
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
        return micReady() ? (triedVoice ? "点按麦克风，再点一次结束" : "点一下开始说话，再点一次停止")
                : "仅在你开始听写时录音";
    }

    private void refreshActions() {
        boolean enabled = !locked() && output.length() != 0;
        copy.setEnabled(enabled);
        undo.setEnabled(!locked() && previous != null);
        clear.setEnabled(!locked() && (output.length() > 0 || prompt.length() > 0));
        boolean hasEditor = session.has(LLM);
        runEdit.setText(hasEditor ? "处理当前文字" : "导入本机改写模型");
        runEdit.setEnabled(enabled || (!locked() && !hasEditor));
        actions.setVisibility(output.length() > 0 || previous != null || prompt.length() > 0 ? View.VISIBLE : View.GONE);
        editSection.frame.setVisibility(!locked() && (output.length() > 0 || prompt.length() > 0)
                ? View.VISIBLE : View.GONE);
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
        if (section == KEYBOARD) keyboard.refresh();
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

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && keyboard != null) keyboard.refresh();
    }

    private void openKeyboard() {
        if (locked()) return;
        if (!keyboard.enabled()) {
            try {
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
            } catch (ActivityNotFoundException ex) {
                state("请从系统设置中启用 LocalScribe 输入法", 0);
            }
            return;
        }
        keyboard.proceed();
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
        shell.update(locked(), home || session.busy() || !label.equals(initialStatus()));
        advanced.setEnabled(!locked());
        String languageLabel = LANGUAGES[session.prefs.getInt("language", 0)];
        String route = session.recognition().label + " · " + languageLabel;
        android.content.res.Configuration size = getResources().getConfiguration();
        boolean narrow = size.screenWidthDp < 350 || size.fontScale > 1.12f;
        active.setText(narrow ? session.recognition().label : route);
        active.setContentDescription("识别方案，" + route + "，" + session.processing());
        active.setEnabled(!locked());
        controls.setVisibility(home && !locked() ? View.VISIBLE : View.GONE);
        keyboard.setLocked(locked());
        recognitionSection.describe(route + " · " + MODES[session.prefs.getInt("mode", 1)]);
        autoSection.describe(session.engine() == 0 ? "仅转录" : session.processing());
        voiceSection.describe(!session.voiceBound() ? "录入三段语音，筛选自己的声音"
                : session.voiceEnabled() ? "已开启声纹筛选" : "已暂停筛选");
        status.setText(label);
        meter.setProgress(level);
        record.setKeepScreenOn(session.recording());
        String action = need ? (canUseStarter() ? "重试安装" : "选择模型")
                : !mic ? "允许麦克风" : "开始听写";
        Design.controls(record, cancel, status, meter, session, review, !session.enrolling(), action,
                session.recognition().verifier == null ? "停止并转录" : "停止并校对");
        record.render(session.recording());
        transcript.setVisibility(session.recording() && output.length() == 0 ? View.GONE : View.VISIBLE);
        record.setVisibility(home && !review && (!session.busy() || session.recording()) ? View.VISIBLE : View.GONE);
        cancel.setVisibility(locked() ? View.VISIBLE : View.GONE);
        status.setTextColor(tone(this, session.recording() ? RED : review ? ALERT : MUTE));
        meter.setVisibility(session.busy() && !session.recording() ? View.VISIBLE : View.GONE);
        speaker.refresh(label, locked());
        retry.setVisibility(canUseStarter() ? View.VISIBLE : View.GONE);
        for (View v : new View[]{retry, voice, editor, applyRecognition, recognition, language,
                mode, output, undoLearn, prompt})
            v.setEnabled(!locked());
        refreshActions();
        if (pickModel != null) {
            pickModel.setEnabled(!locked());
            browser.setEnabled(!locked());
            verify.setEnabled(!locked());
        }
        for (int i = 0; i < slots.length; i++) {
            String slot = slots[i];
            ((View) modelNames[i].getParent()).setEnabled(!locked());
            modelNames[i].setText(session.modelName(slot));
            modelNames[i].setTextColor(tone(this, session.has(slot) ? GOOD : MUTE));
        }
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
        keyboard.refresh();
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
