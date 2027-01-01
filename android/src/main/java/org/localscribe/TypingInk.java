package org.localscribe;

import java.util.ArrayList;

// Normalized coordinates survive opening and closing the expanded candidate grid.
// Both the display and the decoder use the same bounded polylines.
final class TypingInk {
    private final ArrayList<Stroke> strokes = new ArrayList<>();

    static final class Stroke {
        private final float[] x = new float[256], y = new float[256];
        private int size;

        int size() { return size; }
        float x(int i) { return x[i]; }
        float y(int i) { return y[i]; }

        void add(float px, float py) {
            px = Math.max(0, Math.min(1, px));
            py = Math.max(0, Math.min(1, py));
            if (size > 0 && px == x[size - 1] && py == y[size - 1]) return;
            if (size == x.length) {
                // Retain the entire path, including the start of a long stroke.
                size /= 2;
                for (int i = 1; i < size; i++) {
                    x[i] = x[2 * i];
                    y[i] = y[2 * i];
                }
            }
            x[size] = px;
            y[size++] = py;
        }

        private double distance(int i) {
            return Math.hypot(x[i] - x[i - 1], y[i] - y[i - 1]);
        }

        private void encode(StringBuilder result, int budget) {
            point(result, x[0], y[0]);
            if (size == 1) return;
            double length = 0;
            for (int i = 1; i < size; i++) length += distance(i);
            // Regular arc-length samples make slow and sparse touch traces comparable.
            int steps = Math.min(budget - 1, (int) Math.ceil(length * 25));
            int next = 1;
            double start = 0;
            for (int j = 1; j < steps; j++) {
                double target = j * length / steps;
                while (next < size - 1 && start + distance(next) < target)
                    start += distance(next++);
                double fraction = (target - start) / distance(next);
                point(result, x[next - 1] + fraction * (x[next] - x[next - 1]),
                        y[next - 1] + fraction * (y[next] - y[next - 1]));
            }
            point(result, x[size - 1], y[size - 1]);
        }

        private static void point(StringBuilder result, double x, double y) {
            char a = (char) ('a' + Math.round(x * 25)), b = (char) ('a' + Math.round(y * 25));
            int n = result.length();
            if (n >= 2 && result.charAt(n - 2) == a && result.charAt(n - 1) == b) return;
            result.append(a).append(b);
        }
    }

    int size() { return strokes.size(); }
    Stroke get(int i) { return strokes.get(i); }
    void clear() { strokes.clear(); }
    void undo() { if (size() > 0) strokes.remove(size() - 1); }

    Stroke begin(float x, float y) {
        if (size() >= 40) return null;
        Stroke stroke = new Stroke();
        stroke.add(x, y);
        strokes.add(stroke);
        return stroke;
    }

    String input() {
        if (size() == 0) return "";
        int budget = (1024 - (size() - 1)) / (2 * size());
        StringBuilder result = new StringBuilder();
        for (Stroke stroke : strokes) {
            if (result.length() > 0) result.append('/');
            stroke.encode(result, budget);
        }
        return result.toString();
    }
}
