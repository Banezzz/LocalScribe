package org.localscribe;

import android.app.ActivityManager;
import android.content.Context;
import java.io.IOException;
import java.util.Arrays;

// Owned by one AudioStream and used only on the serial recognition worker.
final class VoiceSession implements AutoCloseable {
    private final Context app;
    private final VoiceProfile profile;
    private final boolean separate;
    private VoiceEngine engine;
    private VoiceGate gate;
    private final Runnable separating;

    VoiceSession(Context context, VoiceProfile profile, boolean separate, Runnable separating) {
        this.separating = separating;
        this.app = context;
        this.profile = profile;
        this.separate = separate;
    }

    String unavailable(Recognition recognition) {
        ActivityManager manager = app.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(info);
        long speakerBudget = separate ? 1_050_000_000L : 320_000_000L;
        long recognizerBudget = recognition == Recognition.CLASSIC
                ? Math.max(500_000_000L, new java.io.File(app.getNoBackupFilesDir(), Session.ASR).length() * 2)
                : recognition.minimumAvailable();
        if (info.lowMemory || info.availMem < info.threshold + speakerBudget + recognizerBudget ||
                (separate && manager.isLowRamDevice()))
            return separate ? "内存不足，请在偏好关闭双人分离或释放内存"
                    : "内存不足，无法核对声纹";
        return null;
    }

    void open() throws IOException {
        if (!profile.enabled()) throw new VoiceGate.Problem("声纹状态已改变，请重试");
        float[] record = profile.load(VoiceEngine.VERSION);
        try {
            engine = new VoiceEngine(app, separate);
            gate = new VoiceGate(engine, record, separate);
            gate.onSeparation(separating);
        } finally { Arrays.fill(record, 0f); }
    }

    float[] filter(float[] samples, int length, boolean end) throws IOException {
        return gate.filter(samples, length, end);
    }

    boolean requiresReview() { return gate != null && gate.requiresReview(); }

    @Override public void close() {
        if (gate != null) gate.close();
        if (engine != null) engine.close();
        engine = null;
    }
}
