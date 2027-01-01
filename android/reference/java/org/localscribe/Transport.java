package org.localscribe;

import java.io.*;
import java.net.CookieHandler;
import java.net.URI;
import java.util.function.BooleanSupplier;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Transport {
    static final boolean AVAILABLE = true;
    private static final int CAP = 262144;
    private volatile HttpsURLConnection active;

    static boolean valid(Session.Target target) {
        try {
            URI uri = URI.create(target.endpoint);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getRawUserInfo() == null && uri.getRawQuery() == null
                    && uri.getRawFragment() == null
                    && uri.getRawPath().endsWith("/v1/chat/completions")
                    && !target.model.isEmpty() && target.token.matches("[!-~]*");
        } catch (IllegalArgumentException ex) { return false; }
    }

    void cancel() {
        HttpsURLConnection captured = active;
        if (captured != null) new Thread(captured::disconnect).start();
    }

    String generate(Session.Target target, String instruction, String text, BooleanSupplier live)
            throws IOException {
        if (!valid(target) || !live.getAsBoolean() || CookieHandler.getDefault() != null)
            throw new IOException();
        HttpsURLConnection http = (HttpsURLConnection) URI.create(target.endpoint)
                .toURL().openConnection();
        active = http;
        try {
            JSONArray messages = new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content", instruction))
                    .put(new JSONObject().put("role", "user").put("content", text));
            byte[] body = new JSONObject().put("model", target.model)
                    .put("messages", messages).put("stream", false).put("temperature", 0)
                    .toString().getBytes(UTF_8);
            if (body.length > CAP) throw new IOException();
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setConnectTimeout(6000);
            http.setReadTimeout(18000);
            http.setRequestMethod("POST");
            http.setDoOutput(true);
            http.setFixedLengthStreamingMode(body.length);
            http.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (!target.token.isEmpty())
                http.setRequestProperty("Authorization", "Bearer " + target.token);
            if (!live.getAsBoolean()) throw new IOException();
            try (OutputStream out = http.getOutputStream()) {
                if (!live.getAsBoolean()) throw new IOException();
                out.write(body);
            }
            if (!live.getAsBoolean() || http.getResponseCode() != 200) throw new IOException();
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            try (InputStream input = http.getInputStream()) {
                byte[] chunk = new byte[4096];
                int n;
                while ((n = input.read(chunk)) != -1) {
                    if (!live.getAsBoolean() || n + data.size() > CAP) throw new IOException();
                    data.write(chunk, 0, n);
                }
            }
            Object value = new JSONObject(data.toString("UTF-8")).getJSONArray("choices")
                    .getJSONObject(0).getJSONObject("message").get("content");
            if (!(value instanceof String)) throw new IOException();
            return ((String) value).trim();
        } catch (JSONException ex) {
            throw new IOException();
        } finally {
            active = null;
            http.disconnect();
        }
    }
}
