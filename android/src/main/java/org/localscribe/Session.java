package org.localscribe;

import android.Manifest;
import android.app.ActivityManager;
import java.util.concurrent.atomic.AtomicBoolean;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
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
        boolean keep = prefs.getBoolean("warm", false) && !manager.isLowRamDevice();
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

    private static native byte[] transcribe(byte[] model, float[] pcm, int count,
                                             byte[] language, int mode, byte[] dictionary);
    private static native byte[] rewrite(byte[] model, byte[] text, byte[] instruction);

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
    static final int RATE = 16000, LIMIT = RATE * 120;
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
        void compare(String source, String candidate, String reason);
        default boolean acceptsResult() { return true; }
        default void draft(String text) {}
        default void editorInstalled() {}
    }

    private final Context app;
    private final Display ui;
    private final boolean keyboard;
    final SharedPreferences prefs;
    private volatile long generation;
    private volatile boolean recording;
    private boolean busy;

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

    String processing() {
        int selectedEngine = engine();
        if (selectedEngine == 0) return "仅转录";
        return (selectedEngine == 2 ? "自托管 • 将发送转写和指令 • " : "本机 GGUF • ")
                + PRESETS[activePreset() - 1];
    }

    boolean recording() { return recording; }
    boolean busy() { return busy; }

    void cancel() {
        generation++;
        transport.cancel();
        busy = recording = false;
        ui.state("已取消", 0);
    }

    void toggle() {
        if (recording) {
            recording = false;
            ui.state("正在转录…", 0);
            return;
        }
        if (busy) return;
        if (!has(ASR) || app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ui.state("请在主应用中导入语音模型并授权麦克风", 0);
            return;
        }
        long task = ++generation;
        long version = settingsVersion;
        Target target = target();
        int engine = engine();
        int preset = activePreset();
        String custom = preset == 7 ? prefs.getString("custom", "") : "";
        byte[] language = LANG[prefs.getInt("language", 0)].getBytes(UTF_8);
        int mode = prefs.getInt("mode", 1);
        byte[] dictionary = prefs.getString("terms", "").getBytes(UTF_8);
        busy = recording = true;
        ui.state("准备麦克风…", 0);
        run(() -> {
            if (task != generation) return;
            float[] samples = new float[LIMIT];
            try {
                int count = capture(task, samples);
                if (task != generation) return;
                MAIN.post(() -> {
                    if (task != generation) return;
                    recording = false;
                    ui.state("正在转录…", 0);
                });
                updateCachePolicy();
                if (task != generation) return;
                byte[] raw = count < RATE / 4 ? new byte[]{3} :
                        transcribe(path(ASR), samples, count, language, mode, dictionary);
                Arrays.fill(samples, 0f);
                if (raw[0] != 0) {
                    complete(task, raw);
                    return;
                }
                String text = decode(raw);
                if (task != generation || text.trim().isEmpty()) {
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
                    optimize(task, version, text, target, preset, custom);
                }
            } catch (RuntimeException e) {
                finish(task, "无法录音，请检查麦克风和权限", null);
            } finally {
                Arrays.fill(samples, 0f);
                Arrays.fill(dictionary, (byte) 0);
            }
        });
    }

    private static String decode(byte[] data) {
        String text = new String(data, 1, data.length - 1, UTF_8);
        Arrays.fill(data, (byte) 0);
        return text;
    }

    private void optimize(long task, long version, String text, Target target, int preset, String custom) {
        // Check the editor on its own thread before any request can leave this device.
        FutureTask<Boolean> ready = new FutureTask<>(() -> {
            if (task != generation || !ui.acceptsResult()) return false;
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
        java.util.List<String> reasons = new java.util.ArrayList<>();
        if ((flags & 1) != 0) reasons.add("数字、时间或金额");
        if ((flags & 2) != 0) reasons.add("否定或方向词");
        if ((flags & 4) != 0) reasons.add("链接或邮箱");
        boolean empty = (flags & 8) != 0 || candidate.trim().isEmpty();
        hold(task, source, empty ? "" : candidate, empty ? "优化结果为空" :
                "请核对变化  ·  " + String.join("、", reasons));
    }

    private void hold(long task, String source, String candidate, String reason) {
        MAIN.post(() -> {
            if (task != generation) return;
            busy = recording = false;
            ui.compare(source, candidate, reason);
        });
    }

    private int capture(long task, float[] samples) {
        int channel = AudioFormat.CHANNEL_IN_MONO;
        int format = AudioFormat.ENCODING_PCM_16BIT;
        int minimum = AudioRecord.getMinBufferSize(RATE, channel, format);
        if (minimum <= 0) throw new IllegalStateException();
        AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                RATE, channel, format, Math.max(minimum, 8192));
        int count = 0;
        short[] frame = new short[1600];
        try {
            if (!recording || task != generation) return 0;
            mic.startRecording();
            if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                throw new IllegalStateException();
            while (count < LIMIT && recording && task == generation) {
                int read = mic.read(frame, 0, Math.min(frame.length, LIMIT - count));
                if (read <= 0) throw new IllegalStateException();
                int peak = 0;
                for (int i = 0; i < read; i++) {
                    samples[count++] = frame[i] / 32768f;
                    peak = Math.max(peak, Math.abs((int) frame[i]));
                }
                int level = Math.min(100, peak / 120);
                int elapsed = count / RATE;
                MAIN.post(() -> {
                    if (task == generation && recording)
                        ui.state("录音中   " + elapsed + " / 120 秒", level);
                });
            }
        } finally {
            mic.release();
            Arrays.fill(frame, (short) 0);
        }
        return count;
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
            byte[] generated = rewrite(path(LLM), text.getBytes(UTF_8), prompt.getBytes(UTF_8));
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
                try (InputStream src = app.getContentResolver().openInputStream(uri);
                     FileOutputStream dst = new FileOutputStream(staging)) {
                    if (src == null) throw new IOException();
                    byte[] header = new byte[4];
                    new DataInputStream(src).readFully(header);
                    String magic = ASR.equals(name) ? "lmgg" : "GGUF";
                    if (!magic.equals(new String(header, UTF_8))) throw new IOException();
                    MessageDigest hash = item == null ? null : MessageDigest.getInstance("SHA-256");
                    if (hash != null) hash.update(header);
                    long bytes = header.length;
                    dst.write(header);
                    byte[] buf = new byte[262144];
                    int n, lastPercent = 0;
                    while ((n = src.read(buf)) >= 0) {
                        if (task != generation) return;
                        if (item != null) {
                            bytes += n;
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
                if (staging.length() < 1024 || !staging.renameTo(new File(dir, name)))
                    throw new IOException();
                unload();
                prefs.edit().putString("model." + name, item == null ? "自选模型" : item.name).apply();
                MAIN.post(() -> {
                    if (generation == task && LLM.equals(name) && engine() == 0) {
                        settingsVersion++;
                        prefs.edit().putInt("engine", 1).apply();
                        ui.editorInstalled();
                    }
                });
                finish(task, item == null ? "模型已导入" : "校验通过，已导入 " + item.name, null);
            } catch (IOException | NoSuchAlgorithmException | RuntimeException e) {
                finish(task, item == null ? "导入失败，请检查模型格式和空间"
                        : "导入失败，请核对清单、下载完整性与可用空间", null);
            } finally { staging.delete(); }
        });
    }
}
