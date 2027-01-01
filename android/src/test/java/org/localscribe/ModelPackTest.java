package org.localscribe;

import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import org.apache.commons.compress.archivers.tar.*;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream;
import org.json.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class ModelPackTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static final String GH = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/";
    private static final String HF = "https://huggingface.co/example/model/resolve/revision/";
    private static final byte[] A = {65, 66};
    private static final byte[] B = {67, 68, 69};

    private static JSONObject part(String url, byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder sha = new StringBuilder();
        for (byte b : digest) sha.append(String.format(Locale.ROOT, "%02x", b & 255));
        return new JSONObject().put("url", url).put("bytes", bytes.length).put("sha256", sha.toString());
    }

    private static JSONObject profile(int tag, long length) throws JSONException {
        return new JSONObject().put("id", "sample").put("filename", "sample.lsasr")
            .put("name", "sample").put("tag", tag).put("bytes", length);
    }

    private static ModelPack classic() throws Exception {
        return new ModelPack(profile(1, 18).put("parts", new JSONArray()
            .put(part(HF + "tokens.txt", A).put("filename", "tokens.txt"))
            .put(part(HF + "model.int8.onnx", B).put("filename", "model.int8.onnx"))));
    }

    private static void member(TarArchiveOutputStream tar, String path, byte[] content) throws IOException {
        TarArchiveEntry e = new TarArchiveEntry("./sample/" + path);
        e.setSize(content.length);
        tar.putArchiveEntry(e);
        tar.write(content);
        tar.closeArchiveEntry();
    }

    private static byte[] archive(String extra) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new BZip2CompressorOutputStream(data))) {
            member(tar, "tokenizer/vocab.json", B);
            member(tar, "encoder.onnx", A);
            if ("symlink".equals(extra)) {
                TarArchiveEntry e = new TarArchiveEntry("./sample/link", TarConstants.LF_SYMLINK);
                e.setLinkName("encoder.onnx");
                tar.putArchiveEntry(e);
                tar.closeArchiveEntry();
            } else member(tar, extra, A);
        }
        return data.toByteArray();
    }

    private static ModelPack packaged(byte[] archive) throws Exception {
        return new ModelPack(profile(5, 26).put("archive", part(GH + "sample.tar.bz2", archive))
            .put("files", new JSONArray().put("encoder.onnx").put("tokenizer/vocab.json")));
    }

    private File target() { return new File(temp.getRoot(), "result.lsasr"); }

    private static InputStream fromSource(String url) {
        return new ByteArrayInputStream(url.endsWith("tokens.txt") ? A : B);
    }

    @Test public void classicHeadersAndPayloadAreOrdered() throws Exception {
        ModelPack pack = classic();
        assertArrayEquals(new String[]{"tokens.txt", "model.int8.onnx"}, pack.filenames());
        assertArrayEquals(new String[]{HF + "tokens.txt", HF + "model.int8.onnx"}, pack.urls());
        List<Integer> events = new ArrayList<>();
        pack.build(target(), ModelPackTest::fromSource, events::add);
        assertEquals(0, (int)events.get(0));
        assertEquals(100, (int)events.get(events.size() - 1));
        assertArrayEquals(new byte[]{76,83,65,49,1,2,0,0,0,3,0,0,0,65,66,67,68,69},
            Files.readAllBytes(target().toPath()));
        assertThrows(IOException.class, () -> pack.build(target(), ModelPackTest::fromSource, p -> {}));
        assertEquals(18, target().length());
    }

    @Test public void archiveIsReorderedAndExtrasAreNotExtracted() throws Exception {
        byte[] data = archive("examples/test.wav");
        packaged(data).build(target(), url -> new ByteArrayInputStream(data), p -> {});
        assertArrayEquals(new byte[]{76,83,65,50,5,2,0,0,0,0,0,0,0,65,66,3,0,0,0,0,0,0,0,67,68,69},
            Files.readAllBytes(target().toPath()));
        assertArrayEquals(new String[]{"result.lsasr"}, temp.getRoot().list());
    }

    @Test public void splitModelUsesBasenamesAndLongSizes() throws Exception {
        JSONObject one = part(HF + "encoder.int8.onnx", A).put("name", "encoder.int8.onnx").put("size", 2);
        JSONObject two = part(HF + "tokenizer/vocab.json", B).put("name", "tokenizer/vocab.json").put("size", 3);
        JSONObject spec = profile(6, 26).put("files", new JSONArray().put("encoder.int8.onnx").put("tokenizer/vocab.json"))
            .put("parts", new JSONArray().put(one).put(two));
        ModelPack pack = new ModelPack(spec);
        assertArrayEquals(new String[]{"encoder.int8.onnx","vocab.json"}, pack.filenames());
        pack.build(target(), url -> new ByteArrayInputStream(url.endsWith("onnx") ? A : B), p -> {});
        assertArrayEquals(new byte[]{76,83,65,50,6,2,0,0,0,0,0,0,0,65,66,3,0,0,0,0,0,0,0,67,68,69},
            Files.readAllBytes(target().toPath()));
        one.put("size", 314249262L);
        two.put("size", 2032082944L);
        long total = 314249262L + 2032082944L + 21;
        ModelPack large = new ModelPack(spec.put("bytes", total));
        assertTrue(large.requiredSpace() > total);
        assertTrue(large.requiredSpace() < 2 * total);
    }

    @Test public void corruptionLengthAndCancelNeverLeaveArtifacts() throws Exception {
        ModelPack pack = classic();
        for (byte[] bad : new byte[][]{{65}, {65,66,67}, {66,65}}) {
            assertThrows(IOException.class, () -> pack.build(target(), u -> new ByteArrayInputStream(bad), p -> {}));
            assertEquals(0, temp.getRoot().list().length);
        }
        byte[] data = archive("readme");
        ModelPack bundled = packaged(data);
        byte[] corrupt = data.clone();
        corrupt[0] ^= 1;
        IOException failure = assertThrows(IOException.class, () ->
            bundled.build(target(), u -> new ByteArrayInputStream(corrupt), p -> {}));
        assertTrue(failure.getMessage().contains("SHA-256"));
        assertEquals(0, temp.getRoot().list().length);
        for (int threshold : new int[]{1, 100}) {
            assertThrows(InterruptedIOException.class,
                () -> bundled.build(target(), u -> new ByteArrayInputStream(data), percent -> {
                    if (percent >= threshold) throw new InterruptedIOException();
                }));
            assertEquals(0, temp.getRoot().list().length);
        }
    }

    @Test public void maliciousOrDuplicateArchiveEntriesAreRejected() throws Exception {
        for (String extra : new String[]{"../escape", "symlink", "encoder.onnx"}) {
            byte[] data = archive(extra);
            ModelPack pack = packaged(data);
            assertThrows(IOException.class, () -> pack.build(target(), u -> new ByteArrayInputStream(data), p -> {}));
            assertEquals(0, temp.getRoot().list().length);
        }
    }

    @Test public void bundledCatalogKeepsExpectedProfiles() throws Exception {
        Set<String> ids = new HashSet<>();
        for (String file : new String[]{"dual.json", "onnx.json"}) {
            JSONArray catalog = readCatalog(file);
            for (int i = 0; i < catalog.length(); i++) {
                ModelPack pack = new ModelPack(catalog.getJSONObject(i));
                assertTrue(ids.add(pack.id));
                assertEquals(pack.filenames().length, pack.urls().length);
                if (pack.id.equals("qwen3-asr-1.7b")) assertEquals(2404334837L, pack.bytes);
            }
        }
        assertEquals(6, ids.size());
    }

    private static JSONArray readCatalog(String name) throws Exception {
        File root = new File("models").isDirectory() ? new File("models") : new File("../models");
        return new JSONArray(new String(Files.readAllBytes(new File(root, name).toPath()), UTF_8));
    }

    @Test public void starterCopiesOneVerifiedAssetWithoutReplacingExistingFiles() throws Exception {
        byte[] data = archive("readme");
        byte[] assembled = {76,83,65,50,3,2,0,0,0,0,0,0,0,65,66,3,0,0,0,0,0,0,0,67,68,69};
        JSONObject record = profile(3, 26).put("id", "x-asr-160").put("filename", "x-asr-160.lsasr")
            .put("sha256", part("", assembled).getString("sha256"))
            .put("archive", part(GH + "sample.tar.bz2", data))
            .put("files", new JSONArray().put("encoder.onnx").put("tokenizer/vocab.json"));
        ModelPack pack = new ModelPack(record);
        assertTrue(pack.starterSpace() < pack.requiredSpace());
        assertThrows(IOException.class, () -> pack.copyStarter(target(), name -> null, p -> {}));
        byte[] bad = assembled.clone();
        bad[0] ^= 1;
        IOException failure = assertThrows(IOException.class, () ->
            pack.copyStarter(target(), name -> new ByteArrayInputStream(bad), p -> {}));
        assertTrue(failure.getMessage().contains("SHA-256"));
        for (int length : new int[]{25, 27}) {
            assertThrows(IOException.class, () -> pack.copyStarter(target(),
                name -> new ByteArrayInputStream(Arrays.copyOf(assembled, length)), p -> {}));
        }
        for (int threshold : new int[]{1, 100}) {
            assertThrows(InterruptedIOException.class, () -> pack.copyStarter(target(),
                name -> new ByteArrayInputStream(assembled), p -> {
                    if (p >= threshold) throw new InterruptedIOException();
                }));
        }
        assertEquals(0, temp.getRoot().list().length);
        List<String> opened = new ArrayList<>();
        pack.copyStarter(target(), name -> {
            opened.add(name);
            return new ByteArrayInputStream(assembled);
        }, p -> {});
        assertEquals(Collections.singletonList("x-asr-160.lsasr"), opened);
        assertArrayEquals(assembled, Files.readAllBytes(target().toPath()));
        Files.write(target().toPath(), B);
        assertThrows(IOException.class, () -> pack.copyStarter(target(),
            name -> new ByteArrayInputStream(assembled), p -> {}));
        assertArrayEquals(B, Files.readAllBytes(target().toPath()));
        assertArrayEquals(new String[]{"result.lsasr"}, temp.getRoot().list());
    }

    @Test public void actualX160IfProvided() throws Exception {
        String archive = System.getenv("LS_X160_ARCHIVE");
        Assume.assumeTrue(archive != null && !archive.isEmpty());
        ModelPack pack = new ModelPack(readCatalog("dual.json").getJSONObject(0));
        assertEquals("x-asr-160", pack.id);
        String output = System.getenv("LS_X160_OUTPUT");
        File file = output == null ? target() : new File(output);
        pack.build(file, url -> new FileInputStream(archive), p -> {});
        assertEquals(pack.bytes, file.length());
        File copy = new File(temp.getRoot(), "starter.lsasr");
        pack.copyStarter(copy, name -> new FileInputStream(file), p -> {});
        try (InputStream original = new FileInputStream(file);
             DataInputStream copied = new DataInputStream(new FileInputStream(copy))) {
            byte[] expected = new byte[64 * 1024], actual = new byte[expected.length];
            for (int n; (n = original.read(expected)) != -1;) {
                copied.readFully(actual, 0, n);
                assertArrayEquals(expected, actual);
            }
            assertEquals(-1, copied.read());
        }
    }
}
