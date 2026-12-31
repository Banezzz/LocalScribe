package org.localscribe;

import android.app.ActivityManager;
import android.content.Context;
import java.io.File;
import java.util.Locale;

// Speech routing is independent from the text editing engine and its presets.
enum Recognition {
    CLASSIC("经典", "Whisper / SenseVoice / Paraformer", Session.ASR, null),
    FAST("极速", "仅 X-ASR", SpeechModel.X160.slot, null),
    BALANCED("均衡", "X-ASR + Qwen 0.6B", SpeechModel.X160.slot, SpeechModel.SMALL),
    PRECISE("精准", "X-ASR + Qwen 1.7B", SpeechModel.X160.slot, SpeechModel.LARGE);

    final String label, description, preview;
    final SpeechModel verifier;

    Recognition(String label, String description, String preview, SpeechModel verifier) {
        this.label = label;
        this.description = description;
        this.preview = preview;
        this.verifier = verifier;
    }

    static String[] labels() {
        Recognition[] options = values();
        String[] result = new String[options.length];
        for (int i = 0; i < options.length; ++i)
            result[i] = options[i].label + "  ·  " + options[i].description;
        return result;
    }

    String unsupported(String language, int mode) {
        if (this == CLASSIC) return null;
        if (!"auto".equals(language) && !"zh".equals(language) && !"en".equals(language))
            return "X-ASR 仅支持自动检测、中文和英语。请调整语言或改用经典";
        if (mode == 3) return "X-ASR 不支持语音直接译英。请选择原文或改用经典";
        return null;
    }

    String missing(Session session) {
        if (!session.has(preview)) return this == CLASSIC
                ? "请导入 Whisper Base Q5 或 Paraformer，或切换已安装的方案"
                : "请先在主应用导入 X-ASR 160 ms 或 480 ms";
        if (verifier != null && !session.has(verifier.slot))
            return "请导入 " + verifier.label + " 或选择极速";
        return null;
    }

    long minimumAvailable() {
        return this == PRECISE ? 4_500_000_000L : this == BALANCED ? 3_000_000_000L : 800_000_000L;
    }

    // Run before opening the microphone on the serial speech worker.
    String resourceError(Context app) {
        if (this == CLASSIC) return null;
        File dir = app.getNoBackupFilesDir();
        long first = new File(dir, preview).length();
        long second = verifier == null ? 0 : new File(dir, verifier.slot).length();
        long scratch = first + second + (128L << 20);
        String advice = verifier == null ? "请改用经典方案的 Base Q5 或 Paraformer" : "请改用极速或释放内存";
        if (app.getCacheDir().getUsableSpace() < scratch)
            return "展开模型需要约 " + gigabytes(scratch) + " 可用空间，请清理存储";
        ActivityManager manager = app.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(info);
        // A 1 GB verifier file consumed over 2 GB at load with the first-pass engine.
        long budget = info.threshold + Math.max(minimumAvailable(), first + second + (384L << 20));
        if (info.lowMemory || info.availMem < budget)
            return "内存不足，可用 " + gigabytes(info.availMem) + "，预计需要 " + gigabytes(budget) + "。" + advice;
        if (verifier != null && manager.isLowRamDevice()) return "低内存设备不启用校对，请改用极速";
        return null;
    }

    private static String gigabytes(long bytes) {
        return String.format(Locale.ROOT, "%.2f GB", bytes / 1e9);
    }
}
