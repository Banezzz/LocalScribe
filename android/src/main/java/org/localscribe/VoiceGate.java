package org.localscribe;

import java.io.IOException;
import java.util.Arrays;

// Single-speaker acceptance is deliberately asymmetric: uncertain audio stays
// out of ASR, even when that means asking the owner to repeat the utterance.
final class VoiceGate implements AutoCloseable {
    static final int RATE = 16000, DIM = 512, TAKES = 3;
    private static final int MAX = 3 * RATE, STEP = 2 * RATE;
    private static final int MIN_SPEECH = 12000;
    private static final float MIN_PAIR = .44f;
    private static final float MIN_MARGIN = .11f;

    interface Backend {
        float[] embedding(float[] pcm) throws IOException;
        float[] separate(float[] pcm) throws IOException;
        float[] activity(float[] pcm) throws IOException;
    }
    static final class Problem extends IOException {
        Problem(String text) { super(text); }
    }

    static boolean unit(float[] a) {
        return a != null && a.length == DIM && Math.abs(dot(a, a) - 1) < .01f;
    }

    private static float dot(float[] a, float[] b) {
        double score = 0;
        for (int i = 0; i < DIM; ++i) score += (double)a[i] * b[i];
        return (float)score;
    }

    static void compatible(float[][] previous, int count, float[] voice) throws Problem {
        if (!unit(voice)) throw new Problem("没有听清，请重新朗读");
        for (int i = 0; i < count; ++i) {
            if (!unit(previous[i]) || dot(previous[i], voice) < MIN_PAIR)
                throw new Problem("这段声音和前面差异较大，请在安静处重录这一段");
        }
    }

    // Only the centroid and one calibration coefficient go into the encrypted record.
    static float[] template(float[][] samples) throws Problem {
        if (samples.length != TAKES) throw new Problem("请完成三段录入");
        float[] result = new float[DIM + 1];
        float similarities = 0;
        for (int i = 0; i < TAKES; ++i) {
            compatible(samples, i, samples[i]);
            for (int j = 0; j < i; ++j) similarities += dot(samples[j], samples[i]);
            for (int k = 0; k < DIM; ++k) result[k] += samples[i][k];
        }
        float length = (float)Math.sqrt(dot(result, result));
        for (int i = 0; i < DIM; ++i) result[i] /= length;
        result[DIM] = Math.max(.49f, Math.min(.65f, .76f * similarities / 3));
        return result;
    }

    private static double rms(float[] pcm, int offset, int len) {
        double sum = 0;
        for (int i = offset; i < offset + len; ++i) sum += (double)pcm[i] * pcm[i];
        return Math.sqrt(sum / len);
    }

    // Keep an 80 ms margin around speech. Ignore isolated clicks and silence.
    static float[] speech(float[] pcm, boolean enrollment) throws Problem {
        int frame = RATE / 50;
        int n = pcm.length / frame;
        double max = 0, min = Double.MAX_VALUE;
        double[] energy = new double[n];
        for (int j = 0; j < n; ++j) {
            energy[j] = rms(pcm, j * frame, frame);
            if (!Double.isFinite(energy[j])) throw new Problem("音频无效，请重试");
            max = Math.max(max, energy[j]);
            min = Math.min(min, energy[j]);
        }
        double threshold = Math.max(.002, max * .06);
        int start = n, stop = 0, count = 0;
        for (int i = 0; i < n; ++i) {
            if (energy[i] < threshold) continue;
            start = Math.min(start, i);
            stop = i + 1;
            ++count;
        }
        if (enrollment) {
            if (count < 55 || stop - start < 80 || max < .009)
                throw new Problem("有效语音太短或太轻，请完整读出这句话");
            if (min > max * .30) throw new Problem("环境底噪偏高，请到安静处重录");
            int clipped = 0;
            for (float value : pcm) if (Math.abs(value) > .995f) ++clipped;
            if (clipped > pcm.length / 50) throw new Problem("声音过载，请稍微远离麦克风");
        }
        if (count < 6) return new float[0];
        start = Math.max(0, start - 4);
        stop = Math.min(n, stop + 4);
        float[] result = Arrays.copyOfRange(pcm, start * frame, Math.min(pcm.length, stop * frame));
        normalize(result);
        return result;
    }

    private static void normalize(float[] pcm) {
        float peak = 0;
        for (float x : pcm) peak = Math.max(peak, Math.abs(x));
        if (peak == 0) return;
        float gain = .78f / peak;
        for (int i = 0; i < pcm.length; i++) pcm[i] *= gain;
    }

    enum Activity { EMPTY, SINGLE, MULTIPLE }

    // pyannote powerset classes: silence, three singletons, then three pairs.
    // The local speaker indices are permutation-invariant, not user identities.
    static Activity activity(float[] scores) throws Problem {
        if (scores == null || scores.length < 7 || scores.length % 7 != 0)
            throw new Problem("无法检测说话人，请稍后重试");
        int[] single = new int[3];
        int pairs = 0;
        for (int i = 0; i < scores.length; i += 7) {
            int best = 0;
            for (int j = 0; j < 7; ++j) {
                if (!Float.isFinite(scores[i+j])) throw new Problem("说话人检测结果无效");
                if (scores[i+j] > scores[i+best]) best = j;
            }
            double total = 0, overlap = 0;
            for (int j = 0; j < 7; ++j) {
                double weight = Math.exp(scores[i+j] - scores[i+best]);
                total += weight;
                if (j >= 4) overlap += weight;
            }
            if (best >= 4 || overlap > .25 * total) ++pairs;
            else if (best > 0) ++single[best-1];
        }
        int people = 0;
        for (int frames : single) if (frames >= 6) ++people;
        if (pairs >= 5 || people > 1) return Activity.MULTIPLE;
        return people > 0 ? Activity.SINGLE : Activity.EMPTY;
    }

    private final Backend engine;
    private final boolean separate;
    private final float[] reference;
    private Runnable onSeparation;
    void onSeparation(Runnable callback) { this.onSeparation = callback; }
    private final float cutoff;
    private final float[] buffer = new float[MAX + RATE];
    private int used;
    private boolean accepted, review;

    VoiceGate(Backend engine, float[] record, boolean separate) throws Problem {
        this.engine = engine;
        this.separate = separate;
        if (record == null || record.length != DIM + 1) throw new Problem("声纹版本变化，请重新绑定");
        float length = (float)Math.sqrt(dot(record, record));
        cutoff = record[DIM] / length;
        if (!(length > 0) || !(cutoff >= .48f && cutoff <= .66f))
            throw new Problem("声纹模板无效，请重新绑定");
        reference = Arrays.copyOf(record, DIM);
        for (int i = 0; i < DIM; ++i) reference[i] /= length;
        if (!unit(reference)) throw new Problem("声纹模板无效，请重新绑定");
    }

    private float compare(float[] pcm) throws IOException {
        float[] embedding = engine.embedding(pcm);
        try {
            if (!unit(embedding)) throw new Problem("声纹比对未完成，请重试");
            return dot(reference, embedding);
        } finally { if (embedding != null) Arrays.fill(embedding, 0f); }
    }

    // On a possible speaker transition, do not accept a good long-window score
    // as sufficient evidence for either half of the segment.
    private boolean matchesParts(float[] pcm) throws IOException {
        if (pcm.length < 2 * MIN_SPEECH) return true;
        int half = pcm.length / 2;
        for (int i = 0; i < 2; ++i) {
            float[] part = Arrays.copyOfRange(pcm, i * half, i == 0 ? half : pcm.length);
            try {
                if (rms(part, 0, part.length) > .005 && compare(part) < cutoff - .11f) return false;
            } finally { Arrays.fill(part, 0f); }
        }
        return true;
    }

    private float[] choose(float[] pcm) throws IOException {
        Activity activity = activity(engine.activity(pcm));
        if (activity == Activity.EMPTY) return null;
        if (activity == Activity.SINGLE) {
            if (compare(pcm) < cutoff || !matchesParts(pcm)) return null;
            return pcm.clone();
        }
        // Never allow a high similarity score on a known mix to bypass separation.
        review = true;
        if (!separate) return null;
        if (onSeparation != null) onSeparation.run();
        float[] both = engine.separate(pcm);
        float[] best = null;
        try {
            if (both == null || both.length != 2 * pcm.length)
                throw new Problem("分离结果异常，已停止听写");
            double a = rms(both, 0, pcm.length), b = rms(both, pcm.length, pcm.length);
            double high = Math.max(a, b);
            if (!Double.isFinite(high) || high < 1e-7) return null;
            float highest = -2f, runnerUp = -2f;
            for (int j = 0; j < 2; ++j) {
                if ((j == 0 ? a : b) < high * .08) continue;
                float[] part = Arrays.copyOfRange(both, j * pcm.length, (j+1) * pcm.length);
                try {
                    normalize(part);
                    float score = compare(part);
                    if (score > highest) {
                        if (best != null) Arrays.fill(best, 0f);
                        runnerUp = highest;
                        highest = score;
                        best = part;
                        part = null;
                    } else runnerUp = score;
                } finally { if (part != null) Arrays.fill(part, 0f); }
            }
            if (best == null || highest < cutoff || highest-runnerUp < MIN_MARGIN || !matchesParts(best))
                return null;
            float[] selected = best;
            best = null;
            return selected;
        } finally {
            if (both != null) Arrays.fill(both, 0f);
            if (best != null) Arrays.fill(best, 0f);
        }
    }

    // Input is at most 160 ms. Keep at least one second for the final vote when
    // slicing. Never feed an unverified tail, boost an absent channel or mix tracks.
    float[] filter(float[] samples, int length, boolean end) throws IOException {
        if (length < 0 || length > RATE / 5 || length > samples.length)
            throw new Problem("音频分块异常，已停止听写");
        System.arraycopy(samples, 0, buffer, used, length);
        used += length;
        if (!end && used < MAX) return null;
        int take = end ? used : STEP;
        float[] window = Arrays.copyOf(buffer, take);
        used -= take;
        System.arraycopy(buffer, take, buffer, 0, used);
        Arrays.fill(buffer, used, used + take, 0f);
        float[] signal = null;
        try {
            signal = speech(window, false);
            float[] chosen = signal.length >= MIN_SPEECH ? choose(signal) : null;
            if (chosen != null) accepted = true;
            else if (signal.length != 0) review = true;
            if (end && !accepted) throw new Problem("未确认是你的声音，没有输入。请靠近麦克风再说一次");
            return chosen;
        } finally {
            Arrays.fill(window, 0f);
            if (signal != null) Arrays.fill(signal, 0f);
        }
    }

    boolean requiresReview() { return review; }

    @Override public void close() {
        Arrays.fill(buffer, 0f);
        Arrays.fill(reference, 0f);
    }
}
