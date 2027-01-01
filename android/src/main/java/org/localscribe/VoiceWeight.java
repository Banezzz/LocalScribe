package org.localscribe;

import android.content.Context;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// The existing digest-based paths also recognize models installed before the upgrade.
final class VoiceWeight {
    interface Source { InputStream open() throws IOException; }

    final String url;
    final long bytes;
    private final byte[] digest = new byte[32];
    private final File target;
    private volatile boolean damaged;

    static VoiceWeight load(Context app, String filename) throws IOException {
        try (Reader reader = new InputStreamReader(app.getAssets().open("voice.json"), UTF_8)) {
            StringBuilder manifest = new StringBuilder();
            char[] chars = new char[2048];
            for (int n; (n = reader.read(chars)) != -1;) manifest.append(chars, 0, n);
            JSONArray models = new JSONArray(manifest.toString());
            for (int i = 0; i < models.length(); ++i) {
                JSONObject info = models.getJSONObject(i);
                if (filename.equals(info.getString("file")))
                    return new VoiceWeight(new File(app.getNoBackupFilesDir(), "voice-weights"), info);
            }
        } catch (JSONException e) { throw new IOException(e); }
        throw new IOException("缺少声纹模型清单");
    }

    VoiceWeight(File dir, JSONObject info) throws IOException, JSONException {
        bytes = info.getLong("bytes");
        String hex = info.getString("sha256");
        if (bytes < 1024 || bytes > (128L << 20) || !hex.matches("[0-9a-f]{64}"))
            throw new IOException("声纹模型清单无效");
        for (int i = 0; i < digest.length; i++)
            digest[i] = (byte)Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        target = new File(dir, hex + ".onnx");
        url = info.optString("url");
        if ("separate.onnx".equals(info.getString("file")) &&
                (!"separator".equals(info.getString("role")) ||
                 !url.matches("https://huggingface[.]co/[A-Za-z0-9_-]+/[A-Za-z0-9_-]+/resolve/[0-9a-f]{40}/[A-Za-z0-9._-]+[.]onnx")))
            throw new IOException("双人分离模型来源无效");
    }

    boolean present() { return !damaged && target.isFile() && target.length() == bytes; }

    private boolean valid(File file) throws IOException {
        if (!file.isFile() || file.length() != bytes) return false;
        MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException(e); }
        byte[] buf = new byte[262144];
        try (InputStream input = new FileInputStream(file)) {
            for (int n; (n = input.read(buf)) != -1;) sha.update(buf, 0, n);
        }
        return MessageDigest.isEqual(sha.digest(), digest);
    }

    byte[] checkedPath() throws IOException {
        damaged = !valid(target);
        if (damaged) throw new IOException("模型缺失或损坏");
        return target.getAbsolutePath().getBytes(UTF_8);
    }

    byte[] bundled(Source assets) throws IOException {
        if (!valid(target)) install(assets, this, percent -> {});
        return target.getAbsolutePath().getBytes(UTF_8);
    }

    // Session.WORK is the only writer. Close the provider and verify the staged file
    // before ordering the final cancellation check and replacement with Session.cancel.
    void install(Source source, Object lock, ModelPack.Progress progress) throws IOException {
        File dir = target.getParentFile();
        if (!dir.isDirectory() && !dir.mkdir()) throw new IOException();
        File work = new File(dir, "pending");
        // Reclaim an interrupted import before checking free space for a retry.
        Files.deleteIfExists(work.toPath());
        if (dir.getUsableSpace() < bytes + (16L << 20))
            throw new VoiceGate.Problem("声纹模型空间不足，请释放空间后重试");
        try {
            byte[] buf = new byte[262144];
            long total = 0;
            try (InputStream input = source.open(); FileOutputStream output = new FileOutputStream(work)) {
                if (input == null) throw new IOException();
                for (int n; (n = input.read(buf)) != -1;) {
                    total += n;
                    if (n == 0) throw new IOException();
                    if (total > bytes) throw new VoiceGate.Problem("模型文件过大，请重新选择对应文件");
                    output.write(buf, 0, n);
                    progress.update((int)(total * 99 / bytes));
                }
                if (total != bytes) throw new VoiceGate.Problem("模型文件不完整，请重新下载后导入");
                output.getFD().sync();
            }
            if (!valid(work)) throw new VoiceGate.Problem("模型校验失败，请重新下载后导入");
            synchronized (lock) {
                progress.update(100);
                Files.move(work.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
                damaged = false;
            }
        } finally { work.delete(); }
    }
}
