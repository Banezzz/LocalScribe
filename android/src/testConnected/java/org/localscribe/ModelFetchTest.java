package org.localscribe;

import java.io.IOException;
import java.net.URI;
import org.junit.Test;
import static org.junit.Assert.*;

public class ModelFetchTest {
    @Test public void restrictRedirectsToSourceProvider() {
        assertTrue(ModelFetch.allowedHop(URI.create("https://release-assets.githubusercontent.com/file"), true));
        assertTrue(ModelFetch.allowedHop(URI.create("https://cas-bridge.xethub.hf.co/file"), false));
        assertFalse(ModelFetch.allowedHop(URI.create("https://release-assets.githubusercontent.com/file"), false));
        for (String url : new String[]{"http://huggingface.co/a", "https://huggingface.co:8443/path",
                "https://x@huggingface.co/path", "https://huggingface.co.example.org/file",
                "https://not-hf.co/a", "file:///tmp/other", "https://127.0.0.1/a"}) {
            assertFalse(ModelFetch.allowedHop(URI.create(url), false));
        }
    }

    @Test public void rejectExternalUrlsEvenOnKnownHosts() {
        assertThrows(IOException.class, () -> ModelFetch.open("https://huggingface.co/arbitrary"));
    }
}
