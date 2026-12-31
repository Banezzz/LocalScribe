package org.localscribe;

import java.io.*;
import java.net.CookieHandler;
import java.net.URI;
import javax.net.ssl.HttpsURLConnection;

/** Public model downloads are independent of the editor and settings transports. */
final class ModelFetch {
    static boolean available() { return true; }

    static boolean allowedHop(URI uri, boolean github) {
        String host = uri.getHost();
        if (!"https".equals(uri.getScheme()) || host == null || uri.getRawFragment() != null
                || !host.equals(uri.getRawAuthority()) || uri.toString().indexOf('\\') >= 0)
            return false;
        if (github) return host.equals("github.com") || host.equals("release-assets.githubusercontent.com")
                || host.equals("objects.githubusercontent.com") || host.equals("github-releases.githubusercontent.com");
        return host.equals("huggingface.co") || host.endsWith(".huggingface.co") || host.endsWith(".hf.co");
    }

    static InputStream open(String url) throws IOException {
        if (!ModelPack.approved(url) || CookieHandler.getDefault() != null)
            throw new IOException("请使用内置清单中的公开下载地址");
        return fetch(url);
    }

    // CatalogItem instances are created only by parsing the built-in catalog.
    static InputStream catalog(CatalogItem item) throws IOException {
        if (CookieHandler.getDefault() != null) throw new IOException();
        return fetch(item.uri.toString());
    }

    private static InputStream fetch(String url) throws IOException {
        URI uri = URI.create(url);
        boolean github = "github.com".equals(uri.getHost());
        for (int hop = 0; hop < 6; hop++) {
            if (!allowedHop(uri, github)) throw new IOException("模型下载地址不受支持");
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            HttpsURLConnection http = (HttpsURLConnection)uri.toURL().openConnection();
            boolean handedOff = false;
            try {
                http.setInstanceFollowRedirects(false);
                http.setUseCaches(false);
                http.setConnectTimeout(12000);
                http.setReadTimeout(30000);
                http.setRequestMethod("GET");
                http.setRequestProperty("Accept-Encoding", "identity");
                int status = http.getResponseCode();
                if (status == 200) {
                    InputStream stream = http.getInputStream();
                    handedOff = true;
                    return new FilterInputStream(stream) {
                        @Override public void close() throws IOException {
                            try { super.close(); }
                            finally { http.disconnect(); }
                        }
                    };
                }
                if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308)
                    throw new IOException();
                String location = http.getHeaderField("Location");
                if (location == null || location.length() > 32768) throw new IOException();
                uri = uri.resolve(location);
            } catch (IllegalArgumentException | IOException failure) {
                // Transport errors can contain temporary CDN query strings.
                throw new IOException("暂时无法访问模型来源，可改为手动导入");
            } finally {
                if (!handedOff) http.disconnect();
            }
        }
        throw new IOException("模型下载重定向次数过多");
    }
}
