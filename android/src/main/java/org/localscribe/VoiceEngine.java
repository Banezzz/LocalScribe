package org.localscribe;

import android.content.Context;
import java.io.*;
import java.security.*;
import java.util.Arrays;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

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
            return files != null && Arrays.asList(files).containsAll(Arrays.asList("speaker.onnx", "separate.onnx", "segment.onnx"));
        } catch (IOException e) { return false; }
    }

    private static byte[] stage(Context context, String filename, JSONObject info) throws Exception {
        String digest = info.getString("sha256");
        long length = info.getLong("bytes");
        if (!digest.matches("[0-9a-f]{64}") || length < 1024 || length > (128L << 20))
            throw new IOException();
        File dir = new File(context.getNoBackupFilesDir(), "voice-weights");
        if (!dir.isDirectory() && !dir.mkdir()) throw new IOException();
        File target = new File(dir, digest + ".onnx");
        if (!target.isFile() || target.length() != length) {
            if (dir.getUsableSpace() < length + (32L << 20))
                throw new VoiceGate.Problem("声纹模型展开空间不足，请释放约 200 MB");
            File work = new File(dir, "pending");
            try {
                MessageDigest hash = MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[262144];
                long total = 0;
                try (InputStream src = context.getAssets().open(filename);
                     FileOutputStream out = new FileOutputStream(work)) {
                    for (int n; (n = src.read(buf)) != -1;) {
                        total += n;
                        if (total > length) throw new IOException();
                        hash.update(buf, 0, n);
                        out.write(buf, 0, n);
                    }
                }
                StringBuilder hex = new StringBuilder(64);
                for (byte b : hash.digest())
                    hex.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
                if (total != length || !digest.contentEquals(hex) || !work.renameTo(target))
                    throw new IOException();
            } finally { work.delete(); }
        }
        return target.getAbsolutePath().getBytes(UTF_8);
    }

    VoiceEngine(Context context, boolean separate) throws IOException {
        try (Reader reader = new InputStreamReader(context.getAssets().open("voice.json"), UTF_8)) {
            StringBuilder manifest = new StringBuilder();
            char[] chars = new char[2048];
            for (int n; (n = reader.read(chars)) != -1;) manifest.append(chars, 0, n);
            JSONArray models = new JSONArray(manifest.toString());
            byte[] speaker = null, segment = null, separator = new byte[0];
            for (int i = 0; i < models.length(); ++i) {
                JSONObject info = models.getJSONObject(i);
                String name = info.getString("file");
                if ("speaker.onnx".equals(name)) speaker = stage(context, name, info);
                if ("segment.onnx".equals(name)) segment = stage(context, name, info);
                if (separate && "separate.onnx".equals(name)) separator = stage(context, name, info);
            }
            if (speaker == null || segment == null || separate && separator.length == 0) throw new IOException();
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
