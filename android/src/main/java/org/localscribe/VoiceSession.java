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

    void open() throws IOException {
        ActivityManager manager = app.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(info);
        long speakerBudget = separate ? 1050_000_000L : 320_000_000L;
        if (info.lowMemory || info.availMem < info.threshold + speakerBudget ||
                (separate && manager.isLowRamDevice()))
            throw new VoiceGate.Problem(separate ? "内存不足，请在偏好关闭双人分离或释放内存"
                    : "内存不足，无法核对声纹");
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
