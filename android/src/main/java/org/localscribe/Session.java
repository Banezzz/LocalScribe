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
import java.io.*;
import java.util.Arrays;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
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
        boolean keep = recognition() == Recognition.CLASSIC &&
                prefs.getBoolean("warm", false) && !manager.isLowRamDevice();
        if (keep) {
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            long model = new File(app.getNoBackupFilesDir(), ASR).length();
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

    Session(Context context, Display display, boolean keyboard) {
        this.keyboard = keyboard;
        app = context.getApplicationContext();
        prefs = app.getSharedPreferences("preferences", Context.MODE_PRIVATE);
        ui = display;
    }

    boolean has(String name) { return new File(app.getNoBackupFilesDir(), name).isFile(); }
    String modelName(String name) {
        return has(name) ? prefs.getString("model." + name, "已导入") : "未导入";
    }
    private byte[] path(String name) {
        return new File(app.getNoBackupFilesDir(), name).getAbsolutePath().getBytes(UTF_8);
    }

    Target target() {
        return keyboard && prefs.getBoolean("localKeys", false) ? null : selected;
    }

    private int shortcut() { return keyboard ? prefs.getInt("shortcut", -1) : -1; }

    int engine() {
        if (shortcut() == 0) return 0;
        if (target() != null) return 2;
        if (shortcut() > 0) return has(LLM) ? 1 : 0;
        return prefs.getInt("engine", 0);
    }

    private int activePreset() {
        return shortcut() > 0 ? shortcut() : prefs.getInt("preset", 1);
    }

    void choosePreset(int number) {
        if (busy || !keyboard) return;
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
            problem = next.unsupported(LANG[prefs.getInt("language", 0)], prefs.getInt("mode", 1));
        if (problem != null) return problem;
        if (recognition() != next) {
            prefs.edit().putString("recognition", next.name()).apply();
            releaseWeights();
        }
        return null;
    }

    String processing() {
        String prefix = recognition().label + " · 本机识别 · ";
        int selectedEngine = engine();
        if (selectedEngine == 0) return prefix + "仅转录";
        return prefix + (selectedEngine == 2 ? "自托管改写（发送文字）· " : "本机改写 · ")
                + PRESETS[activePreset() - 1];
    }

    boolean recording() { return recording; }
    boolean busy() { return busy; }

    void cancel() {
        generation++;
        AudioStream current = currentStream;
        if (current != null) current.abort();
        transport.cancel();
        busy = recording = false;
        ui.partial("");
        ui.state("已取消", 0);
    }

    void toggle() {
        if (recording) {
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
        int mode = prefs.getInt("mode", 1);
        String problem = profile.unsupported(input, mode);
        if (problem == null) problem = profile.missing(this);
        if (problem != null) {
            ui.state(problem, 0);
            return;
        }
        long task = ++generation;
        long version = settingsVersion;
        Target target = target();
        int engine = engine();
        int preset = activePreset();
        String custom = preset == 7 ? prefs.getString("custom", "") : "";
        byte[] language = input.getBytes(UTF_8);
        ending = profile.verifier == null ? "正在完成本机转录…" :
                "已停止录音，正在用 " + profile.verifier.label + " 本机校对…";
        byte[] dictionary = prefs.getString("terms", "").getBytes(UTF_8);
        String preference = prefs.getString("style", "");
        busy = recording = true;
        ui.state("正在检查设备资源…", 0);
        run(() -> {
            if (task != generation) return;
            try {
                updateCachePolicy();
                if (task != generation) return;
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
                AudioStream stream = new AudioStream(() -> generation == task, () -> recording,
                        seconds, verifier, new AudioStream.Events() {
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
                if (stream.reviewFlags() != 0) {
                    holdSpeech(task, stream.original(), text, stream.reviewFlags());
                    return;
                }
                if (text.trim().isEmpty()) {
                    finish(task, "未检测到有效语音", null);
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

    private void finish(long task, String label, String text) {
        MAIN.post(() -> {
            if (task != generation) return;
            busy = recording = false;
            ui.partial("");
            ui.state(label, 0);
            if (text != null && !text.trim().isEmpty()) ui.result(text);
        });
    }

    // Only replace the previous model after a successful copy to private storage.
    void install(Uri uri, String name, CatalogItem item) {
        if (busy || !"content".equals(uri.getScheme())) return;
        long task = ++generation;
        busy = true;
        ui.state("导入本机模型…", 0);
        run(() -> {
            File dir = app.getNoBackupFilesDir();
            File staging = new File(dir, "model.partial");
            try {
                String magic;
                try (InputStream src = app.getContentResolver().openInputStream(uri);
                     FileOutputStream dst = new FileOutputStream(staging)) {
                    if (src == null) throw new IOException();
                    byte[] header = new byte[4];
                    new DataInputStream(src).readFully(header);
                    magic = new String(header, UTF_8);
                    boolean valid = ASR.equals(name)
                            ? magic.equals("lmgg") || magic.equals("LSA1") || magic.equals("LSA2")
                            : magic.equals("GGUF");
                    if (!valid) throw new IOException();
                    MessageDigest hash = item == null ? null : MessageDigest.getInstance("SHA-256");
                    if (hash != null) hash.update(header);
                    long bytes = header.length;
                    dst.write(header);
                    byte[] buf = new byte[262144];
                    int n, lastPercent = 0;
                    while ((n = src.read(buf)) >= 0) {
                        if (task != generation) return;
                        long previous = bytes;
                        bytes += n;
                        if (item == null && (previous >> 25) != (bytes >> 25)) {
                            long mib = bytes >> 20;
                            MAIN.post(() -> {
                                if (generation == task && busy) ui.state("已复制 " + mib + " MiB", 0);
                            });
                        }
                        if (item != null) {
                            if (bytes > item.bytes) throw new IOException();
                            hash.update(buf, 0, n);
                            int percent = (int) (bytes * 100 / item.bytes);
                            if (percent > lastPercent) {
                                lastPercent = percent;
                                MAIN.post(() -> {
                                    if (task == generation && busy)
                                        ui.state("正在校验模型   " + percent + "%", percent);
                                });
                            }
                        }
                        dst.write(buf, 0, n);
                    }
                    if (item != null && !item.matches(bytes, hash.digest())) throw new IOException();
                }
                if (task != generation) return;
                String slot = name;
                String label = item == null ? "自选模型" : item.name;
                if (ASR.equals(name)) {
                    MAIN.post(() -> {
                        if (generation == task && busy) ui.state("正在核验语音模型包…", 0);
                    });
                    int kind = packageKind(staging.getAbsolutePath().getBytes(UTF_8));
                    SpeechModel model = SpeechModel.verified(kind, magic);
                    slot = model.slot;
                    if (item == null) label = model.label;
                }
                if (task != generation) return;
                if (staging.length() < 1024 || !staging.renameTo(new File(dir, slot)))
                    throw new IOException();
                unload();
                prefs.edit().putString("model." + slot, label).apply();
                MAIN.post(() -> {
                    if (generation == task && LLM.equals(name) && engine() == 0) {
                        settingsVersion++;
                        prefs.edit().putInt("engine", 1).apply();
                        ui.editorInstalled();
                    }
                });
                finish(task, "已导入 " + label, null);
            } catch (IOException | NoSuchAlgorithmException | RuntimeException e) {
                finish(task, item == null ? "导入失败，请核对文件完整性、模型格式和可用空间"
                        : "导入失败，请核对清单、下载完整性与可用空间", null);
            } finally { staging.delete(); }
        });
    }
}
