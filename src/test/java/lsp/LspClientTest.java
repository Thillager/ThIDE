package lsp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class LspClientTest {

    private static final String URI = "file:///Test.java";

    @Test
    void startAndShutdown() throws IOException {
        LspClient client = LspTestSupport.client("ok");
        client.start();
        assertTrue(client.isAlive());
        client.shutdown();
        assertFalse(client.isAlive());
    }

    @Test
    void initializeErrorIsReported() {
        LspClient client = LspTestSupport.client("init-error");
        assertThrows(IOException.class, client::start);
        assertFalse(client.isAlive());
    }

    @Test
    void crashingServerIsReported() {
        // Dauert bis zum ersten Prüfintervall von 15 Sekunden.
        LspClient client = LspTestSupport.client("crash");
        assertThrows(IOException.class, client::start);
        assertFalse(client.isAlive());
    }

    @Test
    void missingCommandFails() {
        assertThrows(IOException.class, () -> new LspClient("test", List.of(), null, null).start());
    }

    @Test
    void documentChangesReachServer() throws IOException {
        LspClient client = LspTestSupport.client("ok");
        client.start();
        try {
            client.didOpen(URI, "java", 1, "alt");
            assertEquals("alt", detail(client));
            client.didChange(URI, 2, "neu äöü €");
            assertEquals("neu äöü €", detail(client));
            client.didClose(URI);
            assertEquals("null", detail(client));
        } finally {
            client.shutdown();
        }
    }

    private static Object detail(LspClient client) {
        List<Map<String, Object>> items = client.requestCompletions(URI, 0, 0, 5000);
        assertEquals(3, items.size());
        return items.get(0).get("detail");
    }
}