package org.localscribe;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.*;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import static java.nio.charset.StandardCharsets.UTF_8;

/** One local speaker template shared by the app and IME. No microphone data enters this class. */
final class VoiceProfile {
    private static final String STORE = "AndroidKeyStore";
    private static final String ALIAS = "org.localscribe.speaker.template.v1";
    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final byte[] FORMAT = {'L', 'S', 'V', 1};
    private static final int IV_BYTES = 12, TAG_BYTES = 16;
    private static final Object LOCK = new Object();

    // Enrollment creates the directory. Only an explicit pause creates the marker.
    // Losing the payload or key must never be treated as permission to skip verification.
    private final File enrollment, paused, template;
    private final AtomicFile candidate;

    VoiceProfile(Context context) {
        File root = context.getNoBackupFilesDir();
        if (root == null) throw new IllegalStateException("缺少本机私有目录");
        enrollment = new File(root, "speaker-profile");
        paused = new File(enrollment, "paused");
        template = new File(enrollment, "template.enc");
        candidate = new AtomicFile(new File(root, "speaker-candidate.enc"));
    }

    boolean enabled() { return enrollment.exists() && !paused.isFile(); }
    boolean exists() { return template.isFile(); }

    private static KeyStore store() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        return store;
    }

    private static SecretKey key(boolean allowCreation) throws GeneralSecurityException, IOException {
        KeyStore keys = store();
        if (keys.containsAlias(ALIAS)) {
            Key existing = keys.getKey(ALIAS, null);
            if (existing instanceof SecretKey) return (SecretKey) existing;
            throw new IOException("声纹密钥不可用");
        }
        if (!allowCreation) throw new IOException("声纹密钥缺失，请重新绑定");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }

    private static byte[] seal(byte[] plain) throws GeneralSecurityException, IOException {
        Cipher cipher = Cipher.getInstance(TRANSFORM);
        // AndroidKeyStore supplies a fresh random IV on each encryption.
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        byte[] iv = cipher.getIV();
        if (iv == null || iv.length != IV_BYTES) throw new IOException("声纹加密失败");
        cipher.updateAAD(FORMAT);
        byte[] encrypted = cipher.doFinal(plain);
        if (encrypted.length != plain.length + TAG_BYTES) throw new IOException("声纹加密失败");
        return ByteBuffer.allocate(FORMAT.length + IV_BYTES + encrypted.length)
                .put(FORMAT).put(iv).put(encrypted).array();
    }

    private static byte[] open(File file) throws GeneralSecurityException, IOException {
        int header = FORMAT.length + IV_BYTES;
        long size = file.length();
        if (size <= header + TAG_BYTES || size > header + TAG_BYTES + Payload.MAX_BYTES)
            throw new IOException("声纹模板缺失或损坏");
        byte[] envelope = new byte[(int)size];
        try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
            input.readFully(envelope);
            if (input.read() != -1) throw new IOException("声纹模板长度异常");
        }
        for (int i = 0; i < FORMAT.length; ++i)
            if (envelope[i] != FORMAT[i]) throw new IOException("声纹模板版本不兼容");
        Cipher cipher = Cipher.getInstance(TRANSFORM);
        cipher.init(Cipher.DECRYPT_MODE, key(false),
                new GCMParameterSpec(TAG_BYTES * 8, envelope, FORMAT.length, IV_BYTES));
        cipher.updateAAD(FORMAT);
        return cipher.doFinal(envelope, header, envelope.length - header);
    }

    void save(String model, float[] data) throws IOException {
        save(model, data, () -> true);
    }

    void save(String model, float[] data, java.util.function.BooleanSupplier active) throws IOException {
        byte[] plain = Payload.encode(model, data);
        synchronized (LOCK) {
            try {
                byte[] encrypted = seal(plain);
                candidate.delete();
                FileOutputStream output = candidate.startWrite();
                try {
                    output.write(encrypted);
                    candidate.finishWrite(output);
                } catch (IOException | RuntimeException ex) {
                    candidate.failWrite(output);
                    throw ex;
                }
                // AtomicFile.finishWrite can report some failures only through system logs.
                // Authenticate and compare the staged record before replacing the old one.
                byte[] checked = open(candidate.getBaseFile());
                try {
                    if (!Arrays.equals(checked, plain)) throw new IOException("声纹写入校验失败");
                } finally { Arrays.fill(checked, (byte)0); }
                if (!active.getAsBoolean()) throw new InterruptedIOException();
                commit();
            } catch (GeneralSecurityException | RuntimeException ex) {
                throw new IOException("无法安全保存声纹，请检查系统密钥库");
            } finally {
                Arrays.fill(plain, (byte)0);
                candidate.delete();
            }
        }
    }

    private void commit() throws IOException {
        boolean created = enrollment.mkdir();
        if (!enrollment.isDirectory()) throw new IOException("声纹目录不可用");
        boolean restorePause = false;
        try {
            restorePause = Files.deleteIfExists(paused.toPath());
            // The marker is armed before replacement. Even an interrupted enrollment
            // cannot leave an active profile silently bypassing the speaker gate.
            Files.move(candidate.getBaseFile().toPath(), template.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException ex) {
            if (restorePause) paused.createNewFile();
            if (created) Files.deleteIfExists(enrollment.toPath());
            throw ex;
        }
    }

    float[] load(String model) throws IOException {
        synchronized (LOCK) {
            try {
                byte[] plain = open(template);
                try { return Payload.decode(model, plain); }
                finally { Arrays.fill(plain, (byte)0); }
            } catch (GeneralSecurityException | RuntimeException ex) {
                throw new IOException("无法解密声纹，请重新绑定");
            }
        }
    }

    void setEnabled(boolean enable) throws IOException {
        synchronized (LOCK) {
            try {
                if (enable) {
                    if (!exists()) throw new IOException("请先绑定声纹");
                    byte[] verified = open(template);
                    Arrays.fill(verified, (byte)0);
                    Files.deleteIfExists(paused.toPath());
                } else if (enrollment.exists() && !paused.isFile() && !paused.createNewFile()) {
                    throw new IOException("无法暂停声纹检查");
                }
            } catch (GeneralSecurityException | RuntimeException ex) {
                throw new IOException("无法更改声纹状态，请检查系统密钥库");
            }
        }
    }

    void erase() throws IOException {
        synchronized (LOCK) {
            try {
                KeyStore keys = store();
                if (keys.containsAlias(ALIAS)) keys.deleteEntry(ALIAS);
                candidate.delete();
                Files.deleteIfExists(template.toPath());
                Files.deleteIfExists(paused.toPath());
                Files.deleteIfExists(enrollment.toPath());
            } catch (GeneralSecurityException | RuntimeException ex) {
                throw new IOException("无法完全清除本机声纹，请重试");
            }
        }
    }

    static final class Payload {
        private static final int MIN = 64, MAX = 4096, MODEL_LIMIT = 256;
        static final int MAX_BYTES = 2 + MODEL_LIMIT + 4 + 4 * MAX;

        private static byte[] identifier(String model) throws IOException {
            if (model == null || model.length() > MODEL_LIMIT || model.trim().isEmpty()
                    || model.indexOf(0) >= 0 || !UTF_8.newEncoder().canEncode(model))
                throw new IOException("声纹模型标识无效");
            byte[] id = model.getBytes(UTF_8);
            if (id.length > MODEL_LIMIT) throw new IOException("声纹模型标识过长");
            return id;
        }

        static byte[] encode(String model, float[] data) throws IOException {
            byte[] id = identifier(model);
            if (data == null || data.length < MIN || data.length > MAX)
                throw new IOException("声纹维度无效");
            double sum = 0;
            for (float value : data) sum += (double)value * value;
            if (sum <= 0 || !Double.isFinite(sum)) throw new IOException("声纹特征无效");
            double norm = Math.sqrt(sum);
            ByteBuffer output = ByteBuffer.allocate(2 + id.length + 4 + 4 * data.length);
            output.putShort((short)id.length).put(id).putInt(data.length);
            for (float value : data) output.putFloat((float)(value / norm));
            return output.array();
        }

        static float[] decode(String model, byte[] plain) throws IOException {
            byte[] id = identifier(model);
            ByteBuffer input = ByteBuffer.wrap(plain);
            if (plain.length < 2 + id.length + 4 || input.getShort() != id.length)
                throw new IOException("声纹模型版本不匹配");
            for (byte b : id)
                if (input.get() != b) throw new IOException("声纹模型版本不匹配");
            int count = input.getInt();
            if (count < MIN || count > MAX || input.remaining() != count * 4)
                throw new IOException("声纹维度不匹配");
            double sum = 0;
            float[] data = new float[count];
            for (int i = 0; i < count; ++i) {
                float value = input.getFloat();
                data[i] = value;
                sum += (double)value * value;
            }
            if (!Double.isFinite(sum) || Math.abs(sum - 1) > 0.0001) {
                Arrays.fill(data, 0f);
                throw new IOException("声纹特征损坏");
            }
            return data;
        }
    }
}
