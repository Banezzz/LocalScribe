package org.localscribe;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class VoiceProfileTest {
    private static final String VERSION = "test-模型-1";

    @Test public void normalizesWithoutMutatingInputAtBothSizeBounds() throws IOException {
        for (int count : new int[]{64, 192, 4096}) {
            float[] sample = new float[count];
            sample[0] = 3f;
            sample[count - 1] = -4f;
            byte[] encoded = VoiceProfile.Payload.encode(VERSION, sample);
            float[] recovered = VoiceProfile.Payload.decode(VERSION, encoded);
            assertEquals(count, recovered.length);
            assertEquals(3f, sample[0], 0);
            assertEquals(0.6f, recovered[0], 0.000001f);
            assertEquals(-0.8f, recovered[count - 1], 0.000001f);
        }
    }

    @Test public void rejectsInvalidEnrollmentWithoutProducingATemplate() {
        for (int count : new int[]{0, 63, 4097}) {
            float[] invalid = new float[count];
            Arrays.fill(invalid, 1f);
            assertThrows(IOException.class, () -> VoiceProfile.Payload.encode(VERSION, invalid));
        }
        for (float value : new float[]{0f, Float.NaN, Float.POSITIVE_INFINITY}) {
            float[] invalid = new float[64];
            invalid[0] = value;
            assertThrows(IOException.class, () -> VoiceProfile.Payload.encode(VERSION, invalid));
        }
    }

    @Test public void rejectsWrongModelAndCorruptedOrTrailingData() throws IOException {
        float[] sample = new float[64];
        sample[0] = 1;
        byte[] record = VoiceProfile.Payload.encode(VERSION, sample);
        assertThrows(IOException.class, () -> VoiceProfile.Payload.decode("test-模型-2", record));
        for (int size : new int[]{0, 1, record.length - 1, record.length + 1}) {
            byte[] invalid = Arrays.copyOf(record, size);
            assertThrows(IOException.class, () -> VoiceProfile.Payload.decode(VERSION, invalid));
        }
        ByteBuffer.wrap(record).putFloat(record.length - 4, Float.NaN);
        assertThrows(IOException.class, () -> VoiceProfile.Payload.decode(VERSION, record));
        ByteBuffer.wrap(record).putInt(record.length - sample.length * 4 - 4, Integer.MAX_VALUE);
        assertThrows(IOException.class, () -> VoiceProfile.Payload.decode(VERSION, record));
    }
}
