package org.localscribe;

import java.io.IOException;
import java.io.InputStream;

final class ModelFetch {
    static boolean available() { return false; }
    static InputStream catalog(CatalogItem item) throws IOException { return open(""); }
    static InputStream open(String url) throws IOException {
        throw new IOException("离线版请手动选择模型文件");
    }
}
