package org.localscribe;

import android.content.Context;
import java.io.*;
import java.util.Arrays;

// Only public, immutable weights are materialized here. Per-recording audio and
// the private enrollment template never go through the model asset pipeline.
final class VoiceEngine implements VoiceGate.Backend, AutoCloseable {
    static final String VERSION = "eres2net-base-3dspeaker-16k-f1ee61be04000b50/v1";
    static final String SEPARATION = "voice.separate";
    private static native long open(byte[] speakerPath, byte[] separatorPath, byte[] segmentPath);
    private static native float[] segments(long handle, float[] samples);
    private static native float[] embed(long handle, float[] samples);
    private static native float[] split(long handle, float[] samples);
    private static native void close(long handle);

    private long handle;

    static boolean available(Context context) {
        try {
            String[] files = context.getAssets().list("");
            return files != null && Arrays.asList(files).containsAll(Arrays.asList("speaker.onnx", "segment.onnx"));
        } catch (IOException e) { return false; }
    }

    private static byte[] stage(Context context, String filename) throws IOException {
        return VoiceWeight.load(context, filename).bundled(() -> context.getAssets().open(filename));
    }

    VoiceEngine(Context context, byte[] separator) throws IOException {
        try {
            byte[] speaker = stage(context, "speaker.onnx");
            byte[] segment = stage(context, "segment.onnx");
            handle = open(speaker, separator, segment);
            if (handle == 0) throw new IOException();
        } catch (VoiceGate.Problem e) {
            throw e;
        } catch (Exception | LinkageError e) {
            close();
            throw new VoiceGate.Problem("本机声纹引擎不可用，已停止听写。请检查安装包");
        }
    }

    @Override public float[] embedding(float[] audio) throws IOException {
        float[] value = embed(handle, audio);
        if (!VoiceGate.unit(value)) throw new VoiceGate.Problem("声音特征不足，请靠近麦克风重试");
        return value;
    }

    @Override public float[] activity(float[] audio) throws IOException {
        return segments(handle, audio);
    }

    @Override public float[] separate(float[] audio) throws IOException {
        float[] value = split(handle, audio);
        if (value == null || value.length != 2 * audio.length)
            throw new VoiceGate.Problem("双人分离失败，已停止听写。可在偏好中改用声纹筛选");
        return value;
    }

    @Override public void close() {
        if (handle != 0) close(handle);
        handle = 0;
    }
}
