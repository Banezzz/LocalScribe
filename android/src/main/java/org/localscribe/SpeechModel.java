package org.localscribe;

import java.io.IOException;

// The original model keeps its pre-0.4 file name. Both X latencies share one slot.
enum SpeechModel {
    WHISPER(Session.ASR, "Whisper"),
    SENSE(Session.ASR, "SenseVoice"),
    PARA(Session.ASR, "Paraformer"),
    X160("x-asr.lsasr", "X-ASR · 160 ms"),
    X480(X160.slot, "X-ASR · 480 ms"),
    SMALL("qwen3-06.lsasr", "Qwen3-ASR · 0.6B"),
    LARGE("qwen3-17.lsasr", "Qwen3-ASR · 1.7B");

    final String slot;
    final String label;
    SpeechModel(String slot, String label) {
        this.slot = slot;
        this.label = label;
    }

    static SpeechModel verified(int kind, String magic) throws IOException {
        switch (kind) {
            case 0: if ("lmgg".equals(magic)) return WHISPER; break;
            case 1: if ("LSA1".equals(magic)) return SENSE; break;
            case 2: if ("LSA1".equals(magic)) return PARA; break;
            case 3: if ("LSA2".equals(magic)) return X160; break;
            case 4: if ("LSA2".equals(magic)) return X480; break;
            case 5: if ("LSA2".equals(magic)) return SMALL; break;
            case 6: if ("LSA2".equals(magic)) return LARGE; break;
        }
        throw new IOException("Unknown or damaged speech package");
    }
}
