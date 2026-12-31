package org.localscribe;

import android.Manifest;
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
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Session {
    static { System.loadLibrary("localscribe"); }
    private static native byte[] transcribe(byte[] model, float[] pcm, int count,
                                             byte[] language, int mode, byte[] dictionary);
    private static native byte[] rewrite(byte[] model, byte[] text, byte[] instruction);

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
    }

    private final Context app;
    private final Display ui;
    final SharedPreferences prefs;
    private volatile long generation;
    private volatile boolean recording;
    private boolean busy;

    Session(Context context, Display display) {
        app = context.getApplicationContext();
        prefs = app.getSharedPreferences("preferences", Context.MODE_PRIVATE);
        ui = display;
    }

    boolean has(String name) { return new File(app.getNoBackupFilesDir(), name).isFile(); }
    private byte[] path(String name) {
        return new File(app.getNoBackupFilesDir(), name).getAbsolutePath().getBytes(UTF_8);
    }

    boolean recording() { return recording; }
    boolean busy() { return busy; }

    void cancel() {
        generation++;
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
                complete(task, count < RATE / 4 ? new byte[]{3} :
                        transcribe(path(ASR), samples, count, language, mode, dictionary));
            } catch (RuntimeException e) {
                finish(task, "无法录音，请检查麦克风和权限", null);
            } finally { Arrays.fill(samples, 0f); }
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
            if (task == generation)
                complete(task, rewrite(path(LLM), text.getBytes(UTF_8), prompt.getBytes(UTF_8)));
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
            if (text != null) ui.result(text);
        });
    }

    // Only replace the previous model after a successful copy to private storage.
    void install(Uri uri, String name) {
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
                    dst.write(header);
                    byte[] buf = new byte[262144];
                    int n;
                    while ((n = src.read(buf)) >= 0) {
                        if (task != generation) return;
                        dst.write(buf, 0, n);
                    }
                }
                if (task != generation) return;
                if (staging.length() < 1024 || !staging.renameTo(new File(dir, name)))
                    throw new IOException();
                finish(task, "模型已导入", null);
            } catch (IOException | RuntimeException e) {
                finish(task, "导入失败，请检查模型格式和空间", null);
            } finally { staging.delete(); }
        });
    }
}
