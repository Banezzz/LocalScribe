package org.localscribe;

import java.io.*;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class VoiceGateTest {
    private static float[] voice(int k) {
        float[] f = new float[VoiceGate.DIM];
        f[k] = 1f;
        return f;
    }

    private static float[] audio(int count, float sample) {
        float[] pcm = new float[count];
        for (int i=0; i<count; ++i) pcm[i] = sample * ((i & 1) == 0 ? 1f : .7f);
        return pcm;
    }

    private static final class TestEngine implements VoiceGate.Backend {
        int calls, splits;
        boolean multiple, ambiguous, failed;
        @Override public float[] embedding(float[] x) {
            ++calls;
            return voice(x[0] > 0 ? 0 : 1);
        }
        @Override public float[] activity(float[] x) {
            float[] scores = new float[7*32];
            for (int i=0; i<32; ++i) scores[i*7 + (multiple ? 5 : 2)] = 12f;
            return scores;
        }
        @Override public float[] separate(float[] x) throws IOException {
            ++splits;
            if (failed) throw new IOException("model failure");
            float[] out = new float[2 * x.length];
            // The first track is louder, but does not belong to the owner.
            Arrays.fill(out, 0, x.length, ambiguous ? 10f : -10f);
            Arrays.fill(out, x.length, out.length, 2f);
            return out;
        }
    }

    private static VoiceGate gate(TestEngine e, boolean separation) throws Exception {
        float[] record = VoiceGate.template(new float[][]{voice(0), voice(0), voice(0)});
        byte[] stored = VoiceProfile.Payload.encode("test", record);
        return new VoiceGate(e, VoiceProfile.Payload.decode("test", stored), separation);
    }

    private static float[] feed(VoiceGate gate, float sign, int frames, boolean end) throws IOException {
        float[] result = null;
        for (int i=0;i<frames;i++) {
            float[] ready = gate.filter(audio(1600,sign),1600,end && i+1==frames);
            if (ready != null) {
                assertNull(result);
                result = ready;
            }
        }
        return result;
    }

    @Test public void delayedFirstVoteAndSwitchAway() throws Exception {
        TestEngine e = new TestEngine();
        try (VoiceGate g = gate(e, true)) {
            assertNull(feed(g,.4f,20,false));
            assertEquals(0, e.calls);
            float[] first = feed(g,-.4f,10,false);
            assertNotNull(first);
            assertEquals(32000, first.length);
            assertTrue(first[0] > 0);
            assertNull(feed(g,-.4f,10,true));
            assertTrue(g.requiresReview());
            assertEquals(0, e.splits);
        }
    }

    @Test public void noVoiceNoGuestAndNoUnverifiedTail() throws Exception {
        TestEngine e = new TestEngine();
        for (float sample : new float[]{0f, -.4f}) {
            try (VoiceGate g = gate(e,true)) {
                assertThrows(VoiceGate.Problem.class, () -> feed(g,sample,20,true));
            }
        }
        try (VoiceGate g = gate(e,true)) {
            assertThrows(VoiceGate.Problem.class, () -> feed(g,.6f,4,true));
        }
    }

    @Test public void requireUnambiguousOwnerEvenIfMixtureMatches() throws Exception {
        TestEngine e = new TestEngine();
        e.multiple = true;
        try (VoiceGate g = gate(e,false)) {
            assertThrows(VoiceGate.Problem.class, () -> feed(g,.4f,20,true));
            assertEquals(0, e.calls);
            assertEquals(0, e.splits);
        }
        try (VoiceGate g = gate(e,true)) {
            float[] result = feed(g,.4f,20,true);
            assertTrue(result[0] > 0 && result[0] <= 1);
            assertTrue(g.requiresReview());
            assertEquals(1, e.splits);
        }
        e.ambiguous = true;
        try (VoiceGate g = gate(e,true)) {
            assertThrows(VoiceGate.Problem.class, () -> feed(g,.4f,20,true));
        }
        e.failed = true;
        try (VoiceGate g = gate(e,true)) {
            assertThrows(IOException.class, () -> feed(g,.4f,20,true));
        }
    }

    @Test public void rejectBrokenPredictionsAndPoorEnrollment() {
        assertThrows(VoiceGate.Problem.class, () -> VoiceGate.activity(null));
        assertThrows(VoiceGate.Problem.class, () -> VoiceGate.activity(new float[]{Float.NaN,0,0,0,0,0,0}));
        assertThrows(VoiceGate.Problem.class, () -> VoiceGate.speech(new float[64000],true));
        assertThrows(VoiceGate.Problem.class, () -> VoiceGate.speech(audio(64000,1f),true));
        assertThrows(VoiceGate.Problem.class, () -> VoiceGate.template(new float[][]{voice(0),voice(0),voice(1)}));
    }
}
