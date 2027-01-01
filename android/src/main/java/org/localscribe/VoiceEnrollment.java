package org.localscribe;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.SystemClock;
import java.io.*;
import java.util.Arrays;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

final class VoiceEnrollment {
    interface Meter { void progress(int level, int remainingMs); }
    private final float[][] samples = new float[VoiceGate.TAKES][];
    private int count;
    private volatile boolean cancelled;
    private static final int RATE = VoiceGate.RATE;

    int step() { return Math.min(count, VoiceGate.TAKES - 1); }

    synchronized void cancel() {
        cancelled = true;
        clear();
    }

    private void clear() {
        for (int i = 0; i < samples.length; ++i) {
            if (samples[i] != null) Arrays.fill(samples[i], 0f);
            samples[i] = null;
        }
        count = 0;
    }

    // Only the binding action records a sample. Reading non-blocking frames
    // releases the recorder promptly if permission is revoked or the app leaves.
    private void capture(float[] audio, BooleanSupplier active, Meter meter) throws IOException {
        int input = AudioFormat.CHANNEL_IN_MONO;
        int format = AudioFormat.ENCODING_PCM_16BIT;
        int min = AudioRecord.getMinBufferSize(RATE, input, format);
        if (min <= 0) throw new VoiceGate.Problem("麦克风不可用，请检查录音设备");
        short[] frame = new short[1600];
        AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                RATE, input, format, Math.max(min, RATE));
        try {
            if (cancelled || !active.getAsBoolean()) throw new InterruptedIOException();
            mic.startRecording();
            long until = SystemClock.elapsedRealtime() + 6500;
            int n = 0, last = 0, peak = 0;
            while (n < audio.length) {
                if (cancelled || !active.getAsBoolean()) throw new InterruptedIOException();
                if (SystemClock.elapsedRealtime() > until || mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                    throw new VoiceGate.Problem("录音中断，请重录这一段");
                int read = mic.read(frame, 0, Math.min(frame.length, audio.length - n), AudioRecord.READ_NON_BLOCKING);
                if (read < 0) throw new VoiceGate.Problem("无法读取麦克风");
                if (read == 0) { LockSupport.parkNanos(8_000_000L); continue; }
                for (int i = 0; i < read; ++i) {
                    audio[n++] = frame[i] / 32768f;
                    peak = Math.max(peak, Math.abs((int)frame[i]));
                }
                if (n - last >= 1200 || n == audio.length) {
                    meter.progress(Math.min(100, peak / 120), (audio.length - n) / 16);
                    peak = 0;
                    last = n;
                }
            }
        } finally {
            Arrays.fill(frame, (short)0);
            mic.release();
        }
    }

    boolean next(Context context, VoiceProfile profile, BooleanSupplier active, Meter meter) throws IOException {
        float[] audio = new float[4 * RATE];
        float[] speech = null, vector = null, template = null;
        try {
            capture(audio, active, meter);
            speech = VoiceGate.speech(audio, true);
            if (cancelled || !active.getAsBoolean()) throw new InterruptedIOException();
            try (VoiceEngine engine = new VoiceEngine(context, new byte[0])) {
                VoiceGate.Activity activity = VoiceGate.activity(engine.activity(speech));
                if (activity == VoiceGate.Activity.MULTIPLE)
                    throw new VoiceGate.Problem("检测到多人声音，请独自朗读这一段");
                if (activity != VoiceGate.Activity.SINGLE)
                    throw new VoiceGate.Problem("没有听清，请靠近麦克风重试");
                vector = engine.embedding(speech);
            }
            synchronized (this) {
                if (cancelled || !active.getAsBoolean()) throw new InterruptedIOException();
                VoiceGate.compatible(samples, count, vector);
                if (count + 1 < samples.length) {
                    samples[count++] = vector;
                    vector = null;
                    return false;
                }
                samples[count] = vector;
                template = VoiceGate.template(samples);
                samples[count] = null;
            }
            if (cancelled || !active.getAsBoolean()) throw new InterruptedIOException();
            profile.save(VoiceEngine.VERSION, template, () -> !cancelled && active.getAsBoolean());
            synchronized (this) { clear(); }
            return true;
        } finally {
            Arrays.fill(audio, 0f);
            if (speech != null) Arrays.fill(speech, 0f);
            if (vector != null) Arrays.fill(vector, 0f);
            if (template != null) Arrays.fill(template, 0f);
        }
    }
}
