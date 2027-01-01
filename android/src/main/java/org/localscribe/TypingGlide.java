package org.localscribe;

import java.util.ArrayList;

// Hit test measured letter keys only. No assumptions about screen pixels or row offsets.
final class TypingGlide {
    private static final class Key {
        final char value;
        final int left, top, right, bottom;

        Key(char value, int left, int top, int right, int bottom) {
            this.value = value;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        boolean contains(float x, float y) {
            return left <= x && x < right && top <= y && y < bottom;
        }
    }

    private final ArrayList<Key> keys = new ArrayList<>(26);
    private final StringBuilder path = new StringBuilder(64);
    private float startX, startY, lastX, lastY, pitch, threshold;
    private boolean traveled, overflow;

    void key(char value, int left, int top, int right, int bottom) {
        keys.add(new Key(value, left, top, right, bottom));
    }

    boolean start(float x, float y, int slop) {
        for (Key key : keys) {
            if (!key.contains(x, y)) continue;
            startX = lastX = x;
            startY = lastY = y;
            pitch = Math.max(1, Math.min(key.right - key.left, key.bottom - key.top));
            threshold = Math.max(slop, pitch * .95f);
            path.append(key.value);
            return true;
        }
        return false;
    }

    void move(float x, float y) {
        if (overflow) return;
        if (Math.hypot(x - startX, y - startY) >= threshold) traveled = true;
        // MotionEvent may coalesce points, or deliver only DOWN and UP for a fast sweep.
        int parts = Math.max(1, Math.min(128, (int) Math.ceil(
                Math.hypot(x - lastX, y - lastY) * 4 / pitch)));
        for (int i = 1; i <= parts && !overflow; i++) {
            float px = lastX + (x - lastX) * i / parts;
            float py = lastY + (y - lastY) * i / parts;
            for (Key key : keys) {
                if (!key.contains(px, py)) continue;
                if (path.charAt(path.length() - 1) != key.value) {
                    if (path.length() == 64) overflow = true;
                    else path.append(key.value);
                }
                break;
            }
        }
        lastX = x;
        lastY = y;
    }

    boolean claimed() { return traveled && path.length() >= 3; }
    String input() { return claimed() && !overflow ? path.toString() : ""; }
}
