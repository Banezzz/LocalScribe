package org.localscribe;

import android.content.res.AssetManager;
import java.io.*;
import java.net.URI;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.apache.commons.compress.archivers.tar.*;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Fixed catalog only. Sources are SAF streams or immutable APK assets. */
final class ModelPack {
    interface Source { InputStream open(String url) throws IOException; }
    interface Progress { void update(int percent) throws IOException; }

    static final String STARTER = "x-asr-160.lsasr";
    final String id, name;
    final long bytes;
    final int tag;
    private static final long MIB = 1024L * 1024;
    private static volatile Set<String> approved = Collections.emptySet();
    private final Part[] sources;
    private final String[] members;
    private final boolean archived;
    private final byte[] starterDigest;

    private static byte[] sha256(JSONObject item) throws IOException, JSONException {
        String hex = item.getString("sha256");
        if (!hex.matches("[0-9a-f]{64}")) throw new IOException("模型校验值无效");
        byte[] digest = new byte[32];
        for (int i = 0; i < digest.length; i++)
            digest[i] = (byte)Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return digest;
    }

    private static final class Part {
        final String url, filename;
        final long size;
        final byte[] digest;

        Part(JSONObject item, boolean archive) throws IOException, JSONException {
            url = item.getString("url");
            URI uri;
            try { uri = URI.create(url); }
            catch (IllegalArgumentException ex) { throw new IOException("模型来源无效"); }
            String prefix = archive
                ? "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
                : "https://huggingface.co/";
            if (!url.startsWith(prefix) || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || !safeName(uri.getPath().substring(1)))
                throw new IOException("模型来源无效");
            filename = url.substring(url.lastIndexOf('/') + 1);
            size = item.has("size") ? item.getLong("size") : item.getLong("bytes");
            if (size <= 0 || size > 3 * 1024 * MIB
                    || !filename.matches("[a-zA-Z0-9._-]+") || (archive && !filename.endsWith(".tar.bz2")))
                throw new IOException("模型来源无效");
            digest = sha256(item);
        }
    }

    static boolean approved(String url) { return approved.contains(url); }

    static ModelPack[] load(AssetManager assets) throws IOException {
        List<ModelPack> result = new ArrayList<>();
        Set<String> urls = new HashSet<>(), ids = new HashSet<>();
        Set<Integer> tags = new HashSet<>();
        for (String file : new String[] {"dual.json", "onnx.json"}) {
            try (Reader reader = new InputStreamReader(assets.open(file), UTF_8)) {
                StringBuilder json = new StringBuilder();
                char[] buf = new char[4096];
                for (int count; (count = reader.read(buf)) != -1;) json.append(buf, 0, count);
                JSONArray array = new JSONArray(json.toString());
                for (int i = 0; i < array.length(); ++i) {
                    ModelPack pack = new ModelPack(array.getJSONObject(i));
                    if (!tags.add(pack.tag) || !ids.add(pack.id)) throw new IOException("模型清单重复");
                    Collections.addAll(urls, pack.urls());
                    result.add(pack);
                }
            } catch (JSONException ex) {
                throw new IOException("无法解析内置模型清单");
            }
        }
        approved = Collections.unmodifiableSet(urls);
        return result.toArray(new ModelPack[0]);
    }

    ModelPack(JSONObject item) throws IOException, JSONException {
        id = item.getString("id");
        name = item.getString("name");
        tag = item.getInt("tag");
        bytes = item.getLong("bytes");
        archived = item.has("archive");
        if (tag < 1 || tag > 6 || !id.matches("[a-zA-Z0-9._-]+")
                || !item.getString("filename").equals(id + ".lsasr")
                || bytes < 13 || bytes > 3 * 1024 * MIB || archived == item.has("parts"))
            throw new IOException("模型清单无效");
        starterDigest = archived && tag == 3 && STARTER.equals(item.getString("filename"))
                ? sha256(item) : null;

        JSONArray files = tag <= 2 ? null : item.getJSONArray("files");
        members = new String[files == null ? 2 : files.length()];
        if (members.length == 0 || members.length > 16) throw new IOException("模型组件数量无效");
        JSONArray parts = archived ? null : item.getJSONArray("parts");
        if (archived && files == null || !archived && parts.length() != members.length)
            throw new IOException("模型组件不匹配");
        sources = new Part[archived ? 1 : members.length];
        if (archived) sources[0] = new Part(item.getJSONObject("archive"), true);

        Set<String> seen = new HashSet<>(), names = new HashSet<>();
        long expected = files == null ? 13 : 5 + 8L * members.length;
        for (int i = 0; i < members.length; ++i) {
            String member = files == null ? parts.getJSONObject(i).getString("filename") : files.getString(i);
            if (!safeName(member) || !seen.add(member)) throw new IOException("重复或无效的模型组件");
            members[i] = member;
            if (archived) continue;
            JSONObject spec = parts.getJSONObject(i);
            Part source = new Part(spec, false);
            if ((files != null && !member.equals(spec.getString("name")))
                    || !source.url.endsWith("/" + member) || !names.add(source.filename))
                throw new IOException("模型组件不匹配");
            sources[i] = source;
            expected += source.size;
        }
        if (!archived && expected != bytes) throw new IOException("模型长度不匹配");
    }

    String[] urls() {
        String[] result = new String[sources.length];
        for (int i = 0; i < result.length; ++i) result[i] = sources[i].url;
        return result;
    }

    String[] filenames() {
        String[] result = new String[sources.length];
        for (int i = 0; i < result.length; ++i) result[i] = sources[i].filename;
        return result;
    }

    long requiredSpace() {
        // Delete the verified archive before assembling the ordered files.
        return bytes + (archived ? Math.max(bytes, sources[0].size) : 0L) + 16 * MIB;
    }

    private static boolean safeName(String name) {
        if (name.isEmpty() || name.length() > 1024 || name.indexOf('\\') >= 0
                || name.indexOf(':') >= 0 || name.indexOf('\0') >= 0) return false;
        for (String segment : name.split("/", -1))
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) return false;
        return true;
    }

    private static void littleEndian(OutputStream out, long value, int width) throws IOException {
        for (int i = 0; i < width; ++i) {
            out.write((int)value & 255);
            value >>>= 8;
        }
    }

    private static final class Transfer {
        private final byte[] buffer = new byte[256 * 1024];
        private final Progress progress;
        private long total;
        private long done, reported, lastReport;

        Transfer(Progress progress, long total) {
            this.progress = progress;
            this.total = total;
        }

        // Reading one byte past the declared boundary rejects oversized sources.
        void copy(InputStream input, OutputStream out, long remaining, byte[] digest) throws IOException {
            MessageDigest hash = null;
            if (digest != null) {
                try { hash = MessageDigest.getInstance("SHA-256"); }
                catch (NoSuchAlgorithmException ex) { throw new IOException("无法计算 SHA-256"); }
            }
            while (remaining > 0) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                int count = input.read(buffer, 0, (int)Math.min(buffer.length, remaining));
                if (count <= 0) throw new EOFException("模型文件不完整");
                if (hash != null) hash.update(buffer, 0, count);
                if (out != null) out.write(buffer, 0, count);
                if (out != null) done += count;
                remaining -= count;
                long now = System.nanoTime();
                if (remaining == 0 || done - reported >= MIB || now - lastReport >= 150_000_000L) {
                    reported = done;
                    lastReport = now;
                    progress.update((int)(done * 99 / total));
                }
            }
            if (input.read() != -1) throw new IOException("模型文件超出预期长度");
            if (hash != null && !MessageDigest.isEqual(digest, hash.digest()))
                throw new IOException("模型文件 SHA-256 校验失败");
        }

        void fetch(Source source, Part part, OutputStream out) throws IOException {
            try (InputStream input = source.open(part.url)) {
                if (input == null) throw new IOException("无法打开模型来源");
                copy(input, out, part.size, part.digest);
            }
        }
    }

    // Only opaque, app-private names are created on disk. Archive paths are lookup keys.
    private static final class Staging implements Closeable {
        private final File root;
        private final List<File> owned = new ArrayList<>();
        Staging(File root) { this.root = root; }
        File create() throws IOException {
            File file = File.createTempFile("lsa-", ".part", root);
            owned.add(file);
            return file;
        }
        public void close() throws IOException {
            IOException problem = null;
            for (File file : owned) {
                try { Files.deleteIfExists(file.toPath()); }
                catch (IOException ex) { problem = ex; }
            }
            if (problem != null) throw problem;
        }
    }

    boolean isStarter() { return starterDigest != null; }

    long starterSpace() { return bytes + 16 * MIB; }

    private static File prepare(File out, long required) throws IOException {
        File root = out.getAbsoluteFile().getParentFile();
        if (root == null || !root.isDirectory() || out.exists()) throw new IOException("输出位置不可用");
        if (root.getUsableSpace() < required) throw new ModelCopy.Problem("本机可用空间不足，请清理存储后重试");
        return root;
    }

    // AssetManager inflates the assembled model once. Publish only the verified file.
    void copyStarter(File out, Source asset, Progress progress) throws IOException {
        if (!isStarter()) throw new IOException("内置模型无效");
        try (Staging stage = new Staging(prepare(out, starterSpace()))) {
            progress.update(0);
            File result = stage.create();
            try (InputStream input = asset.open(STARTER);
                 OutputStream payload = new FileOutputStream(result)) {
                if (input == null) throw new IOException("无法打开内置模型");
                new Transfer(progress, bytes).copy(input, payload, bytes, starterDigest);
            }
            progress.update(100);
            Files.move(result.toPath(), out.toPath());
        }
    }

    void build(File out, Source source, Progress progress) throws IOException {
        File root = prepare(out, requiredSpace());
        progress.update(0);
        Transfer transfer = new Transfer(progress, archived ? 2 * bytes + sources[0].size : bytes);
        try (Staging stage = new Staging(root)) {
            File result = stage.create();
            try (OutputStream payload = new BufferedOutputStream(new FileOutputStream(result))) {
                payload.write((tag < 3 ? "LSA1" : "LSA2").getBytes(UTF_8));
                payload.write(tag);
                if (archived) {
                    File archive = stage.create();
                    try (OutputStream compressed = new BufferedOutputStream(new FileOutputStream(archive))) {
                        transfer.fetch(source, sources[0], compressed);
                    }
                    File[] files = extract(new FileInputStream(archive), transfer, stage, payload);
                    Files.delete(archive.toPath());
                    for (File file : files) {
                        littleEndian(payload, file.length(), 8);
                        try (InputStream input = new FileInputStream(file)) {
                            transfer.copy(input, payload, file.length(), null);
                        }
                        Files.delete(file.toPath());
                    }
                } else {
                    if (tag < 3) for (Part part : sources) littleEndian(payload, part.size, 4);
                    for (Part part : sources) {
                        if (tag >= 3) littleEndian(payload, part.size, 8);
                        transfer.fetch(source, part, payload);
                    }
                }
            }
            if (result.length() != bytes) throw new IOException("组装后的模型长度不匹配");
            progress.update(100);
            Files.move(result.toPath(), out.toPath());
        }
    }

    private File[] extract(InputStream raw, Transfer transfer, Staging stage, OutputStream payload)
            throws IOException {
        String filename = sources[0].filename;
        String base = filename.substring(0, filename.length() - ".tar.bz2".length());
        File[] output = new File[members.length - 1];
        boolean first = false;
        long pending = bytes - 5 - 8L * members.length;
        long extras = 256 * MIB;
        int count = 0;
        // Never start the archive parser until the compressed data is verified.
        try (InputStream input = new BufferedInputStream(raw, 256 * 1024);
             BZip2CompressorInputStream bz = new BZip2CompressorInputStream(input);
             TarArchiveInputStream tar = new TarArchiveInputStream(bz)) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                if (++count > 4096 || !entry.isCheckSumOK() || entry.isSparse()
                        || entry.isLink() || entry.isSymbolicLink())
                    throw new IOException("模型压缩包包含无效成员");
                String path = entry.getName();
                if ((path.equals(".") || path.equals("./")) && entry.isDirectory() && entry.getSize() == 0) continue;
                if (path.startsWith("./")) path = path.substring(2);
                if (path.endsWith("/") && entry.isDirectory()) path = path.substring(0, path.length() - 1);
                if (!safeName(path) || !(path.equals(base) || path.startsWith(base + "/")))
                    throw new IOException("模型压缩包路径无效");
                long size = entry.getSize();
                if (entry.isDirectory() && size == 0) continue;
                if (!entry.isFile() || entry.isBlockDevice() || entry.isCharacterDevice()
                        || entry.isFIFO() || size < 0 || path.equals(base))
                    throw new IOException("不支持此模型压缩包成员");
                int index = Arrays.asList(members).indexOf(path.substring(base.length() + 1));
                if (index < 0) {
                    // Ignore bundled examples and documentation, without materializing them.
                    extras -= size;
                    if (extras < 0) throw new IOException("压缩包附加内容过大");
                    transfer.copy(tar, null, size, null);
                    continue;
                }
                if ((index == 0 ? first : output[index - 1] != null) || size == 0 || size > pending)
                    throw new IOException("重复或超长的模型组件");
                pending -= size;
                // The first component can go straight into the ordered package,
                // even if later components appeared earlier in the tar stream.
                if (index == 0) {
                    first = true;
                    transfer.total -= size;
                    littleEndian(payload, size, 8);
                    transfer.copy(tar, payload, size, null);
                    continue;
                }
                output[index - 1] = stage.create();
                try (OutputStream part = new BufferedOutputStream(new FileOutputStream(output[index - 1]))) {
                    transfer.copy(tar, part, size, null);
                }
            }
        }
        if (!first || pending != 0 || Arrays.asList(output).contains(null))
            throw new IOException("缺少模型组件或尺寸不匹配");
        return output;
    }
}
