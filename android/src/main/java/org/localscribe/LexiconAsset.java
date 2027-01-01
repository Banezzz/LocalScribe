package org.localscribe;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import static java.nio.charset.StandardCharsets.US_ASCII;

// Called on the keyboard worker only. The cache contains only bundled dictionary bytes.
final class LexiconAsset {
    private static final String NAME = "mobile.lex";
    private static final long LIMIT = 128L << 20;

    interface Assets {
        InputStream open(String name) throws IOException;
    }

    static AssetFileDescriptor open(Context context) throws IOException {
        try (FileInputStream file = open(context.getCodeCacheDir(), context.getAssets()::open)) {
            // Keep the verified inode even if another opener replaces the path before mmap.
            long length = file.getChannel().size();
            return new AssetFileDescriptor(ParcelFileDescriptor.dup(file.getFD()), 0, length);
        }
    }

    // Serialize overlapping service lifetimes here and other processes on the lock file.
    static synchronized FileInputStream open(File codeCache, Assets assets) throws IOException {
        String expected = checksum(assets);
        Path dir = Files.createDirectories(codeCache.toPath().resolve("lexicon"));
        Path target = dir.resolve(NAME), pending = dir.resolve(NAME + ".tmp");
        try (FileChannel channel = FileChannel.open(dir.resolve("lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            channel.lock(); // Released when this channel closes.
            Files.deleteIfExists(pending); // Interrupted extraction.
            FileInputStream cached = verified(target, expected);
            if (cached != null) return cached;
            try {
                extract(assets, pending);
                FileInputStream fresh = verified(pending, expected);
                if (fresh == null) throw new IOException("Invalid dictionary");
                try {
                    // Never truncate or write through a file that may still be mapped.
                    Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                    return fresh;
                } catch (IOException | RuntimeException e) {
                    fresh.close();
                    throw e;
                }
            } finally {
                Files.deleteIfExists(pending);
            }
        }
    }

    private static void extract(Assets assets, Path pending) throws IOException {
        try (InputStream in = assets.open(NAME);
             OutputStream out = Files.newOutputStream(pending, StandardOpenOption.CREATE_NEW)) {
            byte[] buffer = new byte[128 * 1024];
            long length = 0;
            for (int n; (n = in.read(buffer)) != -1;) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                length += n;
                if (length > LIMIT) throw new IOException("Dictionary too large");
                out.write(buffer, 0, n);
            }
        }
    }

    private static String checksum(Assets assets) throws IOException {
        try (InputStream in = assets.open(NAME + ".sha256")) {
            byte[] bytes = new byte[67];
            int size = 0;
            for (int n; size < bytes.length && (n = in.read(bytes, size, bytes.length - size)) != -1;)
                size += n;
            String text = new String(bytes, 0, size, US_ASCII);
            if (!text.matches("[0-9a-f]{64}(\\r?\\n)?")) throw new IOException("Invalid dictionary checksum");
            return text.substring(0, 64);
        }
    }

    private static FileInputStream verified(Path path, String expected) throws IOException {
        MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException(e); }
        if (!Files.isRegularFile(path)) return null;
        FileInputStream file;
        try { file = new FileInputStream(path.toFile()); }
        catch (FileNotFoundException e) { return null; } // Cache was evicted.
        boolean keep = false;
        try {
            long size = file.getChannel().size();
            if (size == 0 || size > LIMIT) return null;
            byte[] buffer = new byte[128 * 1024];
            for (int n; (n = file.read(buffer)) != -1;) sha.update(buffer, 0, n);
            StringBuilder actual = new StringBuilder();
            for (byte b : sha.digest()) {
                actual.append(Character.forDigit((b & 255) >>> 4, 16));
                actual.append(Character.forDigit(b & 15, 16));
            }
            if (!expected.contentEquals(actual)) return null;
            file.getChannel().position(0);
            keep = true;
            return file;
        } finally {
            if (!keep) file.close();
        }
    }
}
