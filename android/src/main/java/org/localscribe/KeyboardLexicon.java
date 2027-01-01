package org.localscribe;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import static java.nio.charset.StandardCharsets.UTF_8;

// One client per IME service. No keystroke history, context requests, or disk writes.
final class KeyboardLexicon {
    static final int WUBI = 4, GLIDE = 5, INK = 6;
    static { System.loadLibrary("localscribe"); }
    private static native long mapAsset(int fd, long offset, long length);
    private static native byte[] candidates(long handle, byte[] input, int mode);
    private static native void release(long handle);

    static final class Candidate {
        final String text, reading;
        final int consumed;
        Candidate(String text, String reading, int consumed) {
            this.text = text;
            this.reading = reading;
            this.consumed = consumed;
        }
    }

    private final AssetManager assets;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(), task -> new Thread(task, "local-keyboard"));
    private volatile long generation;
    private boolean closed;
    private long handle; // Read and written only by worker.

    KeyboardLexicon(Context context) {
        assets = context.getApplicationContext().getAssets();
    }

    // Only the latest request may update the active field. Cancel also invalidates
    // callbacks that were already posted to the main queue.
    void lookup(String input, int mode, TypingFrequency frequency, Consumer<List<Candidate>> completion) {
        if (closed) return;
        long id = ++generation;
        worker.execute(() -> {
            if (id != generation) return;
            List<Candidate> rows = query(input, mode);
            if (id == generation && frequency != null) frequency.rank(mode, rows);
            if (id == generation) main.post(() -> {
                if (id == generation && !closed) completion.accept(rows);
            });
        });
    }

    private List<Candidate> query(String input, int mode) {
        int max = mode == INK ? 1024 : mode == WUBI ? 4 : mode == 3 ? 256 : 64;
        if (input.length() < (mode == GLIDE ? 3 : 1) || input.length() > max
                || input.indexOf(0) >= 0 || mode < 0 || mode > INK)
            return Collections.emptyList();
        if (handle == 0) {
            try (AssetFileDescriptor asset = assets.openFd("mobile.lex")) {
                handle = mapAsset(asset.getParcelFileDescriptor().getFd(), asset.getStartOffset(),
                        asset.getDeclaredLength());
            } catch (IOException e) { return Collections.emptyList(); }
        }
        if (handle == 0) return Collections.emptyList();
        byte[] key = input.getBytes(UTF_8);
        byte[] encoded;
        try { encoded = candidates(handle, key, mode); }
        finally { java.util.Arrays.fill(key, (byte)0); }
        if (encoded == null || encoded.length == 0) return Collections.emptyList();
        String data = new String(encoded, UTF_8);
        java.util.Arrays.fill(encoded, (byte)0);
        List<Candidate> rows = new ArrayList<>();
        for (String line : data.split("\n")) {
            int tab = line.indexOf('\t'), next = line.indexOf('\t', tab+1);
            if (tab < 1 || next <= tab+1) continue;
            try {
                int used = Integer.parseInt(line.substring(0, tab));
                if (mode == 3 ? used != 0 : (used <= 0 || used > input.length())) continue;
                if ((mode == 2 || mode >= WUBI) && used != input.length()) continue;
                rows.add(new Candidate(line.substring(tab+1, next), line.substring(next+1), used));
            } catch (NumberFormatException ignored) { /* Drop a malformed row, not the current edit. */ }
        }
        return rows;
    }

    void cancel() {
        if (closed) return;
        ++generation;
        // Drop pending input and result references immediately. The generation
        // checks still cover an in-flight native call or a racing post.
        worker.getQueue().clear();
        main.removeCallbacksAndMessages(null);
    }

    void close() {
        if (closed) return;
        cancel();
        closed = true;
        worker.execute(() -> {
            if (handle != 0) release(handle);
            handle = 0;
        });
        worker.shutdown();
    }
}
