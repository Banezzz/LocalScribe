package org.localscribe;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Process;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static java.nio.charset.StandardCharsets.UTF_8;

// One producer owns the microphone. Only Session.WORK touches the stream handle.
final class AudioStream {
    private static native long open(byte[] cache, byte[] model, byte[] verifier, byte[] lang,
                                    int mode, byte[] terms);
    private static native byte[] review(long state);
    private static native byte[] feed(long state, float[] samples, int count, boolean last);
    private static native void close(long state);

    interface Events {
        void meter(int peak, int seconds, boolean loading);
        void partial(String text);
        void stopped();
    }

    private static final int RATE = 16000, BACKLOG = 24 * RATE;
    private final ArrayBlockingQueue<short[]> queue;
    private final int chunk, readSize;
    private final byte[] verifier;
    private final VoiceSession voice;
    private int reviewFlags;
    private String original = "";
    private final BooleanSupplier active, recording;
    private final int limit;
    private final Events events;
    private volatile boolean closed, done, loading = true;
    private volatile String failure;

    AudioStream(BooleanSupplier active, BooleanSupplier recording, int seconds, byte[] verifier, VoiceSession voice,
                Events events) {
        this.verifier = verifier;
        this.voice = voice;
        chunk = verifier == null && voice == null ? RATE * 2 : RATE * 160 / 1000;
        readSize = verifier == null ? 1600 : chunk;
        queue = new ArrayBlockingQueue<>(BACKLOG / chunk);
        this.active = active;
        this.recording = recording;
        this.limit = seconds * RATE;
        this.events = events;
    }

    private void capture() {
        short[] frame = new short[chunk];
        AudioRecord mic = null;
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            int channel = AudioFormat.CHANNEL_IN_MONO;
            int format = AudioFormat.ENCODING_PCM_16BIT;
            int min = AudioRecord.getMinBufferSize(RATE, channel, format);
            if (min <= 0) throw new IllegalStateException();
            mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    RATE, channel, format, Math.max(min, RATE));
            if (!active.getAsBoolean() || !recording.getAsBoolean() || closed) return;
            mic.startRecording();
            if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                throw new IllegalStateException();
            events.meter(0, 0, loading);
            int filled = 0, count = 0, peak = 0, measured = 0;
            while (!closed && active.getAsBoolean() && recording.getAsBoolean() && count < limit) {
                int read = mic.read(frame, filled, Math.min(readSize, Math.min(limit - count, chunk - filled)),
                        AudioRecord.READ_NON_BLOCKING);
                if (read < 0 || mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                    throw new IllegalStateException();
                if (read == 0) {
                    // A silent or unavailable device must not pin the mic after cancellation.
                    java.util.concurrent.locks.LockSupport.parkNanos(8_000_000L);
                    continue;
                }
                for (int i = filled; i < filled + read; ++i)
                    peak = Math.max(peak, Math.abs((int) frame[i]));
                count += read;
                filled += read;
                if (count - measured >= readSize) {
                    events.meter(Math.min(100, peak / 120), count / RATE, loading);
                    measured = count;
                    peak = 0;
                }
                if (filled == chunk) {
                    if (!queue.offer(frame)) {
                        failure = "识别跟不上录音，已停止。请选用更小的语音模型";
                        return;
                    }
                    filled = 0;
                    frame = new short[chunk];
                }
            }
            if (filled > 0 && !closed && active.getAsBoolean()) {
                short[] tail = Arrays.copyOf(frame, filled);
                if (!queue.offer(tail)) {
                    Arrays.fill(tail, (short) 0);
                    failure = "录音积压，已停止。请选用更小的语音模型";
                }
            }
        } catch (RuntimeException e) {
            failure = "无法录音，请检查麦克风和权限";
        } finally {
            try {
                if (mic != null) mic.release();
            } finally {
                Arrays.fill(frame, (short) 0);
                if (!active.getAsBoolean() || failure != null || closed) clearQueue();
                done = true;
                events.stopped();
            }
        }
    }

    byte[] transcribe(byte[] cache, byte[] model, byte[] language, int mode, byte[] terms)
            throws InterruptedException {
        Thread reader = new Thread(this::capture, "microphone");
        // Classic models can coalesce a backlog. X-ASR always gets incremental 160 ms frames.
        float[] batch = new float[verifier == null && voice == null ? BACKLOG : chunk];
        long state = 0;
        try {
            // Capture the first syllable while native weights load. The producer never
            // touches the stream handle or waits for the decoder.
            if (!active.getAsBoolean() || !recording.getAsBoolean()) return new byte[]{3};
            reader.start();
            if (voice != null) voice.open();
            if (!active.getAsBoolean()) return new byte[]{5};
            state = open(cache, model, verifier, language, mode, terms);
            if (state == 0) return new byte[]{2};
            loading = false;
            while (active.getAsBoolean() && failure == null) {
                short[] frame = queue.poll(100, TimeUnit.MILLISECONDS);
                if (frame == null && !done) continue;
                if (frame == null) frame = queue.poll();
                if (failure != null || !active.getAsBoolean()) {
                    if (frame != null) Arrays.fill(frame, (short) 0);
                    break;
                }
                // After a stop that lands on a chunk boundary, finish once with n == 0.
                int n = 0;
                while (frame != null) {
                    for (short sample : frame) batch[n++] = sample / 32768f;
                    Arrays.fill(frame, (short) 0);
                    frame = n + chunk <= batch.length ? queue.poll() : null;
                }
                boolean last = done && queue.isEmpty();
                if (failure != null || !active.getAsBoolean()) break;
                byte[] result;
                if (voice == null) {
                    result = feed(state, batch, n, last);
                    Arrays.fill(batch, 0, n, 0f);
                } else {
                    // Nothing reaches any recognizer, even a provisional one, without a vote.
                    float[] approved = voice.filter(batch, n, last);
                    Arrays.fill(batch, 0, n, 0f);
                    if (approved == null && !last) continue;
                    try {
                        if (!active.getAsBoolean() || failure != null) return new byte[]{5};
                        result = approved == null ? feed(state, batch, 0, true)
                                : feed(state, approved, approved.length, last);
                    } finally { if (approved != null) Arrays.fill(approved, 0f); }
                }
                if (result[0] != 0) return result;
                if (last) {
                    byte[] initial = review(state);
                    reviewFlags = initial[0] & 255;
                    original = new String(initial, 1, initial.length - 1, UTF_8);
                    Arrays.fill(initial, (byte) 0);
                    return result;
                }
                if (result.length > 1) {
                    events.partial(new String(result, 1, result.length - 1, UTF_8));
                    Arrays.fill(result, (byte) 0);
                }
            }
            return new byte[]{5};
        } catch (java.io.IOException | LinkageError e) {
            failure = e instanceof VoiceGate.Problem ? e.getMessage() : "声纹核对失败，已停止听写。请检查声纹或重新绑定";
            return new byte[]{5};
        } finally {
            closed = true;
            try {
                reader.join();
            } finally {
                clearQueue();
                Arrays.fill(batch, 0f);
                if (state != 0) close(state);
                if (voice != null) voice.close();
            }
        }
    }

    void abort() {
        // The microphone may already have stopped while native open is still running.
        // Discard the bounded PCM queue now; only the decoder worker may close its handle.
        closed = true;
        clearQueue();
    }

    private void clearQueue() {
        short[] frame;
        while ((frame = queue.poll()) != null) Arrays.fill(frame, (short) 0);
    }

    boolean voiceReview() { return voice != null && voice.requiresReview(); }
    int reviewFlags() { return reviewFlags; }
    String original() { return original; }
    String error() { return failure; }
}
