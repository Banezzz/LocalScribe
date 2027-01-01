package org.localscribe;

import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class VoiceWeightTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private final byte[] data = new byte[4096];
    private VoiceWeight weight;
    private JSONObject info;

    @Before public void prepare() throws Exception {
        StringBuilder sha = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data))
            sha.append(String.format(Locale.ROOT, "%02x", b & 255));
        info = new JSONObject().put("sha256", sha.toString()).put("bytes", data.length)
                .put("role", "separator").put("file", "separate.onnx")
                .put("url", "https://huggingface.co/a/b/resolve/0123456789012345678901234567890123456789/model.int8.onnx");
        weight = new VoiceWeight(temp.getRoot(), info);
    }

    private void install(byte[] bytes) throws IOException {
        weight.install(() -> new ByteArrayInputStream(bytes), this, value -> {});
    }

    @Test public void enabledSeparationStopsBeforeTheMicrophoneWhenUnavailable() throws Exception {
        try (VoiceSession session = new VoiceSession(null, null, true, () -> {})) {
            assertNotNull(session.unavailable(Recognition.FAST, null));
            assertNotNull(session.unavailable(Recognition.FAST, weight));
            install(data);
            try (RandomAccessFile file = new RandomAccessFile(new File(new String(weight.checkedPath(), UTF_8)), "rw")) {
                file.write(1);
            }
            assertNotNull(session.unavailable(Recognition.FAST, weight));
        }
    }

    @Test public void publicSourceComesFromPinnedCatalog() throws Exception {
        File root = new File("models").isDirectory() ? new File("models") : new File("../models");
        JSONArray rows = new JSONArray(new String(Files.readAllBytes(new File(root, "voice.json").toPath()), UTF_8));
        int separators = 0;
        for (int i = 0; i < rows.length(); ++i) {
            JSONObject row = rows.getJSONObject(i);
            VoiceWeight model = new VoiceWeight(temp.getRoot(), row);
            if ("separate.onnx".equals(row.getString("file"))) {
                assertEquals(row.getString("url"), model.url);
                assertEquals(90943046L, model.bytes);
                separators++;
            }
        }
        assertEquals(1, separators);
    }

    @Test public void missingDamagedAndReplaced() throws Exception {
        assertFalse(weight.present());
        assertThrows(IOException.class, weight::checkedPath);
        install(data);
        File saved = new File(new String(weight.checkedPath(), UTF_8));
        try (RandomAccessFile file = new RandomAccessFile(saved, "rw")) { file.write(1); }
        assertThrows(IOException.class, weight::checkedPath);
        assertFalse(weight.present());
        install(data);
        assertArrayEquals(data, Files.readAllBytes(saved.toPath()));
        assertTrue(weight.present());
        Files.delete(saved.toPath());
        assertThrows(IOException.class, weight::checkedPath);
    }

    @Test public void failedProviderWrongFileAndCancellationPreservePreviousModel() throws Exception {
        install(data);
        byte[] path = weight.checkedPath();
        byte[] wrong = data.clone();
        wrong[0] = 1;
        for (byte[] bad : new byte[][] {wrong, new byte[data.length - 1], new byte[data.length + 1]})
            assertThrows(IOException.class, () -> install(bad));
        assertThrows(IOException.class, () -> weight.install(() -> null, this, p -> {}));
        assertThrows(IOException.class, () -> weight.install(() -> new ByteArrayInputStream(data) {
            @Override public void close() throws IOException { throw new IOException("Provider failed"); }
        }, this, p -> {}));
        assertThrows(SecurityException.class, () -> weight.install(() -> {
            throw new SecurityException("Permission revoked");
        }, this, p -> {}));
        assertThrows(InterruptedIOException.class, () -> weight.install(() -> new ByteArrayInputStream(data),
                this, p -> { if (p == 100) throw new InterruptedIOException(); }));
        assertArrayEquals(path, weight.checkedPath());
        assertEquals(1, temp.getRoot().list().length);
    }

    @Test public void rejectUnpinnedOrUntrustedDownload() {
        for (String url : new String[] {weight.url.replace("https:", "http:"),
                weight.url.replace(".co/", ".co.example/"), weight.url.replace("0123456789", "main"),
                weight.url + "?extra"})
            assertThrows(IOException.class, () -> new VoiceWeight(temp.getRoot(), info.put("url", url)));
    }
}
