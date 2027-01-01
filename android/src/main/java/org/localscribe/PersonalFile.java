package org.localscribe;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// This file is deliberately independent of SharedPreferences. No editor text,
// audio, voice profile, credentials or permissions belong in the transfer.
final class PersonalFile {
    private static final String FORMAT = "LocalScribe.dictionary.v1";
    private static final int MAX_FILE_BYTES = 208 * 1024;
    final String terms, style;

    PersonalFile(String terms, String style) throws IOException {
        if (!valid(terms, style)) throw new IOException();
        this.terms = terms;
        this.style = style;
    }

    static boolean valid(String terms, String style) {
        return terms.indexOf(0) < 0 && style.indexOf(0) < 0
                && UTF_8.newEncoder().canEncode(terms) && UTF_8.newEncoder().canEncode(style)
                && terms.getBytes(UTF_8).length <= 32768 && style.getBytes(UTF_8).length <= 512;
    }

    byte[] encode() throws IOException {
        try {
            return new JSONObject().put("format", FORMAT).put("terms", terms)
                    .put("style", style).toString().getBytes(UTF_8);
        } catch (JSONException ex) {
            throw new IOException();
        }
    }

    static PersonalFile read(InputStream stream) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = stream.read(buffer)) != -1;) {
            if (n == 0 || n > MAX_FILE_BYTES - bytes.size()) throw new IOException();
            bytes.write(buffer, 0, n);
        }
        String json = UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
        // Restrict untrusted local files to a single, flat object before handing
        // them to the platform parser, which can otherwise recurse arbitrarily.
        boolean quoted = false;
        int depth = 0;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == 0) throw new IOException();
            if (quoted && c == '\\') { i++; continue; }
            if (c == '"') quoted = !quoted;
            if (quoted) continue;
            if ((c == '{' && ++depth > 1) || (c == '}' && --depth < 0)
                    || c == '[' || c == ']' || c == '/' || c == '#' || c == '\'')
                throw new IOException();
        }
        if (quoted || depth != 0) throw new IOException();
        try {
            JSONTokener parser = new JSONTokener(json);
            Object item = parser.nextValue();
            if (!(item instanceof JSONObject) || parser.nextClean() != 0) throw new IOException();
            JSONObject fields = (JSONObject) item;
            if (fields.length() != 3 || !FORMAT.equals(fields.get("format"))
                    || !(fields.get("terms") instanceof String) || !(fields.get("style") instanceof String))
                throw new IOException();
            return new PersonalFile(fields.getString("terms"), fields.getString("style"));
        } catch (JSONException ex) {
            throw new IOException();
        }
    }
}
