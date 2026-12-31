package org.localscribe;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

// Fixed memory use for both app assets and user-selected files.
final class ModelCopy {
    static final class Problem extends IOException {
        Problem(String message) { super(message); }
    }

    static void stage(InputStream source, File file, CatalogItem expected, ModelPack.Progress progress)
            throws IOException {
        long available = file.getParentFile().getUsableSpace() - (16L << 20);
        if (expected != null && expected.bytes > available) throw new Problem("存储空间不足，请释放空间后重试");
        MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException(e); }
        long bytes = 0;
        byte[] data = new byte[262144];
        try (FileOutputStream stream = new FileOutputStream(file)) {
            for (int n; (n = source.read(data)) != -1;) {
                if (n == 0) continue;
                bytes += n;
                if (bytes > available) throw new Problem("存储空间不足，请释放空间后重试");
                if (expected != null) {
                    if (bytes > expected.bytes) throw new Problem("文件大小与所选模型不符，请重新选择");
                    sha.update(data, 0, n);
                }
                progress.update(expected == null ? -(int)(bytes >> 20) : (int)(bytes * 100 / expected.bytes));
                stream.write(data, 0, n);
            }
        }
        if (expected != null && !expected.matches(bytes, sha.digest()))
            throw new Problem("模型校验失败，请重新下载并选择对应文件");
    }
}
