package org.localscribe;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.localscribe.KeyboardLexicon.Candidate;
import static java.nio.charset.StandardCharsets.UTF_8;

// Only mode and dictionary output enter the identifier. Never use spelling,
// readings, previous words, traces, editor identity or timestamps.
final class TypingFrequency {
    static final int LIMIT = 256;
    private final byte[] seed;
    private final Map<String, Integer> counts = new HashMap<>();

    TypingFrequency() {
        seed = new byte[32];
        new SecureRandom().nextBytes(seed);
    }

    private TypingFrequency(byte[] seed) { this.seed = seed; }

    static TypingFrequency restore(Map<String, ?> stored) {
        Object encoded = stored.get("seed");
        if (!(encoded instanceof String) || ((String) encoded).length() != 44
                || stored.size() > LIMIT + 1) return null;
        try {
            byte[] seed = Base64.getDecoder().decode((String) encoded);
            if (seed.length != 32) return null;
            TypingFrequency result = new TypingFrequency(seed);
            for (Map.Entry<String, ?> entry : stored.entrySet()) {
                String id = entry.getKey();
                if (id.equals("seed")) continue;
                if (!(entry.getValue() instanceof Integer) || id.length() != 24
                        || Base64.getDecoder().decode(id).length != 16) return null;
                int count = (Integer) entry.getValue();
                if (count < 1 || count > 255) return null;
                result.counts.put(id, count);
            }
            return result;
        } catch (IllegalArgumentException invalid) { return null; }
    }

    String encodedSeed() { return Base64.getEncoder().encodeToString(seed); }

    private Mac mac() {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(seed, "HmacSHA256"));
            return mac;
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static String identifier(Mac mac, int mode, Candidate word) {
        mac.update((byte) mode);
        byte[] digest = mac.doFinal(word.text.getBytes(UTF_8));
        return Base64.getEncoder().encodeToString(Arrays.copyOf(digest, 16));
    }

    synchronized Map<String, Integer> record(int mode, Candidate candidate) {
        String id = identifier(mac(), mode, candidate);
        int old = counts.getOrDefault(id, 0);
        if (old == 0 && counts.size() == LIMIT) {
            String least = null;
            for (String key : counts.keySet())
                if (least == null || counts.get(key) < counts.get(least)) least = key;
            counts.remove(least);
        }
        counts.put(id, Math.min(255, old + 1));
        return new HashMap<>(counts);
    }

    // Run on the dictionary worker. A prefix must never displace a whole-word
    // match: keep the engine's consumption sequence and break ties stably.
    void rank(int mode, List<Candidate> rows) {
        Map<String, Integer> snapshot;
        synchronized (this) {
            if (counts.isEmpty() || rows.size() < 2) return;
            snapshot = new HashMap<>(counts);
        }
        Mac mac = mac();
        Map<Candidate, Integer> score = new HashMap<>();
        Map<Integer, List<Candidate>> groups = new HashMap<>();
        for (Candidate word : rows) {
            score.put(word, snapshot.getOrDefault(identifier(mac, mode, word), 0));
            groups.computeIfAbsent(word.consumed, k -> new ArrayList<>()).add(word);
        }
        Map<Integer, ArrayDeque<Candidate>> sorted = new HashMap<>();
        for (Map.Entry<Integer, List<Candidate>> group : groups.entrySet()) {
            group.getValue().sort(Comparator.comparingInt(word -> -score.get(word)));
            sorted.put(group.getKey(), new ArrayDeque<>(group.getValue()));
        }
        for (int i = 0; i < rows.size(); i++)
            rows.set(i, sorted.get(rows.get(i).consumed).removeFirst());
    }
}
