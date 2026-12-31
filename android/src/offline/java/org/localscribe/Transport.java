package org.localscribe;

import java.io.IOException;
import java.util.function.BooleanSupplier;

final class Transport {
    static final boolean AVAILABLE = false;
    static boolean valid(Session.Target target) { return false; }
    void cancel() {}
    String generate(Session.Target target, String instruction, String text, BooleanSupplier live)
            throws IOException {
        throw new IOException();
    }
}
