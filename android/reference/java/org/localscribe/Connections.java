package org.localscribe;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.text.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.Arrays;
import java.util.regex.*;
import org.json.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Connections {
    private static native byte[] seal(byte[] password, byte[] dictionary, byte[] style);
    private static native byte[][] unseal(byte[] password, byte[] payload);
    private static final int CAP = 96 * 1024;
    private static final String RELEASES = "https://github.com/Banezzz/LocalScribe/releases";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Studio studio;
    private final Session session;
    private final EditText endpoint, auth, pass;
    private final TextView message;
    private final Button pull, push;
    private volatile HttpsURLConnection active;
    private volatile boolean closed;
    private String revision;

    Connections(Studio studio, Design page, Session session) {
        this.studio = studio;
        this.session = session;
        Design panel = page.add(new Design(studio, 16, -1), 14);
        panel.title("端到端加密同步", 19);
        panel.title("仅手动同步已保存的词典和风格。独立同步口令只在本机用于加解密，"
                + "请妥善保管，无法找回。更改连接或重启后，请先拉取已有版本。", 14);
        endpoint = panel.field("https://…/v1/sync", 1);
        auth = password(panel, "同步 Bearer 凭据");
        pass = password(panel, "独立同步口令（至少 12 个字符）");
        TextWatcher reset = new TextWatcher() {
            public void beforeTextChanged(CharSequence value, int a, int b, int c) {}
            public void afterTextChanged(Editable value) {}
            public void onTextChanged(CharSequence value, int a, int b, int c) {
                revision = null;
            }
        };
        endpoint.addTextChangedListener(reset);
        auth.addTextChangedListener(reset);
        pass.addTextChangedListener(reset);
        message = panel.title("地址、凭据和口令不会保存", 14);
        LinearLayout row = panel.row();
        pull = panel.button(row, "拉取并对照", false, () -> sync(false));
        push = panel.button(row, "加密上传", false, () -> sync(true));
        updates(page);
    }

    private EditText password(Design panel, String hint) {
        EditText field = panel.field(hint, 1);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return field;
    }

    private void pending(boolean locked) {
        endpoint.setEnabled(!locked);
        auth.setEnabled(!locked);
        pass.setEnabled(!locked);
        pull.setEnabled(!locked);
        push.setEnabled(!locked);
    }

    private void sync(boolean upload) {
        String token = auth.getText().toString().trim();
        String key = pass.getText().toString();
        URI uri;
        try {
            uri = URI.create(endpoint.getText().toString().trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                    || uri.getHost() == null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || !uri.getRawPath().endsWith("/v1/sync") || !token.matches("[!-~]+"))
                throw new IllegalArgumentException();
        } catch (IllegalArgumentException ex) {
            message.setText("请核对 HTTPS 同步地址和凭据");
            return;
        }
        if (key.codePointCount(0, key.length()) < 12 || key.equals(token) || key.indexOf(0) >= 0) {
            message.setText("请使用至少 12 个字符且不同于同步凭据的口令");
            return;
        }
        pending(true);
        message.setText(upload ? "正在本机加密…" : "正在拉取…");
        byte[] password = key.getBytes(UTF_8);
        String etag = revision;
        String dictionary = session.prefs.getString("terms", "");
        String style = session.prefs.getString("style", "");
        worker.execute(() -> {
            try {
                byte[] body = null;
                if (upload) {
                    if (!Studio.validPersonal(dictionary, style)) throw new IOException();
                    byte[] sealed = seal(password, dictionary.getBytes(UTF_8), style.getBytes(UTF_8));
                    if (sealed[0] != 0 || sealed.length < 2 || sealed.length > CAP + 1)
                        throw new IOException();
                    body = Arrays.copyOfRange(sealed, 1, sealed.length);
                }
                HttpsURLConnection http = connect(uri);
                http.setRequestProperty("Authorization", "Bearer " + token);
                if (upload) {
                    http.setRequestMethod("PUT");
                    http.setRequestProperty("Content-Type", "text/plain");
                    if (etag == null) http.setRequestProperty("If-None-Match", "*");
                    else http.setRequestProperty("If-Match", etag);
                    http.setDoOutput(true);
                    http.setFixedLengthStreamingMode(body.length);
                    try (OutputStream out = http.getOutputStream()) {
                        if (closed) throw new IOException();
                        out.write(body);
                    }
                }
                int status = http.getResponseCode();
                if (status == 412) {
                    complete("存在更新，请先拉取，未覆盖远端内容", null);
                    return;
                }
                if (!upload && status == 404) {
                    complete("远端尚无设置，可首次上传", null);
                    return;
                }
                if (status != 200 && !(upload && status == 201)) throw new IOException();
                String current = http.getHeaderField("ETag");
                if (current == null || !current.matches("\"[a-f0-9]{64}\"")) throw new IOException();
                if (upload) {
                    complete("已上传加密设置", current);
                    return;
                }
                byte[] payload = read(http, CAP);
                for (byte value : payload) if (value < 33 || value > 126) throw new IOException();
                byte[][] parts = unseal(password, payload);
                if (parts == null) {
                    complete("解密失败，检查口令或密文完整性。本机设置未变", null);
                    return;
                }
                String terms = new String(parts[0], 1, parts[0].length - 1, UTF_8);
                String tone = new String(parts[1], 1, parts[1].length - 1, UTF_8);
                Arrays.fill(parts[0], (byte) 0);
                Arrays.fill(parts[1], (byte) 0);
                if (!Studio.validPersonal(terms, tone)) throw new IOException();
                studio.runOnUiThread(() -> confirm(current, terms, tone));
            } catch (IOException | RuntimeException ex) {
                complete("同步失败，请检查连接和授权。本机设置未变", null);
            } finally {
                Arrays.fill(password, (byte) 0);
                disconnect();
            }
        });
    }

    private void complete(String status, String etag) {
        studio.runOnUiThread(() -> {
            if (closed) return;
            revision = etag;
            message.setText(status);
            pending(false);
        });
    }

    private void confirm(String current, String dictionary, String style) {
        if (closed || studio.isFinishing()) return;
        message.setText("等待核对，尚未修改");
        String before = session.prefs.getString("terms", "") + "\n" + session.prefs.getString("style", "");
        AlertDialog dialog = new AlertDialog.Builder(studio)
                .setTitle("用远端词典和风格替换本机设置？")
                .setMessage("同时会替换未保存的编辑。\n\n本机已保存\n" + before
                        + "\n\n远端词典\n" + dictionary + "\n\n远端风格\n" + style)
                .setPositiveButton("替换", (d, which) -> {
                    studio.applyPersonal(dictionary, style);
                    complete("已应用远端词典和风格", current);
                })
                .setNegativeButton("取消", null)
                .setOnDismissListener(d -> {
                    if (!pull.isEnabled()) complete("已取消，本机设置未变", null);
                }).create();
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }

    private HttpsURLConnection connect(URI uri) throws IOException {
        if (closed || CookieHandler.getDefault() != null) throw new IOException();
        HttpsURLConnection http = (HttpsURLConnection) uri.toURL().openConnection();
        active = http;
        if (closed) throw new IOException();
        http.setInstanceFollowRedirects(false);
        http.setUseCaches(false);
        http.setConnectTimeout(6000);
        http.setReadTimeout(12000);
        return http;
    }

    private static byte[] read(HttpsURLConnection http, int cap) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (InputStream input = http.getInputStream()) {
            byte[] chunk = new byte[4096];
            int n;
            while ((n = input.read(chunk)) != -1) {
                if (data.size() + n > cap) throw new IOException();
                data.write(chunk, 0, n);
            }
        }
        return data.toByteArray();
    }

    private void disconnect() {
        HttpsURLConnection http = active;
        active = null;
        if (http != null) http.disconnect();
    }

    void close() {
        closed = true;
        worker.shutdownNow();
        HttpsURLConnection http = active;
        if (http != null) new Thread(http::disconnect).start();
    }

    private static final String VERSION = "v0.7.0-preview.1";
    private static final Pattern TAG = Pattern.compile(
            "v([0-9]{1,6})[.]([0-9]{1,6})[.]([0-9]{1,6})(?:-preview[.]([0-9]{1,6}))?");

    private static boolean newer(String candidate, String baseline) {
        Matcher left = TAG.matcher(candidate), right = TAG.matcher(baseline);
        if (!left.matches() || !right.matches()) return false;
        for (int i = 1; i <= 4; i++) {
            int a = left.group(i) == null ? Integer.MAX_VALUE : Integer.parseInt(left.group(i));
            int b = right.group(i) == null ? Integer.MAX_VALUE : Integer.parseInt(right.group(i));
            if (a != b) return a > b;
        }
        return false;
    }

    private void check(TextView label) {
        label.setText("正在查询 GitHub…");
        worker.execute(() -> {
            String result;
            try {
                if (!session.prefs.getBoolean("updates", false)) return;
                URI api = URI.create("https://api.github.com/repos/Banezzz/LocalScribe/releases?per_page=30");
                HttpsURLConnection http = connect(api);
                http.setRequestProperty("User-Agent", "LocalScribe-Android");
                if (http.getResponseCode() != 200) throw new IOException();
                JSONArray releases = new JSONArray(new String(read(http, 1048576), UTF_8));
                String best = VERSION;
                for (int i = 0; i < releases.length(); i++) {
                    JSONObject release = releases.getJSONObject(i);
                    String tag = release.optString("tag_name");
                    if (tag.startsWith("mobile-v")) tag = tag.substring("mobile-".length());
                    if (tag.startsWith("android-v")) tag = tag.substring("android-".length());
                    if (!release.optBoolean("draft") && newer(tag, best)) best = tag;
                }
                result = best.equals(VERSION) ? "暂无更新" : "可下载新版本  " + best;
            } catch (IOException | RuntimeException | JSONException ex) {
                result = "检查更新失败，请手动查看发布页";
            } finally { disconnect(); }
            String status = result;
            studio.runOnUiThread(() -> {
                if (!closed && session.prefs.getBoolean("updates", false)) label.setText(status);
            });
        });
    }

    private void updates(Design page) {
        Design panel = page.add(new Design(studio, 16, -1), 14);
        panel.title("版本更新  ·  " + VERSION, 19);
        CheckBox automatic = panel.add(new CheckBox(studio), 8);
        automatic.setText("主应用启动时查询 GitHub 更新，包含预览版");
        automatic.setChecked(session.prefs.getBoolean("updates", false));
        TextView label = panel.title("自动检查已关闭", 14);
        automatic.setOnCheckedChangeListener((control, enabled) -> {
            session.prefs.edit().putBoolean("updates", enabled).apply();
            if (enabled) check(label);
            else label.setText("自动检查已关闭");
        });
        if (automatic.isChecked()) check(label);
        panel.button(panel.row(), "打开 GitHub 发布页", false, () -> {
            try {
                studio.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES))
                        .addCategory(Intent.CATEGORY_BROWSABLE));
            } catch (ActivityNotFoundException ex) {
                Toast.makeText(studio, "未找到浏览器", Toast.LENGTH_SHORT).show();
            }
        });
    }
}
