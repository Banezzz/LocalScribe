package org.localscribe;

import android.Manifest;
import android.app.ActivityManager;
import java.util.concurrent.atomic.AtomicBoolean;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.*;
import java.util.Arrays;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Session {
    static { System.loadLibrary("localscribe"); }
    private static native void warm(boolean enabled);
    private static native void unload();
    private static native int packageKind(byte[] path);
    private static final AtomicBoolean releasing = new AtomicBoolean();

    static void releaseWeights() {
        if (!releasing.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                warm(false);
                unload();
            } finally { releasing.set(false); }
        }, "model-release").start();
    }

    private void updateCachePolicy() {
        ActivityManager manager = app.getSystemService(ActivityManager.class);
        Recognition active = recognition();
        boolean keep = active.verifier == null && prefs.getBoolean("warm", false)
                && !manager.isLowRamDevice();
        if (keep) {
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            long model = new File(app.getNoBackupFilesDir(), active.preview).length();
            long editor = new File(app.getNoBackupFilesDir(), LLM).length();
            long reserve = info.threshold + (768L << 20) + 2 * (model + editor);
            keep = !info.lowMemory && info.availMem > reserve;
        }
        warm(keep && !releasing.get());
    }

    private static native byte[] rewrite(byte[] model, byte[] text, byte[] instruction);

    static native byte[] correction(byte[] before, byte[] after);
    private static native byte[] style(byte[] prompt, byte[] preference);
    private static native byte[] snippet(byte[] dictionary, byte[] text);
    private static native int review(byte[] source, byte[] candidate);
    private static native byte[] simplify(byte[] text);
    private static native byte[] instruction(int preset, byte[] custom);

    static final class Target {
        final String endpoint, model, token;
        Target(String endpoint, String model, String token) {
            this.endpoint = endpoint;
            this.model = model;
            this.token = token;
        }
    }

    // Never persist remote opt-in or credentials across process lifetimes.
    private static volatile Target selected;
    private static volatile long settingsVersion;
    private final Transport transport = new Transport();
    static final String[] PRESETS = {"自然整理", "精简", "工作邮件", "行动清单", "翻译成英文", "翻译成简体中文", "自定义指令"};
    static final String[] LANG = {"auto", "zh", "en", "ja", "ko", "fr", "de", "es"};
    static final String[] MODES = {"原文", "智能清理", "列表", "译成英语"};
    static final String ASR = "voice.bin", LLM = "editor.gguf";
    // Cancelling invalidates delivery, but native inference can still be draining.
    // Reject concurrent requests so a stale mic start can never wait in a queue.
    private static final ExecutorService WORK = new ThreadPoolExecutor(0, 1, 30,
            TimeUnit.SECONDS, new SynchronousQueue<>());
    private void run(Runnable task) {
        try {
            WORK.execute(task);
        } catch (RejectedExecutionException e) {
            busy = recording = false;
            ui.state("上一个任务仍在结束，请稍后再试", 0);
        }
    }
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    interface Display {
        void state(String label, int level);
        void result(String text);
        void partial(String text);
        void meter(String time, int level);
        void compare(String source, String candidate, String reason, boolean speech);
        default boolean acceptsResult() { return true; }
        default void draft(String text) {}
        default void editorInstalled() {}
        default void timing(long millis) {}
        default void voiceProgress(int peak, int remainingMs) {}
    }

    private final Context app;
    private final Display ui;
    private final boolean keyboard;
    final SharedPreferences prefs;
    private volatile long generation;
    private volatile AudioStream currentStream;
    private volatile boolean recording;
    private boolean busy;
    private String ending;
    private long stoppedAt = -1;
    private boolean privateInput;
    private static final String STARTER = "ggml-base-q5_1.bin";
    private static final String FAST_STARTER = "x-asr-160.lsasr";
    private final boolean starterPresent;

    Session(Context context, Display display, boolean keyboard) {
        this.keyboard = keyboard;
        app = context.getApplicationContext();
        prefs = app.getSharedPreferences("preferences", Context.MODE_PRIVATE);
        ui = display;
        profile = new VoiceProfile(app);
        VoiceWeight model;
        try { model = VoiceWeight.load(app, "separate.onnx"); }
        catch (IOException e) { model = null; }
        separator = model;
        boolean present = false;
        if (!keyboard) {
            try {
                String[] assets = app.getAssets().list("");
                present = assets != null && Arrays.asList(assets).containsAll(Arrays.asList(STARTER, FAST_STARTER));
            } catch (IOException ignored) { /* Model import remains available. */ }
        }
        starterPresent = present;
    }

    boolean has(String name) { return new File(app.getNoBackupFilesDir(), name).isFile(); }
    String modelName(String name) {
        return has(name) ? prefs.getString("model." + name, "已导入") : "未导入";
    }
    private byte[] path(String name) {
        return new File(app.getNoBackupFilesDir(), name).getAbsolutePath().getBytes(UTF_8);
    }

    private final VoiceProfile profile;
    final VoiceWeight separator;

    // Older enrollments implicitly opted into separation unless explicitly disabled.
    boolean separationEnabled() {
        return prefs.getBoolean(VoiceEngine.SEPARATION, voiceBound());
    }

    void importSeparator(Uri uri) {
        if (keyboard || busy || enrolling()) return;
        if (separator == null || uri == null || !"content".equals(uri.getScheme())) {
            ui.state("请选择本机的双人分离模型文件", 0);
            return;
        }
        long task = ++generation;
        busy = true;
        ui.state("正在导入双人分离模型…", 0);
        run(() -> {
            try {
                separator.install(() -> app.getContentResolver().openInputStream(uri), this, new ModelPack.Progress() {
                    private int last = -1;
                    @Override public void update(int value) throws IOException {
                        if (task != generation) throw new InterruptedIOException();
                        if (last == value) return;
                        last = value;
                        MAIN.post(() -> {
                            if (task == generation && busy)
                                ui.state(value == 99 ? "正在校验双人分离模型…" : "导入双人分离 · " + value + "%", value);
                        });
                    }
                });
                finish(task, separationEnabled() ? "双人分离模型已就绪" : "已校验导入，可勾选双人分离", null);
            } catch (SecurityException e) {
                finish(task, "无权读取文件，请重新选择本机文件", null);
            } catch (IOException | RuntimeException e) {
                finish(task, e instanceof VoiceGate.Problem ? e.getMessage()
                        : "双人分离导入失败，请检查文件、权限及剩余空间后重试", null);
            }
        });
    }

    private VoiceEnrollment enrollment;

    boolean voiceBound() { return profile.exists() || profile.enabled(); }
    boolean voiceEnabled() { return profile.enabled(); }
    boolean enrolling() { return enrollment != null; }
    int voiceStep() { return enrollment == null ? 0 : enrollment.step(); }

    void beginVoice() {
        if (busy || keyboard || enrolling()) return;
        if (!VoiceEngine.available(app)) {
            ui.state("声纹模型缺失，请检查安装包", 0);
            return;
        }
        if (!voiceBound() && !prefs.contains(VoiceEngine.SEPARATION))
            prefs.edit().putBoolean(VoiceEngine.SEPARATION, false).apply();
        enrollment = new VoiceEnrollment();
        ui.state("准备好后，点下方按钮开始朗读", 0);
    }

    void captureVoice() {
        VoiceEnrollment current = enrollment;
        if (busy || keyboard || current == null) return;
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            finishVoiceSetup();
            ui.state("请先在系统中允许麦克风访问", 0);
            return;
        }
        long task = ++generation;
        busy = true;
        ui.state("请朗读上面的句子", 0);
        run(() -> {
            boolean complete = false;
            String message;
            try {
                complete = current.next(app, profile, () -> task == generation, (level, ms) ->
                        MAIN.post(() -> {
                            if (generation == task && busy && enrollment == current) ui.voiceProgress(level, ms);
                        }));
                message = complete ? "已开启「只听我」 · 录音未保存" : "这一段已通过，请继续下一段";
            } catch (IOException | RuntimeException e) {
                message = e instanceof VoiceGate.Problem ? e.getMessage() : "录入失败，请检查麦克风或系统密钥库后重试";
            }
            final boolean saved = complete;
            final String result = message;
            MAIN.post(() -> {
                if (task != generation || current != enrollment) return;
                busy = false;
                if (saved) enrollment = null;
                ui.state(result, 0);
            });
        });
    }

    void finishVoiceSetup() {
        if (enrollment != null) cancel();
    }

    void changeVoice(boolean enable) { updateVoice(false, enable); }
    void eraseVoice() { updateVoice(true, false); }

    private void updateVoice(boolean erase, boolean enable) {
        if (busy || keyboard || enrolling()) return;
        long task = ++generation;
        busy = true;
        ui.state(erase ? "正在删除本机声纹…" : "正在检查本机声纹…", 0);
        run(() -> {
            if (task != generation) return;
            try {
                if (erase) {
                    profile.erase();
                    prefs.edit().remove(VoiceEngine.SEPARATION).apply();
                } else {
                    if (enable) {
                        if (!VoiceEngine.available(app)) throw new IOException();
                        float[] template = profile.load(VoiceEngine.VERSION);
                        Arrays.fill(template, 0f);
                    }
                    if (task != generation) return;
                    profile.setEnabled(enable);
                }
                finish(task, erase ? "已删除本机声纹" : enable ? "已开启「只听我」" : "声纹已暂停，所有声音均可转录", null);
            } catch (IOException | RuntimeException e) {
                finish(task, erase ? "删除未完成，请重试" : "声纹无法读取，请重新绑定", null);
            }
        });
    }

    // The IME binds privacy to the current editor. Never mutate the saved preset.
    void setPrivateInput(boolean enabled) {
        if (!keyboard || privateInput == enabled) return;
        if (busy) cancel();
        privateInput = enabled;
    }

    Target target() {
        if (privateInput || voiceEnabled()) return null;
        return keyboard && prefs.getBoolean("localKeys", false) ? null : selected;
    }

    private int shortcut() { return keyboard ? prefs.getInt("shortcut", -1) : -1; }

    int engine() {
        if (privateInput || shortcut() == 0) return 0;
        if (target() != null) return 2;
        if (shortcut() > 0) return has(LLM) ? 1 : 0;
        return prefs.getInt("engine", 0);
    }

    private int activePreset() {
        return shortcut() > 0 ? shortcut() : prefs.getInt("preset", 1);
    }

    void choosePreset(int number) {
        if (busy || !keyboard || privateInput) return;
        if (number > 0 && target() == null && !has(LLM)) {
            ui.state("请先在主应用导入 GGUF 模型", 0);
            return;
        }
        if (number == 7 && prefs.getString("custom", "").trim().isEmpty()) {
            ui.state("请先在主应用保存自定义指令", 0);
            return;
        }
        SharedPreferences.Editor change = prefs.edit().putInt("shortcut", number);
        // Only Studio can explicitly restore remote access after a local-only choice.
        if (number == 0) change.putBoolean("localKeys", true);
        change.apply();
        ui.state("已切换", 0);
    }

    void configure(Target remote, int engine, int preset, String custom) {
        settingsVersion++;
        selected = remote;
        prefs.edit().remove("localKeys").remove("shortcut").putInt("engine", engine == 1 ? 1 : 0)
                .putInt("preset", preset).putString("custom", custom).apply();
    }

    Recognition recognition() {
        return Recognition.valueOf(prefs.getString("recognition", Recognition.CLASSIC.name()));
    }

    String switchTo(Recognition next) {
        String problem = next.missing(this);
        if (problem == null)
            problem = next.unsupported(LANG[prefs.getInt("language", 0)], privateInput ? 0 : prefs.getInt("mode", 1));
        if (problem != null) return problem;
        if (recognition() != next) {
            prefs.edit().putString("recognition", next.name()).apply();
            releaseWeights();
        }
        return null;
    }

    String processing() {
        if (privateInput) return recognition().label + " · 私人输入 · 仅本机原文";
        String prefix = recognition().label + (voiceEnabled() ? " · 只听我 · " : " · 本机识别 · ");
        int selectedEngine = engine();
        if (selectedEngine == 0) return prefix + "仅转录";
        return prefix + (selectedEngine == 2 ? "自托管改写（发送文字）· " : "本机改写 · ")
                + PRESETS[activePreset() - 1];
    }

    boolean recording() { return recording; }
    boolean busy() { return busy; }

    void cancel() {
        synchronized (this) { generation++; }
        stoppedAt = -1;
        VoiceEnrollment setup = enrollment;
        enrollment = null;
        if (setup != null) setup.cancel();
        AudioStream current = currentStream;
        if (current != null) current.abort();
        transport.cancel();
        busy = recording = false;
        ui.partial("");
        ui.state(setup == null ? "已取消" : "声纹录入已取消，本次进度已清空", 0);
    }

    void toggle() {
        if (enrolling()) return;
        if (recording) {
            stoppedAt = SystemClock.elapsedRealtime();
            recording = false;
            ui.state(ending, 0);
            return;
        }
        if (busy) return;
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ui.state("请在主应用中授权麦克风", 0);
            return;
        }
        Recognition profile = recognition();
        String input = LANG[prefs.getInt("language", 0)];
        final boolean localOnly = privateInput;
        final boolean filterVoice = voiceEnabled();
        final boolean separate = filterVoice && separationEnabled();
        int mode = localOnly ? 0 : prefs.getInt("mode", 1);
        String problem = profile.unsupported(input, mode);
        if (problem == null) problem = profile.missing(this);
        if (problem != null) {
            ui.state(problem, 0);
            return;
        }
        long task = ++generation;
        long version = settingsVersion;
        Target target = filterVoice ? null : target();
        int engine = engine();
        int preset = localOnly ? 0 : activePreset();
        String custom = preset == 7 ? prefs.getString("custom", "") : "";
        byte[] language = input.getBytes(UTF_8);
        ending = filterVoice ? "已停止录音，正在本机筛选你的声音…" : profile.verifier == null ? "正在完成本机转录…" :
                "已停止录音，正在用 " + profile.verifier.label + " 本机校对…";
        byte[] dictionary = localOnly ? new byte[0] : prefs.getString("terms", "").getBytes(UTF_8);
        String preference = localOnly ? "" : prefs.getString("style", "");
        stoppedAt = -1;
        ui.timing(-1);
        busy = recording = true;
        ui.state("正在检查设备资源…", 0);
        run(() -> {
            if (task != generation) return;
            try {
                updateCachePolicy();
                if (task != generation) return;
                if (filterVoice != voiceEnabled()) {
                    finish(task, "声纹设置已改变，请重新听写", null);
                    return;
                }
                String issue = profile.resourceError(app);
                if (issue != null) {
                    finish(task, issue, null);
                    return;
                }
                byte[] verifier = profile == Recognition.CLASSIC ? null :
                        profile.verifier == null ? new byte[0] : path(profile.verifier.slot);
                if (generation != task || !recording) {
                    finish(task, "已停止，未开始录音", null);
                    return;
                }
                int seconds = keyboard ? 120 : 1800;
                boolean showPreview = prefs.getBoolean("preview", true);
                Runnable separating = () -> MAIN.post(() -> {
                    if (generation != task || !busy) return;
                    ending = "检测到多人，正在本机分离声音。可取消";
                    if (!recording) ui.state(ending, 0);
                });
                VoiceSession filter = filterVoice ? new VoiceSession(app, this.profile, separate, separating) : null;
                if (filter != null) {
                    String unavailable = filter.unavailable(profile, separator);
                    if (unavailable != null) {
                        finish(task, unavailable, null);
                        return;
                    }
                }
                AudioStream stream = new AudioStream(() -> generation == task, () -> recording,
                        seconds, verifier, filter, new AudioStream.Events() {
                    public void meter(int peak, int elapsed, boolean loading) {
                        MAIN.post(() -> {
                            if (generation == task && recording) {
                                String clock = String.format(java.util.Locale.ROOT,
                                        "●  %02d:%02d  /  %02d:00", elapsed / 60, elapsed % 60, seconds / 60);
                                ui.meter(clock + (loading ? "  正在录音，模型加载中" : "  录音中"), peak);
                            }
                        });
                    }
                    public void partial(String text) {
                        if (!showPreview) return;
                        MAIN.post(() -> {
                            if (generation == task && busy) ui.partial(text);
                        });
                    }
                    public void stopped() {
                        MAIN.post(() -> {
                            if (generation != task || !busy) return;
                            if (stoppedAt < 0) stoppedAt = SystemClock.elapsedRealtime();
                            recording = false;
                            ui.state(ending, 0);
                        });
                    }
                });
                byte[] raw;
                currentStream = stream;
                try {
                    raw = stream.transcribe(app.getCacheDir().getAbsolutePath().getBytes(UTF_8),
                            path(profile.preview), language, mode, dictionary);
                } finally {
                    currentStream = null;
                }
                if (task != generation) return;
                if (stream.error() != null) {
                    finish(task, stream.error(), null);
                    return;
                }
                if (raw[0] != 0) {
                    complete(task, raw);
                    return;
                }
                String text = decode(raw);
                if (task != generation) return;
                if (stream.voiceReview()) {
                    String first = stream.original().trim().isEmpty() ? text : stream.original();
                    hold(task, first, "", "已筛除其他或不确定的声音，请核对原文");
                    return;
                }
                if (TranscriptGuard.repeated(text)) {
                    String first = stream.original().trim().isEmpty() ? text : stream.original();
                    hold(task, first, "", "检测到连续重复，请核对原文或重录");
                    return;
                }
                if (stream.reviewFlags() != 0) {
                    holdSpeech(task, stream.original(), text, stream.reviewFlags());
                    return;
                }
                if (text.trim().isEmpty()) {
                    finish(task, "未检测到有效语音", null);
                    return;
                }
                if (localOnly) {
                    finish(task, "本机原文", text);
                    return;
                }
                byte[] expansion = snippet(dictionary, text.getBytes(UTF_8));
                if (expansion[0] != 0) {
                    hold(task, text, "", "短语匹配失败，未发送文字");
                } else if (expansion.length > 1) {
                    finish(task, "已展开本机短语", decode(expansion));
                } else if (engine == 0) {
                    finish(task, "转录完成", text);
                } else {
                    optimize(task, version, text, target, preset, custom, preference);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                finish(task, "转录已中断", null);
            } catch (RuntimeException e) {
                finish(task, "本机转录失败", null);
            } finally {
                Arrays.fill(dictionary, (byte) 0);
            }
        });
    }

    private static String decode(byte[] data) {
        String text = new String(data, 1, data.length - 1, UTF_8);
        Arrays.fill(data, (byte) 0);
        return text;
    }

    private void optimize(long task, long version, String text, Target target, int preset, String custom,
                          String preference) {
        // Check the editor on its own thread before any request can leave this device.
        FutureTask<Boolean> ready = new FutureTask<>(() -> {
            if (task != generation || !ui.acceptsResult()) return false;
            ui.partial("");
            ui.draft(text);
            if (version != settingsVersion) return false;
            ui.state(target == null ? "正在本机优化…" : "正在自托管服务优化…", 0);
            return true;
        });
        MAIN.post(ready);
        try {
            if (!ready.get(3, TimeUnit.SECONDS) || generation != task)
                throw new IOException();
            byte[] command = instruction(preset, (preset == 7 ? custom : text).getBytes(UTF_8));
            if (command[0] != 0) throw new IOException();
            String prompt = decode(command);
            if (!preference.isEmpty()) {
                byte[] styled = style(prompt.getBytes(UTF_8), preference.getBytes(UTF_8));
                if (styled[0] != 0) throw new IOException();
                prompt = decode(styled);
            }
            String edited;
            if (target != null) {
                edited = transport.generate(target, prompt, text,
                        () -> task == generation && target == selected && version == settingsVersion);
            } else {
                if (task != generation) return;
                byte[] result = rewrite(path(LLM), text.getBytes(UTF_8), prompt.getBytes(UTF_8));
                if (result[0] != 0) throw new IOException();
                edited = decode(result).trim();
            }
            if (edited.length() > 32768 || version != settingsVersion)
                throw new IOException();
            if (preset == 6 && !edited.isEmpty()) {
                byte[] simplified = simplify(edited.getBytes(UTF_8));
                if (simplified[0] != 0) throw new IOException();
                edited = decode(simplified);
            }
            deliverEdit(task, text, edited);
        } catch (Exception ex) {
            ready.cancel(false);
            hold(task, text, "", "优化失败，未自动写入");
        }
    }

    private void deliverEdit(long task, String source, String candidate) {
        if (task != generation) return;
        if (candidate.length() > 32768 || source.indexOf(0) >= 0 || candidate.indexOf(0) >= 0) {
            hold(task, source, "", "结果格式异常，未自动写入");
            return;
        }
        if (TranscriptGuard.repeated(candidate)) {
            hold(task, source, "", "改写中出现连续重复，请核对原文");
            return;
        }
        int flags = review(source.getBytes(UTF_8), candidate.getBytes(UTF_8));
        if (flags == 0 && !candidate.trim().isEmpty()) {
            finish(task, "优化完成", candidate);
            return;
        }
        boolean empty = (flags & 8) != 0 || candidate.trim().isEmpty();
        hold(task, source, empty ? "" : candidate, empty ? "优化结果为空" :
                "请核对变化  ·  " + changes(flags));
    }

    private static String changes(int flags) {
        java.util.List<String> reasons = new java.util.ArrayList<>();
        if ((flags & 1) != 0) reasons.add("数字、时间或金额");
        if ((flags & 2) != 0) reasons.add("否定或方向词");
        if ((flags & 4) != 0) reasons.add("链接或邮箱");
        if ((flags & 8) != 0) reasons.add("一份结果为空");
        if ((flags & 32) != 0) reasons.add("英文缩写");
        if ((flags & 64) != 0) reasons.add("语段长度");
        return String.join("、", reasons);
    }

    private void holdSpeech(long task, String first, String last, int flags) {
        // Bit 16 means the final feed itself contains X-ASR's draft.
        boolean failed = (flags & 16) != 0;
        String original = failed ? last : first;
        String corrected = failed ? "" : last;
        if (original.trim().isEmpty() && corrected.trim().isEmpty()) {
            finish(task, "未检测到有效语音", null);
            return;
        }
        String reason = failed ? "本机校对失败，请确认初稿" : "请核对两次识别  ·  " + changes(flags);
        hold(task, original, corrected, reason, true);
    }

    private void hold(long task, String source, String candidate, String reason) {
        hold(task, source, candidate, reason, false);
    }

    private void hold(long task, String source, String candidate, String reason, boolean speech) {
        MAIN.post(() -> {
            if (task != generation) return;
            busy = recording = false;
            ui.partial("");
            reportTiming(true);
            ui.compare(source, candidate, reason, speech);
        });
    }

    void edit(String text, String prompt) {
        if (busy) return;
        if (!has(LLM) || prompt.trim().isEmpty()) {
            ui.state("请先导入 GGUF 模型并输入指令", 0);
            return;
        }
        long task = ++generation;
        busy = true;
        ui.state("正在本机生成…", 0);
        run(() -> {
            if (task != generation) return;
            updateCachePolicy();
            byte[] styled = style(prompt.getBytes(UTF_8), prefs.getString("style", "").getBytes(UTF_8));
            if (styled[0] != 0) {
                complete(task, styled);
                return;
            }
            byte[] generated = rewrite(path(LLM), text.getBytes(UTF_8), decode(styled).getBytes(UTF_8));
            if (generated[0] == 0) deliverEdit(task, text, decode(generated));
            else complete(task, generated);
        });
    }

    private void complete(long task, byte[] data) {
        String[] errors = {"完成", "输入格式错误", "无法加载模型", "未检测到有效语音",
                "当前模型不支持该语言", "推理失败", "此版本未启用改写引擎"};
        int code = data[0] & 255;
        finish(task, errors[code < errors.length ? code : 5],
                code == 0 ? new String(data, 1, data.length - 1, UTF_8) : null);
        Arrays.fill(data, (byte) 0);
    }

    // Main-thread timestamps include inference and optional editing, not host insertion.
    private void reportTiming(boolean delivered) {
        if (delivered && stoppedAt >= 0) ui.timing(SystemClock.elapsedRealtime() - stoppedAt);
        stoppedAt = -1;
    }

    private void finish(long task, String label, String text) {
        MAIN.post(() -> {
            if (task != generation) return;
            busy = recording = false;
            ui.partial("");
            reportTiming(text != null);
            ui.state(label, 0);
            if (text != null && !text.trim().isEmpty()) ui.result(text);
        });
    }

    boolean hasStarter() { return starterPresent; }

    void installStarter() {
        if (!starterPresent || busy || has(ASR) || has(SpeechModel.X160.slot)) return;
        try {
            for (CatalogItem item : CatalogItem.load(app.getAssets())) {
                if (STARTER.equals(item.filename) && ASR.equals(item.slot)) {
                    installFile(() -> app.getAssets().open(STARTER), ASR, item, true);
                    return;
                }
            }
        } catch (IOException | org.json.JSONException ignored) { /* Report a safe error below. */ }
        ui.state("内置模型清单不可用，请选择导入文件", 0);
    }

    void install(Uri uri, String name, CatalogItem item) {
        if (uri == null || !"content".equals(uri.getScheme())) return;
        installFile(() -> app.getContentResolver().openInputStream(uri), name, item, false);
    }

    void download(CatalogItem item) {
        if (!ModelFetch.available()) return;
        installFile(() -> ModelFetch.catalog(item), item.slot, item, false);
    }

    private interface FileSource { InputStream open() throws IOException; }

    private void installFile(FileSource source, String name, CatalogItem item, boolean starter) {
        if (!ASR.equals(name) && !LLM.equals(name)) return;
        beginInstall(starter ? "准备离线听写 · 校验 Base Q5" : "正在准备模型…",
                name, item == null ? null : item.name, starter, (file, progress) -> {
            try (InputStream src = source.open()) {
                if (src == null) throw new IOException();
                ModelCopy.stage(src, file, item, progress);
            }
        });
    }

    void installPack(ModelPack pack, ModelPack.Source source) {
        beginInstall("准备 " + pack.name, ASR, pack.name, false,
                (file, progress) -> pack.build(file, source, progress));
    }

    private interface Installer {
        void build(File destination, ModelPack.Progress progress) throws IOException;
    }

    // Only the serial worker writes staging files. Cancellation and the final rename
    // are ordered, so a failed/dismissed install cannot replace a working model.
    private void beginInstall(String heading, String name, String display, boolean starter, Installer install) {
        if (busy || keyboard) return;
        long task = ++generation;
        busy = true;
        ui.state(heading, 0);
        run(() -> {
            File dir = app.getNoBackupFilesDir();
            File staging = new File(dir, "model.partial");
            File bundled = new File(dir, "streaming.partial");
            try {
                if (task != generation) return;
                if (staging.exists() && !staging.delete()) throw new IOException();
                install.build(staging, new ModelPack.Progress() {
                    private int last = -1;
                    @Override public void update(int value) throws IOException {
                        if (task != generation) throw new InterruptedIOException();
                        if (value == last) return;
                        last = value;
                        MAIN.post(() -> {
                            if (generation == task && busy)
                                ui.state(value < 0 ? heading + " · 已复制 " + (-value) + " MiB"
                                        : heading + " · " + value + "%", Math.max(0, value));
                        });
                    }
                });
                if (task != generation) return;
                String magic;
                try (DataInputStream src = new DataInputStream(new FileInputStream(staging))) {
                    byte[] header = new byte[4];
                    src.readFully(header);
                    magic = new String(header, UTF_8);
                }
                String slot = name;
                String label = display;
                if (ASR.equals(name)) {
                    MAIN.post(() -> {
                        if (generation == task && busy) ui.state("正在核验语音模型包…", 100);
                    });
                    int kind = packageKind(staging.getAbsolutePath().getBytes(UTF_8));
                    SpeechModel model = SpeechModel.verified(kind, magic);
                    slot = model.slot;
                    if (label == null) label = model.label;
                } else {
                    if (!"GGUF".equals(magic)) throw new IOException();
                    if (label == null) label = "自选模型";
                }
                boolean firstPreview = slot.equals(SpeechModel.X160.slot) && !has(ASR) && !has(slot);
                if (starter) {
                    MAIN.post(() -> {
                        if (task == generation && busy) ui.state("准备离线听写 · 校验 X-ASR", 0);
                    });
                    try (InputStream src = app.getAssets().open(FAST_STARTER)) {
                        ModelCopy.stage(src, bundled, null, value -> {
                            if (generation != task) throw new InterruptedIOException();
                        });
                    }
                    // Native validation checks the full package against the pinned digest.
                    if (packageKind(bundled.getAbsolutePath().getBytes(UTF_8)) != 3)
                        throw new IOException();
                }
                boolean trialFast = false;
                synchronized (this) {
                    if (task != generation) return;
                    if (starter && (has(ASR) || has(SpeechModel.X160.slot))) throw new IOException();
                    if (staging.length() < 1024 || !staging.renameTo(new File(dir, slot)))
                        throw new IOException();
                    SharedPreferences.Editor change = prefs.edit().putString("model." + slot, label);
                    if (starter) {
                        File fast = new File(dir, SpeechModel.X160.slot);
                        if (!bundled.renameTo(fast)) {
                            // This is a new installation. Leave the first model usable.
                            change.apply();
                            finish(task, "Base Q5 已就绪，极速模型未能安装", null);
                            return;
                        }
                        change.putString("model." + fast.getName(), SpeechModel.X160.label);
                        trialFast = Recognition.FAST.resourceError(app) == null;
                        change.putString("recognition", (trialFast ? Recognition.FAST : Recognition.CLASSIC).name());
                    } else if (firstPreview && recognition() == Recognition.CLASSIC)
                        change.putString("recognition", Recognition.FAST.name());
                    change.apply();
                }
                unload();
                MAIN.post(() -> {
                    if (generation == task && LLM.equals(name) && engine() == 0) {
                        settingsVersion++;
                        prefs.edit().putInt("engine", 1).apply();
                        ui.editorInstalled();
                    }
                });
                String ready = trialFast ? "极速已就绪 · 中英实时听写" : "经典已就绪 · 可用内存充足时可切换极速";
                finish(task, starter ? ready : "已导入 " + label, null);
            } catch (IOException | RuntimeException e) {
                finish(task, e instanceof ModelCopy.Problem ? e.getMessage()
                        : starter ? "内置模型准备失败，请检查可用空间后重试"
                        : "安装失败，请检查文件是否完整、来源是否可用以及剩余空间", null);
            } finally { staging.delete(); bundled.delete(); }
        });
    }
}
