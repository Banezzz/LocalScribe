package org.localscribe;

import android.content.res.AssetManager;
import android.net.Uri;
import java.io.*;
import java.util.Locale;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

final class CatalogItem {
    final String id, slot, name, filename, note, sha256;
    final Uri uri;
    final long bytes;

    private CatalogItem(JSONObject entry) throws JSONException, IOException {
        id = entry.getString("id");
        name = entry.getString("name");
        filename = entry.getString("filename");
        note = entry.getString("note");
        bytes = entry.getLong("bytes");
        sha256 = entry.getString("sha256");
        uri = Uri.parse(entry.getString("url"));
        if (!"https".equals(uri.getScheme()) || !"huggingface.co".equals(uri.getHost())
                || uri.getUserInfo() != null || !filename.equals(uri.getLastPathSegment())
                || bytes < 1024 || !sha256.matches("[0-9a-f]{64}")) throw new IOException();
        switch (entry.getString("kind")) {
            case "speech": slot = Session.ASR; break;
            case "editor": slot = Session.LLM; break;
            default: throw new IOException();
        }
    }

    static CatalogItem[] load(AssetManager assets) throws IOException, JSONException {
        try (Reader reader = new InputStreamReader(assets.open("catalog.json"), UTF_8)) {
            StringBuilder buffer = new StringBuilder();
            char[] chars = new char[2048];
            int n;
            while ((n = reader.read(chars)) >= 0) buffer.append(chars, 0, n);
            JSONArray entries = new JSONArray(buffer.toString());
            if (entries.length() == 0) throw new IOException();
            CatalogItem[] items = new CatalogItem[entries.length()];
            for (int i = 0; i < items.length; i++) items[i] = new CatalogItem(entries.getJSONObject(i));
            return items;
        }
    }

    String description() {
        return String.format(Locale.ROOT, "%s  ·  %.1f MB  ·  %s\n%s",
                Session.ASR.equals(slot) ? "语音转录" : "文字优化", bytes / 1e6, note, filename);
    }

    boolean matches(long length, byte[] digest) {
        if (length != bytes) return false;
        StringBuilder actual = new StringBuilder();
        for (byte b : digest) {
            actual.append(Character.forDigit((b & 255) >>> 4, 16));
            actual.append(Character.forDigit(b & 15, 16));
        }
        return sha256.contentEquals(actual);
    }
}
