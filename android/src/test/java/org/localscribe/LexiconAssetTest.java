package org.localscribe;

import java.io.*;
import java.math.BigInteger;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.zip.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.junit.Assert.*;

public class LexiconAssetTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static final byte[] OLD = {1, 2, 3, 4};
    private static final byte[] NEW = {5, 6, 7, 8};

    private Path target() { return temp.getRoot().toPath().resolve("lexicon/mobile.lex"); }
    private Path pending() { return target().resolveSibling("mobile.lex.tmp"); }

    private static String sha(byte[] data) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(data);
        return String.format(Locale.ROOT, "%064x", new BigInteger(1, hash));
    }

    private FileInputStream open(String checksum, LexiconAsset.Assets payload) throws IOException {
        return LexiconAsset.open(temp.getRoot(), name -> {
            if (name.equals("mobile.lex.sha256")) return new ByteArrayInputStream(checksum.getBytes(US_ASCII));
            assertEquals("mobile.lex", name);
            return payload.open(name);
        });
    }

    private void install(byte[] data) throws Exception {
        try (FileInputStream file = open(sha(data), name -> new ByteArrayInputStream(data))) {
            assertArrayEquals(data, file.readAllBytes());
        }
        assertArrayEquals(data, Files.readAllBytes(target()));
        assertFalse(Files.exists(pending()));
    }

    @Test public void compressedAssetIsReusedWithoutReopeningPayload() throws Exception {
        File apk = temp.newFile("assets.zip");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(apk))) {
            zip.putNextEntry(new ZipEntry("assets/mobile.lex"));
            zip.write(OLD);
            zip.putNextEntry(new ZipEntry("assets/mobile.lex.sha256"));
            zip.write((sha(OLD) + "\n").getBytes(US_ASCII));
        }
        try (ZipFile zip = new ZipFile(apk);
             FileInputStream file = LexiconAsset.open(temp.getRoot(),
                     name -> zip.getInputStream(zip.getEntry("assets/" + name)))) {
            assertArrayEquals(OLD, file.readAllBytes());
        }
        Files.write(pending(), NEW);
        try (FileInputStream file = open(sha(OLD) + "\r\n", name -> {
            throw new AssertionError("Reopened " + name);
        })) {
            assertArrayEquals(OLD, file.readAllBytes());
        }
        assertFalse(Files.exists(pending()));
    }

    @Test public void repairsSameLengthCorruptionAndRebuildsAfterEviction() throws Exception {
        install(OLD);
        Files.write(target(), NEW);
        install(OLD);
        File dir = target().getParent().toFile();
        for (File file : dir.listFiles()) Files.delete(file.toPath());
        Files.delete(dir.toPath());
        install(OLD);
    }

    @Test public void upgradePreservesLiveMappingAndOpenReader() throws Exception {
        MappedByteBuffer mapped;
        try (FileInputStream file = open(sha(OLD), name -> new ByteArrayInputStream(OLD))) {
            mapped = file.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, OLD.length);
        }
        try (FileInputStream reader = open(sha(OLD), name -> new ByteArrayInputStream(OLD))) {
            install(NEW);
            assertArrayEquals(OLD, reader.readAllBytes());
        }
        byte[] bytes = new byte[OLD.length];
        mapped.get(bytes);
        assertArrayEquals(OLD, bytes);
    }

    @Test public void interruptedStreamAndDigestFailureLeaveOldVersionIntact() throws Exception {
        install(OLD);
        String expected = sha(NEW);
        assertThrows(InterruptedIOException.class, () -> open(expected, name -> new FilterInputStream(
                new ByteArrayInputStream(NEW)) {
            private boolean interrupted;
            @Override public int read(byte[] bytes, int offset, int count) throws IOException {
                if (interrupted) throw new InterruptedIOException();
                interrupted = true;
                return super.read(bytes, offset, 1);
            }
        }));
        assertFalse(Files.exists(pending()));
        assertArrayEquals(OLD, Files.readAllBytes(target()));
        assertThrows(IOException.class, () -> open(expected, name -> new ByteArrayInputStream(OLD)));
        assertFalse(Files.exists(pending()));
        assertArrayEquals(OLD, Files.readAllBytes(target()));
        install(NEW);
    }

    @Test public void failedAtomicMoveCleansUpAndAllowsRetry() throws Exception {
        Files.createDirectories(target());
        Path marker = Files.write(target().resolve("marker"), OLD);
        assertThrows(IOException.class, () -> open(sha(NEW), name -> new ByteArrayInputStream(NEW)));
        assertArrayEquals(OLD, Files.readAllBytes(marker));
        assertFalse(Files.exists(pending()));
        Files.delete(marker);
        Files.delete(target());
        install(NEW);
    }

    @Test public void invalidChecksumsAndEmptyAssetsAreNeverPublished() throws Exception {
        String valid = sha(OLD);
        for (String bad : new String[]{"", valid.substring(1), valid.toUpperCase(Locale.ROOT),
                valid + " ", valid + "\n\n", valid + "\r\nX"}) {
            assertThrows(IOException.class, () -> open(bad, name -> {
                throw new AssertionError("Read asset with invalid checksum");
            }));
        }
        byte[] empty = {};
        assertThrows(IOException.class, () -> open(sha(empty), name -> new ByteArrayInputStream(empty)));
        assertFalse(Files.exists(target()));
        assertFalse(Files.exists(pending()));
    }
}
