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
    private static native long open(byte[] cache, byte[] model, byte[] lang, int mode, byte[] terms);
    private static native byte[] feed(long state, float[] samples, int count, boolean last);
    private static native void close(long state);

    interface Events {
        void meter(int peak, int seconds);
        void partial(String text);
        void stopped();
    }

    private static final int RATE = 16000, CHUNK = RATE * 2;
    private final ArrayBlockingQueue<short[]> queue = new ArrayBlockingQueue<>(12);
    private final BooleanSupplier active, recording;
    private final int limit;
    private final Events events;
    private volatile boolean closed, done;
    private volatile String failure;

    AudioStream(BooleanSupplier active, BooleanSupplier recording, int seconds, Events events) {
        this.active = active;
        this.recording = recording;
        this.limit = seconds * RATE;
        this.events = events;
    }

    private void capture() {
        short[] frame = new short[CHUNK];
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
            int filled = 0, count = 0;
            while (!closed && active.getAsBoolean() && recording.getAsBoolean() && count < limit) {
                int read = mic.read(frame, filled, Math.min(1600, Math.min(limit - count, CHUNK - filled)));
                if (read <= 0) throw new IllegalStateException();
                int peak = 0;
                for (int i = filled; i < filled + read; ++i)
                    peak = Math.max(peak, Math.abs((int) frame[i]));
                count += read;
                filled += read;
                events.meter(Math.min(100, peak / 120), count / RATE);
                if (filled == CHUNK) {
                    if (!queue.offer(frame)) {
                        failure = "识别跟不上录音，已停止。请选用更小的语音模型";
                        return;
                    }
                    filled = 0;
                    frame = new short[CHUNK];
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
            if (mic != null) mic.release();
            Arrays.fill(frame, (short) 0);
            events.stopped();
            done = true;
        }
    }

    byte[] transcribe(byte[] cache, byte[] model, byte[] language, int mode, byte[] terms)
            throws InterruptedException {
        Thread reader = new Thread(this::capture, "microphone");
        // Up to 24 seconds of queued audio. Drain a backlog in bounded batches.
        float[] batch = new float[CHUNK * 12];
        long state = open(cache, model, language, mode, terms);
        if (state == 0) return new byte[]{2};
        try {
            reader.start();
            while (active.getAsBoolean() && failure == null) {
                short[] frame = queue.poll(100, TimeUnit.MILLISECONDS);
                if (frame == null && !done) continue;
                if (frame == null) frame = queue.poll();
                if (failure != null) break;
                if (frame == null) return feed(state, batch, 0, true);
                int n = 0;
                while (frame != null) {
                    for (short sample : frame) batch[n++] = sample / 32768f;
                    Arrays.fill(frame, (short) 0);
                    frame = n + CHUNK <= batch.length ? queue.poll() : null;
                }
                boolean last = done && queue.isEmpty();
                if (failure != null || !active.getAsBoolean()) break;
                byte[] result = feed(state, batch, n, last);
                Arrays.fill(batch, 0, n, 0f);
                if (last || result[0] != 0) return result;
                if (result.length > 1) {
                    events.partial(new String(result, 1, result.length - 1, UTF_8));
                    Arrays.fill(result, (byte) 0);
                }
            }
            return new byte[]{5};
        } finally {
            closed = true;
            close(state);
            Arrays.fill(batch, 0f);
            reader.join();
            short[] frame;
            while ((frame = queue.poll()) != null) Arrays.fill(frame, (short) 0);
        }
    }

    String error() { return failure; }
}
